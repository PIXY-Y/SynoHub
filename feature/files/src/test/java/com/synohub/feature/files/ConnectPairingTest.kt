package com.synohub.feature.files

import com.synohub.core.dsm.*
import com.synohub.core.network.EasyTierConfig
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.*
import org.junit.Test

class ConnectPairingTest {
    private val personal=ServerProfile(lanHost="fixture.invalid",lanPort=7443,useHttps=true,
        trustSelfSigned=false,username="fixture",password="unit-test-only")
    private val toml="""
        routes = ["10.179.20.1/32"]
        nas_port = 7443
        [[peer]]
        uri = "tcp://seed.invalid:11010"
        [network_identity]
        network_name = "fixture"
        network_secret = "fixture-secret"
    """.trimIndent()

    private suspend fun resolve(status:String="running", version:String="0.1.0-4", local:ServerProfile=personal,
        pair:suspend ()->String={toml}, legacy:suspend ()->EasyTierConfig?={error("unexpected legacy probe")}) =
        resolveConnectPairing(local,CloudPkgStatus(version,status),pair,legacy)

    @Test fun onlyConfirmedUninstalledReadsLegacy()=runBlocking {
        val noPair:suspend ()->String={error("unexpected pair request")}
        val partial=EasyTierConfig(networkName="fixture")
        val fromNas=connectProfile(toml,personal).easyTier
        val migrated=resolve("non_installed","",personal.copy(easyTier=partial),noPair){fromNas} as ConnectPairRead.Found
        assertTrue(migrated.profile.easyTier.hasUsablePairing())
        assertEquals(fromNas.networkSecret,migrated.profile.easyTier.networkSecret)
        assertEquals(ConnectPairRead.NeedsSetup("non_installed",""),resolve("non_installed","",pair=noPair){null})
        assertEquals(ConnectPairRead.NeedsSetup("stopped","0.1.0-4"),resolve("stopped",pair=noPair))
        assertEquals(ConnectPairRead.NeedsSetup("running","0.1.0-2"),resolve(version="0.1.0-2",pair=noPair))
        assertTrue(runCatching { resolve("unknown",pair=noPair) }.isFailure)
        assertTrue(runCatching { resolve(pair={throw IllegalStateException("pair denied")}) }.exceptionOrNull()?.message=="pair denied")
    }

    @Test fun partialStateIsCompletedWhileManualNetworksArePreserved()=runBlocking {
        val partial=personal.copy(easyTier=EasyTierConfig(networkName="fixture",ipv4="10.179.20.88",directUplink=true))
        assertFalse(partial.easyTier.hasUsablePairing())
        val paired=(resolve(local=partial) as ConnectPairRead.Found).profile
        assertTrue(paired.easyTier.hasUsablePairing())
        assertTrue(paired.easyTier.directUplink)
        assertEquals("10.179.20.88",paired.easyTier.ipv4)
        assertEquals(7443,paired.easyTier.nasPort)
        val custom=paired.copy(easyTier=paired.easyTier.copy(enabled=false,peers=listOf("tcp://my-seed.invalid:9911")))
        assertEquals(custom,(resolve(local=custom) as ConnectPairRead.Found).profile)
        val other=toml.replace("fixture-secret","second-fixture")
        val conflict=resolve(local=custom,pair={other}) as ConnectPairRead.DifferentNetwork
        val running=CloudPkgStatus("0.1.0-4","running")
        val switched=resolveConnectPairing(custom,running,{other},{error("no legacy")},conflict) as ConnectPairRead.Found
        assertEquals(custom,switched.profile.copy(easyTier=custom.easyTier))
        assertEquals("second-fixture",switched.profile.easyTier.networkSecret)
        assertEquals("",switched.profile.easyTier.ipv4)
        assertTrue(resolveConnectPairing(custom,running,{other.replace("second-fixture","third-fixture")},{null},conflict) is ConnectPairRead.DifferentNetwork)
        val portChange=resolve(local=custom,pair={toml.replace("7443","7444")}) as ConnectPairRead.Found
        assertEquals(custom.copy(easyTier=custom.easyTier.copy(nasPort=7444)),portChange.profile)
        for(field in listOf("uri =", "nas_port =", "network_secret =", "routes =")) {
            val incomplete=toml.lines().filterNot { it.startsWith(field) }.joinToString("\n")
            assertTrue(field,runCatching { resolve(pair={incomplete}) }.isFailure)
        }
    }

    // HTTP is restricted to this loopback test transport. Application-level route/account decisions
    // use the declared fixture origin; this is not a test of Android TLS certificate verification.
    private class DsmFixture(val initial:ServerProfile):AutoCloseable {
        val profiles=object:ProfileRepository {
            override val profileFlow=MutableStateFlow<ServerProfile?>(initial)
            override fun load()=profileFlow.value
            override fun save(profile:ServerProfile){profileFlow.value=profile}
            override fun clear(){profileFlow.value=null}
        }
        val server=MockWebServer()
        var lan=true
        var origin="https://fixture.invalid:7443"
        var onPair:()->Unit={}
        val client:DsmClient
        init {
            val loop=server.url("/")
            val wire=OkHttpClient.Builder().addInterceptor { chain ->
                val req=chain.request()
                if(req.url.encodedPath.endsWith("app-pair.cgi")) onPair()
                val url=req.url.newBuilder().scheme("http").host(loop.host).port(loop.port).build()
                chain.proceed(req.newBuilder().url(url).build()).newBuilder().request(req).build()
            }.build()
            val reg=DsmApiRegistry().apply { loadFromJson("""{"success":true,"data":{"SYNO.FileStation.Info":{"path":"entry.cgi","minVersion":1,"maxVersion":2},"SYNO.Core.Package":{"path":"entry.cgi","minVersion":1,"maxVersion":2}}}""") }
            client=DsmClient(reg,DsmSessionManager(profiles,reg,{origin},{wire},{lan}),{origin},{wire})
        }
        fun reply(body:String){server.enqueue(MockResponse().setHeader("Content-Type","application/json").setBody(body))}
        suspend fun signIn(){reply("""{"success":true,"data":{"sid":"fixture-sid"}}""");client.sessionManager.refreshSession()}
        fun queuePackage(toml:String){
            reply("""{"success":true,"data":{"is_manager":true}}""")
            reply("""{"success":true,"data":{"packages":[{"id":"SynoHubConnect","version":"0.1.0-4","additional":{"status":"running"}}]}}""")
            reply(buildJsonObject{put("code",200);put("data",toml)}.toString())
        }
        suspend fun read()=readConnectPairing(client,profiles,initial)
        override fun close(){server.close()}
    }

    @Test fun bothEditionsUseTheWorkingPackagesAuthenticatedReadWithoutAnyProvisionShare()=runBlocking{
        DsmFixture(personal).use { f ->
            f.signIn();f.queuePackage(toml)
            val read=f.read() as ConnectPairRead.Found
            assertTrue(read.profile.easyTier.hasUsablePairing())
            assertEquals(personal,f.profiles.load()) // Caller commits only after binding checks.
            assertEquals(4,f.server.requestCount)
            f.server.takeRequest();f.server.takeRequest();f.server.takeRequest()
            val pair=f.server.takeRequest()
            assertEquals("/webman/3rdparty/SynoHubConnect/app-pair.cgi",pair.path)
            assertEquals("POST",pair.method);assertEquals("1",pair.getHeader("X-SynoHub-Pair"))
            val post=Json.parseToJsonElement(pair.body.readUtf8()).jsonObject
            assertEquals("pair",post.getValue("action").jsonPrimitive.content)
            assertEquals("fixture-sid",post.getValue("sid").jsonPrimitive.content)
        }
    }

    @Test fun memberHttpUnpinnedRemoteAndSwitchedAccountNeverGetPairing()=runBlocking{
        DsmFixture(personal).use {f->
            f.signIn();f.reply("""{"success":true,"data":{"is_manager":false}}""")
            assertTrue(runCatching{f.read()}.isFailure);assertEquals(2,f.server.requestCount)
            f.origin="http://fixture.invalid:7443"
            assertTrue(runCatching{f.read()}.isFailure);assertEquals(2,f.server.requestCount)
            f.origin="https://fixture.invalid:7443";f.lan=false
            assertTrue(runCatching{f.read()}.isFailure);assertEquals(2,f.server.requestCount)
        }
        DsmFixture(personal.copy(trustSelfSigned=true)).use { f->
            f.signIn();assertTrue(runCatching{f.read()}.isFailure);assertEquals(1,f.server.requestCount)
        }
        DsmFixture(personal).use { f->
            f.signIn();f.queuePackage(toml);f.onPair={f.profiles.save(personal.copy(username="someone-else"))}
            assertTrue(runCatching{f.read()}.isFailure)
            assertFalse(f.profiles.load()!!.easyTier.hasUsablePairing())
        }
    }
}
