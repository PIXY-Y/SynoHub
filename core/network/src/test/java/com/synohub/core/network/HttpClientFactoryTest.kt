package com.synohub.core.network

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.lang.reflect.Proxy
import java.math.BigInteger
import java.security.Principal
import java.security.PublicKey
import java.security.cert.Certificate
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import java.util.Date
import javax.net.ssl.SSLSession
import javax.net.ssl.X509TrustManager

private class StubX509Cert(private val rawBytes: ByteArray) : X509Certificate() {
    override fun getEncoded(): ByteArray = rawBytes
    override fun checkValidity() = Unit
    override fun checkValidity(date: Date?) = Unit
    override fun getVersion(): Int = 3
    override fun getSerialNumber(): BigInteger = BigInteger.ONE
    override fun getIssuerDN(): Principal = Principal { "CN=stub" }
    override fun getSubjectDN(): Principal = Principal { "CN=stub" }
    override fun getNotBefore(): Date = Date(0)
    override fun getNotAfter(): Date = Date(Long.MAX_VALUE)
    override fun getTBSCertificate(): ByteArray = rawBytes
    override fun getSignature(): ByteArray = byteArrayOf(1)
    override fun getSigAlgName(): String = "SHA256withRSA"
    override fun getSigAlgOID(): String = "1.2.840.113549.1.1.11"
    override fun getSigAlgParams(): ByteArray? = null
    override fun getIssuerUniqueID(): BooleanArray? = null
    override fun getSubjectUniqueID(): BooleanArray? = null
    override fun getKeyUsage(): BooleanArray? = null
    override fun getBasicConstraints(): Int = -1
    override fun verify(key: PublicKey?) = Unit
    override fun verify(key: PublicKey?, sigProvider: String?) = Unit
    override fun toString(): String = "StubX509Cert"
    override fun getPublicKey(): PublicKey = throw UnsupportedOperationException()
    override fun getCriticalExtensionOIDs(): MutableSet<String>? = null
    override fun getNonCriticalExtensionOIDs(): MutableSet<String>? = null
    override fun getExtensionValue(oid: String?): ByteArray? = null
    override fun hasUnsupportedCriticalExtension(): Boolean = false
}

class HttpClientFactoryTest {

    private val untrustingDefaultTm = object : X509TrustManager {
        override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String) = Unit
        override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String) {
            throw CertificateException("Untrusted self-signed")
        }
        override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
    }

    private fun stubSession(cert: Certificate): SSLSession =
        Proxy.newProxyInstance(
            SSLSession::class.java.classLoader,
            arrayOf(SSLSession::class.java)
        ) { _, method, _ ->
            when (method.name) {
                "getPeerCertificates" -> arrayOf(cert)
                else -> null
            }
        } as SSLSession

    @Test
    fun `TOFU pins first self-signed cert and rejects different MITM cert`() {
        val nasCert = StubX509Cert("fixture-nas-cert".toByteArray())
        val mitmCert = StubX509Cert("attacker-mitm-cert".toByteArray())
        var pinnedCallbackValue = ""
        val tm = PinnedSelfSignedTrustManager(
            initialPinSha256 = "",
            defaultTrustManager = untrustingDefaultTm,
            onPinCertificate = { pinnedCallbackValue = it }
        )

        // First connection pins TOFU leaf
        tm.checkServerTrusted(arrayOf(nasCert), "RSA")
        val expectedPin = HttpClientFactory.certSha256Hex(nasCert)
        assertEquals(expectedPin, pinnedCallbackValue)
        assertEquals(expectedPin, tm.effectivePinSha256)

        // Same cert continues to succeed
        tm.checkServerTrusted(arrayOf(nasCert), "RSA")

        // Scoped hostname allowed when pinned
        val session = stubSession(nasCert)
        assertTrue(tm.verifyHostname("192.0.2.11", session, setOf("192.0.2.11", "127.0.0.1")))
        assertTrue(tm.verifyHostname("127.0.0.1", session, setOf("192.0.2.11", "127.0.0.1")))
        assertFalse(tm.verifyHostname("evil.example.com", session, setOf("192.0.2.11", "127.0.0.1")))

        // Different certificate throws CertificateException
        var rejected = false
        try {
            tm.checkServerTrusted(arrayOf(mitmCert), "RSA")
        } catch (_: CertificateException) {
            rejected = true
        }
        assertTrue(rejected)
    }
}
