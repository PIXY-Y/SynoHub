package com.synohub.feature.files

import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import com.synohub.core.dsm.bi
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList

/** Exercise the actual picker; the server's directory tree is the only fixture. */
class DriveTransferPickerUiTest{
    @get:Rule val ui=createAndroidComposeRule<ComponentActivity>()
    private val ns=listOf(DriveRoot("Local share","/NAS"))
    private val cs=listOf(DriveRoot("Drive A","/cloud/a","Quark"),DriveRoot("Drive B","/cloud/b","BaiduNetdisk"))
    private val copies=CopyOnWriteArrayList<JsonObject>()
    private val made=CopyOnWriteArrayList<String>()
    private val dirCalls=CopyOnWriteArrayList<String>()
    private fun call(op:String,q:JsonObject):JsonElement {
        val path=q.getValue("dir").jsonPrimitive.content
        return when(op){
            "copy"->{copies+=q;JsonPrimitive(2)}
            "mkdir"->{made+=path+"/"+q.getValue("name").jsonPrimitive.content;JsonPrimitive(true)}
            "list"->{
                dirCalls+=path
                val rows=when(path){
                    "/NAS"->listOf("文档.txt" to false,"family" to true)
                    "/cloud/a"->listOf("current" to true)
                    "/cloud/b"->listOf("inbox" to true)
                    "/cloud/a/current","/cloud/b/inbox","/NAS/family"->emptyList()
                    else->{check(path in made){"unknown folder"};emptyList()}
                }
                buildJsonObject{put("total",rows.size);put("content",buildJsonArray{rows.forEach{(n,d)->add(buildJsonObject{put("name",n);put("is_dir",d);put("size",0)})}})}
            }
            else->error("Unexpected: "+op)
        }
    }
    private fun text(s:String)=ui.onNodeWithText(s)
    private fun awaitText(s:String){ui.waitUntil(8000){ui.onAllNodesWithText(s).fetchSemanticsNodes().isNotEmpty()}}
    @Test fun uploadSelectsFileAndWholeFolderChangesDriveAndCreatesDestinationBeforeSingleSubmission(){
        val owner=UUID.randomUUID().toString()
        ui.setContent { MaterialTheme{
            var show by remember{mutableStateOf(true)}
            if(show)DriveTransferPicker(DriveTransfer(false,currentCloud="/cloud/a/current"),owner,ns,cs,::call,{show=false}){show=false}
        }}
        val item="文档.txt"
        awaitText(item);ui.onNodeWithContentDescription(bi("选择 $item","Select $item")).performClick()
        ui.onNodeWithContentDescription(bi("选择 family","Select family")).performClick()
        text(bi("下一步（2）","Next (2)")).performClick()
        awaitText("Drive A/current")
        text(bi("更改目标位置","Change location")).performClick()
        text("Drive B").performClick();awaitText("inbox");text("inbox").performClick()
        text(bi("新建文件夹","New folder")).performClick()
        ui.onNode(hasSetTextAction()).performTextInput("target")
        text(bi("创建并进入","Create and open")).performClick()
        awaitText("Drive B/inbox/target")
        text(bi("上传到这里","Upload here")).performClick()
        ui.waitUntil(8000){copies.size==1}
        assertEquals("/cloud/b/inbox/target",copies.single().getValue("destination").jsonPrimitive.content)
        assertEquals(listOf(item,"family"),copies.single().getValue("names").jsonArray.map{it.jsonPrimitive.content})
        assertEquals(listOf("/cloud/b/inbox/target"),made.toList())
        assertFalse("/NAS/family" in dirCalls)
    }
    @Test fun missingLastDownloadFolderFallsBackToMountAndPersistsOnlyAfterNasAccepts(){
        val owner=UUID.randomUUID().toString();val key=driveDestinationKey(owner,true)
        val prefs=ui.activity.getSharedPreferences("nas_drive_destinations",0)
        prefs.edit().putString(key,"/NAS/missing").commit()
        try{
            ui.setContent { MaterialTheme{
                var show by remember{mutableStateOf(true)}
                if(show)DriveTransferPicker(DriveTransfer(true,DriveBatch("/cloud/a",listOf("x","y"))),owner,ns,cs,::call,{show=false}){show=false}
            }}
            awaitText("family");assertEquals(listOf("/NAS/missing","/NAS"),dirCalls.toList())
            text("family").performClick();awaitText("Local share/family")
            awaitText(bi("实际保存到：Local share/family/夸克网盘","Save to: Local share/family/夸克网盘"))
            assertEquals("/NAS/missing",prefs.getString(key,null))
            text(bi("下载到这里","Download here")).performClick()
            ui.waitUntil(8000){prefs.getString(key,null)=="/NAS/family"}
            assertEquals(1,copies.size)
            assertEquals(listOf("/NAS/family/夸克网盘"),made.toList())
            assertEquals("/NAS/family/夸克网盘",copies.single().getValue("destination").jsonPrimitive.content)
        }finally{prefs.edit().remove(key).apply()}
    }
    @Test fun baiduDownloadUsesProviderNotAliasAndReusesSelectedProviderFolder(){
        val folder="百度网盘"
        val parent="/NAS/family/$folder"
        val roots=listOf(DriveRoot("My NAS","/NAS"))
        val owner=UUID.randomUUID().toString()
        val prefs=ui.activity.getSharedPreferences("nas_drive_destinations",0)
        val key=driveDestinationKey(owner,true)
        prefs.edit().putString(key,parent).commit()
        made+=parent
        try{
            ui.setContent { MaterialTheme{
                var show by remember{mutableStateOf(true)}
                if(show)DriveTransferPicker(DriveTransfer(true,DriveBatch("/cloud/b",listOf("picture.jpg"))),owner,roots,cs,::call,{show=false}){show=false}
            }}
            awaitText(bi("实际保存到：My NAS/family/$folder","Save to: My NAS/family/$folder"))
            text(bi("下载到这里","Download here")).performClick()
            ui.waitUntil(8000){copies.size==1}
            assertEquals(listOf(parent),made.toList())
            assertEquals(parent,copies.single().getValue("destination").jsonPrimitive.content)
        }finally{prefs.edit().remove(key).apply()}
    }
}
