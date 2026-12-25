package com.zeshan.securesnap

import android.content.AttributionSource
import android.os.Binder
import android.os.Bundle
import android.os.IBinder
import android.os.Looper
import android.os.Process
import android.util.Log
import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import kotlin.concurrent.thread
import kotlin.system.exitProcess

/**
 * Entry point of the processes that run as the shell user, started with app_process from our own APK.
 *
 * "daemon" stays alive and starts "child" processes, which hold [CaptureService] or [RecorderService]. Each
 * hands its binder to [HelperProvider], which only our app has, so no other app can reach them.
 */
object HelperMain {

    private const val TAG = "SecureSnap"
    private const val PACKAGE = "com.zeshan.securesnap"
    private const val NAME = "securesnap_helper"
    private const val APK_CHECK_MS = 15_000L

    /** Kept on purpose: Android drops a death notice when its binder is garbage collected. */
    private var app: IBinder? = null

    /** The shell command that starts the daemon and leaves it running after the connection closes. */
    fun command(apk: String, appUid: Int): String =
        // Ignore the hangup when the connection closes, which can come before setsid has run. Then leave adbd's
        // process group: Android ends that whole group when debugging is switched off.
        "trap '' HUP; for d in /acct /dev/cg2_bpf /sys/fs/cgroup; do [ -w \$d/cgroup.procs ] && echo \$\$ > \$d/cgroup.procs; done 2>/dev/null; " +
            "CLASSPATH='$apk' setsid nohup app_process /system/bin --nice-name=$NAME ${HelperMain::class.java.name} " +
            "daemon $appUid >/dev/null 2>&1 </dev/null & echo started"

    @JvmStatic
    fun main(args: Array<String>) {
        try {
            if (Looper.getMainLooper() == null) {
                @Suppress("DEPRECATION")
                Looper.prepareMainLooper()
            }
            // Gives the framework classes the process state they expect, as Shizuku's user services have.
            Class.forName("android.app.ActivityThread").getMethod("systemMain").invoke(null)
            if (args[0] == "daemon") daemon(args[1].toInt()) else child(HelperKind.valueOf(args[1]), args[2], args[3].toInt())
            Looper.loop()
        } catch (e: Throwable) {
            Log.e(TAG, "helper ${args.firstOrNull()} failed", e)
            exitProcess(1)
        }
    }

    private fun daemon(appUid: Int) {
        endOlderDaemons()
        val apk = System.getenv("CLASSPATH") ?: error("no CLASSPATH")
        val binder = object : IHelperDaemon.Stub() {
            private fun check() {
                if (Binder.getCallingUid() != appUid) throw SecurityException("Only Secure Snap may use this")
            }

            override fun launch(kind: String, id: String) {
                check()
                startChild(apk, HelperKind.valueOf(kind), id, appUid)
            }

            override fun stop() {
                check()
                Log.i(TAG, "helper daemon: stopped by the user")
                exitProcess(0)
            }
        }
        // The app knocks here when its process has started again. Nothing is read or answered: a knock from
        // anyone only makes us hand the binder to our own app once more.
        val knocks = ServerSocket(0, 4, InetAddress.getByName("127.0.0.1"))
        fun deliver() = deliver(appUid, "daemon", Bundle().apply {
            putBinder("binder", binder)
            putInt("port", knocks.localPort)
        })
        deliver()
        Log.i(TAG, "helper daemon ready")
        thread(name = "knocks") {
            while (true) {
                runCatching {
                    knocks.accept().close()
                    deliver()
                }.onFailure { Log.w(TAG, "helper daemon: $it") }
                Thread.sleep(300)
            }
        }
        thread(name = "apk-check") {
            while (true) {
                Thread.sleep(APK_CHECK_MS)
                if (!File(apk).exists()) replace(appUid)
            }
        }
    }

    /** The app was updated or removed: continue with the new APK, or end. */
    private fun replace(appUid: Int) {
        repeat(4) {
            val path = runCatching {
                ProcessBuilder("pm", "path", "--user", (appUid / 100_000).toString(), PACKAGE).start()
                    .inputStream.bufferedReader().readLines()
            }.getOrDefault(emptyList()).firstOrNull { it.endsWith("base.apk") }?.removePrefix("package:")
            if (path != null) {
                Log.i(TAG, "helper daemon: the app was updated, starting again")
                ProcessBuilder("sh", "-c", command(path, appUid)).start().waitFor()
                exitProcess(0)
            }
            Thread.sleep(5_000)
        }
        Log.i(TAG, "helper daemon: the app is gone, ending")
        exitProcess(0)
    }

    private fun endOlderDaemons() {
        File("/proc").listFiles()?.forEach { dir ->
            val pid = dir.name.toIntOrNull() ?: return@forEach
            if (pid == Process.myPid()) return@forEach
            val name = runCatching { File(dir, "cmdline").readText().substringBefore('\u0000') }.getOrNull()
            if (name == NAME) Process.killProcess(pid)
        }
    }

    private fun startChild(apk: String, kind: HelperKind, id: String, appUid: Int) {
        val nothing = File("/dev/null")
        ProcessBuilder(
            "app_process", "/system/bin", "--nice-name=$PACKAGE:${kind.name.lowercase()}", HelperMain::class.java.name,
            "child", kind.name, id, appUid.toString(),
        ).apply { environment()["CLASSPATH"] = apk }
            .redirectInput(nothing).redirectOutput(nothing).redirectError(nothing).start()
    }

    private fun child(kind: HelperKind, id: String, appUid: Int) {
        val service: IBinder = when (kind) {
            HelperKind.Capture -> CaptureService()
            HelperKind.Recorder -> RecorderService()
        }
        val token = deliver(appUid, "child", Bundle().apply {
            putBinder("binder", service)
            putString("id", id)
            putString("kind", kind.name)
        })
        // The app is the only user. When its process ends, finish any open file and end too.
        app = token
        token.linkToDeath({ destroy(kind, service) }, 0)
    }

    fun destroy(kind: HelperKind, service: IBinder) = when (kind) {
        HelperKind.Capture -> ICaptureService.Stub.asInterface(service).destroy()
        HelperKind.Recorder -> IRecorderService.Stub.asInterface(service).destroy()
    }

    /** Calls [HelperProvider] the way the system's own "content" command does. Returns the app's token. */
    @Synchronized
    private fun deliver(appUid: Int, method: String, extras: Bundle): IBinder {
        val authority = PACKAGE + HelperProvider.AUTHORITY_SUFFIX
        val user = appUid / 100_000
        val manager = Class.forName("android.app.ActivityManager").getMethod("getService").invoke(null)!!
        val managerClass = Class.forName("android.app.IActivityManager")
        val token = Binder()
        val holder = managerClass
            .getMethod("getContentProviderExternal", String::class.java, Int::class.java, IBinder::class.java, String::class.java)
            .invoke(manager, authority, user, token, "securesnap") ?: error("The app's provider did not answer")
        try {
            val provider = holder.javaClass.getField("provider").get(holder) ?: error("No provider")
            val shell = AttributionSource.Builder(Process.myUid()).setPackageName("com.android.shell").build()
            val reply = Class.forName("android.content.IContentProvider")
                .getMethod("call", AttributionSource::class.java, String::class.java, String::class.java, String::class.java, Bundle::class.java)
                .invoke(provider, shell, authority, method, null, extras) as Bundle?
            return reply?.getBinder("app") ?: error("The app refused the helper")
        } finally {
            runCatching {
                managerClass.getMethod("removeContentProviderExternalAsUser", String::class.java, IBinder::class.java, Int::class.java)
                    .invoke(manager, authority, token, user)
            }
        }
    }
}
