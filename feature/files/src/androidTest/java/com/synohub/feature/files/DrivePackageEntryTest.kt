package com.synohub.feature.files

import android.content.Context
import android.content.ContextWrapper
import android.content.res.Configuration
import android.content.res.loader.ResourcesLoader
import android.content.res.loader.ResourcesProvider
import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.filters.SdkSuppress
import com.synohub.core.dsm.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.serialization.json.*
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger

/** The actual cloud screen, installer, asset verification, FileProvider and multipart uploader run.
 * Only the install archive bytes and DSM replies are fixtures. No request can leave this process. */
class DrivePackageEntryTest {
    @get:Rule val ui=createAndroidComposeRule<ComponentActivity>()
    private val pkg=NasInstallPackage.CLOUD
    private val base="https://drive-package.invalid"
    private val marker="fixture-only-cloud-archive-for-compose-install"
    private val sent=AtomicInteger()
    private val switched=AtomicInteger()
    private val driveActions=CopyOnWriteArrayList<String>()
    private val install get()=bi("一键安装网盘套件","Install drive package")
    private val manage get()=bi("NAS 套件","NAS package")
    private fun textSeen(s:String)=ui.waitUntil(15_000){ui.onAllNodesWithText(s,substring=true).fetchSemanticsNodes().isNotEmpty()}

    private fun show(admin:Boolean,version:String?=null,context:Context=ui.activity,withDrive:Boolean=false,nativeDest:Boolean=false,nativeSource:Boolean=false){
        val profile=ServerProfile(username=(if(admin)"fixture-admin-" else "fixture-user-")+java.util.UUID.randomUUID(),lanHost="drive-package.invalid")
        val profiles=object:ProfileRepository{
            override val profileFlow=MutableStateFlow<ServerProfile?>(profile)
            override fun load()=profileFlow.value
            override fun save(profile:ServerProfile){profileFlow.value=profile}
            override fun clear(){profileFlow.value=null}
        }
        val registry=DsmApiRegistry().apply{
            loadFromJson("""{"success":true,"data":{"""+listOf("API.Auth","FileStation.Info","FileStation.List","FileStation.CreateFolder","Core.Package","Core.Package.Installation","Entry.Request").joinToString(","){
                """"SYNO.$it":{"path":"entry.cgi","minVersion":1,"maxVersion":2}"""
            }+"}}")
        }
        val http=OkHttpClient.Builder().addInterceptor{chain->
            val r=chain.request();check(r.url.host=="drive-package.invalid")
            fun param(k:String)=r.url.queryParameter(k) ?: (r.body as? FormBody)?.let{b->(0 until b.size).firstOrNull{b.name(it)==k}?.let{b.value(it)}}
            val body=if(r.url.encodedPath.endsWith("/cloud.cgi")){
                val requestBody=Buffer().also{r.body!!.writeTo(it)}.readUtf8()
                val json=Json.parseToJsonElement(requestBody).jsonObject
                when(val op=json.getValue("action").jsonPrimitive.content){
                    "list"->{driveActions+=op;"""{"code":200,"data":{"content":[{"name":"report.txt","is_dir":false,"size":12}],"total":1}}"""}
                    "drivers"->"""{"code":200,"data":["WebDav"]}"""
                    "add"->{driveActions+=op;"""{"code":200,"data":true}"""}
                    "copy_from_dsm" -> {
                        check(json["destination"]?.jsonPrimitive?.content == "/SynoHub/1/Test WebDAV")
                        driveActions += op + ":" + json.getValue("dir").jsonPrimitive.content + ":" + json.getValue("names").jsonArray.single().jsonPrimitive.content
                        """{"code":200,"data":1}"""
                    }
                    "copy_to_dsm" -> {
                        check(json["dir"]?.jsonPrimitive?.content == "/SynoHub/1/Test WebDAV")
                        check(json["names"]?.jsonArray?.single()?.jsonPrimitive?.content == "report.txt")
                        driveActions += op+":"+json.getValue("destination").jsonPrimitive.content
                        """{"code":200,"data":1}"""
                    }
                    "mkdir"->{driveActions+="mkdir:"+json.getValue("dir").jsonPrimitive.content+"/"+json.getValue("name").jsonPrimitive.content;"""{"code":200,"data":true}"""}
                    "home"->{
                        val drives=if(withDrive||"add" in driveActions) """[{"id":12,"driver":"WebDav","name":"Test WebDAV","path":"/SynoHub/1/Test WebDAV","ready":true}]""" else "[]"
                        """{"code":200,"data":{"drives":$drives,"copy_to_dsm":$nativeDest,"copy_from_dsm":$nativeSource,"nas_roots":[{"name":"Test team share","path":"/NAS/team"},{"name":"Test video share","path":"/NAS/video"}]}}"""
                    }
                    else->error("Unexpected $op")
                }
            }else when(param("api") to param("method")){
                "SYNO.API.Auth" to "login" -> """{"success":true,"data":{"sid":"fixture"}}"""
                "SYNO.FileStation.Info" to "get" -> """{"success":true,"data":{"is_manager":$admin}}"""
                "SYNO.FileStation.List" to "list_share" -> """{"success":true,"data":{"shares":[{"name":"home","path":"/home","isdir":true,"additional":{"perm":{"acl":{"write":true,"append":true}}}},{"name":"readonly","path":"/readonly","isdir":true,"additional":{"perm":{"acl":{"write":false,"append":false}}}}]}}"""
                "SYNO.FileStation.List" to "list" -> when (if (nativeSource) param("folder_path") else "") {
                    "/home" -> """{"success":true,"data":{"files":[{"name":"照片库","path":"/home/照片库","isdir":true}]}}"""
                    "/home/照片库" -> """{"success":true,"data":{"files":[{"name":"相片.jpg","path":"/home/照片库/相片.jpg","isdir":false}]}}"""
                    else -> """{"success":true,"data":{"files":[]}}"""
                }
                "SYNO.FileStation.CreateFolder" to "create" -> {
                    driveActions += "dsm-mkdir:"+param("folder_path")+"/"+param("name")
                    """{"success":true,"data":{"folders":[]}}"""
                }
                "SYNO.Core.Package" to "list" -> if(version==null) """{"success":true,"data":{"packages":[]}}"""
                    else """{"success":true,"data":{"packages":[{"id":"${pkg.id}","version":"$version","status":"running"}]}}"""
                "SYNO.Core.Package.Installation" to "upload" -> {
                    val bytes=Buffer().also{r.body!!.writeTo(it)}.readUtf8()
                    check(marker in bytes && "filename=\"${pkg.asset}\"" in bytes)
                    sent.incrementAndGet()
                    // The click reached the correct authenticated install API; stop before install.
                    """{"success":false,"error":{"code":108}}"""
                }
                else->error("Unexpected fixture route: ${param("api")}/${param("method")}")
            }
            Response.Builder().request(r).protocol(Protocol.HTTP_1_1).code(200).message("OK").header("Content-Type","application/json")
                .body(body.toResponseBody("application/json".toMediaType())).build()
        }.build()
        val dsm=DsmClient(registry,DsmSessionManager(profiles,registry,{base},{http}),{base},{http})
        val session=GatewaySession(NasDriveControl(dsm,profile.storageNamespace(),base),"fixture:copy")
        val tasks=OperationTaskCenter()
        ui.setContent{CompositionLocalProvider(LocalContext provides context){
            MaterialTheme { OpenListGatewayScreen(dsm,session,{}, { switched.incrementAndGet() },tasks) }
        }}
    }

    @Test @SdkSuppress(minSdkVersion=30)
    fun missingPackageAdminButtonReachesNativeInstallUpload(){
        val dir=File.createTempFile("drive-package-", ".assets", ui.activity.cacheDir)
        check(dir.delete() && dir.mkdir())
        val assets=File(dir,"assets").apply{mkdir()}
        val b=marker.toByteArray()
        File(assets,pkg.asset).writeBytes(b)
        val sha=MessageDigest.getInstance("SHA-256").digest(b).joinToString(""){"%02x".format(it)}
        File(assets,pkg.asset.removeSuffix(".spk")+".meta").writeText("${b.size}\n$sha\n${pkg.version}\n")
        val isolated=ui.activity.createConfigurationContext(Configuration(ui.activity.resources.configuration))
        val provider=ResourcesProvider.loadFromDirectory(dir.absolutePath,null)
        val loader=ResourcesLoader().apply{addProvider(provider)}
        ui.runOnUiThread { isolated.resources.addLoaders(loader) }
        try{
            val context=object:ContextWrapper(ui.activity){override fun getAssets()=isolated.resources.assets}
            assertArrayEquals(b,context.assets.open(pkg.asset).use{it.readBytes()})
            show(true,context=context);textSeen(install)
            ui.onNodeWithText(manage).assertHasClickAction()
            ui.waitUntil(5000){ui.onAllNodes(hasText(install) and isEnabled()).fetchSemanticsNodes().isNotEmpty()}
            assertEquals(0,sent.get());ui.onNodeWithText(install).performClick()
            ui.waitUntil(15_000){sent.get()==1}
        }finally{
            ui.runOnUiThread { isolated.resources.removeLoaders(loader);loader.removeProvider(provider) }
            provider.close();dir.deleteRecursively()
        }
    }

    @Test fun ordinaryAccountCanSwitchButHasNoInstallAction(){
        show(false)
        val hint=bi("请切换 DSM 管理员账号后安装","Switch to a DSM administrator account to install.")
        textSeen(hint);ui.onNodeWithText(install).assertDoesNotExist()
        ui.onNodeWithText(bi("切换账号","Switch account")).assertIsEnabled().performClick()
        assertEquals(1,switched.get());assertEquals(0,sent.get())
    }

    @Test fun previousDriveRevisionOffersInPlaceUpdateRatherThanNewInstall(){
        show(true,"4.2.10-4")
        textSeen(bi("尚未挂载任何网盘","No cloud drives mounted yet"))
        ui.onNodeWithText(manage).assertIsEnabled().performClick()
        textSeen("4.2.10-4 → ${pkg.version}")
        ui.onNodeWithText(bi("同意并更新到 NAS","Agree and update on NAS")).assertIsEnabled()
        ui.onNodeWithText(install).assertDoesNotExist()
        assertEquals(0,sent.get())
    }

    @Test fun runningPackageRemainsReachableFromSecondaryEntry(){
        show(true,pkg.version)
        textSeen(bi("尚未挂载任何网盘","No cloud drives mounted yet"))
        ui.onNodeWithText("Test team share",substring=true).assertDoesNotExist()
        ui.onNodeWithText(install).assertDoesNotExist()
        ui.onNodeWithText(manage).assertDoesNotExist()
        assertEquals(0,sent.get())
    }

    @Test fun oldPackageExplainsUploadUpgradeAndRetainsMappedDownload(){
        show(true,pkg.version,withDrive=true)
        textSeen("Test WebDAV")
        listOf("Test team share","Test video share").forEach{ui.onNodeWithText(it,substring=true).assertDoesNotExist()}
        ui.onNodeWithText("Test WebDAV").performClick()
        textSeen("report.txt")
        ui.onNodeWithText(bi("从 NAS 上传","Upload from NAS")).performClick()
        textSeen(bi("请更新 NAS 网盘套件","Update the NAS drive package"))
        ui.onNodeWithText(bi("打开 NAS 套件","Open NAS package")).assertHasClickAction()
        listOf("Test team share","Test video share").forEach{ui.onNodeWithText(it).assertDoesNotExist()}
        ui.onNodeWithText(bi("取消","Cancel")).performClick()
        ui.onNodeWithText("report.txt").performClick()
        ui.onNodeWithText(bi("下载到 NAS","To NAS")+" (1)").performClick()
        textSeen(bi("选择 NAS 目标目录","Select NAS destination"))
        listOf("Test team share","Test video share").forEach{ui.onNodeWithText(it).assertHasClickAction()}
    }
    @Test fun nativeUploadPicksPersonalFileEvenWithNoHomeDriverMount(){
        show(false,pkg.version,withDrive=true,nativeSource=true)
        textSeen("Test WebDAV"); ui.onNodeWithText("Test WebDAV").performClick()
        textSeen("report.txt"); ui.onNodeWithText(bi("从 NAS 上传","Upload from NAS")).performClick()
        textSeen("home"); ui.onNodeWithText("Test team share").assertDoesNotExist()
        ui.onNodeWithText("home").performClick();textSeen("照片库");ui.onNodeWithText("照片库").performClick()
        textSeen("相片.jpg");ui.onNodeWithText("相片.jpg").performClick()
        ui.onNodeWithText(bi("下一步（1）","Next (1)")).performClick()
        val send = bi("上传到这里","Upload here")
        try {
            ui.waitUntil(15_000) { ui.onAllNodes(hasText(send) and isEnabled()).fetchSemanticsNodes().isNotEmpty() }
        } catch (e: Throwable) {
            throw AssertionError("Upload destination state: " + driveActions + "\n" + ui.onAllNodes(isRoot()).printToString(), e)
        }
        ui.onNodeWithText(send).performClick()
        ui.waitUntil(6000){ "copy_from_dsm:/home/照片库:相片.jpg" in driveActions }
    }
    @Test fun nativeDownloadUsesHomeSubfolderAndRemembersOnlyExplicitDefault(){
        show(true,pkg.version,withDrive=true,nativeDest=true)
        textSeen("Test WebDAV")
        val setting=bi("默认下载目录","Default download folder")
        ui.onNodeWithText(setting).performClick()
        ui.onNodeWithText(bi("选择 NAS 目录","Choose NAS folder")).performClick()
        textSeen("home")
        ui.onNodeWithText(bi("readonly（只读）","readonly (read-only)")).performClick()
        ui.onNodeWithText(bi("选此目录","Use folder")).assertIsNotEnabled()
        ui.onNodeWithText(bi("↑ 上一级","↑ Parent folder")).performClick()
        textSeen("home");ui.onNodeWithText("home").performClick()
        textSeen(bi("新建文件夹","New folder"));ui.onNodeWithText(bi("新建文件夹","New folder")).performClick()
        ui.onNodeWithText(bi("文件夹名称","Folder name")).performTextInput("chosen")
        ui.onNodeWithText(bi("创建","Create")).performClick()
        textSeen("/home/chosen")
        ui.onNodeWithText(bi("选此目录","Use folder")).performClick()
        ui.onNodeWithText(bi("保存","Save")).performClick()
        ui.onNodeWithText("Test WebDAV").performClick()
        textSeen("report.txt");ui.onNodeWithText("report.txt").performClick()
        ui.onNodeWithText(bi("下载到 NAS","To NAS")+" (1)").performClick()
        textSeen("/home/chosen/WebDAV")
        ui.onNodeWithText(bi("下载到这里","Download here")).performClick()
        ui.waitUntil(6000){ "copy_to_dsm:/home/chosen" in driveActions }
        assertTrue("dsm-mkdir:/home/chosen" in driveActions)
        ui.onNodeWithText(setting).performClick()
        ui.onNodeWithText(bi("取消默认目录","Clear default folder")).performClick()
        ui.onNodeWithText(setting).performClick()
        textSeen(bi("未设置，每次下载时选择。","No default; choose a folder for each download."))
    }
    @Test fun alreadyMountedDrivePreparesDefaultFolderOnOpeningDrivesWithoutAddingOrCopying(){
        show(true,pkg.version,withDrive=true)
        textSeen("Test WebDAV")
        ui.waitUntil(5000){ "mkdir:/NAS/team/WebDAV" in driveActions }
        assertEquals(listOf("list","mkdir:/NAS/team/WebDAV"),driveActions.toList())
    }
    @Test fun mountingDriveCreatesItsNasDirectoryImmediatelyWithoutSubmittingACopy(){
        show(true,pkg.version)
        textSeen(bi("尚未挂载任何网盘","No cloud drives mounted yet"))
        ui.onNodeWithText(bi("添加网盘","Add drive")).performClick()
        textSeen("WebDAV")
        ui.onNodeWithText("WebDAV").performClick()
        listOf("WebDAV 地址" to "https://test.invalid","网盘用户名" to "tester","网盘密码" to "dummy").forEach{(label,value)->
            ui.onNode(hasSetTextAction() and hasText(label)).performScrollTo().performTextInput(value)
        }
        ui.onNodeWithText(bi("添加","Add")).performClick()
        textSeen(bi("网盘已添加，NAS 目录：Test team share/WebDAV","Drive added. NAS folder: Test team share/WebDAV"))
        assertEquals(listOf("add","list","mkdir:/NAS/team/WebDAV"),driveActions.toList())
    }
}
