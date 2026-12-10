package com.synohub.feature.photos

import com.synohub.core.player.videoCoverPlaceholder

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import coil.ImageLoader
import coil.compose.AsyncImage
import com.synohub.core.dsm.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.serialization.json.*

internal data class SimilarStack(val id: Long, val top: Long, val members: List<Long>, val cover: PhotoItem)
internal fun parseStacks(data: JsonObject, space: PhotoSpace): List<SimilarStack> {
    val raw = data.arr("list") ?: error(bi("Photos 未返回相似堆叠", "Photos did not return the similar-photo stacks"))
    return parsePhotoItems(data, space).zip(raw).map { (photo,row) ->
        val info = row.jsonObject.obj("similar") ?: error(bi("Photos 未返回堆叠成员信息", "Photos did not return stack member details"))
        val ids = when (val members = info["item_id"]) {
            is JsonArray -> members.toList()
            is JsonObject -> members.values.toList()
            else -> error(bi("Photos 未返回堆叠成员", "Photos did not return any stack members"))
        }.map { it.jsonPrimitive.long }.distinct()
        val id = info.longVal("id"); val top = info.longVal("top_pick")
        check(id > 0 && ids.isNotEmpty() && ids.all { it > 0 } && top in ids) { bi("Photos 返回了无效的堆叠", "Photos returned an invalid stack") }
        SimilarStack(id, top, ids, photo)
    }
}

internal fun stackMutation(space: PhotoSpace, stack: SimilarStack, newCover: Long?): AlbumCall {
    val api = "${space.apiPrefix}.Browse.Similar"
    if (newCover == null) return AlbumCall(api, "ungroup", mapOf("id" to "[${stack.id}]"))
    require(newCover in stack.members)
    return AlbumCall(api, "set_top_pick", mapOf("id" to stack.id.toString(), "item_id" to newCover.toString()))
}

@Composable
internal fun PhotoSimilarStacks(vm: PhotosViewModel, space: PhotoSpace, baseUrl: String, loader: ImageLoader,
    open: (List<PhotoItem>,Int) -> Unit, selection: PhotoResultSelection) {
    var group by remember { mutableStateOf<SimilarStack?>(null) }
    var refresh by remember { mutableIntStateOf(0) }
    var status by remember { mutableStateOf<String?>(null) }
    val client = vm.repository.client
    BackHandler(enabled = group != null) { if (selection.active) selection.clear() else group = null }
    val selected = group
    if (selected == null) {
        LaunchedEffect(space, refresh) {
            try {
                val data = client.get("${space.apiPrefix}.Browse.Similar",1,"get_status")
                val waiting = data.intVal("waiting_count")
                status = when {
                    waiting > 0 -> bi("NAS 还有 $waiting 项等待分析", "$waiting items await analysis on the NAS")
                    data.str("similar_clustering_stage") == "clustering" -> bi("NAS 正在归集相似照片", "The NAS is grouping similar photos")
                    else -> null
                }
            } catch (e: CancellationException) { throw e } catch (_: Exception) { status = null }
        }
        status?.let { Text(it, Modifier.padding(8.dp)) }
        key(refresh) {
            StackPages<SimilarStack>(space, { offset, limit ->
                parseStacks(client.get("${space.apiPrefix}.Browse.SimilarItem",2,"list_similar", mapOf(
                    "offset" to offset.toString(), "limit" to limit.toString(), "additional" to """["thumbnail","video_meta","folder"]""")), space)
            }, { it.id }) { _,_,stack ->
                Card(
                    onClick = { group = stack },
                    shape = RoundedCornerShape(14.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)
                ) {
                    Box {
                        AsyncImage(vm.thumbnailModel(stack.cover,false,baseUrl), bi("堆叠封面", "Stack cover"), error=videoCoverPlaceholder(stack.cover.isVideo), fallback=videoCoverPlaceholder(stack.cover.isVideo), imageLoader = loader, contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxWidth().aspectRatio(1.15f))
                        Surface(
                            color = Color.Black.copy(alpha = 0.65f),
                            shape = RoundedCornerShape(999.dp),
                            modifier = Modifier.align(Alignment.TopEnd).padding(6.dp)
                        ) {
                            Text(
                                bi("${stack.members.size} 张", "${stack.members.size} photos"),
                                color = Color.White,
                                style = MaterialTheme.typography.labelSmall,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                            )
                        }
                    }
                }
            }
        }
    } else {
        var unstack by remember(selected.id) { mutableStateOf(false) }
        var busy by remember { mutableStateOf(false) }
        var failure by remember { mutableStateOf<String?>(null) }
        val scope = rememberCoroutineScope()
        fun change(id: Long?) {
            if (busy) return
            busy = true; failure = null
            scope.launch {
                try {
                    val req = stackMutation(space, selected, id)
                    client.post(req.api,1,req.method,req.params)
                    refresh++
                    group = if (id == null) null else selected.copy(top = id)
                } catch (e: CancellationException) { throw e } catch (e: Exception) { failure = e.message }
                finally { busy = false }
            }
        }
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            TextButton(onClick = { if (selection.active) selection.clear() else group = null }, enabled = !busy) {
                Icon(Icons.AutoMirrored.Outlined.ArrowBack, null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp))
                Text(bi("所有堆叠", "All stacks"))
            }
            FilledTonalButton(onClick = { unstack = true }, enabled = !busy) { Text(bi("取消堆叠", "Unstack")) }
        }
        failure?.let { Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(horizontal = 12.dp)) }
        key(selected.id) {
            DiscoveryGrid(2, space, DiscoveryCategory.SIMILAR, bi("堆叠中没有照片", "No photos in this stack"),
                id = PhotoItem::id, load = { offset, limit ->
                    val ids = selected.members.drop(offset).take(limit)
                    if (ids.isEmpty()) emptyList() else {
                        val data = client.get("${space.apiPrefix}.Browse.Item",7,"get",mapOf(
                            "id" to JsonArray(ids.map { JsonPrimitive(it) }).toString(), "additional" to """["thumbnail","video_meta","folder"]"""))
                        check(data.arr("list") != null) { bi("Photos 未返回堆叠媒体", "Photos did not return media for this stack") }
                        val found = parsePhotoItems(data,space).associateBy { it.id }
                        ids.map { found[it] ?: error(bi("堆叠已更新或部分媒体不可见，请返回后刷新", "The stack changed or some items are no longer visible. Go back and refresh.")) }
                    }
                }, photoSelection = selection, viewModel = vm, baseUrl = baseUrl, onMutated = { changed, action ->
                if (action == PhotoBatchAction.DELETE) {
                    val deleted = changed.map { it.id }.toSet()
                    val remaining = selected.members.filterNot(deleted::contains)
                    group = if (remaining.isEmpty()) null else selected.copy(
                        top = selected.top.takeIf(remaining::contains) ?: remaining.first(), members = remaining)
                    refresh++
                }
            }) { rows, index, photo ->
                val source = LocalPhotoGridPageSource.current
                val openPaged = LocalPagedPhotoViewer.current
                Card(
                    shape = RoundedCornerShape(12.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)
                ) {
                    Column {
                        Box(Modifier.fillMaxWidth().aspectRatio(1f).photoResultClick(selection, photo) {
                            if (source != null && openPaged != null) openPaged(source, photo) else open(rows,index)
                        }) {
                            AsyncImage(vm.thumbnailModel(photo,false,baseUrl),photo.filename, error=videoCoverPlaceholder(photo.isVideo), fallback=videoCoverPlaceholder(photo.isVideo),imageLoader=loader,contentScale=ContentScale.Crop,
                                modifier=Modifier.fillMaxSize())
                            PhotoResultSelectionBadge(selection.contains(photo), Modifier.align(Alignment.TopEnd))
                        }
                        Box(Modifier.fillMaxWidth().padding(6.dp), contentAlignment = Alignment.Center) {
                            if (photo.id == selected.top) {
                                Text(bi("当前封面", "Current cover"), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.SemiBold)
                            } else {
                                TextButton(enabled = !busy, onClick = { change(photo.id) }, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)) {
                                    Text(bi("设为封面", "Set as cover"), style = MaterialTheme.typography.labelSmall)
                                }
                            }
                        }
                    }
                }
            }
        }
        if (unstack) AlertDialog(onDismissRequest={unstack=false}, title={Text(bi("取消堆叠？", "Unstack these photos?"))},
            text={Text(bi("这 ${selected.members.size} 项将独立显示，所有原件均保留。", "These ${selected.members.size} items will be shown separately. All originals will be kept."))}, confirmButton={
                TextButton(onClick={unstack=false; change(null)}) {Text(bi("取消堆叠", "Unstack"))}
            }, dismissButton={TextButton(onClick={unstack=false}) {Text(bi("返回", "Back"))}})
    }
}

@Composable
private fun <T> StackPages(space:PhotoSpace, load:suspend (Int,Int)->List<T>, id:(T)->Long, cell:@Composable (List<T>,Int,T)->Unit) {
    DiscoveryGrid(2,space,DiscoveryCategory.SIMILAR,bi("此空间暂无相似堆叠", "No similar-photo stacks in this space"),id,load,cell = cell)
}
