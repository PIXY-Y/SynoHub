package com.synohub.feature.photos

import com.synohub.core.dsm.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import okhttp3.mockwebserver.Dispatcher
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okhttp3.mockwebserver.SocketPolicy
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.IOException

class PhotoBackupPipelineTest {
    @get:Rule val scratch=TemporaryFolder()
    @Test fun defaultRulesRemainCompatibleAndYearMonthUsesFileTimeInThePhonesZone() {
        val old=kotlinx.serialization.json.Json.decodeFromString<BackupOptions>("""{"wifi":false,"auto":true,"subfolder":"old"}""")
        assertFalse(old.newOnly || old.photosOnly || old.charging || old.byMonth)
        assertEquals("/home/Photos/old",old.destinationRoot())
        assertEquals(0L,old.since);assertTrue(old.baselines.isEmpty())
        val zone=java.time.ZoneId.of("Asia/Hong_Kong")
        val mtime=java.time.Instant.parse("2025-12-31T18:00:00Z").toEpochMilli()
        val run=java.time.Instant.parse("2026-04-18T01:00:00Z").toEpochMilli()
        val media=BackupMedia("p.jpg","","image/jpeg",modifiedAt=mtime){byteArrayOf().inputStream()}
        assertEquals("/photo/2026/01",monthRoot("/photo",media,run,zone))
        assertEquals("/photo/2026/04",monthRoot("/photo",media.copy(modifiedAt=null),run,zone))
        assertEquals("/photo/2026/04",monthRoot("/photo",media.copy(modifiedAt=0L),run,zone))
    }
    @Test fun pickedDsmFolderIsExactAndPhotosIndexBoundaryIsSegmentAware() {
        val options=BackupOptions(shared=true,subfolder="old",nasDirectory="/项目归档/家人/2026")
        assertEquals("/项目归档/家人/2026",options.destinationRoot())
        assertFalse(inPhotosSpace(options.destinationRoot()))
        assertTrue(inPhotosSpace("/home/Photos"));assertTrue(inPhotosSpace("/photo/Trips"))
        assertFalse(inPhotosSpace("/photo-album"));assertFalse(inPhotosSpace("/homesake/Photos"))
        assertTrue(isNamedHomePhotos("/homes/someone/Photos/2026"));assertTrue(inPhotosSpace("/homes/someone/Photos"))
        assertFalse(inPhotosSpace("/homes"));assertFalse(inPhotosSpace("/homes/someone/Photos-archive"))
        assertEquals("/photo/old",options.copy(nasDirectory=null).destinationRoot())
        for (p in listOf("/","/video/../photo","not-absolute","/video//Hello","/video/"))
            assertThrows(IllegalArgumentException::class.java){options.copy(nasDirectory=p).destinationRoot()}
    }
    @Test fun contentHashPreventsDuplicateUploadsButNeverOverwritesDifferentContents()=runBlocking {
        val seen=mutableMapOf<Pair<String,String>,String>()
        val history=object:BackupHistory{
            override fun has(scope:String,sha:String)=scope to sha in seen
            override fun record(scope:String,sha:String,path:String){seen[scope to sha]=path}
        }
        val files=mutableMapOf<String,ByteArray>();val attempts=mutableListOf<String>();var offline=false
        val remote=object:BackupRemote{
            override suspend fun create(target:BackupTarget,media:BackupMedia,content:ContentHash,open:()->java.io.InputStream):Boolean{
                attempts+=target.path
                if(offline)throw IOException("disconnected")
                if(target.path in files)return false
                files[target.path]=open().use{it.readBytes()}
                assertEquals(content, files.getValue(target.path).inputStream().use(::hashMedia))
                return true
            }
            override suspend fun existingHash(target:BackupTarget,check:()->Unit)=files.getValue(target.path).inputStream().use{hashMedia(it)}
        }
        suspend fun save(name:String,body:String,account:String="account-a"):Boolean {
            return backupOne(BackupMedia(name,"Camera","image/jpeg"){body.byteInputStream()},backupFolder(false,"Phone"),account,scratch.root,history,remote){}
        }
        assertTrue(save("p.jpg","1234"));assertFalse(save("duplicate.jpg","1234"));assertEquals(1,attempts.size)
        assertTrue(save("p.jpg","1235"));assertEquals(2,files.size);assertArrayEquals("1234".toByteArray(),files.getValue("/home/Photos/Phone/Camera/p.jpg"))
        assertFalse(save("p.jpg","1234","account-b"));assertEquals(3,seen.size)
        offline=true
        try{save("q.jpg","new");fail()}catch(_:IOException){}
        assertEquals(3,seen.size);offline=false;assertTrue(save("q.jpg","new"))
        assertTrue(scratch.root.listFiles().isNullOrEmpty())
        assertEquals("/photo/Trips/2026",backupFolder(true,"Trips/2026"))
        assertThrows(IllegalArgumentException::class.java){backupFolder(false,"../elsewhere")}
        Unit
    }
    @Test fun interruptedBackupReusesTheSameNasIdOnlyForTheSameBytesAndDestination() {
        val target = BackupTarget("/photo/Camera", "demo.jpg")
        val original = "data".byteInputStream().use(::hashMedia)
        val replacement = "Data".byteInputStream().use(::hashMedia)
        val id = backupUploadId(target, original)
        assertEquals(id, java.util.UUID.fromString(id).toString())
        assertEquals(id, backupUploadId(target.copy(), original.copy()))
        assertNotEquals(id, backupUploadId(target, replacement))
        assertNotEquals(id, backupUploadId(target.copy(folder = "/home/Photos"), original))
        assertNotEquals(id, backupUploadId(target.copy(name = "other.jpg"), original))
    }

    @Test fun backupRunAfterDisconnectSendsOnlyBytesBeyondAcknowledgedNasOffset() = runBlocking {
        MockWebServer().use { server ->
            val chunk = 4 * 1024 * 1024
            val bytes = ByteArray(chunk + 137) { ((it * 17) xor (it / 251)).toByte() }
            val stored = java.io.ByteArrayOutputStream()
            val offsets = java.util.concurrent.CopyOnWriteArrayList<Long>()
            val ids = java.util.concurrent.CopyOnWriteArrayList<String>()
            val dropped = java.util.concurrent.atomic.AtomicBoolean()
            val completed = java.util.concurrent.atomic.AtomicBoolean()
            fun response(data: String) = MockResponse().setHeader("Content-Type", "application/json")
                .setBody("""{"code":200,"data":$data}""")
            fun state(value: String = "receiving") =
                response("""{"offset":${stored.size()},"total":${bytes.size},"state":"$value"}""")
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    if (request.requestUrl?.encodedPath != "/webman/3rdparty/SynoHubOpenList/cloud.cgi") {
                        return MockResponse().setBody("""{"success":true,"data":{"sid":"fixture"}}""")
                    }
                    val binary = request.getHeader("Content-Type")?.startsWith("application/octet-stream") == true
                    val fields = Json.parseToJsonElement(if (binary) request.body.readUtf8LineStrict() else request.body.readUtf8()).jsonObject
                    return when (fields.getValue("action").jsonPrimitive.content) {
                        "upload_capabilities" -> response("""{"version":1,"chunk_bytes":$chunk}""")
                        "upload_begin" -> {
                            ids.add(fields.getValue("task").jsonPrimitive.content)
                            state()
                        }
                        "upload_chunk" -> {
                            val at = fields.getValue("offset").jsonPrimitive.long
                            offsets += at
                            if (at != stored.size().toLong()) return MockResponse().setResponseCode(409)
                            if (at > 0 && dropped.compareAndSet(false, true))
                                return MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AFTER_REQUEST)
                            stored.write(request.body.readByteArray())
                            state()
                        }
                        "upload_commit" -> {
                            completed.set(true)
                            state("completed")
                        }
                        else -> MockResponse().setResponseCode(400)
                    }
                }
            }
            server.start()
            val profile = ServerProfile(username = "photo-fixture", lanHost = "demo.invalid")
            val profiles = object : ProfileRepository {
                override val profileFlow = MutableStateFlow<ServerProfile?>(profile)
                override fun load() = profileFlow.value
                override fun save(profile: ServerProfile) { profileFlow.value = profile }
                override fun clear() { profileFlow.value = null }
            }
            val endpoints = DsmApiRegistry().apply { loadFromJson("""{"success":true,"data":{"SYNO.API.Auth":{"path":"entry.cgi","minVersion":1,"maxVersion":3}}}""") }
            val origin = { server.url("/").newBuilder().host("127.0.0.1").build().toString().trimEnd('/') }
            val http = OkHttpClient.Builder().retryOnConnectionFailure(false).build()
            val client = DsmClient(endpoints, DsmSessionManager(profiles, endpoints, origin, { http }), origin, { http })
            val history = object : BackupHistory {
                var path: String? = null
                override fun has(scope: String, sha: String) = path != null
                override fun record(scope: String, sha: String, path: String) { this.path = path }
            }
            val media = BackupMedia("demo.jpg", "", "image/jpeg") { bytes.inputStream() }
            suspend fun scan() = backupOne(media, "/photo/Backup", "fixture", scratch.root, history,
                DsmBackupRemote(client, DsmResumableUploads(client, profile.storageNamespace()))) {}

            val disconnect = runCatching { scan() }.exceptionOrNull()
            assertTrue("expected the injected I/O interruption, got $disconnect", disconnect is IOException)
            assertEquals(chunk, stored.size())
            assertNull(history.path)
            assertTrue(scan())
            assertEquals(2, ids.size)
            assertEquals(ids.first(), ids.last())
            assertEquals(listOf(0L, chunk.toLong(), chunk.toLong()), offsets)
            assertTrue(completed.get())
            assertArrayEquals(bytes, stored.toByteArray())
            assertEquals("/photo/Backup/demo.jpg", history.path)
            assertTrue(scratch.root.listFiles().isNullOrEmpty())
        }
        Unit
    }
    @Test fun sizeIsOnlyAPrefilterAndCleanupRechecksTheActualRetainedBytes()=runBlocking{
        fun photo(id:Long,size:Long)=PhotoItem(id,"same.jpg",size,0,"photo","",0,PhotoSpace.PERSONAL)
        val photos=listOf(photo(1,4),photo(2,4),photo(3,4),photo(4,9),photo(5,4),photo(6,4))
        val checked=mutableListOf<Long>()
        val byId=mapOf(1L to "abcd",2L to "abce",3L to "abcd",5L to "changed")
        val r=exactDuplicates(photos,{p->checked+=p.id;(byId[p.id]?:throw IOException("forbidden")).byteInputStream().use {hashMedia(it)}})
        assertEquals(setOf(1L,2L,3L,5L,6L),checked.toSet());assertEquals(2,r.unreadable)
        assertEquals(listOf(1L,3L),r.groups.single().photos.map{it.id})
        val removed=mutableListOf<Long>()
        verifyDeleteSelection(r.groups,setOf(3L),{r.groups.single().hash},{removed+=it.id})
        assertEquals(listOf(3L),removed)
        try{verifyDeleteSelection(r.groups,setOf(1L,3L),{r.groups.single().hash},{fail()});fail()}catch(_:IllegalStateException){}
        try{verifyDeleteSelection(r.groups,setOf(3L),{ContentHash("changed",4)},{fail()});fail()}catch(_:IllegalStateException){}
    }
    @Test fun qualityChangesRealRequestsAndSharedPreviewsNeverFetchAnOriginal()=runBlocking {
        MockWebServer().use { server->
            server.enqueue(MockResponse().setBody("""{"success":true,"data":{"sid":"fixture"}}"""));server.start()
            val p=object:ProfileRepository{
                override val profileFlow=MutableStateFlow<ServerProfile?>(ServerProfile())
                override fun load()=profileFlow.value
                override fun save(profile:ServerProfile){profileFlow.value=profile}
                override fun clear(){profileFlow.value=null}
            }
            val reg=DsmApiRegistry().apply{loadFromJson("""{"success":true,"data":{"SYNO.Foto.Thumbnail":{"path":"entry.cgi","minVersion":1,"maxVersion":2},"SYNO.Foto.Download":{"path":"entry.cgi","minVersion":1,"maxVersion":2},"SYNO.FileStation.Upload":{"path":"entry.cgi","minVersion":2,"maxVersion":3},"SYNO.FileStation.Download":{"path":"entry.cgi","minVersion":1,"maxVersion":2}}}""")}
            val endpoint={server.url("/").toString().trimEnd('/')};val http=OkHttpClient()
            val ses=DsmSessionManager(p,reg,endpoint,{http});ses.refreshSession();server.takeRequest()
            val client=DsmClient(reg,ses,endpoint,{http});val repo=PhotosRepository(client)
            val image=PhotoItem(9,"p.jpg",3,0,"photo","",0,PhotoSpace.PERSONAL)
            fun m(q:PhotoPreviewQuality,item:PhotoItem=image)=repo.viewerModel(item,endpoint(),q).let {
                if (it is com.synohub.core.player.PhotoThumbnailModel) it.serverThumbnail.orEmpty() else it.toString()
            }
            assertTrue(m(PhotoPreviewQuality.DATA_SAVER).contains("size=sm"));assertTrue(m(PhotoPreviewQuality.HIGH).contains("size=xl"))
            assertTrue(m(PhotoPreviewQuality.ORIGINAL).contains("SYNO.Foto.Download"))
            assertFalse(m(PhotoPreviewQuality.ORIGINAL,image.copy(receivedAlbum=true)).contains("Download"))
            assertFalse(m(PhotoPreviewQuality.ORIGINAL,image.copy(allowDownload=false)).contains("Download"))
            val remote=DsmBackupRemote(client)
            server.enqueue(MockResponse().setBody("""{"success":false,"error":{"code":1805}}"""))
            val media=BackupMedia("test.jpg","","image/jpeg"){"abc".byteInputStream()}
            val content=media.open().use(::hashMedia)
            assertFalse(remote.create(BackupTarget("/photo","test.jpg"),media,content,media.open))
            val req=server.takeRequest();val multipart=req.body.readUtf8()
            assertTrue(multipart.contains("create_parents"));assertFalse(multipart.contains("name=\"overwrite\""))
            val picked=BackupOptions(nasDirectory="/Family/手机归档").destinationRoot()
            server.enqueue(MockResponse().setBody("""{"success":true,"data":{}}"""))
            assertTrue(remote.create(BackupTarget(picked,"test.jpg"),media,content,media.open))
            val upload=server.takeRequest()
            assertEquals("SYNO.FileStation.Upload",upload.requestUrl!!.queryParameter("api"))
            val wire=upload.body.readUtf8()
            assertTrue(wire.contains("\r\n\r\n/Family/手机归档\r\n"));assertFalse(wire.contains("/photo/"))
            server.enqueue(MockResponse().setHeader("Content-Type","image/jpeg").setBody("abc"))
            assertEquals(ContentHash("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",3),repo.originalHash(image))
            val get=server.takeRequest().requestUrl!!;assertEquals("SYNO.Foto.Download",get.queryParameter("api"));assertEquals("[9]",get.queryParameter("unit_id"))
            server.enqueue(MockResponse().setHeader("Content-Type","application/json").setBody("""{"success":false}"""))
            try{repo.originalHash(image);fail()}catch(_:IOException){}
        }
    }
}
