package com.synohub.core.dsm

import android.content.Context
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import com.synohub.core.network.CONNECT_BOOTSTRAP_PEERS
import com.synohub.core.network.EasyTierConfig
import com.synohub.core.network.NetworkConfig
import com.synohub.core.network.RoutePreference
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Serializable
data class ServerProfile(
    val name: String = "我的群晖",
    val useHttps: Boolean = false,
    val trustSelfSigned: Boolean = true,
    val pinnedCertSha256: String = "",
    val lanHost: String = "",
    val lanPort: Int = 5000,
    val username: String = "",
    val password: String = "",
    val deviceId: String = "",
    val routePreference: RoutePreference = RoutePreference.AUTO,
    val easyTier: EasyTierConfig = EasyTierConfig()
) {
    /** An existing tunnel has its own DSM destination; only a new tunnel inherits the LAN port. */
    fun tunnelNasPortForLogin(editedLanPort: Int): Int =
        if (easyTier.networkName.isNotBlank() || easyTier.nasVirtualIp.isNotBlank() ||
            (easyTier.nasPort != EasyTierConfig().nasPort && easyTier.nasPort != lanPort)) easyTier.nasPort else editedLanPort

    fun toNetworkConfig(): NetworkConfig = NetworkConfig(
        useHttps = useHttps,
        trustSelfSigned = trustSelfSigned,
        pinnedCertSha256 = pinnedCertSha256.trim(),
        lanHost = lanHost.trim(),
        lanPort = lanPort,
        routePreference = routePreference,
        easyTier = easyTier
    )

    fun hasCredentials(): Boolean =
        username.isNotBlank() && password.isNotEmpty() &&
            (lanHost.isNotBlank() || easyTier.isConfigured())
}

interface ProfileRepository {
    val profileFlow: StateFlow<ServerProfile?>
    fun load(): ServerProfile?
    fun save(profile: ServerProfile)
    fun clear()
}

/** LAN-first key stays stable if EasyTier is discovered after this account's first login. */
fun ServerProfile.loginKey(): String = listOf(
    if (lanHost.isNotBlank()) "lan:" + lanHost.trim().lowercase(java.util.Locale.ROOT)
    else "et:" + easyTier.networkName + ":" + easyTier.nasVirtualIp,
    (if (lanHost.isNotBlank()) lanPort else easyTier.nasPort).toString(), username.trim()
).joinToString("\u0000")

internal fun List<ServerProfile>.rememberLogin(profile: ServerProfile): List<ServerProfile> =
    if (!profile.hasCredentials()) this else listOf(profile) + filterNot { it.loginKey() == profile.loginKey() }

private val RETIRED_BOOTSTRAP_PEER_SETS = setOf(
    listOf("tcp://public.easytier.top:11010"),
    listOf("tcp://dreamlife.indevs.in:11010", "wss://easytier-us.slarker.me:11011")
)

private fun ServerProfile.migrateRetiredBootstrap(): ServerProfile {
    if (easyTier.peers !in RETIRED_BOOTSTRAP_PEER_SETS ||
        easyTier.networkName.isBlank() || easyTier.networkSecret.isBlank() || easyTier.nasVirtualIp.isBlank()
    ) return this
    return copy(easyTier = easyTier.copy(peers = CONNECT_BOOTSTRAP_PEERS))
}

/** Restore before exposing either flow: a tunnel-only login cannot wait for a DSM session to migrate. */
internal fun restoreStoredProfiles(
    json: Json, currentRaw: String?, accountsRaw: String?, persistChanged: (String?, String?) -> Unit
): Pair<ServerProfile?, List<ServerProfile>> {
    val oldCurrent = currentRaw?.let { json.decodeFromString<ServerProfile>(it) }
    val oldAccounts = accountsRaw?.let { json.decodeFromString<List<ServerProfile>>(it) }
    val current = oldCurrent?.migrateRetiredBootstrap()
    val accounts = oldAccounts?.map { it.migrateRetiredBootstrap() }
        ?: listOfNotNull(current?.takeIf { it.hasCredentials() })
    val changedCurrent = current?.takeIf { it !== oldCurrent }?.let { json.encodeToString(it) }
    val changedAccounts = if (accounts != oldAccounts) json.encodeToString(accounts) else null
    if (changedCurrent != null || changedAccounts != null) persistChanged(changedCurrent, changedAccounts)
    return current to accounts
}

class EncryptedServerProfileStore(context: Context) : ProfileRepository {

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

    private val _profileFlow: MutableStateFlow<ServerProfile?>
    private val _accounts: MutableStateFlow<List<ServerProfile>>

    init {
        val (current, saved) = restoreStoredProfiles(
            json, prefs.getString(KEY_PROFILE, null), prefs.getString(KEY_ACCOUNTS, null)
        ) { changedCurrent, changedAccounts ->
            val edit = prefs.edit()
            if (changedCurrent != null) edit.putString(KEY_PROFILE, changedCurrent)
            if (changedAccounts != null) edit.putString(KEY_ACCOUNTS, changedAccounts)
            edit.apply()
        }
        _profileFlow = MutableStateFlow(current)
        _accounts = MutableStateFlow(saved)
    }
    override val profileFlow: StateFlow<ServerProfile?> = _profileFlow.asStateFlow()
    val accounts = _accounts.asStateFlow()

    private fun writeAccounts(accounts: List<ServerProfile>) {
        prefs.edit().putString(KEY_ACCOUNTS, json.encodeToString(accounts)).apply()
        _accounts.value = accounts
    }

    /** Only validated login credentials are added to the saved-account picker. */
    @Synchronized fun rememberVerified(profile: ServerProfile) = writeAccounts(_accounts.value.rememberLogin(profile))
    @Synchronized fun forgetLogin(profile: ServerProfile) = writeAccounts(_accounts.value.filterNot { it.loginKey() == profile.loginKey() })

    override fun load(): ServerProfile? = _profileFlow.value

    @Synchronized override fun save(profile: ServerProfile) {
        prefs.edit().putString(KEY_PROFILE, json.encodeToString(profile)).apply()
        _profileFlow.value = profile
        // Keep a known login's route, certificate and trusted-device ID current without saving an unverified password.
        if (_accounts.value.any { it.loginKey() == profile.loginKey() && it.password == profile.password && it != profile })
            writeAccounts(_accounts.value.rememberLogin(profile))
    }

    override fun clear() {
        prefs.edit().remove(KEY_PROFILE).apply()
        _profileFlow.value = null
    }

    companion object {
        private const val PREF_NAME = "synohub_secure_profile"
        private const val KEY_PROFILE = "server_profile_v1"
        private const val KEY_ACCOUNTS = "saved_accounts_v1"
    }
}
