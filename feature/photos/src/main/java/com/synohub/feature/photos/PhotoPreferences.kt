package com.synohub.feature.photos

import com.synohub.core.dsm.bi
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.synohub.core.dsm.obj
import com.synohub.core.dsm.str
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.intOrNull

internal enum class PhotoRecognition(val field: String, private val zh: String, private val en: String) {
    PEOPLE("enable_person", "人物识别", "People recognition"), SUBJECTS("enable_concept", "主题识别", "Subject recognition"), SIMILAR("enable_similar", "相似照片分组", "Group similar photos");

    val label: String get() = bi(zh, en)
}

internal data class RecognitionSettings(val space: PhotoSpace, val values: Map<PhotoRecognition, Boolean>,
                                       val editable: Set<PhotoRecognition>, private val reasonLabel: (() -> String)?) {
    val readOnlyReason get() = reasonLabel?.invoke()
}

private val PhotoSpace.settingsApi: String get() =
    if (this == PhotoSpace.PERSONAL) "SYNO.Foto.Setting.User" else "SYNO.Foto.Setting.TeamSpace"
private fun JsonObject.boolean(field: String) = (this[field] as? JsonPrimitive)?.booleanOrNull
private fun JsonObject.number(field: String) = (this[field] as? JsonPrimitive)?.intOrNull

internal suspend fun PhotosRepository.recognitionSettings(space: PhotoSpace): RecognitionSettings {
    val settings = client.get(space.settingsApi, 1, "get")
    val global = client.get("SYNO.Foto.Setting.Admin", 1, "get")
    val readOnly: (() -> String)? = if (space == PhotoSpace.SHARED) {
        val me = client.get("SYNO.Foto.UserInfo", 1, "me", mapOf("profile" to "false"))
        when {
            me.boolean("is_admin") != true -> ({ bi("共享空间的识别设置仅供管理员修改", "Only administrators can change recognition settings for Shared Space") })
            settings.boolean("enabled") == false -> ({ bi("共享空间未启用", "Shared Space is not enabled") })
            else -> null
        }
    } else {
        val wizard = client.get("SYNO.Foto.Setting.Wizard", 1, "get")
        if (wizard.obj("info")?.boolean("enable_home_service") == true) null else ({ bi("个人空间未启用或未开放设置", "Personal Space or its settings are unavailable") })
    }
    val values = PhotoRecognition.entries.mapNotNull { key -> settings.boolean(key.field)?.let { key to it } }.toMap()
    val editable = values.keys.filterTo(mutableSetOf()) { readOnly == null && global.boolean(it.field) == true }
    return RecognitionSettings(space, values, editable, readOnly)
}

internal suspend fun PhotosRepository.saveRecognition(original: RecognitionSettings, choices: Map<PhotoRecognition, Boolean>) {
    val changes = choices.filter { (key, value) -> original.values[key] != value }
    require(changes.keys.all { it in original.editable }) { bi("没有修改该识别设置的权限", "You do not have permission to change this recognition setting") }
    if (changes.isEmpty()) return
    client.post(original.space.settingsApi, 1, "set", changes.mapKeys { it.key.field }.mapValues { it.value.toString() })
}

internal suspend fun PhotosRepository.recognitionQueue(space: PhotoSpace): List<String> {
    val prefix = space.apiPrefix
    val lines = mutableListOf<String>()
    if (client.isApiAvailable("$prefix.Index")) {
        val d = client.get("$prefix.Index", 1, "get")
        fun count(vararg fields: String): Int? {
            val values = fields.map { d.number(it) ?: return null }
            return values.sum()
        }
        count("basic","thumbnail","face_extraction")?.let { lines += bi("人物识别：待处理 $it", "People recognition: $it pending") }
        count("basic","thumbnail","concept_detection")?.let { lines += bi("主题识别：待处理 $it", "Subject recognition: $it pending") }
    }
    if (client.isApiAvailable("$prefix.Browse.Similar")) {
        val d = client.get("$prefix.Browse.Similar", 1, "get_status")
        val stage = when (val raw = d.str("similar_clustering_stage")) {
            "waiting" -> bi("等待中", "Waiting"); "running" -> bi("处理中", "Processing"); else -> raw
        }
        d.number("waiting_count")?.let { lines += listOf(bi("相似照片：待处理 $it", "Similar photos: $it pending"), stage).filter(String::isNotEmpty).joinToString(" · ") }
    }
    return lines
}

@Composable
fun PhotoPreferences(viewModel: PhotosViewModel, space: PhotoSpace, close: () -> Unit) {
    key(space) {
        val repo = viewModel.repository
        var snapshot by remember { mutableStateOf<RecognitionSettings?>(null) }
        var draft by remember { mutableStateOf(emptyMap<PhotoRecognition, Boolean>()) }
        var error by remember { mutableStateOf<String?>(null) }
        var queue by remember { mutableStateOf<List<String>?>(null) }
        var revision by remember { mutableIntStateOf(0) }
        var confirm by remember { mutableStateOf(false) }
        var sending by remember { mutableStateOf(false) }
        val scope = rememberCoroutineScope()
        LaunchedEffect(revision) {
            snapshot = null; error = null
            try { val data = repo.recognitionSettings(space); snapshot = data; draft = data.values }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { error = e.message ?: bi("读取识别设置失败", "Could not load recognition settings") }
        }
        LaunchedEffect(revision, com.synohub.core.dsm.AppLocale.isEnglish) {
            queue = null
            try { queue = repo.recognitionQueue(space) }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { queue = listOf(bi("读取队列失败：${e.message.orEmpty()}", "Could not read the queue: ${e.message.orEmpty()}")) }
        }
        val changes = draft.filter { (key, value) -> snapshot?.values?.get(key) != value }
        AlertDialog(onDismissRequest = { if (!sending) close() }, title = { Text(bi("识别设置 · ${space.label}", "Recognition settings · ${space.label}")) }, text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                val data = snapshot
                if (data == null && error == null) LinearProgressIndicator(Modifier.fillMaxWidth())
                data?.let {
                    it.readOnlyReason?.let { reason -> Text(reason, style = MaterialTheme.typography.bodySmall) }
                    if (it.values.isEmpty()) Text(bi("此空间未提供识别选项", "No recognition options in this space"))
                    it.values.forEach { (key, value) ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(key.label)
                                if (key !in it.editable && it.readOnlyReason == null) Text(bi("套件未开放此设置", "The package does not provide this setting"), style = MaterialTheme.typography.bodySmall)
                            }
                            Switch(checked = draft[key] ?: value, enabled = !sending && key in it.editable,
                                onCheckedChange = { next -> draft = draft + (key to next) })
                        }
                    }
                }
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                HorizontalDivider()
                Text(bi("处理队列", "Processing queue"), style = MaterialTheme.typography.titleSmall)
                queue?.let { rows -> if (rows.isEmpty()) Text(bi("此空间未提供队列状态", "Queue information is unavailable in this space")) else rows.forEach { Text(it) } }
                TextButton(enabled = !sending && changes.isEmpty(), onClick = { revision++ }) { Text(bi("刷新状态", "Refresh status")) }
            }
        }, confirmButton = {
            Button(enabled = !sending && snapshot != null && changes.isNotEmpty(), onClick = { confirm = true }) { Text(bi("保存更改", "Save changes")) }
        }, dismissButton = { TextButton(enabled = !sending, onClick = close) { Text(bi("关闭", "Close")) } })
        if (confirm) AlertDialog(onDismissRequest = { confirm = false }, title = { Text(bi("确认修改${space.label}？", "Save changes to ${space.label}?")) },
            text = { Text(changes.map { (key, on) -> bi("${key.label}：${if (on) "开启" else "关闭"}", "${key.label}: ${if (on) "On" else "Off"}") }.joinToString("\n")) },
            confirmButton = { TextButton(onClick = {
                confirm = false; sending = true
                val original = checkNotNull(snapshot)
                scope.launch {
                    try { repo.saveRecognition(original, draft); revision++ }
                    catch (e: CancellationException) { throw e }
                    catch (e: Exception) { error = e.message ?: bi("保存失败", "Could not save") }
                    finally { sending = false }
                }
            }) { Text(bi("确认保存", "Confirm changes")) } }, dismissButton = { TextButton(onClick = { confirm = false }) { Text(bi("取消", "Cancel")) } })
    }
}
