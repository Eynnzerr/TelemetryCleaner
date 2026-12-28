package com.eynnzerr.telemetrycleaner.data.packagemanager.adb

import android.content.Context
import android.os.Build
import android.provider.Settings
import android.util.Log
import com.eynnzerr.telemetrycleaner.data.isAdbWirelessSupported
import java.io.File
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.SecureRandom
import java.util.Collections
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Result of one pairing attempt with the system Wireless debugging pairing server. */
internal enum class AdbPairOutcome { PAIRED, INVALID_CODE, NOT_FOUND, FAILED }

/** Keeps only up to six digits from a pairing code typed in the dialog or a notification reply. */
internal fun normalizeAdbPairingCode(raw: String): String = raw.filter(Char::isDigit).take(6)

/**
 * Recognizes the Java pairing client's code rejection messages (wrong or expired code).
 * The client reports user-visible messages in Chinese, so classification stays narrow.
 */
internal fun isInvalidPairingCodeMessage(message: String?): Boolean {
    val text = message ?: return false
    return text.contains("配对码") && (text.contains("错误") || text.contains("过期"))
}

/**
 * Owns this phone's Wireless debugging pairing and ADB transport.
 *
 * After the one-time pairing the app switches adbd to a fixed legacy TCP port when needed,
 * mirroring `adb tcpip <port>`. That legacy listener keeps working after Wireless debugging
 * is turned off, until the phone restarts (the port cannot survive a boot without root).
 */
internal class AdbWirelessConnection(private val context: Context) {
    private val preferences = context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)
    private val keyDirectory = File(context.filesDir, "adb")
    private val mutex = Mutex()

    @Volatile
    private var keys: AdbKeyMaterial? = null

    /** Android 11 introduced Wireless debugging. */
    fun isSupported(): Boolean = isAdbWirelessSupported(Build.VERSION.SDK_INT)

    /** Whether this install completed a pairing and still has its key. */
    fun isPaired(): Boolean = preferences.getBoolean(PAIRED, false) &&
        File(keyDirectory, "adbkey").isFile && File(keyDirectory, "adbkey.cert").isFile

    /**
     * Pairs with the system pairing server currently shown on this phone.
     *
     * A non-null [port] is the pairing port already discovered by the notification service,
     * dialed over loopback. Without it the pairing service is searched over mDNS.
     */
    suspend fun pair(code: String, port: Int? = null): AdbPairOutcome = withContext(Dispatchers.IO) {
        if (!isSupported()) return@withContext AdbPairOutcome.FAILED
        val normalizedCode = normalizeAdbPairingCode(code)
        if (normalizedCode.length != 6) return@withContext AdbPairOutcome.INVALID_CODE
        mutex.withLock {
            runCatching {
                val material = loadKeys()
                val service = if (port != null) {
                    AdbMdnsService(
                        name = "notification",
                        host = PAIRING_LOOPBACK,
                        port = port,
                        localDevice = true,
                    )
                } else {
                    AdbMdns.findService(
                        context = context,
                        serviceType = AdbMdns.PAIRING_SERVICE,
                        timeoutMillis = PAIR_DISCOVERY_TIMEOUT_MS,
                        namePrefix = "adb-",
                        localOnly = true,
                    )
                } ?: return@withLock AdbPairOutcome.NOT_FOUND
                val host = if (port != null) PAIRING_LOOPBACK else service.host
                Log.i(TAG, "pairing at $host:${service.port}")
                val result = AdbPairClient.pair(
                    host,
                    service.port,
                    normalizedCode,
                    material.privateKey,
                    material.certPem,
                    material.publicKeyLine,
                )
                Log.i(TAG, "pair result ok=${result.ok}: ${result.message}")
                when {
                    result.ok -> {
                        preferences.edit().putBoolean(PAIRED, true).apply()
                        AdbPairOutcome.PAIRED
                    }
                    isInvalidPairingCodeMessage(result.message) -> AdbPairOutcome.INVALID_CODE
                    else -> AdbPairOutcome.FAILED
                }
            }.getOrElse { failure ->
                Log.w(TAG, "pairing failed", failure)
                AdbPairOutcome.FAILED
            }
        }
    }

    /** Opens, or reopens, the ADB shell transport. */
    suspend fun connect(): AdbShellExecutor? = withContext(Dispatchers.IO) {
        if (!isSupported() || !isPaired()) return@withContext null
        mutex.withLock {
            runCatching { connectLocked() }.getOrNull()
        }
    }

    /** Checks a live transport by opening a fresh shell. */
    suspend fun isAlive(executor: AdbShellExecutor): Boolean = withContext(Dispatchers.IO) {
        executor.ping()
    }

    /** Remembers the port chosen for the fixed listener. */
    fun close() = Unit

    /** Last time the loopback fallback ran, to avoid scanning on every short retry. */
    private var lastLocalProbeAt = 0L
    private val localProbeLock = Any()

    /** Saves a manual fixed port; null restores automatic selection. */
    fun setFixedPort(port: Int?) {
        preferences.edit().putInt(FIXED_PORT, port ?: 0).remove(PORT).apply()
    }

    private suspend fun connectLocked(): AdbShellExecutor? {
        val material = loadKeys()

        // The fixed legacy port works without Wireless debugging being enabled.
        val remembered = preferences.getInt(PORT, 0)
        if (remembered > 0) {
            legacy(material, remembered)?.let {
                Log.i(TAG, "connected on remembered legacy port $remembered")
                return it
            }
            Log.i(TAG, "remembered legacy port $remembered unavailable")
        }

        val rememberedTls = preferences.getInt(TLS_PORT, 0)
        if (rememberedTls > 0 && isWirelessDebuggingEnabled()) {
            val executor = tlsExecutor(material, rememberedTls)
            if (executor.ping()) {
                Log.i(TAG, "connected on remembered TLS port $rememberedTls")
                return executor
            }
            Log.i(TAG, "remembered TLS port $rememberedTls unavailable")
        }

        // Wireless debugging is enabled: find its current TLS port and connect.
        val service = AdbMdns.findService(
            context = context,
            serviceType = AdbMdns.CONNECT_SERVICE,
            timeoutMillis = CONNECT_DISCOVERY_TIMEOUT_MS,
            localOnly = true,
        ) ?: localTlsService(material) ?: run {
            Log.i(TAG, "no wireless debugging connect service")
            return null
        }
        Log.i(TAG, "TLS service ${service.name} at ${service.host}:${service.port}")
        val probeClient = openTlsClient(material, service.port) ?: run {
            Log.i(TAG, "TLS connection failed after scan/resolve")
            return null
        }
        val probe = try {
            probeClient.shellV2(
                "getprop service.adb.tcp.port; echo ---; cat /proc/net/tcp /proc/net/tcp6 2>/dev/null",
            )
        } catch (failure: Exception) {
            Log.i(TAG, "TLS shell probe failed: ${failure.message}")
            runCatching { probeClient.close() }
            return null
        }
        val property = probe.output.substringBefore("\n---").substringBefore("\n").trim()
        val tables = probe.output.substringAfter("\n---", "")
        val existing = property.toIntOrNull()?.takeIf { it in 1024..65535 }
        val manual = manualPort()
        Log.i(TAG, "TLS connected, service.adb.tcp.port=$property")

        // In automatic mode adopt any fixed listener another tool already started.
        if (manual == null) {
            val candidates = buildList {
                if (existing != null) add(existing)
                addAll(discoverLegacyPorts(tables, service.port))
            }.distinct()
            for (candidate in candidates) {
                legacy(material, candidate)?.let {
                    runCatching { probeClient.close() }
                    preferences.edit().putInt(PORT, candidate).apply()
                    Log.i(TAG, "adopted existing legacy port $candidate")
                    return it
                }
            }
            Log.i(TAG, "no existing legacy port adopted")
        }

        val port = manual ?: findFreePort()
        Log.i(TAG, "switching adbd to legacy port $port")
        runCatching { probeClient.close() }
        val switchClient = openTlsClient(material, service.port)
        if (switchClient != null) {
            runCatching { switchClient.requestTcpip(port) }
                .onFailure { Log.i(TAG, "tcpip switch failed: ${it.message}") }
            runCatching { switchClient.close() }
        }
        repeat(LEGACY_CONNECT_ATTEMPTS) { attempt ->
            delay(LEGACY_CONNECT_DELAY_MS * (attempt + 1))
            legacy(material, port)?.let {
                preferences.edit().putInt(PORT, port).apply()
                Log.i(TAG, "switched to legacy port $port")
                return it
            }
        }
        // Some Android 13 ROMs accept TLS connections but never create the legacy listener.
        // Keep using the authenticated TLS port (Wireless debugging remains on).
        val tlsExecutor = tlsExecutor(material, service.port)
        if (tlsExecutor.ping()) {
            preferences.edit().putInt(TLS_PORT, service.port).apply()
            Log.i(TAG, "using TLS transport on port ${service.port}")
            return tlsExecutor
        }
        Log.i(TAG, "TLS transport unavailable after legacy switch")
        return null
    }

    private fun tlsClient(material: AdbKeyMaterial, port: Int): AdbClient {
        val client = AdbClient().apply {
            tls = true
            setClientCert(material.privateKey, material.certPem)
        }
        try {
            if (!client.connect("127.0.0.1", port, material.privateKey)) {
                throw IllegalStateException("TLS ADB authorization failed")
            }
            return client
        } catch (failure: Exception) {
            runCatching { client.close() }
            throw failure
        }
    }

    /** Retries a TLS connection briefly; adbd can still be tearing down the probe transport. */
    private suspend fun openTlsClient(material: AdbKeyMaterial, port: Int): AdbClient? {
        repeat(TLS_CONNECT_ATTEMPTS) { attempt ->
            try {
                return tlsClient(material, port)
            } catch (failure: Exception) {
                Log.i(TAG, "TLS connect attempt ${attempt + 1} failed: ${failure.message}")
                if (attempt + 1 < TLS_CONNECT_ATTEMPTS) delay(TLS_RETRY_DELAY_MS)
            }
        }
        return null
    }

    private fun tlsExecutor(material: AdbKeyMaterial, port: Int): AdbShellExecutor =
        AdbShellExecutor { tlsClient(material, port) }

    /**
     * Some ROMs do not publish adbd's TLS port over mDNS (or their NsdService resolves it
     * incorrectly). Since the backend only talks to this device, probe loopback in the kernel
     * ephemeral range and keep a port that completes ADB TLS authentication with this app's key.
     * The normal mDNS path and remembered legacy port are still tried first.
     */
    private fun localTlsService(material: AdbKeyMaterial): AdbMdnsService? {
        if (!isWirelessDebuggingEnabled()) return null
        synchronized(localProbeLock) {
            val now = System.currentTimeMillis()
            if (now - lastLocalProbeAt < LOCAL_PROBE_INTERVAL_MS) return null
            lastLocalProbeAt = now
        }
        for (port in scanLocalPorts()) {
            val authenticated = runCatching {
                tlsClient(material, port).close()
            }.isSuccess
            if (authenticated) {
                Log.i(TAG, "local loopback scan found ADB TLS port $port")
                return AdbMdnsService(
                    name = "local-loopback",
                    host = "127.0.0.1",
                    port = port,
                    localDevice = true,
                )
            }
        }
        Log.i(TAG, "local loopback scan found no ADB TLS server")
        return null
    }

    private fun isWirelessDebuggingEnabled(): Boolean = runCatching {
        Settings.Global.getInt(context.contentResolver, "adb_wifi_enabled", 0) == 1
    }.getOrDefault(true)

    /** Probes localhost only. The TLS server port is assigned from the ephemeral range. */
    private fun scanLocalPorts(): List<Int> {
        val openPorts = Collections.synchronizedList(mutableListOf<Int>())
        val nextPort = AtomicInteger(LOCAL_SCAN_START)
        val workers = List(LOCAL_SCAN_WORKERS) {
            Thread {
                while (true) {
                    val port = nextPort.getAndIncrement()
                    if (port > LOCAL_SCAN_END) return@Thread
                    try {
                        Socket().use { socket ->
                            socket.connect(InetSocketAddress("127.0.0.1", port), LOCAL_SCAN_TIMEOUT_MS)
                        }
                        openPorts.add(port)
                    } catch (_: Exception) {
                        // Closed port; keep probing.
                    }
                }
            }.apply {
                isDaemon = true
                start()
            }
        }
        workers.forEach { it.join(LOCAL_SCAN_JOIN_MS) }
        return openPorts.sorted()
    }

    /** Builds an executor that opens fresh connections to the plain legacy port on loopback. */
    private fun legacy(material: AdbKeyMaterial, port: Int): AdbShellExecutor? {
        val executor = AdbShellExecutor {
            val client = AdbClient()
            try {
                if (!client.connect("127.0.0.1", port, material.privateKey)) {
                    throw IllegalStateException("legacy ADB authorization failed")
                }
                client
            } catch (failure: Exception) {
                runCatching { client.close() }
                throw failure
            }
        }
        return executor.takeIf { it.ping() }
    }

    /** Reads fixed listener candidates owned by the shell UID from the kernel TCP tables. */
    private fun discoverLegacyPorts(tables: String, tlsPort: Int): List<Int> = tables.lineSequence()
        .mapNotNull { line ->
            val fields = line.trim().split(Regex("\\s+"))
            if (fields.size < 8 || !fields[3].equals("0A", ignoreCase = true)) return@mapNotNull null
            if (fields[7] != "2000") return@mapNotNull null
            val local = fields[1]
            val address = local.substringBeforeLast(':')
            val port = local.substringAfterLast(':').toIntOrNull(16) ?: return@mapNotNull null
            if (port !in 1024..65535 || port == tlsPort) return@mapNotNull null
            if (address != "00000000" && address != "0".repeat(32)) return@mapNotNull null
            port
        }.distinct().toList()

    /** Picks an unused port from a high range so installs do not collide with other tools. */
    private fun findFreePort(): Int {
        val random = SecureRandom()
        repeat(FREE_PORT_ATTEMPTS) {
            val port = FREE_PORT_START + random.nextInt(FREE_PORT_RANGE)
            try {
                ServerSocket().use { socket ->
                    socket.bind(InetSocketAddress(port))
                }
                return port
            } catch (_: Exception) {
                // Port is in use or not bindable; try another one.
            }
        }
        return DEFAULT_LEGACY_PORT
    }

    /** Null means automatic selection. */
    private fun manualPort(): Int? =
        preferences.getInt(FIXED_PORT, 0).takeIf { it in 1024..65535 }

    private fun loadKeys(): AdbKeyMaterial {
        keys?.let { return it }
        return AdbKeyMaterialStore.loadOrCreate(keyDirectory).also { keys = it }
    }

    private companion object {
        const val TAG = "AdbWireless"
        const val PREFERENCES = "adb_wireless"
        const val PAIRED = "paired"
        const val PORT = "legacy_port"
        const val TLS_PORT = "tls_port"
        const val FIXED_PORT = "fixed_port"
        const val PAIRING_LOOPBACK = "127.0.0.1"
        const val DEFAULT_LEGACY_PORT = 5555
        const val FREE_PORT_START = 40000
        const val FREE_PORT_RANGE = 10000
        const val FREE_PORT_ATTEMPTS = 32
        const val LOCAL_SCAN_START = 32768
        const val LOCAL_SCAN_END = 60999
        const val LOCAL_SCAN_WORKERS = 64
        const val LOCAL_SCAN_TIMEOUT_MS = 120
        const val LOCAL_SCAN_JOIN_MS = 8_000L
        const val LOCAL_PROBE_INTERVAL_MS = 30_000L
        const val PAIR_DISCOVERY_TIMEOUT_MS = 90_000L
        const val CONNECT_DISCOVERY_TIMEOUT_MS = 5_000L
        const val LEGACY_CONNECT_ATTEMPTS = 4
        const val LEGACY_CONNECT_DELAY_MS = 500L
        const val TLS_CONNECT_ATTEMPTS = 3
        const val TLS_RETRY_DELAY_MS = 150L
    }
}
