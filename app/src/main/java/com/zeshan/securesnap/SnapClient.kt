package com.zeshan.securesnap

import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.DeadObjectException
import android.os.IBinder
import android.os.ParcelFileDescriptor
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import rikka.shizuku.Shizuku
import kotlin.coroutines.resume

/** App-side access to the Shizuku capture service, plus saving the result to the gallery. */
object SnapClient {

    enum class Status { ShizukuMissing, NeedsPermission, Ready }

    /** [uri] is set only when the screenshot was saved; otherwise [message] says what went wrong. */
    data class SnapResult(val message: String, val uri: android.net.Uri? = null)

    private const val TAG = "SecureSnap"
    const val SHIZUKU_PACKAGE = "moe.shizuku.privileged.api"

    /** The connected helper, if any. Shared by manual captures and the watcher. */
    @Volatile
    var service: ICaptureService? = null
        private set

    private var connection: ServiceConnection? = null
    private val connectMutex = Mutex()

    fun status(): Status = when {
        !Shizuku.pingBinder() -> Status.ShizukuMissing
        Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED -> Status.NeedsPermission
        else -> Status.Ready
    }

    // Defined by the Shizuku manager app. Forks must keep it for client apps to work, so it finds
    // the official app and any fork alike, without relying on a package name.
    private const val SHIZUKU_API_PERMISSION = "moe.shizuku.manager.permission.API_V23"

    /** Package of the installed Shizuku app (official or a fork), or null if none is installed. */
    fun shizukuManager(context: Context): String? =
        runCatching { context.packageManager.getPermissionInfo(SHIZUKU_API_PERMISSION, 0).packageName }.getOrNull()

    /** True when a Shizuku app is installed, or a Shizuku service without an app (Sui) is running. */
    fun shizukuInstalled(context: Context): Boolean = shizukuManager(context) != null || Shizuku.pingBinder()

    /** Opens the Shizuku app, or the official one's Play Store page when none is installed. */
    fun shizukuIntent(context: Context): android.content.Intent =
        shizukuManager(context)?.let { context.packageManager.getLaunchIntentForPackage(it) }
            ?: android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse("market://details?id=$SHIZUKU_PACKAGE"))
                .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)

    private fun args(context: Context) = Shizuku.UserServiceArgs(
        ComponentName(context.packageName, CaptureService::class.java.name),
    ).daemon(false).processNameSuffix("capture").version(CaptureService.HELPER_VERSION)

    /**
     * Binds once and reuses the connection. Binding on every retry leaked one connection per
     * watcher cycle (every 3 s) because nothing called unbindUserService.
     */
    suspend fun connect(context: Context): ICaptureService = connectMutex.withLock {
        service?.takeIf { it.asBinder().pingBinder() }?.let { return@withLock it }
        val app = context.applicationContext
        if (connection != null) disconnect(app)
        try {
            withTimeout(8_000) {
                suspendCancellableCoroutine { cont ->
                    val conn = object : ServiceConnection {
                        override fun onServiceConnected(name: ComponentName, binder: IBinder) {
                            val s = ICaptureService.Stub.asInterface(binder)
                            service = s
                            if (cont.isActive) cont.resume(s)
                        }

                        override fun onServiceDisconnected(name: ComponentName) {
                            service = null
                        }
                    }
                    synchronized(this@SnapClient) {
                        connection = conn
                        Shizuku.bindUserService(args(app), conn)
                    }
                }
            }
        } catch (e: TimeoutCancellationException) {
            disconnect(app)
            throw e
        }
    }

    @Synchronized
    fun disconnect(context: Context) {
        val conn = connection ?: return
        connection = null
        service = null
        runCatching { Shizuku.unbindUserService(args(context.applicationContext), conn, false) }
    }

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    /** Seconds left before a delayed capture, or null when none is pending. Compose observes it. */
    var countdown by mutableStateOf<Int?>(null)
        private set
    private var pendingSnap: Job? = null

    /** Waits [seconds] so the user can switch apps, then captures and shows the result notification. */
    fun snapLater(context: Context, seconds: Int) {
        if (pendingSnap?.isActive == true) return
        val app = context.applicationContext
        pendingSnap = appScope.launch {
            try {
                for (left in seconds downTo 1) {
                    countdown = left
                    delay(1_000)
                }
            } finally {
                countdown = null
            }
            SnapNotifier.show(app, snap(app, "delayed"))
        }
    }

    /** Stops a delayed capture that is still counting down. */
    fun cancelSnapLater() {
        if (countdown != null) pendingSnap?.cancel()
    }

    /** Captures the screen and saves it to the selected location. Returns a message for the user. */
    suspend fun snap(context: Context, source: String = "watcher"): SnapResult = withContext(Dispatchers.IO) {
        try {
            Diagnostics.log(context, "capture start ($source)")
            when (status()) {
                Status.ShizukuMissing -> return@withContext SnapResult(context.getString(R.string.shizuku_not_running))
                Status.NeedsPermission -> return@withContext SnapResult(context.getString(R.string.shizuku_permission_missing))
                Status.Ready -> Unit
            }
            Log.i(TAG, "snap: connecting")
            val svc = connect(context)
            Log.i(TAG, "snap: connected, capturing")
            // The watcher has just checked the screen; other captures have no such record yet.
            if (source != "watcher" && Diagnostics.isOn(context)) {
                Diagnostics.keepPhoneLog(context, svc)
                runCatching { svc.inspectScreen() }.onSuccess { Diagnostics.logScreen(context, it) }
            }
            val pfd = withTimeout(15_000) { svc.capture() }
            runCatching { svc.lastCaptureInfo() }.onSuccess { Diagnostics.log(context, "capture done $it") }
            Log.i(TAG, "snap: got pipe, saving")
            // Close the pipe on every path: a leaked read end blocks the helper's writer forever.
            val saved = ParcelFileDescriptor.AutoCloseInputStream(pfd).use { input ->
                CaptureStore.save(context) { out -> input.copyTo(out) }
            }
            Log.i(TAG, "snap: saved ${saved.name}")
            Diagnostics.log(context, "saved ${saved.bytes / 1024} KB")
            val result = SnapResult(
                context.getString(R.string.saved_to, saved.name, CaptureStore.locationLabel(context)),
                saved.uri,
            )
            CaptureStatus.record(context, success = true, message = result.message)
            result
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "snap failed", e)
            Diagnostics.log(context, "capture failed: ${e.javaClass.simpleName} ${e.message}")
            if (e is DeadObjectException || e is android.os.RemoteException) {
                disconnect(context.applicationContext)
            }
            val detail = e.message ?: e.javaClass.simpleName
            val message = when {
                detail.contains("SurfaceFlinger allows secure layers only") ->
                    context.getString(R.string.error_secure_refused)
                // DRM video comes back in a buffer that only the display hardware may read.
                detail.contains("protected buffers") ->
                    context.getString(R.string.error_protected_video)
                detail.contains("did not answer the capture request") ->
                    context.getString(R.string.error_capture_timeout)
                else -> context.getString(R.string.screenshot_failed, detail)
            }
            CaptureStatus.record(context, success = false, message = message)
            SnapResult(message)
        }
    }
}
