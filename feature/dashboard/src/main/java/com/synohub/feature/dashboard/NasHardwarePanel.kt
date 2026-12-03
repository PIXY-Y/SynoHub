package com.synohub.feature.dashboard

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.synohub.core.dsm.DsmClient
import com.synohub.core.dsm.bi
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

@Composable
fun NasHardwarePanel(client: DsmClient, showDsm: () -> Unit, close: () -> Unit) {
    val service = remember(client) { DashboardHardware(client) }
    var refresh by remember { mutableIntStateOf(0) }
    Surface(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().safeDrawingPadding().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = close) { Text(bi("返回", "Back")) }
                Text(bi("NAS 控制", "NAS control"), Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                TextButton(onClick = { refresh++ }) { Text(bi("刷新", "Refresh")) }
            }
            HardwareSection(bi("风扇模式", "Fan mode"), refresh, service::fan) { state, busy, submit ->
                var choice by remember(state) { mutableStateOf(state.current) }
                Text(bi("DSM 当前：", "DSM setting: ") + fanLabel(state.current))
                if (state.hardwareRestricted) {
                    Text(bi("当前硬件状态限制了风扇档位。可在下方 DSM 硬件设置查看可选项。",
                        "Fan modes are restricted by the hardware. See the available options in DSM below."))
                } else {
                    state.modes.forEach { mode ->
                        Row(Modifier.fillMaxWidth().selectable(choice == mode, !busy, Role.RadioButton) { choice = mode }
                            .heightIn(min = 44.dp), verticalAlignment = Alignment.CenterVertically) {
                            RadioButton(selected = choice == mode, onClick = null, enabled = !busy)
                            Spacer(Modifier.width(10.dp)); Text(fanLabel(mode))
                        }
                    }
                    Button(onClick = { submit { service.saveFan(choice) } }, enabled = !busy && choice != state.current) {
                        Text(bi("应用风扇模式", "Apply fan mode"))
                    }
                }
            }
            HardwareSection(bi("指示灯亮度", "LED brightness"), refresh, service::led) { state, busy, submit ->
                var choice by remember(state) { mutableIntStateOf(state.current) }
                Text(bi("DSM 当前：", "DSM setting: ") + "${state.current} / ${state.levels.last}")
                Text(bi("所选亮度：", "Selected: ") + "${choice} / ${state.levels.last}")
                Slider(value = choice.toFloat(), onValueChange = { choice = it.roundToInt() }, enabled = !busy,
                    valueRange = state.levels.first.toFloat()..state.levels.last.toFloat(), steps = state.levels.last - state.levels.first - 1)
                Text(bi("保留 DSM 灯光计划，计划时段优先。", "Your DSM LED schedule is preserved and takes precedence."),
                    style = MaterialTheme.typography.bodySmall)
                Button(onClick = { submit { service.saveLed(choice) } }, enabled = !busy && choice != state.current) {
                    Text(bi("应用指示灯亮度", "Apply brightness"))
                }
            }
            OutlinedButton(onClick = showDsm, modifier = Modifier.fillMaxWidth()) {
                Text(bi("更多 DSM 硬件和电源设置", "More DSM hardware and power settings"))
            }
        }
    }
}

@Composable
private fun <T : Any> HardwareSection(title: String, refresh: Int, read: suspend () -> T,
    content: @Composable (T, Boolean, (suspend () -> T) -> Unit) -> Unit) {
    val scope = rememberCoroutineScope()
    var value by remember { mutableStateOf<T?>(null) }
    var busy by remember { mutableStateOf(true) }
    var message by remember { mutableStateOf("") }
    suspend fun update(saved: Boolean, action: suspend () -> T) {
        busy = true; message = ""
        try {
            value = action()
            if (saved) message = bi("DSM 已确认应用。", "Confirmed by DSM.")
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) {
            value = null
            message = e.localizedMessage ?: bi("未取得 DSM 设置，请刷新", "No settings returned; refresh to retry")
        } finally { busy = false }
    }
    LaunchedEffect(refresh) { update(false, read) }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            value?.let { content(it, busy) { action -> if (!busy) { busy = true; scope.launch { update(true, action) } } } }
            if (message.isNotEmpty()) Text(message, style = MaterialTheme.typography.bodySmall)
        }
    }
}
