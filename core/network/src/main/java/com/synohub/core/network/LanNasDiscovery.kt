package com.synohub.core.network

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.serialization.json.*
import okhttp3.Request
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.Socket

data class DiscoveredNas(
    val host: String,
    val port: Int,
    val useHttps: Boolean,
    val displayName: String
)

internal fun preferredDsmEndpoint(host:String,hintPort:Int,secureHint:Boolean,name:String,
    verify:(String,Int,Boolean)->Boolean):DiscoveredNas? {
    val securePort=if(secureHint)hintPort else 5001
    if(verify(host,securePort,true)) return DiscoveredNas(host,securePort,true,name)
    if(!secureHint && verify(host,hintPort,false)) return DiscoveredNas(host,hintPort,false,name)
    return null
}

internal fun verifiedDsmDiscoveryResponse(body:String):Boolean = runCatching {
    val root=Json.parseToJsonElement(body).jsonObject
    root["success"]?.jsonPrimitive?.booleanOrNull==true && root["data"]?.jsonObject?.get("SYNO.API.Auth") is JsonObject
}.getOrDefault(false)

class LanNasDiscovery(
    private val context: Context
) {
    private val httpProbe = HttpClientFactory.create(
        trustSelfSigned = false,
        connectTimeoutMs = 700L,
        readTimeoutMs = 700L
    ).newBuilder().followRedirects(false).followSslRedirects(false).build()

    fun discover(): Flow<List<DiscoveredNas>> = channelFlow {
        val mutex = Mutex()
        val found = LinkedHashMap<String, DiscoveredNas>()

        suspend fun recordIfNew(nas: DiscoveredNas) {
            val key = nas.host
            val snapshot = mutex.withLock {
                val old=found[key]
                if (old!=null && (old.useHttps || !nas.useHttps)) return@withLock null
                found[key] = nas
                found.values.sortedWith(compareBy({ it.host }, { it.port }))
            }
            if (snapshot != null) {
                trySend(snapshot)
            }
        }

        val nsdManager = context.getSystemService(NsdManager::class.java)
        val nsdListeners = mutableListOf<NsdManager.DiscoveryListener>()
        if (nsdManager != null) {
            listOf("_http._tcp.", "_https._tcp.").forEach { serviceType ->
                val isHttps = serviceType == "_https._tcp."
                val listener = createDiscoveryListener(
                    nsdManager = nsdManager,
                    isHttps = isHttps,
                    onResolved = { host, port, name ->
                        launch(Dispatchers.IO) {
                            preferredDsmEndpoint(host,port,isHttps,name,::verifyDsm)?.let { recordIfNew(it) }
                        }
                    }
                )
                runCatching {
                    nsdManager.discoverServices(serviceType, NsdManager.PROTOCOL_DNS_SD, listener)
                    nsdListeners += listener
                }
            }
        }

        val scanJob = launch(Dispatchers.IO) {
            val prefix = findLocalIpv4Prefix() ?: return@launch
            val semaphore = Semaphore(64)
            coroutineScope {
                for (octet in 1..254) {
                    val ip = "$prefix.$octet"
                    launch {
                        semaphore.withPermit {
                            preferredDsmEndpoint(ip,5000,false,"Synology NAS ($ip)",::verifyDsm)?.let { recordIfNew(it) }
                        }
                    }
                }
            }
        }

        awaitClose {
            scanJob.cancel()
            nsdListeners.forEach { listener ->
                runCatching { nsdManager?.stopServiceDiscovery(listener) }
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun createDiscoveryListener(
        nsdManager: NsdManager,
        isHttps: Boolean,
        onResolved: (host: String, port: Int, name: String) -> Unit
    ): NsdManager.DiscoveryListener = object : NsdManager.DiscoveryListener {
        override fun onDiscoveryStarted(serviceType: String) = Unit
        override fun onDiscoveryStopped(serviceType: String) = Unit
        override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) = Unit
        override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) = Unit
        override fun onServiceLost(serviceInfo: NsdServiceInfo) = Unit

        override fun onServiceFound(serviceInfo: NsdServiceInfo) {
            val portHint = serviceInfo.port
            val nameHint = serviceInfo.serviceName.orEmpty()
            val maybeSynology = nameHint.contains("syno", ignoreCase = true) ||
                nameHint.contains("ds", ignoreCase = true) ||
                nameHint.contains("nas", ignoreCase = true) ||
                portHint == 5000 || portHint == 5001 || portHint <= 0
            if (!maybeSynology) return

            nsdManager.resolveService(serviceInfo, object : NsdManager.ResolveListener {
                override fun onResolveFailed(si: NsdServiceInfo, errorCode: Int) = Unit
                override fun onServiceResolved(resolved: NsdServiceInfo) {
                    val host = resolved.host?.hostAddress ?: return
                    val port = resolved.port.takeIf { it > 0 } ?: if (isHttps) 5001 else 5000
                    if (port == 5000 || port == 5001 || nameHint.contains("syno", ignoreCase = true)) {
                        onResolved(host, port, resolved.serviceName.ifBlank { "Synology NAS ($host)" })
                    }
                }
            })
        }
    }

    private fun findLocalIpv4Prefix(): String? {
        val interfaces = NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
        val candidates = interfaces
            .filter { it.isUp && !it.isLoopback }
            .sortedByDescending { it.name.startsWith("wlan") }

        for (iface in candidates) {
            for (addr in iface.inetAddresses.toList()) {
                if (addr is Inet4Address && !addr.isLoopbackAddress && addr.isSiteLocalAddress) {
                    val parts = addr.hostAddress?.split('.') ?: continue
                    if (parts.size == 4) {
                        return "${parts[0]}.${parts[1]}.${parts[2]}"
                    }
                }
            }
        }
        return null
    }

    private fun tcpOpen(host: String, port: Int): Boolean = runCatching {
        Socket().use { socket ->
            socket.connect(InetSocketAddress(host, port), 350)
            true
        }
    }.getOrDefault(false)

    private fun verifyDsm(host: String, port: Int, useHttps: Boolean): Boolean = runCatching {
        if(!tcpOpen(host,port)) return false
        val scheme = if (useHttps) "https" else "http"
        val authority=if(host.contains(':')) "[$host]" else host
        val url = "$scheme://$authority:$port/webapi/query.cgi?api=SYNO.API.Info&version=1&method=query&query=SYNO.API.Auth"
        // Anonymous capability probe only. A self-signed LAN NAS may not have the IP in its
        // certificate. Keep its temporary pin confined to this host/request, never the login store.
        val probeClient=if(useHttps) HttpClientFactory.create(trustSelfSigned=true,
            allowedPinnedHosts=setOf(host),connectTimeoutMs=900L,readTimeoutMs=900L).newBuilder()
            .followRedirects(false).followSslRedirects(false).build() else httpProbe
        probeClient.newCall(Request.Builder().url(url).get().build()).execute().use { resp ->
            if (!resp.isSuccessful) return@use false
            val body = resp.body?.string().orEmpty()
            verifiedDsmDiscoveryResponse(body)
        }
    }.getOrDefault(false)
}
