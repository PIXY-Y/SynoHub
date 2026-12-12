package com.synohub.core.network

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URI
import javax.net.ssl.SNIHostName
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory
import kotlin.math.max

data class PeerProbeResult(
    val uri: String,
    val reachable: Boolean,
    val latencyMs: Long? = null,
    val hasIpv6: Boolean = false,
    val error: String? = null
)

object EasyTierPeerProber {

    internal data class ParsedPeerEndpoint(
        val scheme: String,
        val host: String,
        val port: Int
    )

    fun isValidPeerUri(rawUri: String): Boolean = parseEndpoint(rawUri) != null

    internal fun parseEndpoint(rawUri: String): ParsedPeerEndpoint? {
        val trimmed = rawUri.trim()
        if (trimmed.isEmpty()) return null
        val uri = runCatching { URI(trimmed) }.getOrNull() ?: return null
        val scheme = uri.scheme?.lowercase()?.takeIf { it in setOf("tcp", "wss", "ws", "udp") } ?: return null
        val host = uri.host?.trim('[', ']')?.takeIf { it.isNotEmpty() } ?: return null
        val port = when {
            uri.port in 1..65535 -> uri.port
            scheme == "wss" -> 443
            scheme == "ws" -> 80
            scheme == "tcp" || scheme == "udp" -> 11010
            else -> return null
        }
        return ParsedPeerEndpoint(scheme = scheme, host = host, port = port)
    }

    suspend fun probePeers(uris: List<String>, timeoutMs: Int = 3500): List<PeerProbeResult> = coroutineScope {
        uris.map { uri ->
            async(Dispatchers.IO) { probePeer(uri, timeoutMs) }
        }.awaitAll()
    }

    suspend fun probePeer(rawUri: String, timeoutMs: Int = 3500): PeerProbeResult = withContext(Dispatchers.IO) {
        val parsed = parseEndpoint(rawUri)
            ?: return@withContext PeerProbeResult(
                uri = rawUri,
                reachable = false,
                error = networkText("节点地址格式无效", "Invalid peer URI")
            )

        val addrs = runCatching { InetAddress.getAllByName(parsed.host).toList() }
            .getOrElse { ex ->
                return@withContext PeerProbeResult(
                    uri = rawUri,
                    reachable = false,
                    error = networkText("DNS 解析失败", "DNS lookup failed") + ": ${ex.message ?: ""}".trimEnd(':', ' ')
                )
            }
        if (addrs.isEmpty()) {
            return@withContext PeerProbeResult(
                uri = rawUri,
                reachable = false,
                error = networkText("DNS 无解析记录", "No DNS records")
            )
        }

        val hasIpv6 = addrs.any { it is Inet6Address }
        val orderedAddrs = addrs.sortedBy { if (it is Inet4Address) 0 else 1 }

        if (parsed.scheme == "udp") {
            val startedNs = System.nanoTime()
            var lastErr: String? = null
            for (addr in orderedAddrs) {
                val ok = runCatching {
                    DatagramSocket().use { sock ->
                        sock.soTimeout = timeoutMs
                        sock.connect(InetSocketAddress(addr, parsed.port))
                    }
                }.onFailure { lastErr = it.message }.isSuccess
                if (ok) {
                    val elapsedMs = max(1L, (System.nanoTime() - startedNs) / 1_000_000L)
                    return@withContext PeerProbeResult(
                        uri = rawUri,
                        reachable = true,
                        latencyMs = elapsedMs,
                        hasIpv6 = hasIpv6
                    )
                }
            }
            return@withContext PeerProbeResult(
                uri = rawUri,
                reachable = false,
                hasIpv6 = hasIpv6,
                error = lastErr ?: networkText("UDP 不可达", "UDP unreachable")
            )
        }

        var lastError: String? = null
        val totalAddrs = orderedAddrs.take(2)
        val perAttemptTimeout = max(1200, timeoutMs / max(1, totalAddrs.size))
        for (addr in totalAddrs) {
            val startedNs = System.nanoTime()
            val attempt = runCatching {
                Socket().use { tcp ->
                    tcp.connect(InetSocketAddress(addr, parsed.port), perAttemptTimeout)
                    tcp.soTimeout = perAttemptTimeout
                    if (parsed.scheme == "wss") {
                        val factory = SSLSocketFactory.getDefault() as SSLSocketFactory
                        val ssl = factory.createSocket(tcp, parsed.host, parsed.port, true) as SSLSocket
                        ssl.use { tlsSock ->
                            tlsSock.soTimeout = perAttemptTimeout
                            if (!parsed.host.all { it.isDigit() || it == '.' || it == ':' }) {
                                val params = tlsSock.sslParameters
                                params.serverNames = listOf(SNIHostName(parsed.host))
                                tlsSock.sslParameters = params
                            }
                            tlsSock.startHandshake()
                        }
                    }
                }
            }
            if (attempt.isSuccess) {
                val elapsedMs = max(1L, (System.nanoTime() - startedNs) / 1_000_000L)
                return@withContext PeerProbeResult(
                    uri = rawUri,
                    reachable = true,
                    latencyMs = elapsedMs,
                    hasIpv6 = hasIpv6
                )
            } else {
                lastError = attempt.exceptionOrNull()?.javaClass?.simpleName
                    ?: attempt.exceptionOrNull()?.message
            }
        }

        PeerProbeResult(
            uri = rawUri,
            reachable = false,
            hasIpv6 = hasIpv6,
            error = lastError ?: networkText("连接超时", "Timed out")
        )
    }
}
