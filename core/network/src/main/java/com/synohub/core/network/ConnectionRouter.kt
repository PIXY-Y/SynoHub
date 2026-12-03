package com.synohub.core.network

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.util.concurrent.TimeUnit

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
    private var connectivityManager: ConnectivityManager? = null
    private var lastPath: Pair<Long, Int>? = null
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

    @Synchronized fun observeNetworkChanges(context: Context) {
        if (networkCallback != null) return
        val cm = context.getSystemService(ConnectivityManager::class.java) ?: return
        connectivityManager = cm
        val callback = object : ConnectivityManager.NetworkCallback() {
            private var first = true

            override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
                synchronized(this@ConnectionRouter) {
                    if (networkCallback !== this) return
                    // A VPN can remain the default Network while its Wi-Fi / cellular uplink changes.
                    val transports = listOf(NetworkCapabilities.TRANSPORT_WIFI, NetworkCapabilities.TRANSPORT_CELLULAR,
                        NetworkCapabilities.TRANSPORT_ETHERNET).fold(0) { mask, type ->
                        if (caps.hasTransport(type)) mask or (1 shl type) else mask
                    }
                    onDefaultPath(network.networkHandle, transports, recheck = first)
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

    @Synchronized fun stopObservingNetworkChanges() {
        val callback = networkCallback ?: return
        networkCallback = null
        connectivityManager?.unregisterNetworkCallback(callback)
        connectivityManager = null
        handover?.cancel()
    }

    @Synchronized internal fun onDefaultPath(handle: Long, transports: Int, recheck: Boolean = false): Job? {
        val path = handle to transports
        val changed = lastPath != path
        if (!changed && !recheck) return null
        lastPath = path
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
            if (result is ConnectionState.Error) {
                delay(1_000L)
                mutex.withLock { if (followNetwork) resolveRoute(silentIfConnected = false) }
            }
        }.also { handover = it }
    }

    @Synchronized internal fun onDefaultLost(handle: Long): Job? {
        if (lastPath?.first != handle) return null
        lastPath = null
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
            _state.value = error
            return error
        }

        val silent = silentIfConnected && _state.value is ConnectionState.Connected
        val resolved = when (current.routePreference) {
            RoutePreference.LAN_ONLY -> resolveLanOnly(current, silent)
            RoutePreference.EASYTIER_ONLY -> resolveEasyTierOnly(current, silent)
            RoutePreference.AUTO -> resolveAuto(current, silent)
        }
        if (resolved is ConnectionState.Connected) {
            lastConnectedBaseUrl = resolved.baseUrl
        }
        _state.value = resolved
        return resolved
    }

    suspend fun disconnect() {
        synchronized(this) {
            followNetwork = false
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

    private suspend fun resolveAuto(cfg: NetworkConfig, silent: Boolean): ConnectionState {
        if (cfg.lanHost.isNotBlank()) {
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
        return connectViaEasyTier(cfg, silent)
    }

    private suspend fun connectViaEasyTier(cfg: NetworkConfig, silent: Boolean): ConnectionState {
        if (!silent) {
            _state.value = ConnectionState.Probing(networkText("正在通过 EasyTier 连接 DSM…", "Connecting to DSM via EasyTier…"))
        }
        try {
            tunnelEngine.start(cfg.easyTier)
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
                return ConnectionState.Connected(RouteMode.EASYTIER, forwardUrl, latency)
            }
            delay(easyTierPollIntervalMs)
        }
        return ConnectionState.Error(networkText("EasyTier 隧道建立超时，请检查节点或网络密钥", "The EasyTier tunnel timed out. Check the peer and network key."))
    }

    private suspend fun probeDsmEndpoint(baseUrl: String, timeoutMs: Long = probeTimeoutMs): Long? = withContext(Dispatchers.IO) {
        val url = "$baseUrl/webapi/query.cgi?api=SYNO.API.Info&version=1&method=query&query=SYNO.API.Auth"
        val request = Request.Builder().url(url).get().build()
        val startNs = System.nanoTime()
        runCatching {
            probeClient.newBuilder()
                .connectTimeout(timeoutMs, TimeUnit.MILLISECONDS)
                .readTimeout(timeoutMs, TimeUnit.MILLISECONDS)
                .callTimeout(timeoutMs, TimeUnit.MILLISECONDS)
                .build()
                .newCall(request)
                .execute()
                .use { resp ->
                    if (!resp.isSuccessful) return@withContext null
                    val body = resp.body?.string().orEmpty()
                    if (!body.contains("\"success\":true")) return@withContext null
                    ((System.nanoTime() - startNs) / 1_000_000L).coerceAtLeast(1L)
                }
        }.getOrNull()
    }
}
