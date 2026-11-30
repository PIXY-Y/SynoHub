package com.synohub.feature.photos

import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import com.synohub.core.dsm.arr
import com.synohub.core.dsm.intVal
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import java.time.LocalDate

import com.synohub.core.dsm.bi

enum class TimelineMedia(val label: String, val labelEn: String, val type: String?) {
    ALL("全部", "All", null),
    PHOTO("照片", "Photos", "photo"),
    VIDEO("视频", "Videos", "video");

    fun displayLabel(): String = bi(label, labelEn)
}

data class TimelineDay(val date: LocalDate, val count: Int, val offset: Int)

// Large days are split into several sections; each occurrence reports the full day's count.
internal fun timelineDays(data: JsonObject): List<TimelineDay> {
    val counts = sortedMapOf<LocalDate, Int>(reverseOrder())
    for (section in data.arr("section").orEmpty()) {
        for (row in section.jsonObject.arr("list").orEmpty()) {
            val d = row.jsonObject
            counts[LocalDate.of(d.intVal("year"), d.intVal("month"), d.intVal("day"))] = d.intVal("item_count")
        }
    }
    var offset = 0
    return counts.map { (day, count) -> TimelineDay(day, count, offset).also { offset += count } }
}

internal suspend fun PhotosRepository.timelineDays(space: PhotoSpace, media: TimelineMedia, filters: PhotoFilters) =
    if (filters.values.isEmpty()) timelineDays(client.get("${space.apiPrefix}.Browse.Timeline", 6, "get",
        media.type?.let { mapOf("type" to it) }.orEmpty()))
    else timelineDays(client.get("${space.apiPrefix}.Browse.Timeline", 6, "get_with_filter", filters.query(media)))

internal fun Modifier.swipeMedia(media: TimelineMedia, pick: (TimelineMedia) -> Unit): Modifier = pointerInput(media) {
    val threshold = 48.dp.toPx()
    var dx = 0f
    detectHorizontalDragGestures(onDragStart = { dx = 0f }, onDragEnd = {
        val next = media.ordinal + when { dx < -threshold -> 1; dx > threshold -> -1; else -> 0 }
        TimelineMedia.entries.getOrNull(next)?.let(pick)
    }) { _, delta -> dx += delta }
}

@Composable
internal fun TimelineJumpDialog(vm: PhotosViewModel, space: PhotoSpace, media: TimelineMedia, filters: PhotoFilters,
                               pick: (TimelineDay?) -> Unit, dismiss: () -> Unit) {
    var days by remember(space, media) { mutableStateOf<List<TimelineDay>?>(null) }
    var error by remember(space, media) { mutableStateOf<String?>(null) }
    var year by remember { mutableStateOf<Int?>(null) }
    var month by remember { mutableStateOf<Int?>(null) }
    LaunchedEffect(space, media) {
        try { days = vm.repository.timelineDays(space, media, filters) }
        catch (e: CancellationException) { throw e }
        catch (e: Exception) { error = e.message ?: "读取时间轴失败" }
    }
    AlertDialog(onDismissRequest = dismiss,
        title = { Text(when { month != null -> "${year} 年 ${month} 月"; year != null -> "${year} 年"; else -> "跳到拍摄日期" }) },
        text = {
            val list = days
            when {
                error != null -> Text(error!!, color = MaterialTheme.colorScheme.error)
                list == null -> CircularProgressIndicator()
                list.isEmpty() -> Text("这个空间没有${if (media == TimelineMedia.ALL) "照片或视频" else media.label}")
                else -> LazyColumn(Modifier.fillMaxWidth().heightIn(max = 360.dp)) {
                    if (year != null) item {
                        val first = list.first { it.date.year == year && (month == null || it.date.monthValue == month) }
                        TextButton(onClick = { pick(first) }) { Text(if (month == null) "直接跳到这一年" else "直接跳到这个月") }
                    }
                    when {
                        year == null -> items(list.map { it.date.year }.distinct()) { y ->
                            ListItem(headlineContent = { Text("${y} 年") },
                                modifier = Modifier.clickable { year = y })
                        }
                        month == null -> items(list.filter { it.date.year == year }.map { it.date.monthValue }.distinct()) { m ->
                            ListItem(headlineContent = { Text("${m} 月") }, modifier = Modifier.clickable { month = m })
                        }
                        else -> items(list.filter { it.date.year == year && it.date.monthValue == month }) { d ->
                            ListItem(headlineContent = { Text("${d.date.dayOfMonth} 日") },
                                trailingContent = { Text("${d.count} 项") }, modifier = Modifier.clickable { pick(d) })
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { pick(null) }) { Text("回到最新") } },
        dismissButton = { TextButton(onClick = {
            when { month != null -> month = null; year != null -> year = null; else -> dismiss() }
        }) { Text(if (year == null) "关闭" else "上一级") } })
}
