package com.synohub.feature.downloads

import com.synohub.core.dsm.*
import java.util.Base64
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.*
import org.junit.Test

class BtPackageTest {
    private val uuid = "6402082d-6386-46c6-8a60-001122334455"
    private val magnet = "magnet:?xt=urn:btih:0123456789012345678901234567890123456789&dn=demo"

    private fun fixture(server: MockWebServer): BtPackageRepository {
        val profiles = object : ProfileRepository {
            override val profileFlow = MutableStateFlow<ServerProfile?>(ServerProfile())
            override fun load() = profileFlow.value
            override fun save(profile: ServerProfile) { profileFlow.value = profile }
            override fun clear() { profileFlow.value = null }
        }
        val registry = DsmApiRegistry().apply { loadFromJson("""{"success":true,"data":{
          "SYNO.FileStation.Download":{"path":"entry.cgi","minVersion":1,"maxVersion":2},
          "SYNO.FileStation.List":{"path":"entry.cgi","minVersion":1,"maxVersion":2},
          "SYNO.FileStation.Upload":{"path":"entry.cgi","minVersion":1,"maxVersion":2},
          "SYNO.FileStation.Rename":{"path":"entry.cgi","minVersion":1,"maxVersion":2}
        }}""") }
        val base = { server.url("/").toString().trimEnd('/') }; val http = OkHttpClient()
        return BtPackageRepository(DsmClient(registry, DsmSessionManager(profiles, registry, base, { http }), base, { http }))
    }
    private fun MockWebServer.body(data: String) = enqueue(MockResponse().setBody(data))
    private fun MockWebServer.ok() = body("""{"success":true,"data":{}}""")
    private fun MockWebServer.login() = body("""{"success":true,"data":{"sid":"fixture"}}""")
    private fun MockWebServer.form() = ("http://localhost/?" + takeRequest().body.readUtf8()).toHttpUrl()

    @Test fun onlyUploadTorrentMetadataAndQueueAfterRename() = runBlocking {
        MockWebServer().use { server ->
            val repo = fixture(server)
            server.login(); repeat(4) { server.ok() }
            val data = "d4:infod4:name7:exampleee".toByteArray()
            val id = repo.addTorrent("example.torrent", -1, "$BT_DOWNLOADS/examples") { data.inputStream() }
            server.takeRequest()
            val meta = server.takeRequest().body.readUtf8()
            assertTrue(meta.contains("filename=\".$id.torrent.part\"")); assertTrue(meta.contains(String(data)))
            assertTrue(meta.contains("/SynoHub/BT/metadata"))
            assertEquals("$id.torrent",server.form().queryParameter("name"))
            val queue = server.takeRequest().body.readUtf8()
            assertTrue(queue.contains("filename=\".$id.json.part\"")); assertTrue(queue.contains("/SynoHub/BT/inbox"))
            assertTrue(queue.contains("\"torrentFile\":\"$id.torrent\"")); assertTrue(queue.contains("\"directory\":\"examples\""))
            assertFalse(queue.contains(String(data))); assertEquals("$id.json", server.form().queryParameter("name"))
        }
    }
    @Test fun sendsRealMagnetAndControlRequestButOnlyReceiptSignalsAcceptance() = runBlocking {
        MockWebServer().use { server ->
            val repo = fixture(server); server.login(); repeat(2) { server.ok() }
            val id = repo.addMagnet(magnet, BT_DOWNLOADS)
            server.takeRequest(); val queue = server.takeRequest().body.readUtf8()
            assertTrue(queue.contains(magnet)); assertTrue(queue.contains("\"action\":\"add\"")); server.takeRequest()
            for (action in listOf("pause","resume")) {
                repeat(2) { server.ok() }
                val req = repo.control(id,action)
                assertNotEquals(req,id); val cmd = server.takeRequest().body.readUtf8()
                assertTrue(cmd.contains("\"action\":\"$action\"")); assertTrue(cmd.contains("\"taskId\":\"$id\"")); server.takeRequest()
            }
            server.body("""{"version":1,"id":"$id","state":"accepted"}""")
            assertTrue(repo.awaitReceipt(id).isNotBlank())
            assertEquals("/SynoHub/BT/status/$id.json",server.takeRequest().requestUrl!!.queryParameter("path"))
            server.body("""{"version":1,"id":"$id","state":"failed","error":"worker fixture error"}""")
            assertEquals("worker fixture error", runCatching{repo.awaitReceipt(id)}.exceptionOrNull()?.message)
        }
    }
    @Test fun legacyHeartbeatRoutesCommandsToTheOldQueueOnly(): Unit = runBlocking {
        MockWebServer().use { server ->
            val repo=fixture(server);server.login()
            server.enqueue(MockResponse().setResponseCode(404))
            server.body("""{"version":1,"state":"ready","updatedAt":${System.currentTimeMillis()/1000},"removeTask":true}""")
            assertEquals(LEGACY_BT_CONTROL,repo.worker().controlRoot)
            assertEquals("$LEGACY_BT_CONTROL/downloads",btPickerRoot("$LEGACY_BT_CONTROL/downloads/sub"))
            assertEquals(BT_DOWNLOADS,btPickerRoot("/SynoHubBT/fake"))
            server.takeRequest()
            assertEquals("$BT_CONTROL/status/worker.json",server.takeRequest().requestUrl!!.queryParameter("path"))
            assertEquals("$LEGACY_BT_CONTROL/status/worker.json",server.takeRequest().requestUrl!!.queryParameter("path"))
            repeat(2){server.ok()}
            repo.addMagnet(magnet,"$LEGACY_BT_CONTROL/downloads")
            assertTrue(server.takeRequest().body.readUtf8().contains("$LEGACY_BT_CONTROL/inbox"));server.takeRequest()
        }
    }
    @Test fun workerHeartbeatAndQueueUseActualRatesAndProgress() = runBlocking {
        MockWebServer().use { server ->
            val repo=fixture(server); server.login()
            server.body("""{"version":1,"state":"ready","updatedAt":${System.currentTimeMillis()/1000},"engine":"libtorrent fixture"}""")
            assertEquals(BtWorker("libtorrent fixture",false,false),repo.worker())
            server.takeRequest();assertEquals("/SynoHub/BT/status/worker.json",server.takeRequest().requestUrl!!.queryParameter("path"))
            server.body("""{"version":1,"tasks":[{"id":"$uuid","name":"example","state":"downloading","bytes":50,"total":200,"downloadRate":512,"uploadRate":21,"path":"/SynoHub/BT/downloads/$uuid"}]}""")
            val task=repo.tasks().single();assertEquals(.25f,task.progress!!,0f); assertEquals(512L,task.downRate);assertEquals(21L,task.upRate);assertTrue(task.path.endsWith(uuid))
            val center=OperationTaskCenter()
            publishBtSnapshot(center,"fixture",task.copy(total=null,state="metadata"))
            assertNull(center.tasks.value.single().progress);assertEquals(TransferStatus.RUNNING,center.tasks.value.single().status)
            publishBtSnapshot(center,"fixture",task.copy(state="paused"));assertEquals(TransferStatus.PAUSED,center.tasks.value.single().status)
            server.body("""{"version":1,"state":"ready","updatedAt":1,"engine":"stale"}""")
            server.enqueue(MockResponse().setResponseCode(404)); assertTrue(runCatching{repo.worker()}.isFailure)
        }
    }
    @Test fun missingDefaultRequestsReselectionWithoutPostingToAnotherFolder() = runBlocking {
        MockWebServer().use { server ->
            val repo=fixture(server);server.login()
            server.body("""{"success":true,"data":{"files":[]}}""")
            assertTrue(runCatching { repo.addMagnet(magnet,"/video/removed",true) }.exceptionOrNull() is BtDestinationUnavailable)
            server.body("""{"success":false,"error":{"code":408}}""")
            assertTrue(runCatching { repo.addMagnet(magnet,"/video/removed",true) }.exceptionOrNull() is BtDestinationUnavailable)
            assertEquals(3,server.requestCount) // login and two getinfo calls only
        }
    }

    @Test fun resolveHomeFromFileStationAndRejectExplicitlyReadOnly() = runBlocking {
        MockWebServer().use { server ->
            val repo = fixture(server); server.login()
            val folder = "/home/我的 BT"
            fun info(write:Boolean) = """{"success":true,"data":{"files":[{"path":"$folder","isdir":true,"additional":{"real_path":"/volume3/homes/test/我的 BT","perm":{"acl":{"write":$write,"append":true}}}}]}}"""
            server.body(info(true)); repeat(2) { server.ok() }
            repo.addMagnet(magnet,folder,allShares=true)
            server.takeRequest()
            val query=server.takeRequest().requestUrl!!
            assertEquals("getinfo",query.queryParameter("method"));assertEquals("""["$folder"]""",query.queryParameter("path"))
            assertEquals("""["real_path","perm"]""", query.queryParameter("additional"))
            val cmd=server.takeRequest().body.readUtf8()
            assertTrue(cmd.contains(""""destination":"$folder""""));assertTrue(cmd.contains(""""destinationReal":"/volume3/homes/test/我的 BT""""))
            assertFalse(cmd.contains("\"directory\""));server.takeRequest()
            server.body(info(false))
            assertTrue(runCatching { repo.addMagnet(magnet,folder,true) }.isFailure)
            server.takeRequest()
            assertTrue(runCatching { repo.addMagnet(magnet,"/home/../other",true) }.isFailure)
            assertEquals(5,server.requestCount)
        }
    }
    @Test fun removeFileChoiceIsBooleanAndQueuePrunesOnlyThisAccountsTask() = runBlocking {
        MockWebServer().use { server ->
            val repo=fixture(server);server.login()
            server.body("""{"version":1,"state":"ready","updatedAt":${System.currentTimeMillis()/1000},"removeTask":true,"shareDestinations":true}""")
            assertEquals(BtWorker("SynoHub BT",true,true),repo.worker());server.takeRequest();server.takeRequest()
            for(files in listOf(false,true)) {
                repeat(2){server.ok()}
                val request=repo.remove(uuid,files);assertNotEquals(uuid,request)
                val body=server.takeRequest().body.readUtf8()
                assertTrue(body.contains("\"action\":\"remove\""));assertTrue(body.contains("\"taskId\":\"$uuid\""));assertTrue(body.contains("\"deleteFiles\":$files"))
                server.takeRequest()
            }
            val task=BtTask(uuid,"Fixture","downloading",0,100,0,0,"","")
            val center=OperationTaskCenter()
            publishBtSnapshot(center,"a",task);publishBtSnapshot(center,"a:b",task)
            center.pruneRemoteQueue("synohubbt:a",emptySet())
            assertEquals("synohubbt:a:b:$uuid",center.tasks.value.single().id)
        }
    }
    @Test fun onlyMissingReceiptRetriesNotHttpOrFileStationPermissionErrors() = runBlocking {
        MockWebServer().use { server ->
            val repo=fixture(server);server.login()
            server.enqueue(MockResponse().setResponseCode(404))
            server.body("""{"success":false,"error":{"code":408}}""")
            server.body("""{"version":1,"id":"$uuid","state":"accepted"}""")
            assertTrue(repo.awaitReceipt(uuid).isNotBlank());assertEquals(4,server.requestCount)
            server.enqueue(MockResponse().setResponseCode(403))
            assertEquals(403,(runCatching { repo.awaitReceipt(uuid) }.exceptionOrNull() as DsmDownloadHttpException).status)
            server.body("""{"success":false,"error":{"code":407}}""")
            assertEquals(407,(runCatching { repo.awaitReceipt(uuid) }.exceptionOrNull() as DsmException).code)
            assertEquals(6,server.requestCount)
        }
    }
    @Test fun newTaskAlreadyInQueueConfirmsWithoutReceiptButNeverMasksExplicitFailure() = runBlocking {
        MockWebServer().use { server ->
            val repo=fixture(server);server.login()
            server.enqueue(MockResponse().setResponseCode(404))
            server.body("""{"version":1,"tasks":[{"id":"$uuid","state":"queued"}]}""")
            assertEquals(bi("已在 NAS 任务列表中确认添加。","Confirmed in the NAS task list."),repo.awaitReceipt(uuid,addedTask=true))
            server.takeRequest();server.takeRequest();assertEquals("/SynoHub/BT/status/tasks.json",server.takeRequest().requestUrl!!.queryParameter("path"))
            server.body("""{"version":1,"id":"$uuid","state":"failed","error":"fixture rejection"}""")
            assertEquals("fixture rejection",runCatching { repo.awaitReceipt(uuid,addedTask=true) }.exceptionOrNull()?.message)
            assertEquals(4,server.requestCount)
        }
    }
    @Test fun invalidInputsNeverSubmit() = runBlocking {
        MockWebServer().use { server ->
            val repo=fixture(server)
            assertFalse(validMagnet("magnet:?xt=urn:nonsense"));assertFalse(validMagnet("https://example.invalid"))
            assertTrue(runCatching{repo.addMagnet(magnet,"/home")}.isFailure)
            assertTrue(runCatching{repo.addMagnet(magnet,"$BT_DOWNLOADS/../secret")}.isFailure)
            assertTrue(runCatching{repo.addTorrent("payload.zip",2,BT_DOWNLOADS){error("should not open")}}.isFailure)
            assertTrue(runCatching{repo.addTorrent("huge.torrent",-1,BT_DOWNLOADS){ByteArray(MAX_TORRENT_BYTES+1).inputStream()}}.isFailure)
            assertTrue(runCatching{repo.control(uuid,"delete")}.isFailure)
            assertEquals(0,server.requestCount)
        }
    }
    private fun loopbackFixture(server: MockWebServer): BtPackageRepository {
        val profiles = object : ProfileRepository {
            override val profileFlow = MutableStateFlow<ServerProfile?>(ServerProfile())
            override fun load() = profileFlow.value
            override fun save(profile: ServerProfile) { profileFlow.value = profile }
            override fun clear() { profileFlow.value = null }
        }
        val registry = DsmApiRegistry().apply { loadFromJson("""{"success":true,"data":{
          "SYNO.FileStation.Download":{"path":"entry.cgi","minVersion":1,"maxVersion":2},
          "SYNO.FileStation.List":{"path":"entry.cgi","minVersion":1,"maxVersion":2},
          "SYNO.FileStation.Upload":{"path":"entry.cgi","minVersion":1,"maxVersion":2},
          "SYNO.FileStation.Rename":{"path":"entry.cgi","minVersion":1,"maxVersion":2}
        }}""") }
        val base = { server.url("/").newBuilder().host("127.0.0.1").build().toString().trimEnd('/') }
        val http = OkHttpClient()
        return BtPackageRepository(DsmClient(registry, DsmSessionManager(profiles, registry, base, { http }), base, { http }))
    }

    private fun MockWebServer.cgi(data: String) =
        enqueue(MockResponse().addHeader("Content-Type", "application/json").setBody(data))

    @Test fun cgiControlHandlesStatusAddControlRemoveAndSidRefreshWithoutFileQueue() = runBlocking {
        MockWebServer().use { server ->
            val repo = loopbackFixture(server)
            server.login()
            server.cgi("""{"code":401,"message":"expired"}""")
            server.body("""{"success":true,"data":{"sid":"fresh-sid"}}""")
            server.cgi("""{"code":200,"data":{"version":1,"state":"ready","engine":"libtorrent 2.0.11","removeTask":true,"shareDestinations":true,"cgiControl":true,"tasks":[{"id":"$uuid","name":"demo","state":"downloading","bytes":10,"total":100,"downloadRate":128,"uploadRate":0,"path":"/DownloadsA","error":""}]}}""")
            val worker = repo.worker()
            assertTrue(worker.cgiControl)
            assertTrue(worker.shareDestinations)
            val tasks = repo.tasks()
            assertEquals(1, tasks.size)
            assertEquals("demo", tasks.single().name)

            server.takeRequest() // initial login
            val cgiReq1 = server.takeRequest()
            assertEquals("/webman/3rdparty/SynoHubBT/bt.cgi", cgiReq1.path)
            assertEquals("1", cgiReq1.getHeader("X-SynoHub-BT"))
            server.takeRequest() // refreshed login
            val cgiReq2 = server.takeRequest()
            assertTrue(cgiReq2.body.readUtf8().contains(""""sid":"fresh-sid""""))

            // Add magnet via CGI + instant receipt (no 15s polling)
            server.body("""{"success":true,"data":{"files":[{"path":"/DownloadsA","isdir":true,"additional":{"real_path":"/volume1/DownloadsA","perm":{"acl":{"write":true,"append":true}}}}]}}""")
            server.cgi("""{"code":200,"data":{"version":1,"id":"$uuid","state":"accepted"}}""")
            val addId = repo.addMagnet(magnet, "/DownloadsA", allShares = true)
            assertTrue(repo.awaitReceipt(addId, addedTask = true, requireAck = true).isNotBlank())
            server.takeRequest() // getinfo
            val addBody = server.takeRequest().body.readUtf8()
            assertTrue(addBody.contains(""""action":"add"""") && addBody.contains(""""destination":"/DownloadsA""""))

            // Add torrent via CGI sends base64 payload
            val torrentData = "d4:infod4:name4:demoee".toByteArray()
            server.body("""{"success":true,"data":{"files":[{"path":"/DownloadsA","isdir":true,"additional":{"real_path":"/volume1/DownloadsA","perm":{"acl":{"write":true,"append":true}}}}]}}""")
            server.cgi("""{"code":200,"data":{"version":1,"id":"$uuid","state":"accepted"}}""")
            val torId = repo.addTorrent("demo.torrent", -1, "/DownloadsA", allShares = true) { torrentData.inputStream() }
            assertTrue(repo.awaitReceipt(torId, addedTask = true, requireAck = true).isNotBlank())
            server.takeRequest() // getinfo
            val torBody = server.takeRequest().body.readUtf8()
            assertTrue(torBody.contains(Base64.getEncoder().encodeToString(torrentData)))

            // Pause & remove via CGI
            server.cgi("""{"code":200,"data":{"version":1,"id":"$uuid","state":"accepted"}}""")
            val pId = repo.control(uuid, "pause")
            assertTrue(repo.awaitReceipt(pId, requireAck = true).isNotBlank())
            server.cgi("""{"code":200,"data":{"version":1,"id":"$uuid","state":"accepted","retainedPath":"/DownloadsA/part"}}""")
            val rId = repo.remove(uuid, false)
            assertTrue(repo.awaitReceipt(rId, requireAck = true).contains("/DownloadsA/part"))
        }
    }

    @Test fun fallsBackToLegacyQueueWhenCgiEndpointMissing() = runBlocking {
        MockWebServer().use { server ->
            val repo = loopbackFixture(server)
            server.login()
            server.enqueue(MockResponse().setResponseCode(404))
            server.body("""{"version":1,"state":"ready","updatedAt":${System.currentTimeMillis()/1000},"removeTask":true,"shareDestinations":true}""")
            val worker = repo.worker()
            assertFalse(worker.cgiControl)
            assertEquals(BT_CONTROL, worker.controlRoot)
        }
    }

    @Test fun startFailedInventoryReportsPackageFailureInsteadOfHeartbeatExpired() = runBlocking {
        MockWebServer().use { server ->
            val repo = fixture(server)
            server.login()
            server.body("""{"version":1,"state":"ready","updatedAt":1,"engine":"stale"}""")
            server.enqueue(MockResponse().setResponseCode(404))
            val vm = DownloadsViewModel(repo, OperationTaskCenter(), "fixture") { "start_failed" }
            val job = launch { vm.observeWhileVisible() }
            val ui = withTimeout(5_000L) { vm.uiState.first { !it.checking } }
            job.cancelAndJoin()
            assertNull(ui.worker)
            assertTrue(ui.error.orEmpty().contains("start_failed"))
            assertEquals(0, server.requestCount)
        }
    }
}
