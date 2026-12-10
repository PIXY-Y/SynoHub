package com.synohub.core.network

import kotlinx.serialization.Serializable

/** Outbound discovery, provided by two independent community operators. */
val CONNECT_BOOTSTRAP_PEERS = listOf("tcp://dreamlife.indevs.in:11010", "wss://easytier-us.slarker.me:11011")

@Serializable
data class PortForwardRule(
    val name: String,
    val localPort: Int,
    val remoteHost: String,
    val remotePort: Int
)

@Serializable
data class EasyTierConfig(
    val enabled: Boolean = false,
    val networkName: String = "",
    val networkSecret: String = "",
    val peers: List<String> = CONNECT_BOOTSTRAP_PEERS,
    val nasVirtualIp: String = "",
    val nasPort: Int = 5000,
    val localForwardPort: Int = 15000,
    val ipv4: String = "",
    val extraForwards: List<PortForwardRule> = emptyList(),
    val directUplink: Boolean = false
) {
    fun isConfigured(): Boolean =
        enabled && networkName.isNotBlank() && nasVirtualIp.isNotBlank() && nasPort > 0
}

@Serializable
enum class RoutePreference {
    AUTO,
    LAN_ONLY,
    EASYTIER_ONLY
}

enum class RouteMode {
    LAN,
    EASYTIER
}

enum class EasyTierUplinkTransport {
    WIFI, CELLULAR;

    val label: String get() = when (this) {
        WIFI -> "Wi-Fi"
        CELLULAR -> networkText("移动数据", "Mobile data")
    }
}

sealed interface EasyTierLinkStatus {
    data object Idle : EasyTierLinkStatus
    data object Connecting : EasyTierLinkStatus
    data class P2P(val protocol: String) : EasyTierLinkStatus
    data class Relay(val protocol: String) : EasyTierLinkStatus

    fun shortLabel(): String = when (this) {
        Idle -> networkText("未启动", "Not started")
        Connecting -> networkText("握手中", "Handshaking")
        is P2P -> "P2P ($protocol)"
        is Relay -> networkText("中转 ($protocol)", "Relay ($protocol)")
    }
}

sealed interface ConnectionState {
    data object Disconnected : ConnectionState
    data class Probing(val message: String) : ConnectionState
    data class Connected(
        val mode: RouteMode,
        val baseUrl: String,
        val latencyMs: Long,
        val easyTierUplink: EasyTierUplinkTransport? = null
    ) : ConnectionState
    data class Error(val message: String) : ConnectionState
}

@Serializable
data class NetworkConfig(
    val useHttps: Boolean = false,
    val trustSelfSigned: Boolean = false,
    val pinnedCertSha256: String = "",
    val lanHost: String = "",
    val lanPort: Int = 5000,
    val routePreference: RoutePreference = RoutePreference.AUTO,
    val easyTier: EasyTierConfig = EasyTierConfig()
) {
    fun lanBaseUrl(): String {
        val scheme = if (useHttps) "https" else "http"
        return "$scheme://$lanHost:$lanPort"
    }

    fun easyTierBaseUrl(): String {
        val scheme = if (useHttps) "https" else "http"
        return "$scheme://127.0.0.1:${easyTier.localForwardPort}"
    }
}
