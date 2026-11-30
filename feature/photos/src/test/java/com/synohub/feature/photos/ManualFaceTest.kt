package com.synohub.feature.photos

import com.synohub.core.dsm.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.TimeUnit

class ManualFaceTest {
    private fun syntheticJpeg():ByteArray = checkNotNull(javaClass.getResourceAsStream("/manual-face-green.jpg")).use { it.readBytes() }

    @Test fun offlinePixelsContainOnlyTheSelectedHalfAndHonorThe256PixelLimit() {
        val source=IntArray(800*400) { pos ->
            val x=pos%800; val y=pos/800
            if(x<400) -1 else (x/16+y/16) % 2
        }
        val p=facePixels(800,400,FaceBox(.5f,0f,1f,1f))
        assertEquals(FacePixels(400,0,800,400,256),p)
        val cropped=IntArray(p.size*p.size) { i ->
            val x=p.x0+(i%p.size)*(p.x1-p.x0)/p.size
            val y=p.y0+(i/p.size)*(p.y1-p.y0)/p.size
            source[y*800+x]
        }
        assertEquals(setOf(0,1),cropped.toSet())
        assertEquals(source[400],cropped.first())
        val jpg=syntheticJpeg()
        assertEquals(0xff,jpg[0].toInt() and 255);assertEquals(0xd8,jpg[1].toInt() and 255)
    }
    @Test fun mapsReverseDragAndRejectsLetterboxInLandscapeAndPortrait() {
        val land=faceImageRect(1200,600,300f,300f)
        assertEquals(FaceImageRect(0f,75f,300f,150f),land)
        assertNull(faceFromDrag(land,60f,40f,108f,90f,36f))
        assertNull(faceFromDrag(land,60f,120f,63f,125f,36f))
        val b=faceFromDrag(land,150f,150f,90f,90f,36f)!!
        assertEquals(.3f,b.x0,.001f); assertEquals(.1f,b.y0,.001f)
        assertEquals(.5f,b.x1,.001f); assertEquals(.5f,b.y1,.001f)
        val upright=faceImageRect(600,1200,300f,300f)
        val p=faceFromDrag(upright,90f,30f,150f,90f,36f)!!
        assertEquals(.1f,p.x0,.001f); assertEquals(.1f,p.y0,.001f)
        assertEquals(.5f,p.x1,.001f); assertEquals(.3f,p.y1,.001f)
        val capped=faceFromDrag(land,0f,75f,299f,224f,36f)!!
        assertEquals(.6f,capped.y1,.001f)
    }

    @Test fun exactBoxAndNewNameOrExistingIdThenRetryOnlyTheCroppedFaceUpload() = runBlocking {
        val server=MockWebServer()
        server.start()
        try {
            val store=object:ProfileRepository {
                override val profileFlow=MutableStateFlow<ServerProfile?>(ServerProfile())
                override fun load()=profileFlow.value
                override fun save(profile:ServerProfile){profileFlow.value=profile}
                override fun clear(){profileFlow.value=null}
            }
            val reg=DsmApiRegistry().apply {loadFromJson("""{"success":true,"data":{
                "SYNO.Foto.Browse.Person":{"path":"entry.cgi","minVersion":1,"maxVersion":3},
                "SYNO.Foto.Upload.Face":{"path":"entry.cgi","minVersion":1,"maxVersion":1}}}""")}
            val http=OkHttpClient();val base={server.url("/").toString().removeSuffix("/")}
            val repo=PhotosRepository(DsmClient(reg,DsmSessionManager(store,reg,base,{http}),base,{http}))
            val item=PhotoItem(31,"synthetic.jpg",50,100,"photo","",0,PhotoSpace.PERSONAL)
            fun enqueue(data:String){server.enqueue(MockResponse().setBody("""{"success":true,"data":$data}"""))}
            enqueue("""{"sid":"fixture"}""")
            val box=FaceBox(.25f,.25f,.5f,.75f)
            for (target in listOf(null,12L)) {
                enqueue("""{"list":[{"face_id":702,"face_id_temp":"31-0"}]}""")
                val id=repo.createFace(item,box,"fixture",target,"31-0")
                assertEquals(702L,id)
                if(target==null)server.takeRequest(2,TimeUnit.SECONDS)
                val recorded=server.takeRequest(2,TimeUnit.SECONDS)!!
                val args=("http://fixture/?"+recorded.body.readUtf8()).toHttpUrl()
                assertEquals("SYNO.Foto.Browse.Person",args.queryParameter("api"))
                assertEquals("3",args.queryParameter("version"));assertEquals("add_face",args.queryParameter("method"))
                assertEquals("31",args.queryParameter("id_item"))
                val face=Json.parseToJsonElement(args.queryParameter("face")!!).jsonArray.single().jsonObject
                assertEquals(box.json(),face["face_bounding_box"])
                assertEquals("31-0",face.str("face_id_temp"))
                if(target==null){assertEquals("fixture",face.str("name"));assertFalse(face.containsKey("person_id"))}
                else {assertEquals(12L,face.longVal("person_id"));assertFalse(face.containsKey("name"))}
            }
            val fixture=syntheticJpeg()
            server.enqueue(MockResponse().setBody("""{"success":false,"error":{"code":117}}"""))
            assertTrue(runCatching{repo.uploadFace(item,702,fixture)}.isFailure)
            enqueue("{}")
            repo.uploadFace(item,702,fixture)
            repeat(2) {
                val upload=server.takeRequest(2,TimeUnit.SECONDS)!!
                assertTrue(upload.getHeader("Content-Type")!!.startsWith("multipart/form-data"))
                val raw=upload.body.readByteArray().toString(Charsets.ISO_8859_1)
                val body=raw
                assertTrue(body.contains("SYNO.Foto.Upload.Face"))
                assertTrue(body.contains("name=\"face_id\"") && body.contains("702"))
                assertTrue(body.contains("name=\"file\"; filename=\"face.jpg\""))
                assertTrue(body.contains("image/jpeg") && raw.contains(fixture.toString(Charsets.ISO_8859_1)))
                assertFalse(body.contains("add_face"))
            }
            enqueue("""{"list":[{"face_id":703,"face_id_temp":"different"}]}""")
            assertTrue(runCatching {repo.createFace(item,box,"fixture",null,"31-0")}.isFailure)
            server.takeRequest(2,TimeUnit.SECONDS)
            assertTrue(runCatching {repo.createFace(item.copy(receivedAlbum=true),box,"fixture",null,"31-0")}.isFailure)
            assertNull(server.takeRequest(100,TimeUnit.MILLISECONDS))
        }finally{server.shutdown()}
    }
}
