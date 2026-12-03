package com.synohub.feature.photos

import android.net.Uri
import android.provider.DocumentsContract
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.synohub.core.dsm.DsmFormatters
import com.synohub.core.dsm.bi
import kotlinx.coroutines.*
import java.io.IOException

@Composable
internal fun ReleasePhoneSpaceButton(
    host: PhotoBackupHost,
    owner: String,
    trigger: (@Composable (onClick: () -> Unit) -> Unit)? = null
) {
    var show by remember(owner) { mutableStateOf(false) }
    if (trigger != null) trigger { show = true }
    else OutlinedButton({ show = true }) { Text(bi("释放手机空间", "Free up phone space")) }
    if (show) key(owner) { ReleasePhoneSpaceDialog(host, owner) { show = false } }
}

@Composable
private fun ReleasePhoneSpaceDialog(host: PhotoBackupHost, owner: String, close: () -> Unit) {
    val context = LocalContext.current.applicationContext
    val prefs = remember(owner) { BackupPrefs(context,owner) }
    val options = remember { prefs.options() }
    val root = options.destinationRoot()
    val ledgerScope = "$owner|$root"
    val scope = rememberCoroutineScope()
    var tree by remember { mutableStateOf<Uri?>(null) }
    var candidates by remember { mutableStateOf(emptyList<PhoneCopy>()) }
    var selected by remember { mutableStateOf(emptySet<String>()) }
    var working by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    var confirm by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("") }
    var problems by remember { mutableStateOf(emptyList<String>()) }
    fun gate(folder: Uri) {
        check(host.photoBackupAccount() == owner) { bi("账号已切换，请重新扫描", "Account changed; scan again") }
        val now = prefs.options()
        check(now.destinationRoot() == root) { bi("备份目标已改变，请重新扫描", "Backup destination changed; scan again") }
        requireLocalBackupTree(context, folder, now)
    }
    suspend fun run(folder: Uri, remove: List<PhoneCopy>?) = withContext(Dispatchers.IO) {
        gate(folder)
        val ctx = currentCoroutineContext()
        val live = { ctx.ensureActive() }
        val client = host.photoBackupClient()
        val resolver = context.contentResolver
        BackupLedger(context).use { db ->
            if (remove != null) {
                val (count, errors) = removeVerifiedCopies(remove, { db.recordedPath(ledgerScope, it.hash.sha) },
                    { path -> cleanupNasHash(client, path, live) }, { raw ->
                        val uri = requireLocalFile(context, folder, raw)
                        resolver.openInputStream(uri)?.use { hashMedia(it, check = live) } ?: throw IOException("Unreadable file")
                    }, { live(); gate(folder) }, { raw -> DocumentsContract.deleteDocument(resolver, requireLocalFile(context, folder, raw)) })
                withContext(Dispatchers.Main) {
                    candidates = emptyList(); selected = emptySet()
                    message = bi("手机已删除 $count 项；失败 ${errors.size} 项。NAS 副本未动。",
                        "Removed $count from the phone; ${errors.size} failed. NAS copies were not changed.")
                    problems = errors
                }
            } else {
                val found = mutableListOf<PhoneCopy>()
                val errors = mutableListOf<String>()
                for (media in mediaInTree(context, folder)) {
                    live(); gate(folder)
                    try {
                        val local = media.open().use { hashMedia(it, check = live) }
                        val candidate = verifiedCopy(media, local, root, db.recordedPath(ledgerScope, local.sha)) {
                            cleanupNasHash(client, it, live)
                        }
                        if (candidate != null) { requireLocalFile(context, folder, media.uri); found.add(candidate) }
                    } catch (e: CancellationException) { throw e }
                    catch (e: Exception) { errors += "${media.name}: ${e.localizedMessage ?: "Error"}" }
                }
                gate(folder)
                withContext(Dispatchers.Main) {
                    candidates = found.distinctBy { it.uri }; selected = emptySet()
                    message = bi("已核对 ${candidates.size} 项可清理；${errors.size} 项核验失败。",
                        "${candidates.size} verified phone copies; ${errors.size} could not be verified.")
                    problems = errors
                }
            }
        }
    }
    fun start(folder: Uri, remove: List<PhoneCopy>? = null) {
        working = true; deleting = remove != null; message = ""; problems = emptyList()
        if (remove == null) { candidates = emptyList(); selected = emptySet() }
        scope.launch {
            try { run(folder, remove) }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { message = e.localizedMessage ?: "Error"; candidates = emptyList(); selected = emptySet() }
            finally { working = false; deleting = false }
        }
    }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) { tree = uri; start(uri) }
    }
    AlertDialog(onDismissRequest = { if (!deleting) close() }, title = { Text(bi("释放手机空间", "Free up phone space")) },
        text = { Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(bi("从已保存的备份来源中选择一个手机目录并授权。仅列出有本机备份记录、且实际内容与 NAS 副本完全相同的原件。核验会读取 NAS 原件，建议使用 Wi-Fi。",
                "Grant access to a phone folder already saved as a backup source. Only ledger-backed files verified against the actual NAS copy are listed. Verification reads originals over the network; Wi-Fi is recommended."))
            Text("NAS: $root", style = MaterialTheme.typography.bodySmall)
            tree?.let { Text(bi("手机：", "Phone: ") + DocumentsContract.getTreeDocumentId(it), style = MaterialTheme.typography.bodySmall) }
            OutlinedButton({ pick.launch(options.trees.singleOrNull()?.let(Uri::parse)) }, enabled = !working && options.trees.isNotEmpty()) {
                Text(bi("选择来源目录并核验", "Choose source folder and verify"))
            }
            if (options.trees.isEmpty()) Text(bi("请先选择备份来源并保存设置。", "Save at least one backup source folder first."))
            if (working) LinearProgressIndicator(Modifier.fillMaxWidth())
            if (message.isNotEmpty()) Text(message, style = MaterialTheme.typography.bodySmall)
            LazyColumn(Modifier.fillMaxWidth().heightIn(max = 230.dp)) {
                items(problems) { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
                items(candidates, key = { it.uri }) { item -> Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(item.uri in selected, { yes -> selected = if (yes) selected + item.uri else selected - item.uri }, enabled = !working)
                    Text(item.local + " · " + DsmFormatters.formatBytes(item.hash.size) + "\nNAS: " + item.nas,
                        style = MaterialTheme.typography.bodySmall)
                } }
            }
        } },
        confirmButton = { TextButton({ confirm = true }, enabled = selected.isNotEmpty() && !working) {
            Text(bi("清理所选（${selected.size}）", "Remove selected (${selected.size})"))
        } }, dismissButton = { TextButton(close, enabled = !deleting) { Text(bi("关闭","Close")) } })
    if (confirm) AlertDialog(onDismissRequest = { confirm = false },
        title = { Text(bi("删除所选手机原件？", "Delete selected phone originals?")) },
        text = { Text(bi("将再核验 ${selected.size} 项，只从手机删除匹配的原件。NAS 保留。此操作可能无法撤销。",
            "${selected.size} items will be checked again. Matching originals will be deleted from the phone only. NAS copies remain. This may be irreversible.")) },
        dismissButton = { TextButton({ confirm = false }) { Text(bi("取消","Cancel")) } },
        confirmButton = { TextButton({ confirm = false; tree?.let { start(it, candidates.filter { p -> p.uri in selected }) } }) {
            Text(bi("确认从手机删除", "Delete from phone"))
        } })
}
