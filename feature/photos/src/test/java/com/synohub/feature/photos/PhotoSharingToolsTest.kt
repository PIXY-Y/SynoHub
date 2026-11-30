package com.synohub.feature.photos

import com.synohub.core.dsm.*
import com.synohub.core.network.EasyTierConfig
import com.synohub.core.network.NetworkConfig
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.*
import org.junit.Test

class PhotoSharingToolsTest {
    private suspend fun repo(server: MockWebServer, network: () -> NetworkConfig = { NetworkConfig() }): PhotosRepository {
        val store = object : ProfileRepository {
            override val profileFlow = MutableStateFlow<ServerProfile?>(ServerProfile())
            override fun load() = profileFlow.value
            override fun save(profile: ServerProfile) { profileFlow.value = profile }
            override fun clear() { profileFlow.value = null }
        }
        val registry = DsmApiRegistry().apply {
            loadFromJson("""{"success":true,"data":{
                "SYNO.Foto.Browse.Album":{"path":"entry.cgi","minVersion":1,"maxVersion":5},
                "SYNO.Foto.Sharing.Misc":{"path":"entry.cgi","minVersion":1,"maxVersion":2},
                "SYNO.Foto.Sharing.Passphrase":{"path":"entry.cgi","minVersion":1,"maxVersion":1},
                "SYNO.Foto.UserInfo":{"path":"entry.cgi","minVersion":1,"maxVersion":1},
                "SYNO.Foto.Setting.User":{"path":"entry.cgi","minVersion":1,"maxVersion":1},
                "SYNO.FotoTeam.Browse.Folder":{"path":"entry.cgi","minVersion":1,"maxVersion":2},
                "SYNO.FotoTeam.Sharing.FolderPermission":{"path":"entry.cgi","minVersion":1,"maxVersion":1},
                "SYNO.Foto.PhotoRequest":{"path":"entry.cgi","minVersion":1,"maxVersion":1}
            }}""")
        }
        server.enqueue(MockResponse().setBody("""{"success":true,"data":{"sid":"fixture"}}"""))
        val base = { server.url("/").toString().trimEnd('/') }
        val http = OkHttpClient()
        val session = DsmSessionManager(store, registry, base, { http })
        session.refreshSession()
        server.takeRequest()
        return PhotosRepository(DsmClient(registry, session, base, { http }), network)
    }
    private fun MockWebServer.ok(data: String = "{}") { enqueue(MockResponse().setBody("""{"success":true,"data":$data}""")) }
    private fun MockWebServer.form() = ("http://localhost/?" + takeRequest().body.readUtf8()).toHttpUrl()
    private val privateAlbum = SharedAlbumInfo(8, "fixture", "normal", false, "private", "", "", "owner", emptyList())
    private val person = Invitee(12, "user", "user", "view")

    @Test fun teamFolderEditorRequiresGlobalAdminOrManagementOrFolderManage() = runBlocking {
        MockWebServer().use { server ->
            val repo = repo(server)
            server.ok("""{"is_admin":true}""")
            assertTrue(repo.canManageTeamFolders())
            assertEquals("GET", server.takeRequest().method)
            server.ok("""{"is_admin":false}"""); server.ok("""{"team_space_permission":"management"}""")
            assertTrue(repo.canManageTeamFolders())
            server.takeRequest(); server.takeRequest()
            server.ok("""{"is_admin":false}"""); server.ok("""{"team_space_permission":"entry"}""")
            assertFalse(repo.canManageTeamFolders())
            server.takeRequest(); server.takeRequest()
            server.ok("""{"folder":{"id":19,"name":"fixture","additional":{"access_permission":{"manage":false,"upload":true}}}}""")
            val viewer = repo.teamFolderPolicy(19, false)
            assertFalse(viewer.manage)
            assertEquals("get", server.takeRequest().requestUrl!!.queryParameter("method"))
            val before = server.requestCount
            try { repo.setTeamFolderMember(viewer, person, "manage"); fail("Missing folder management") }
            catch (_: IllegalStateException) {}
            assertEquals(before, server.requestCount)
        }
    }

    @Test fun perFolderManagerChangesOneNamedMemberWithoutPublicOrRecursiveGrants() = runBlocking {
        MockWebServer().use { server ->
            val repo = repo(server)
            server.ok("""{"folder":{"id":19,"name":"fixture","additional":{
                "access_permission":{"manage":true},"sharing_info":{"privacy_type":"private","permission":[{"id":12,"type":"user","name":"user","role":"view"}]}
            }}}""")
            val policy = repo.teamFolderPolicy(19, false)
            assertTrue(policy.manage)
            server.takeRequest()
            server.ok("""{"list":[{"id":22,"type":"group","name":"team"}]}""")
            val group = repo.shareDirectory(teamSpaceOnly = true).single()
            assertEquals("true",server.takeRequest().requestUrl!!.queryParameter("team_space_sharable_list"))
            server.ok()
            repo.setTeamFolderMember(policy, group, "upload")
            val update = server.form()
            assertEquals("SYNO.FotoTeam.Sharing.FolderPermission",update.queryParameter("api"))
            assertEquals("19",update.queryParameter("folder_id"))
            assertEquals("false",update.queryParameter("set_to_subfolder"))
            assertEquals("\"private\"",update.queryParameter("privacy_type"))
            val entry = Json.parseToJsonElement(update.queryParameter("permission")!!).jsonArray.single().jsonObject
            assertEquals("update",entry.str("action")); assertEquals("group",entry.str("type"))
            assertEquals(22L,entry.longVal("id")); assertEquals("upload",entry.str("role"))
            server.ok()
            repo.setTeamFolderMember(policy, person, null)
            val remove = Json.parseToJsonElement(server.form().queryParameter("permission")!!).jsonArray.single().jsonObject
            assertEquals("delete",remove.str("action")); assertEquals("view",remove.str("role"))
            val before = server.requestCount
            try { repo.setTeamFolderMember(policy, Invitee(0,"public","","view"), "view"); fail("Anonymous grants are not an editor option") }
            catch (_: IllegalArgumentException) {}
            assertEquals(before, server.requestCount)
        }
    }

    @Test fun albumAndRequestCopyUseThePairedNasEvenWhenSenderSwitchesRoutes() = runBlocking {
        MockWebServer().use { server ->
            val lan = "http://192.168.1.8:5000"
            val localForward = "https://127.0.0.1:15443"
            var config = NetworkConfig(useHttps = true, lanHost = "192.168.1.8", lanPort = 5001,
                easyTier = EasyTierConfig(enabled = true, networkName = "fixture", nasVirtualIp = "10.23.42.11", nasPort = 5001, localForwardPort = 15443))
            val repo = repo(server) { config }
            server.ok("""{"list":[{"id":8,"shared":true,"additional":{"sharing_info":{"sharing_link":"https://external.example/mo/sharing/example?lang=zh#top"}}}]}""")
            server.ok("""{"list":[{"sharing_link":"/mo/request/example"}]}""")
            val album = repo.sharedAlbums(ShareTab.SENT, 0, false).single()
            val request = repo.requestList(0).single()
            for (active in listOf(lan, localForward)) {
                assertEquals("https://10.23.42.11:5001/mo/sharing/example?lang=zh#top", repo.shareLink(active, album.link))
                assertEquals("https://10.23.42.11:5001/mo/request/example", repo.shareLink(active, request.link))
            }
            config = NetworkConfig(lanHost = "192.168.1.8", lanPort = 5000)
            assertEquals("$lan/mo/request/example", repo.shareLink(lan, request.link))
            assertNull(repo.shareLink(localForward, album.link))
            assertNull(repo.shareLink(lan, "javascript:bad()"))
        }
    }

    @Test fun openingTabsIsReadOnlyAndUsesSortedSharedAlbumLists() = runBlocking {
        MockWebServer().use { server ->
            val repo = repo(server)
            for (tab in listOf(ShareTab.RECEIVED, ShareTab.SENT)) {
                server.ok("""{"list":[]}""")
                assertTrue(repo.sharedAlbums(tab, 60, false).isEmpty())
                val req = server.takeRequest()
                assertEquals("GET", req.method)
                val url = req.requestUrl!!
                assertEquals("60", url.queryParameter("offset"))
                assertEquals("\"album_name\"", url.queryParameter("sort_by"))
                if (tab == ShareTab.RECEIVED) assertEquals("list_shared_with_me_album", url.queryParameter("method"))
                else assertEquals("\"shared\"", url.queryParameter("category"))
            }
            server.ok("""{"list":[]}""")
            assertTrue(repo.requestList(0).isEmpty())
            assertEquals("GET", server.takeRequest().method)
            server.ok("""{"permission":{"view":true,"download":false}}""")
            assertFalse(repo.mayDownloadSharedAlbum(privateAlbum.copy(token = "token")))
            assertEquals("get_permission", server.takeRequest().requestUrl!!.queryParameter("method"))
        }
    }

    @Test fun privateAlbumActivatesOnlyAfterSavingRecipientPermissions() = runBlocking {
        MockWebServer().use { server ->
            val repo = repo(server)
            server.ok("""{"passphrase":"fixture"}"""); server.ok(); server.ok()
            repo.changeInvitee(privateAlbum, person, "view")
            assertEquals("false", server.form().queryParameter("enabled"))
            val acl = server.form()
            assertEquals("update", acl.queryParameter("method"))
            val ops = Json.parseToJsonElement(acl.queryParameter("permission")!!).jsonArray
            assertEquals("delete", ops[0].jsonObject.str("action"))
            assertEquals("public", ops[0].jsonObject.obj("member")!!.str("type"))
            assertEquals("view", ops[1].jsonObject.str("role"))
            assertEquals(12L, ops[1].jsonObject.obj("member")!!.longVal("id"))
            assertEquals("true", server.form().queryParameter("enabled"))
            server.enqueue(MockResponse().setBody("""{"success":false,"error":{"code":402}}"""))
            try { repo.changeInvitee(privateAlbum.copy(token = "fixture"), person, "view"); fail("expected error") }
            catch (_: DsmException) { }
            assertEquals("update", server.form().queryParameter("method"))
            assertEquals(5, server.requestCount) // login + prepare, update, enable + rejected update; no second enable.
        }
    }

    @Test fun activeAlbumChangesOnlyTheRequestedMemberAndPhotoRequestsHaveExplicitLimits() = runBlocking {
        MockWebServer().use { server ->
            val repo = repo(server)
            server.ok()
            repo.changeInvitee(privateAlbum.copy(shared = true, token = "fixture", privacy = "public-view"), person, null)
            val ops = Json.parseToJsonElement(server.form().queryParameter("permission")!!).jsonArray
            assertEquals(1, ops.size)
            assertEquals("delete", ops.single().jsonObject.str("action"))
            assertEquals("user", ops.single().jsonObject.obj("member")!!.str("type"))
            server.ok("""{"passphrase":"request","subject":"collect","library":"shared_space","folder_home_path":"/PhotoRequest"}""")
            val r = repo.createPhotoRequest(PhotoSpace.SHARED, "collect", "/PhotoRequest", 9000)
            val create = server.form()
            assertEquals("create", create.queryParameter("method"))
            assertEquals("\"shared_space\"", create.queryParameter("library"))
            assertEquals("26214400", create.queryParameter("filesize_limit"))
            assertEquals("9000", create.queryParameter("expiration"))
            server.ok()
            repo.closePhotoRequest(r)
            assertEquals("[\"request\"]", server.form().queryParameter("passphrase"))
        }
    }

    @Test fun requestSettingsOnlySendChangedFieldsAndCanClearLimits() = runBlocking {
        MockWebServer().use { server ->
            val repo = repo(server)
            server.ok("""{"list":[{"subject":"request","passphrase":"abc","folder_home_path":"/PhotoRequest","description":"old","filesize_limit":26214400,"expiration":9000}]}""")
            val original = repo.requestList(0).single()
            server.takeRequest()
            assertEquals(26214400L, original.fileSizeLimit)
            assertEquals(original, repo.updatePhotoRequest(original, "old", 9000, 26214400))
            assertEquals(2, server.requestCount)
            server.ok()
            val changed = repo.updatePhotoRequest(original, "旅行", 9000, 26214400)
            val req = server.form()
            assertEquals("SYNO.Foto.PhotoRequest", req.queryParameter("api"))
            assertEquals("update", req.queryParameter("method"))
            assertEquals("\"abc\"", req.queryParameter("passphrase"))
            assertEquals("\"旅行\"", req.queryParameter("description"))
            assertNull(req.queryParameter("expiration"))
            assertNull(req.queryParameter("filesize_limit"))
            server.ok()
            repo.updatePhotoRequest(changed, "旅行", 0, 0)
            val cleared = server.form()
            assertEquals("0", cleared.queryParameter("expiration"))
            assertEquals("0", cleared.queryParameter("filesize_limit"))
            assertNull(cleared.queryParameter("description"))
            assertNull(cleared.queryParameter("library"))
        }
    }

    @Test fun publicLinkSharingUpdatesPublicPermissionAndCanRevokeToPrivate() = runBlocking {
        MockWebServer().use { server ->
            val repo = repo(server)
            server.ok("""{"passphrase":"pubtoken"}""")
            server.ok()
            repo.setAlbumPublicSharing(privateAlbum, "view")
            val enableReq = server.form()
            assertEquals("set_shared", enableReq.queryParameter("method"))
            assertEquals("true", enableReq.queryParameter("enabled"))
            val pubReq = server.form()
            assertEquals("update", pubReq.queryParameter("method"))
            assertEquals("\"pubtoken\"", pubReq.queryParameter("passphrase"))
            val pubOp = Json.parseToJsonElement(pubReq.queryParameter("permission")!!).jsonArray.single().jsonObject
            assertEquals("update", pubOp.str("action"))
            assertEquals("view", pubOp.str("role"))
            assertEquals("public", pubOp.obj("member")!!.str("type"))

            server.ok()
            repo.setAlbumPublicSharing(privateAlbum.copy(shared = true, token = "pubtoken", privacy = "public-view"), null)
            val revokeReq = server.form()
            assertEquals("update", revokeReq.queryParameter("method"))
            val revokeOp = Json.parseToJsonElement(revokeReq.queryParameter("permission")!!).jsonArray.single().jsonObject
            assertEquals("delete", revokeOp.str("action"))
            assertEquals("public", revokeOp.obj("member")!!.str("type"))
        }
    }
}
