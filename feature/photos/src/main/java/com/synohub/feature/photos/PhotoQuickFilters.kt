package com.synohub.feature.photos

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
internal val quickLabels = linkedMapOf("time" to "拍摄日期", "rating" to "评级", "favorite" to "收藏",
    "person" to "人物", "concept" to "主题", "geocoding" to "地点", "general_tag" to "标签",
    "camera" to "相机", "lens" to "镜头", "aperture" to "光圈", "iso" to "ISO", "exposure_time_group" to "快门",
    "focal_length_group" to "焦距", "flash" to "闪光灯", "folder_filter" to "文件夹")

internal fun quickChoices(data: JsonObject): Map<String,List<QuickChoice>> = buildMap {
    for ((key, _) in quickLabels) {
        fun choices(rows: JsonArray, prefix: String): List<QuickChoice> = buildList {
            for (r in rows) {
                if (r is JsonPrimitive) {
                    val title = when (key) {
                        "rating" -> if (r.intOrNull == 0) "未评级" else "${r.content} 星"
                        "favorite" -> if (r.booleanOrNull == true) "已收藏" else "未收藏"
                        else -> r.content
                    }
                    add(QuickChoice(title,r)); continue
                }
                val obj = r.jsonObject
                fun field(name: String) = (obj[name] as? JsonPrimitive)?.content.orEmpty()
                val choice = when (key) {
                    "time" -> QuickChoice("${field("year")} 年 ${field("month")} 月",
                        JsonObject(obj.filterKeys { it == "start_time" || it == "end_time" }))
                    "exposure_time_group", "focal_length_group" -> QuickChoice("${field("start")} – ${field("end")}", r)
                    else -> obj["id"]?.let { QuickChoice(prefix + field("name").ifBlank { it.toString() }, it) }
                }
                choice?.let(::add)
                (obj["children"] as? JsonArray)?.let { addAll(choices(it, prefix + field("name") + " / ")) }
            }
        }
        (data[key] as? JsonArray)?.let { rows -> choices(rows,"").takeIf { it.isNotEmpty() }?.let { put(key,it) } }
    }
}

@Composable
internal fun PhotoFilterDialog(repo: PhotosRepository, space: PhotoSpace, applied: PhotoFilters,
                              apply: (PhotoFilters)->Unit, close: ()->Unit,
                              keys: Set<String> = quickLabels.keys) {
    var options by remember { mutableStateOf<Map<String,List<QuickChoice>>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var draft by remember { mutableStateOf(applied.values) }
    var category by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(space) {
        try {
            val found = quickChoices(repo.client.get("${space.apiPrefix}.Search.Filter",1,"list"))
            options = keys.mapNotNull { k ->
                val choices = found[k].orEmpty()
                val old = applied.values[k].orEmpty().filter { v -> choices.none { it.value == v } }
                (choices + old.map { QuickChoice("已有条件：$it",it) }).takeIf { it.isNotEmpty() }?.let { k to it }
            }.toMap()
        }
        catch (e:CancellationException) { throw e }
        catch (e:Exception) { error = e.message ?: "筛选条件读取失败" }
    }
    AlertDialog(onDismissRequest = close, title = { Text(quickLabels[category] ?: "筛选${space.label}") },
        text = { Column {
            when {
                error != null -> Text(error!!,color=MaterialTheme.colorScheme.error)
                options == null -> CircularProgressIndicator()
                options!!.isEmpty() -> Text("这个空间暂无可筛选的内容")
                else -> LazyColumn(Modifier.heightIn(max=360.dp)) {
                    val key = category
                    if (key == null) items(options!!.keys.toList()) { k ->
                        ListItem(headlineContent={ Text(quickLabels.getValue(k)) }, trailingContent={
                            val count = draft[k].orEmpty().size
                            Text(if (count>0) "已选 $count" else "›")
                        }, modifier=Modifier.clickable { category=k })
                    } else items(options!![key].orEmpty()) { choice ->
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
            if (category != null) TextButton(onClick={category=null}) { Text("返回条件") }
        } },
        confirmButton={Button(onClick={apply(PhotoFilters(draft))}) { Text("应用") }},
        dismissButton={Row {
            if (draft.isNotEmpty()) TextButton(onClick={apply(PhotoFilters())}) { Text("清除筛选") }
            TextButton(onClick=close) { Text("取消") }
        }})
}
