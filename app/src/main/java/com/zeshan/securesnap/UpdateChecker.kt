package com.zeshan.securesnap

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.io.ByteArrayOutputStream
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.URL
import java.net.UnknownHostException
import javax.net.ssl.HttpsURLConnection
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray

/** Version numbers and release note text. Plain Kotlin, no Android. */
internal object ReleaseText {

    private val VERSION = Regex("""v?(\d{1,6})\.(\d{1,6})\.(\d{1,6})""")

    /** "v1.2.3" or "1.2.3" as numbers; null for anything else. */
    fun version(text: String): List<Int>? =
        VERSION.matchEntire(text.trim())?.groupValues?.drop(1)?.map { it.toInt() }

    fun compare(a: List<Int>, b: List<Int>): Int {
        for (i in 0 until 3) {
            if (a[i] != b[i]) return a[i].compareTo(b[i])
        }
        return 0
    }

    enum class Kind { Heading, Bullet, Paragraph }

    data class Span(val text: String, val bold: Boolean)

    data class Line(val kind: Kind, val indent: Int, val spans: List<Span>)

    private val COMMENT = Regex("<!--.*?-->", RegexOption.DOT_MATCHES_ALL)
    private val TAG = Regex("""</?[a-zA-Z][^<>]*>""")
    private val HEADING = Regex("""#{1,6}\s+(.*)""")
    private val BULLET = Regex("""(\s*)[-*+]\s+(.*)""")
    private val LINK = Regex("""!?\[([^\]]*)]\([^)\s]*(?:\s+"[^"]*")?\)""")
    private val BOLD = Regex("""\*\*(.+?)\*\*|__(.+?)__""")

    /** The few pieces of markdown that release notes use. Anything else stays as plain text. */
    fun parse(markdown: String): List<Line> =
        markdown.replace(COMMENT, "").lines().mapNotNull { raw ->
            val line = raw.trimEnd()
            val trimmed = line.trim()
            if (trimmed.isEmpty() || trimmed.startsWith("```") || trimmed.matches(Regex("""[-*_]{3,}"""))) {
                return@mapNotNull null
            }
            val heading = HEADING.matchEntire(trimmed)
            val bullet = BULLET.matchEntire(line)
            val (kind, indent, text) = when {
                heading != null -> Triple(Kind.Heading, 0, heading.groupValues[1])
                bullet != null -> Triple(Kind.Bullet, bullet.groupValues[1].length / 2, bullet.groupValues[2])
                else -> Triple(Kind.Paragraph, 0, trimmed)
            }
            val spans = spans(text)
            if (spans.isEmpty()) null else Line(kind, indent.coerceAtMost(3), spans)
        }

    private fun spans(text: String): List<Span> {
        val plain = text.replace(LINK) { it.groupValues[1] }.replace(TAG, "").replace("`", "")
        val spans = mutableListOf<Span>()
        var last = 0
        BOLD.findAll(plain).forEach { match ->
            if (match.range.first > last) spans += Span(plain.substring(last, match.range.first), false)
            spans += Span(match.groupValues[1].ifEmpty { match.groupValues[2] }, true)
            last = match.range.last + 1
        }
        if (last < plain.length) spans += Span(plain.substring(last), false)
        return spans.filter { it.text.isNotBlank() || spans.size > 1 }
    }
}

data class ReleaseNotes(val version: String, val body: String)

sealed interface UpdateResult {
    data class UpToDate(val notes: ReleaseNotes?) : UpdateResult
    /** [notes] holds every release newer than the installed one, newest first. */
    data class Available(val version: String, val notes: List<ReleaseNotes>, val page: String) : UpdateResult
    data class Failed(val kind: Kind) : UpdateResult
    enum class Kind { Offline, RateLimited, Other }
}

/** Asks GitHub for the released versions. Sends nothing about the phone or the user. */
object UpdateChecker {

    const val RELEASES_PAGE = "https://github.com/sazenlabs/secure-snap/releases"
    private const val TRUSTED_PREFIX = "https://github.com/sazenlabs/secure-snap/"
    private const val API = "https://api.github.com/repos/sazenlabs/secure-snap/releases?per_page=10"
    private const val TIMEOUT_MS = 10_000
    private const val MAX_BYTES = 1_000_000

    fun trustedPage(url: String): String =
        if (url.startsWith(TRUSTED_PREFIX) && ".." !in url) url else RELEASES_PAGE

    fun installedVersion(context: Context): String =
        runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }
            .getOrNull() ?: ""

    suspend fun check(context: Context): UpdateResult {
        val installed = installedVersion(context)
        return withContext(Dispatchers.IO) { fetch(installed) }
    }

    private fun fetch(installed: String): UpdateResult {
        var connection: HttpsURLConnection? = null
        return try {
            val current = ReleaseText.version(installed) ?: return UpdateResult.Failed(UpdateResult.Kind.Other)
            val http = URL(API).openConnection() as HttpsURLConnection
            connection = http
            http.connectTimeout = TIMEOUT_MS
            http.readTimeout = TIMEOUT_MS
            http.useCaches = false
            http.setRequestProperty("Accept", "application/vnd.github+json")
            http.setRequestProperty("User-Agent", "SecureSnap")
            when (http.responseCode) {
                200 -> read(current, JSONArray(body(http)))
                403, 429 -> UpdateResult.Failed(UpdateResult.Kind.RateLimited)
                else -> UpdateResult.Failed(UpdateResult.Kind.Other)
            }
        } catch (e: Exception) {
            val offline = e is UnknownHostException || e is ConnectException || e is SocketTimeoutException ||
                e is NoRouteToHostException || e is SocketException
            UpdateResult.Failed(if (offline) UpdateResult.Kind.Offline else UpdateResult.Kind.Other)
        } finally {
            connection?.disconnect()
        }
    }

    private fun body(http: HttpsURLConnection): String {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        http.inputStream.use { input ->
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                out.write(buffer, 0, n)
                check(out.size() <= MAX_BYTES) { "Response too large" }
            }
        }
        return out.toString("UTF-8")
    }

    private class Release(val number: List<Int>, val notes: ReleaseNotes, val page: String)

    private fun read(current: List<Int>, array: JSONArray): UpdateResult {
        val releases = (0 until array.length()).mapNotNull { i ->
            val json = array.optJSONObject(i) ?: return@mapNotNull null
            if (json.optBoolean("draft") || json.optBoolean("prerelease")) return@mapNotNull null
            val tag = json.optString("tag_name")
            if (!tag.startsWith("v")) return@mapNotNull null
            val number = ReleaseText.version(tag) ?: return@mapNotNull null
            // optString turns a JSON null into the text "null".
            val body = if (json.isNull("body")) "" else json.optString("body")
            Release(number, ReleaseNotes(tag.removePrefix("v"), body.take(20_000)), json.optString("html_url"))
        }.sortedWith { a, b -> ReleaseText.compare(b.number, a.number) }
        if (releases.isEmpty()) return UpdateResult.Failed(UpdateResult.Kind.Other)
        val newer = releases.filter { ReleaseText.compare(it.number, current) > 0 }
        return if (newer.isEmpty()) {
            UpdateResult.UpToDate(releases.firstOrNull { it.number == current }?.notes)
        } else {
            UpdateResult.Available(newer.first().notes.version, newer.map { it.notes }, trustedPage(newer.first().page))
        }
    }
}

/** The check's state, shared by Home and Settings, and the few things remembered between starts. */
object Updates {

    private const val PREFS = "settings"
    private const val KEY_AUTO = "update_auto_check"
    private const val KEY_LAST_CHECK = "update_last_check"
    private const val KEY_SEEN = "update_seen_version"
    private const val KEY_DISMISSED = "update_dismissed_version"
    private const val DAY_MS = 24 * 60 * 60 * 1000L

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    var checking by mutableStateOf(false)
        private set

    /** The last answer since the app started; failures of automatic checks are not kept. */
    var result by mutableStateOf<UpdateResult?>(null)
        private set

    /** Bumped when a stored value changes, so Compose reads the preferences again. */
    private var changes by mutableStateOf(0)

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun automatic(context: Context): Boolean {
        changes
        return prefs(context).getBoolean(KEY_AUTO, false)
    }

    fun setAutomatic(context: Context, on: Boolean) {
        prefs(context).edit().putBoolean(KEY_AUTO, on).apply()
        changes++
        if (on) checkIfDue(context)
    }

    /** The newer version to tell the user about on Home, or null. */
    fun pendingVersion(context: Context): String? {
        if (!automatic(context)) return null
        val seen = prefs(context).getString(KEY_SEEN, null) ?: return null
        if (seen == prefs(context).getString(KEY_DISMISSED, null)) return null
        val number = ReleaseText.version(seen) ?: return null
        val installed = ReleaseText.version(UpdateChecker.installedVersion(context)) ?: return null
        return seen.takeIf { ReleaseText.compare(number, installed) > 0 }
    }

    fun dismiss(context: Context, version: String) {
        prefs(context).edit().putString(KEY_DISMISSED, version).apply()
        changes++
    }

    fun checkIfDue(context: Context) {
        if (!automatic(context)) return
        val since = System.currentTimeMillis() - prefs(context).getLong(KEY_LAST_CHECK, 0)
        if (since in 0 until DAY_MS) return
        run(context.applicationContext, silent = true)
    }

    fun checkNow(context: Context) = run(context.applicationContext, silent = false)

    private var silentRun = false

    private fun run(context: Context, silent: Boolean) {
        if (checking) {
            // The user asked while an automatic check was running: show them its answer.
            if (!silent) silentRun = false
            return
        }
        checking = true
        silentRun = silent
        if (!silent) result = null
        prefs(context).edit().putLong(KEY_LAST_CHECK, System.currentTimeMillis()).apply()
        scope.launch {
            val answer = UpdateChecker.check(context)
            when (answer) {
                is UpdateResult.Available -> prefs(context).edit().putString(KEY_SEEN, answer.version).apply()
                is UpdateResult.UpToDate -> prefs(context).edit().remove(KEY_SEEN).apply()
                is UpdateResult.Failed -> Unit
            }
            if (!(silentRun && answer is UpdateResult.Failed)) result = answer
            checking = false
            changes++
        }
    }
}
