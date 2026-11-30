package com.synohub.feature.photos

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.synohub.core.dsm.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.serialization.json.*
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

internal sealed interface AlbumAction {
    data class Rename(val id: Long, val name: String) : AlbumAction
    data class Delete(val id: Long) : AlbumAction
    data class Cover(val id: Long, val itemId: Long) : AlbumAction
    data class RemoveMembers(val id: Long, val itemIds: List<Long>) : AlbumAction
}

internal data class AlbumCall(val api: String, val method: String, val params: Map<String, String>)
internal fun albumCall(edit: AlbumAction): AlbumCall {
    val api = "SYNO.Foto.Browse.Album"
    return when (edit) {
        is AlbumAction.Rename -> {
            require(edit.name.isNotBlank())
            AlbumCall(api, "set_name", mapOf("id" to edit.id.toString(), "name" to albumNameParam(edit.name)))
        }
        is AlbumAction.Delete -> AlbumCall(api, "delete", mapOf("id" to "[${edit.id}]"))
        is AlbumAction.Cover -> AlbumCall(api, "set_cover", mapOf("id" to edit.id.toString(), "id_item" to edit.itemId.toString()))
        is AlbumAction.RemoveMembers -> {
            require(edit.itemIds.isNotEmpty())
            AlbumCall("SYNO.Foto.Browse.NormalAlbum", "delete_item", mapOf("id" to edit.id.toString(),
                "item" to JsonArray(edit.itemIds.distinct().map { JsonPrimitive(it) }).toString()))
        }
    }
}

internal suspend fun PhotosRepository.changeAlbum(action: AlbumAction) {
    val call = albumCall(action)
    val result = client.post(call.api, 1, call.method, call.params)
    check(result.arr("error_list").isNullOrEmpty()) { "部分项目未更新，请刷新相册后核对" }
}

internal enum class RuleMedia(val label: String) { ALL("全部"), PHOTO("照片"), VIDEO("视频") }
internal data class AlbumRules(
    val media: RuleMedia = RuleMedia.ALL, val favorite: Boolean = false, val keywords: String = "",
    val matchAllWords: Boolean = false, val ratings: Set<Int> = emptySet()
)

private val readOnlyIdFilters = setOf("person", "concept", "general_tag", "geocoding", "camera", "lens", "iso", "aperture", "folder_filter")
private val directFilters = setOf("time", "focal_length_group", "exposure_time_group", "flash")
private val advancedKeys = readOnlyIdFilters + directFilters

internal fun albumTimeRange(start: String, end: String): JsonObject? {
    val from = start.trim().takeIf { it.isNotEmpty() }?.let(LocalDate::parse)
    val to = end.trim().takeIf { it.isNotEmpty() }?.let(LocalDate::parse)
    require(from == null || to == null || !from.isAfter(to)) { "开始日期晚于结束日期" }
    if (from == null && to == null) return null
    return buildJsonObject {
        from?.let { put("start_time", it.atStartOfDay().toEpochSecond(ZoneOffset.UTC)) }
        to?.let { put("end_time", it.plusDays(1).atStartOfDay().toEpochSecond(ZoneOffset.UTC)-1) }
    }
}

internal fun withAlbumFilters(original: JsonObject, selection: PhotoFilters, allOf: Set<String>) = buildJsonObject {
    original.filterKeys { it !in advancedKeys && it !in setOf("person_policy","general_tag_policy") }.forEach { (k,v) -> put(k,v) }
    for ((key, values) in selection.values) if (key in advancedKeys && values.isNotEmpty()) {
        put(key, JsonArray(values))
        if (key in setOf("person","general_tag")) put("${key}_policy", if (key in allOf) "and" else "or")
    }
}

// condition_object is the editor response: e.g. a person is {id,name}, while set_condition expects numeric IDs.
internal fun normalizedAlbumCondition(raw: JsonObject): JsonObject = buildJsonObject {
    for ((key, value) in raw) {
        when {
            key in readOnlyIdFilters -> {
                val array = value as? JsonArray ?: error("无法识别已有筛选：$key")
                put(key, JsonArray(array.map { entry ->
                    if (entry is JsonObject) entry["id"] ?: error("已有筛选缺少编号：$key") else entry
                }))
            }
            key in directFilters || key in setOf("user_id", "item_type", "favorite", "rating", "keyword") || key.endsWith("_policy") -> put(key, value)
            else -> error("此相册含本机尚未支持的筛选「$key」，现有规则未修改")
        }
    }
}

internal fun readAlbumRules(raw: JsonObject): AlbumRules {
    val types = raw.arr("item_type").orEmpty().map { it.jsonPrimitive.int }.toSet()
    val media = when (types) {
        emptySet<Int>(), setOf(0,1,2,3,4,5) -> RuleMedia.ALL
        setOf(-1), setOf(0,2,3,4) -> RuleMedia.PHOTO
        setOf(-2), setOf(1,5) -> RuleMedia.VIDEO
        else -> error("已有媒体类型须在网页中编辑，现有规则未修改")
    }
    return AlbumRules(media, raw.arr("favorite").orEmpty().any { it.jsonPrimitive.booleanOrNull == true },
        raw.arr("keyword").orEmpty().joinToString("\n") { it.jsonPrimitive.content },
        raw.str("keyword_policy") == "and", raw.arr("rating").orEmpty().map { it.jsonPrimitive.int }.toSet())
}

internal fun writeAlbumRules(base: JsonObject, ownerId: Long, rules: AlbumRules): JsonObject = buildJsonObject {
    require(ownerId >= 0)
    base.filterKeys { it !in setOf("user_id","item_type","favorite","keyword","keyword_policy","rating") }.forEach { (k,v) -> put(k,v) }
    put("user_id", ownerId)
    put("item_type", buildJsonArray { when (rules.media) { RuleMedia.PHOTO -> add(-1); RuleMedia.VIDEO -> add(-2); RuleMedia.ALL -> Unit } })
    if (rules.favorite) put("favorite", buildJsonArray { add(true) })
    val words = rules.keywords.lineSequence().map(String::trim).filter(String::isNotEmpty).distinct().toList()
    if (words.isNotEmpty()) {
        put("keyword", JsonArray(words.map { JsonPrimitive(it) }))
        put("keyword_policy", if (rules.matchAllWords) "and" else "or")
    }
    if (rules.ratings.isNotEmpty()) {
        require(rules.ratings.all { it in 0..5 })
        put("rating", JsonArray(rules.ratings.sorted().map { JsonPrimitive(it) }))
    }
}

private const val CONDITIONS = "SYNO.Foto.Browse.ConditionAlbum"
internal suspend fun PhotosRepository.createConditionAlbum(name: String, condition: JsonObject) =
    client.post(CONDITIONS, 4, "create", mapOf("name" to albumNameParam(name), "condition" to condition.toString()))

private suspend fun PhotosRepository.conditionFor(album: PhotoAlbum): JsonObject {
    val data = client.get(CONDITIONS, 4, "get", mapOf("id" to "[${album.id}]", "additional" to """["condition_object"]"""))
    val row = data.arr("list")?.singleOrNull() as? JsonObject ?: error("条件相册不存在")
    check(row.longVal("id") == album.id) { "Photos 返回了不同的相册" }
    return normalizedAlbumCondition(row.obj("additional")?.obj("condition_object") ?: error("Photos 未返回条件规则"))
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SmartAlbumDialog(repo: PhotosRepository, space: PhotoSpace, album: PhotoAlbum?, onDismiss: () -> Unit, onDone: () -> Unit) {
    var base by remember(album?.id) { mutableStateOf<JsonObject?>(null) }
    var name by remember(album?.id) { mutableStateOf(album?.name.orEmpty()) }
    var rules by remember(album?.id) { mutableStateOf(AlbumRules()) }
    var advanced by remember(album?.id) { mutableStateOf(PhotoFilters()) }
    var allOf by remember(album?.id) { mutableStateOf(emptySet<String>()) }
    var showAdvanced by remember { mutableStateOf(false) }
    var dates by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var attempt by remember { mutableIntStateOf(0) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(repo, album, space, attempt) {
        try {
            error = null
            val value = if (album != null) repo.conditionFor(album) else {
                val uid = if (space == PhotoSpace.SHARED) 0L else repo.client.get("SYNO.Foto.UserInfo",1,"me",
                    mapOf("profile" to "false")).longVal("id").takeIf { it > 0 } ?: error("Photos 未返回当前用户编号")
                buildJsonObject { put("user_id", uid) }
            }
            require(value.longVal("user_id", -1) >= 0) { "Photos 未返回条件来源空间" }
            rules = readAlbumRules(value)
            advanced = PhotoFilters(value.filterKeys { it in advancedKeys }.mapValues { it.value.jsonArray.toList() })
            allOf = setOf("person","general_tag").filterTo(mutableSetOf()) { value.str("${it}_policy") == "and" }
            base = value
        } catch (e: CancellationException) { throw e } catch (e: Exception) { error = e.message }
    }
    if (dates) {
        val original = advanced.values["time"]?.firstOrNull() as? JsonObject
        fun display(key:String) = (original?.get(key) as? JsonPrimitive)?.longOrNull?.let {
            Instant.ofEpochSecond(it).atOffset(ZoneOffset.UTC).toLocalDate().toString()
        }.orEmpty()
        var from by remember { mutableStateOf(display("start_time")) }
        var to by remember { mutableStateOf(display("end_time")) }
        var dateError by remember { mutableStateOf<String?>(null) }
        AlertDialog(onDismissRequest={dates=false}, title={Text("拍摄日期范围")}, text={Column {
            Text("格式：年-月-日；可留空表示不限。")
            OutlinedTextField(from,{from=it}, label={Text("开始日期")},singleLine=true)
            OutlinedTextField(to,{to=it}, label={Text("结束日期")},singleLine=true)
            dateError?.let { Text(it,color=MaterialTheme.colorScheme.error) }
        }}, confirmButton={TextButton(onClick={
            try {
                val range = albumTimeRange(from,to)
                advanced = PhotoFilters(if (range==null) advanced.values-"time" else advanced.values+("time" to listOf(range)))
                dates=false
            } catch (e:java.time.format.DateTimeParseException) { dateError="请输入有效日期，例如 2025-08-01" }
              catch (e:IllegalArgumentException) { dateError=e.message }
        }) { Text("应用") }}, dismissButton={TextButton(onClick={dates=false}){Text("取消")}})
        return
    }
    if (showAdvanced && base != null) PhotoFilterDialog(repo,
        if (base!!.longVal("user_id")==0L) PhotoSpace.SHARED else PhotoSpace.PERSONAL, PhotoFilters(advanced.values-"time"),
        apply={ choice -> advanced = PhotoFilters(advanced.values.filterKeys { it=="time" } + choice.values); showAdvanced=false },
        close={showAdvanced=false}, keys=advancedKeys-"time")
    if (showAdvanced) return
    AlertDialog(onDismissRequest = { if (!busy) onDismiss() }, title = { Text(if (album == null) "创建条件相册" else "编辑收录条件") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                val original = base
                if (original != null) {
                    Text("来源：" + if (original.longVal("user_id") == 0L) "共享空间" else "个人空间")
                    OutlinedButton(onClick={ dates=true }) { Text(if ("time" in advanced.values) "调整拍摄日期范围" else "添加拍摄日期范围") }
                    OutlinedButton(onClick={ showAdvanced=true }) { Text("人物、地点、相机及文件夹等条件（${(advanced.values-"time").values.sumOf { it.size }}）") }
                    if (advanced.values.isNotEmpty()) Text(advanced.values.keys.joinToString(" · ") { quickLabels[it] ?: it })
                    listOf("person","general_tag").filter { advanced.values[it].orEmpty().size > 1 }.forEach { k ->
                        Row(verticalAlignment=Alignment.CenterVertically) {
                            Checkbox(k in allOf, { on -> allOf=if (on) allOf+k else allOf-k })
                            Text("同时符合全部${quickLabels[k]}（否则任一）")
                        }
                    }
                    if (album == null) OutlinedTextField(name, { name = it }, label = { Text("相册名称") }, singleLine = true)
                    else Text(album.name)
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        RuleMedia.entries.forEach { media -> FilterChip(selected = rules.media == media,
                            onClick = { rules = rules.copy(media = media) }, label = { Text(media.label) }) }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) { Checkbox(checked = rules.favorite, onCheckedChange = { rules = rules.copy(favorite = it) }); Text("仅收藏") }
                    OutlinedTextField(rules.keywords, {rules = rules.copy(keywords = it)}, label = {Text("文件名或描述关键词（每行一项）")})
                    if (rules.keywords.lines().count { it.isNotBlank() } > 1)
                        Row(verticalAlignment = Alignment.CenterVertically) { Checkbox(rules.matchAllWords, { rules = rules.copy(matchAllWords = it) }); Text("须符合全部关键词") }
                    Text("评分（未选即不限）")
                    for (range in listOf(0..2, 3..5)) Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                        range.forEach { n -> FilterChip(n in rules.ratings, { rules = rules.copy(ratings = if (n in rules.ratings) rules.ratings - n else rules.ratings + n) },
                            label = { Text(if (n == 0) "无评分" else "$n 星") }) }
                    }
                } else if (error == null) CircularProgressIndicator()
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                if (original == null && error != null) TextButton(onClick = { attempt++ }) { Text("重试") }
            }
        }, confirmButton = {
            TextButton(enabled = base != null && !busy && (album != null || name.isNotBlank()), onClick = {
                val original = base ?: return@TextButton
                busy = true
                scope.launch {
                    try {
                        val condition = writeAlbumRules(withAlbumFilters(original,advanced,allOf), original.longVal("user_id"), rules)
                        if (album == null) repo.createConditionAlbum(name, condition)
                        else repo.client.post(CONDITIONS, 4, "set_condition", mapOf("id" to album.id.toString(), "condition" to condition.toString()))
                        onDone()
                    } catch (e: CancellationException) { throw e } catch (e: Exception) { error = e.message } finally { busy = false }
                }
            }) { Text(if (busy) "正在保存…" else "保存") }
        }, dismissButton = { TextButton(enabled = !busy, onClick = onDismiss) { Text("取消") } })
}

@Composable
internal fun AlbumActionsMenu(album: PhotoAlbum, viewModel: PhotosViewModel, baseUrl: String = "") {
    var expanded by remember { mutableStateOf(false) }
    var dialog by remember { mutableStateOf("") }
    Box {
        IconButton(onClick = { expanded = true }) { Icon(Icons.Outlined.MoreVert, "管理${album.name}") }
        DropdownMenu(expanded, { expanded = false }) {
            val actions = buildList {
                if (baseUrl.isNotBlank() && album.space == PhotoSpace.PERSONAL) add("共享与邀请")
                add("重命名")
                if (album.type == "condition") add("编辑条件")
                add("删除相册")
            }
            for (op in actions) {
                DropdownMenuItem(text = { Text(op) }, onClick = { dialog = op; expanded = false })
            }
        }
    }
    if (dialog == "共享与邀请" && baseUrl.isNotBlank()) {
        AlbumInviteDialog(viewModel.repository, album.id, baseUrl, { dialog = "" }) { dialog = ""; viewModel.reload() }
    } else if (dialog == "编辑条件") {
        SmartAlbumDialog(viewModel.repository, album.space, album, { dialog = "" }) { dialog = ""; viewModel.reload() }
    } else if (dialog.isNotEmpty()) {
        var name by remember(album.id, dialog) { mutableStateOf(album.name) }
        val rename = dialog == "重命名"
        AlertDialog(onDismissRequest = { dialog = "" }, title = { Text(dialog) }, text = {
            if (rename) OutlinedTextField(name, { name = it }, singleLine = true, label = { Text("相册名称") })
            else Text("删除「${album.name}」？仅删除相册，原始照片和视频保留。")
        }, confirmButton = { Button(enabled = !rename || name.isNotBlank(), onClick = {
            viewModel.manageAlbum(if (rename) AlbumAction.Rename(album.id, name) else AlbumAction.Delete(album.id))
            dialog = ""
        }) { Text("确认") } }, dismissButton = { TextButton(onClick = { dialog = "" }) { Text("取消") } })
    }
}
