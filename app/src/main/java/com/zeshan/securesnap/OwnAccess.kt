package com.zeshan.securesnap

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.net.Uri
import android.os.Binder
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import android.util.Log
import java.net.InetSocketAddress
import java.net.Socket
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArraySet
import kotlin.concurrent.thread
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Access through our own helper, started over Wireless debugging. No other app is needed. */
internal object OwnAccess : AccessBackend {

    private const val TAG = "SecureSnap"
    private const val PREFS = "helper"
    private const val KEY_PORT = "port"
    private const val KEY_PAIRED = "paired"

    /** Lets the helpers notice that our process has ended. */
    val appToken: IBinder = Binder()

    private val main = Handler(Looper.getMainLooper())
    private val listeners = CopyOnWriteArraySet<() -> Unit>()

    @Volatile private var daemon: IHelperDaemon? = null

    private class Client(val id: String, val kind: HelperKind) {
        @Volatile var binder: IBinder? = null
    }

    private val clients = ConcurrentHashMap<ServiceConnection, Client>()

    override fun running(): Boolean = daemon?.asBinder()?.isBinderAlive == true

    override fun allowed(): Boolean = true

    /** Nothing to ask for: our own helper only serves our own app. */
    override fun requestPermission() = Unit

    /** [changed] runs whenever the helper starts or stops. */
    override fun addListener(changed: () -> Unit) {
        listeners.add(changed)
        if (running()) changed()
    }

    override fun removeListener(changed: () -> Unit) {
        listeners.remove(changed)
    }

    private fun notifyChanged() {
        main.post { listeners.forEach { it() } }
    }

    fun onDaemon(context: Context, binder: IBinder, port: Int) {
        prefs(context).edit().putInt(KEY_PORT, port).apply()
        if (daemon?.asBinder() == binder && running()) return
        val made = IHelperDaemon.Stub.asInterface(binder)
        daemon = made
        runCatching {
            binder.linkToDeath({
                if (daemon === made) daemon = null
                notifyChanged()
            }, 0)
        }
        Log.i(TAG, "helper daemon connected")
        notifyChanged()
    }

    fun onChild(kind: HelperKind, id: String, binder: IBinder) {
        val entry = clients.entries.firstOrNull { it.value.id == id }
        if (entry == null) {
            // Nobody waits for it any more.
            thread { runCatching { HelperMain.destroy(kind, binder) } }
            return
        }
        val (connection, client) = entry
        client.binder = binder
        val name = ComponentName("com.zeshan.securesnap", kind.name)
        runCatching {
            binder.linkToDeath({
                main.post { if (clients[connection] === client) connection.onServiceDisconnected(name) }
            }, 0)
        }
        main.post { if (clients[connection] === client) connection.onServiceConnected(name, binder) }
    }

    override fun bind(context: Context, kind: HelperKind, connection: ServiceConnection) {
        val running = daemon ?: throw IllegalStateException(context.getString(R.string.own_shizuku_not_running))
        val client = Client(UUID.randomUUID().toString(), kind)
        clients[connection] = client
        try {
            running.launch(kind.name, client.id)
        } catch (e: Exception) {
            clients.remove(connection)
            throw e
        }
    }

    /** Ends the helper process, after it has finished any open file. */
    @Suppress("UNUSED_PARAMETER")
    override fun unbind(context: Context, kind: HelperKind, connection: ServiceConnection, remove: Boolean) {
        val binder = clients.remove(connection)?.binder ?: return
        // The process ends inside this call, so it always fails with a dead object.
        thread { runCatching { HelperMain.destroy(kind, binder) } }
    }

    override suspend fun stop(context: Context): Boolean = withContext(Dispatchers.IO) {
        val old = daemon
        // The daemon first: otherwise a running watcher could start a new helper process through it.
        daemon = null
        runCatching { old?.stop() }
        if (HelperAccess.method == HelperAccess.Method.Own) SnapClient.disconnect(context, remove = true)
        notifyChanged()
        old?.asBinder()?.isBinderAlive != true
    }

    /** Asks a daemon that outlived our last process to report to this one. */
    fun knock(context: Context) {
        val app = context.applicationContext ?: context
        thread(name = "knock") {
            val port = prefs(app).getInt(KEY_PORT, 0)
            if (port != 0) runCatching { Socket().use { it.connect(InetSocketAddress("127.0.0.1", port), 500) } }
        }
    }

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** Whether pairing succeeded before. Android does not tell us when the user removes it. */
    fun paired(context: Context): Boolean = prefs(context).getBoolean(KEY_PAIRED, false)

    fun setPaired(context: Context, paired: Boolean) {
        prefs(context).edit().putBoolean(KEY_PAIRED, paired).apply()
        notifyChanged()
    }

    /** Opens the screen where the helper is set up and started. */
    override fun fixIntent(context: Context): Intent = Intent(context, ConnectActivity::class.java)

    /** One line for the diagnostic report. */
    override fun reportLine(context: Context, status: SnapClient.Status): String =
        "Own helper: $status, paired ${paired(context)}"

    override fun setupSteps(context: Context, @Suppress("UNUSED_PARAMETER") onChanged: () -> Unit): List<SetupStep> {
        val power = context.getSystemService(PowerManager::class.java)
        fun open(intent: Intent) {
            runCatching { context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        }
        val running = running()
        val paired = paired(context)
        return listOf(
            SetupStep(
                context.getString(R.string.access_pair_title),
                context.getString(R.string.access_pair_detail),
                done = paired || running,
                actions = listOf(context.getString(R.string.access_set_up) to { open(fixIntent(context)) }),
            ),
            SetupStep(
                context.getString(R.string.access_start_title),
                context.getString(R.string.access_start_detail),
                done = running, ready = paired,
                actions = listOf(context.getString(R.string.access_start) to { open(fixIntent(context)) }),
            ),
            SetupStep(
                context.getString(R.string.setup_battery_title),
                context.getString(R.string.setup_battery_detail),
                done = power.isIgnoringBatteryOptimizations(context.packageName),
                actions = listOf(context.getString(R.string.action_allow) to {
                    open(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${context.packageName}")))
                }),
            ),
        )
    }
}
