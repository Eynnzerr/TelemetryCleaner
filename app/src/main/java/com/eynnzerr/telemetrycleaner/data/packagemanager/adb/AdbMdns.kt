package com.eynnzerr.telemetrycleaner.data.packagemanager.adb

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.util.Log
import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

/** One resolved ADB mDNS service. */
internal data class AdbMdnsService(
    val name: String,
    val host: String,
    val port: Int,
    val localDevice: Boolean,
)

/**
 * Finds ADB Wi-Fi pairing and connection ports published by adbd.
 *
 * Pairing advertisements only exist while the system pairing dialog is open; connection
 * advertisements exist while Wireless debugging is enabled. Both change port on restart.
 */
internal object AdbMdns {
    const val PAIRING_SERVICE = "_adb-tls-pairing._tcp"
    const val CONNECT_SERVICE = "_adb-tls-connect._tcp"
    private const val TAG = "AdbMdns"

    /** Resolves the first matching service for up to [timeoutMillis]. */
    suspend fun findService(
        context: Context,
        serviceType: String,
        timeoutMillis: Long,
        namePrefix: String? = null,
        localOnly: Boolean = true,
    ): AdbMdnsService? {
        val nsd = context.getSystemService(NsdManager::class.java) ?: return null
        val found = Channel<NsdServiceInfo>(Channel.UNLIMITED)
        val listener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(regType: String) = Unit

            override fun onServiceFound(serviceInfo: NsdServiceInfo) {
                Log.i(TAG, "found ${serviceInfo.serviceName} type=${serviceInfo.serviceType}")
                if (namePrefix != null && !serviceInfo.serviceName.startsWith(namePrefix)) return
                found.trySend(serviceInfo)
            }

            override fun onServiceLost(serviceInfo: NsdServiceInfo) = Unit
            override fun onDiscoveryStopped(serviceType: String) = Unit
            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
                Log.w(TAG, "discovery start failed: $errorCode")
                found.close()
            }

            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) = Unit
        }
        val started = runCatching {
            nsd.discoverServices(serviceType, NsdManager.PROTOCOL_DNS_SD, listener)
        }.isSuccess
        if (!started) return null
        return try {
            withTimeoutOrNull(timeoutMillis) {
                for (info in found) {
                    val service = resolve(nsd, info) ?: continue
                    if (!localOnly || service.localDevice) return@withTimeoutOrNull service
                }
                null
            }
        } finally {
            runCatching { nsd.stopServiceDiscovery(listener) }
        }
    }

    private suspend fun resolve(nsd: NsdManager, info: NsdServiceInfo): AdbMdnsService? =
        suspendCancellableCoroutine { continuation ->
            try {
                @Suppress("DEPRECATION")
                nsd.resolveService(info, object : NsdManager.ResolveListener {
                    override fun onResolveFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {
                        Log.w(TAG, "resolve failed for ${serviceInfo.serviceName}: $errorCode")
                        if (continuation.isActive) continuation.resume(null)
                    }

                    override fun onServiceResolved(serviceInfo: NsdServiceInfo) {
                        if (!continuation.isActive) return
                        @Suppress("DEPRECATION")
                        val address = serviceInfo.host
                        if (address == null) {
                            continuation.resume(null)
                            return
                        }
                        val host = (address as? Inet4Address)?.hostAddress ?: address.hostAddress
                        if (host == null) {
                            Log.w(TAG, "resolved ${serviceInfo.serviceName} without host address")
                            continuation.resume(null)
                            return
                        }
                        Log.i(TAG, "resolved ${serviceInfo.serviceName} host=$host port=${serviceInfo.port}")
                        continuation.resume(
                            AdbMdnsService(
                                name = serviceInfo.serviceName,
                                host = host,
                                port = serviceInfo.port,
                                localDevice = isLocal(host),
                            ),
                        )
                    }
                })
            } catch (_: IllegalArgumentException) {
                if (continuation.isActive) continuation.resume(null)
            } catch (_: SecurityException) {
                if (continuation.isActive) continuation.resume(null)
            }
        }

    /** Reports whether [host] belongs to this device, including loopback. */
    private fun isLocal(host: String): Boolean {
        if (host == "127.0.0.1" || host == "::1" || host.equals("localhost", ignoreCase = true)) return true
        return runCatching {
            val target = InetAddress.getByName(host.substringBefore('%'))
            NetworkInterface.getNetworkInterfaces().toList().flatMap { it.inetAddresses.toList() }
                .any { it.address.contentEquals(target.address) }
        }.getOrDefault(false)
    }
}
