package com.zeshan.securesnap

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Process
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.io.Closeable
import java.net.NetworkInterface
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** Finds this phone's own Wireless debugging ports, which change every time. */
class AdbPorts(
    context: Context,
    private val type: String,
    /** The service is gone: Android closed the pairing window, or Wireless debugging went off. */
    private val lost: (name: String) -> Unit = {},
    private val found: (name: String, port: Int) -> Unit,
) : Closeable {

    private val nsd = context.applicationContext.getSystemService(NsdManager::class.java)
    private val listener = object : NsdManager.DiscoveryListener {
        override fun onServiceFound(info: NsdServiceInfo) = resolve(info, 3)
        override fun onServiceLost(info: NsdServiceInfo) {
            if (!closed) lost(info.serviceName)
        }
        override fun onDiscoveryStarted(type: String) = Unit
        override fun onDiscoveryStopped(type: String) = Unit
        override fun onStartDiscoveryFailed(type: String, error: Int) {
            Log.w("SecureSnap", "looking for $type failed: $error")
        }
        override fun onStopDiscoveryFailed(type: String, error: Int) = Unit
    }
    @Volatile private var closed = false

    init {
        nsd.discoverServices(type, NsdManager.PROTOCOL_DNS_SD, listener)
    }

    @Suppress("DEPRECATION")
    private fun resolve(info: NsdServiceInfo, tries: Int) {
        if (closed) return
        nsd.resolveService(info, object : NsdManager.ResolveListener {
            override fun onServiceResolved(resolved: NsdServiceInfo) {
                // Other phones on the same Wi-Fi announce the same service.
                if (!closed && isThisPhone(resolved)) found(info.serviceName, resolved.port)
            }

            // Android resolves one service at a time.
            override fun onResolveFailed(failed: NsdServiceInfo, error: Int) {
                if (tries > 0) resolve(info, tries - 1)
            }
        })
    }

    @Suppress("DEPRECATION")
    private fun isThisPhone(info: NsdServiceInfo): Boolean = runCatching {
        NetworkInterface.getByInetAddress(info.host) != null
    }.getOrDefault(false)

    override fun close() {
        if (closed) return
        closed = true
        runCatching { nsd.stopServiceDiscovery(listener) }
    }

    companion object {
        const val CONNECT = "_adb-tls-connect._tcp"
        const val PAIRING = "_adb-tls-pairing._tcp"
    }
}

/** Starts the helper through Wireless debugging. */
object Connector {

    private const val TAG = "SecureSnap"
    private const val FIND_MS = 12_000L
    private const val REPORT_MS = 12_000L

    enum class Problem(val text: Int) {
        NotFound(R.string.access_error_not_found),
        NotPaired(R.string.access_error_not_paired),
        NoReport(R.string.access_error_no_report),
        Other(R.string.access_error_other),
    }

    /** Observed by the setup screen. */
    var working by mutableStateOf(false)
        private set
    var problem by mutableStateOf<Problem?>(null)
        private set

    private val mutex = Mutex()

    /** Main thread. Returns null when the helper runs, otherwise what went wrong. */
    suspend fun start(context: Context): Problem? {
        val app = context.applicationContext
        if (OwnAccess.running()) return null
        if (!mutex.tryLock()) return null
        working = true
        problem = null
        try {
            problem = withContext(Dispatchers.IO) { connect(app) }
            return problem
        } finally {
            working = false
            mutex.unlock()
        }
    }

    private suspend fun connect(app: Context): Problem? {
        val ports = Channel<Int>(Channel.UNLIMITED)
        var last: Problem = Problem.NotFound
        val done = AdbPorts(app, AdbPorts.CONNECT) { _, port -> ports.trySend(port) }.use {
            withTimeoutOrNull(FIND_MS) {
                val identity = AdbIdentity.load(app)
                for (port in ports) {
                    try {
                        AdbConnection.open(identity, port).use { adb ->
                            adb.shell(HelperMain.command(app.applicationInfo.sourceDir, Process.myUid()))
                        }
                        return@withTimeoutOrNull true
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: NotPairedException) {
                        Log.w(TAG, "wireless debugging refused our key")
                        last = Problem.NotPaired
                        return@withTimeoutOrNull false
                    } catch (e: Exception) {
                        // An announcement from before the last restart can still be around: try the next one.
                        Log.w(TAG, "wireless debugging: $e")
                        last = Problem.Other
                    }
                }
                false
            }
        }
        if (done != true) {
            if (last == Problem.NotPaired) OwnAccess.setPaired(app, false)
            return last
        }
        OwnAccess.setPaired(app, true)
        return if (withTimeoutOrNull(REPORT_MS) { while (!OwnAccess.running()) delay(100); true } == true) null else Problem.NoReport
    }
}
