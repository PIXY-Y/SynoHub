package com.synohub.feature.photos

import android.graphics.Bitmap
import android.graphics.Canvas as BitmapCanvas
import android.graphics.Paint
import android.graphics.Rect
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.core.graphics.drawable.toBitmap
import coil.ImageLoader
import coil.request.ImageRequest
import coil.request.SuccessResult
import com.synohub.core.dsm.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*
import java.io.ByteArrayOutputStream
import kotlin.math.*

internal data class FaceBox(val x0:Float,val y0:Float,val x1:Float,val y1:Float) {
    init { require(x0 in 0f..1f && x1 in 0f..1f && y0 in 0f..1f && y1 in 0f..1f && x0<x1 && y0<y1) }
    fun json() = buildJsonObject {
        put("top_left", buildJsonObject { put("x",x0); put("y",y0) })
        put("bottom_right", buildJsonObject { put("x",x1); put("y",y1) })
    }
}
internal data class FaceImageRect(val left:Float,val top:Float,val width:Float,val height:Float)
internal fun faceImageRect(imageW:Int,imageH:Int,viewW:Float,viewH:Float):FaceImageRect {
    require(imageW>0 && imageH>0 && viewW>0 && viewH>0)
    val scale=min(viewW/imageW,viewH/imageH)
    return FaceImageRect((viewW-imageW*scale)/2,(viewH-imageH*scale)/2,imageW*scale,imageH*scale)
}

// Synology's crop is a square in the displayed, upright image, not a square in normalized coordinates.
internal fun faceFromDrag(r:FaceImageRect,sx:Float,sy:Float,ex:Float,ey:Float,minPx:Float):FaceBox? {
    val x=sx-r.left; val y=sy-r.top
    if(x !in 0f..r.width || y !in 0f..r.height) return null
    val dx=ex-sx; val dy=ey-sy
    val side=minOf(max(abs(dx),abs(dy)),if(dx<0)x else r.width-x,if(dy<0)y else r.height-y,.6f*r.height)
    if(side<minPx || side<=0) return null
    val endX = if(dx<0)x-side else x+side
    val endY = if(dy<0)y-side else y+side
    return FaceBox((min(x,endX)/r.width).coerceIn(0f,1f),(min(y,endY)/r.height).coerceIn(0f,1f),
        (max(x,endX)/r.width).coerceIn(0f,1f),(max(y,endY)/r.height).coerceIn(0f,1f))
}
internal data class FacePixels(val x0:Int,val y0:Int,val x1:Int,val y1:Int,val size:Int)
internal fun facePixels(width:Int,height:Int,b:FaceBox):FacePixels {
    require(width>0 && height>0)
    val x0=(b.x0*width).roundToInt().coerceIn(0,width-1)
    val y0=(b.y0*height).roundToInt().coerceIn(0,height-1)
    val x1=(b.x1*width).roundToInt().coerceIn(x0+1,width)
    val y1=(b.y1*height).roundToInt().coerceIn(y0+1,height)
    return FacePixels(x0,y0,x1,y1,minOf(256,x1-x0,y1-y0))
}
internal fun cropFace(source:Bitmap,b:FaceBox):Bitmap {
    val p=facePixels(source.width,source.height,b)
    return Bitmap.createBitmap(p.size,p.size,Bitmap.Config.ARGB_8888).also { bmp ->
        BitmapCanvas(bmp).drawBitmap(source,Rect(p.x0,p.y0,p.x1,p.y1),Rect(0,0,p.size,p.size),Paint(Paint.FILTER_BITMAP_FLAG))
    }
}

internal suspend fun PhotosRepository.createFace(item:PhotoItem,box:FaceBox,name:String,personId:Long?,tempId:String):Long {
    require(!item.isVideo && name.isNotBlank() && (personId==null || personId>0))
    check(canOrganize(item)) {bi("没有此照片的整理权限", "You do not have permission to organize this photo")}
    val face=buildJsonObject {
        put("face_id_temp",tempId);put("face_bounding_box",box.json())
        if(personId!=null)put("person_id",personId) else put("name",name.trim())
    }
    val data=client.post("${item.space.apiPrefix}.Browse.Person",3,"add_face",
        mapOf("id_item" to item.id.toString(),"face" to JsonArray(listOf(face)).toString()))
    val confirmed=data.arr("list").orEmpty().mapNotNull { it as? JsonObject }.singleOrNull { it.str("face_id_temp")==tempId }
    return confirmed?.longVal("face_id")?.takeIf {it>0} ?: error(bi("NAS 未确认对应的人脸编号，未上传裁片。请先重新打开照片检查标记。", "The NAS did not confirm the face ID. No crop was uploaded. Reopen the photo and check its markers."))
}

internal suspend fun PhotosRepository.uploadFace(item:PhotoItem,faceId:Long,bytes:ByteArray) {
    require(faceId>0 && bytes.isNotEmpty())
    check(canOrganize(item)) {bi("没有此照片的整理权限", "You do not have permission to organize this photo")}
    client.postMultipart("${item.space.apiPrefix}.Upload.Face",1,"upload",mapOf("face_id" to faceId.toString()),
        "file","face.jpg","image/jpeg",bytes.size.toLong()){bytes.inputStream()}
}

@Composable
internal fun ManualFaceDialog(item:PhotoItem,vm:PhotosViewModel,baseUrl:String,loader:ImageLoader,dismiss:()->Unit,done:()->Unit) {
    val context=LocalContext.current
    val scope=rememberCoroutineScope()
    var image by remember(item) {mutableStateOf<Bitmap?>(null)}
    var box by remember(item) {mutableStateOf<FaceBox?>(null)}
    var draft by remember {mutableStateOf<FaceBox?>(null)}
    var preview by remember(image,box) {mutableStateOf<Bitmap?>(null)}
    var name by remember {mutableStateOf("")}
    var target by remember {mutableStateOf<Long?>(null)}
    var suggestions by remember {mutableStateOf(emptyList<Pair<Long,String>>())}
    var faceId by remember {mutableStateOf<Long?>(null)}
    var locked by remember {mutableStateOf(false)}
    var busy by remember {mutableStateOf(false)}
    var error by remember {mutableStateOf<String?>(null)}
    LaunchedEffect(item,baseUrl) {
        try {
            // The same upright XL thumbnail supplies both the editing coordinates and the actual JPEG pixels.
            val result=loader.execute(ImageRequest.Builder(context).data(vm.thumbUrl(item,true,baseUrl)).allowHardware(false)
                .size(coil.size.Size.ORIGINAL).build())
            check(result is SuccessResult) {bi("NAS 照片预览载入失败", "Could not load the NAS photo preview")}
            image=result.drawable.toBitmap()
        } catch(e:CancellationException){throw e} catch(e:Exception){error=e.message}
    }
    LaunchedEffect(image,box) {
        val src=image; val selection=box
        preview=if(src!=null && selection!=null) withContext(Dispatchers.Default){cropFace(src,selection)} else null
    }
    LaunchedEffect(name,target) {
        suggestions=emptyList()
        if(name.isBlank() || target!=null || locked) return@LaunchedEffect
        delay(300)
        try {
            val data=vm.repository.client.get("${item.space.apiPrefix}.Browse.Person",3,"suggest",mapOf("name_prefix" to name.trim(),"limit" to "5"))
            suggestions=data.arr("list").orEmpty().mapNotNull {
                val row=it.jsonObject;val id=row.longVal("id");val label=row.str("name")
                if(id>0 && label.isNotBlank()) id to label else null
            }
        } catch(e:CancellationException){throw e} catch(_:Exception){}
    }
    Dialog(onDismissRequest={if(!busy)dismiss()}) {
        Surface(shape=MaterialTheme.shapes.large) {
            LazyColumn(Modifier.fillMaxWidth().heightIn(max=650.dp),contentPadding=PaddingValues(14.dp),verticalArrangement=Arrangement.spacedBy(6.dp)) {
                item {Text(bi("手动框选人脸", "Select a face manually"),style=MaterialTheme.typography.titleMedium); Text(bi("从脸部一角向对角拖出方框；可重新拖选，检查裁片后再保存。", "Drag between opposite corners of the face. You can redraw the box and review the crop before saving."),style=MaterialTheme.typography.bodySmall)}
                item {
                    val src=image
                    if(src==null && error==null) CircularProgressIndicator() else if(src!=null)
                        Box(Modifier.fillMaxWidth().height(245.dp).background(Color.Black)
                            .pointerInput(src,locked,busy) {
                                if(locked || busy) return@pointerInput
                                val r=faceImageRect(src.width,src.height,size.width.toFloat(),size.height.toFloat())
                                var start=Offset.Zero
                                detectDragGestures(onDragStart={start=it;draft=null},onDragEnd={
                                    draft?.let{box=it}; draft=null
                                },onDragCancel={draft=null}) {change,_ ->
                                    draft=faceFromDrag(r,start.x,start.y,change.position.x,change.position.y,36.dp.toPx())
                                    change.consume()
                                }
                            }) {
                            Image(src.asImageBitmap(),item.filename,Modifier.fillMaxSize(),contentScale=ContentScale.Fit)
                            Canvas(Modifier.fillMaxSize()) {
                                val bounds=draft ?: box ?: return@Canvas
                                val r=faceImageRect(src.width,src.height,size.width,size.height)
                                val origin=Offset(r.left+r.width*bounds.x0,r.top+r.height*bounds.y0)
                                val extent=Size(r.width*(bounds.x1-bounds.x0),r.height*(bounds.y1-bounds.y0))
                                drawRect(Color.Black,origin,extent,style=Stroke(width=4.dp.toPx()))
                                drawRect(Color.White,origin,extent,style=Stroke(width=2.dp.toPx()))
                            }
                        }
                }
                item {
                    preview?.let { bitmap ->
                        Row(verticalAlignment=Alignment.CenterVertically) {
                            Image(bitmap.asImageBitmap(),bi("将上传的人脸裁片", "Face crop to upload"),Modifier.size(72.dp))
                            Text(bi("裁片预览 · ${bitmap.width}×${bitmap.height}", "Crop preview · ${bitmap.width}×${bitmap.height}"),Modifier.padding(8.dp))
                        }
                    }
                    OutlinedTextField(name,{name=it;target=null},label={Text(bi("人物姓名", "Person’s name"))},singleLine=true,enabled=!locked && !busy)
                }
                if(!locked) items(suggestions,key={it.first}) { p ->
                    TextButton(enabled=!busy,onClick={target=p.first;name=p.second}) {Text(bi("选择已有人物：${p.second}", "Choose existing person: ${p.second}"))}
                }
                item {
                    error?.let {Text(it,color=MaterialTheme.colorScheme.error)}
                    Row(horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                        TextButton(enabled=!busy,onClick=dismiss){Text(bi("关闭", "Close"))}
                        Button(enabled=!busy && (!locked || faceId!=null) && preview!=null && name.isNotBlank(),onClick={
                            val b=box ?: return@Button;val crop=preview ?: return@Button
                            busy=true;error=null
                            scope.launch {
                                try {
                                    val jpeg=withContext(Dispatchers.Default){ByteArrayOutputStream().use {
                                        check(crop.compress(Bitmap.CompressFormat.JPEG,92,it)) {bi("裁片编码失败", "Could not encode the crop")};it.toByteArray()
                                    }}
                                    if(faceId==null) {
                                        locked=true
                                        faceId=vm.repository.createFace(item,b,name,target,"${item.id}-0")
                                    }
                                    vm.repository.uploadFace(item,faceId!!,jpeg)
                                    done()
                                } catch(e:CancellationException){throw e} catch(e:Exception){
                                    error=if(faceId!=null) bi("人物已创建，裁片未确认上传。可以只重传裁片：${e.message}", "The person was created, but the crop upload was not confirmed. Retry just the crop: ${e.message}")
                                        else bi("人脸创建未获确认：${e.message}。请关闭后检查 NAS 记录。", "Face creation was not confirmed: ${e.message}. Close and check the NAS record.")
                                } finally {busy=false}
                            }
                        }) {Text(if(busy)bi("正在保存…", "Saving…") else if(faceId!=null)bi("重传裁片", "Retry crop upload") else bi("保存人脸和裁片", "Save face and crop"))}
                    }
                }
            }
        }
    }
}
