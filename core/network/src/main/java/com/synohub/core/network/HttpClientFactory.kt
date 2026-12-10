package com.synohub.core.network

import okhttp3.OkHttpClient
import okhttp3.internal.tls.OkHostnameVerifier
import java.io.IOException
import java.net.Proxy
import java.net.ProxySelector
import java.net.SocketAddress
import java.net.URI
import java.security.KeyStore
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSession
import javax.net.ssl.TrustManager
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager

/**
 * TrustManager enforcing Trust-On-First-Use (TOFU) SHA-256 certificate pinning when
 * `trustSelfSigned` is enabled, instead of blindly trusting every certificate on the network.
 */
class PinnedSelfSignedTrustManager(
    initialPinSha256: String,
    private val defaultTrustManager: X509TrustManager = defaultSystemTrustManager(),
    private val onPinCertificate: ((String) -> Unit)? = null
) : X509TrustManager {

    @Volatile
    var effectivePinSha256: String = initialPinSha256.trim().uppercase()
        private set

    override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String) {
        defaultTrustManager.checkClientTrusted(chain, authType)
    }

    override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String) {
        try {
            defaultTrustManager.checkServerTrusted(chain, authType)
            return
        } catch (systemError: CertificateException) {
            val leaf = chain.firstOrNull() ?: throw systemError
            val leafPin = HttpClientFactory.certSha256Hex(leaf)
            val currentPin = effectivePinSha256
            if (currentPin.isNotBlank()) {
                if (!leafPin.equals(currentPin, ignoreCase = true)) {
                    throw CertificateException(
                        networkText("群晖 HTTPS 证书指纹不匹配（预期 ${currentPin.take(12)}...，收到 ${leafPin.take(12)}...）", "DSM HTTPS certificate fingerprint mismatch (expected ${currentPin.take(12)}…, received ${leafPin.take(12)}…).")
                    )
                }
            } else {
                effectivePinSha256 = leafPin
                onPinCertificate?.invoke(leafPin)
            }
        }
    }

    override fun getAcceptedIssuers(): Array<X509Certificate> = defaultTrustManager.acceptedIssuers

    fun verifyHostname(
        hostname: String,
        session: SSLSession,
        allowedPinnedHosts: Set<String>
    ): Boolean {
        if (OkHostnameVerifier.verify(hostname, session)) {
            return true
        }
        val normalizedHost = hostname.trim().lowercase()
        val normalizedAllowed = allowedPinnedHosts.map { it.trim().lowercase() }.filter { it.isNotEmpty() }.toSet()
        if (normalizedHost !in normalizedAllowed) {
            return false
        }
        val currentPin = effectivePinSha256
        if (currentPin.isBlank()) return false
        val leaf = runCatching {
            session.peerCertificates.firstOrNull() as? X509Certificate
        }.getOrNull() ?: return false
        return HttpClientFactory.certSha256Hex(leaf).equals(currentPin, ignoreCase = true)
    }

    companion object {
        fun defaultSystemTrustManager(): X509TrustManager {
            val factory = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm())
            factory.init(null as KeyStore?)
            return factory.trustManagers.filterIsInstance<X509TrustManager>().first()
        }
    }
}

object HttpClientFactory {
    private val directLoopback = object : ProxySelector() {
        private fun isLoopback(uri: URI): Boolean = when (uri.host?.lowercase()) {
            "localhost", "127.0.0.1", "[::1]", "::1" -> true
            else -> false
        }

        override fun select(uri: URI): List<Proxy> =
            if (isLoopback(uri)) listOf(Proxy.NO_PROXY)
            else getDefault()?.select(uri) ?: listOf(Proxy.NO_PROXY)

        override fun connectFailed(uri: URI, address: SocketAddress, error: IOException) {
            if (!isLoopback(uri)) getDefault()?.connectFailed(uri, address, error)
        }
    }

    fun certSha256Hex(cert: X509Certificate): String =
        sha256Hex(cert.encoded)

    fun sha256Hex(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        return digest.joinToString("") { "%02X".format(it) }
    }

    fun create(
        trustSelfSigned: Boolean,
        pinnedCertSha256: String = "",
        allowedPinnedHosts: Set<String> = emptySet(),
        onPinCertificate: ((String) -> Unit)? = null,
        connectTimeoutMs: Long = 10_000L,
        readTimeoutMs: Long = 30_000L
    ): OkHttpClient {
        val builder = OkHttpClient.Builder()
            // An HTTP proxy supplied by an external VPN must not intercept the local EasyTier forward.
            .proxySelector(directLoopback)
            .connectTimeout(connectTimeoutMs, TimeUnit.MILLISECONDS)
            .readTimeout(readTimeoutMs, TimeUnit.MILLISECONDS)
            .writeTimeout(30_000L, TimeUnit.MILLISECONDS)

        if (trustSelfSigned) {
            val trustManager = PinnedSelfSignedTrustManager(
                initialPinSha256 = pinnedCertSha256,
                onPinCertificate = onPinCertificate
            )
            val sslContext = SSLContext.getInstance("TLS").apply {
                init(null, arrayOf<TrustManager>(trustManager), SecureRandom())
            }
            builder.sslSocketFactory(sslContext.socketFactory, trustManager)
            builder.hostnameVerifier { hostname, session ->
                trustManager.verifyHostname(hostname, session, allowedPinnedHosts)
            }
        }

        return builder.build()
    }
}
