package com.zeshan.securesnap

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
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
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import rikka.shizuku.Shizuku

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

    private val binderReceived = Shizuku.OnBinderReceivedListener { scope.launch { refresh() } }
    private val binderDead = Shizuku.OnBinderDeadListener { scope.launch { refresh() } }
    private val permissionResult = Shizuku.OnRequestPermissionResultListener { _, _ -> scope.launch { refresh() } }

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
            Shizuku.addBinderReceivedListenerSticky(binderReceived)
            Shizuku.addBinderDeadListener(binderDead)
            Shizuku.addRequestPermissionResultListener(permissionResult)
            listening = true
        }
        refresh()
        return START_STICKY
    }

    override fun onDestroy() {
        if (listening) {
            Shizuku.removeBinderReceivedListener(binderReceived)
            Shizuku.removeBinderDeadListener(binderDead)
            Shizuku.removeRequestPermissionResultListener(permissionResult)
        }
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
            if (watchJob == null) startWatching()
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
                                if (line.startsWith("SNAP_TRIGGER")) {
                                    Log.i(TAG, "Trigger received: $line")
                                    scope.launch { onScreenshotDetected(svc) }
                                }
                            }
                        }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.e(TAG, "watch error", e)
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
        try {
            val secure = withContext(Dispatchers.IO) { runCatching { svc.isTopWindowSecure }.getOrDefault(false) }
            if (!secure) {
                Log.i(TAG, "Top window is not secure, skipping")
                return
            }
            delay(300)
            SnapNotifier.show(applicationContext, SnapClient.snap(applicationContext))
        } catch (e: Exception) {
            Log.e(TAG, "auto-capture failed", e)
        } finally {
            capturing = false
        }
    }

    private fun buildNotification(): Notification {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "Screenshot watcher", NotificationManager.IMPORTANCE_LOW),
        )
        val status = SnapClient.status()
        val (title, text, tapIntent) = when {
            state == State.Active ->
                Triple("Secure Snap is watching", "Take a screenshot normally — protected screens are captured automatically", Intent(this, MainActivity::class.java))
            status == SnapClient.Status.NeedsPermission ->
                Triple("Shizuku permission needed", "Tap to open Secure Snap and allow it", Intent(this, MainActivity::class.java))
            status == SnapClient.Status.ShizukuMissing ->
                Triple("Waiting for Shizuku", "Tap to open Shizuku. Watching resumes once it's running", SnapClient.shizukuIntent(this))
            else ->
                Triple("Secure Snap is starting", "Connecting to Shizuku…", Intent(this, MainActivity::class.java))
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
            .addAction(Notification.Action.Builder(null, "Turn off", stop).build())
            .build()
    }

    enum class State { Off, Waiting, Active }

    companion object {
        private const val TAG = "SecureSnap"
        // Extended regex for logcat -e, matched on every tag. OPPO logs SCREEN_SHOT, Xiaomi logs GlobalScreenshot,
        // AOSP/Pixel and most others log a Screenshot class; Samsung also has SmartCapture. The helper also
        // reports the power + volume-down key combo, so brands that log nothing readable still work.
        private const val TRIGGER = "SCREEN_SHOT|SCREENSHOT|[Ss]creen[Ss]hot|[Ss]martCapture"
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
                SnapClient.Status.ShizukuMissing -> SnapClient.shizukuIntent(context)
                SnapClient.Status.NeedsPermission -> Intent(context, MainActivity::class.java)
                SnapClient.Status.Ready -> null
            }
        }
    }
}
