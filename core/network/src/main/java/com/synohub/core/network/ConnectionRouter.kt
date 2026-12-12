package com.synohub.core.network

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume

internal fun isPrivateLanIpv4(host: String): Boolean {
    val parts = host.trim().split('.')
    if (parts.size != 4) return false
    val octets = parts.map { it.toIntOrNull() ?: return false }
    if (octets.any { it !in 0..255 }) return false
    val a = octets[0]
    val b = octets[1]
    return a == 10 || (a == 172 && b in 16..31) || (a == 192 && b == 168) || (a == 169 && b == 254)
}

internal data class PhysicalUplink(val handle: Long, val transport: EasyTierUplinkTransport)

internal fun selectPhysicalUplink(defaultHandle: Long, defaultTransports: Int, candidates: Collection<PhysicalUplink>): PhysicalUplink? {
    candidates.firstOrNull { it.handle == defaultHandle }?.let { return it }
    fun preferred(transport: EasyTierUplinkTransport) = defaultTransports and
        (1 shl if (transport == EasyTierUplinkTransport.WIFI) NetworkCapabilities.TRANSPORT_WIFI else NetworkCapabilities.TRANSPORT_CELLULAR) != 0
    return candidates.minWithOrNull(compareBy({ !preferred(it.transport) }, { it.transport != EasyTierUplinkTransport.WIFI }, { it.handle }))
}

/**
 * Single authority for choosing between LAN direct and embedded EasyTier `--no-tun` tunnel.
 */
class ConnectionRouter(
    private val tunnelEngine: TunnelEngine,
    private val probeTimeoutMs: Long = 800L,
    private val easyTierPollTimeoutMs: Long = 30_000L,
    private val easyTierPollIntervalMs: Long = 500L,
    private val onPinCertificate: ((NetworkConfig,String) -> Unit)? = null
) {

    private val mutex = Mutex()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile private var config: NetworkConfig = NetworkConfig()
    @Volatile
    private var lastConnectedBaseUrl: String? = null
    private var probeClient: OkHttpClient = HttpClientFactory.create(
        trustSelfSigned = false,
        connectTimeoutMs = probeTimeoutMs,
        readTimeoutMs = probeTimeoutMs
    )
    private var networkCallback: ConnectivityManager.NetworkCallback? = null
    private var physicalCallback: ConnectivityManager.NetworkCallback? = null
    private var connectivityManager: ConnectivityManager? = null
    private val physicalUplinks = mutableMapOf<Long, PhysicalUplink>()
    private data class DefaultPath(val handle: Long, val transports: Int, val viaVpn: Boolean, val uplink: PhysicalUplink?)
    @Volatile private var lastPath: DefaultPath? = null
    @Volatile private var resolvedPath: DefaultPath? = null
    private var handover: Job? = null
    @Volatile private var followNetwork = false

    private val _state = MutableStateFlow<ConnectionState>(ConnectionState.Disconnected)
    val state: StateFlow<ConnectionState> = _state.asStateFlow()

    val tunnelRunning: StateFlow<Boolean> get() = tunnelEngine.isRunning
    val tunnelLogs: StateFlow<List<String>> get() = tunnelEngine.logs
    val tunnelLinkStatus: StateFlow<EasyTierLinkStatus> get() = tunnelEngine.linkStatus

    fun configure(newConfig: NetworkConfig) {
        if (config.trustSelfSigned != newConfig.trustSelfSigned ||
            config.pinnedCertSha256 != newConfig.pinnedCertSha256 ||
            config.lanHost != newConfig.lanHost || config.lanPort != newConfig.lanPort || config.useHttps != newConfig.useHttps
        ) {
            val allowedHosts = setOf("127.0.0.1", "localhost", newConfig.lanHost.trim().lowercase())
                .filter { it.isNotEmpty() }
                .toSet()
            probeClient = HttpClientFactory.create(
                trustSelfSigned = newConfig.trustSelfSigned,
                pinnedCertSha256 = newConfig.pinnedCertSha256,
                allowedPinnedHosts = allowedHosts,
                onPinCertificate = { pin -> onPinCertificate?.invoke(newConfig,pin) },
                connectTimeoutMs = probeTimeoutMs,
                readTimeoutMs = probeTimeoutMs
            )
        }
        config = newConfig
    }

    @Suppress("DEPRECATION") // Seed once; subsequent updates come from the two NetworkCallbacks.
    @Synchronized fun observeNetworkChanges(context: Context) {
        if (networkCallback != null) return
        val cm = context.getSystemService(ConnectivityManager::class.java) ?: return
        connectivityManager = cm
        for (net in cm.allNetworks) cm.getNetworkCapabilities(net)?.let { updatePhysical(net, it) }
        val defaultNetwork = cm.activeNetwork
        val defaultCaps = defaultNetwork?.let(cm::getNetworkCapabilities)
        if (defaultNetwork != null && defaultCaps != null) updateDefault(defaultNetwork, defaultCaps, recheck = true)
        val uplinks = object : ConnectivityManager.NetworkCallback() {
            override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
                synchronized(this@ConnectionRouter) {
                    if (physicalCallback !== this) return
                    updatePhysical(network, caps)
                    physicalUplinkChanged()
                }
            }

            override fun onLost(network: Network) {
                synchronized(this@ConnectionRouter) {
                    if (physicalCallback === this && physicalUplinks.remove(network.networkHandle) != null) physicalUplinkChanged()
                }
            }
        }
        physicalCallback = uplinks
        cm.registerNetworkCallback(NetworkRequest.Builder()
            .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
            .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
            .addTransportType(NetworkCapabilities.TRANSPORT_CELLULAR)
            .build(), uplinks)
        val callback = object : ConnectivityManager.NetworkCallback() {
            private var first = defaultCaps == null

            override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
                synchronized(this@ConnectionRouter) {
                    if (networkCallback !== this) return
                    updateDefault(network, caps, recheck = first)
                    first = false
                }
            }

            override fun onLost(network: Network) {
                synchronized(this@ConnectionRouter) {
                    if (networkCallback === this) onDefaultLost(network.networkHandle)
                }
            }
        }
        networkCallback = callback
        cm.registerDefaultNetworkCallback(callback)
    }

    private fun updateDefault(network: Network, caps: NetworkCapabilities, recheck: Boolean) {
        // A VPN can retain its handle when changing the physical uplink.
        val transports = listOf(NetworkCapabilities.TRANSPORT_WIFI, NetworkCapabilities.TRANSPORT_CELLULAR,
            NetworkCapabilities.TRANSPORT_ETHERNET).fold(0) { mask, type ->
            if (caps.hasTransport(type)) mask or (1 shl type) else mask
        }
        val handle = network.networkHandle
        onDefaultPath(handle, transports, recheck, caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN),
            selectPhysicalUplink(handle, transports, physicalUplinks.values))
    }

    private fun updatePhysical(network: Network, caps: NetworkCapabilities) {
        val handle = network.networkHandle
        val transport = when {
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> EasyTierUplinkTransport.WIFI
            caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> EasyTierUplinkTransport.CELLULAR
            else -> null
        }
        if (transport != null && caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN) &&
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) && caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)) {
            physicalUplinks[handle] = PhysicalUplink(handle, transport)
        } else physicalUplinks.remove(handle)
    }

    private fun physicalUplinkChanged() {
        val current = lastPath ?: return
        onDefaultPath(current.handle, current.transports, viaVpn = current.viaVpn,
            uplink = selectPhysicalUplink(current.handle, current.transports, physicalUplinks.values))
    }

    @Synchronized fun stopObservingNetworkChanges() {
        val callback = networkCallback ?: return
        networkCallback = null
        connectivityManager?.unregisterNetworkCallback(callback)
        physicalCallback?.let { connectivityManager?.unregisterNetworkCallback(it) }
        physicalCallback = null
        physicalUplinks.clear()
        connectivityManager = null
        handover?.cancel()
    }

    private fun isSameEffectivePath(a: DefaultPath?, b: DefaultPath): Boolean =
        a != null && a.handle == b.handle && a.transports == b.transports && a.viaVpn == b.viaVpn &&
            (!config.easyTier.directUplink || a.uplink == b.uplink)

    @Synchronized internal fun onDefaultPath(
        handle: Long, transports: Int, recheck: Boolean = false, viaVpn: Boolean = false, uplink: PhysicalUplink? = null
    ): Job? {
        val path = DefaultPath(handle, transports, viaVpn, uplink)
        val before = lastPath
        val pathChanged = !isSameEffectivePath(before, path)
        val changed = pathChanged || !isSameEffectivePath(resolvedPath, path)
        lastPath = path
        if (!changed && !recheck) return null
        handover?.cancel()
        if (!followNetwork) return null
        return scope.launch {
            val result = mutex.withLock {
                if (!followNetwork) return@launch
                if (changed) {
                    probeClient.connectionPool.evictAll()
                    if (tunnelEngine.isRunning.value) tunnelEngine.stop()
                }
                resolveRoute(silentIfConnected = !changed)
            }
            // Android can announce a new default route before its connectivity is usable.
            // Retry this handover once; later switches cancel both the probe and its retry.
            if (result is ConnectionState.Error && (!viaVpn || config.routePreference == RoutePreference.LAN_ONLY)) {
                delay(1_000L)
                mutex.withLock { if (followNetwork) resolveRoute(silentIfConnected = false) }
            }
        }.also { handover = it }
    }

    @Synchronized internal fun onDefaultLost(handle: Long): Job? {
        if (lastPath?.handle != handle) return null
        lastPath = null
        resolvedPath = null
        handover?.cancel()
        if (!followNetwork) return null
        return scope.launch {
            mutex.withLock {
                if (tunnelEngine.isRunning.value) tunnelEngine.stop()
                _state.value = ConnectionState.Disconnected
            }
        }.also { handover = it }
    }

    suspend fun refreshRoute(silentIfConnected: Boolean = false): ConnectionState = mutex.withLock {
        followNetwork = true
        resolveRoute(silentIfConnected)
    }

    private suspend fun resolveRoute(silentIfConnected: Boolean): ConnectionState {
        val current = config
        if (current.lanHost.isBlank() && !current.easyTier.isConfigured()) {
            val error = ConnectionState.Error(networkText("请先配置局域网地址或 EasyTier 参数", "Configure a LAN address or EasyTier first"))
            resolvedPath = null
            _state.value = error
            return error
        }

        val pathAtStart = lastPath
        val silent = silentIfConnected && _state.value is ConnectionState.Connected
        val resolved = when (current.routePreference) {
            RoutePreference.LAN_ONLY -> resolveLanOnly(current, silent)
            RoutePreference.EASYTIER_ONLY -> resolveEasyTierOnly(current, silent)
            RoutePreference.AUTO -> resolveAuto(current, silent)
        }
        if (resolved is ConnectionState.Connected) {
            lastConnectedBaseUrl = resolved.baseUrl
            resolvedPath = pathAtStart
        } else {
            resolvedPath = null
        }
        _state.value = resolved
        return resolved
    }

    suspend fun disconnect() {
        synchronized(this) {
            followNetwork = false
            resolvedPath = null
            handover?.cancel()
        }
        mutex.withLock {
            lastConnectedBaseUrl = null
            tunnelEngine.stop()
            _state.value = ConnectionState.Disconnected
        }
    }

    fun currentBaseUrl(): String {
        val s = _state.value
        if (s is ConnectionState.Connected) return s.baseUrl
        val cached = lastConnectedBaseUrl
        if (s is ConnectionState.Probing && cached != null) return cached
        error(networkText("NAS 尚未连接: $s", "NAS is not connected: $s"))
    }

    fun activeEndpointForPort(lanPort: Int, localForwardPort: Int): String {
        val current = config
        val scheme = if (current.useHttps) "https" else "http"
        return when (val s = _state.value) {
            is ConnectionState.Connected -> when (s.mode) {
                RouteMode.LAN -> "$scheme://${current.lanHost}:$lanPort"
                RouteMode.EASYTIER -> "$scheme://127.0.0.1:$localForwardPort"
            }
            else -> "$scheme://${current.lanHost}:$lanPort"
        }
    }

    private suspend fun resolveLanOnly(cfg: NetworkConfig, silent: Boolean): ConnectionState {
        tunnelEngine.stop()
        if (cfg.lanHost.isBlank()) {
            return ConnectionState.Error(networkText("未配置局域网地址", "No LAN address configured"))
        }
        if (!silent) {
            _state.value = ConnectionState.Probing(networkText("正在探测局域网 ${cfg.lanHost}:${cfg.lanPort}...", "Checking LAN at ${cfg.lanHost}:${cfg.lanPort}…"))
        }
        val lanUrl = cfg.lanBaseUrl()
        val latency = probeDsmEndpoint(lanUrl)
        return if (latency != null) {
            ConnectionState.Connected(RouteMode.LAN, lanUrl, latency)
        } else {
            ConnectionState.Error(networkText("局域网不可达 ($lanUrl)", "LAN is unreachable ($lanUrl)"))
        }
    }

    private suspend fun resolveEasyTierOnly(cfg: NetworkConfig, silent: Boolean): ConnectionState {
        if (!cfg.easyTier.isConfigured()) {
            return ConnectionState.Error(networkText("未启用或未完整配置 EasyTier", "EasyTier is disabled or not fully configured"))
        }
        return connectViaEasyTier(cfg, silent)
    }

    private fun isCellularOnlyNonVpn(path: DefaultPath?): Boolean {
        if (path == null || path.viaVpn) return false
        val hasCell = (path.transports and (1 shl NetworkCapabilities.TRANSPORT_CELLULAR)) != 0
        val hasLanCapable = (path.transports and ((1 shl NetworkCapabilities.TRANSPORT_WIFI) or (1 shl NetworkCapabilities.TRANSPORT_ETHERNET))) != 0
        return hasCell && !hasLanCapable
    }

    private suspend fun resolveAuto(cfg: NetworkConfig, silent: Boolean): ConnectionState {
        val skipLanProbe = isCellularOnlyNonVpn(lastPath) && isPrivateLanIpv4(cfg.lanHost)
        if (cfg.lanHost.isNotBlank() && !skipLanProbe) {
            if (!silent) {
                _state.value = ConnectionState.Probing(networkText("正在优先探测局域网...", "Checking the LAN first…"))
            }
            val lanUrl = cfg.lanBaseUrl()
            val latency = probeDsmEndpoint(lanUrl)
            if (latency != null) {
                tunnelEngine.stop()
                return ConnectionState.Connected(RouteMode.LAN, lanUrl, latency)
            }
        }

        if (!cfg.easyTier.isConfigured()) {
            return ConnectionState.Error(networkText("局域网不可达，且未开启 EasyTier 远程直连", "LAN is unreachable and EasyTier remote access is off"))
        }
        val easyTierSilent = silent && (_state.value as? ConnectionState.Connected)?.mode == RouteMode.EASYTIER
        return connectViaEasyTier(cfg, easyTierSilent)
    }

    private suspend fun connectViaEasyTier(cfg: NetworkConfig, silent: Boolean): ConnectionState {
        if (!silent) {
            _state.value = ConnectionState.Probing(networkText("正在通过 EasyTier 连接 DSM…", "Connecting to DSM via EasyTier…"))
        }
        val direct = if (cfg.easyTier.directUplink) {
            lastPath?.uplink ?: run {
                tunnelEngine.stop()
                return ConnectionState.Error(networkText(
                    "EasyTier 直走 Wi-Fi 或移动数据需要可用的物理网络。联网后请重新探测。",
                    "EasyTier direct uplink needs Wi-Fi or mobile data. Reconnect and try again."
                ))
            }
        } else null
        try {
            tunnelEngine.start(cfg.easyTier, direct?.handle)
        } catch (e: DirectUplinkDeniedException) {
            val policyDenied = lastPath?.viaVpn == true && e.errno in setOf(1, 13)
            return ConnectionState.Error(if (policyDenied) networkText(
                "当前 VPN 不允许 EasyTier 直接使用 Wi-Fi 或移动数据。请在自己的代理／VPN 软件里按应用排除 SynoHub（com.synohub），或关闭此直走开关。",
                "The current VPN blocks direct EasyTier access to Wi-Fi or mobile data. Exclude SynoHub (com.synohub) in your proxy or VPN app, or turn off direct EasyTier uplink."
            ) else networkText(
                "EasyTier 未能绑定当前 Wi-Fi 或移动数据，请重新探测。",
                "EasyTier could not bind to this Wi-Fi or mobile network. Probe the route again."
            ))
        } catch (e: IOException) {
            return ConnectionState.Error(networkText("启动 EasyTier 失败：${e.message}", "Could not start EasyTier: ${e.message}"))
        }

        val forwardUrl = cfg.easyTierBaseUrl()
        val started = System.nanoTime()
        while (true) {
            val remaining = easyTierPollTimeoutMs - TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started)
            if (remaining <= 0) break
            // The socket is loopback, but its TLS handshake and DSM response cross the tunnel.
            val latency = probeDsmEndpoint(forwardUrl, minOf(remaining, 7_000L))
            if (latency != null) {
                return ConnectionState.Connected(RouteMode.EASYTIER, forwardUrl, latency, direct?.transport)
            }
            delay(easyTierPollIntervalMs)
        }
        return ConnectionState.Error(if (direct != null) networkText(
            "EasyTier 已直接使用 ${direct.transport.label}，但 NAS 未响应。请检查引导节点或群晖连接。",
            "EasyTier is using ${direct.transport.label} directly, but the NAS did not respond. Check the peer or NAS connection."
        ) else if (lastPath?.viaVpn == true)
            networkText(
                "当前 VPN 已开启，EasyTier 未收到 NAS 响应。请检查 VPN 是否允许 SynoHub 及其节点流量。",
                "A VPN is active and EasyTier received no response from the NAS. Check whether the VPN allows SynoHub and its peer traffic."
            )
        else networkText("EasyTier 隧道建立超时，请检查节点或网络密钥", "The EasyTier tunnel timed out. Check the peer and network key."))
    }

    private suspend fun probeDsmEndpoint(baseUrl: String, timeoutMs: Long = probeTimeoutMs): Long? = suspendCancellableCoroutine { result ->
        val url = "$baseUrl/webapi/query.cgi?api=SYNO.API.Info&version=1&method=query&query=SYNO.API.Auth"
        val request = Request.Builder().url(url).get().build()
        val startNs = System.nanoTime()
        val call = probeClient.newBuilder()
            .connectTimeout(timeoutMs, TimeUnit.MILLISECONDS)
            .readTimeout(timeoutMs, TimeUnit.MILLISECONDS)
            .callTimeout(timeoutMs, TimeUnit.MILLISECONDS)
            .build()
            .newCall(request)
        result.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) = result.resume(null)

            override fun onResponse(call: Call, response: Response) {
                val latency = response.use {
                    try {
                        if (it.isSuccessful && it.body?.string()?.contains("\"success\":true") == true)
                            ((System.nanoTime() - startNs) / 1_000_000L).coerceAtLeast(1L)
                        else null
                    } catch (_: IOException) { null }
                }
                result.resume(latency)
            }
        })
    }
}
