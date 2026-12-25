package com.zeshan.securesnap

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorSpace
import android.graphics.PixelFormat
import android.graphics.Rect
import android.hardware.HardwareBuffer
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import android.os.Binder
import android.os.Build
import android.os.IBinder
import android.os.Parcel
import android.os.ParcelFileDescriptor
import android.os.Parcelable
import android.os.SystemClock
import android.system.Os
import android.util.Log
import android.view.Surface
import java.io.File
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Method
import java.lang.reflect.Proxy
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlin.system.exitProcess

/**
 * The screen recorder, in its own Shizuku user-service process (shell user), so a crash or a memory
 * problem here never stops the watcher. Secure layers are captured, protected (DRM) content never is.
 */
class RecorderService : IRecorderService.Stub() {

    @Volatile private var phase = "idle"
    @Volatile private var startedAt = 0L
    @Volatile private var endedAt = 0L
    @Volatile private var frames = 0
    @Volatile private var fps = 0
    @Volatile private var reason = ""
    @Volatile private var lowestMb = 0L
    @Volatile private var detail = ""
    @Volatile private var finished: CountDownLatch? = null
    @Volatile private var reports: WindowReports? = null

    override fun destroy() {
        askStop("user")
        runCatching { finished?.await(4, TimeUnit.SECONDS) }
        reports?.kill()
        exitProcess(0)
    }

    @Synchronized
    override fun start(output: ParcelFileDescriptor, fps: Int, maxSeconds: Int) {
        try {
            check(phase != "recording" && phase != "finishing") { "busy: a recording is already running" }
            check(Build.VERSION.SDK_INT >= 34) { "unsupported: recording needs Android 14 or newer" }
            val memory = availableMb()
            check(memory >= RESERVE_MB + START_EXTRA_MB) { "memory_start: only $memory MB of memory free" }
            check(freeStorage(output) >= MIN_FREE_BYTES) { "storage: not enough free storage" }
            lowestMb = memory
        } catch (e: Exception) {
            runCatching { output.close() }
            throw e
        }
        this.fps = fps.coerceIn(SLOWEST_FPS, 30)
        frames = 0
        reason = ""
        detail = ""
        startedAt = SystemClock.elapsedRealtime()
        endedAt = 0L
        phase = "recording"
        val latch = CountDownLatch(1)
        finished = latch
        reports?.kill()
        thread(name = "recorder") { run(output, maxSeconds, latch) }
    }

    override fun stop() = askStop("user")

    override fun status(): String {
        val elapsed = if (startedAt == 0L) 0L else (if (endedAt != 0L) endedAt else SystemClock.elapsedRealtime()) - startedAt
        return "$phase|$elapsed|$frames|$fps|$reason|$lowestMb|$detail"
    }

    /** The first reason wins. */
    @Synchronized
    private fun askStop(why: String) {
        if (reason.isEmpty() && phase == "recording") reason = why
    }

    private val stopAsked get() = reason.isNotEmpty()

    private fun note(e: Throwable) {
        val cause = if (e is InvocationTargetException) e.targetException else e
        detail = cause.toString().replace('|', '/').replace('\n', ' ').take(200)
        Log.w(TAG, "recorder: $detail")
    }

    private fun run(output: ParcelFileDescriptor, maxSeconds: Int, latch: CountDownLatch) {
        var encoder: Encoder? = null
        var saved = false
        val collector = WindowReports().also { reports = it }
        try {
            exemptHiddenApis()
            val screen = Screen()
            record(screen, output, maxSeconds) { shot ->
                val target = encoder ?: Encoder(output, shot.buffer.width, shot.buffer.height, fps).also { encoder = it }
                target.draw(shot)
            }
        } catch (e: Refused) {
            note(e)
            askStop("refused")
        } catch (e: Throwable) {
            note(e)
            askStop("error")
        } finally {
            askStop("error")
            endedAt = SystemClock.elapsedRealtime()
            phase = "finishing"
            try {
                encoder?.let {
                    saved = it.finish()
                    it.error?.let(::note)
                }
            } catch (e: Throwable) {
                note(e)
            }
            runCatching { output.close() }
            Log.i(TAG, "recorder: ended reason=$reason frames=$frames saved=$saved lowestMb=$lowestMb")
            phase = if (saved) "done" else "failed"
            latch.countDown()
            // Keep Android collecting a little longer so the last pictures are freed.
            collector.stopAfter(REPORTS_AFTER_MS)
        }
    }

    private fun record(screen: Screen, file: ParcelFileDescriptor, maxSeconds: Int, draw: (Shot) -> Unit) {
        val storage = StorageCheck(file)
        val memory = MemoryGuard()
        var nextDue = System.nanoTime()
        var failures = 0
        while (!stopAsked) {
            val now = SystemClock.elapsedRealtime()
            if (now - startedAt >= maxSeconds * 1000L) {
                askStop("limit")
                break
            }
            storage.check(now)
            memory.check(now)
            if (stopAsked) break
            if (memory.paused) {
                Thread.sleep(100)
                nextDue = System.nanoTime()
                continue
            }
            val wait = nextDue - System.nanoTime()
            if (wait > 0) {
                Thread.sleep((wait / 1_000_000).coerceIn(1L, 100L))
                continue
            }
            // Fixed due times; a late frame moves the schedule instead of causing a burst.
            nextDue = maxOf(nextDue + 1_000_000_000L / fps, System.nanoTime())
            val shot = try {
                screen.grab { stopAsked } ?: break
            } catch (e: Refused) {
                throw e
            } catch (e: Exception) {
                note(e)
                if (++failures > MAX_SKIPPED) askStop("capture_failed")
                continue
            }
            failures = 0
            try {
                // DRM video on the screen makes the whole picture protected. It is never recorded.
                if (shot.buffer.usage and HardwareBuffer.USAGE_PROTECTED_CONTENT != 0L) {
                    askStop("protected")
                    break
                }
                draw(shot)
                frames++
            } finally {
                shot.buffer.close()
            }
        }
    }

    private inner class StorageCheck(private val file: ParcelFileDescriptor) {
        private var last = 0L
        fun check(now: Long) {
            if (now - last < 2_000) return
            last = now
            if (freeStorage(file) < MIN_FREE_BYTES) askStop("storage")
        }
    }

    /**
     * Memory is a saw-tooth (system_server frees the pictures every few seconds), so one dip below the
     * reserve means nothing; only staying low, or getting close to empty, does.
     */
    private inner class MemoryGuard {
        var paused = false
            private set
        private var last = 0L
        private var lowSince = 0L
        private var pausedSince = 0L
        private var holdUntil = 0L

        fun check(now: Long) {
            if (now - last < 500) return
            last = now
            val free = availableMb()
            if (free < lowestMb) lowestMb = free
            if (paused) {
                if (free > RESERVE_MB) {
                    paused = false
                    lowSince = 0L
                    holdUntil = now + SETTLE_MS
                } else if (now - pausedSince >= MAX_PAUSE_MS) {
                    askStop("memory")
                }
                return
            }
            if (free < CRITICAL_MB) {
                paused = true
                pausedSince = now
                slowDown()
                return
            }
            if (free >= RESERVE_MB) {
                lowSince = 0L
                return
            }
            if (lowSince == 0L) lowSince = now
            if (now - lowSince < LOW_FOR_MS || now < holdUntil) return
            if (!slowDown()) askStop("memory")
            lowSince = 0L
            holdUntil = now + SETTLE_MS
        }

        private fun slowDown(): Boolean {
            val next = when {
                fps > 15 -> 15
                fps > SLOWEST_FPS -> SLOWEST_FPS
                else -> return false
            }
            fps = next
            Log.i(TAG, "recorder: memory low, now $next fps")
            return true
        }
    }

    private fun availableMb(): Long = runCatching {
        File("/proc/meminfo").useLines { lines ->
            lines.first { it.startsWith("MemAvailable:") }.filter(Char::isDigit).toLong() / 1024
        }
    }.getOrDefault(Long.MAX_VALUE)

    private fun freeStorage(fd: ParcelFileDescriptor): Long = runCatching {
        val stat = Os.fstatvfs(fd.fileDescriptor)
        stat.f_bavail * stat.f_frsize
    }.getOrDefault(Long.MAX_VALUE)

    private fun exemptHiddenApis() {
        runCatching {
            val vmRuntime = Class.forName("dalvik.system.VMRuntime")
            val runtime = vmRuntime.getDeclaredMethod("getRuntime").invoke(null)
            vmRuntime.getDeclaredMethod("setHiddenApiExemptions", Array<String>::class.java)
                .invoke(runtime, arrayOf("Landroid/window/", "Landroid/view/", "Landroid/os/"))
        }.onFailure { Log.w(TAG, "hidden API exemption unavailable: $it") }
    }

    /**
     * Every captured picture stays in system_server until it collects garbage. Asking it for window
     * reports back to back makes that happen every few seconds. The output is thrown away.
     */
    private class WindowReports {
        @Volatile private var deadline = Long.MAX_VALUE
        @Volatile private var process: Process? = null

        init {
            thread(name = "recorder-reports", isDaemon = true) {
                val nowhere = File("/dev/null")
                while (SystemClock.elapsedRealtime() < deadline) {
                    val began = SystemClock.elapsedRealtime()
                    try {
                        val running = ProcessBuilder("dumpsys", "window", "windows")
                            .redirectOutput(nowhere).redirectError(nowhere).start()
                        process = running
                        if (!running.waitFor(5, TimeUnit.SECONDS)) running.destroyForcibly()
                    } catch (e: Exception) {
                        Log.w(TAG, "window report failed: $e")
                    }
                    // A command that fails at once must not spin.
                    if (SystemClock.elapsedRealtime() - began < 20) Thread.sleep(200)
                }
            }
        }

        fun stopAfter(millis: Long) {
            deadline = minOf(deadline, SystemClock.elapsedRealtime() + millis)
        }

        fun kill() {
            deadline = 0L
            process?.destroy()
        }
    }

    private class Shot(val buffer: HardwareBuffer, val colorSpace: ColorSpace?)

    private class Refused : IllegalStateException("The system did not answer the capture request")

    /** Where one capture's answer arrives. An answer that comes too late still has its buffer closed. */
    private class Mailbox {
        private val done = CountDownLatch(1)
        private var shot: Shot? = null
        private var error: Throwable? = null
        private var closed = false

        @Synchronized
        fun deliver(result: Shot?, failure: Throwable?) {
            if (closed || done.count == 0L) {
                result?.buffer?.close()
                return
            }
            shot = result
            error = failure
            done.countDown()
        }

        /** True when an answer arrived; false when the time is up or [stop] said so. */
        fun await(millis: Long, stop: () -> Boolean): Boolean {
            val end = SystemClock.elapsedRealtime() + millis
            while (!done.await(20, TimeUnit.MILLISECONDS)) {
                if (stop() || SystemClock.elapsedRealtime() >= end) break
            }
            return synchronized(this) {
                val answered = done.count == 0L
                if (!answered) closed = true
                answered
            }
        }

        @Synchronized
        fun take(): Shot = shot ?: throw error ?: IllegalStateException("The system returned no picture")
    }

    /** One display capture at a time, through the window manager. Reflection is resolved once. */
    private class Screen {
        private val windowManager: Any
        private val method: Method
        private val request: (Mailbox) -> Unit
        private val newApi: Boolean
        private val waiter by lazy { Executors.newCachedThreadPool { Thread(it, "recorder-wait").apply { isDaemon = true } } }

        init {
            val binder = Class.forName("android.os.ServiceManager")
                .getMethod("getService", String::class.java).invoke(null, "window") as IBinder
            windowManager = Class.forName("android.view.IWindowManager\$Stub")
                .getMethod("asInterface", IBinder::class.java).invoke(null, binder)!!
            val modern = windowManager.javaClass.methods.firstOrNull { it.name == "screenCapture" && it.parameterCount == 2 }
            newApi = modern != null
            method = modern ?: windowManager.javaClass.methods
                .first { it.name == "captureDisplay" && it.parameterCount == 3 }
            request = if (newApi) callbackRequest() else listenerRequest()
        }

        /** Null when [stop] became true while waiting. */
        fun grab(stop: () -> Boolean): Shot? {
            val box = Mailbox()
            request(box)
            val limit = if (newApi) NEW_API_WAIT_MS else OLD_API_WAIT_MS
            if (box.await(limit, stop)) return box.take()
            if (stop()) return null
            // HyperOS never answers for protected windows.
            if (!newApi) throw Refused()
            throw IllegalStateException("No capture answer within $limit ms")
        }

        /** Android 17: screenCapture(ScreenCaptureParams, IScreenCaptureCallback). */
        private fun callbackRequest(): (Mailbox) -> Unit {
            val int = Int::class.javaPrimitiveType
            val bool = Boolean::class.javaPrimitiveType
            val params = Class.forName("android.window.ScreenCapture\$ScreenCaptureParams")
                .getDeclaredConstructor(int, int, int, int, int, bool, bool, bool)
                .apply { isAccessible = true }
                .newInstance(
                    0, // displayId
                    1, // SECURE_CONTENT_POLICY_CAPTURE
                    PixelFormat.RGBA_8888,
                    0, // CAPTURE_MODE_NONE
                    // PROTECTED_CONTENT_POLICY_CAPTURE, the only value that works on the OPPO: REDACT (0) fails
                    // every capture, and THROW_EXCEPTION (2) crashed system_server. Never try 2 again.
                    // DRM video is kept out by the protected-buffer check in record().
                    1,
                    false, // useDisplayInstallationOrientation
                    true, // preserveDisplayColors
                    true, // includeSystemOverlays
                )
            val callbackClass = Class.forName("android.window.IScreenCaptureCallback")
            val resultClass = Class.forName("android.window.ScreenCapture\$ScreenCaptureResult")
            val creator = resultClass.getField("CREATOR").get(null) as Parcelable.Creator<*>
            val getBuffer = resultClass.getMethod("getHardwareBuffer")
            return { box ->
                val binder = Callback(box, creator, getBuffer)
                val callback = Proxy.newProxyInstance(callbackClass.classLoader, arrayOf(callbackClass)) { _, m, _ ->
                    if (m.name == "asBinder") binder else null
                }
                method.invoke(windowManager, params, callback)
            }
        }

        private class Callback(
            private val box: Mailbox,
            private val creator: Parcelable.Creator<*>,
            private val getBuffer: Method,
        ) : Binder() {
            init {
                attachInterface(null, DESCRIPTOR)
            }

            override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
                // onSuccess(ScreenCaptureResult) is 1, onFailure(int) is 2.
                if (code != 1 && code != 2) return super.onTransact(code, data, reply, flags)
                try {
                    data.enforceInterface(DESCRIPTOR)
                    if (code == 1) {
                        val buffer = getBuffer.invoke(data.readTypedObject(creator)) as HardwareBuffer
                        box.deliver(Shot(buffer, null), null)
                    } else {
                        box.deliver(null, IllegalStateException("Capture failed, error code ${data.readInt()}"))
                    }
                } catch (e: Exception) {
                    box.deliver(null, e)
                }
                return true
            }

            private companion object {
                const val DESCRIPTOR = "android.window.IScreenCaptureCallback"
            }
        }

        /** Android 14 to 16: captureDisplay(displayId, CaptureArgs, ScreenCaptureListener). */
        private fun listenerRequest(): (Mailbox) -> Unit {
            val screenCapture = Class.forName("android.window.ScreenCapture")
            val builderClass = Class.forName("android.window.ScreenCapture\$CaptureArgs\$Builder")
            val builder = builderClass.getDeclaredConstructor().apply { isAccessible = true }.newInstance()
            // Allow protected content stays off, so DRM video is never recorded.
            builderClass.methods.first { it.name == "setCaptureSecureLayers" }.invoke(builder, true)
            val args = builderClass.methods.first { it.name == "build" && it.parameterCount == 0 }.invoke(builder)
            val create = screenCapture.getDeclaredMethod("createSyncCaptureListener").apply { isAccessible = true }
            var getBuffer: Method? = null
            return { box ->
                val listener = create.invoke(null)!!
                val read = getBuffer ?: listener.javaClass.getMethod("getBuffer")
                    .apply { isAccessible = true }.also { getBuffer = it }
                method.invoke(windowManager, 0, args, listener)
                waiter.execute {
                    try {
                        val result = read.invoke(listener) ?: throw IllegalStateException("The system returned no picture")
                        val type = result.javaClass
                        val buffer = type.getMethod("getHardwareBuffer").invoke(result) as HardwareBuffer
                        val colors = runCatching { type.getMethod("getColorSpace").invoke(result) as ColorSpace }.getOrNull()
                        box.deliver(Shot(buffer, colors), null)
                    } catch (e: Throwable) {
                        box.deliver(null, e)
                    }
                }
            }
        }
    }

    /** H.264 into an MP4 on the app's file. The size is fixed by the first picture. */
    private class Encoder(output: ParcelFileDescriptor, screenWidth: Int, screenHeight: Int, rate: Int) {
        private val codec: MediaCodec
        private val surface: Surface
        private val muxer: MediaMuxer
        private val width: Int
        private val height: Int
        private val target = Rect()
        private val drain: Thread
        @Volatile private var abandoned = false
        @Volatile private var muxing = false
        @Volatile private var written = 0
        @Volatile var error: Throwable? = null
            private set

        init {
            val widest = minOf(MAX_WIDTH, screenWidth)
            var chosen: Triple<MediaCodec, Int, Int>? = null
            var failure: Exception? = null
            for (wanted in listOf(widest, 720, 540, 480).filter { it <= widest }.distinct()) {
                val w = wanted / 16 * 16
                val h = (screenHeight.toLong() * w / screenWidth).toInt() / 16 * 16
                val format = MediaFormat.createVideoFormat(MIME, w, h).apply {
                    setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
                    setInteger(MediaFormat.KEY_BIT_RATE, 8_000_000)
                    setInteger(MediaFormat.KEY_FRAME_RATE, rate)
                    setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
                }
                val candidate = MediaCodec.createEncoderByType(MIME)
                try {
                    candidate.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                    chosen = Triple(candidate, w, h)
                    break
                } catch (e: Exception) {
                    failure = e
                    candidate.release()
                }
            }
            val (made, w, h) = chosen ?: throw IllegalStateException("No video encoder for this screen size: $failure")
            codec = made
            width = w
            height = h
            surface = codec.createInputSurface()
            codec.start()
            muxer = MediaMuxer(output.fileDescriptor, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            drain = thread(name = "recorder-drain", isDaemon = true) { drainLoop() }
        }

        fun draw(shot: Shot) {
            error?.let { throw IllegalStateException("The video encoder failed: $it") }
            val bitmap = Bitmap.wrapHardwareBuffer(shot.buffer, shot.colorSpace)
                ?: throw IllegalStateException("Could not wrap the picture")
            try {
                // Letterbox, in case the screen was rotated after the recording began.
                val scale = minOf(width.toFloat() / bitmap.width, height.toFloat() / bitmap.height)
                var w = (bitmap.width * scale).toInt()
                var h = (bitmap.height * scale).toInt()
                // Rounding to multiples of 16 must not leave thin black edges.
                if (width - w < 16) w = width
                if (height - h < 16) h = height
                target.set((width - w) / 2, (height - h) / 2, (width + w) / 2, (height + h) / 2)
                val canvas: Canvas = surface.lockHardwareCanvas()
                try {
                    canvas.drawColor(Color.BLACK)
                    canvas.drawBitmap(bitmap, null, target, null)
                } finally {
                    surface.unlockCanvasAndPost(canvas)
                }
            } finally {
                bitmap.recycle()
            }
        }

        private fun drainLoop() {
            try {
                val info = MediaCodec.BufferInfo()
                var track = -1
                while (!abandoned) {
                    val index = codec.dequeueOutputBuffer(info, 100_000)
                    if (index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                        track = muxer.addTrack(codec.outputFormat)
                        muxer.start()
                        muxing = true
                    } else if (index >= 0) {
                        val data = codec.getOutputBuffer(index)!!
                        if (info.size > 0 && muxing && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0) {
                            muxer.writeSampleData(track, data, info)
                            written++
                        }
                        codec.releaseOutputBuffer(index, false)
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return
                    }
                }
            } catch (e: Exception) {
                error = e
            }
        }

        /** Drains the encoder and closes the MP4. True when the file holds at least one frame. */
        fun finish(): Boolean {
            runCatching { codec.signalEndOfInputStream() }
            drain.join(5_000)
            if (drain.isAlive) {
                abandoned = true
                drain.join(1_000)
                Log.w(TAG, "recorder: the encoder did not finish in time")
            }
            var complete = false
            if (muxing && written > 0) {
                complete = runCatching { muxer.stop() }.onFailure { error = it }.isSuccess
            }
            runCatching { muxer.release() }
            runCatching { codec.stop() }
            runCatching { codec.release() }
            surface.release()
            return complete
        }

        private companion object {
            const val MIME = "video/avc"
            const val MAX_WIDTH = 1080
        }
    }

    companion object {
        /** Bump whenever this file changes; Shizuku keeps the old helper across app updates otherwise. */
        const val HELPER_VERSION = 2

        private const val TAG = "SecureSnap"
        /** Free memory to leave for the phone. Provisional: measured on one 11 GB phone only. */
        private const val RESERVE_MB = 1024L
        private const val START_EXTRA_MB = 700L
        private const val CRITICAL_MB = 500L
        private const val LOW_FOR_MS = 5_000L
        private const val SETTLE_MS = 6_000L
        private const val MAX_PAUSE_MS = 8_000L
        private const val SLOWEST_FPS = 10
        private const val MIN_FREE_BYTES = 200L * 1024 * 1024
        private const val MAX_SKIPPED = 3
        private const val NEW_API_WAIT_MS = 5_000L
        private const val OLD_API_WAIT_MS = 3_000L
        private const val REPORTS_AFTER_MS = 5_000L
    }
}
