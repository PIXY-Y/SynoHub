package com.synohub.core.dsm

import android.content.Context
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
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

    private val _profileFlow = MutableStateFlow(readFromPrefs())
    override val profileFlow: StateFlow<ServerProfile?> = _profileFlow.asStateFlow()

    override fun load(): ServerProfile? = _profileFlow.value

    override fun save(profile: ServerProfile) {
        prefs.edit().putString(KEY_PROFILE, json.encodeToString(profile)).apply()
        _profileFlow.value = profile
    }

    override fun clear() {
        prefs.edit().remove(KEY_PROFILE).apply()
        _profileFlow.value = null
    }

    private fun readFromPrefs(): ServerProfile? {
        val raw = prefs.getString(KEY_PROFILE, null) ?: return null
        return json.decodeFromString<ServerProfile>(raw)
    }

    companion object {
        private const val PREF_NAME = "synohub_secure_profile"
        private const val KEY_PROFILE = "server_profile_v1"
    }
}
