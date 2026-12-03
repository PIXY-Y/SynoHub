package com.synohub.feature.photos

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import com.synohub.core.dsm.*
import kotlinx.coroutines.flow.MutableStateFlow
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.*
import org.junit.Test

class PhotoMapPagingTest {
    private fun page(vararg rows: String) = Json.parseToJsonElement("""{"list":[${rows.joinToString(",")}]}""").jsonObject
    private fun row(id:Int, gps:String="null") = """{"id":$id,"additional":{"gps":$gps}}"""

    @Test fun olderGpsAppearsWithoutPressingLoadMoreAndShortPagesAdvanceByRowsNotMatches() = runBlocking {
        for (space in PhotoSpace.entries) {
            val offsets = mutableListOf<Int>()
            val received = mutableListOf<GeoPhoto>()
            val counts = mutableListOf<Int>()
            val located=row(151,"""{"latitude":"-10.25","longitude":179.97}""")
            loadPhotoMapPages(space, { offset, _ ->
                offsets += offset
                when (offset) {
                    0 -> page(*(1..150).map { row(it) }.toTypedArray())
                    150 -> page(located, row(152))
                    152 -> page(located, row(153,"""{"latitude":2,"longitude":-170}"""))
                    154 -> page()
                    else -> error("unexpected offset")
                }
            }) { list, count -> received += list; counts += count }
            assertEquals(listOf(0,150,152,154),offsets)
            assertEquals(listOf(150,152,154),counts)
            assertEquals(listOf(151L,153L),received.map { it.item.id })
            assertTrue(received.all { it.item.space == space })
            assertEquals(-10.25,received.first().latitude,0.0)
        }
    }

    @Test fun brokenOrCancelledPageIsNeverReportedAsFinished() {
        assertThrows(IllegalStateException::class.java) {
            runBlocking { loadPhotoMapPages(PhotoSpace.PERSONAL, { _,_-> Json.parseToJsonElement("{}").jsonObject }) { _,_-> } }
        }
        assertThrows(CancellationException::class.java) {
            runBlocking { loadPhotoMapPages(PhotoSpace.SHARED, { _,_->throw CancellationException("screen left") }) { _,_-> } }
        }
    }

    @Test fun mapReadsGpsMetadataFromTheSelectedLibraryNotThumbnailsOrOtherSpace() = runBlocking {
        MockWebServer().use { server ->
            server.start()
            fun reply(data:String) = server.enqueue(MockResponse().setBody("""{"success":true,"data":$data}"""))
            val reg=DsmApiRegistry().apply { loadFromJson("""{"success":true,"data":{
                "SYNO.Foto.Browse.Item":{"path":"entry.cgi","minVersion":1,"maxVersion":7},
                "SYNO.FotoTeam.Browse.Item":{"path":"entry.cgi","minVersion":1,"maxVersion":7}}}""") }
            val profile=object:ProfileRepository{
                override val profileFlow=MutableStateFlow<ServerProfile?>(ServerProfile())
                override fun load()=profileFlow.value
                override fun save(profile:ServerProfile){ profileFlow.value=profile }
                override fun clear(){ profileFlow.value=null }
            }
            val base={server.url("/").toString().trimEnd('/')};val http=OkHttpClient()
            val session=DsmSessionManager(profile,reg,base,{http})
            val repo=PhotosRepository(DsmClient(reg,session,base,{http}))
            reply("""{"sid":"fixture"}""");session.refreshSession();server.takeRequest()
            for(space in PhotoSpace.entries){
                reply(page(row(1),row(2,"""{"latitude":1,"longitude":2}""")).toString())
                reply("""{"list":[]}""")
                val found=mutableListOf<GeoPhoto>()
                repo.loadMapPhotos(space){points,_->found+=points}
                assertEquals(space,found.single().item.space)
                for(offset in listOf("0","2")){
                    val req=server.takeRequest().requestUrl!!
                    assertEquals("${space.apiPrefix}.Browse.Item",req.queryParameter("api"))
                    assertEquals("list",req.queryParameter("method"))
                    assertEquals(offset,req.queryParameter("offset"))
                    assertTrue(req.queryParameter("additional")!!.contains("\"gps\""))
                }
            }
        }
    }
}
