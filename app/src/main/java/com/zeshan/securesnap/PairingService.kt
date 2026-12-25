package com.zeshan.securesnap

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.RemoteInput
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Asks for the pairing code in a notification, because Android closes its pairing window as soon as the
 * user leaves it. Runs only while pairing, for a few minutes at most.
 */
class PairingService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var ports: AdbPorts? = null
    /** The open pairing window: every window has its own port and code. 0 while none is open. */
    private var port = 0
    private var window: String? = null
    /** The last try failed, so the user needs a new code. */
    private var failed = false
    private var pairing: Job? = null
    private var timeout: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val code = intent?.let(RemoteInput::getResultsFromIntent)?.getCharSequence(KEY_CODE)?.filter(Char::isDigit)?.toString()
        startForeground(
            ONGOING_ID,
            if (port == 0) waiting() else askCode(R.string.access_code_title),
            ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE,
        )
        when {
            intent == null || intent.action == ACTION_STOP -> stopSelf()
            code != null -> pair(code)
            else -> look()
        }
        return START_NOT_STICKY
    }

    private fun look() {
        timeout?.cancel()
        timeout = scope.launch {
            delay(MAX_MS)
            stopSelf()
        }
        if (ports != null) return
        ports = AdbPorts(
            this,
            AdbPorts.PAIRING,
            lost = { name ->
                scope.launch {
                    if (name != window) return@launch
                    window = null
                    port = 0
                    // While pairing, the window closes by itself and the result follows.
                    if (pairing?.isActive != true) show(waiting())
                }
            },
        ) { name, found ->
            scope.launch {
                if (found == port) return@launch
                window = name
                port = found
                failed = false
                if (pairing?.isActive != true) show(askCode(R.string.access_code_title))
            }
        }
    }

    private fun pair(code: String) {
        if (pairing?.isActive == true) return
        val target = port
        if (target == 0) {
            show(waiting())
            return
        }
        if (code.length != 6) {
            show(askCode(R.string.access_code_length))
            return
        }
        pairing = scope.launch {
            show(plain(R.string.access_pairing, null))
            val app = applicationContext
            val failure = withContext(Dispatchers.IO) {
                runCatching { AdbPairing.pair(AdbIdentity.load(app), target, code) }.exceptionOrNull()
            }
            if (failure != null) {
                Log.w(TAG, "pairing failed: $failure")
                failed = true
                // Some phones keep the window open after a wrong code, others close it and need a new one.
                delay(WINDOW_CLOSES_MS)
                show(
                    when {
                        port == 0 -> waiting()
                        failure is WrongCodeException -> askCode(R.string.access_code_wrong)
                        else -> askCode(R.string.access_code_failed)
                    },
                )
                return@launch
            }
            Log.i(TAG, "paired with wireless debugging")
            OwnAccess.setPaired(app, true)
            show(plain(R.string.access_starting, null))
            val problem = Connector.start(app)
            result(if (problem == null) R.string.access_ready else R.string.access_paired_only, problem?.text ?: R.string.access_ready_detail)
            stopSelf()
        }
    }

    override fun onDestroy() {
        ports?.close()
        scope.cancel()
        super.onDestroy()
    }

    private fun waiting() =
        if (failed) plain(R.string.access_failed_title, R.string.access_failed_text)
        else plain(R.string.access_waiting_title, R.string.access_waiting_text)

    private fun builder(title: Int, text: Int?): Notification.Builder {
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            // High importance: the code has to be typed while Android's pairing window is still open.
            NotificationChannel(CHANNEL, getString(R.string.access_channel), NotificationManager.IMPORTANCE_HIGH),
        )
        val open = PendingIntent.getActivity(this, 0, Intent(this, ConnectActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_snap)
            .setContentTitle(getString(title))
            .setContentIntent(open)
            .setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
            .apply {
                if (text != null) {
                    setContentText(getString(text))
                    setStyle(Notification.BigTextStyle().bigText(getString(text)))
                }
            }
    }

    private fun stopAction(): Notification.Action {
        val stop = PendingIntent.getService(
            this, 1, Intent(this, PairingService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE,
        )
        return Notification.Action.Builder(null, getString(R.string.access_cancel), stop).build()
    }

    private fun plain(title: Int, text: Int?) = builder(title, text).setOngoing(true).addAction(stopAction()).build()

    private fun askCode(title: Int): Notification {
        // Mutable, because Android writes the typed code into it. It can only reach this service.
        val reply = PendingIntent.getForegroundService(
            this, 2, Intent(this, PairingService::class.java).setAction(ACTION_CODE),
            PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val input = RemoteInput.Builder(KEY_CODE).setLabel(getString(R.string.access_code_hint)).build()
        val action = Notification.Action.Builder(null, getString(R.string.access_code_enter), reply)
            .addRemoteInput(input).build()
        return builder(title, R.string.access_code_text).setOngoing(true).addAction(action).addAction(stopAction()).build()
    }

    private fun show(notification: Notification) =
        getSystemService(NotificationManager::class.java).notify(ONGOING_ID, notification)

    private fun result(title: Int, text: Int) =
        getSystemService(NotificationManager::class.java).notify(RESULT_ID, builder(title, text).setAutoCancel(true).build())

    companion object {
        private const val TAG = "SecureSnap"
        private const val CHANNEL = "pairing"
        private const val ONGOING_ID = 7
        private const val RESULT_ID = 8
        private const val KEY_CODE = "code"
        private const val ACTION_CODE = "com.zeshan.securesnap.PAIRING_CODE"
        private const val ACTION_STOP = "com.zeshan.securesnap.STOP_PAIRING"
        private const val MAX_MS = 5 * 60_000L
        private const val WINDOW_CLOSES_MS = 1_500L

        fun start(context: Context) {
            context.getSystemService(NotificationManager::class.java).cancel(RESULT_ID)
            context.startForegroundService(Intent(context, PairingService::class.java))
        }
    }
}
