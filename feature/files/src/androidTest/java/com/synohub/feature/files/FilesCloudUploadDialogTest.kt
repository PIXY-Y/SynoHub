package com.synohub.feature.files

import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import com.synohub.core.dsm.bi
import kotlinx.serialization.json.*
import java.util.concurrent.CopyOnWriteArrayList
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class FilesCloudUploadDialogTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()
    private val empty = bi("当前无挂载网盘","No mounted cloud drives")
    private val dirs = """[{"name":"video","path":"/NAS/video"}]"""
    private val available = """{"name":"My Quark","path":"/SynoHub/7/q","driver":"Quark","ready":true}"""
    private val offline = """{"name":"Old drive","path":"/SynoHub/7/b","driver":"BaiduNetdisk","ready":false}"""
    private fun show(drives:String, paths:List<String>, direct:Boolean = false, call:suspend(String,JsonObject)->JsonElement = {_,_-> error("Unexpected request")}) {
        ui.setContent { MaterialTheme {
            var open by remember { mutableStateOf(true) }
            if(open) FilesCloudUploadContent("fixture",paths,
                {Json.parseToJsonElement("""{"nas_roots":$dirs,"drives":$drives,"copy_from_dsm":$direct}""").jsonObject},call,{open=false},{open=false})
        }}
    }
    private fun waitText(s:String) { ui.waitUntil(8000) { ui.onAllNodesWithText(s).fetchSemanticsNodes().isNotEmpty() } }
    @Test fun noMountsShownEvenWhenFileIsOutsideLocalShares() {
        show("[]",listOf("/home/u/private"))
        waitText(empty);ui.onNodeWithText(empty).assertIsDisplayed()
    }
    @Test fun newServiceReadsPersonalHomeWithDsmSession() {
        val submitted=CopyOnWriteArrayList<JsonObject>()
        show("[$available]",listOf("/home/Downloads/private.txt"),direct=true) { action,q ->
            when(action){
                "list" -> Json.parseToJsonElement("""{"content":[],"total":0}""")
                "copy_from_dsm" -> {submitted+=q;JsonPrimitive(1)}
                else -> error("Unexpected action: $action")
            }
        }
        waitText("My Quark");ui.onNodeWithText("My Quark").performClick()
        waitText(bi("本页没有子文件夹","No folders on this page"))
        ui.onNodeWithText(bi("上传到这里","Upload here")).performClick()
        ui.waitUntil(8000){submitted.size==1}
        assertEquals("/home/Downloads",submitted.single().getValue("dir").jsonPrimitive.content)
        assertEquals("/SynoHub/7/q",submitted.single().getValue("destination").jsonPrimitive.content)
    }
    @Test fun showsOnlyMountedDestinationsAndSubmitsRemainingParentsWithoutReplayingAcceptedCopy() {
        val submitted = CopyOnWriteArrayList<String>()
        var failOnce=true
        show("[$available,$offline]",listOf("/video/a/first","/video/b/second")) { action,q ->
            when(action){
                "list" -> Json.parseToJsonElement("""{"content":[{"name":"backup","is_dir":true,"size":0}],"total":1}""")
                "copy" -> {
                    val from=q.getValue("dir").jsonPrimitive.content
                    assertEquals("/SynoHub/7/q/backup",q.getValue("destination").jsonPrimitive.content)
                    if(from=="/NAS/video/b" && failOnce) { failOnce=false;error("Fixture refusal") }
                    submitted += from; JsonPrimitive(1)
                }
                else -> error("Unexpected action: $action")
            }
        }
        waitText("My Quark")
        ui.onNodeWithText("Old drive").assertIsNotEnabled()
        ui.onNodeWithText("video").assertDoesNotExist()
        ui.onNodeWithText("My Quark").performClick()
        waitText("backup");ui.onNodeWithText("backup").performClick()
        waitText("My Quark/backup")
        val upload=ui.onNodeWithText(bi("上传到这里","Upload here"))
        upload.assertIsEnabled().performClick()
        waitText("Fixture refusal")
        assertEquals(listOf("/NAS/video/a"),submitted.toList())
        upload.performClick()
        ui.waitUntil(8000){submitted.size==2}
        assertEquals(listOf("/NAS/video/a","/NAS/video/b"),submitted.toList())
    }
}
