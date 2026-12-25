package com.zeshan.securesnap

import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.util.concurrent.ConcurrentHashMap

/** The two processes that run as the shell user. */
enum class HelperKind { Capture, Recorder }

/** One line in Settings > Setup. */
internal class SetupStep(
    val title: String,
    val detail: String,
    val done: Boolean,
    /** False when an earlier step must be done first; its buttons are disabled. */
    val ready: Boolean = true,
    val actions: List<Pair<String, () -> Unit>>,
)

/** One way to run code as the shell user. */
internal interface AccessBackend {
    fun running(): Boolean
    fun allowed(): Boolean
    fun requestPermission()
    /** [changed] runs whenever this way starts, stops or is allowed. */
    fun addListener(changed: () -> Unit)
    fun removeListener(changed: () -> Unit)
    fun bind(context: Context, kind: HelperKind, connection: ServiceConnection)
    /** With [remove] the helper process ends, after finishing any open file. */
    fun unbind(context: Context, kind: HelperKind, connection: ServiceConnection, remove: Boolean)
    /** Ends it on this phone until the user starts it again. False when that did not work. */
    suspend fun stop(context: Context): Boolean
    /** Opens the place where the user can start it. */
    fun fixIntent(context: Context): Intent
    /** One line for the diagnostic report. */
    fun reportLine(context: Context, status: SnapClient.Status): String
    fun setupSteps(context: Context, onChanged: () -> Unit): List<SetupStep>
}

/** The way the user chose: our own helper, or Shizuku. Everything else in the app only talks to this. */
internal object HelperAccess {

    enum class Method { Own, Shizuku }

    private const val PREFS = "settings"
    private const val KEY_METHOD = "access_method"

    /** Observed by Compose. */
    var method by mutableStateOf(Method.Shizuku)
        private set

    private val backend: AccessBackend get() = backend(method)

    private fun backend(way: Method): AccessBackend = if (way == Method.Own) OwnAccess else ShizukuAccess

    /** Which way made each connection, so it is also closed that way after a switch. */
    private val madeBy = ConcurrentHashMap<ServiceConnection, AccessBackend>()

    /** At process start. Until the user chooses, Shizuku is used where it is installed, so updates change nothing. */
    fun init(context: Context) {
        val stored = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_METHOD, null)
        method = Method.entries.firstOrNull { it.name == stored }
            // Installing Shizuku later must not replace our own helper once that has been set up.
            ?: if (!OwnAccess.paired(context) && ShizukuAccess.installed(context)) Method.Shizuku else Method.Own
        if (method == Method.Own) OwnAccess.knock(context)
    }

    /** Main thread. False while a recording runs, because its helper would be lost. */
    fun choose(context: Context, next: Method): Boolean {
        val app = context.applicationContext
        if (Recorder.state != Recorder.State.Idle) return false
        app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY_METHOD, next.name).apply()
        if (next == method) return true
        // Ends the old helper; a running watcher then connects again through the new way.
        SnapClient.disconnect(app, remove = true)
        method = next
        // Our own helper stays ready, so switching back does not need Wireless debugging again.
        if (next == Method.Own) OwnAccess.knock(app)
        LogcatWatcher.accessChanged()
        return true
    }

    /** Whether this way is active now, also when the other one is in use. */
    fun running(way: Method) = backend(way).running()

    /** Not while a recording runs. The watcher stays switched on and waits until it is started again. */
    suspend fun stop(context: Context, way: Method): Boolean =
        Recorder.state == Recorder.State.Idle && backend(way).stop(context.applicationContext)

    fun running() = backend.running()
    fun allowed() = backend.allowed()
    fun requestPermission() = backend.requestPermission()

    fun addListener(changed: () -> Unit) {
        OwnAccess.addListener(changed)
        ShizukuAccess.addListener(changed)
    }

    fun removeListener(changed: () -> Unit) {
        OwnAccess.removeListener(changed)
        ShizukuAccess.removeListener(changed)
    }

    fun bind(context: Context, kind: HelperKind, connection: ServiceConnection) {
        val way = backend
        madeBy[connection] = way
        way.bind(context, kind, connection)
    }

    fun unbind(context: Context, kind: HelperKind, connection: ServiceConnection, remove: Boolean) {
        (madeBy.remove(connection) ?: backend).unbind(context, kind, connection, remove)
    }

    fun fixIntent(context: Context) = backend.fixIntent(context)
    fun reportLine(context: Context, status: SnapClient.Status) = backend.reportLine(context, status)
    fun setupSteps(context: Context, onChanged: () -> Unit) = backend.setupSteps(context, onChanged)

    /** The same text, worded for our own helper when that is in use. */
    fun text(id: Int): Int = if (method == Method.Own) OWN_TEXTS[id] ?: id else id

    private val OWN_TEXTS = mapOf(
        R.string.watcher_title_blocked to R.string.own_watcher_title_blocked,
        R.string.watcher_body_shizuku to R.string.own_watcher_body_shizuku,
        R.string.watcher_body_permission to R.string.own_watcher_body_permission,
        R.string.watcher_body_starting to R.string.own_watcher_body_starting,
        R.string.status_shizuku to R.string.own_status_shizuku,
        R.string.status_waiting to R.string.own_status_waiting,
        R.string.action_open_shizuku to R.string.own_action_open_shizuku,
        R.string.how_it_works_1 to R.string.own_how_it_works_1,
        R.string.how_it_works_2 to R.string.own_how_it_works_2,
        R.string.help_step_1 to R.string.own_help_step_1,
        R.string.shizuku_not_running to R.string.own_shizuku_not_running,
        R.string.shizuku_permission_missing to R.string.own_shizuku_permission_missing,
        R.string.watcher_permission_title to R.string.own_watcher_permission_title,
        R.string.watcher_waiting_title to R.string.own_watcher_waiting_title,
        R.string.watcher_waiting_text to R.string.own_watcher_waiting_text,
        R.string.watcher_starting_text to R.string.own_watcher_starting_text,
        R.string.tile_waiting to R.string.own_tile_waiting,
        R.string.rec_error_connect to R.string.own_rec_error_connect,
    )
}
