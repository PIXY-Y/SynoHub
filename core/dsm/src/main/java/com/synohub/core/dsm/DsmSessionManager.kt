package com.synohub.core.dsm

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.FormBody
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import com.synohub.core.network.HttpClientFactory
import java.security.cert.X509Certificate

/**
 * Owns single-sign-on DSM `sid` and transparent re-authentication when switching routes.
 */
class DsmSessionManager(
    private val profileRepository: ProfileRepository,
    private val apiRegistry: DsmApiRegistry,
    private val baseUrlProvider: () -> String,
    private val httpClientProvider: () -> OkHttpClient,
    private val activeLanRoute: () -> Boolean = { false }
) {
    private val mutex = Mutex()
    private val json = Json { ignoreUnknownKeys = true }

    private val _sid = MutableStateFlow<String?>(null)
    val sid: StateFlow<String?> = _sid.asStateFlow()

    val packageWizardAccount = profileRepository.profileFlow.map { it?.username.orEmpty() }.distinctUntilChanged()

    private fun packageLanIdentity(p: ServerProfile?): PackageLanIdentity? {
        if (p == null) return null
        if (!activeLanRoute() || sid.value == null || !p.hasCredentials()) return null
        val route = runCatching { baseUrlProvider().toHttpUrlOrNull() }.getOrNull() ?: return null
        if (!route.host.equals(p.lanHost.trim(),true) || route.port != p.lanPort) return null
        return PackageLanIdentity(p.lanHost.trim(), p.username)
    }
    fun gatewayAccountScope():String? = profileRepository.load()?.storageNamespace()
    fun packageLanIdentity(): PackageLanIdentity? = packageLanIdentity(profileRepository.load())

    /** Used only after SSH has verified the administrator-confirmed NAS host key. */
    fun <T> withPackagePassword(expected: PackageLanIdentity, use: (String) -> T): T {
        val profile = profileRepository.load()
        check(packageLanIdentity(profile) == expected && profile != null) { "DSM account or LAN route changed" }
        return use(profile.password)
    }

    internal fun shareRemovalPassword(origin: okhttp3.HttpUrl, account: String, expectedSid: String): String {
        val profile = profileRepository.load()
        check(profile != null && profile.storageNamespace() == account && sid.value == expectedSid &&
            origin == baseUrlProvider().toHttpUrlOrNull()) {
            bi("NAS 或账号已变化，请重新确认。", "The NAS or account changed. Confirm again.")
        }
        check(profile.password.isNotEmpty()) {
            bi("登录信息已失效，请重新登录 DSM 后再试。", "Sign in to DSM again before deleting this share.")
        }
        return profile.password
    }

    /** Certificate pin already approved for this DSM profile (never learn a new pin in the wizard). */
    fun packageWizardTlsPin(): String? = profileRepository.load()?.takeIf { it.trustSelfSigned }
        ?.pinnedCertSha256?.takeIf { it.isNotBlank() }

    suspend fun ensureApiRegistry(force: Boolean = false) = withContext(Dispatchers.IO) {
        if (!force && apiRegistry.isPopulated()) return@withContext
        val url = "${baseUrlProvider()}/webapi/query.cgi?api=SYNO.API.Info&version=1&method=query&query=all"
        val request = Request.Builder().url(url).get().build()
        httpClientProvider().newCall(request).execute().use { resp ->
            check(resp.isSuccessful) { bi("获取 SYNO.API.Info 失败: HTTP ${resp.code}", "Could not fetch SYNO.API.Info: HTTP ${resp.code}") }
            val body = resp.body?.string() ?: error(bi("SYNO.API.Info 响应为空", "SYNO.API.Info returned an empty response"))
            apiRegistry.loadFromJson(body)
        }
    }

    suspend fun login(
        profile: ServerProfile,
        otpCode: String? = null,
        rememberDevice: Boolean = true
    ): String = mutex.withLock {
        apiRegistry.clear()
        ensureApiRegistry()
        val authEndpoint = apiRegistry.resolve("SYNO.API.Auth", preferredMaxVersion = 7)
            ?: ResolvedEndpoint("SYNO.API.Auth", "entry.cgi", 3)

        val account = profile.username.trim()
        var effectivePassword = profile.password
        val reply = try {
            executeLoginRequest(
                authEndpoint = authEndpoint,
                account = account,
                passwd = effectivePassword,
                otpCode = otpCode,
                rememberDevice = rememberDevice,
                deviceId = profile.deviceId
            )
        } catch (ex: DsmException) {
            val trimmedPassword = effectivePassword.trim()
            if (ex.code == DsmException.CODE_INVALID_CREDENTIALS &&
                effectivePassword != trimmedPassword &&
                trimmedPassword.isNotEmpty()
            ) {
                effectivePassword = trimmedPassword
                executeLoginRequest(
                    authEndpoint = authEndpoint,
                    account = account,
                    passwd = effectivePassword,
                    otpCode = otpCode,
                    rememberDevice = rememberDevice,
                    deviceId = profile.deviceId
                )
            } else {
                throw ex
            }
        }

        val checkedProfile=if(reply.origin!=null && reply.origin.toHttpUrlOrNull()==baseUrlProvider().toHttpUrlOrNull())
            profile.withVerifiedLoginPin(profileRepository.load(),reply.origin,reply.tlsPin) else profile
        val updatedProfile = checkedProfile.copy(
            username = account,
            password = effectivePassword,
            deviceId = reply.deviceId?.takeIf { it.isNotBlank() } ?: profile.deviceId
        )
        profileRepository.save(updatedProfile)
        _sid.value = reply.sid
        reply.sid
    }

    private class LoginReply(val sid:String,val deviceId:String?,val origin:String?,val tlsPin:String?)
    private suspend fun executeLoginRequest(
        authEndpoint: ResolvedEndpoint,
        account: String,
        passwd: String,
        otpCode: String?,
        rememberDevice: Boolean,
        deviceId: String
    ): LoginReply {
        val form = FormBody.Builder()
            .add("api", authEndpoint.api)
            .add("version", authEndpoint.version.toString())
            .add("method", "login")
            .add("account", account)
            .add("passwd", passwd)
            .add("session", SESSION_NAME)
            .add("format", "sid")

        if (!otpCode.isNullOrBlank()) {
            form.add("otp_code", otpCode.trim())
            if (rememberDevice) {
                form.add("enable_device_token", "yes")
                form.add("device_name", SESSION_NAME)
            }
        } else if (deviceId.isNotBlank()) {
            form.add("device_id", deviceId)
            form.add("device_name", SESSION_NAME)
        } else if (rememberDevice) {
            form.add("enable_device_token", "yes")
            form.add("device_name", SESSION_NAME)
        }

        val request = Request.Builder()
            .url("${baseUrlProvider()}/webapi/${authEndpoint.path}")
            .post(form.build())
            .build()

        return withContext(Dispatchers.IO) {
            httpClientProvider().newCall(request).execute().use { resp ->
                check(resp.isSuccessful) { bi("登录请求失败: HTTP ${resp.code}", "Sign-in request failed: HTTP ${resp.code}") }
                val raw = resp.body?.string() ?: error(bi("登录响应为空", "Sign-in returned an empty response"))
                val root = json.parseToJsonElement(raw).jsonObject
                if (root["success"]?.jsonPrimitive?.booleanOrNull != true) {
                    val code = root["error"]?.jsonObject?.get("code")?.jsonPrimitive?.intOrNull ?: 100
                    throw DsmException.fromCode(code, authEndpoint.api)
                }
                val data = root["data"]!!.jsonObject
                val sidValue = data["sid"]?.jsonPrimitive?.content ?: error(bi("登录响应缺少 sid", "The sign-in response has no session ID"))
                val didValue = data["did"]?.jsonPrimitive?.content
                    ?: data["device_id"]?.jsonPrimitive?.content
                // Read only the verified TLS connection that actually accepted the credentials;
                // never learn a certificate from an HTTP origin or redirected login.
                val u=request.url
                val origin=if(u.isHttps && resp.priorResponse==null && resp.request.url==u)
                    u.newBuilder().encodedPath("/").query(null).fragment(null).build().toString().trimEnd('/') else null
                val cert=if(origin!=null)resp.handshake?.peerCertificates?.firstOrNull() as? X509Certificate else null
                LoginReply(sidValue,didValue,origin,cert?.let(HttpClientFactory::certSha256Hex))
            }
        }
    }

    suspend fun refreshSession(): String = mutex.withLock {
        val profile = profileRepository.load()
            ?: throw IllegalStateException(bi("没有已保存的登录信息", "No saved sign-in details"))
        val authEndpoint = apiRegistry.resolve("SYNO.API.Auth", preferredMaxVersion = 7)
            ?: ResolvedEndpoint("SYNO.API.Auth", "entry.cgi", 3)

        val form = FormBody.Builder()
            .add("api", authEndpoint.api)
            .add("version", authEndpoint.version.toString())
            .add("method", "login")
            .add("account", profile.username)
            .add("passwd", profile.password)
            .add("session", SESSION_NAME)
            .add("format", "sid")

        if (profile.deviceId.isNotBlank()) {
            form.add("device_id", profile.deviceId)
            form.add("device_name", SESSION_NAME)
        } else {
            form.add("enable_device_token", "yes")
            form.add("device_name", SESSION_NAME)
        }

        val request = Request.Builder()
            .url("${baseUrlProvider()}/webapi/${authEndpoint.path}")
            .post(form.build())
            .build()

        val (refreshedSid, refreshedDid) = withContext(Dispatchers.IO) {
            httpClientProvider().newCall(request).execute().use { resp ->
                check(resp.isSuccessful) { bi("刷新会话失败: HTTP ${resp.code}", "Session refresh failed: HTTP ${resp.code}") }
                val raw = resp.body?.string() ?: error(bi("刷新会话响应为空", "Session refresh returned an empty response"))
                val root = json.parseToJsonElement(raw).jsonObject
                if (root["success"]?.jsonPrimitive?.booleanOrNull != true) {
                    val code = root["error"]?.jsonObject?.get("code")?.jsonPrimitive?.intOrNull ?: 100
                    throw DsmException.fromCode(code, authEndpoint.api)
                }
                val data = root["data"]!!.jsonObject
                val sidVal = data["sid"]!!.jsonPrimitive.content
                val didVal = data["did"]?.jsonPrimitive?.content
                    ?: data["device_id"]?.jsonPrimitive?.content
                sidVal to didVal
            }
        }
        if (!refreshedDid.isNullOrBlank() && refreshedDid != profile.deviceId) {
            profileRepository.save(profile.copy(deviceId = refreshedDid))
        }
        _sid.value = refreshedSid
        refreshedSid
    }

    suspend fun logout() = mutex.withLock {
        val currentSid = _sid.value
        _sid.value = null
        if (currentSid != null) {
            withContext(Dispatchers.IO) {
                runCatching {
                    val authEndpoint = apiRegistry.resolve("SYNO.API.Auth", preferredMaxVersion = 7)
                        ?: ResolvedEndpoint("SYNO.API.Auth", "entry.cgi", 3)
                    val url = "${baseUrlProvider()}/webapi/${authEndpoint.path}" +
                        "?api=${authEndpoint.api}&version=${authEndpoint.version}&method=logout&session=$SESSION_NAME&_sid=$currentSid"
                    httpClientProvider().newCall(Request.Builder().url(url).get().build()).execute().close()
                }
            }
        }
        apiRegistry.clear()
    }

    companion object {
        const val SESSION_NAME = "SynoHub"
    }
}

data class PackageLanIdentity(val host: String, val account: String)
