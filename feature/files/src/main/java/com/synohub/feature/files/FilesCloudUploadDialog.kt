package com.synohub.feature.files

import androidx.compose.material3.*
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import com.synohub.core.dsm.bi
import com.synohub.core.dsm.str
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.*

/** File Station uses /<DSM share>, while the drive service advertises its own Local mount paths. */
internal fun filesCloudBatches(paths: List<String>, nas: List<DriveRoot>, fileStationSource: Boolean = false): List<DriveBatch> {
    require(paths.isNotEmpty()) { bi("请先选择文件。", "Select a file first.") }
    val groups = linkedMapOf<String, MutableList<String>>()
    val destinationNames = mutableSetOf<String>()
    for (p in paths.distinct()) {
        val segments = p.removePrefix("/").split('/')
        require(p.startsWith('/') && segments.size > 1 && segments.none { it.isEmpty() || it == "." || it == ".." }) {
            bi("请选择共享文件夹里的文件或子目录。", "Select files or folders inside a shared folder.")
        }
        val share = segments.first()
        val root = nas.singleOrNull { it.name == share }
        val gatewayPath = root?.let { it.path + "/" + segments.drop(1).joinToString("/") }
        require(fileStationSource || (root != null && gatewayPath != null && driveRootOf(gatewayPath, nas) == root)) {
            val available = nas.joinToString("、") { "/"+it.name }
            if (available.isEmpty()) bi("网盘套件没有已授权的 NAS 共享文件夹。", "The drive service has no accessible NAS shares.")
            else bi("旧版网盘套件尚不支持直接读取 $p。请在「网盘 → NAS 套件」更新，或先复制到：$available",
                "Update in Cloud drives → NAS package to upload $p directly, or first copy it to: $available")
        }
        val name = segments.last()
        require(destinationNames.add(name)) {
            bi("所选项目中有同名项「$name」，请分别上传到不同目录。", "Two selected items are named $name. Choose separate destinations.")
        }
        groups.getOrPut((if (fileStationSource) p else checkNotNull(gatewayPath)).substringBeforeLast('/')) { mutableListOf() }.add(name)
    }
    return groups.map { DriveBatch(it.key, it.value) }
}

private data class FilesCloudMounts(val nas: List<DriveRoot>, val cloud: List<DriveRoot>, val fileStationSource: Boolean)
private class MissingDrivePackage : Exception()
private fun filesCloudMounts(h: JsonObject): FilesCloudMounts {
    val cloud = h.getValue("drives").jsonArray.map { raw ->
        val j = raw.jsonObject
        DriveRoot(j.getValue("name").jsonPrimitive.content, j.getValue("path").jsonPrimitive.content,
            j.str("driver"), j.getValue("ready").jsonPrimitive.boolean)
    }
    val nas = h["nas_roots"]?.jsonArray?.map { raw ->
        val j = raw.jsonObject
        DriveRoot(j.getValue("name").jsonPrimitive.content, j.getValue("path").jsonPrimitive.content)
    } ?: listOfNotNull(h.str("nas").takeIf { it == "/NAS" && h.str("share").isNotBlank() }?.let { DriveRoot(h.str("share"), it) })
    return FilesCloudMounts(nas, cloud, h["copy_from_dsm"]?.jsonPrimitive?.booleanOrNull == true)
}

@Composable
fun FilesCloudUploadDialog(session: GatewaySession, paths: List<String>, onDismiss: () -> Unit, onSubmitted: () -> Unit) {
    val api = session.api
    val ctx = LocalContext.current
    val prefs = ctx.getSharedPreferences("cloud_task_sync", 0)
    val drivePrefs = ctx.getSharedPreferences("cloud_task_drives", 0)
    var cachedCloudRoots by remember(session) { mutableStateOf<List<DriveRoot>>(emptyList()) }
    key(session, paths) {
        FilesCloudUploadContent(api.owner, paths, readHome = {
            check(api.origin.isNotBlank()) { bi("尚未连接到 NAS。", "Not connected to NAS.") }
            val pkg = api.dsm.cloudPackageStatus()
            when {
                pkg.status == "non_installed" && api.dsm.packageInstallAdmin() == true -> throw MissingDrivePackage()
                pkg.status == "stopped" -> error(bi("网盘套件已停止，请先在「网盘 → NAS 套件」启动。", "The drive service is stopped. Start it in Cloud drives → NAS package."))
                pkg.status == "running" && pkg.requiresDriveInstall() -> error(bi("请先在「网盘 → NAS 套件」更新网盘套件。", "Update the service in Cloud drives → NAS package."))
            }
            api.call("home").jsonObject.also { home ->
                val mounts = filesCloudMounts(home)
                cachedCloudRoots = mounts.cloud
                session.driveMounts = mounts.cloud.map { it.path to it.name }
                session.singleDriveName = mounts.cloud.singleOrNull { it.ready }?.name.orEmpty()
            }
        }, call = { action, body ->
            api.call(action, body).also {
                if (action == "copy" || action == "copy_from_dsm") {
                    recordCloudTaskDrive(drivePrefs, api.owner, body, cachedCloudRoots)
                    session.active = true
                    session.poll++
                    prefs.edit().putBoolean(api.owner, true).apply()
                }
            }
        }, onDismiss = onDismiss, onSubmitted = onSubmitted)
    }
}

@Composable
internal fun FilesCloudUploadContent(owner: String, paths: List<String>, readHome: suspend () -> JsonObject,
    call: suspend (String, JsonObject) -> JsonElement, onDismiss: () -> Unit, onSubmitted: () -> Unit) {
    var reload by remember { mutableIntStateOf(0) }
    var mounts by remember(reload) { mutableStateOf<FilesCloudMounts?>(null) }
    var batches by remember(reload) { mutableStateOf(emptyList<DriveBatch>()) }
    var error by remember(reload) { mutableStateOf<String?>(null) }
    var missing by remember(reload) { mutableStateOf(false) }
    LaunchedEffect(owner, paths, reload) {
        try {
            val result = filesCloudMounts(readHome())
            if (result.cloud.any { it.ready }) batches = filesCloudBatches(paths, result.nas, result.fileStationSource)
            mounts = result
        } catch (e: CancellationException) { throw e } catch (_: MissingDrivePackage) { missing = true } catch (e: Exception) {
            error = e.localizedMessage ?: bi("读取网盘失败", "Could not load cloud drives")
        }
    }
    val m = mounts
    if (m != null && batches.isNotEmpty()) {
        DriveTransferPicker(DriveTransfer(toNas = false, batch = batches.first(), otherBatches = batches.drop(1), pickMountFirst = true),
            owner, m.nas, m.cloud, { action,body ->
                call(if(m.fileStationSource) dsmUploadAction(action) else action,body)
            }, onDismiss) { onSubmitted() }
    } else {
        AlertDialog(onDismissRequest = onDismiss, title = { Text(bi("上传到网盘", "Upload to cloud drive")) },
            text = {
                when {
                    error != null -> Text(error!!)
                    missing || m?.cloud?.isEmpty() == true -> Column {
                        Text(bi("当前无挂载网盘", "No mounted cloud drives"))
                        if (missing) Text(bi("请在「网盘 → NAS 套件」安装套件后添加网盘。", "Install the service in Cloud drives → NAS package, then add a drive."))
                    }
                    m != null -> Text(bi("已挂载的网盘暂不可用：", "Mounted drives are unavailable: ") + m.cloud.joinToString("、") { it.name })
                    else -> CircularProgressIndicator()
                }
            },
            confirmButton = { TextButton(onClick = onDismiss) { Text(bi("关闭", "Close")) } },
            dismissButton = { if (error != null || m?.cloud?.isNotEmpty() == true) TextButton(onClick = { reload++ }) { Text(bi("重试", "Retry")) } })
    }
}
