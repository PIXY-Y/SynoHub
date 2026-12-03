package com.synohub.core.dsm

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.*
import org.junit.Test

class PackageLanIdentityTest {
    @Test fun onlyAnAuthenticatedMatchingLanRouteAndTheSameAccountCanUseCredentials() = runBlocking {
        MockWebServer().use { server ->
            var lan = true
            val host=server.url("/").host; val port=server.port
            val p=ServerProfile(username="test-only",password="fixture",lanHost=host,lanPort=port)
            val store=object:ProfileRepository{
                override val profileFlow=MutableStateFlow<ServerProfile?>(p)
                override fun load()=profileFlow.value
                override fun save(profile:ServerProfile){profileFlow.value=profile}
                override fun clear(){profileFlow.value=null}
            }
            val reg=DsmApiRegistry().apply{loadFromJson("""{"success":true,"data":{"SYNO.API.Auth":{"path":"entry.cgi","minVersion":1,"maxVersion":7}}}""")}
            val auth=DsmSessionManager(store,reg,{server.url("/").toString()},{OkHttpClient()},{lan})
            assertNull(auth.packageLanIdentity())
            server.enqueue(MockResponse().setBody("""{"success":true,"data":{"sid":"fixture"}}"""));auth.refreshSession()
            val id=PackageLanIdentity(host,"test-only")
            assertEquals(id,auth.packageLanIdentity());assertTrue(auth.withPackagePassword(id){it=="fixture"})
            lan=false;assertNull(auth.packageLanIdentity())
            assertTrue(runCatching{auth.withPackagePassword(id){fail("not called")}}.exceptionOrNull() is IllegalStateException)
            lan=true;store.save(p.copy(lanPort=port+1));assertNull(auth.packageLanIdentity())
            store.save(p.copy(username="other"));assertTrue(runCatching{auth.withPackagePassword(id){fail("not called")}}.exceptionOrNull() is IllegalStateException)
        }
    }
}
