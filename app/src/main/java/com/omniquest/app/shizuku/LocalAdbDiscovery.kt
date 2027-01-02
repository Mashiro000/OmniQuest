package com.omniquest.app.shizuku

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asExecutor
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.withTimeoutOrNull
import java.net.InetAddress
import java.net.NetworkInterface
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

private const val TAG = "LocalAdbDiscovery"

internal data class LocalAdbEndpoint(
    val host: String,
    val port: Int
)

private fun localInterfaceAddresses(): Set<List<Byte>> = runCatching {
    NetworkInterface.getNetworkInterfaces()?.asSequence()
        ?.flatMap { it.inetAddresses.asSequence() }
        ?.map { it.address.toList() }
        ?.toSet()
        .orEmpty()
}.getOrDefault(emptySet())

private fun matchLocalAddress(candidates: List<InetAddress>, localAddresses: Set<List<Byte>>): String? {
    val matched = candidates.firstOrNull { addr ->
        addr.isLoopbackAddress || addr.address.toList() in localAddresses
    } ?: return null
    return matched.hostAddress?.substringBefore('%')
}

/**
 * Continuously observes local `_adb-tls-pairing._tcp` or `_adb-tls-connect._tcp`
 * advertisements belonging to this headset only.
 */
@Suppress("DEPRECATION")
internal fun observeLocalAdbEndpoint(context: Context, pairing: Boolean): Flow<LocalAdbEndpoint?> = callbackFlow {
    val manager = context.getSystemService(NsdManager::class.java)
    if (manager == null) {
        trySend(null)
        close()
        return@callbackFlow
    }

    val serviceType = if (pairing) "_adb-tls-pairing._tcp" else "_adb-tls-connect._tcp"
    val closed = AtomicBoolean(false)
    val executor = Dispatchers.IO.asExecutor()
    val active = ConcurrentHashMap<String, LocalAdbEndpoint>()
    val infoCallbacks = ConcurrentHashMap<String, NsdManager.ServiceInfoCallback>()

    fun emitLatest() {
        if (!closed.get()) {
            trySend(active.values.lastOrNull())
        }
    }

    val listener = object : NsdManager.DiscoveryListener {
        override fun onDiscoveryStarted(type: String) {
            Log.d(TAG, "Discovery started for $type")
        }

        override fun onDiscoveryStopped(type: String) {
            Log.d(TAG, "Discovery stopped for $type")
        }

        override fun onStartDiscoveryFailed(type: String, error: Int) {
            Log.w(TAG, "Start discovery failed for $type: error=$error")
            close()
        }

        override fun onStopDiscoveryFailed(type: String, error: Int) {
            Log.w(TAG, "Stop discovery failed for $type: error=$error")
        }

        override fun onServiceLost(service: NsdServiceInfo) {
            val name = service.serviceName ?: return
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                infoCallbacks.remove(name)?.let { cb ->
                    runCatching { manager.unregisterServiceInfoCallback(cb) }
                }
            }
            if (active.remove(name) != null) {
                Log.d(TAG, "Service lost: $name")
                emitLatest()
            }
        }

        override fun onServiceFound(service: NsdServiceInfo) {
            val name = service.serviceName ?: return
            val localAddresses = localInterfaceAddresses()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                if (infoCallbacks.containsKey(name)) return
                val cb = object : NsdManager.ServiceInfoCallback {
                    override fun onServiceInfoCallbackRegistrationFailed(errorCode: Int) {
                        Log.w(TAG, "ServiceInfoCallback registration failed for $name: $errorCode")
                        infoCallbacks.remove(name)
                    }

                    override fun onServiceUpdated(info: NsdServiceInfo) {
                        val port = info.port
                        val host = matchLocalAddress(info.hostAddresses, localAddresses)
                        if (port in 1..65535 && host != null) {
                            Log.d(TAG, "Resolved local $serviceType: $name -> $host:$port")
                            active[name] = LocalAdbEndpoint(host, port)
                            emitLatest()
                        }
                    }

                    override fun onServiceLost() {
                        if (active.remove(name) != null) {
                            emitLatest()
                        }
                    }

                    override fun onServiceInfoCallbackUnregistered() {
                        infoCallbacks.remove(name)
                    }
                }
                infoCallbacks[name] = cb
                runCatching {
                    manager.registerServiceInfoCallback(service, executor, cb)
                }.onFailure {
                    Log.w(TAG, "registerServiceInfoCallback failed for $name", it)
                    infoCallbacks.remove(name)
                }
            } else {
                runCatching {
                    manager.resolveService(service, object : NsdManager.ResolveListener {
                        override fun onResolveFailed(info: NsdServiceInfo, error: Int) {
                            Log.w(TAG, "resolveService failed for ${info.serviceName}: $error")
                        }

                        override fun onServiceResolved(info: NsdServiceInfo) {
                            val hostAddr = info.host ?: return
                            val host = matchLocalAddress(listOf(hostAddr), localAddresses) ?: return
                            if (info.port in 1..65535) {
                                Log.d(TAG, "Resolved local $serviceType: $name -> $host:${info.port}")
                                active[name] = LocalAdbEndpoint(host, info.port)
                                emitLatest()
                            }
                        }
                    })
                }
            }
        }
    }

    runCatching {
        manager.discoverServices(serviceType, NsdManager.PROTOCOL_DNS_SD, listener)
    }.onFailure {
        Log.e(TAG, "discoverServices failed for $serviceType", it)
        close()
    }

    awaitClose {
        closed.set(true)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            infoCallbacks.values.forEach { cb ->
                runCatching { manager.unregisterServiceInfoCallback(cb) }
            }
            infoCallbacks.clear()
        }
        runCatching { manager.stopServiceDiscovery(listener) }
    }
}.distinctUntilChanged()

/** Accept advertisements for addresses assigned to this headset only. */
internal suspend fun findLocalAdbEndpoint(
    context: Context,
    pairing: Boolean,
    excludedPort: Int? = null,
    excludedPorts: Set<Int> = emptySet(),
): LocalAdbEndpoint? = withTimeoutOrNull(6_000) {
    observeLocalAdbEndpoint(context, pairing).firstOrNull { endpoint ->
        endpoint != null &&
            endpoint.port in 1..65535 &&
            endpoint.port != excludedPort &&
            endpoint.port !in excludedPorts
    }
}

internal suspend fun findLocalAdbPort(context: Context, pairing: Boolean): Int? =
    findLocalAdbEndpoint(context, pairing)?.port
