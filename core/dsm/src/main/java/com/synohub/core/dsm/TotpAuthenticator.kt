package com.synohub.core.dsm

import android.content.Context
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.net.URI
import java.net.URLDecoder
import java.nio.ByteBuffer
import java.util.Locale
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

@Serializable
data class TotpConfig(
    val secret: String,
    val issuer: String = "Synology",
    val account: String = "",
    val digits: Int = 6,
    val periodSeconds: Int = 30,
    val algorithm: String = "SHA1"
)

data class TotpCode(
    val code: String,
    val remainingSeconds: Int,
    val periodSeconds: Int
) {
    val progress: Float
        get() = (remainingSeconds.toFloat() / periodSeconds.toFloat()).coerceIn(0f, 1f)

    fun formatted(): String = if (code.length == 6) {
        "${code.substring(0, 3)} ${code.substring(3)}"
    } else {
        code
    }
}

private const val BASE32_ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567"
private val SUPPORTED_TOTP_ALGORITHMS = setOf("SHA1", "SHA256", "SHA512")

fun decodeBase32(raw: String): ByteArray {
    val cleaned = normalizeBase32(raw)
    require(cleaned.isNotEmpty()) {
        bi("密钥不能为空", "Secret key cannot be empty")
    }
    val out = ByteArray((cleaned.length * 5) / 8)
    var buffer = 0
    var bitsLeft = 0
    var outIndex = 0
    for (ch in cleaned) {
        val value = BASE32_ALPHABET.indexOf(ch)
        require(value >= 0) {
            bi("密钥包含无效的 Base32 字符：$ch", "Invalid Base32 character in secret: $ch")
        }
        buffer = (buffer shl 5) or value
        bitsLeft += 5
        if (bitsLeft >= 8) {
            bitsLeft -= 8
            if (outIndex < out.size) {
                out[outIndex++] = ((buffer ushr bitsLeft) and 0xFF).toByte()
            }
        }
    }
    require(outIndex > 0) {
        bi("密钥过短，无法解码", "Secret key is too short")
    }
    return if (outIndex == out.size) out else out.copyOf(outIndex)
}

fun parseTotpInput(raw: String, fallbackAccount: String = ""): Result<TotpConfig> = runCatching {
    val trimmed = raw.trim()
    require(trimmed.isNotEmpty()) {
        bi("请输入密钥或 otpauth:// 链接", "Enter a secret key or otpauth:// URI")
    }
    if (trimmed.startsWith("otpauth://", ignoreCase = true)) {
        parseOtpAuthUri(trimmed, fallbackAccount)
    } else {
        val cleaned = normalizeBase32(trimmed)
        require(cleaned.length >= 8) {
            bi("密钥长度过短，请粘贴完整的 Base32 密钥", "Secret key is too short")
        }
        decodeBase32(cleaned)
        TotpConfig(
            secret = cleaned,
            issuer = "Synology",
            account = fallbackAccount.trim()
        )
    }
}

fun generateTotp(config: TotpConfig, epochMillis: Long = System.currentTimeMillis()): TotpCode {
    require(config.digits in 6..8) { "Unsupported TOTP digits: ${config.digits}" }
    require(config.periodSeconds in 15..120) { "Unsupported TOTP period: ${config.periodSeconds}" }
    val jcaAlgorithm = when (config.algorithm.uppercase(Locale.ROOT)) {
        "SHA1" -> "HmacSHA1"
        "SHA256" -> "HmacSHA256"
        "SHA512" -> "HmacSHA512"
        else -> throw IllegalArgumentException("Unsupported TOTP algorithm: ${config.algorithm}")
    }
    val keyBytes = decodeBase32(config.secret)
    val epochSeconds = Math.floorDiv(epochMillis, 1000L)
    val period = config.periodSeconds.toLong()
    val counter = Math.floorDiv(epochSeconds, period)
    val elapsed = Math.floorMod(epochSeconds, period)
    val remaining = (period - elapsed).toInt().coerceIn(1, config.periodSeconds)

    val counterBytes = ByteBuffer.allocate(8).putLong(counter).array()
    val mac = Mac.getInstance(jcaAlgorithm)
    mac.init(SecretKeySpec(keyBytes, jcaAlgorithm))
    val hash = mac.doFinal(counterBytes)

    val offset = hash.last().toInt() and 0x0F
    val binary = ((hash[offset].toInt() and 0x7F) shl 24) or
        ((hash[offset + 1].toInt() and 0xFF) shl 16) or
        ((hash[offset + 2].toInt() and 0xFF) shl 8) or
        (hash[offset + 3].toInt() and 0xFF)

    var modulus = 1
    repeat(config.digits) { modulus *= 10 }
    val otp = (binary % modulus).toString().padStart(config.digits, '0')
    return TotpCode(code = otp, remainingSeconds = remaining, periodSeconds = config.periodSeconds)
}

private fun normalizeBase32(raw: String): String =
    raw.filterNot { it.isWhitespace() || it == '-' || it == '=' }
        .uppercase(Locale.ROOT)

private fun parseOtpAuthUri(raw: String, fallbackAccount: String): TotpConfig {
    val uri = URI(raw)
    require(uri.scheme.equals("otpauth", ignoreCase = true)) {
        bi("无效的 otpauth:// 链接", "Invalid otpauth:// URI")
    }
    require(uri.host.equals("totp", ignoreCase = true)) {
        bi("仅支持标准 TOTP（基于时间的一次性密码）", "Only time-based TOTP is supported")
    }
    val params = parseQueryParams(uri.rawQuery.orEmpty())
    val rawSecret = params["secret"].orEmpty()
    val cleanedSecret = normalizeBase32(rawSecret)
    require(cleanedSecret.length >= 8) {
        bi("链接中缺少有效密钥", "Missing valid secret in URI")
    }
    decodeBase32(cleanedSecret)

    val digits = params["digits"]?.toIntOrNull() ?: 6
    require(digits in 6..8) {
        bi("验证码位数需在 6 至 8 位之间", "Digits must be between 6 and 8")
    }
    val period = params["period"]?.toIntOrNull() ?: 30
    require(period in 15..120) {
        bi("刷新周期需在 15 至 120 秒之间", "Period must be between 15 and 120 seconds")
    }
    val algorithm = params["algorithm"]?.uppercase(Locale.ROOT) ?: "SHA1"
    require(algorithm in SUPPORTED_TOTP_ALGORITHMS) {
        bi("不支持的哈希算法：$algorithm", "Unsupported hash algorithm: $algorithm")
    }

    val rawLabel = URLDecoder.decode(uri.rawPath.orEmpty().removePrefix("/"), "UTF-8")
    val labelIssuer = rawLabel.substringBefore(':', "").trim()
    val labelAccount = rawLabel.substringAfter(':', rawLabel).trim()
    val issuer = params["issuer"]?.trim()?.takeIf { it.isNotEmpty() }
        ?: labelIssuer.ifEmpty { "Synology" }
    val account = labelAccount.ifEmpty { fallbackAccount.trim() }

    return TotpConfig(
        secret = cleanedSecret,
        issuer = issuer,
        account = account,
        digits = digits,
        periodSeconds = period,
        algorithm = algorithm
    )
}

private fun parseQueryParams(rawQuery: String): Map<String, String> {
    if (rawQuery.isBlank()) return emptyMap()
    val result = LinkedHashMap<String, String>()
    for (pair in rawQuery.split('&')) {
        if (pair.isEmpty()) continue
        val eq = pair.indexOf('=')
        if (eq <= 0) continue
        val key = URLDecoder.decode(pair.substring(0, eq), "UTF-8").lowercase(Locale.ROOT)
        val value = URLDecoder.decode(pair.substring(eq + 1), "UTF-8")
        result[key] = value
    }
    return result
}

class EncryptedTotpStore(context: Context) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val prefs = EncryptedSharedPreferences.create(
        context,
        PREF_NAME,
        MasterKey.Builder(context)
            .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
            .build(),
        EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
        EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
    )

    fun load(namespace: String): TotpConfig? {
        val raw = prefs.getString(keyFor(namespace), null) ?: return null
        return runCatching { json.decodeFromString<TotpConfig>(raw) }.getOrNull()
    }

    fun save(namespace: String, config: TotpConfig) {
        prefs.edit().putString(keyFor(namespace), json.encodeToString(config)).apply()
    }

    fun clear(namespace: String) {
        prefs.edit().remove(keyFor(namespace)).apply()
    }

    private fun keyFor(namespace: String): String = "totp_$namespace"

    private companion object {
        const val PREF_NAME = "synohub_totp_vault"
    }
}
