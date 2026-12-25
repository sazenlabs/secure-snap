package com.zeshan.securesnap

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.ServiceInfo
import android.os.IBinder
import android.os.ParcelFileDescriptor
import android.os.SystemClock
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
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Foreground service that watches for the user's normal screenshot and captures secure screens.
 *
 * The user's on/off choice is stored, and only the user changes it (app, tile, widget, notification).
 * While it is on, the service waits for Shizuku and resumes by itself whenever Shizuku comes back.
 */
class LogcatWatcher : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var watchJob: Job? = null
    private var listening = false
    @Volatile private var capturing = false
    @Volatile private var lastRefusedAt = 0L

    /** Access came, went or was allowed. */
    private val accessChanged: () -> Unit = { scope.launch { refresh() } }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // Every start must reach startForeground, even one that only turns the watcher off.
        startForeground(NOTIFICATION_ID, buildNotification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        if (intent?.action == ACTION_STOP) setEnabled(this, false)
        // A null intent means the system restarted us after a kill: continue only if the user left it on.
        if (!isEnabled(this)) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (!listening) {
            HelperAccess.addListener(accessChanged)
            instance = this
            listening = true
        }
        refresh()
        return START_STICKY
    }

    override fun onDestroy() {
        if (listening) HelperAccess.removeListener(accessChanged)
        if (instance === this) instance = null
        watchJob?.cancel()
        watchJob = null
        // Ends the logcat pipe in the helper, which unblocks the reader.
        runCatching { SnapClient.service?.stopLogcat() }
        scope.cancel()
        setState(this, State.Off)
        super.onDestroy()
    }

    /** Starts watching when Shizuku is usable, otherwise shows the waiting state. */
    private fun refresh() {
        if (!isEnabled(this)) return
        if (SnapClient.status() == SnapClient.Status.Ready) {
            if (watchJob?.isActive != true) startWatching()
        } else {
            watchJob?.cancel()
            watchJob = null
            setState(this, State.Waiting)
        }
    }

    private fun startWatching() {
        watchJob = scope.launch {
            while (isActive && SnapClient.status() == SnapClient.Status.Ready) {
                try {
                    val svc = SnapClient.connect(applicationContext)
                    val pfd = withContext(Dispatchers.IO) { svc.watchLogcat(TRIGGER) }
                    setState(this@LogcatWatcher, State.Active)
                    Log.i(TAG, "Watching for screenshots")
                    withContext(Dispatchers.IO) {
                        ParcelFileDescriptor.AutoCloseInputStream(pfd).bufferedReader().useLines { lines ->
                            for (line in lines) {
                                if (line.startsWith("SNAP_REFUSED")) {
                                    // Our own helper logs the same line as shell when its capture fails.
                                    // No system-app check: package visibility hides com.oplus.screenshot from
                                    // us, and a forged line could at worst show a harmless notice.
                                    val uid = line.trim().split(Regex("\\s+")).getOrNull(1)
                                    if (uid != "shell" && uid != "2000") {
                                        lastRefusedAt = SystemClock.elapsedRealtime()
                                        Diagnostics.log(applicationContext, "phone refused its own screenshot")
                                    }
                                    continue
                                }
                                if (line.startsWith("SNAP_KEYS")) {
                                    Diagnostics.log(applicationContext, "power + volume down pressed")
                                    Diagnostics.keepPhoneLog(applicationContext, svc)
                                    continue
                                }
                                if (line.startsWith("SNAP_TRIGGER")) {
                                    val parts = line.trim().split(Regex("\\s+"))
                                    val source = parts.getOrNull(1) ?: "log"
                                    val uid = parts.getOrNull(2)
                                    // A log line alone is not proof of a screenshot: any app can write
                                    // one. Only system emitters (or system apps such as vendor
                                    // screenshot services) are trusted.
                                    if (source == "log" && !isTrustedLogUid(applicationContext, uid)) {
                                        Log.i(TAG, "Ignoring log trigger from untrusted uid $uid")
                                        Diagnostics.log(applicationContext, "trigger ignored: not from a system app, tag=${parts.getOrNull(3)}")
                                        continue
                                    }
                                    Log.i(TAG, "Trigger received ($source uid=$uid)")
                                    Diagnostics.log(applicationContext, "trigger $source" + (parts.getOrNull(3)?.let { " tag=$it" } ?: ""))
                                    Diagnostics.keepPhoneLog(applicationContext, svc)
                                    scope.launch { onScreenshotDetected(svc) }
                                }
                            }
                        }
                    }
                } catch (e: TimeoutCancellationException) {
                    // Also a CancellationException, but only the helper was slow: try again, do not end the job.
                    Log.w(TAG, "the helper did not answer in time, trying again")
                    Diagnostics.log(applicationContext, "watcher: helper did not answer in time")
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.e(TAG, "watch error", e)
                    Diagnostics.log(applicationContext, "watcher error: ${e.javaClass.simpleName} ${e.message}")
                }
                // The pipe ended: Shizuku stopped (the dead listener takes over) or the helper restarted.
                setState(this@LogcatWatcher, State.Waiting)
                delay(3000)
            }
            watchJob = null
        }
    }

    private suspend fun onScreenshotDetected(svc: ICaptureService) {
        if (capturing) return
        capturing = true
        val detectedAt = SystemClock.elapsedRealtime()
        try {
            val screen = withContext(Dispatchers.IO) {
                runCatching { svc.inspectScreen() }.getOrElse { "secure=false reason=${it.javaClass.simpleName}" }
            }
            Diagnostics.logScreen(applicationContext, screen)
            val secure = screen.startsWith("secure=true")
            if (!secure) {
                Log.i(TAG, "Top window is not secure, skipping")
                // DRM video is protected without FLAG_SECURE, so the phone's own screenshot fails and
                // the user would see nothing at all. Explain it, only if that refusal was just logged.
                delay(REFUSAL_WAIT_MS)
                if (lastRefusedAt >= detectedAt - REFUSAL_WAIT_MS) {
                    Log.i(TAG, "The phone's own screenshot was refused, probably protected video")
                    SnapNotifier.show(applicationContext, SnapClient.SnapResult(getString(R.string.error_protected_video)))
                }
                return
            }
            delay(300)
            SnapNotifier.show(applicationContext, SnapClient.snap(applicationContext))
        } catch (e: Exception) {
            Log.e(TAG, "auto-capture failed", e)
            Diagnostics.log(applicationContext, "auto-capture failed: ${e.javaClass.simpleName}")
        } finally {
            capturing = false
        }
    }

    /** Numeric uids (or u0_a123 names) are trusted only when they belong to a system package. */
    private fun isTrustedLogUid(context: Context, token: String?): Boolean {
        if (token == null) return false
        val uid = parseUid(token) ?: return token in SYSTEM_USERS
        if (uid <= 1003) return true
        trustedUids[token]?.let { return it }
        val pm = context.packageManager
        val packages = pm.getPackagesForUid(uid)
        val trusted = packages?.any { pkg ->
            val info = runCatching { pm.getApplicationInfo(pkg, 0) }.getOrNull()
            info != null &&
                (info.flags and (ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP)) != 0
        } ?: false
        trustedUids[token] = trusted
        return trusted
    }

    /** logcat -v uid prints either the numeric uid or a username such as u0_a237. */
    private fun parseUid(token: String): Int? {
        token.toIntOrNull()?.let { return it }
        val match = Regex("^u(\\d+)_a(\\d+)$").find(token) ?: return null
        val user = match.groupValues[1].toInt()
        val app = match.groupValues[2].toInt()
        return user * 100_000 + 10_000 + app
    }

    private fun buildNotification(): Notification {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, getString(R.string.channel_watcher), NotificationManager.IMPORTANCE_LOW),
        )
        val status = SnapClient.status()
        val (title, text, tapIntent) = when {
            state == State.Active ->
                Triple(getString(R.string.watcher_active_title), getString(R.string.watcher_active_text), Intent(this, MainActivity::class.java))
            status == SnapClient.Status.NeedsPermission ->
                Triple(getString(HelperAccess.text(R.string.watcher_permission_title)), getString(R.string.watcher_permission_text), Intent(this, MainActivity::class.java))
            status == SnapClient.Status.NotRunning ->
                Triple(getString(HelperAccess.text(R.string.watcher_waiting_title)), getString(HelperAccess.text(R.string.watcher_waiting_text)), HelperAccess.fixIntent(this))
            else ->
                Triple(getString(R.string.watcher_starting_title), getString(HelperAccess.text(R.string.watcher_starting_text)), Intent(this, MainActivity::class.java))
        }
        val stop = PendingIntent.getService(
            this, 0,
            Intent(this, LogcatWatcher::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE,
        )
        val open = PendingIntent.getActivity(this, 0, tapIntent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        return Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_watch)
            .setContentTitle(title)
            .setContentText(text)
            .setContentIntent(open)
            .setOngoing(true)
            .addAction(Notification.Action.Builder(null, getString(R.string.action_turn_off), stop).build())
            .build()
    }

    enum class State { Off, Waiting, Active }

    companion object {
        private const val TAG = "SecureSnap"
        /** Cached decision for numeric log uids; package flags do not change while we run. */
        private val trustedUids = java.util.concurrent.ConcurrentHashMap<String, Boolean>()
        /** Usernames logcat prints for OS daemons (apps print numbers or u0_a123). */
        private val SYSTEM_USERS = setOf(
            "root", "system", "shell", "radio", "graphics", "media", "audioserver", "cameraserver",
            "bluetooth", "wifi", "nfc", "keystore", "netd", "zygote", "surfaceflinger", "installd", "logd",
        )
        // Extended regex for logcat -e, matched on every tag. Each part must record a screenshot being taken;
        // never match the bare word "screenshot", because every brand also logs it for other reasons.
        // Stock Android and Samsung 14-17: "Processing screenshot data", once per screenshot. OPPO:
        // takeScreenshot, "start screenshot: #<id>", SCREEN_SHOT (keep the ": #", Samsung logs
        // "ColorFade start screenshot" when the screen turns off). Xiaomi: takeScreenshot. The helper also reports the
        // power + volume-down key combo, so brands that log none of these still work with the buttons.
        private const val TRIGGER =
            "Processing screenshot data|takeScreenshot|start screenshot: #|SCREEN_SHOT|" + CaptureService.CAPTURE_REFUSED
        private const val REFUSAL_WAIT_MS = 600L
        private const val ACTION_STOP = "com.zeshan.securesnap.STOP_WATCHER"
        private const val CHANNEL_ID = "watcher"
        private const val NOTIFICATION_ID = 2
        private const val PREFS = "settings"
        private const val KEY_ENABLED = "watcher_enabled"

        /** What the watcher is doing right now; Compose screens recompose when it changes. */
        var state by mutableStateOf(State.Off)
            private set

        val running get() = state != State.Off

        private fun setState(service: LogcatWatcher, new: State) {
            if (state == new) return
            state = new
            Diagnostics.log(service, "watcher $new")
            service.getSystemService(NotificationManager::class.java).let {
                if (new != State.Off) it.notify(NOTIFICATION_ID, service.buildNotification())
            }
            WatcherTileService.refresh(service)
            WatcherWidget.refresh(service)
        }

        /** The user's choice. Only start/stop/toggle change it; nothing turns it back on by itself. */
        fun isEnabled(context: Context) =
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_ENABLED, false)

        private fun setEnabled(context: Context, enabled: Boolean) {
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_ENABLED, enabled).apply()
            WatcherTileService.refresh(context)
            WatcherWidget.refresh(context)
        }

        fun start(context: Context) {
            setEnabled(context, true)
            context.startForegroundService(Intent(context, LogcatWatcher::class.java))
        }

        fun stop(context: Context) {
            setEnabled(context, false)
            context.stopService(Intent(context, LogcatWatcher::class.java))
        }

        private var instance: LogcatWatcher? = null

        /** The user switched between our own helper and Shizuku. */
        fun accessChanged() {
            val watcher = instance ?: return
            // Start over: the running job may still be waiting for an answer from the way just left.
            watcher.watchJob?.cancel()
            watcher.watchJob = null
            setState(watcher, State.Waiting)
            watcher.refresh()
        }

        /** After a reboot or app update: brings the watcher back only if the user left it on. */
        fun resumeIfEnabled(context: Context) {
            if (isEnabled(context)) context.startForegroundService(Intent(context, LogcatWatcher::class.java))
        }

        /**
         * Tile and widget entry point. Returns where to send the user when the watcher was just
         * turned on but can't run yet (Shizuku stopped or permission missing), otherwise null.
         */
        fun toggle(context: Context): Intent? {
            if (isEnabled(context)) {
                stop(context)
                return null
            }
            start(context)
            return when (SnapClient.status()) {
                SnapClient.Status.NotRunning -> HelperAccess.fixIntent(context)
                SnapClient.Status.NeedsPermission -> Intent(context, MainActivity::class.java)
                SnapClient.Status.Ready -> null
            }
        }
    }
}
