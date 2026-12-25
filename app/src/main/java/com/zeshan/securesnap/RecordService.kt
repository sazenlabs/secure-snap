package com.zeshan.securesnap

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.ServiceConnection
import android.content.pm.ServiceInfo
import android.os.IBinder
import android.util.Log
import android.widget.Toast
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlin.coroutines.resume

/** Foreground service that runs one recording: countdown, helper, progress and the saved file. */
class RecordService : Service() {

    /** What [RecorderService.status] reported. */
    private data class Status(
        val phase: String = "idle",
        val elapsedMs: Long = 0,
        val frames: Int = 0,
        val fps: Int = 0,
        val reason: String = "",
        val lowestMb: Long = 0,
        val detail: String = "",
    ) {
        val ended get() = phase == "done" || phase == "failed"
    }

    private class Helper(val connection: ServiceConnection) {
        var service: IRecorderService? = null
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var job: Job? = null
    private var lastStartId = 0
    private var destroyed = false
    private var countingDown = false
    /** Why the app itself asked to stop ("user" or "screen_off"), or null. */
    private var stopRequest: String? = null

    private val screenOff = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = requestStop("screen_off")
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        instance = this
        createChannels(this)
        ContextCompat.registerReceiver(
            this, screenOff, IntentFilter(Intent.ACTION_SCREEN_OFF), ContextCompat.RECEIVER_NOT_EXPORTED,
        )
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        lastStartId = startId
        // Every start must reach startForeground, even one that only stops.
        startForeground(ONGOING_ID, ongoing(currentText()), ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        val running = job?.isActive == true
        when {
            intent?.action == ACTION_STOP -> if (running) requestStop("user") else finishService()
            running -> Unit
            intent == null || Recorder.cancelRequested || Recorder.state !is Recorder.State.Countdown -> {
                Recorder.update(this, Recorder.State.Idle)
                finishService()
            }
            else -> {
                stopRequest = null
                countingDown = true
                job = scope.launch { record() }
            }
        }
        return START_NOT_STICKY
    }

    fun requestStop(why: String) {
        if (job?.isActive != true || stopRequest != null) return
        stopRequest = why
        if (countingDown) {
            job?.cancel()
        } else {
            Recorder.update(this, Recorder.State.Finishing)
            notifyOngoing(getString(R.string.rec_saving))
        }
    }

    override fun onDestroy() {
        destroyed = true
        unregisterReceiver(screenOff)
        // The cancelled job still stops the helper and keeps the video.
        scope.cancel()
        instance = null
        Recorder.update(this, Recorder.State.Idle)
        super.onDestroy()
    }

    private suspend fun record() {
        var video: CaptureStore.PendingVideo? = null
        var helper: Helper? = null
        var started = false
        var status = Status()
        var failure: String? = null
        try {
            for (left in Recorder.COUNTDOWN_SECONDS downTo 1) {
                Recorder.update(this, Recorder.State.Countdown(left))
                notifyOngoing(getString(R.string.rec_countdown, left))
                delay(1_000)
            }
            countingDown = false
            video = withContext(Dispatchers.IO) { CaptureStore.newVideo(applicationContext) }
            val link = connect().also { helper = it }
            val service = link.service ?: throw IllegalStateException(getString(HelperAccess.text(R.string.rec_error_connect)))
            if (stopRequest == null) {
                val fps = Recorder.fps(this)
                val descriptor = video!!.descriptor
                Diagnostics.log(this, "record start fps=$fps")
                withContext(Dispatchers.IO) { service.start(descriptor, fps, Recorder.MAX_SECONDS) }
                started = true
                follow(link) { status = it }
            }
        } catch (e: TimeoutCancellationException) {
            failure = getString(HelperAccess.text(R.string.rec_error_connect))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "recording failed", e)
            Diagnostics.log(this, "record failed: ${e.javaClass.simpleName} ${e.message}")
            failure = describe(e)
        } finally {
            countingDown = false
            withContext(NonCancellable) { conclude(video, helper, started, status, failure) }
        }
    }

    /** Polls the helper until it has finished the file. Throws when the helper is gone. */
    private suspend fun follow(link: Helper, report: (Status) -> Unit) {
        var shown = -1
        var stopSent = false
        var finishingPolls = 0
        while (true) {
            val service = link.service ?: throw android.os.DeadObjectException()
            if (stopRequest != null && !stopSent) {
                withContext(Dispatchers.IO) { service.stop() }
                stopSent = true
            }
            val status = withContext(Dispatchers.IO) { parse(service.status()) }
            report(status)
            if (status.ended) return
            // The helper ends at the time limit by itself; far past it, something is stuck.
            if (status.elapsedMs > (Recorder.MAX_SECONDS + 30) * 1000L) {
                throw IllegalStateException(getString(R.string.rec_error_helper))
            }
            if (status.phase == "finishing" || stopSent) {
                if (++finishingPolls > MAX_FINISHING_POLLS) throw IllegalStateException(getString(R.string.rec_error_helper))
                Recorder.update(this, Recorder.State.Finishing)
                notifyOngoing(getString(R.string.rec_saving))
            } else if (stopRequest == null) {
                val seconds = (status.elapsedMs / 1000).toInt()
                if (seconds != shown) {
                    shown = seconds
                    Recorder.update(this, Recorder.State.Recording(seconds))
                    notifyOngoing(getString(R.string.rec_recording, clock(seconds), clock(Recorder.MAX_SECONDS)))
                }
            }
            delay(POLL_MS)
        }
    }

    /** Ends every path: keeps or drops the file, tells the user, lets the helper go. */
    private suspend fun conclude(
        video: CaptureStore.PendingVideo?,
        helper: Helper?,
        started: Boolean,
        last: Status,
        failure: String?,
    ) {
        var status = last
        // The service was taken down mid-recording: ask the helper to finish, and wait for it.
        val service = helper?.service
        if (started && !status.ended && failure == null && service != null) {
            runCatching {
                withContext(Dispatchers.IO) {
                    service.stop()
                    var polls = 0
                    while (!status.ended && polls++ < MAX_FINISHING_POLLS) {
                        delay(POLL_MS)
                        status = parse(service.status())
                    }
                }
            }
        }
        if (started && !destroyed) {
            Recorder.update(this, Recorder.State.Finishing)
            notifyOngoing(getString(R.string.rec_saving))
        }
        if (video != null) {
            runCatching { video.descriptor.close() }
            val reason = if (status.reason == "user") stopRequest ?: "user" else status.reason
            if (started) {
                val rate = if (status.elapsedMs > 0) status.frames * 1000 / status.elapsedMs else 0
                Diagnostics.log(
                    this,
                    "record end phase=${status.phase} reason=$reason frames=${status.frames} " +
                        "fps=$rate lowestMb=${status.lowestMb} ${status.detail}",
                )
            }
            if (status.phase == "done" && status.frames > 0 && failure == null) {
                keep(video, reason)
            } else {
                runCatching { withContext(Dispatchers.IO) { video.discard() } }
                val message = failure ?: when {
                    !started -> null
                    reason == "refused" -> getString(R.string.rec_error_refused)
                    reason == "protected" -> getString(R.string.rec_error_protected)
                    reason == "capture_failed" -> getString(R.string.rec_error_capture)
                    reason == "memory" -> getString(R.string.rec_error_memory)
                    reason == "storage" -> getString(R.string.rec_error_storage)
                    // Stopped before the first picture: nothing went wrong.
                    stopRequest != null && status.frames == 0 -> null
                    else -> getString(R.string.rec_error_other, status.detail.ifEmpty { reason })
                }
                if (message != null) showFailure(applicationContext, message)
            }
        } else if (failure != null) {
            showFailure(applicationContext, failure)
        }
        if (helper != null) {
            // The helper keeps cleaning up memory for a few seconds after the file is done.
            if (started && status.ended && !destroyed) delay(HELPER_CLEANUP_MS)
            unbind(helper)
        }
        if (!destroyed) {
            Recorder.update(this, Recorder.State.Idle)
            finishService()
        }
    }

    private suspend fun keep(video: CaptureStore.PendingVideo, reason: String) {
        try {
            val saved = withContext(Dispatchers.IO) { video.finish() }
            val early = when (reason) {
                "memory" -> R.string.rec_stopped_memory
                "screen_off" -> R.string.rec_stopped_screen_off
                "storage" -> R.string.rec_stopped_storage
                "capture_failed" -> R.string.rec_stopped_capture_failed
                "refused" -> R.string.rec_stopped_refused
                "protected" -> R.string.rec_stopped_protected
                "error" -> R.string.rec_stopped_error
                else -> null
            }
            var text = getString(R.string.rec_saved, CaptureStore.videoLocationLabel(this), saved.name)
            if (early != null) text += " " + getString(early)
            showResult(applicationContext, getString(R.string.rec_saved_title), text)
        } catch (e: Exception) {
            Log.e(TAG, "saving the recording failed", e)
            Diagnostics.log(this, "record save failed: ${e.javaClass.simpleName} ${e.message}")
            showFailure(applicationContext, describe(e))
        }
    }

    private fun describe(e: Exception): String {
        val message = e.message ?: e.javaClass.simpleName
        return when {
            e is android.os.RemoteException -> getString(R.string.rec_error_helper)
            message.startsWith("memory_start") -> getString(R.string.rec_error_memory)
            message.startsWith("storage") -> getString(R.string.rec_error_storage)
            message.startsWith("busy") -> getString(R.string.rec_error_busy)
            message.startsWith("unsupported") -> getString(R.string.rec_error_unsupported)
            else -> getString(R.string.rec_error_other, message)
        }
    }

    private fun parse(text: String): Status {
        val parts = text.split('|', limit = 7)
        if (parts.size < 7) return Status()
        return Status(
            parts[0], parts[1].toLongOrNull() ?: 0, parts[2].toIntOrNull() ?: 0, parts[3].toIntOrNull() ?: 0,
            parts[4], parts[5].toLongOrNull() ?: 0, parts[6],
        )
    }

    private suspend fun connect(): Helper {
        var pending: Helper? = null
        try {
            return withTimeout(10_000) {
                suspendCancellableCoroutine { cont ->
                    lateinit var helper: Helper
                    val connection = object : ServiceConnection {
                        override fun onServiceConnected(name: ComponentName, binder: IBinder) {
                            helper.service = IRecorderService.Stub.asInterface(binder)
                            if (cont.isActive) cont.resume(helper)
                        }

                        override fun onServiceDisconnected(name: ComponentName) {
                            helper.service = null
                        }
                    }
                    helper = Helper(connection)
                    pending = helper
                    HelperAccess.bind(applicationContext, HelperKind.Recorder, connection)
                }
            }
        } catch (e: Exception) {
            pending?.let { unbind(it) }
            throw e
        }
    }

    /** Removing the helper calls its destroy(), which finishes any open file first. */
    private fun unbind(helper: Helper) {
        runCatching { HelperAccess.unbind(applicationContext, HelperKind.Recorder, helper.connection, true) }
    }

    private fun currentText(): String = when (val state = Recorder.state) {
        is Recorder.State.Countdown -> getString(R.string.rec_countdown, state.left)
        is Recorder.State.Recording ->
            getString(R.string.rec_recording, clock(state.seconds), clock(Recorder.MAX_SECONDS))
        else -> getString(R.string.rec_saving)
    }

    private fun ongoing(text: String): Notification {
        val stop = PendingIntent.getService(
            this, 0,
            Intent(this, RecordService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val builder = Notification.Builder(this, CHANNEL_ONGOING)
            .setSmallIcon(R.drawable.ic_record)
            .setContentTitle(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
        if (Recorder.state != Recorder.State.Finishing) {
            builder.addAction(Notification.Action.Builder(null, getString(R.string.rec_stop), stop).build())
        }
        return builder.build()
    }

    private fun notifyOngoing(text: String) {
        if (destroyed) return
        getSystemService(NotificationManager::class.java).notify(ONGOING_ID, ongoing(text))
    }

    private fun finishService() {
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf(lastStartId)
    }

    private fun clock(seconds: Int): String = "%d:%02d".format(seconds / 60, seconds % 60)

    companion object {
        private const val TAG = "SecureSnap"
        private const val ACTION_STOP = "com.zeshan.securesnap.STOP_RECORDING"
        private const val CHANNEL_ONGOING = "recording"
        private const val CHANNEL_RESULT = "recording_result"
        private const val ONGOING_ID = 5
        private const val RESULT_ID = 6
        private const val POLL_MS = 500L
        private const val MAX_FINISHING_POLLS = 40
        private const val HELPER_CLEANUP_MS = 5_500L

        /** The running service, for [Recorder.stop]. Main thread only. */
        var instance: RecordService? = null
            private set

        private fun createChannels(context: Context) {
            val nm = context.getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL_ONGOING, context.getString(R.string.rec_channel), NotificationManager.IMPORTANCE_LOW),
            )
            nm.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_RESULT, context.getString(R.string.rec_channel_result), NotificationManager.IMPORTANCE_DEFAULT,
                ),
            )
        }

        fun showFailure(context: Context, message: String) =
            showResult(context, context.getString(R.string.rec_failed_title), message)

        private fun showResult(context: Context, title: String, text: String) {
            val nm = context.getSystemService(NotificationManager::class.java)
            if (!nm.areNotificationsEnabled()) {
                Toast.makeText(context, text, Toast.LENGTH_LONG).show()
                return
            }
            createChannels(context)
            val open = PendingIntent.getActivity(
                context, 0,
                Intent(context, MainActivity::class.java),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            val notification = Notification.Builder(context, CHANNEL_RESULT)
                .setSmallIcon(R.drawable.ic_record)
                .setContentTitle(title)
                .setContentText(text)
                .setStyle(Notification.BigTextStyle().bigText(text))
                .setVisibility(Notification.VISIBILITY_SECRET)
                .setContentIntent(open)
                .setAutoCancel(true)
                .build()
            nm.notify(RESULT_ID, notification)
        }
    }
}
