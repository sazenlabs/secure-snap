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
    @Volatile private var captureInfo = "none"
    @Volatile private var capturePath = "?"
    /** Whether Android says the picture held protected content, which also covers a protected view in a normal window. */
    @Volatile private var captureHasSecure = "unknown"

    override fun destroy() {
        // exitProcess does not reap children; logcat/getevent would keep running as shell.
        stopLogcat()
        runCatching { Runtime.getRuntime().exec(arrayOf("pkill", "-f", "logcat -v uid -T")).waitFor() }
        runCatching { Runtime.getRuntime().exec(arrayOf("pkill", "-f", "getevent -l")).waitFor() }
        exitProcess(0)
    }

    override fun stopShizuku(): Boolean {
        val servers = java.io.File("/proc").listFiles().orEmpty().mapNotNull { it.name.toIntOrNull() }.filter { pid ->
            runCatching { java.io.File("/proc/$pid/cmdline").readText().substringBefore('\u0000') }.getOrNull() == "shizuku_server"
        }
        if (servers.isEmpty()) return false
        servers.forEach(android.os.Process::killProcess)
        // Without Shizuku nobody would end this process. Answer first.
        kotlin.concurrent.thread {
            Thread.sleep(200)
            destroy()
        }
        return true
    }

    override fun capture(): ParcelFileDescriptor {
        val started = android.os.SystemClock.elapsedRealtime()
        capturePath = "?"
        captureHasSecure = "unknown"
        captureInfo = "failed"
        val bitmap = try {
            if (Build.VERSION.SDK_INT >= 34) captureWithScreenCapture() else captureWithSurfaceControl()
        } catch (e: InvocationTargetException) {
            throw IllegalStateException("Capture failed: ${e.targetException}")
        } catch (e: ReflectiveOperationException) {
            throw IllegalStateException("Capture API not found on this Android version: $e")
        }
        captureInfo = runCatching {
            "path=$capturePath ms=${android.os.SystemClock.elapsedRealtime() - started} " +
                "size=${bitmap.width}x${bitmap.height} black=${blackPercent(bitmap)}% secureContent=$captureHasSecure"
        }.getOrDefault("path=$capturePath")
        val pipe = ParcelFileDescriptor.createReliablePipe()
        thread(name = "snap-writer") {
            try {
                ParcelFileDescriptor.AutoCloseOutputStream(pipe[1]).use { out ->
                    if (!bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)) {
                        throw IllegalStateException("Could not encode the screenshot")
                    }
                }
            } catch (e: Exception) {
                runCatching { pipe[1].closeWithError(e.message ?: "Screenshot encoding failed") }
            } finally {
                bitmap.recycle()
            }
        }
        return pipe[0]
    }

    /** Android 14+: capture through system_server so the secure-layer uid check passes. */
    private fun captureWithScreenCapture(): Bitmap {
        // Hidden API policy is stricter on newer releases; exempt the packages we reflect into
        // before loading anything (same mechanism as HiddenApiBypass, without the dependency).
        exemptHiddenApis()
        val screenCapture = Class.forName("android.window.ScreenCapture")

        // Android 17: IWindowManager.screenCapture(ScreenCaptureParams, IScreenCaptureCallback).
        val params = runCatching { buildParams() }.getOrNull()
        if (params != null && hasScreenCaptureBinder()) {
            capturePath = "wm-callback"
            return captureWithCallback(params)
        }

        // Android 17 also keeps the old path, renamed to ScreenCaptureInternal.
        if (runCatching { Class.forName(INTERNAL_CLASS) }.isSuccess) {
            capturePath = "wm-internal"
            return captureWithInternalApi()
        }

        // Direct ScreenCapture.capture() (needs ApplicationSharedMemory, so usually fails in a helper).
        if (params != null) {
            capturePath = "params"
            return captureWithParamsApi(screenCapture, params)
        }

        val listener = createCaptureListener(screenCapture)
        val args = buildCaptureArgs()
        capturePath = "wm"
        val wms = runCatching { captureThroughWindowManager(args, listener) }
            .onFailure { android.util.Log.w("SecureSnap", "WMS capture failed: $it") }
        val buffer = when {
            wms.getOrNull() != null -> wms.getOrNull()
            // HyperOS (Xiaomi 14, Android 15) refuses in system_server without calling the listener.
            // Do not fall back to the direct call: from the shell uid it only returns black.
            wms.exceptionOrNull() is CaptureRefused -> throw IllegalStateException(REFUSED_MESSAGE)
            // Only if the window manager has no captureDisplay at all.
            else -> runCatching { capturePath = "direct"; captureDirect(screenCapture, args, listener) }
                .onFailure { android.util.Log.w("SecureSnap", "direct capture failed: $it") }
                .getOrNull()
        } ?: throw IllegalStateException("The system returned no screenshot (the screen may be off or locked)")
        return toSoftwareBitmap(buffer)
    }

    private class CaptureRefused : IllegalStateException(REFUSED_MESSAGE)

    /**
     * SynchronousScreenCaptureListener.getBuffer() waits 8 s by itself when the system never answers,
     * which is what HyperOS does for protected windows. Wait for it on a side thread for a short time.
     */
    private fun readBufferQuickly(listener: Any): Any {
        val result = java.util.concurrent.atomic.AtomicReference<Any?>()
        val abandoned = java.util.concurrent.atomic.AtomicBoolean(false)
        val done = java.util.concurrent.CountDownLatch(1)
        thread(name = "snap-wait", isDaemon = true) {
            val buffer = runCatching { readBuffer(listener) }.getOrNull()
            if (abandoned.get()) {
                runCatching { buffer?.javaClass?.getMethod("close")?.invoke(buffer) }
            } else {
                result.set(buffer)
            }
            done.countDown()
        }
        val answered = done.await(QUICK_WAIT_MS, java.util.concurrent.TimeUnit.MILLISECONDS)
        if (!answered) {
            abandoned.set(true)
            android.util.Log.w("SecureSnap", "no capture answer within $QUICK_WAIT_MS ms, system refused")
            throw CaptureRefused()
        }
        return result.get()
            ?: throw IllegalStateException("The system returned no screenshot (the screen may be off or locked)")
    }

    /**
     * Android 17 ScreenCaptureParams. Constructor order (verified on API 37):
     * (displayId, secureContentPolicy, pixelFormat, captureMode, protectedContentPolicy,
     * useDisplayInstallationOrientation, preserveDisplayColors, includeSystemOverlays).
     */
    private fun buildParams(): Any {
        val paramsClass = Class.forName(PARAMS_CLASS)
        val ctor = paramsClass.getDeclaredConstructor(
            Int::class.javaPrimitiveType, Int::class.javaPrimitiveType, Int::class.javaPrimitiveType,
            Int::class.javaPrimitiveType, Int::class.javaPrimitiveType,
            Boolean::class.javaPrimitiveType, Boolean::class.javaPrimitiveType, Boolean::class.javaPrimitiveType,
        ).apply { isAccessible = true }
        return ctor.newInstance(
            0, // displayId
            1, // SECURE_CONTENT_POLICY_CAPTURE
            android.graphics.PixelFormat.RGBA_8888,
            0, // CAPTURE_MODE_NONE
            1, // PROTECTED_CONTENT_POLICY_CAPTURE
            false, // useDisplayInstallationOrientation
            true, // preserveDisplayColors
            true, // includeSystemOverlays
        )
    }

    private fun hasScreenCaptureBinder(): Boolean = runCatching {
        windowManager().javaClass.methods.any { it.name == "screenCapture" && it.parameterCount == 2 }
    }.getOrDefault(false)

    /** Android 17: system_server does the capture and reports back through a Binder callback. */
    private fun captureWithCallback(params: Any): Bitmap {
        val service = windowManager()
        val method = service.javaClass.methods
            .first { it.name == "screenCapture" && it.parameterCount == 2 }
        val latch = java.util.concurrent.CountDownLatch(1)
        val delivered = java.util.concurrent.atomic.AtomicBoolean(false)
        var result: Any? = null
        var failure = 0
        val binder = CaptureCallback(
            onResult = {
                if (delivered.compareAndSet(false, true)) {
                    result = it
                    latch.countDown()
                } else {
                    closeBufferQuietly(it)
                }
            },
            onFailure = {
                if (delivered.compareAndSet(false, true)) {
                    failure = it
                    latch.countDown()
                }
            },
        )
        // The binder signature needs IScreenCaptureCallback, and Parcel.writeStrongInterface needs
        // an IInterface whose asBinder() returns the real Binder that system_server will call back.
        val callbackInterface = Class.forName("android.window.IScreenCaptureCallback")
        val callback = java.lang.reflect.Proxy.newProxyInstance(
            callbackInterface.classLoader,
            arrayOf(callbackInterface),
        ) { _, method, _ ->
            if (method.name == "asBinder") binder else null
        }
        method.invoke(service, params, callback)

        // The client gives up at 15 s; answer with the helper's own reason before that.
        if (!latch.await(12, java.util.concurrent.TimeUnit.SECONDS)) {
            throw IllegalStateException(
                "The system did not answer the capture request within 12 s (the screen may be locked or off)",
            )
        }

        val outcome = result
            ?: throw IllegalStateException("ScreenCapture failed (error code $failure)")
        val buffer = outcome.javaClass.getMethod("getHardwareBuffer").invoke(outcome)
            ?: throw IllegalStateException("The system returned no screenshot (the screen may be off or locked)")
        android.util.Log.i("SecureSnap", "used IWindowManager.screenCapture")
        return hardwareBufferToBitmap(buffer)
    }

    /** A result that arrives after the timeout still owns a HardwareBuffer; release it. */
    private fun closeBufferQuietly(result: Any?) {
        if (result == null) return
        runCatching {
            val buffer = result.javaClass.getMethod("getHardwareBuffer").invoke(result)
            (buffer as? android.hardware.HardwareBuffer)?.close()
        }
    }

    /** IScreenCaptureCallback.onSuccess(ScreenCaptureResult) / onFailure(int). */
    private class CaptureCallback(
        private val onResult: (Any?) -> Unit,
        private val onFailure: (Int) -> Unit,
    ) : android.os.Binder() {

        init {
            attachInterface(null, DESCRIPTOR)
        }

        override fun onTransact(code: Int, data: android.os.Parcel, reply: android.os.Parcel?, flags: Int): Boolean {
            if (code == 1 || code == 2) {
                val start = data.dataPosition()
                val enforced = runCatching { data.enforceInterface(DESCRIPTOR) }.isSuccess
                if (!enforced) data.setDataPosition(start)
                try {
                    // AIDL order: onSuccess(ScreenCaptureResult) is code 1, onFailure(int) is code 2.
                    if (code == 1) readResult(data) else onFailure(data.readInt())
                } catch (e: Exception) {
                    android.util.Log.w("SecureSnap", "callback parse failed: $e")
                    onFailure(-1)
                }
                return true
            }
            return super.onTransact(code, data, reply, flags)
        }

        private fun readResult(data: android.os.Parcel) {
            val cls = Class.forName("android.window.ScreenCapture\$ScreenCaptureResult")
            val start = data.dataPosition()
            val creator = runCatching { cls.getField("CREATOR").get(null) }.getOrNull()
            val typed = runCatching {
                android.os.Parcel::class.java
                    .getMethod("readTypedObject", android.os.Parcelable.Creator::class.java)
                    .invoke(data, creator)
            }.getOrNull()
            if (typed != null) {
                onResult(typed)
                return
            }
            data.setDataPosition(start)
            onResult(data.readParcelable<android.os.Parcelable>(cls.classLoader))
        }

        private companion object {
            const val DESCRIPTOR = "android.window.IScreenCaptureCallback"
        }
    }

    /**
     * Android 17: IWindowManager.captureDisplay(displayId, ScreenCaptureInternal.DisplayCaptureArgs,
     * ScreenCaptureInternal.ScreenCaptureListener). The classes were moved and renamed, but this is
     * still the binder path where system_server performs the capture.
     */
    private fun captureWithInternalApi(): Bitmap {
        val internalClass = Class.forName(INTERNAL_CLASS)
        val builderClass = Class.forName("android.window.ScreenCaptureInternal\$DisplayCaptureArgs\$Builder")
        val token = Class.forName("android.view.SurfaceControl").getMethod("getInternalDisplayToken").invoke(null)
            ?: throw IllegalStateException("No internal display token")
        val builder = builderClass.getDeclaredConstructor(IBinder::class.java)
            .apply { isAccessible = true }.newInstance(token)
        setBoolean(builder, "setCaptureSecureLayers", true)
        setBoolean(builder, "setAllowProtected", true)
        val args = builderClass.methods.first { it.name == "build" && it.parameterCount == 0 }.invoke(builder)

        val listener = internalClass.getMethod("createSyncCaptureListener").invoke(null)
            ?: throw IllegalStateException("No synchronous capture listener")
        val service = windowManager()
        val captureDisplay = service.javaClass.methods
            .first { it.name == "captureDisplay" && it.parameterCount == 3 }
        captureDisplay.invoke(service, 0, args, listener)
        val buffer = readBuffer(listener)
        android.util.Log.i("SecureSnap", "used ScreenCaptureInternal API")
        return toSoftwareBitmap(buffer)
    }

    /** WindowManagerGlobal is not usable from a Shizuku helper on 17; go through ServiceManager. */
    private fun windowManager(): Any {
        val binder = Class.forName("android.os.ServiceManager")
            .getMethod("getService", String::class.java).invoke(null, "window") as? IBinder
            ?: throw IllegalStateException("window service is not available")
        return Class.forName("android.view.IWindowManager\$Stub")
            .getMethod("asInterface", IBinder::class.java).invoke(null, binder)
            ?: throw IllegalStateException("IWindowManager is not available")
    }

    /** Last resort on 17: the direct call needs ApplicationSharedMemory, so it normally fails. */
    private fun captureWithParamsApi(screenCapture: Class<*>, params: Any): Bitmap {
        val capture = screenCapture.methods.first { it.name == "capture" && it.parameterCount == 3 }
        val receiverInterface = Class.forName("android.os.OutcomeReceiver")
        val latch = java.util.concurrent.CountDownLatch(1)
        var result: Any? = null
        var error: Any? = null
        val receiver = java.lang.reflect.Proxy.newProxyInstance(
            receiverInterface.classLoader,
            arrayOf(receiverInterface),
        ) { _, method, args ->
            when (method.name) {
                "onResult" -> result = args?.getOrNull(0)
                "onError" -> error = args?.getOrNull(0)
            }
            latch.countDown()
            null
        }
        val executor = java.util.concurrent.Executor { it.run() }
        capture.invoke(null, params, executor, receiver)
        latch.await(15, java.util.concurrent.TimeUnit.SECONDS)
        val outcome = result
            ?: throw IllegalStateException(
                "ScreenCapture.capture returned no result" + if (error != null) " (error code $error)" else "",
            )
        val buffer = outcome.javaClass.getMethod("getHardwareBuffer").invoke(outcome)
            ?: throw IllegalStateException("The system returned no screenshot (the screen may be off or locked)")
        return hardwareBufferToBitmap(buffer)
    }

    private fun hardwareBufferToBitmap(buffer: Any): Bitmap {
        val hardware = buffer as android.hardware.HardwareBuffer
        try {
            val wrapped = android.graphics.Bitmap.wrapHardwareBuffer(hardware, null)
                ?: throw IllegalStateException("Could not wrap the screenshot buffer")
            try {
                return wrapped.copy(Bitmap.Config.ARGB_8888, false)
                    ?: throw IllegalStateException("Could not copy the screenshot into memory")
            } finally {
                wrapped.recycle()
            }
        } finally {
            hardware.close()
        }
    }

    /**
     * ScreenCapture.CaptureArgs.Builder on Android 14-16. Android 17 may hide or move the
     * nested builder, so try the known names, then discover whatever builder the class has.
     */
    private fun buildCaptureArgs(): Any {
        val known = listOf(
            "android.window.ScreenCapture\$CaptureArgs\$Builder",
            "android.window.ScreenCapture\$DisplayCaptureArgs\$Builder",
            "android.window.ScreenCapture\$ScreenshotArgs\$Builder",
            "android.window.ScreenCapture\$Builder",
        )
        val tried = mutableListOf<String>()
        for (name in known) {
            val builderClass = runCatching { Class.forName(name) }.getOrNull() ?: continue
            tried += name
            buildWith(builderClass)?.let {
                android.util.Log.i("SecureSnap", "capture args via $name")
                return it
            }
        }

        // Last resort: whatever nested class of ScreenCapture can build capture arguments.
        val outer = runCatching { Class.forName("android.window.ScreenCapture") }.getOrNull()
        val nested = runCatching {
            outer?.declaredClasses?.filter {
                it.simpleName.contains("Builder") && it.name.contains("Capture")
            }?.map { it.name } ?: emptyList()
        }.getOrDefault(emptyList())
        for (name in nested) {
            val builderClass = runCatching { Class.forName(name) }.getOrNull() ?: continue
            tried += name
            buildWith(builderClass)?.let {
                android.util.Log.i("SecureSnap", "capture args via discovered $name")
                return it
            }
        }
        throw IllegalStateException(
            "No capture-args builder found on this Android version. Tried: " +
                (tried + nested).distinct().joinToString(),
        )
    }

    private fun buildWith(builderClass: Class<*>): Any? {
        val builder = newBuilder(builderClass) ?: return null
        setBoolean(builder, "setCaptureSecureLayers", true)
        setBoolean(builder, "setAllowProtected", true)
        return runCatching {
            builderClass.methods.first { it.name == "build" && it.parameterCount == 0 }.invoke(builder)
        }.getOrNull()
    }

    private fun newBuilder(builderClass: Class<*>): Any? {
        runCatching {
            builderClass.getDeclaredConstructor().apply { isAccessible = true }.newInstance()
        }.getOrNull()?.let { return it }
        // DisplayCaptureArgs.Builder (and some builds of CaptureArgs.Builder) take a display token.
        return runCatching {
            val token = Class.forName("android.view.SurfaceControl")
                .getMethod("getInternalDisplayToken").invoke(null)
            builderClass.getDeclaredConstructor(IBinder::class.java)
                .apply { isAccessible = true }.newInstance(token)
        }.getOrNull()
    }

    private fun setBoolean(target: Any, name: String, value: Boolean) {
        runCatching {
            target.javaClass.methods.first { it.name == name && it.parameterCount == 1 }.invoke(target, value)
        }.onFailure {
            android.util.Log.w("SecureSnap", "$name unavailable: $it")
        }
    }

    private fun createCaptureListener(screenCapture: Class<*>): Any {
        runCatching {
            screenCapture.getDeclaredMethod("createSyncCaptureListener")
                .apply { isAccessible = true }.invoke(null)
        }.getOrNull()?.let { return it }

        // The nested listener classes move between releases; discover them instead of naming them.
        val nested = runCatching { screenCapture.declaredClasses.map { it.name } }
            .getOrElse {
                android.util.Log.w("SecureSnap", "cannot list ScreenCapture classes: $it")
                emptyList()
            }
        for (name in nested.filter { it.contains("Listener", true) }) {
            val cls = runCatching { Class.forName(name) }.getOrNull() ?: continue
            runCatching {
                cls.getDeclaredConstructor().apply { isAccessible = true }.newInstance()
            }.getOrNull()?.let {
                android.util.Log.i("SecureSnap", "capture listener via $name")
                return it
            }
        }

        val named = runCatching {
            Class.forName("android.window.ScreenCapture\$SynchronousScreenCaptureListener")
                .getDeclaredConstructor().apply { isAccessible = true }.newInstance()
        }.getOrNull()
        if (named != null) return named

        logScreenCaptureApi(screenCapture, nested)
        throw IllegalStateException(
            "No capture listener found on this Android version. ScreenCapture classes: $nested",
        )
    }

    /** Writes the real API surface to logcat so the next build can target it. */
    private fun logScreenCaptureApi(screenCapture: Class<*>, nested: List<String>) {
        runCatching {
            screenCapture.declaredMethods.forEach {
                android.util.Log.i("SecureSnap", "SC method: $it")
            }
            screenCapture.declaredFields.forEach { field ->
                val value = runCatching {
                    if (java.lang.reflect.Modifier.isStatic(field.modifiers)) {
                        field.isAccessible = true
                        field.get(null)?.toString()
                    } else null
                }.getOrNull()
                android.util.Log.i("SecureSnap", "SC field: ${field.name} = $value")
            }
            nested.forEach { name ->
                val cls = runCatching { Class.forName(name) }.getOrNull() ?: return@forEach
                cls.declaredConstructors.forEach {
                    android.util.Log.i("SecureSnap", "$name ctor: $it")
                }
                cls.declaredMethods.forEach {
                    android.util.Log.i("SecureSnap", "$name method: $it")
                }
                cls.declaredFields.forEach { field ->
                    val value = runCatching {
                        if (java.lang.reflect.Modifier.isStatic(field.modifiers)) {
                            field.isAccessible = true
                            field.get(null)?.toString()
                        } else null
                    }.getOrNull()
                    android.util.Log.i("SecureSnap", "$name field: ${field.name} = $value")
                }
            }
            android.util.Log.i(
                "SecureSnap",
                "OutcomeReceiver interface: " + runCatching {
                    Class.forName("android.os.OutcomeReceiver").isInterface
                }.getOrDefault(false),
            )
            val wm = Class.forName("android.view.WindowManagerGlobal")
                .getMethod("getWindowManagerService").invoke(null)
            wm.javaClass.methods.filter { it.name.contains("capture", true) }.forEach {
                android.util.Log.i("SecureSnap", "WMS method: $it")
            }
        }.onFailure {
            android.util.Log.w("SecureSnap", "API dump failed: $it")
        }
    }

    /** The path that works on 14+: system_server performs the capture, so the uid check passes. */
    private fun captureThroughWindowManager(args: Any, listener: Any): Any? {
        val service = Class.forName("android.view.WindowManagerGlobal")
            .getMethod("getWindowManagerService").invoke(null)
        val method = service.javaClass.methods
            .firstOrNull { it.name == "captureDisplay" && it.parameterCount == 3 } ?: return null
        method.invoke(service, 0, args, listener)
        return readBufferQuickly(listener)
    }

    /** Fallback if the binder proxy disappears: call ScreenCapture.captureDisplay directly. */
    private fun captureDirect(screenCapture: Class<*>, args: Any, listener: Any): Any? {
        val method = screenCapture.methods
            .firstOrNull { it.name == "captureDisplay" && it.parameterCount == 2 } ?: return null
        // It takes DisplayCaptureArgs, not the CaptureArgs the window manager takes.
        val wanted = method.parameterTypes[0]
        val directArgs = if (wanted.isInstance(args)) args else {
            val builder = Class.forName(wanted.name + "\$Builder")
            buildWith(builder) ?: throw IllegalStateException("Cannot build ${wanted.name}")
        }
        method.invoke(null, directArgs, listener)
        return readBufferQuickly(listener)
    }

    private fun readBuffer(listener: Any): Any {
        val nested = runCatching {
            Class.forName("android.window.ScreenCapture\$SynchronousScreenCaptureListener")
                .getMethod("getBuffer").invoke(listener)
        }.getOrNull()
        if (nested != null) return nested
        return runCatching { listener.javaClass.getMethod("getBuffer").invoke(listener) }.getOrNull()
            ?: throw IllegalStateException("The system returned no screenshot (the screen may be off or locked)")
    }

    private fun exemptHiddenApis() {
        runCatching {
            val vmRuntime = Class.forName("dalvik.system.VMRuntime")
            val runtime = vmRuntime.getDeclaredMethod("getRuntime").invoke(null)
            vmRuntime.getDeclaredMethod("setHiddenApiExemptions", Array<String>::class.java)
                .invoke(runtime, arrayOf("Landroid/window/", "Landroid/view/"))
        }.onFailure {
            android.util.Log.w("SecureSnap", "hidden API exemption unavailable: $it")
        }
    }

    /** Android 12 to 13: SurfaceControl.captureDisplay with DisplayCaptureArgs. */
    private fun captureWithSurfaceControl(): Bitmap {
        capturePath = "surface-control"
        exemptHiddenApis()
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
                "The system refused to capture this screen. SurfaceFlinger allows secure layers only " +
                    "for the system and graphics uids or apps holding CAPTURE_BLACKOUT_CONTENT (signature " +
                    "permission). Android 12-13 have no system-server proxy for this request, so the shell " +
                    "user (uid ${android.os.Process.myUid()}) cannot pass - and root is uid 0, which is not " +
                    "on that allowlist either. Use Android 14+, or an LSPosed/Magisk module that removes " +
                    "FLAG_SECURE before the app renders.",
            )
        return toSoftwareBitmap(buffer)
    }

    override fun isTopWindowSecure(): Boolean = inspectScreen().startsWith("secure=true")

    override fun inspectScreen(): String {
        val focusOutput = runDumpsys("dumpsys", "window") ?: return "secure=false reason=no-window-dump"
        val focus = Regex("mCurrentFocus=Window\\{(\\S+) \\S+ ([^/}\\s]+)").find(focusOutput)
            ?: return "secure=false reason=no-focused-window"
        val focusedId = focus.groupValues[1]
        val focusedWindow = focus.groupValues[2]
        // The screenshot preview takes focus for some seconds (stock Android: ScreenshotUI,
        // ScreenshotAnimation; Samsung: SmartCapture). The app the user is capturing is then the focused
        // app underneath it.
        val preview = focusedWindow.startsWith("Screenshot") || focusedWindow == "SmartCapture"
        val focusedPackage = if (preview) {
            Regex("mFocusedApp=ActivityRecord\\{\\S+ \\S+ ([^/}\\s]+)")
                .find(focusOutput)?.groupValues?.get(1) ?: return "secure=false reason=no-app-under-preview"
        } else {
            focusedWindow
        }

        val windowsOutput = runDumpsys("dumpsys", "window", "windows") ?: return "secure=false reason=no-windows-dump"
        // Split into window blocks so a "fl=" line from another window cannot be misattributed.
        val blocks = windowsOutput.split(Regex("(?m)^\\s*Window #")).drop(1)
        fun packageOf(block: String) = Regex("(?m)\\bpackage=([^\\s]+)").find(block)?.groupValues?.get(1)
        fun secureWindowOf(packageName: String?) = packageName != null && blocks.any { block ->
            val flags = Regex("(?m)^\\s*fl=([^\\n]*)").find(block)?.groupValues?.get(1) ?: return@any false
            packageOf(block) == packageName && hasSecureFlag(flags)
        }
        val secure = secureWindowOf(focusedPackage)
        // Diagnostics only: a focused window whose title is not its package name (a popup, for example)
        // is judged not secure above. Report what its real owner looks like, without the title itself.
        val owner = if (preview) focusedPackage else {
            blocks.firstOrNull { it.substringBefore('\n').contains("Window{$focusedId ") }?.let(::packageOf)
        }
        val kind = when {
            preview -> "preview"
            owner == focusedPackage -> "app"
            else -> "other-title"
        }
        val visible = blocks.filter { it.contains("isVisible=true") }.mapNotNull { block ->
            val name = packageOf(block)?.takeIf { it != "com.android.systemui" } ?: return@mapNotNull null
            val type = Regex("\\bty=(\\w+)").find(block)?.groupValues?.get(1) ?: "?"
            val flags = Regex("(?m)^\\s*fl=([^\\n]*)").find(block)?.groupValues?.get(1).orEmpty()
            "app=$name $type " + if (hasSecureFlag(flags)) "secure" else "normal"
        }.distinct().take(8)
        return "secure=$secure focus=$kind ownerSecure=${secureWindowOf(owner)} app=${owner ?: "unknown"}\n" +
            "windows: " + visible.joinToString("; ").ifEmpty { "unknown" }
    }

    override fun lastCaptureInfo(): String = captureInfo

    override fun deviceDetails(): String {
        fun prop(name: String) = runCommand("getprop", name)?.trim().orEmpty()
        val lines = mutableListOf<String>()
        lines += "Build: ${prop("ro.build.display.id")} (${prop("ro.build.version.incremental")}), patch ${prop("ro.build.version.security_patch")}"
        listOf(
            "HyperOS" to "ro.mi.os.version.name", "MIUI" to "ro.miui.ui.version.name",
            "One UI" to "ro.build.version.oneui", "ColorOS" to "ro.build.version.oplusrom",
        ).forEach { (label, name) -> prop(name).takeIf { it.isNotEmpty() }?.let { lines += "$label: $it" } }

        return lines.joinToString("\n")
    }

    override fun screenshotLog(sinceMillis: Long): String {
        val since = "%d.%03d".format(sinceMillis / 1000, sinceMillis % 1000)
        val out = mutableListOf<String>()
        var last = ""
        var repeats = 0
        fun flush() {
            if (repeats > 0) out[out.lastIndex] = "${out.last()} (x${repeats + 1})"
            repeats = 0
        }
        // logcat aborts on "(?i)", so the cases are spelled out.
        runCommand("logcat", "-d", "-v", "uid", "-T", since, "-e", "[Ss]creen_?[Ss]hot|SCREEN_?SHOT|[Cc]apture|CAPTURE|FB is protected")
            ?.lineSequence()?.forEach { line ->
                val (uid, tag) = uidAndTag(line) ?: return@forEach
                if (tag.contains("SecureSnap") || uid == "shell" || uid == "2000") return@forEach
                // Normal apps can write anything; keep them out unless the tag is about screenshots.
                val system = uid.toIntOrNull()?.let { it < 10_000 } ?: !Regex("u\\d+_.*").matches(uid)
                if (!system && !tag.contains("screenshot", true)) return@forEach
                val parts = line.trim().split(Regex("\\s+"), limit = 7)
                val message = maskMessage(parts[6].substringAfter(':', ""))
                // Many system lines only mention a screenshot app by name; masked, they say nothing.
                if (!USEFUL.containsMatchIn(message)) return@forEach
                val text = "$uid $tag: $message"
                if (text == last) {
                    repeats++
                } else {
                    flush()
                    last = text
                    out += "${parts[0]} ${parts[1]} $text"
                }
            }
        flush()
        // A binder call carries about 1 MB at most; the report shows far less anyway.
        return out.takeLast(100).joinToString("\n")
    }

    /** Keeps the words of [SAFE_WORDS] and turns names, numbers, paths and all other text into "_". */
    private fun maskMessage(message: String): String =
        message.trim().take(300).split(Regex("\\s+")).joinToString(" ") { token ->
            val word = token.trim('.', ',', ':', ';', '!', '(', ')', '[', ']', '"')
            if (word.any { !it.isLetter() && it != '_' && it != '\'' }) return@joinToString "_"
            val pieces = word.replace(Regex("([a-z])([A-Z])"), "$1 $2").split(' ', '_').filter { it.isNotEmpty() }
            if (pieces.isNotEmpty() && pieces.all { it.lowercase() in SAFE_WORDS }) word else "_"
        }.replace(Regex("_( _)+"), "_").take(120)

    /** -v uid format: <date> <time> <uid|name> <pid> <tid> <prio> <tag>: <message> */
    private fun uidAndTag(line: String): Pair<String, String>? {
        val parts = line.trim().split(Regex("\\s+"), limit = 7)
        if (parts.size < 7) return null
        val tag = parts[6].substringBefore(':').trim().replace(Regex("\\s+"), "_")
        // Some system tags name the app they are about (MIUI: "SmartPower.com.example.bank/10214").
        val namesApp = Regex("\\w+\\.\\w+").containsMatchIn(tag) && !tag.contains("screenshot", true)
        return parts[2] to if (namesApp) "(names-an-app)" else tag.take(40)
    }

    /** Samples a grid, so a black picture can be recognised without looking at what it shows. */
    private fun blackPercent(bitmap: Bitmap): Int {
        val grid = 40
        var black = 0
        for (x in 0 until grid) for (y in 0 until grid) {
            val pixel = bitmap.getPixel((x * 2 + 1) * bitmap.width / (grid * 2), (y * 2 + 1) * bitmap.height / (grid * 2))
            if ((pixel shr 16 and 0xff) < 12 && (pixel shr 8 and 0xff) < 12 && (pixel and 0xff) < 12) black++
        }
        return black * 100 / (grid * grid)
    }

    /** Runs a dumpsys command with stderr merged so a large error stream cannot block it. */
    private fun runDumpsys(vararg command: String): String? = runCommand(*command)

    private fun runCommand(vararg command: String): String? = runCatching {
        val process = ProcessBuilder(*command).redirectErrorStream(true).start()
        val text = process.inputStream.bufferedReader().readText()
        process.waitFor()
        text
    }.getOrNull()

    override fun watchLogcat(grepPattern: String): ParcelFileDescriptor {
        stopLogcat()
        // These outlive their helper when the app is killed (e.g. during an update); clear those first.
        runCatching { Runtime.getRuntime().exec(arrayOf("pkill", "-f", "logcat -v uid -T")).waitFor() }
        runCatching { Runtime.getRuntime().exec(arrayOf("pkill", "-f", "getevent -l")).waitFor() }
        // Reliable pipe: a dead reader makes the writer throw instead of blocking forever.
        val pipe = ParcelFileDescriptor.createReliablePipe()
        val out = ParcelFileDescriptor.AutoCloseOutputStream(pipe[1])
        // Start from "now" so screenshots already in the log buffer can't trigger a capture.
        val now = System.currentTimeMillis()
        val since = "%d.%03d".format(now / 1000, now % 1000)
        // All tags: each brand logs its screenshot under a different one. The app only sees SNAP_TRIGGER
        // lines. -v uid makes the emitter's uid part of each line so the app can reject third-party apps.
        val logcat = Runtime.getRuntime().exec(arrayOf("logcat", "-v", "uid", "-T", since, "-e", grepPattern))
        val keys = runCatching { Runtime.getRuntime().exec(arrayOf("getevent", "-l")) }.getOrNull()
        logcatProc = logcat
        keysProc = keys

        var lastTrigger = 0L
        fun trigger(source: String, detail: String? = null) {
            synchronized(out) {
                val t = System.currentTimeMillis()
                if (t - lastTrigger < TRIGGER_COOLDOWN_MS) return
                lastTrigger = t
                val line = if (detail == null) "SNAP_TRIGGER $source" else "SNAP_TRIGGER $source $detail"
                try { out.write("$line\n".toByteArray()); out.flush() } catch (_: Exception) {}
            }
        }
        fun finish() {
            logcat.destroy()
            keys?.destroy()
            try { out.close() } catch (_: Exception) {}
        }

        thread(name = "logcat-watcher") {
            val matcher = runCatching { Regex(grepPattern) }.getOrNull()
            try {
                logcat.inputStream.bufferedReader().useLines { lines ->
                    for (line in lines) {
                        // logcat prints "--------- beginning of ..." headers even with -e.
                        if (line.startsWith("---------")) continue
                        // Our own app and Shizuku also mention screenshots in their logs.
                        if (line.contains("securesnap", true) || line.contains("Secure Snap") || line.contains("shizuku", true)) continue
                        // adbd echoes adb commands (including test probes) as shell; never a screenshot.
                        if (line.contains("adbd", true)) continue
                        // Saving a capture makes MediaProvider/MediaStore log its path, and the
                        // notification says "Screenshot taken". Both match the trigger regex and
                        // used to start an endless capture loop. They are never screenshot events.
                        if (line.contains("Pictures/Screenshots", true) ||
                            line.contains("MediaProvider", true) ||
                            line.contains("MediaStore", true) ||
                            line.contains("Secure_", true) ||
                            line.contains("NotificationService", true) ||
                            line.contains("NotificationManager", true) ||
                            line.contains("SensorFeature", true) ||
                            line.contains("screenshot_info", true) ||
                            line.contains("ImeScreenshot", true) ||
                            // ColorOS logs this on every switch between the home screen and an app.
                            line.contains("WallpaperController", true) ||
                            // Samsung logs this for internal window snapshots, not for the user's screenshot.
                            line.contains("takeScreenshotToTargetWindow") ||
                            line.contains(".screenshot", true)
                        ) continue
                        // -e filters most lines, but re-check so headers or unrelated lines never trigger.
                        if (matcher != null && !matcher.containsMatchIn(line)) continue
                        // -v uid format: <date> <time> <uid|name> <pid> <tid> <prio> <tag>: <message>
                        val uid = line.trim().split(Regex("\\s+")).getOrNull(2) ?: "?"
                        // Not a screenshot event: the phone's own screenshot was refused (DRM video).
                        if (line.contains(CAPTURE_REFUSED)) {
                            synchronized(out) {
                                try { out.write("SNAP_REFUSED $uid\n".toByteArray()); out.flush() } catch (_: Exception) {}
                            }
                            continue
                        }
                        android.util.Log.i("SecureSnap", "log trigger: " + line.trim().take(240))
                        trigger("log", "$uid ${uidAndTag(line)?.second ?: "?"}")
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
                        for (raw in lines) {
                            // getevent pads each line with spaces.
                            val line = raw.trimEnd()
                            val down = line.endsWith(" DOWN")
                            val up = line.endsWith(" UP")
                            if (!down && !up) continue
                            val t = System.currentTimeMillis()
                            when {
                                line.contains("KEY_POWER") -> powerDown = if (down) t else 0L
                                line.contains("KEY_VOLUMEDOWN") -> volumeDown = if (down) t else 0L
                            }
                            if (down && powerDown != 0L && volumeDown != 0L && Math.abs(powerDown - volumeDown) < KEY_COMBO_MS) {
                                // For the log: says the buttons were pressed even if a log line triggered first.
                                synchronized(out) {
                                    try { out.write("SNAP_KEYS\n".toByteArray()); out.flush() } catch (_: Exception) {}
                                }
                                // Fallback for brands whose log line we do not know. Most phones log the
                                // screenshot within a second, and that line must stay the only trigger there.
                                thread(name = "key-fallback", isDaemon = true) {
                                    Thread.sleep(KEY_FALLBACK_MS)
                                    if (synchronized(out) { lastTrigger } < t) trigger("keys")
                                }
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
        runCatching {
            captureHasSecure = screenshotHardwareBuffer.javaClass.getMethod("containsSecureLayers")
                .invoke(screenshotHardwareBuffer).toString()
        }
        val hardware = screenshotHardwareBuffer.javaClass.getMethod("asBitmap").invoke(screenshotHardwareBuffer) as Bitmap
        return try {
            hardware.copy(Bitmap.Config.ARGB_8888, false)
                ?: throw IllegalStateException("Could not copy the screenshot into memory")
        } finally {
            hardware.recycle()
        }
    }

    companion object {
        /**
         * Reads the "fl=" value of a dumpsys window block. Most phones print flag names; Samsung (One UI 9)
         * prints one hex number instead, where FLAG_SECURE is a bit.
         */
        fun hasSecureFlag(flags: String): Boolean {
            if (Regex("(^|\\s)SECURE(\\s|$)").containsMatchIn(flags)) return true
            val number = flags.trim().removePrefix("0x").substringBefore(' ').toLongOrNull(16) ?: return false
            return number and android.view.WindowManager.LayoutParams.FLAG_SECURE.toLong() != 0L
        }

        /** Bump whenever this file changes; Shizuku keeps the old helper across app updates otherwise. */
        const val HELPER_VERSION = 26

        /** Normal captures answer in well under a second; HyperOS never answers for protected windows. */
        private const val QUICK_WAIT_MS = 3000L
        private const val REFUSED_MESSAGE =
            "This phone's system refused to capture the protected screen. " +
                "Some phone makers (for example Xiaomi with HyperOS) block this, and Secure Snap cannot get around it."

        /** Android logs this when a screenshot tool gets no picture; the watcher's pattern includes it. */
        const val CAPTURE_REFUSED = "Failed to generate screen capture"

        private val USEFUL = Regex("(?i)screen_?shot|capture|protected|denied|refused|secure")

        /** The only words of the phone's own log that may appear in a report. Add none that could name an app or person. */
        private val SAFE_WORDS = (
            "a an and any are at be by can can't cannot could couldn't did didn't do does for from has have in is it no " +
                "not of off on or the to was with without screen shot screenshot screenshots capture captures captured " +
                "capturing display displays layer layers secure protected window windows task data image bitmap buffer " +
                "buffers fb surface content blackout policy permission denied allowed disallowed refused blocked blank black " +
                "empty null true false error exception fail failed failure success generate generated process processing " +
                "take taken taking start started starting stop stopped finish finished finishing end begin save saved saving " +
                "request requested response result callback listener animation preview trigger type source target full " +
                "partial global key chord power volume down up gesture attempting attempt invalid timeout timed out " +
                "on's system user service handle handling show hide dismiss"
            ).split(' ').toSet()

        private const val INTERNAL_CLASS = "android.window.ScreenCaptureInternal"
        private const val PARAMS_CLASS = "android.window.ScreenCapture\$ScreenCaptureParams"
        // One screenshot writes several lines (and the key combo) within about half a second. Keep this
        // short: it also drops real screenshots taken in quick succession.
        private const val TRIGGER_COOLDOWN_MS = 1500L
        // Android takes a screenshot when the two buttons go down within 150 ms. Much longer would also
        // match "turn the volume down, then switch the screen off".
        private const val KEY_COMBO_MS = 200L
        private const val KEY_FALLBACK_MS = 1000L
    }
}
