package com.eynnzerr.telemetrycleaner.data.packagemanager.adb

import android.content.Context
import android.os.Build
import android.util.Log
import java.io.File
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.security.SecureRandom
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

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
    fun isSupported(): Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R

    /** Whether this install completed a pairing and still has its key. */
    fun isPaired(): Boolean = preferences.getBoolean(PAIRED, false) &&
        File(keyDirectory, "adbkey").isFile && File(keyDirectory, "adbkey.cert").isFile

    /** Pairs with the system pairing server currently shown on this phone. */
    suspend fun pair(code: String): Boolean = withContext(Dispatchers.IO) {
        if (!isSupported()) return@withContext false
        mutex.withLock {
            runCatching {
                val material = loadKeys()
                val service = AdbMdns.findService(
                    context = context,
                    serviceType = AdbMdns.PAIRING_SERVICE,
                    timeoutMillis = PAIR_DISCOVERY_TIMEOUT_MS,
                    namePrefix = "adb-",
                    localOnly = true,
                ) ?: return@withLock false
                Log.i(TAG, "pairing at ${service.host}:${service.port}")
                val result = AdbPairClient.pair(
                    service.host,
                    service.port,
                    code,
                    material.privateKey,
                    material.certPem,
                    material.publicKeyLine,
                )
                Log.i(TAG, "pair result ok=${result.ok}: ${result.message}")
                if (result.ok) {
                    preferences.edit().putBoolean(PAIRED, true).apply()
                }
                result.ok
            }.getOrDefault(false)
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

        // Wireless debugging is enabled: find its current TLS port and connect.
        val service = AdbMdns.findService(
            context = context,
            serviceType = AdbMdns.CONNECT_SERVICE,
            timeoutMillis = CONNECT_DISCOVERY_TIMEOUT_MS,
            localOnly = true,
        ) ?: run {
            Log.i(TAG, "no wireless debugging connect service")
            return null
        }
        Log.i(TAG, "TLS service ${service.name} at ${service.host}:${service.port}")
        val probeClient = tlsClient(material, service.port)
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
        val switchClient = runCatching { tlsClient(material, service.port) }.getOrNull()
        if (switchClient != null) {
            runCatching { switchClient.requestTcpip(port) }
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
        const val FIXED_PORT = "fixed_port"
        const val DEFAULT_LEGACY_PORT = 5555
        const val FREE_PORT_START = 40000
        const val FREE_PORT_RANGE = 10000
        const val FREE_PORT_ATTEMPTS = 32
        const val PAIR_DISCOVERY_TIMEOUT_MS = 90_000L
        const val CONNECT_DISCOVERY_TIMEOUT_MS = 5_000L
        const val LEGACY_CONNECT_ATTEMPTS = 4
        const val LEGACY_CONNECT_DELAY_MS = 500L
    }
}
