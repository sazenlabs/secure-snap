package com.zeshan.securesnap

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.net.Uri
import android.os.IBinder
import android.os.PowerManager
import android.provider.Settings
import android.util.Log
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import rikka.shizuku.Shizuku

/** Access through the Shizuku app. */
internal object ShizukuAccess : AccessBackend {

    private const val SHIZUKU_PACKAGE = "moe.shizuku.privileged.api"

    // Defined by the Shizuku manager app. Forks must keep it for client apps to work, so it finds
    // the official app and any fork alike, without relying on a package name.
    private const val SHIZUKU_API_PERMISSION = "moe.shizuku.manager.permission.API_V23"

    private class Listeners(changed: () -> Unit) {
        val received = Shizuku.OnBinderReceivedListener { changed() }
        val dead = Shizuku.OnBinderDeadListener { changed() }
        val permission = Shizuku.OnRequestPermissionResultListener { _, _ -> changed() }
    }

    private val listeners = ConcurrentHashMap<() -> Unit, Listeners>()

    override fun running(): Boolean = Shizuku.pingBinder()

    override fun allowed(): Boolean = Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED

    override fun requestPermission() = Shizuku.requestPermission(0)

    /** [changed] runs whenever Shizuku starts, stops or answers a permission request. */
    override fun addListener(changed: () -> Unit) {
        val made = Listeners(changed)
        listeners.put(changed, made)?.let(::remove)
        Shizuku.addBinderReceivedListenerSticky(made.received)
        Shizuku.addBinderDeadListener(made.dead)
        Shizuku.addRequestPermissionResultListener(made.permission)
    }

    override fun removeListener(changed: () -> Unit) {
        listeners.remove(changed)?.let(::remove)
    }

    private fun remove(old: Listeners) {
        Shizuku.removeBinderReceivedListener(old.received)
        Shizuku.removeBinderDeadListener(old.dead)
        Shizuku.removeRequestPermissionResultListener(old.permission)
    }

    private fun args(context: Context, kind: HelperKind): Shizuku.UserServiceArgs {
        val (type, suffix, version) = when (kind) {
            HelperKind.Capture -> Triple(CaptureService::class.java, "capture", CaptureService.HELPER_VERSION)
            HelperKind.Recorder -> Triple(RecorderService::class.java, "recorder", RecorderService.HELPER_VERSION)
        }
        return Shizuku.UserServiceArgs(ComponentName(context.packageName, type.name))
            .daemon(false).processNameSuffix(suffix).version(version)
    }

    override fun bind(context: Context, kind: HelperKind, connection: ServiceConnection) =
        Shizuku.bindUserService(args(context, kind), connection)

    /** With [remove] the helper process ends, after finishing any open file. */
    override fun unbind(context: Context, kind: HelperKind, connection: ServiceConnection, remove: Boolean) =
        Shizuku.unbindUserService(args(context, kind), connection, remove)

    /** Shizuku lets only its own app stop it, so our helper, which runs as the same user, ends it. */
    override suspend fun stop(context: Context): Boolean = withContext(Dispatchers.IO) {
        if (!running() || !allowed()) return@withContext false
        val inUse = HelperAccess.method == HelperAccess.Method.Shizuku
        val stopped = try {
            if (inUse) SnapClient.connect(context).stopShizuku() else stopThroughNewHelper(context)
        } catch (e: TimeoutCancellationException) {
            false
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w("SecureSnap", "stopping Shizuku: $e")
            false
        }
        if (stopped && inUse) SnapClient.disconnect(context, remove = true)
        stopped
    }

    /** While our own helper is in use, nothing of ours runs in Shizuku yet. */
    private suspend fun stopThroughNewHelper(context: Context): Boolean = withTimeout(8_000) {
        val answer = CompletableDeferred<IBinder>()
        val connection = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName, binder: IBinder) { answer.complete(binder) }
            override fun onServiceDisconnected(name: ComponentName) = Unit
        }
        bind(context, HelperKind.Capture, connection)
        ICaptureService.Stub.asInterface(answer.await()).stopShizuku()
    }

    /** Package of the installed Shizuku app (official or a fork), or null if none is installed. */
    private fun manager(context: Context): String? =
        runCatching { context.packageManager.getPermissionInfo(SHIZUKU_API_PERMISSION, 0).packageName }.getOrNull()

    /** True when a Shizuku app is installed, or a Shizuku service without an app (Sui) is running. */
    fun installed(context: Context): Boolean = manager(context) != null || running()

    /** Opens the Shizuku app, or the official one's Play Store page when none is installed. */
    override fun fixIntent(context: Context): Intent =
        manager(context)?.let { context.packageManager.getLaunchIntentForPackage(it) }
            ?: Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=$SHIZUKU_PACKAGE"))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    /** One line for the diagnostic report. */
    override fun reportLine(context: Context, status: SnapClient.Status): String {
        val manager = manager(context)?.let { ", app ${Diagnostics.versionOf(context, it)}" }.orEmpty()
        val server = if (status == SnapClient.Status.NotRunning) "" else {
            runCatching { ", service ${Shizuku.getVersion()}, uid ${Shizuku.getUid()}" }.getOrDefault("")
        }
        return "Shizuku: $status$manager$server"
    }

    /** The one-time setup steps, with shortcuts. Read fresh each time, so ticks follow the real state. */
    override fun setupSteps(context: Context, onChanged: () -> Unit): List<SetupStep> {
        val prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
        val power = context.getSystemService(PowerManager::class.java)
        // Official app or a fork; null with Sui (root), which has no app and starts at boot by itself.
        val manager = manager(context)
        fun open(intent: Intent) {
            runCatching { context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        }

        val installed = installed(context)
        val running = running()
        return listOf(
            SetupStep(
                context.getString(R.string.setup_install_title),
                context.getString(R.string.setup_install_detail),
                done = installed,
                actions = listOf(context.getString(R.string.action_get_shizuku) to { open(fixIntent(context)) }),
            ),
            SetupStep(
                context.getString(R.string.setup_start_title),
                context.getString(R.string.setup_start_detail),
                done = running, ready = installed,
                actions = listOf(context.getString(R.string.action_open_shizuku) to { open(fixIntent(context)) }),
            ),
            SetupStep(
                context.getString(R.string.setup_allow_title),
                context.getString(R.string.setup_allow_detail),
                done = running && allowed(), ready = running,
                actions = listOf(context.getString(R.string.action_allow) to { requestPermission() }),
            ),
            SetupStep(
                context.getString(R.string.setup_boot_title),
                context.getString(R.string.setup_boot_detail),
                done = prefs.getBoolean("shizuku_boot_confirmed", false) || (running && manager == null), ready = installed,
                actions = listOf(
                    context.getString(R.string.action_open_shizuku) to { open(fixIntent(context)) },
                    context.getString(R.string.action_done) to {
                        prefs.edit().putBoolean("shizuku_boot_confirmed", true).apply()
                        onChanged()
                    },
                ),
            ),
            SetupStep(
                context.getString(R.string.setup_battery_title),
                context.getString(R.string.setup_battery_detail),
                done = power.isIgnoringBatteryOptimizations(context.packageName),
                actions = listOf(context.getString(R.string.action_allow) to {
                    open(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${context.packageName}")))
                }),
            ),
            SetupStep(
                context.getString(R.string.setup_battery_shizuku_title),
                context.getString(R.string.setup_battery_shizuku_detail),
                done = if (manager == null) running else power.isIgnoringBatteryOptimizations(manager),
                ready = manager != null,
                actions = listOf(context.getString(R.string.action_open_app_info) to {
                    open(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$manager")))
                }),
            ),
        )
    }
}
