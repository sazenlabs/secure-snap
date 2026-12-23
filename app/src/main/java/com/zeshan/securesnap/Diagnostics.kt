package com.zeshan.securesnap

import android.app.NotificationManager
import android.content.Context
import android.os.Build
import android.os.PowerManager
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import rikka.shizuku.Shizuku
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * An opt-in event log in app-private storage, and the report the user can choose to share.
 *
 * Off by default: nothing is written until the user taps Start logging. Stopping ends all writing and
 * keeps the log so it can still be sent, until the user deletes it or starts again.
 * Nothing leaves the phone by itself. Events hold facts about our own steps only, never picture
 * content or window titles. The one private detail is the package name of the captured app, always
 * written as "app=<package>" so [report] can hide it.
 */
object Diagnostics {

    private const val TAG = "SecureSnap"
    private const val PREFS = "settings"
    private const val KEY_SINCE = "logging_since"
    private const val KEY_UNTIL = "logging_until"
    private const val KEY_PROBLEM = "report_problem"
    private const val FILE = "diagnostics.log"
    private const val PHONE_FILE = "diagnostics-phone.log"
    private const val MAX_BYTES = 60_000L
    private const val KEEP_LINES = 150
    /** Reddit's comment limit is 10,000 characters; leave room for the user's own words. */
    private const val MAX_REPORT_CHARS = 9_000
    private const val MAX_EVENT_CHARS = 800

    private val writer = Executors.newSingleThreadExecutor()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val keeping = AtomicBoolean(false)
    private var lastEvent = ""

    /** Goes up with every event, so an open report page can update itself. */
    var changes by mutableIntStateOf(0)
        private set

    /** When the current or stopped log was started (epoch ms), or 0 when there is no log. */
    private fun since(context: Context): Long =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getLong(KEY_SINCE, 0L)

    fun isOn(context: Context): Boolean = hasLog(context) && until(context) == 0L

    /** True while logging and after stopping, until the log is deleted. */
    fun hasLog(context: Context): Boolean = since(context) != 0L

    /** When logging was stopped, or 0 while it is on. */
    private fun until(context: Context): Long =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getLong(KEY_UNTIL, 0L)

    fun start(context: Context) {
        val app = context.applicationContext
        writer.execute { delete(app) }
        app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putLong(KEY_SINCE, System.currentTimeMillis()).remove(KEY_UNTIL).apply()
        log(app, "logging started, watcher ${LogcatWatcher.state}, shizuku ${SnapClient.status()}")
    }

    fun stop(context: Context) {
        val app = context.applicationContext
        if (!isOn(app)) return
        log(app, "logging stopped")
        // On the writer thread, after the events already waiting there.
        writer.execute {
            app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putLong(KEY_UNTIL, System.currentTimeMillis()).commit()
        }.also { writer.submit {}.get() }
    }

    fun deleteLog(context: Context) {
        val app = context.applicationContext
        app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().remove(KEY_SINCE).remove(KEY_UNTIL).remove(KEY_PROBLEM).apply()
        // Queued after any event still waiting, so nothing is written once the file is gone.
        writer.execute { delete(app) }
    }

    /** The answer picked on the report page, kept only while logging; -1 when there is none. */
    fun problem(context: Context): Int =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getInt(KEY_PROBLEM, -1)

    fun setProblem(context: Context, index: Int) {
        if (!hasLog(context)) return
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putInt(KEY_PROBLEM, index).apply()
    }

    private fun delete(context: Context) {
        lastEvent = ""
        File(context.filesDir, FILE).delete()
        File(context.filesDir, PHONE_FILE).delete()
    }

    fun log(context: Context, event: String) {
        val app = context.applicationContext
        if (!isOn(app)) return
        val now = Date()
        writer.execute {
            if (!isOn(app)) return@execute
            val text = event.replace('\n', ' ').take(MAX_EVENT_CHARS)
            // A failing reconnect repeats every 3 s and would push out everything useful.
            if (text == lastEvent && text.startsWith("watcher")) return@execute
            lastEvent = text
            runCatching {
                val file = File(app.filesDir, FILE)
                val time = SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.US).format(now)
                file.appendText("$time $text\n")
                changes++
                if (file.length() > MAX_BYTES) {
                    file.writeText(file.readLines().takeLast(KEEP_LINES).joinToString("\n", postfix = "\n"))
                }
            }.onFailure { Log.w(TAG, "diagnostics log failed: $it") }
        }
    }

    /**
     * Saves what the phone logged around a screenshot. Some phones keep only a minute or two of log
     * (ColorOS: 256 KB), so it is gone by the time the report is opened.
     */
    fun keepPhoneLog(context: Context, helper: ICaptureService) {
        val app = context.applicationContext
        if (!isOn(app) || !keeping.compareAndSet(false, true)) return
        val from = System.currentTimeMillis() - 1_500
        scope.launch {
            try {
                delay(3_000)
                val lines = helper.screenshotLog(maxOf(from, since(app))).lines().filter { it.isNotBlank() }
                writer.execute {
                    if (!isOn(app) || lines.isEmpty()) return@execute
                    runCatching {
                        val file = File(app.filesDir, PHONE_FILE)
                        val old = if (file.exists()) file.readLines() else emptyList()
                        file.writeText((old + lines).distinct().takeLast(KEEP_LINES).joinToString("\n", postfix = "\n"))
                    }
                    changes++
                }
            } catch (e: Exception) {
                Log.w(TAG, "phone log not saved: $e")
            } finally {
                keeping.set(false)
            }
        }
    }

    /** Logs what ICaptureService.inspectScreen returned: the decision, then the visible windows. */
    fun logScreen(context: Context, inspection: String) {
        inspection.lines().forEachIndexed { index, line -> log(context, if (index == 0) "screen $line" else line) }
    }

    /** Everything after the user's own words. App names are replaced by app1, app2... unless asked for. */
    suspend fun report(context: Context, includeAppNames: Boolean): String = withContext(Dispatchers.IO) {
        val head = StringBuilder()
        val version = versionOf(context, context.packageName)
        head.appendLine("Secure Snap $version, helper ${CaptureService.HELPER_VERSION}")
        head.appendLine("Phone: ${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
        val power = context.getSystemService(PowerManager::class.java)
        val notifications = context.getSystemService(NotificationManager::class.java).areNotificationsEnabled()
        head.appendLine(
            "Watching: ${if (LogcatWatcher.isEnabled(context)) "on" else "off"}, state ${LogcatWatcher.state}, " +
                "battery limits ${if (power.isIgnoringBatteryOptimizations(context.packageName)) "off" else "on"}, " +
                "notifications ${if (notifications) "on" else "off"}",
        )
        head.appendLine("Saving to: ${CaptureStore.mode(context)}")
        val status = SnapClient.status()
        val manager = SnapClient.shizukuManager(context)?.let { ", app ${versionOf(context, it)}" }.orEmpty()
        val server = if (status == SnapClient.Status.ShizukuMissing) "" else {
            runCatching { ", service ${Shizuku.getVersion()}, uid ${Shizuku.getUid()}" }.getOrDefault("")
        }
        head.appendLine("Shizuku: $status$manager$server")
        val since = since(context)
        var phoneLog = emptyList<String>()
        if (status == SnapClient.Status.Ready) {
            try {
                val helper = SnapClient.connect(context)
                head.appendLine(helper.deviceDetails().trim())
                // After stopping, only what was saved while logging may appear.
                if (isOn(context)) phoneLog = helper.screenshotLog(since).lines().filter { it.isNotBlank() }
            } catch (e: TimeoutCancellationException) {
                head.appendLine("Helper did not connect")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                head.appendLine("Helper failed: ${e.javaClass.simpleName} ${e.message}")
            }
        }
        if (since == 0L) {
            head.append("No log recorded")
            return@withContext head.toString()
        }

        // Read on the writer thread, so events logged just before are included.
        var events = writer.submit<List<String>> {
            runCatching { File(context.filesDir, FILE).readLines() }.getOrDefault(emptyList())
        }.get()
        val kept = writer.submit<List<String>> {
            runCatching { File(context.filesDir, PHONE_FILE).readLines() }.getOrDefault(emptyList())
        }.get()
        // Lines start with their time, so sorting puts both sources in order.
        phoneLog = (kept + phoneLog).distinct().sorted()
        head.appendLine().append(testResults(events))
        fun build(): String {
            val text = "$head\n\nEvents:\n${events.joinToString("\n").ifEmpty { "none" }}" +
                "\n\nPhone's own screenshot log (private words shown as _):\n${phoneLog.joinToString("\n").ifEmpty { "none" }}"
            return if (includeAppNames) text else hideAppNames(text)
        }
        events = events.takeLast(60)
        phoneLog = phoneLog.takeLast(40)
        var text = build()
        // Drop the oldest lines first; our own events matter more than the phone's.
        while (text.length > MAX_REPORT_CHARS && (phoneLog.size > 10 || events.size > 5)) {
            if (phoneLog.size > 10) phoneLog = phoneLog.drop(3) else events = events.drop(3)
            text = build()
        }
        text
    }

    /** The answers we would otherwise have to ask for: did each way of capturing work? */
    private fun testResults(events: List<String>): String {
        var source = ""
        val tried = mutableMapOf<String, Int>()
        val saved = mutableMapOf<String, Int>()
        val failed = mutableMapOf<String, Int>()
        var noticed = 0
        var buttons = 0
        for (line in events) {
            val event = line.split(' ', limit = 3).getOrNull(2) ?: continue
            when {
                event.startsWith("trigger ignored") -> Unit
                event.startsWith("trigger ") -> noticed++
                event.startsWith("power + volume") -> buttons++
                event.startsWith("capture start") -> {
                    source = event.substringAfter('(').substringBefore(')')
                    tried.merge(source, 1, Int::plus)
                }
                event.startsWith("saved ") -> saved.merge(source, 1, Int::plus)
                event.startsWith("capture failed") -> failed.merge(source, 1, Int::plus)
            }
        }
        fun outcome(name: String) = "${saved[name] ?: 0} saved, ${failed[name] ?: 0} failed"
        return "Test 1, normal screenshot: $noticed noticed (buttons pressed $buttons times), " +
            "${tried["watcher"] ?: 0} on a protected screen, ${outcome("watcher")}\n" +
            "Test 2, Capture in 5 seconds: ${tried["delayed"] ?: 0} tried, ${outcome("delayed")}"
    }

    private fun versionOf(context: Context, packageName: String): String =
        runCatching { context.packageManager.getPackageInfo(packageName, 0).versionName }.getOrNull() ?: "?"

    private fun hideAppNames(text: String): String {
        val aliases = mutableMapOf<String, String>()
        return Regex("app=([\\w.]+)").replace(text) { match ->
            val name = match.groupValues[1]
            when (name) {
                // Parts of Android itself say nothing about the user and help to read the log.
                "unknown", "android", "com.android.systemui" -> match.value
                else -> "app=" + aliases.getOrPut(name) { "app${aliases.size + 1}" }
            }
        }
    }
}
