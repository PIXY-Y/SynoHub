package com.synohub

import android.os.Build
import android.content.Context
import androidx.compose.ui.semantics.SemanticsActions
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import com.synohub.core.dsm.*
import com.synohub.core.network.EasyTierConfig
import com.synohub.core.network.HttpClientFactory
import com.synohub.core.network.RoutePreference
import kotlinx.coroutines.runBlocking
import okhttp3.Protocol
import okhttp3.mockwebserver.*
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import java.net.InetAddress
import java.net.Socket
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.Principal
import java.security.cert.X509Certificate
import java.security.spec.ECGenParameterSpec
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import javax.net.ssl.SSLContext
import javax.net.ssl.X509ExtendedKeyManager
import javax.security.auth.x500.X500Principal

/** A real MainActivity and DSM login, with only the NAS replaced by a pinned loopback TLS server. */
class ConnectAutoReadWorkspaceTest {
    @get:Rule val ui = createEmptyComposeRule()

    @Test fun workspaceReadsRunningPackageAndRepairsIncompleteSavedLoginOnlyAfterSuccess() = exercise(false)
    @Test fun firstLaunchSignsInToNasAndOnboardingAutomaticallyReadsInstalledPackage() = exercise(true)

    private fun exercise(firstLogin:Boolean) {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val app = ctx.applicationContext as SynoHubApp
        val store = app.container.profileStore
        assumeTrue("Run on an empty test emulator only", Build.HARDWARE in setOf("ranchu", "goldfish") &&
            store.load() == null && store.accounts.value.isEmpty())

        val sid = UUID.randomUUID().toString()
        val secret = UUID.randomUUID().toString()
        val name = "fixture-connect"
        val networkIp = "192.0.2.11"
        val pairing = """
            dhcp = true
            routes = ["$networkIp/32"]
            nas_port = 5443
            [[peer]]
            uri = "tcp://127.0.0.1:11010"
            [network_identity]
            network_name = "$name"
            network_secret = "$secret"
        """.trimIndent()
        val allowPair = AtomicBoolean(false)
        val authenticatedPairCalls = AtomicInteger()
        val server = MockWebServer()
        val keyAlias = "synohub-connect-test-${UUID.randomUUID()}"
        val keystore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        try {
            val pin = secureServer(server, keystore, keyAlias)
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    val url = requireNotNull(request.requestUrl)
                    fun json(body:String) = MockResponse().setHeader("Content-Type", "application/json").setBody(body)
                    fun data(body:String) = json("""{"success":true,"data":$body}""")
                    return when (url.encodedPath) {
                        "/webapi/query.cgi" -> data("""{"SYNO.API.Auth":{"path":"auth.cgi","minVersion":1,"maxVersion":7},"SYNO.FileStation.Info":{"path":"entry.cgi","minVersion":1,"maxVersion":2},"SYNO.Core.Package":{"path":"entry.cgi","minVersion":1,"maxVersion":2}}""")
                        "/webapi/auth.cgi" -> data("""{"sid":"$sid"}""")
                        "/webapi/entry.cgi" -> when {
                            url.queryParameter("_sid") != sid -> json("""{"success":false,"error":{"code":119}}""")
                            url.queryParameter("api") == "SYNO.FileStation.Info" -> data("""{"is_manager":true}""")
                            url.queryParameter("api") == "SYNO.Core.Package" -> data("""{"packages":[{"id":"SynoHubConnect","version":"0.1.0-4","additional":{"status":"running"}}]}""")
                            else -> json("""{"success":false,"error":{"code":102}}""")
                        }
                        "/webman/3rdparty/SynoHubConnect/app-pair.cgi" -> {
                            val body = JSONObject(request.body.readUtf8())
                            if (request.method != "POST" || request.getHeader("X-SynoHub-Pair") != "1" ||
                                body.optString("sid") != sid || body.optString("action") != "pair") {
                                return json("""{"code":403,"message":"invalid fixture request"}""")
                            }
                            authenticatedPairCalls.incrementAndGet()
                            if (allowPair.get()) json(JSONObject().put("code",200).put("data",pairing).toString())
                            else json("""{"code":403,"message":"fixture-pair-denied"}""")
                        }
                        else -> MockResponse().setResponseCode(404)
                    }
                }
            }
            server.start(InetAddress.getByName("127.0.0.1"),0)
            // Warm the fixture's hardware-backed TLS signer before DSM's 800ms LAN probe.
            // This health check does not log in, import data, or touch app preferences.
            HttpClientFactory.create(true,pin,setOf("127.0.0.1")).newCall(okhttp3.Request.Builder()
                .url("https://127.0.0.1:${server.port}/webapi/query.cgi").build()).execute().use { assertTrue(it.isSuccessful) }
            val partial = EasyTierConfig(networkName = name, peers = emptyList())
            val initial = ServerProfile(lanHost="127.0.0.1",lanPort=server.port,useHttps=true,pinnedCertSha256=pin,
                username="fixture-user",password=UUID.randomUUID().toString(),routePreference=RoutePreference.LAN_ONLY,easyTier=partial)
            if (firstLogin) {
                ctx.getSharedPreferences("synohub_onboarding",Context.MODE_PRIVATE).edit().clear().commit()
                ctx.getSharedPreferences("connection_notice",Context.MODE_PRIVATE).edit().clear().commit()
                allowPair.set(true)
            } else {
                store.save(initial)
                ConnectionNotice.accept(ctx)
            }
            FirstVisitGuide.dismiss(ctx,FirstVisitGuide.KEY_HOME_DOCK)
            FirstVisitGuide.dismiss(ctx,FirstVisitGuide.KEY_SPOTLIGHT_TOUR_V1)
            FirstVisitGuide.dismiss(ctx,FirstVisitGuide.KEY_SPOTLIGHT_TOUR_V2)
            ActivityScenario.launch(MainActivity::class.java).use {
                val workspace = hasContentDescription(bi("工作台","Workspace"))
                fun visible(m:SemanticsMatcher) = ui.onAllNodes(m).fetchSemanticsNodes().isNotEmpty()
                if (firstLogin) {
                    ui.onNodeWithTag("notice-checkbox").performClick()
                    ui.onNodeWithTag("notice-continue").assertIsEnabled().performClick()
                    val address = hasSetTextAction() and hasText(bi("局域网 IP / 域名","LAN IP / Host"))
                    val manual = hasText(bi("手动填写","Manual")) or hasText(bi("手动输入其他地址","Enter another address manually"))
                    ui.waitUntil(30000) { visible(address) || visible(manual) }
                    if (!visible(address)) ui.onNode(manual).performClick()
                    ui.onNode(address).performTextReplacement("127.0.0.1")
                    val https = isToggleable() and hasAnySibling(hasText(bi("使用 HTTPS（推荐）","Use HTTPS")))
                    if (visible(https and isOff())) ui.onNode(https).performSemanticsAction(SemanticsActions.OnClick)
                    ui.onNode(hasSetTextAction() and hasText(bi("端口","Port"))).performTextReplacement(server.port.toString())
                    ui.onNodeWithText(bi("检测 NAS 地址并继续","Test Address & Continue")).performScrollTo().performClick()
                    val username = hasSetTextAction() and hasText(bi("群晖账号","Username"))
                    ui.waitUntil(30000) { visible(username) }
                    ui.onNode(username).performTextReplacement(initial.username)
                    ui.onNode(hasSetTextAction() and hasText(bi("密码","Password"))).performTextReplacement(initial.password)
                    ui.onNodeWithText(bi("连接并继续","Connect & Continue")).performScrollTo().assertIsEnabled().performClick()
                    ui.waitUntil(30000) { authenticatedPairCalls.get()>0 && store.load()?.easyTier?.networkSecret==secret }
                    val saved = EncryptedServerProfileStore(ctx)
                    assertTrue(saved.load()!!.pinnedCertSha256.equals(pin, ignoreCase=true))
                    assertEquals(networkIp, saved.accounts.value.single().easyTier.nasVirtualIp)
                    assertEquals(RoutePreference.AUTO,saved.load()!!.routePreference)
                    ui.waitUntil(20000) { visible(hasText(bi("重新一键读取","Re-detect"))) }
                    return@use
                }
                ui.waitUntil(30000) { visible(workspace) }
                ui.onNode(workspace).performClick()
                ui.onNodeWithText(bi("网络调度","Network Scheduling")).performClick()
                val read = ui.onNodeWithText(bi("从群晖自动读取 EasyTier 配置","Auto-detect EasyTier from NAS"))
                read.assertIsEnabled().performClick()
                ui.waitUntil(20000) { authenticatedPairCalls.get()>0 && visible(hasText("fixture-pair-denied")) }
                assertEquals(partial, store.load()!!.easyTier)
                assertEquals(partial, store.accounts.value.single().easyTier)
                val before = authenticatedPairCalls.get()
                allowPair.set(true)
                read.assertIsEnabled().performClick()
                ui.waitUntil(20000) { authenticatedPairCalls.get()>before && store.load()?.easyTier?.isConfigured()==true }
                val expected = bi("EasyTier 已就绪：$name → $networkIp:5443","EasyTier ready: $name → $networkIp:5443")
                ui.onNodeWithText(expected).assertExists()
                val persisted = EncryptedServerProfileStore(ctx)
                assertTrue(persisted.load()!!.easyTier.networkSecret == secret)
                assertTrue(persisted.accounts.value.single().easyTier == persisted.load()!!.easyTier)
                assertEquals(RoutePreference.LAN_ONLY, persisted.load()!!.routePreference)
            }
        } finally {
            runBlocking { app.container.sessionManager.logout(); app.container.router.disconnect() }
            store.load()?.let(store::forgetLogin)
            store.clear()
            server.shutdown()
            keystore.deleteEntry(keyAlias)
        }
    }

    /** Ephemeral certificate and key, both generated inside the emulator; APK contains no private key. */
    private fun secureServer(server:MockWebServer, ks:KeyStore, alias:String):String {
        val generator = KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC, "AndroidKeyStore")
        generator.initialize(KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_SIGN or KeyProperties.PURPOSE_VERIFY)
            .setAlgorithmParameterSpec(ECGenParameterSpec("secp256r1"))
            // Conscrypt's TLS signer passes a pre-hashed input to the Android Keystore.
            .setDigests(KeyProperties.DIGEST_SHA256,KeyProperties.DIGEST_NONE)
            .setCertificateSubject(X500Principal("CN=SynoHub loopback test")).build())
        val key = generator.generateKeyPair().private
        val cert = ks.getCertificate(alias) as X509Certificate
        val manager = object : X509ExtendedKeyManager() {
            override fun getClientAliases(type:String?, issuers:Array<out Principal>?) = null
            override fun chooseClientAlias(types:Array<out String>?, issuers:Array<out Principal>?, socket:Socket?) = null
            override fun getServerAliases(type:String?, issuers:Array<out Principal>?) = if(type=="EC") arrayOf(alias) else null
            override fun chooseServerAlias(type:String?, issuers:Array<out Principal>?, socket:Socket?) = alias.takeIf { type=="EC" }
            override fun chooseEngineServerAlias(type:String?, issuers:Array<out Principal>?, engine:javax.net.ssl.SSLEngine?) = alias.takeIf { type=="EC" }
            override fun getCertificateChain(name:String?) = arrayOf(cert)
            override fun getPrivateKey(name:String?) = key
        }
        val ssl = SSLContext.getInstance("TLS").apply { init(arrayOf(manager),null,null) }
        server.protocols = listOf(Protocol.HTTP_1_1)
        server.useHttps(ssl.socketFactory,false)
        return HttpClientFactory.certSha256Hex(cert)
    }
}
