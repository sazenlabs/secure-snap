package com.zeshan.securesnap

import android.graphics.Bitmap
import android.os.Build
import android.os.IBinder
import android.os.ParcelFileDescriptor
import java.lang.reflect.InvocationTargetException
import kotlin.concurrent.thread
import kotlin.system.exitProcess

/**
 * Runs inside the Shizuku user-service process as the shell user, which holds the
 * permissions needed to ask SurfaceFlinger for secure layers. Uses hidden framework
 * APIs through reflection, so every step reports a readable reason when it fails.
 */
class CaptureService : ICaptureService.Stub() {

    // One helper is shared by the watcher and manual captures, so only one logcat runs at a time.
    @Volatile private var logcatProc: Process? = null
    @Volatile private var keysProc: Process? = null

    override fun destroy() {
        exitProcess(0)
    }

    override fun capture(): ParcelFileDescriptor {
        val bitmap = try {
            if (Build.VERSION.SDK_INT >= 34) captureWithScreenCapture() else captureWithSurfaceControl()
        } catch (e: InvocationTargetException) {
            throw IllegalStateException("Capture failed: ${e.targetException}")
        } catch (e: ReflectiveOperationException) {
            throw IllegalStateException("Capture API not found on this Android version: $e")
        }
        val pipe = ParcelFileDescriptor.createPipe()
        thread(name = "snap-writer") {
            ParcelFileDescriptor.AutoCloseOutputStream(pipe[1]).use { out ->
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
            }
            bitmap.recycle()
        }
        return pipe[0]
    }

    /** Android 14+: IWindowManager.captureDisplay with android.window.ScreenCapture. */
    private fun captureWithScreenCapture(): Bitmap {
        val builderClass = Class.forName("android.window.ScreenCapture\$CaptureArgs\$Builder")
        val ctor = builderClass.getDeclaredConstructor().apply { isAccessible = true }
        val builder = ctor.newInstance()
        builderClass.getDeclaredMethod("setCaptureSecureLayers", Boolean::class.javaPrimitiveType)
            .invoke(builder, true)
        allowProtected(builder)
        val captureArgs = builderClass.getDeclaredMethod("build").invoke(builder)

        val screenCapture = Class.forName("android.window.ScreenCapture")
        val listener = screenCapture.getDeclaredMethod("createSyncCaptureListener").invoke(null)

        val wmGlobal = Class.forName("android.view.WindowManagerGlobal")
        val wm = wmGlobal.getMethod("getWindowManagerService").invoke(null)
        val captureDisplay = wm.javaClass.methods.first { it.name == "captureDisplay" && it.parameterCount == 3 }
        captureDisplay.invoke(wm, 0, captureArgs, listener)

        val buffer = Class.forName("android.window.ScreenCapture\$SynchronousScreenCaptureListener")
            .getMethod("getBuffer").invoke(listener)
            ?: throw IllegalStateException("The system returned no screenshot (the screen may be off or locked)")
        return toSoftwareBitmap(buffer)
    }

    /** Android 12 to 13: SurfaceControl.captureDisplay with DisplayCaptureArgs. */
    private fun captureWithSurfaceControl(): Bitmap {
        val surfaceControl = Class.forName("android.view.SurfaceControl")
        val token = surfaceControl.getMethod("getInternalDisplayToken").invoke(null)
            ?: throw IllegalStateException("No internal display token")
        val builderClass = Class.forName("android.view.SurfaceControl\$DisplayCaptureArgs\$Builder")
        val ctor = builderClass.getDeclaredConstructor(IBinder::class.java).apply { isAccessible = true }
        val builder = ctor.newInstance(token)
        builderClass.getMethod("setCaptureSecureLayers", Boolean::class.javaPrimitiveType).invoke(builder, true)
        // Android 13 refuses secure layers as "FB is protected" unless protected content is allowed too.
        allowProtected(builder)
        val args = builderClass.getMethod("build").invoke(builder)
        val argsClass = Class.forName("android.view.SurfaceControl\$DisplayCaptureArgs")
        val buffer = surfaceControl.getMethod("captureDisplay", argsClass).invoke(null, args)
            ?: throw IllegalStateException(
                "The system refused to capture this screen. On Android 13 and older the shell user lacks " +
                    "CAPTURE_BLACKOUT_CONTENT, so protected screens can't be captured without root (Android 14+ works)",
            )
        return toSoftwareBitmap(buffer)
    }

    override fun isTopWindowSecure(): Boolean {
        val focusProc = Runtime.getRuntime().exec(arrayOf("dumpsys", "window"))
        val focusOutput = focusProc.inputStream.bufferedReader().readText()
        focusProc.waitFor()
        val focusMatch = Regex("mCurrentFocus=Window\\{\\S+ \\S+ ([^/}]+)").find(focusOutput)
            ?: return false
        val pkg = focusMatch.groupValues[1]
        val windowsProc = Runtime.getRuntime().exec(arrayOf("dumpsys", "window", "windows"))
        val windowsOutput = windowsProc.inputStream.bufferedReader().readText()
        windowsProc.waitFor()
        val pkgPattern = Regex("package=$pkg[\\s\\S]*?fl=[^\n]*", RegexOption.MULTILINE)
        return pkgPattern.findAll(windowsOutput).any { it.value.contains(" SECURE") }
    }

    override fun watchLogcat(grepPattern: String): ParcelFileDescriptor {
        stopLogcat()
        // These outlive their helper when the app is killed (e.g. during an update); clear those first.
        runCatching { Runtime.getRuntime().exec(arrayOf("pkill", "-f", "logcat -v brief -T")).waitFor() }
        runCatching { Runtime.getRuntime().exec(arrayOf("pkill", "-f", "getevent -l")).waitFor() }
        val pipe = ParcelFileDescriptor.createPipe()
        val out = ParcelFileDescriptor.AutoCloseOutputStream(pipe[1])
        // Start from "now" so screenshots already in the log buffer can't trigger a capture.
        val now = System.currentTimeMillis()
        val since = "%d.%03d".format(now / 1000, now % 1000)
        // All tags: each brand logs its screenshot under a different one. The app only sees SNAP_TRIGGER lines.
        val logcat = Runtime.getRuntime().exec(arrayOf("logcat", "-v", "brief", "-T", since, "-e", grepPattern))
        val keys = runCatching { Runtime.getRuntime().exec(arrayOf("getevent", "-l")) }.getOrNull()
        logcatProc = logcat
        keysProc = keys

        var lastTrigger = 0L
        fun trigger(source: String) {
            synchronized(out) {
                val t = System.currentTimeMillis()
                if (t - lastTrigger < TRIGGER_COOLDOWN_MS) return
                lastTrigger = t
                try { out.write("SNAP_TRIGGER $source\n".toByteArray()); out.flush() } catch (_: Exception) {}
            }
        }
        fun finish() {
            logcat.destroy()
            keys?.destroy()
            try { out.close() } catch (_: Exception) {}
        }

        thread(name = "logcat-watcher") {
            try {
                logcat.inputStream.bufferedReader().useLines { lines ->
                    for (line in lines) {
                        // Our own app and Shizuku also mention screenshots in their logs.
                        if (line.contains("securesnap", true) || line.contains("Secure Snap") || line.contains("shizuku", true)) continue
                        trigger("log")
                    }
                }
            } catch (_: Exception) {
            } finally {
                finish()
            }
        }
        if (keys != null) {
            thread(name = "key-watcher") {
                try {
                    // Hardware screenshot combo on any brand: power and volume down held together.
                    var powerDown = 0L
                    var volumeDown = 0L
                    keys.inputStream.bufferedReader().useLines { lines ->
                        for (line in lines) {
                            val down = line.endsWith(" DOWN")
                            val up = line.endsWith(" UP")
                            if (!down && !up) continue
                            val t = System.currentTimeMillis()
                            when {
                                line.contains("KEY_POWER") -> powerDown = if (down) t else 0L
                                line.contains("KEY_VOLUMEDOWN") -> volumeDown = if (down) t else 0L
                            }
                            if (down && powerDown != 0L && volumeDown != 0L && Math.abs(powerDown - volumeDown) < KEY_COMBO_MS) {
                                trigger("keys")
                            }
                        }
                    }
                } catch (_: Exception) {
                }
            }
        }
        return pipe[0]
    }

    override fun stopLogcat() {
        logcatProc?.destroy()
        logcatProc = null
        keysProc?.destroy()
        keysProc = null
    }

    private fun allowProtected(builder: Any) {
        runCatching {
            builder.javaClass.methods.first { it.name == "setAllowProtected" }.invoke(builder, true)
        }.onFailure { android.util.Log.w("SecureSnap", "setAllowProtected unavailable: $it; methods=" + builder.javaClass.methods.map { m -> m.name }.filter { n -> n.startsWith("set") }) }
    }

    private fun toSoftwareBitmap(screenshotHardwareBuffer: Any): Bitmap {
        val hardware = screenshotHardwareBuffer.javaClass.getMethod("asBitmap").invoke(screenshotHardwareBuffer) as Bitmap
        return hardware.copy(Bitmap.Config.ARGB_8888, false)
            ?: throw IllegalStateException("Could not copy the screenshot into memory")
    }

    private companion object {
        const val TRIGGER_COOLDOWN_MS = 3000L
        const val KEY_COMBO_MS = 700L
    }
}
