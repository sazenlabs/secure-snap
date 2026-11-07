package com.zeshan.securesnap

import android.content.ComponentName
import android.content.ContentValues
import android.content.Context
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.Environment
import android.os.IBinder
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import rikka.shizuku.Shizuku
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.coroutines.resume

/** App-side access to the Shizuku capture service, plus saving the result to the gallery. */
object SnapClient {

    enum class Status { ShizukuMissing, NeedsPermission, Ready }

    /** [uri] is set only when the screenshot was saved; otherwise [message] says what went wrong. */
    data class SnapResult(val message: String, val uri: android.net.Uri? = null)

    private const val TAG = "SecureSnap"
    const val SHIZUKU_PACKAGE = "moe.shizuku.privileged.api"

    /** The connected helper, if any. Shared by manual captures and the watcher. */
    var service: ICaptureService? = null
        private set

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
    ).daemon(false).processNameSuffix("capture").version(4)

    suspend fun connect(context: Context): ICaptureService {
        service?.takeIf { it.asBinder().pingBinder() }?.let { return it }
        return withTimeout(8_000) {
            suspendCancellableCoroutine { cont ->
                val connection = object : ServiceConnection {
                    override fun onServiceConnected(name: ComponentName, binder: IBinder) {
                        val s = ICaptureService.Stub.asInterface(binder)
                        service = s
                        if (cont.isActive) cont.resume(s)
                    }

                    override fun onServiceDisconnected(name: ComponentName) {
                        service = null
                    }
                }
                Shizuku.bindUserService(args(context.applicationContext), connection)
            }
        }
    }

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    /** Waits [delayMs] (so the user can switch apps), then captures and shows the result pop-up. */
    fun snapLater(context: Context, delayMs: Long) {
        val app = context.applicationContext
        Log.i(TAG, "snapLater: scheduled in ${delayMs}ms")
        appScope.launch {
            delay(delayMs)
            Log.i(TAG, "snapLater: delay done, status=${status()}")
            SnapNotifier.show(app, snap(app))
        }
    }

    /** Captures the screen and saves it to Pictures/Screenshots. Returns a message for the user. */
    suspend fun snap(context: Context): SnapResult = withContext(Dispatchers.IO) {
        when (status()) {
            Status.ShizukuMissing -> return@withContext SnapResult("Shizuku is not running. Start it first.")
            Status.NeedsPermission -> return@withContext SnapResult("Shizuku permission not granted. Open Secure Snap and grant it.")
            Status.Ready -> Unit
        }
        try {
            Log.i(TAG, "snap: connecting")
            val svc = connect(context)
            Log.i(TAG, "snap: connected, capturing")
            val pfd = withTimeout(15_000) { svc.capture() }
            Log.i(TAG, "snap: got pipe, saving")
            val name = "Secure_" + SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date()) + ".png"
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, name)
                put(MediaStore.Images.Media.MIME_TYPE, "image/png")
                put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/Screenshots")
                put(MediaStore.Images.Media.IS_PENDING, 1)
            }
            val resolver = context.contentResolver
            val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                ?: return@withContext SnapResult("Could not create the image file.")
            try {
                resolver.openOutputStream(uri)!!.use { out ->
                    ParcelFileDescriptor.AutoCloseInputStream(pfd).use { it.copyTo(out) }
                }
                resolver.update(uri, ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }, null, null)
            } catch (e: Exception) {
                resolver.delete(uri, null, null)
                throw e
            }
            Log.i(TAG, "snap: saved $name")
            SnapResult("Saved $name to Pictures/Screenshots", uri)
        } catch (e: Exception) {
            Log.e(TAG, "snap failed", e)
            service = null
            SnapResult("Screenshot failed: ${e.message ?: e.javaClass.simpleName}")
        }
    }
}
