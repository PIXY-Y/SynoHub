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
        private val MY_NAT_REGEX = Regex("""my_nat_type=([A-Za-z0-9_()]+)""")
        private val PEER_NAT_REGEX = Regex("""peer_nat_type=([A-Za-z0-9_()]+)""")

        fun extractDiagnosticHint(logs: List<String>, linkStatus: EasyTierLinkStatus): String? {
            if (linkStatus !is EasyTierLinkStatus.Relay) return null
            val tail = logs.takeLast(80)
            val recent = tail.joinToString("\n").lowercase()
            val punchLine = tail.lastOrNull { it.contains("my_nat_type=") || it.contains("peer_nat_type=") }
            val myNat = punchLine?.let { MY_NAT_REGEX.find(it)?.groupValues?.get(1) }
            val peerNat = punchLine?.let { PEER_NAT_REGEX.find(it)?.groupValues?.get(1) }
            val natSuffixZh = if (myNat != null || peerNat != null) {
                "（本机 NAT: ${myNat ?: "未知"} · NAS NAT: ${peerNat ?: "未知"}）"
            } else ""
            val natSuffixEn = if (myNat != null || peerNat != null) {
                " (Phone NAT: ${myNat ?: "Unknown"}, NAS NAT: ${peerNat ?: "Unknown"})"
            } else ""
            return when {
                recent.contains("hole punching failed") || recent.contains("symmetric") -> networkText(
                    "诊断：UDP 打洞未成功$natSuffixZh，可能受蜂窝对称 NAT 或家庭宽带缺少可用 IPv6 影响，当前已自动走中转。",
                    "Diagnosis: UDP hole punching failed$natSuffixEn; likely cellular symmetric NAT or unavailable home IPv6. Using relay automatically."
                )
                recent.contains("stun bind request failed") -> networkText(
                    "诊断：STUN 公网探测失败或超时$natSuffixZh，正在使用中转通道。",
                    "Diagnosis: UDP STUN probe failed or timed out$natSuffixEn; using relay fallback."
                )
                myNat != null || peerNat != null -> networkText(
                    "诊断：正在尝试直连打洞$natSuffixZh，当前暂由中转承载连接。",
                    "Diagnosis: Attempting direct hole punching$natSuffixEn; currently carried over relay."
                )
                else -> null
            }
        }
    }
}
