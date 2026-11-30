package com.synohub.feature.photos

import com.synohub.core.dsm.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.*
import org.junit.Assert.*
import org.junit.Test
import java.time.format.DateTimeParseException
import java.util.concurrent.CopyOnWriteArrayList

class PhotoOrganizeTest {
    private val photo = PhotoItem(31,"fixture.jpg",2,80,"photo","",0,PhotoSpace.PERSONAL)

    @Test fun cameraTimeKeepsWallClockAndRejectsImpossibleDates() {
        assertEquals(86401L,organizeEpoch("1970-01-02 00:00:01"))
        assertThrows(DateTimeParseException::class.java) { organizeEpoch("2025-02-29 12:00:00") }
    }

    @Test fun originalMetadataEditsAndFaceAssignmentUseVerifiedApiMethods() = withRepo { repo,log ->
        val time=repo.organizePhoto(photo,OrganizeEdit.Time(86401))
        assertEquals(86401L,time.timeEpochSec)
        repo.organizePhoto(photo,OrganizeEdit.TurnLeft)
        repo.organizePhoto(photo,OrganizeEdit.Mark(91,"张三",12))
        val writes=log.filter { it["verb"]=="POST" }
        assertEquals(listOf("set","set","separate"),writes.map{it["method"]})
        assertEquals("[31]",writes[0]["id"])
        assertEquals("86401",writes[0]["time"])
        assertEquals("counter_clockwise",writes[1]["rotate_action"])
        assertEquals("SYNO.Foto.Browse.Person",writes[2]["api"])
        assertEquals("[91]",writes[2]["face_id"])
        assertEquals("12",writes[2]["target_id"])
        assertEquals("张三",writes[2]["name"])
        val query=log.single { it["method"]=="list_face" }
        assertEquals("31",query["id_item"])
        assertEquals("""["thumbnail"]""",query["additional"])
    }

    @Test fun albumContextsMissingFaceAndReadOnlySharedFoldersNeverWrite() = withRepo { repo,log ->
        for (item in listOf(photo.copy(albumId=42),photo.copy(receivedAlbum=true),photo.copy(space=PhotoSpace.SHARED))) {
            assertTrue(runCatching { repo.organizePhoto(item,OrganizeEdit.TurnLeft) }.isFailure)
        }
        assertTrue(runCatching {repo.organizePhoto(photo,OrganizeEdit.Mark(92,"张三"))}.isFailure)
        assertTrue(log.none{it["verb"]=="POST"})
        assertEquals(1,log.count {it["api"]=="SYNO.FotoTeam.Browse.Folder"})
    }

    private fun withRepo(test:suspend (PhotosRepository,List<Map<String,String?>>)->Unit) = runBlocking {
        val logs=CopyOnWriteArrayList<Map<String,String?>>()
        val server=MockWebServer()
        server.dispatcher=object:Dispatcher() {
            override fun dispatch(request:RecordedRequest):MockResponse {
                val url=if(request.method=="GET") request.requestUrl!! else ("http://fixture/?"+request.body.readUtf8()).toHttpUrl()
                val args=url.queryParameterNames.associateWith {url.queryParameter(it)} + ("verb" to request.method)
                val api=args["api"]
                if(api!="SYNO.API.Auth")logs+=args
                val data=when {
                    api=="SYNO.API.Auth"->"""{"sid":"fixture"}"""
                    api=="SYNO.Foto.Setting.User"->"""{"team_space_permission":"entry"}"""
                    api=="SYNO.FotoTeam.Browse.Folder"->"""{"folder":{"id":13,"additional":{"access_permission":{"view":true,"manage":false}}}}"""
                    args["method"]=="list_face"->"""{"list":[{"face_id":91,"name":"旧名"}]}"""
                    args["method"]=="get"->"""{"list":[{"id":31,"time":86401,"folder_id":13,"type":"photo"}]}"""
                    else->"""{"error_list":[]}"""
                }
                return MockResponse().setBody("""{"success":true,"data":$data}""")
            }
        }
        server.start()
        try{
            val store=object:ProfileRepository {
                override val profileFlow=MutableStateFlow<ServerProfile?>(ServerProfile())
                override fun load()=profileFlow.value
                override fun save(profile:ServerProfile){profileFlow.value=profile}
                override fun clear(){profileFlow.value=null}
            }
            val reg=DsmApiRegistry().apply { loadFromJson("""{"success":true,"data":{
                "SYNO.Foto.Browse.Item":{"path":"entry.cgi","maxVersion":7},"SYNO.Foto.Browse.Person":{"path":"entry.cgi","maxVersion":3},
                "SYNO.Foto.Setting.User":{"path":"entry.cgi","maxVersion":1},"SYNO.FotoTeam.Browse.Item":{"path":"entry.cgi","maxVersion":7},
                "SYNO.FotoTeam.Browse.Folder":{"path":"entry.cgi","maxVersion":2}}}""") }
            val http=OkHttpClient()
            val base={server.url("/").toString().removeSuffix("/")}
            test(PhotosRepository(DsmClient(reg,DsmSessionManager(store,reg,base,{http}),base,{http})),logs)
        }finally{server.shutdown()}
    }
}
