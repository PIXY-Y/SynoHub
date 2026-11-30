package com.synohub.core.network

import java.net.URI

/**
 * Tracks active EasyTier peer connections from v2.6.4 `INFO` stdout logs and classifies
 * whether traffic currently uses direct P2P (`udp6`/`udp`) or relay (`wss`).
 */
class EasyTierLogTracker(
    bootstrapPeers: List<String> = emptyList()
) {
    private data class ActiveConn(
        val key: String,
        val isRelay: Boolean,
        val protocol: String
    )

    private val relayHosts: Set<String> = bootstrapPeers
        .mapNotNull { raw -> runCatching { URI(raw.trim()).host?.lowercase() }.getOrNull() }
        .filter { it.isNotBlank() }
        .toSet()

    private val activeConns = linkedMapOf<String, ActiveConn>()

    fun reset() {
        activeConns.clear()
    }

    fun onLogLine(line: String): EasyTierLinkStatus {
        if (line.contains("new peer connection added")) {
            val info = parseConnInfo(line) ?: return currentStatus()
            activeConns[info.key] = info
        } else if (line.contains("peer connection removed")) {
            val info = parseConnInfo(line)
            if (info != null) {
                activeConns.remove(info.key)
            }
        }
        return currentStatus()
    }

    fun currentStatus(): EasyTierLinkStatus {
        if (activeConns.isEmpty()) return EasyTierLinkStatus.Connecting
        val p2p = activeConns.values.firstOrNull { !it.isRelay }
        if (p2p != null) return EasyTierLinkStatus.P2P(p2p.protocol)
        val relay = activeConns.values.first()
        return EasyTierLinkStatus.Relay(relay.protocol)
    }

    private fun parseConnInfo(line: String): ActiveConn? {
        val dstPeerId = DST_PEER_REGEX.find(line)?.groupValues?.get(1) ?: return null
        val tunnelType = TUNNEL_TYPE_REGEX.find(line)?.groupValues?.get(1)?.lowercase() ?: "unknown"
        val remoteUrl = REMOTE_ADDR_REGEX.find(line)?.groupValues?.get(1).orEmpty()
        val remoteHost = runCatching { URI(remoteUrl).host?.lowercase()?.trim('[', ']') }.getOrNull().orEmpty()

        val isRelay = tunnelType == "wss" || tunnelType == "ws" ||
            (remoteHost.isNotBlank() && remoteHost in relayHosts)

        val protoLabel = when {
            tunnelType == "udp" && remoteUrl.contains("[") -> "udp6"
            tunnelType == "tcp" && remoteUrl.contains("[") -> "tcp6"
            else -> tunnelType
        }
        val key = "$dstPeerId|$tunnelType|$remoteUrl"
        return ActiveConn(key = key, isRelay = isRelay, protocol = protoLabel)
    }

    companion object {
        private val DST_PEER_REGEX = Regex("""dst_peer_id:\s*(\d+)""")
        private val TUNNEL_TYPE_REGEX = Regex("""tunnel_type:\s*"([^"]+)"""")
        private val REMOTE_ADDR_REGEX = Regex("""remote_addr:\s*Some\(Url\s*\{\s*url:\s*"([^"]+)"""")
    }
}
