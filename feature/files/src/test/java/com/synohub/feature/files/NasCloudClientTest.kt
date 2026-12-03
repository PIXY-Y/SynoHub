package com.synohub.feature.files

import com.synohub.core.dsm.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.*
import org.junit.Test
import java.util.UUID

class NasCloudClientTest {
    @Test fun quarkAuthorizationUsesOnlyAnOfficialHttpsPage(){
        assertTrue(quarkOfficialUrl("https://pan.quark.cn/open/v1/oauth/agent"))
        for(bad in listOf("http://pan.quark.cn/login","https://quark.cn.example.org/","https://pan.quark.cn@else.test/x","file:///tmp/code"))
            assertFalse(quarkOfficialUrl(bad))
    }
    @Test fun onlyRegisteredRootsOrPayloadAndCleanRelativePathsAreAccepted(){
        assertEquals(NasLocation(null,"出口/档案"),nasLocation("/SynoHubCloud/payload/出口/档案",emptyList()))
        assertEquals(NasLocation("Family","a.bin"),nasLocation("/Family/a.bin",listOf("Family")))
        for (p in listOf("/homes/private.txt","/SynoHubCloud/config/x.json","/Family/../homes/x","/Family/./x","/Family//x"))
            assertTrue(runCatching{nasLocation(p,listOf("Family"))}.isFailure)
        val j=jobBody(UUID.randomUUID().toString(),"download","account", "folder/file.bin",NasLocation(null,"save/file.bin"))
        assertEquals("download",j.str("direction"));assertFalse("nasShare" in j)
        assertTrue(runCatching{jobBody(UUID.randomUUID().toString(),"upload","account","/tmp/file",NasLocation(null,"x"))}.isFailure)
        assertTrue(authTransport("https://nas.example.test:5001"))
        assertFalse(authTransport("http://nas.example.test:5000"))
    }
    @Test fun submitsOnlyMetadataToDsmThenAtomicallyRenamesIntoInbox() = runBlocking {
        MockWebServer().use { s ->
            val reg=DsmApiRegistry().apply{loadFromJson("""{"success":true,"data":{"SYNO.FileStation.Upload":{"path":"entry.cgi","minVersion":1,"maxVersion":2},"SYNO.FileStation.Rename":{"path":"entry.cgi","minVersion":1,"maxVersion":2}}}""")}
            val profile=object:ProfileRepository{
                override val profileFlow=MutableStateFlow<ServerProfile?>(ServerProfile())
                override fun load()=profileFlow.value
                override fun save(profile:ServerProfile){profileFlow.value=profile}
                override fun clear(){profileFlow.value=null}
            }
            val base={s.url("/").toString().trimEnd('/')};val http=OkHttpClient()
            val session=DsmSessionManager(profile,reg,base,{http})
            val repo=FileStationRepository(DsmClient(reg,session,base,{http}))
            fun ok(body:String){s.enqueue(MockResponse().setBody("""{"success":true,"data":$body}"""))}
            ok("""{"sid":"test-session"}""");ok("{}");ok("{}")
            val id=UUID.randomUUID().toString(); val j=jobBody(id,"upload","baidu","cloud/ab.bin",NasLocation("Allowed","ab.bin"))
            repo.submitCloud(j)
            val requests=List(3){s.takeRequest()}
            val upload=requests[1];val body=upload.body.readUtf8()
            assertTrue(body.contains("/SynoHubCloud/inbox"));assertTrue(body.contains(j.toString()))
            assertFalse(body.contains("password"));assertTrue(upload.bodySize<4096)
            assertTrue(requests.last().body.readUtf8().contains("$id.json"))
            assertFalse(requests.any{it.requestUrl?.queryParameter("api")=="SYNO.FileStation.Download"})
        }
    }
}
