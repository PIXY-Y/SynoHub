package com.synohub.core.dsm

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TotpAuthenticatorTest {
    private val rfcSha1Secret = "GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ" // "12345678901234567890"
    private val rfcSha256Secret = "GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQGEZA" // 32-byte ASCII "1234567890..."

    @Test
    fun decodeBase32HandlesSpacesDashesAndPadding() {
        assertArrayEquals("12345678901234567890".toByteArray(), decodeBase32("gezd-gnbv gy3t qojq gezd gnbv gy3t qojq===="))
    }

    @Test
    fun generateTotpMatchesRfc6238TestVectors() {
        val sha1_8 = TotpConfig(secret = rfcSha1Secret, digits = 8, periodSeconds = 30, algorithm = "SHA1")
        assertEquals("94287082", generateTotp(sha1_8, 59_000L).code)
        assertEquals("07081804", generateTotp(sha1_8, 1_111_111_109_000L).code)
        assertEquals("89005924", generateTotp(sha1_8, 1_234_567_890_000L).code)

        val sha1_6 = TotpConfig(secret = rfcSha1Secret, digits = 6, periodSeconds = 30, algorithm = "SHA1")
        assertEquals("287082", generateTotp(sha1_6, 59_000L).code)

        val sha256_8 = TotpConfig(secret = rfcSha256Secret, digits = 8, periodSeconds = 30, algorithm = "SHA256")
        assertEquals("46119246", generateTotp(sha256_8, 59_000L).code)
    }

    @Test
    fun remainingSecondsAndFormattedGroupWorkAtPeriodBoundaries() {
        val cfg = TotpConfig(secret = rfcSha1Secret, digits = 6, periodSeconds = 30)
        val at29 = generateTotp(cfg, 29_900L)
        assertEquals(1, at29.remainingSeconds)
        assertEquals(6, at29.code.length)
        assertEquals("${at29.code.substring(0, 3)} ${at29.code.substring(3)}", at29.formatted())

        val at30 = generateTotp(cfg, 30_000L)
        assertEquals(30, at30.remainingSeconds)
    }

    @Test
    fun parseTotpInputSupportsOtpAuthUriAndRawSecretAndRejectsInvalidInputs() {
        val fromUri = parseTotpInput("otpauth://totp/Synology%3Aadmin?secret=JBSWY3DPEHPK3PXP&issuer=Synology").getOrThrow()
        assertEquals("JBSWY3DPEHPK3PXP", fromUri.secret)
        assertEquals("Synology", fromUri.issuer)
        assertEquals("admin", fromUri.account)
        assertEquals(6, fromUri.digits)

        val fromRaw = parseTotpInput("  jbsw-y3dp ehpk 3pxp ", fallbackAccount = "alice").getOrThrow()
        assertEquals("JBSWY3DPEHPK3PXP", fromRaw.secret)
        assertEquals("Synology", fromRaw.issuer)
        assertEquals("alice", fromRaw.account)

        assertTrue(parseTotpInput("").isFailure)
        assertTrue(parseTotpInput("JBSWY3D").isFailure)
        assertTrue(parseTotpInput("JBSWY3DP!@#").isFailure)
        assertTrue(parseTotpInput("otpauth://hotp/Synology:admin?secret=JBSWY3DPEHPK3PXP&counter=1").isFailure)
    }
}
