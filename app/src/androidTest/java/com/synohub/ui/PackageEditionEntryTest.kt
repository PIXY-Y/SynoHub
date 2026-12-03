package com.synohub.ui

import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import com.synohub.core.dsm.*
import com.synohub.feature.files.CloudPackageInstall
import kotlinx.coroutines.flow.MutableStateFlow
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean

/** Runs against both app flavors; no real NAS, browser, or package installation. */
class PackageEditionEntryTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()

    @Test fun missingPackageOffersOnlyThisEditionsInstallPathAndRefreshRecognizesManualInstall() {
        val bundles = ui.activity.resources.getBoolean(com.synohub.core.dsm.R.bool.synohub_bundles_nas_packages)
        assertEquals(bundles, "SynoHubCloud-x86_64.spk" in ui.activity.assets.list("").orEmpty())

        val profile = ServerProfile(username="fixture", lanHost="package.fixture.invalid")
        val profiles = object: ProfileRepository {
            override val profileFlow = MutableStateFlow<ServerProfile?>(profile)
            override fun load() = profile
            override fun save(profile: ServerProfile) = Unit
            override fun clear() = Unit
        }
        val reg = DsmApiRegistry().apply {
            loadFromJson("""{"success":true,"data":{"SYNO.API.Auth":{"path":"entry.cgi","minVersion":1,"maxVersion":7},"SYNO.FileStation.Info":{"path":"entry.cgi","minVersion":1,"maxVersion":2},"SYNO.Core.Package":{"path":"entry.cgi","minVersion":1,"maxVersion":2}}}""")
        }
        val installed = AtomicBoolean(false)
        val http = OkHttpClient.Builder().addInterceptor { c ->
            val r = c.request()
            check(r.url.host == "package.fixture.invalid")
            val form = r.body as? FormBody
            fun field(k: String) = r.url.queryParameter(k) ?: form?.let { f -> (0 until f.size).firstOrNull { f.name(it)==k }?.let(f::value) }
            val data = when (field("api") to field("method")) {
                "SYNO.API.Auth" to "login" -> """{"sid":"fixture"}"""
                "SYNO.FileStation.Info" to "get" -> """{"is_manager":true}"""
                "SYNO.Core.Package" to "list" -> if (installed.get())
                    """{"packages":[{"id":"SynoHubOpenList","version":"99.0.0-1","additional":{"status":"running"}}]}""" else """{"packages":[]}"""
                else -> error("No installation request is allowed in this fixture")
            }
            Response.Builder().request(r).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body("""{"success":true,"data":$data}""".toResponseBody("application/json".toMediaType())).build()
        }.build()
        val base = { "https://package.fixture.invalid" }
        val dsm = DsmClient(reg,DsmSessionManager(profiles,reg,base,{http}),base,{http})
        val opened = CopyOnWriteArrayList<String>()
        val links = object: UriHandler { override fun openUri(uri: String) { opened += uri } }
        ui.setContent { MaterialTheme { CompositionLocalProvider(LocalUriHandler provides links) { CloudPackageInstall(dsm,base()) } } }
        val manual = bi("去仓库下载套件","Download package from Releases")
        val oneTap = bi("一键安装网盘套件","Install drive package")
        fun waitFor(text: String) = ui.waitUntil(12000) { ui.onAllNodesWithText(text,substring=true).fetchSemanticsNodes().isNotEmpty() }
        waitFor(if (bundles) oneTap else manual)
        ui.onNodeWithText(if(bundles) manual else oneTap).assertDoesNotExist()
        if (bundles) {
            ui.onNodeWithText(oneTap).assertHasClickAction()
        } else {
            ui.onNodeWithText("SynoHubOpenList-",substring=true).assertExists()
            ui.onNodeWithText(manual).performClick()
            assertEquals(listOf("https://github.com/PIXY-Y/SynoHub/releases"), opened.toList())
        }
        installed.set(true)
        ui.onNodeWithText(bi("刷新状态","Refresh")).performClick()
        waitFor(bi("已安装，运行中","Installed and running"))
        ui.onNodeWithText("99.0.0-1",substring=true).assertExists()
        ui.onNodeWithText(manual).assertDoesNotExist()
        ui.onNodeWithText(oneTap).assertDoesNotExist()
    }
}
