package com.synohub.feature.photos

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.RotateLeft
import androidx.compose.material.icons.outlined.CropFree
import androidx.compose.material.icons.outlined.Face
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import coil.ImageLoader
import coil.compose.AsyncImage
import com.synohub.core.dsm.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.json.*
import java.time.*
import java.time.format.DateTimeFormatter
import java.time.format.ResolverStyle
import java.util.Locale

private val cameraTime = DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm:ss", Locale.ROOT).withResolverStyle(ResolverStyle.STRICT)
internal fun organizeEpoch(text: String): Long = LocalDateTime.parse(text.trim(),cameraTime).toEpochSecond(ZoneOffset.UTC)
private fun formatCameraTime(epoch:Long) = LocalDateTime.ofEpochSecond(epoch,0,ZoneOffset.UTC).format(cameraTime)
internal data class DetectedFace(val id:Long, val name:String, val cacheKey:String)
private data class NameChoice(val id:Long, val name:String)

internal suspend fun PhotosRepository.canOrganize(item:PhotoItem):Boolean {
    if(item.receivedAlbum || item.albumId != null || item.id <= 0) return false
    if(item.space == PhotoSpace.PERSONAL) return true
    val settings = client.get("SYNO.Foto.Setting.User",1,"get")
    if(settings.str("team_space_permission") == "management") return true
    val entry = client.get("SYNO.FotoTeam.Browse.Item",7,"get",mapOf("id" to "[${item.id}]","additional" to """["folder"]"""))
        .arr("list")?.singleOrNull() as? JsonObject ?: return false
    if(entry.longVal("id") != item.id) return false
    val folderId = entry.longVal("folder_id",-1L).takeIf { it>=0 } ?: return false
    val folder = client.get("SYNO.FotoTeam.Browse.Folder",2,"get",mapOf("id" to folderId.toString(),"additional" to """["access_permission"]"""))
        .obj("folder") ?: return false
    if(folder.longVal("id",-1L) != folderId) return false
    val access=folder.obj("additional")?.obj("access_permission") ?: return false
    return access.boolVal("manage") || access.boolVal("own")
}

private suspend fun PhotosRepository.faces(item:PhotoItem):List<DetectedFace> {
    val data = client.get("${item.space.apiPrefix}.Browse.Item",7,"list_face",
        mapOf("id_item" to item.id.toString(), "additional" to """["thumbnail"]"""))
    return (data.arr("list") ?: error(bi("Photos 未返回人脸列表", "Photos did not return the face list"))).map {
        val row = it.jsonObject
        val id = row.longVal("face_id")
        check(id > 0L) { bi("Photos 未返回人脸编号", "Photos did not return a face ID") }
        DetectedFace(id,row.str("name"),row.obj("additional")?.obj("thumbnail")?.str("cache_key").orEmpty())
    }
}

internal sealed interface OrganizeEdit {
    data class Time(val epoch:Long):OrganizeEdit
    data object TurnLeft:OrganizeEdit
    data class Mark(val face:Long,val name:String,val existingPerson:Long?=null):OrganizeEdit
}

internal suspend fun PhotosRepository.organizePhoto(item:PhotoItem, edit:OrganizeEdit):PhotoItem {
    check(canOrganize(item)) { bi("当前项目没有原始照片的整理权限", "You do not have permission to organize the original photo") }
    val api = "${item.space.apiPrefix}.Browse.Item"
    val result = when(edit) {
        is OrganizeEdit.Time -> client.post(api,7,"set",mapOf("id" to "[${item.id}]","time" to edit.epoch.toString()))
        OrganizeEdit.TurnLeft -> {
            require(!item.isVideo) { bi("视频不支持照片旋转", "Rotation is not supported for videos") }
            client.post(api,7,"set",mapOf("id" to "[${item.id}]","rotate_action" to "counter_clockwise"))
        }
        is OrganizeEdit.Mark -> {
            require(edit.name.isNotBlank() && (edit.existingPerson == null || edit.existingPerson > 0))
            check(faces(item).any { it.id == edit.face }) { bi("这张照片的人脸已更新，请重新选择", "The faces in this photo have changed. Select again.") }
            client.post("${item.space.apiPrefix}.Browse.Person",1,"separate",buildMap {
                put("face_id","[${edit.face}]"); put("name",edit.name.trim())
                edit.existingPerson?.let { put("target_id",it.toString()) }
            })
        }
    }
    check(result.arr("error_list").isNullOrEmpty()) { bi("Photos 未更新此项目", "Photos did not update this item") }
    if(edit is OrganizeEdit.Mark) return item
    val data = client.get(api,7,"get",mapOf("id" to "[${item.id}]","additional" to """["thumbnail","video_meta"]"""))
    return parsePhotoItems(data,item.space).singleOrNull { it.id==item.id } ?: error(bi("操作已提交，但重新读取项目失败", "The operation was submitted, but the updated item could not be loaded"))
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PhotoOrganize(item:PhotoItem, vm:PhotosViewModel, baseUrl:String, loader:ImageLoader, onUpdated:(PhotoItem)->Unit) {
    var permitted by remember(item.id,item.space,item.albumId,item.receivedAlbum) { mutableStateOf(false) }
    LaunchedEffect(item.id,item.space,item.albumId,item.receivedAlbum) {
        try { permitted = vm.repository.canOrganize(item) }
        catch(e:CancellationException){throw e} catch(_:Exception){ permitted = false }
    }
    if(!permitted) return
    var op by remember(item.id) { mutableStateOf("") }
    var message by remember(item.id) { mutableStateOf<String?>(null) }
    var failure by remember(item.id) { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    fun save(change:OrganizeEdit) {
        if(busy) return
        busy=true;failure=null
        scope.launch {
            try {
                val refreshed = vm.repository.organizePhoto(item,change)
                op=""; message=when(change) { is OrganizeEdit.Time -> bi("拍摄时间已保存", "Date taken saved"); OrganizeEdit.TurnLeft -> bi("已向左旋转，NAS 可能需要片刻更新缩略图", "Rotated left. The NAS may need a moment to update the thumbnail."); is OrganizeEdit.Mark -> bi("人物标记已保存", "Face tags saved") }
                onUpdated(refreshed)
                vm.reload()
            } catch(e:CancellationException){throw e} catch(e:Exception){failure=e.message ?: bi("保存失败", "Could not save")} finally {busy=false}
        }
    }
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
    Text(bi("照片整理", "Organize photo"), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        FilledTonalButton(onClick = { failure = null; op = "time" }, contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)) {
            Icon(Icons.Outlined.Schedule, null, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(5.dp))
            Text(bi("拍摄时间", "Date taken"))
        }
        if (!item.isVideo) {
            FilledTonalButton(onClick = { failure = null; op = "rotate" }, contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)) {
                Icon(Icons.AutoMirrored.Outlined.RotateLeft, null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(5.dp))
                Text(bi("向左旋转", "Rotate left"))
            }
        }
        if (!item.isVideo && vm.repository.client.isApiAvailable("${item.space.apiPrefix}.Browse.Person")) {
            FilledTonalButton(onClick = { failure = null; op = "faces" }, contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)) {
                Icon(Icons.Outlined.Face, null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(5.dp))
                Text(bi("标记人物", "Tag people"))
            }
        }
        if (!item.isVideo && vm.repository.client.isApiAvailable("${item.space.apiPrefix}.Upload.Face") &&
            (vm.repository.client.apiRegistry.resolve("${item.space.apiPrefix}.Browse.Person", 3)?.version ?: 0) >= 3) {
            FilledTonalButton(onClick = { failure = null; op = "manual" }, contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)) {
                Icon(Icons.Outlined.CropFree, null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(5.dp))
                Text(bi("手动框选人脸", "Select a face manually"))
            }
        }
    }
    message?.let {
        Surface(shape = RoundedCornerShape(8.dp), color = MaterialTheme.colorScheme.secondaryContainer) {
            Text(it, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp))
        }
    }
    when(op) {
        "time" -> {
            var value by remember { mutableStateOf(if(item.timeEpochSec>0) formatCameraTime(item.timeEpochSec) else "") }
            val timestamp = runCatching { organizeEpoch(value) }.getOrNull()
            AlertDialog(onDismissRequest={if(!busy)op=""},title={Text(bi("调整拍摄时间", "Adjust date taken"))},text={
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value,{value=it},enabled=!busy,singleLine=true,label={Text(bi("年-月-日 时:分:秒", "YYYY-MM-DD HH:mm:ss"))},placeholder={Text("2026-04-25 13:45:00")})
                    Text(bi("输入相机记录的日期和时间。", "Enter the date and time recorded by the camera."),style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
                    failure?.let { Text(it,color=MaterialTheme.colorScheme.error) }
                }
            },confirmButton={Button(enabled=timestamp!=null && !busy,onClick={timestamp?.let{save(OrganizeEdit.Time(it))}}){Text(bi("保存", "Save"))}},
                dismissButton={TextButton(enabled=!busy,onClick={op=""}){Text(bi("取消", "Cancel"))}})
        }
        "rotate" -> AlertDialog(onDismissRequest={if(!busy)op=""},title={Text(bi("向左旋转 90°？", "Rotate 90° to the left?"))},text={Column {Text(bi("将在 NAS 上更新「${item.filename}」的显示方向。", "The display orientation of “${item.filename}” will be updated on the NAS."));failure?.let { Text(it,color=MaterialTheme.colorScheme.error) }}},
            confirmButton={Button(enabled=!busy,onClick={save(OrganizeEdit.TurnLeft)}){Text(bi("旋转", "Rotate"))}},dismissButton={TextButton(enabled=!busy,onClick={op=""}){Text(bi("取消", "Cancel"))}})
        "faces" -> MarkFaceDialog(item,vm.repository,baseUrl,loader,busy,failure,{op=""},::save)
        "manual" -> ManualFaceDialog(item,vm,baseUrl,loader,{op=""}) {
            op=""; message=bi("已保存人脸标记", "Face tags saved"); vm.reload()
        }
    }
}

@Composable
private fun MarkFaceDialog(item:PhotoItem,repo:PhotosRepository,baseUrl:String,loader:ImageLoader,busy:Boolean,
    writeError:String?,dismiss:()->Unit,save:(OrganizeEdit.Mark)->Unit) {
    var faces by remember { mutableStateOf<List<DetectedFace>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var chosen by remember { mutableStateOf<DetectedFace?>(null) }
    var name by remember { mutableStateOf("") }
    var person by remember { mutableStateOf<NameChoice?>(null) }
    var suggest by remember { mutableStateOf(emptyList<NameChoice>()) }
    LaunchedEffect(item) {
        try { faces=repo.faces(item) } catch(e:CancellationException){throw e} catch(e:Exception){error=e.message}
    }
    LaunchedEffect(name,person,chosen) {
        suggest=emptyList()
        if(name.isBlank() || person!=null || chosen==null) return@LaunchedEffect
        delay(250)
        try {
            val r=repo.client.get("${item.space.apiPrefix}.Browse.Person",3,"suggest",mapOf("name_prefix" to name.trim(),"limit" to "6"))
            suggest=r.arr("list").orEmpty().mapNotNull {
                val row=it.jsonObject
                if(row.longVal("id")>0 && row.str("name").isNotBlank()) NameChoice(row.longVal("id"),row.str("name")) else null
            }
        } catch(e:CancellationException){throw e} catch(_:Exception){ }
    }
    AlertDialog(onDismissRequest={if(!busy)dismiss()},title={Text(bi("标记照片中已检测的人脸", "Tag detected faces"))},text={
        LazyColumn(Modifier.fillMaxWidth().heightIn(max=360.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if(faces==null && error==null) item { CircularProgressIndicator() }
            if(faces?.isEmpty()==true) item {Text(bi("NAS 尚未在这张照片中识别到人脸。", "The NAS has not recognized any faces in this photo yet."))}
            items(faces.orEmpty(),key={ it.id }) { row ->
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = if (chosen == row) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.6f)
                    else MaterialTheme.colorScheme.surfaceContainerLow,
                    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable(enabled = !busy) { chosen = row; name = row.name; person = null }
                ) {
                    Row(Modifier.padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(chosen==row, null)
                        val url=repo.thumbnailUrl(item.space,row.id,row.cacheKey,"sm",baseUrl,type="face")
                        AsyncImage(url,null,imageLoader=loader,contentScale=ContentScale.Crop,
                            modifier=Modifier.padding(4.dp).size(44.dp).clip(CircleShape))
                        Spacer(Modifier.width(6.dp))
                        Text(row.name.ifBlank { bi("未命名人脸 #${row.id}", "Unnamed face #${row.id}") }, fontWeight = FontWeight.Medium)
                    }
                }
            }
            if(chosen!=null) {
                item { OutlinedTextField(name,{name=it;person=null},singleLine=true,enabled=!busy,label={Text(bi("人物姓名", "Person’s name"))},modifier=Modifier.fillMaxWidth()) }
                items(suggest,key={it.id}) { candidate ->
                    FilledTonalButton(enabled=!busy,onClick={name=candidate.name;person=candidate},modifier=Modifier.fillMaxWidth()) { Text(bi("选择已有人物：${candidate.name}", "Choose existing person: ${candidate.name}")) }
                }
            }
            (error ?: writeError)?.let { msg->item {Text(msg,color=MaterialTheme.colorScheme.error)} }
        }
    },confirmButton={Button(enabled=!busy && chosen!=null && name.isNotBlank(),onClick={
        chosen?.let {save(OrganizeEdit.Mark(it.id,name,person?.id))}
    }){Text(bi("保存标记", "Save tags"))}},dismissButton={TextButton(enabled=!busy,onClick=dismiss){Text(bi("取消", "Cancel"))}})
}
