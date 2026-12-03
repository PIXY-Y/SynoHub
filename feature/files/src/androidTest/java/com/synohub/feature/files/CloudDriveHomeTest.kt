package com.synohub.feature.files

import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import com.synohub.core.dsm.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.jsonObject
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicBoolean

/** Real CloudSyncScreen and File Station client. Only DSM HTTP is replaced, never the UI or repository. */
class CloudDriveHomeTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()
    private val providers = listOf("baidu", "quark")

    private class Dsm(val online: Boolean, val admin: Boolean, initialAlias: String? = null, val filtered:Boolean=false, val quarkAuthorized:Boolean=false) {
        val aliases = CopyOnWriteArrayList(listOfNotNull(initialAlias))
        val writes = CopyOnWriteArrayList<String>()
        val commands = CopyOnWriteArrayList<JsonObject>()
        val listings = CopyOnWriteArrayList<JsonObject>()
        val heartbeats = AtomicInteger()
        val quarkReady = AtomicBoolean(true)
        val registry = DsmApiRegistry().apply {
            val apis = listOf("API.Auth", "FileStation.Download", "FileStation.Info", "FileStation.List", "FileStation.Upload", "FileStation.Rename", "Core.Package")
            loadFromJson("""{"success":true,"data":{"""+apis.joinToString(","){""""SYNO.$it":{"path":"entry.cgi","minVersion":1,"maxVersion":2}"""}+"}}")
        }
        private val profile = object : ProfileRepository {
            override val profileFlow = MutableStateFlow<ServerProfile?>(ServerProfile(username = if(admin) "fixture-admin" else "fixture-member"))
            override fun load() = profileFlow.value
            override fun save(profile: ServerProfile) { profileFlow.value = profile }
            override fun clear() { profileFlow.value = null }
        }
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            val req = chain.request()
            check(req.url.host == "drive-ui.invalid")
            val form = req.body as? FormBody
            fun arg(k: String) = req.url.queryParameter(k) ?: form?.let { f -> (0 until f.size).firstOrNull { f.name(it)==k }?.let { f.value(it) } }
            val raw = when(arg("api")) {
                "SYNO.API.Auth" -> """{"success":true,"data":{"sid":"test-only"}}"""
                "SYNO.FileStation.Download" -> if(arg("path")=="/SynoHubCloud/status/worker.json") {
                    heartbeats.incrementAndGet()
                    if(online) """{"version":1,"state":"ready","updatedAt":${System.currentTimeMillis()/1000},
                        "providers":["baidu"${if(quarkAuthorized) ",\"quark\"" else ""}],"remotes":[${aliases.joinToString(","){ "\"" + it + "\"" }}],
                        "nasShares":["fixture-share"],"quarkSetup":true,"quarkNode":true,"quarkNativeAuth":true,
                        "quarkInstalled":${quarkReady.get()},"quarkComponentState":"${if(quarkReady.get()) "ready" else "installing"}"}"""
                    else """{"success":false,"error":{"code":408}}"""
                } else {
                    val id=arg("path")?.substringAfterLast('/')?.removeSuffix(".json")
                    val row=listings.single{it.str("id")==id}
                    val entry=if(row.str("remotePath").isEmpty()) """{"name":"from-cloud","isDir":true}""" else """{"name":"cloud-file.txt","isDir":false,"size":24}"""
                    """{"version":1,"id":"$id","state":"succeeded","entries":[$entry]}"""
                }
                "SYNO.FileStation.Info" -> """{"success":true,"data":{"is_manager":$admin}}"""
                "SYNO.FileStation.List" -> {
                    if (arg("method")=="list_share") {
                        check(arg("additional").orEmpty().contains("perm"))
                        """{"success":true,"data":{"shares":[{"name":"home","path":"/home","isdir":true,"additional":{"perm":{"acl":{"write":true}}}},{"name":"Readonly","path":"/Readonly","isdir":true,"additional":{"perm":{"acl":{"write":false}}}}]}}"""
                    } else when(arg("folder_path")) {
                        "/home" -> """{"success":true,"data":{"files":[{"name":"Films","path":"/home/Films","isdir":true,"additional":{"perm":{"acl":{"append":true,"write":true}}}}]}}"""
                        "/Readonly", "/home/Films" -> """{"success":true,"data":{"files":[]}}"""
                        "/fixture-share" -> """{"success":true,"data":{"files":[{"name":"nas-file.txt","path":"/fixture-share/nas-file.txt","isdir":false}]}}"""
                        else -> error("Unexpected folder")
                    }
                }
                "SYNO.Core.Package" -> {
                    when {
                        !online || filtered -> """{"success":true,"data":{"packages":[]}}"""
                        !admin -> """{"success":false,"error":{"code":105}}"""
                        else -> """{"success":true,"data":{"packages":[{"id":"SynoHubOpenList","version":"0.1.2-1","status":"running"}]}}"""
                    }
                }
                "SYNO.FileStation.Upload" -> {
                    val wire=Buffer().also { checkNotNull(req.body).writeTo(it) }.readUtf8()
                    val payload=Json.parseToJsonElement(wire.lineSequence().single { it.startsWith('{') }).jsonObject
                    if("/SynoHubCloud/config" in wire) {
                        if(quarkAuthorized) check(payload.keys==setOf("provider") && payload.str("provider")=="quark")
                        else check(payload.str("provider")=="baidu" && payload.obj("token")!=null)
                        writes += "config"
                    } else {
                        check("/SynoHubCloud/inbox" in wire)
                        check(payload.str("remote")=="existing-drive")
                        if(payload.str("direction")=="list") listings += payload else {
                            check(payload.str("nasShare")=="fixture-share"); commands += payload
                        }
                    }
                    """{"success":true,"data":{}}"""
                }
                "SYNO.FileStation.Rename" -> {
                    fun single(k:String)=Json.parseToJsonElement(checkNotNull(arg(k))).jsonArray.single().jsonPrimitive.content
                    if (single("path").startsWith("/SynoHubCloud/config/.")==true) {
                        val expected = if(quarkAuthorized) "quark-2" else "baidu-demo"
                        check(single("name")=="$expected.json"); aliases.add(expected); writes += "rename"
                    } else {
                        check(single("path").startsWith("/SynoHubCloud/inbox/.")==true)
                        if(listings.none {single("name")==it.str("id")+".json"}) {
                            check(single("name")==commands.last().str("id")+".json")
                            writes += commands.last().str("direction")
                        }
                    }
                    """{"success":true,"data":{}}"""
                }
                else -> error("Unexpected DSM API: "+arg("api"))
            }
            Response.Builder().request(req).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body(raw.toResponseBody("application/json".toMediaType())).build()
        }.build()
        private val base = { "https://drive-ui.invalid" }
        val repo = FileStationRepository(DsmClient(registry,DsmSessionManager(profile,registry,base,{http}),base,{http}))
    }

    private fun show(dsm: Dsm, ops:OperationTaskCenter=OperationTaskCenter(), openTasks:(OperationSource)->Unit={}) {
        val key=UUID.randomUUID().toString()
        ui.setContent { MaterialTheme { CloudSyncScreen(dsm.repo,accountKey=key,operations=ops,onOpenTasks=openTasks,onSwitchAccount={}) } }
        val heading=when {
            dsm.online -> bi("NAS 套件在线","NAS worker online")
            dsm.admin -> bi("网盘套件未安装","Cloud package not installed")
            else -> bi("未确认后台状态，请检查连接和账号权限","Worker status unknown; check your connection and permissions")
        }
        ui.waitUntil(15_000) { ui.onAllNodesWithText(heading).fetchSemanticsNodes().isNotEmpty() }
    }

    private fun clickTag(tag:String) {
        ui.waitUntil(10_000){ ui.onAllNodes(hasTestTag(tag) and isEnabled()).fetchSemanticsNodes().isNotEmpty() }
        ui.onNodeWithTag(tag).performScrollTo().performClick()
    }
    private fun waitTag(tag:String) = ui.waitUntil(10_000) { ui.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty() }
    private fun catalog() = providers.forEach { ui.onNodeWithTag("provider-$it").performScrollTo().assertIsDisplayed().assertHasClickAction() }

    @Test fun offlineMemberSeesTwoProvidersAndAnActionableAdminHandoff() {
        val dsm=Dsm(false,false)
        show(dsm); catalog()
        clickTag("provider-baidu")
        ui.onNode(isDialog()).assertExists()
        ui.onNodeWithText(bi("查看套件","View package")).performClick()
        val switch=bi("请切换 DSM 管理员账号后安装","Switch to a DSM administrator account to install.")
        ui.waitUntil(10_000) { ui.onAllNodesWithText(switch).fetchSemanticsNodes().isNotEmpty() }
        ui.onNodeWithText(switch).performScrollTo().assertIsDisplayed()
        assertTrue(dsm.writes.isEmpty())
    }

    @Test fun offlineAdminReachesInstallWithoutAnyAccountOrCloudCredentials() {
        val dsm=Dsm(false,true)
        show(dsm); catalog()
        clickTag("provider-baidu")
        ui.onNodeWithText(bi("查看套件","View package")).performClick()
        val install=bi("同意并安装到 NAS","Agree and install on NAS")
        ui.waitUntil(10_000) { ui.onAllNodesWithText(install).fetchSemanticsNodes().isNotEmpty() }
        ui.onNodeWithText(install).performScrollTo().assertIsDisplayed()
        assertEquals("An admin-confirmed uninstall must override any residual heartbeat",0,dsm.heartbeats.get())
        assertTrue(dsm.writes.isEmpty())
    }

    @Test fun noOtherServiceIsOffered() {
        show(Dsm(true,true));catalog()
        listOf("drive","mega","pikpak").forEach { ui.onNodeWithTag("provider-$it").assertDoesNotExist() }
    }

    @Test fun bothCardsOpenTheirOwnSetupBeforeAnyAccountIsAdded() {
        val dsm=Dsm(true,true)
        show(dsm)
        providers.forEach { ui.onNodeWithTag("provider-$it").assertIsDisplayed() }
        for(id in providers) {
            clickTag("provider-$id")
            if(id=="quark") {
                ui.onNodeWithText(bi("前往夸克授权","Continue to Quark authorization")).assertIsEnabled()
                ui.onNodeWithTag("cloud-secret").assertDoesNotExist()
                ui.onNodeWithText(bi("关闭","Close")).performClick()
            } else {

                ui.onNodeWithText(bi("使用个人百度网盘账号","Use a personal Baidu account")).assertExists()
                ui.onNodeWithText(bi("高级：使用自己的百度开放平台应用","Advanced: use your own Baidu developer app")).performScrollTo().performClick()
                ui.onNodeWithText(bi("从文件导入授权 JSON","Import OAuth JSON file")).assertExists()
                ui.onNodeWithTag("cloud-secret").assertDoesNotExist()
                ui.onNodeWithTag("cloud-connect").assertDoesNotExist()
                ui.onNodeWithText(bi("取消","Cancel")).performClick()
            }
        }
        assertTrue(dsm.writes.isEmpty())
    }
    @Test fun bundledQuarkFinishesPreparingAndShowsAuthorizationWithoutASecondInstallButton() {
        val dsm=Dsm(true,true); dsm.quarkReady.set(false)
        show(dsm); clickTag("provider-quark")
        ui.onNodeWithText(bi("网盘套件正在自动准备夸克组件，无需另装套件。","The cloud package is preparing Quark automatically; no second package is needed.")).assertExists()
        ui.onNodeWithText(bi("让 NAS 获取官方组件","Fetch official component on NAS")).assertDoesNotExist()
        dsm.quarkReady.set(true)
        val authorize=bi("前往夸克授权","Continue to Quark authorization")
        ui.waitUntil(12_000){ui.onAllNodesWithText(authorize).fetchSemanticsNodes().isNotEmpty()}
        ui.onNodeWithText(authorize).assertIsEnabled()
        assertTrue(dsm.writes.isEmpty())
    }
    @Test fun btPickerCanBrowseSharesAndSubfoldersAndNotSelectReadOnlyDestinations() {
        val dsm=Dsm(true,false)
        var picked=""
        ui.setContent { CloudNasPicker(dsm.repo,true,"",{p,_->picked=p},{},writableFolders=true) }
        ui.waitUntil(8_000){ui.onAllNodesWithText("home").fetchSemanticsNodes().isNotEmpty()}
        ui.onNodeWithText("Readonly",substring=true).performClick()
        val use=bi("选此目录","Use folder")
        ui.onNodeWithText(use).assertIsNotEnabled()
        ui.onNodeWithText(bi("↑ 上一级", "↑ Parent folder")).performClick()
        ui.waitUntil(8_000){ui.onAllNodesWithText("home").fetchSemanticsNodes().isNotEmpty()}
        ui.onNodeWithText("home").performClick()
        ui.waitUntil(8_000){ui.onAllNodesWithText("Films").fetchSemanticsNodes().isNotEmpty()}
        ui.onNodeWithText("Films").performClick()
        ui.waitUntil(8_000){ui.onAllNodes(hasText(use) and isEnabled()).fetchSemanticsNodes().isNotEmpty()}
        ui.onNodeWithText(use).performClick()
        assertEquals("/home/Films",picked)
    }

    @Test fun ordinaryMemberWithAnAccountCanSelectItAndChooseBothTransferDirections() {
        val dsm=Dsm(true,false,"existing-drive",filtered=true)
        show(dsm); waitTag("cloud-account-select")
        clickTag("cloud-account-select")
        ui.onNodeWithTag("cloud-account-existing-drive").performClick()
        clickTag("transfer-download")
        ui.onNodeWithText(bi("选择 NAS 目标目录","Choose NAS destination")).performScrollTo().assertIsDisplayed()
        clickTag("transfer-upload")
        ui.onNodeWithText(bi("选择 NAS 源文件","Choose NAS source file")).performScrollTo().assertIsDisplayed()
        assertTrue(dsm.writes.isEmpty())
    }

    @Test fun connectedAddShowsChooserWithoutScrollingAndQuarkRegistersOnlyAnAlias() {
        val dsm=Dsm(true,true,"quark",quarkAuthorized=true)
        show(dsm)
        ui.onNodeWithTag("cloud-add-drive").assertIsDisplayed().performClick()
        val quark=ui.onNode(hasTestTag("provider-quark") and hasAnyAncestor(isDialog()))
        quark.assertIsDisplayed().assertTextContains(bi("已授权 · 添加同账号别名","Already authorized · add an alias"),substring=true)
        quark.performClick()
        ui.onNodeWithText(bi("保存别名","Save alias")).assertExists()
        ui.onNodeWithTag("cloud-account-name").assertTextContains("quark-2",substring=true)
        ui.onNodeWithTag("cloud-secret").assertDoesNotExist()
        ui.onNodeWithTag("cloud-connect").performClick()
        ui.waitUntil(12_000) { ui.onAllNodes(hasTestTag("cloud-account-select") and hasText("quark-2",substring=true)).fetchSemanticsNodes().isNotEmpty() }
        assertEquals(listOf("quark","quark-2"),dsm.aliases)
        assertEquals(listOf("config","rename"),dsm.writes)
    }

    @Test fun olderActiveJobsStayInSummaryAndAllJobsAndDirectionFiltersRemainReachable() {
        val ops=OperationTaskCenter()
        fun job(name:String,status:TransferStatus,source:OperationSource=OperationSource.CLOUD_UPLOAD){
            ops.upsertRemote(name,source,name,"",null,null,null,status)
        }
        job("old-running",TransferStatus.RUNNING)
        job("old-queued",TransferStatus.QUEUED,OperationSource.CLOUD_DOWNLOAD)
        repeat(5){job("complete-$it",TransferStatus.COMPLETED)}
        job("not-cloud",TransferStatus.RUNNING,OperationSource.ARCHIVE)
        val filters=mutableListOf<OperationSource>()
        show(Dsm(true,true,"existing-drive"),ops){filters.add(it)}
        ui.onNodeWithText("old-running").performScrollTo().assertIsDisplayed()
        ui.onNodeWithText("old-queued").performScrollTo().assertIsDisplayed()
        ui.onNodeWithText("complete-4").assertExists()
        ui.onNodeWithText("complete-0").assertDoesNotExist()
        ui.onNodeWithText("not-cloud").assertDoesNotExist()
        clickTag("cloud-all-jobs")
        ui.onNodeWithTag("cloud-all-jobs-list").performScrollToIndex(6)
        ui.onNode(hasText("complete-0") and hasAnyAncestor(isDialog())).assertIsDisplayed()
        ui.onNodeWithText(bi("关闭","Close")).performClick()
        ui.onNodeWithTag("cloud-upload-history").performScrollTo().performClick()
        ui.onNodeWithTag("cloud-download-history").performScrollTo().performClick()
        assertEquals(listOf(OperationSource.CLOUD_UPLOAD,OperationSource.CLOUD_DOWNLOAD),filters)
    }

    @Test fun submitsBothSourceDestinationPairsToNasWithoutSendingFileBytesFromThePhone() {
        val dsm=Dsm(true,false,"existing-drive")
        show(dsm); waitTag("cloud-account-select")
        clickTag("transfer-upload")
        ui.onNodeWithText(bi("选择 NAS 源文件","Choose NAS source file")).performScrollTo().performClick()
        ui.onNodeWithText("/fixture-share").performClick()
        ui.waitUntil(8_000) { ui.onAllNodesWithText("nas-file.txt").fetchSemanticsNodes().isNotEmpty() }
        ui.onNodeWithText("nas-file.txt").performClick()
        ui.onNode(hasSetTextAction()).performScrollTo().performTextInput("to-cloud")
        val submit=bi("提交给 NAS","Send job to NAS")
        val start=bi("开始","Start")
        ui.onNodeWithText(submit).performScrollTo().performClick()
        ui.onNodeWithText(start).performClick()
        ui.waitUntil(8_000) { dsm.writes.size==1 }

        clickTag("transfer-download")
        ui.onNodeWithText(bi("选择 NAS 目标目录","Choose NAS destination")).performScrollTo().performClick()
        ui.onNodeWithText("/fixture-share").performClick()
        ui.onNodeWithText(bi("选此目录","Use folder")).performClick()
        ui.onNodeWithText(bi("选择网盘文件","Choose cloud file")).performScrollTo().performClick()
        val folder="▸ from-cloud"
        ui.waitUntil(10_000){ui.onAllNodesWithText(folder).fetchSemanticsNodes().isNotEmpty()}
        ui.onNodeWithText(folder).performClick()
        ui.waitUntil(10_000){ui.onAllNodesWithText("cloud-file.txt").fetchSemanticsNodes().isNotEmpty()}
        ui.onNodeWithText("cloud-file.txt").performClick()
        ui.onNodeWithText(submit).performScrollTo().performClick()
        ui.onNodeWithText(start).performClick()
        ui.waitUntil(8_000) { dsm.writes.size==2 }
        assertEquals(listOf("upload","download"),dsm.writes)
        assertEquals(listOf("nas-file.txt","cloud-file.txt"),dsm.commands.map { it.str("localPath") })
        assertEquals(listOf("to-cloud/nas-file.txt","from-cloud/cloud-file.txt"),dsm.commands.map { it.str("remotePath") })
    }
}
