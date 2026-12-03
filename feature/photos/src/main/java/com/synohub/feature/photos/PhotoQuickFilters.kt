package com.synohub.feature.photos

import com.synohub.core.dsm.bi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.*

data class QuickChoice(val title: String, val value: JsonElement)
data class PhotoFilters(val values: Map<String, List<JsonElement>> = emptyMap()) {
    fun query(media: TimelineMedia): Map<String,String> = buildMap {
        this@PhotoFilters.values.forEach { (key, choices) -> if (choices.isNotEmpty()) put(key, JsonArray(choices).toString()) }
        if (containsKey("person")) put("person_policy", "or")
        if (containsKey("general_tag")) put("general_tag_policy", "or")
        when (media) {
            TimelineMedia.PHOTO -> put("item_type", "[0,2,3,4]")
            TimelineMedia.VIDEO -> put("item_type", "[1,5]")
            TimelineMedia.ALL -> Unit
        }
    }
}
internal val quickLabels get() = linkedMapOf("time" to bi("拍摄日期", "Date taken"), "rating" to bi("评级", "Rating"), "favorite" to bi("收藏", "Favorite"),
    "person" to bi("人物", "People"), "concept" to bi("主题", "Subjects"), "geocoding" to bi("地点", "Places"), "general_tag" to bi("标签", "Tags"),
    "camera" to bi("相机", "Camera"), "lens" to bi("镜头", "Lens"), "aperture" to bi("光圈", "Aperture"), "iso" to "ISO", "exposure_time_group" to bi("快门", "Shutter speed"),
    "focal_length_group" to bi("焦距", "Focal length"), "flash" to bi("闪光灯", "Flash"), "folder_filter" to bi("文件夹", "Folder"))

internal fun quickChoices(data: JsonObject): Map<String,List<QuickChoice>> = buildMap {
    for ((key, _) in quickLabels) {
        fun choices(rows: JsonArray, parents: List<String>): List<QuickChoice> = buildList {
            for (r in rows) {
                if (r is JsonPrimitive) {
                    val title = when (key) {
                        "rating" -> if (r.intOrNull == 0) bi("未评级", "Unrated") else bi("${r.content} 星", "${r.content} stars")
                        "favorite" -> if (r.booleanOrNull == true) bi("已收藏", "Favorite") else bi("未收藏", "Not a favorite")
                        else -> r.content
                    }
                    add(QuickChoice(title,r)); continue
                }
                val obj = r.jsonObject
                fun field(name: String) = (obj[name] as? JsonPrimitive)?.content.orEmpty()
                val choice = when (key) {
                    "time" -> QuickChoice(bi("${field("year")} 年 ${field("month")} 月", "${field("year")}-${field("month")}"),
                        JsonObject(obj.filterKeys { it == "start_time" || it == "end_time" }))
                    "exposure_time_group", "focal_length_group" -> QuickChoice("${field("start")} – ${field("end")}", r)
                    else -> obj["id"]?.let { id ->
                        val path = parents + field("name").ifBlank { id.toString() }
                        QuickChoice(if (key == "geocoding") path.asReversed().distinct().joinToString(" · ")
                            else path.joinToString(" / "), id)
                    }
                }
                choice?.let(::add)
                (obj["children"] as? JsonArray)?.let { addAll(choices(it, parents + listOf(field("name")).filter(String::isNotBlank))) }
            }
        }
        (data[key] as? JsonArray)?.let { rows -> choices(rows,emptyList()).takeIf { it.isNotEmpty() }?.let { put(key,it) } }
    }
}

@Composable
internal fun PhotoFilterDialog(repo: PhotosRepository, space: PhotoSpace, applied: PhotoFilters,
                              apply: (PhotoFilters)->Unit, close: ()->Unit,
                              keys: Set<String> = quickLabels.keys) {
    var raw by remember(space) { mutableStateOf<JsonObject?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var draft by remember { mutableStateOf(applied.values) }
    var category by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(space) {
        try {
            raw = repo.client.get("${space.apiPrefix}.Search.Filter",1,"list")
        }
        catch (e:CancellationException) { throw e }
        catch (e:Exception) { error = e.message ?: bi("筛选条件读取失败", "Could not load filters") }
    }
    val options = remember(raw, keys, applied, com.synohub.core.dsm.AppLocale.isEnglish) { raw?.let { data ->
        val found = quickChoices(data)
        keys.mapNotNull { k ->
            val choices = found[k].orEmpty()
            val old = applied.values[k].orEmpty().filter { v -> choices.none { it.value == v } }
            (choices + old.map { QuickChoice(bi("已有条件：$it", "Current filter: $it"),it) }).takeIf { it.isNotEmpty() }?.let { k to it }
        }.toMap()
    } }
    AlertDialog(onDismissRequest = close, title = { Text(quickLabels[category] ?: bi("筛选${space.label}", "Filter ${space.label}")) },
        text = { Column {
            when {
                error != null -> Text(error!!,color=MaterialTheme.colorScheme.error)
                options == null -> CircularProgressIndicator()
                options.isEmpty() -> Text(bi("这个空间暂无可筛选的内容", "No filter options in this space"))
                else -> LazyColumn(Modifier.heightIn(max=360.dp)) {
                    val key = category
                    if (key == null) items(options.keys.toList()) { k ->
                        ListItem(headlineContent={ Text(quickLabels.getValue(k)) }, trailingContent={
                            val count = draft[k].orEmpty().size
                            Text(if (count>0) bi("已选 $count", "$count selected") else "›")
                        }, modifier=Modifier.clickable { category=k })
                    } else items(options[key].orEmpty()) { choice ->
                        val selected = draft[key].orEmpty()
                        val checked = choice.value in selected
                        ListItem(headlineContent={ Text(choice.title) }, trailingContent={ Checkbox(checked,null) },
                            modifier=Modifier.clickable {
                                val next = if (checked) selected - choice.value else selected + choice.value
                                draft = if (next.isEmpty()) draft-key else draft+(key to next)
                            })
                    }
                }
            }
            if (category != null) TextButton(onClick={category=null}) { Text(bi("返回条件", "Back to filters")) }
        } },
        confirmButton={Button(onClick={apply(PhotoFilters(draft))}) { Text(bi("应用", "Apply")) }},
        dismissButton={Row {
            if (draft.isNotEmpty()) TextButton(onClick={apply(PhotoFilters())}) { Text(bi("清除筛选", "Clear filters")) }
            TextButton(onClick=close) { Text(bi("取消", "Cancel")) }
        }})
}
