package com.synohub

import android.app.Application
import android.content.Context
import coil.ImageLoader
import com.synohub.core.dsm.AppLanguageStore
import com.synohub.core.dsm.DsmApiRegistry
import com.synohub.core.dsm.DsmClient
import com.synohub.core.dsm.DsmSessionManager
import com.synohub.core.dsm.EasyTierAutoDetector
import com.synohub.core.dsm.EncryptedServerProfileStore
import com.synohub.core.dsm.ProfileRepository
import com.synohub.core.dsm.TransferManager
import com.synohub.core.network.ConnectionRouter
import com.synohub.core.network.EasyTierEngine
import com.synohub.core.network.HttpClientFactory
import com.synohub.core.network.LanNasDiscovery
import com.synohub.core.network.NetworkConfig
import com.synohub.feature.dashboard.DashboardRepository
import com.synohub.feature.dsmweb.ChatRepository
import com.synohub.feature.files.FileStationRepository
import com.synohub.feature.photos.PhotosRepository
import com.synohub.ui.theme.ThemePreferenceStore
import okhttp3.OkHttpClient

class AppContainer(context: Context) {

    private val appContext = context.applicationContext

    val themeStore = ThemePreferenceStore(appContext)
    val languageStore = AppLanguageStore(appContext)
    val profileStore: ProfileRepository = EncryptedServerProfileStore(appContext)
    val lanDiscovery = LanNasDiscovery(appContext)
    val easyTierEngine = EasyTierEngine(appContext)
    val router = ConnectionRouter(easyTierEngine, onPinCertificate = ::persistPinnedCert)
    val apiRegistry = DsmApiRegistry()

    @Volatile
    private var clientConfigKey: Triple<Boolean, String, String> = currentClientKey(profileStore.load())

    @Volatile
    private var okHttpClient: OkHttpClient = buildHttpClient(clientConfigKey)

    private fun currentClientKey(profile: com.synohub.core.dsm.ServerProfile?): Triple<Boolean, String, String> =
        Triple(
            profile?.trustSelfSigned ?: true,
            profile?.pinnedCertSha256?.trim().orEmpty(),
            profile?.lanHost?.trim()?.lowercase().orEmpty()
        )

    private fun buildHttpClient(key: Triple<Boolean, String, String>): OkHttpClient {
        val allowedHosts = setOf("127.0.0.1", "localhost", key.third)
            .filter { it.isNotEmpty() }
            .toSet()
        return HttpClientFactory.create(
            trustSelfSigned = key.first,
            pinnedCertSha256 = key.second,
            allowedPinnedHosts = allowedHosts,
            onPinCertificate = ::persistPinnedCert
        )
    }

    private fun persistPinnedCert(sha256: String) {
        val current = profileStore.load() ?: return
        val normalized = sha256.trim().uppercase()
        if (normalized.isNotBlank() && !current.pinnedCertSha256.equals(normalized, ignoreCase = true)) {
            profileStore.save(current.copy(pinnedCertSha256 = normalized))
        }
    }

    fun currentHttpClient(): OkHttpClient {
        val desired = currentClientKey(profileStore.load())
        if (desired != clientConfigKey) {
            clientConfigKey = desired
            okHttpClient = buildHttpClient(desired)
        }
        return okHttpClient
    }

    val imageLoader: ImageLoader by lazy {
        val posters = LocalVideoPosters(dsmClient.mediaCallFactory())
        ImageLoader.Builder(appContext)
            .components {
                add(posters as coil.fetch.Fetcher.Factory<com.synohub.core.player.VideoPosterModel>)
                add(posters as coil.key.Keyer<com.synohub.core.player.VideoPosterModel>)
            }
            .okHttpClient { currentHttpClient() }
            .crossfade(true)
            .build()
    }

    val sessionManager = DsmSessionManager(
        profileRepository = profileStore,
        apiRegistry = apiRegistry,
        baseUrlProvider = { router.currentBaseUrl() },
        httpClientProvider = { currentHttpClient() }
    )

    val dsmClient = DsmClient(
        apiRegistry = apiRegistry,
        sessionManager = sessionManager,
        baseUrlProvider = { router.currentBaseUrl() },
        httpClientProvider = { currentHttpClient() }
    )

    val easyTierAutoDetector = EasyTierAutoDetector(dsmClient)
    val transferManager = TransferManager(appContext, dsmClient)

    fun createDashboardRepository() = DashboardRepository(dsmClient)
    fun createFilesRepository() = FileStationRepository(dsmClient)
    fun createPhotosRepository() = PhotosRepository(dsmClient) {
        profileStore.load()?.toNetworkConfig() ?: NetworkConfig()
    }
    fun createChatRepository() = ChatRepository(dsmClient)
}

class SynoHubApp : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
        container.profileStore.load()?.let { profile ->
            container.router.configure(profile.toNetworkConfig())
        }
    }
}
