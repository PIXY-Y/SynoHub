package com.synohub.feature.files

import com.synohub.core.dsm.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException

class CloudPackageInstallTest {
    private class Fixture : AutoCloseable {
        val server = MockWebServer()
        val client: DsmClient
        init {
            val registry = DsmApiRegistry().apply {
                loadFromJson("""{"success":true,"data":{"SYNO.Core.Package":{"path":"entry.cgi","minVersion":1,"maxVersion":2},"SYNO.FileStation.Info":{"path":"entry.cgi","minVersion":1,"maxVersion":2}}}""")
            }
            val store = object: ProfileRepository {
                override val profileFlow = MutableStateFlow<ServerProfile?>(ServerProfile())
                override fun load() = profileFlow.value
                override fun save(profile:ServerProfile) { profileFlow.value=profile }
                override fun clear() { profileFlow.value=null }
            }
            val http=OkHttpClient(); val base={server.url("/").toString().trimEnd('/')}
            client = DsmClient(registry,DsmSessionManager(store,registry,base,{http}),base,{http})
            ok("""{"sid":"fixture"}""")
        }
        fun ok(payload:String) { server.enqueue(MockResponse().setBody("""{"success":true,"data":$payload}""")) }
        override fun close() = server.close()
    }

    @Test fun statusIsReadOnlyAndMatchesExactPackage() = runBlocking {
        Fixture().use { f ->
            val packages = """{"packages":[{"id":"SynoHubBT","version":"0.1.0-1","additional":{"status":"running"}},{"id":"DownloadStation","additional":{"status":"running"}}]}"""
            f.ok(packages); assertEquals("non_installed", f.client.cloudPackageStatus(NasInstallPackage.CLOUD).status)
            f.ok(packages); assertEquals(CloudPkgStatus("0.1.0-1","running"), f.client.cloudPackageStatus(NasInstallPackage.BT))
            f.ok("""{"packages":[{"id":"SynoHubOpenList","version":"0.1.0-1","status":"stopped"}]}""")
            assertEquals("stopped", f.client.cloudPackageStatus(NasInstallPackage.CLOUD).status)
            f.ok("{}"); try { f.client.cloudPackageStatus(); fail("malformed response is not absent") } catch (_: IOException) { }
            f.server.takeRequest()
            repeat(4) {
                val r=f.server.takeRequest(); assertEquals("GET",r.method); assertEquals("list",r.requestUrl!!.queryParameter("method"))
            }
        }
    }

    @Test fun explicitDsmRoleAndUnknownAreSeparate() = runBlocking {
        Fixture().use { f ->
            f.ok("""{"is_manager":false}"""); assertEquals(false, f.client.packageInstallAdmin())
            f.ok("""{"is_manager":true}"""); assertEquals(true, f.client.packageInstallAdmin())
            f.ok("{}"); assertNull(f.client.packageInstallAdmin())
            f.server.takeRequest()
            repeat(3) {
                val url=f.server.takeRequest().requestUrl!!
                assertEquals("SYNO.FileStation.Info",url.queryParameter("api")); assertEquals("get",url.queryParameter("method"))
            }
        }
    }
    @Test fun onlyAdministratorInventoryCanConfirmBtIsNotInstalled() = runBlocking {
        Fixture().use { f ->
            f.ok("""{"packages":[]}""");f.ok("""{"is_manager":false}""")
            assertEquals("unknown", f.client.btInstalledState())
            f.ok("""{"packages":[]}""");f.ok("""{"is_manager":true}""")
            assertEquals("non_installed", f.client.btInstalledState())
        }
    }

    @Test fun separatePackagesAndBundledFilenames() {
        assertEquals("SynoHubBT-x86_64.spk", NasInstallPackage.BT.asset)
        assertEquals("SynoHubCloud-x86_64.spk", NasInstallPackage.CLOUD.asset)
        assertNotEquals(NasInstallPackage.BT.id, NasInstallPackage.CLOUD.id)
    }

    @Test fun wizardStaysOnExactOriginAndCarriesNoCredentials() {
        val link=cloudPackageCenterUrl("https://someone:secret@nas.example:5001/path?_sid=fixture#fragment").toHttpUrl()
        assertEquals("nas.example",link.host); assertEquals(5001, link.port)
        assertEquals("",link.username); assertEquals("",link.password)
        assertEquals(setOf("forceDesktop","launchApp"),link.queryParameterNames)
        assertEquals("SYNO.SDS.PkgManApp.Instance",link.queryParameter("launchApp"))
        val base=link.toString()
        assertTrue(samePackageOrigin(base,"https://nas.example:5001/upload"))
        for (target in listOf(null, "http://nas.example:5001", "https://nas.example", "https://other.example:5001", "https://user@nas.example:5001","file:///tmp/file","content://fixture/test")) {
            assertFalse("must block $target",samePackageOrigin(base,target))
        }
    }
}
