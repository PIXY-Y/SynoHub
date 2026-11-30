package com.synohub.feature.dashboard

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.synohub.core.dsm.bi
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.util.Locale

private enum class SchedulePage { LIST, EDIT, REMOVE }

private fun PowerScheduleAction.label() =
    if (this == PowerScheduleAction.STARTUP) bi("开机", "Startup") else bi("关机", "Shutdown")

private fun PowerScheduleEntry.timeLabel() = String.format(Locale.ROOT, "%02d:%02d", hour, minute)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PowerScheduleDialog(schedule: DashboardPowerSchedule, onDismiss: () -> Unit) {
    val scope = rememberCoroutineScope()
    var rows by remember(schedule) { mutableStateOf<List<PowerScheduleRule>?>(null) }
    var page by remember { mutableStateOf(SchedulePage.LIST) }
    var selected by remember { mutableStateOf<PowerScheduleRule?>(null) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var action by remember { mutableStateOf(PowerScheduleAction.STARTUP) }
    var hour by remember { mutableStateOf("") }
    var minute by remember { mutableStateOf("") }
    var days by remember { mutableStateOf(emptySet<Int>()) }
    var enabled by remember { mutableStateOf(true) }
    val order = listOf(1, 2, 3, 4, 5, 6, 0)
    val labels = listOf(bi("周日","Sun"), bi("周一","Mon"), bi("周二","Tue"), bi("周三","Wed"),
        bi("周四","Thu"), bi("周五","Fri"), bi("周六","Sat"))

    fun edit(rule: PowerScheduleRule?) {
        selected = rule
        val value = rule?.entry ?: PowerScheduleEntry(PowerScheduleAction.STARTUP, 8, 0, order.toSet())
        action = value.action; enabled = value.enabled; days = value.weekdays
        hour = value.timeLabel().substringBefore(':'); minute = value.timeLabel().substringAfter(':')
        error = null; page = SchedulePage.EDIT
    }
    suspend fun refresh() { rows = null; rows = schedule.load() }
    suspend fun request(block: suspend () -> Unit) {
        busy = true; error = null
        try { block() }
        catch (e: CancellationException) { throw e }
        catch (e: Exception) { error = e.message ?: bi("读取或保存计划失败", "Schedule request failed") }
        finally { busy = false }
    }
    LaunchedEffect(schedule) { request { refresh() } }
    fun back() {
        if (page == SchedulePage.LIST) onDismiss() else { page = SchedulePage.LIST; error = null }
    }
    val h = hour.toIntOrNull(); val m = minute.toIntOrNull()
    AlertDialog(
        onDismissRequest = { if (!busy) back() },
        title = { Text(when (page) {
            SchedulePage.LIST -> bi("定时开关机", "Power schedule")
            SchedulePage.EDIT -> if (selected == null) bi("新增计划", "New schedule") else bi("编辑计划", "Edit schedule")
            SchedulePage.REMOVE -> bi("移除这条计划？", "Remove this schedule?")
        }) },
        text = {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(bi("按 NAS 本地时间执行", "Runs in the NAS local time zone"), style = MaterialTheme.typography.bodySmall)
                when (page) {
                    SchedulePage.LIST -> {
                        if (rows?.isEmpty() == true) Text(bi("尚无开关机计划", "No power schedules"))
                        rows.orEmpty().forEach { row ->
                            HorizontalDivider()
                            val rule = row.entry
                            Text("${rule.action.label()} · ${rule.timeLabel()} · " +
                                if (rule.enabled) bi("已启用","Enabled") else bi("已停用","Disabled"))
                            Text(order.filter { it in rule.weekdays }.joinToString(" ") { labels[it] },
                                style = MaterialTheme.typography.bodySmall)
                            Row {
                                TextButton(enabled = !busy, onClick = { edit(row) }) { Text(bi("编辑", "Edit")) }
                                TextButton(enabled = !busy, onClick = { selected = row; error = null; page = SchedulePage.REMOVE }) {
                                    Text(bi("移除", "Remove"))
                                }
                            }
                        }
                        if (error != null) TextButton(onClick = { scope.launch { request { refresh() } } }) { Text(bi("刷新", "Refresh")) }
                    }
                    SchedulePage.EDIT -> {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            PowerScheduleAction.entries.forEach { type ->
                                FilterChip(selected = action == type, enabled = !busy, onClick = { action = type }, label = { Text(type.label()) })
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            @Composable fun field(label: String, value: String, set: (String) -> Unit) =
                                OutlinedTextField(value = value, onValueChange = { if (it.length <= 2 && it.all { ch -> ch in '0'..'9' }) set(it) },
                                    enabled = !busy, label = { Text(label) }, singleLine = true, modifier = Modifier.weight(1f),
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                            field(bi("时 (0–23)", "Hour (0–23)"), hour) { hour = it }
                            field(bi("分 (0–59)", "Min (0–59)"), minute) { minute = it }
                        }
                        Text(bi("每周重复", "Repeat weekly"))
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            order.forEach { day ->
                                FilterChip(selected = day in days, enabled = !busy, onClick = { days = if (day in days) days - day else days + day },
                                    label = { Text(labels[day]) })
                            }
                        }
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Text(bi("启用这条计划", "Enable this schedule"))
                            Switch(checked = enabled, enabled = !busy, onCheckedChange = { enabled = it })
                        }
                    }
                    SchedulePage.REMOVE -> selected?.entry?.let { rule ->
                        Text("${rule.action.label()} · ${rule.timeLabel()} · " + order.filter { it in rule.weekdays }.joinToString(" ") { labels[it] })
                        Text(bi("其他计划不受影响。", "Other schedules will stay unchanged."))
                    }
                }
                if (busy) LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        },
        dismissButton = { TextButton(enabled = !busy, onClick = ::back) {
            Text(if (page == SchedulePage.LIST) bi("关闭", "Close") else bi("取消", "Cancel"))
        } },
        confirmButton = { when (page) {
            SchedulePage.LIST -> Button(enabled = rows != null && !busy, onClick = { edit(null) }) { Text(bi("新增计划", "New schedule")) }
            SchedulePage.EDIT -> Button(enabled = !busy && h != null && h in 0..23 && m != null && m in 0..59 && days.isNotEmpty(),
                onClick = { scope.launch { request {
                    schedule.save(selected, PowerScheduleEntry(action, h!!, m!!, days, enabled))
                    page = SchedulePage.LIST; refresh()
                } } }) { Text(bi("保存", "Save")) }
            SchedulePage.REMOVE -> Button(enabled = !busy, onClick = { scope.launch { request {
                schedule.remove(requireNotNull(selected))
                page = SchedulePage.LIST; refresh()
            } } }) { Text(bi("确认移除", "Confirm removal")) }
        } }
    )
}
