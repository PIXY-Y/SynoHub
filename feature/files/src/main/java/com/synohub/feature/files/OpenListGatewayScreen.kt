package com.synohub.feature.files

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.InsertDriveFile
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.synohub.core.dsm.*
import com.synohub.core.network.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.json.*

internal fun gatewayState(state: Int) = when (state) {
    0, 8, 9 -> TransferStatus.QUEUED
    1, 3, 5, 6 -> TransferStatus.RUNNING
    2 -> TransferStatus.COMPLETED
    4 -> TransferStatus.CANCELLED
    7 -> TransferStatus.FAILED
    else -> TransferStatus.UNCONFIRMED
}

class GatewaySession internal constructor(internal val api: NasDriveControl, internal val queue: String) {
    internal var active by mutableStateOf(false)
    internal var poll by mutableIntStateOf(0)
    internal var taskNote by mutableStateOf("")
    internal var driveMounts by mutableStateOf<List<Pair<String, String>>>(emptyList())
    internal var singleDriveName by mutableStateOf("")
}

internal fun recordCloudTaskDrive(
    prefs: android.content.SharedPreferences,
    owner: String,
    body: JsonObject,
    cloudRoots: List<DriveRoot>
) {
    if (cloudRoots.isEmpty()) return
    val matched = listOf("dir", "destination", "src_dir", "dst_dir")
        .asSequence()
        .mapNotNull { key -> body[key]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } }
        .mapNotNull { path -> driveRootOf(path, cloudRoots)?.name?.takeIf { it.isNotBlank() } }
        .firstOrNull() ?: return
    val fileNames = body["names"]?.jsonArray
        ?.mapNotNull { it.jsonPrimitive.contentOrNull?.takeIf { n -> n.isNotBlank() } }
        .orEmpty()
    if (fileNames.isEmpty()) return
    prefs.edit().apply {
        fileNames.forEach { putString("$owner:$it", matched) }
    }.apply()
}

internal fun cloudTaskDestinationEntries(
    body: JsonObject,
    cloudRoots: List<DriveRoot>
): List<Pair<String, String>> {
    val parent = body["destination"]?.jsonPrimitive?.contentOrNull?.takeIf { it.startsWith("/") } ?: return emptyList()
    val srcDir = body["dir"]?.jsonPrimitive?.contentOrNull
    val provider = srcDir?.let { driveRootOf(it, cloudRoots)?.let { r -> driveDownloadFolder(r.driver) } }
    val destDir = driveCopyDestination(parent, provider).trimEnd('/')
    val fileNames = body["names"]?.jsonArray
        ?.mapNotNull { it.jsonPrimitive.contentOrNull?.takeIf { n -> n.isNotBlank() } }
        .orEmpty()
    return fileNames.map { name -> name to "$destDir/$name" }
}

internal fun recordCloudTaskDestination(
    prefs: android.content.SharedPreferences,
    owner: String,
    body: JsonObject,
    cloudRoots: List<DriveRoot>
) {
    val entries = cloudTaskDestinationEntries(body, cloudRoots)
    if (entries.isEmpty()) return
    prefs.edit().apply {
        entries.forEach { (name, path) -> putString("$owner:$name", path) }
    }.apply()
}

@Composable
fun rememberGatewaySession(
    profile: ServerProfile,
    route: ConnectionState,
    dsm: DsmClient,
    center: OperationTaskCenter
): GatewaySession {
    val owner = profile.storageNamespace()
    val base = if (route is ConnectionState.Connected) dsm.activeBaseUrl() else ""
    val session = remember(owner, base) { GatewaySession(NasDriveControl(dsm, owner, base), "nas-drive:$owner:copy") }
    val ctx = LocalContext.current
    val prefs = ctx.getSharedPreferences("cloud_task_sync", 0)
    val drivePrefs = ctx.getSharedPreferences("cloud_task_drives", 0)
    val destPrefs = ctx.getSharedPreferences("cloud_task_destinations", 0)
    DisposableEffect(session) {
        onDispose {
            center.pruneRemoteQueue(session.queue, emptySet())
            center.removeRemoteControl(session.queue)
        }
    }
    LaunchedEffect(session, session.active, session.poll) {
        if (base.isEmpty() || (!session.active && !prefs.getBoolean(owner, false))) return@LaunchedEffect
        center.bindRemoteControl(session.queue) { id, action ->
            session.api.call(action, buildJsonObject { put("task", id) })
            session.poll++
        }
        while (true) {
            try {
                val jobs = session.api.call("tasks").jsonArray.map { it.jsonObject }
                jobs.forEach { j ->
                    val id = j.str("id")
                    val canResume = j["can_resume"]?.jsonPrimitive?.booleanOrNull == true
                    val rawState = j.getValue("state").jsonPrimitive.int
                    val state = if (rawState == 4 && canResume) TransferStatus.PAUSED else gatewayState(rawState)
                    val expanded = state == TransferStatus.COMPLETED && j["expanded"]?.jsonPrimitive?.booleanOrNull == true
                    val total = j["total_bytes"]?.jsonPrimitive?.longOrNull
                    val percent = j["progress"]?.jsonPrimitive?.doubleOrNull
                    val name = j.str("name")
                    val direction = when (j.str("direction")) {
                        "download" -> TransferDirection.DOWNLOAD
                        "upload" -> TransferDirection.UPLOAD
                        else -> gatewayDirection(name)
                    }
                    val phase = j.str("phase")
                    val stageDone = j["stage_done_bytes"]?.jsonPrimitive?.longOrNull
                    val stageTotal = j["stage_total_bytes"]?.jsonPrimitive?.longOrNull
                    val stageRate = j["stage_rate_bytes_per_sec"]?.jsonPrimitive?.longOrNull
                    val (rawProgress, rawBytes, rawRate) = cloudTransferReading(
                        direction, state, percent, j["done_bytes"]?.jsonPrimitive?.longOrNull,
                        j["rate_bytes_per_sec"]?.jsonPrimitive?.longOrNull,
                        j["confirmed_upload"]?.jsonPrimitive?.booleanOrNull == true, phase
                    )
                    val isPreUploadStage = state == TransferStatus.RUNNING &&
                        direction == TransferDirection.UPLOAD &&
                        (phase == "staging_upload" || phase == "hashing_upload")
                    val shownProgress = if (isPreUploadStage && stageDone != null && stageTotal != null && stageTotal > 0L) {
                        (stageDone.toDouble() / stageTotal.toDouble() * 100.0).coerceIn(0.0, 100.0)
                    } else rawProgress
                    val shownBytes = if (isPreUploadStage && stageTotal != null && stageTotal > 0L && stageDone != null) stageDone else rawBytes
                    val shownTotal = if (isPreUploadStage && stageTotal != null && stageTotal > 0L) stageTotal else total
                    val shownRate = if (isPreUploadStage) (stageRate?.takeIf { it > 0L } ?: rawRate) else rawRate
                    val rawDriver = j.str("driver").ifBlank { j.str("drive") }
                    val driveLabel = rawDriver.takeIf { it.isNotBlank() }?.let { driverDisplayName(it) }
                        ?: gatewayDriveName(name, session.driveMounts).takeIf { it.isNotBlank() }
                        ?: drivePrefs.getString("$owner:$name", "").orEmpty().takeIf { it.isNotBlank() }
                        ?: session.singleDriveName
                    val stageText = when {
                        j.str("error").isNotBlank() -> j.str("error")
                        expanded -> bi("目录已创建，文件进度见子任务", "Folder created; see child tasks for file progress")
                        state == TransferStatus.COMPLETED -> driveLabel.ifBlank { bi("NAS 后台", "On NAS") }
                        phase == "writing_dsm" -> bi("正在写入 NAS 目标目录", "Writing to the NAS destination")
                        phase == "hashing_upload" -> listOf(driveLabel, bi("本地校验中（上传前准备）", "Verifying file on NAS")).filter { it.isNotBlank() }.joinToString(" · ")
                        phase == "staging_upload" -> listOf(driveLabel, bi("本地缓存中（上传前准备）", "Preparing cache on NAS")).filter { it.isNotBlank() }.joinToString(" · ")
                        state == TransferStatus.RUNNING && direction == TransferDirection.UPLOAD -> listOf(
                            driveLabel,
                            if (phase == "uploading_cloud" || shownRate != null) bi("正在上传", "Uploading")
                            else bi("NAS 正在上传，等待网盘确认", "NAS is uploading; waiting for provider confirmation")
                        ).filter { it.isNotBlank() }.joinToString(" · ")
                        else -> listOf(driveLabel, bi("NAS 后台", "On NAS")).filter { it.isNotBlank() }.joinToString(" · ")
                    }
                    val canDeleteNasOutput = j["can_delete_output"]?.jsonPrimitive?.booleanOrNull == true
                    val serverPaths = j["output_paths"]?.jsonArray
                        ?.mapNotNull { it.jsonPrimitive.contentOrNull?.takeIf { p -> p.startsWith("/") } }
                        .orEmpty()
                    val resolvedPaths = when {
                        serverPaths.isNotEmpty() -> serverPaths
                        direction == TransferDirection.DOWNLOAD && (canDeleteNasOutput || state == TransferStatus.COMPLETED) ->
                            destPrefs.getString("$owner:$name", null)?.takeIf { it.startsWith("/") }?.let(::listOf).orEmpty()
                        else -> emptyList()
                    }
                    center.upsertRemote(
                        remoteId = session.queue + ":" + id,
                        source = OperationSource.CLOUD_GATEWAY,
                        name = name,
                        stage = stageText,
                        progress = if (expanded) null else shownProgress?.div(100)?.coerceIn(0.0, 1.0)?.toFloat(),
                        doneBytes = shownBytes,
                        totalBytes = shownTotal,
                        state = if (expanded) TransferStatus.HANDED_OFF else state,
                        direction = direction,
                        rateBytesPerSec = shownRate,
                        canDeleteNasOutput = canDeleteNasOutput,
                        nasOutputPaths = resolvedPaths,
                        canResumeRemote = canResume,
                        canDiscardRemote = j["can_discard"]?.jsonPrimitive?.booleanOrNull == true
                    )
                }
                val ids = jobs.map { it.str("id") }.toSet()
                center.pruneRemoteQueue(session.queue, ids)
                session.taskNote = ""
                prefs.edit().putBoolean(owner, true).apply()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                session.taskNote = e.message.orEmpty()
            }
            delay(if (session.taskNote.isEmpty()) 3500 else 12000)
        }
    }
    return session
}

private data class Drive(val id: Int, val name: String, val path: String, val ready: Boolean, val driver: String = "")

private val names = linkedMapOf(
    "Quark" to "夸克网盘",
    "AliyundriveOpen" to "阿里云盘",
    "BaiduNetdisk" to "百度网盘",
    "115 Open" to "115",
    "WebDav" to "WebDAV",
    "Onedrive" to "OneDrive",
    "GoogleDrive" to "Google Drive"
)

internal fun driveDownloadFolder(driver: String): String? = if (driver == "115 Open") "115网盘" else names[driver]

// A display label can change language; storage/mount names are real paths and must not.
internal fun driverDisplayName(driver: String): String = when (driver) {
    "Quark" -> bi("夸克网盘", "Quark Drive")
    "AliyundriveOpen" -> bi("阿里云盘", "Aliyun Drive")
    "BaiduNetdisk" -> bi("百度网盘", "Baidu Netdisk")
    else -> names[driver] ?: driver
}

private fun driverBadge(d: String): String = when (d) {
    "Quark" -> bi("网页登录导入", "Web sign-in")
    "AliyundriveOpen" -> bi("扫码 / 本机一键授权", "QR / app sign-in")
    "BaiduNetdisk" -> bi("一键授权", "One-tap OAuth")
    "115 Open" -> bi("一键授权", "One-tap OAuth")
    "WebDav" -> bi("含 PikPak · 账密直连", "Password · PikPak ready")
    else -> bi("需应用凭据", "App keys needed")
}

private fun driverIcon(d: String): ImageVector = when (d) {
    "Quark" -> Icons.Outlined.Language
    "AliyundriveOpen" -> Icons.Outlined.QrCodeScanner
    "BaiduNetdisk" -> Icons.Outlined.CloudQueue
    "115 Open" -> Icons.Outlined.CloudDone
    "WebDav" -> Icons.Outlined.Dns
    else -> Icons.Outlined.Cloud
}

private fun fields(d: String) = when (d) {
    "Quark" -> listOf("cookie")
    "WebDav" -> listOf("address", "username", "password")
    "115 Open" -> listOf("access_token", "refresh_token")
    "Onedrive", "GoogleDrive" -> listOf("refresh_token", "client_id", "client_secret")
    else -> listOf("refresh_token")
}

private fun fieldLabel(key:String):String = when(key) {
    "address" -> bi("WebDAV 地址", "WebDAV address")
    "username" -> bi("网盘用户名", "Drive username")
    "password" -> bi("网盘密码", "Drive password")
    "cookie" -> bi("账号授权 Cookie", "Account authorization cookie")
    "refresh_token" -> "Refresh Token"
    "access_token" -> "Access Token"
    "client_id" -> bi("应用 Client ID", "Application Client ID")
    "client_secret" -> bi("应用 Client Secret", "Application Client Secret")
    else -> key
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun OpenListGatewayScreen(
    client: DsmClient,
    session: GatewaySession,
    onOpenTasks: (OperationSource) -> Unit,
    onSwitchAccount: () -> Unit,
    operations: OperationTaskCenter
) = key(session) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val visualStyle by AppVisualState.style.collectAsStateWithLifecycle()
    val glassBottomClearance = if (visualStyle.usesFloatingDock) 104.dp else 8.dp
    val drivePrefs = remember(context) { context.getSharedPreferences("cloud_task_drives", 0) }
    val destPrefs = remember(context) { context.getSharedPreferences("cloud_task_destinations", 0) }
    var showPackage by remember { mutableStateOf(false) }
    var packageUpdateAvailable by remember { mutableStateOf(false) }
    var showCloudGuide by remember { mutableStateOf(FirstVisitGuide.isPending(context, FirstVisitGuide.KEY_CLOUD_DRIVES)) }
    var ready by remember { mutableStateOf(false) }
    var install by remember { mutableStateOf(false) }
    var refresh by remember { mutableIntStateOf(0) }
    var busy by remember { mutableStateOf(false) }
    var loading by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("") }
    var drives by remember { mutableStateOf(emptyList<Drive>()) }
    var supportsDriveInfo by remember(session) { mutableStateOf(false) }
    var supportsDsmCopy by remember(session) { mutableStateOf(false) }
    var supportsDsmUpload by remember(session) { mutableStateOf(false) }
    var editDownloadDefault by remember { mutableStateOf(false) }
    val fileStation = remember(client) { FileStationRepository(client) }
    val driveMetadata = remember(session, refresh) { mutableStateMapOf<Int, DriveCardMetadata>() }
    var localRoots by remember { mutableStateOf(emptyList<DriveRoot>()) }
    val mountedFolders = remember(session, context) {
        val prefs = context.getSharedPreferences("mounted_drive_folders", 0)
        MountedDriveFolders(session.api.owner, { prefs.getBoolean(it, false) }, { prefs.edit().putBoolean(it, true).apply() })
    }
    var path by rememberSaveable { mutableStateOf("") }
    var page by rememberSaveable(path) { mutableIntStateOf(1) }
    var entries by remember(path, page) { mutableStateOf(emptyList<GatewayEntry>()) }
    var total by remember(path) { mutableIntStateOf(0) }
    var selected by rememberSaveable(path) { mutableStateOf(emptySet<String>()) }
    var transfer by remember { mutableStateOf<DriveTransfer?>(null) }
    var picker by remember { mutableStateOf(false) }
    var supported by remember { mutableStateOf(emptySet<String>()) }
    var delete by remember { mutableStateOf<Drive?>(null) }
    var expiredQuarkDrive by remember { mutableStateOf<Drive?>(null) }
    var renewQuarkDrive by remember { mutableStateOf<Drive?>(null) }
    var promptedExpiredQuarkIds by remember(session) { mutableStateOf(emptySet<Int>()) }

    fun maybePromptQuarkExpired(err: String) {
        if (!looksLikeQuarkCookieExpired(err)) return
        val target = drives.firstOrNull { it.driver == "Quark" && path.startsWith(it.path) }
            ?: drives.singleOrNull { it.driver == "Quark" }
        if (target != null) {
            expiredQuarkDrive = target
        }
    }

    val tasks by operations.tasks.collectAsStateWithLifecycle()
    val myTasks = tasks.filter { it.id.startsWith(session.queue + ":") }
    val activeTaskCount = myTasks.count {
        it.status == TransferStatus.RUNNING || it.status == TransferStatus.QUEUED
    }

    fun work(block: suspend () -> Unit) {
        if (busy) return
        busy = true
        message = ""
        scope.launch {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val err = e.message.orEmpty()
                message = err
                maybePromptQuarkExpired(err)
            } finally {
                busy = false
            }
        }
    }

    val cloudRoots = drives.filter { it.ready }.map { DriveRoot(it.name, it.path, it.driver) }
    fun root(p: String) = driveRootOf(p, cloudRoots)?.path.orEmpty()
    fun up() {
        path = if (path == root(path)) "" else path.substringBeforeLast('/')
    }

    BackHandler(enabled = path.isNotEmpty() && !picker && transfer == null) { up() }

    LaunchedEffect(session, refresh) {
        try {
            val pkg = client.cloudPackageStatus()
            install = pkg.requiresDriveInstall()
            packageUpdateAvailable = pkg.status in setOf("running", "stopped") &&
                canUpgradeBundled(pkg.version, NasInstallPackage.CLOUD.version)
            if (!install) {
                val h = session.api.call("home").jsonObject
                supportsDriveInfo = h["drive_info"]?.jsonPrimitive?.booleanOrNull == true
                supportsDsmCopy = h["copy_to_dsm"]?.jsonPrimitive?.booleanOrNull == true
                supportsDsmUpload = h["copy_from_dsm"]?.jsonPrimitive?.booleanOrNull == true
                drives = h.getValue("drives").jsonArray.map {
                    val j = it.jsonObject
                    Drive(
                        id = j["id"]!!.jsonPrimitive.int,
                        name = j.str("name"),
                        path = j.str("path"),
                        ready = j["ready"]!!.jsonPrimitive.boolean,
                        driver = j.str("driver")
                    )
                }
                session.driveMounts = drives.map { it.path to it.name }
                session.singleDriveName = drives.singleOrNull { it.ready }?.name.orEmpty()
                localRoots = (h["nas_roots"] as? JsonArray)?.map {
                    val j = it.jsonObject
                    DriveRoot(j.str("name"), j.str("path"))
                } ?: listOf(DriveRoot(h.str("share"), h.str("nas")))
                ready = true
                session.active = true
            } else {
                ready = false
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            ready = false
            message = e.message.orEmpty()
        }
    }

    LaunchedEffect(mountedFolders, ready, localRoots, drives) {
        if (!ready || localRoots.isEmpty()) return@LaunchedEffect
        for (driver in drives.map { it.driver }.distinct().filter { driveDownloadFolder(it) != null }) {
            try {
                mountedFolders.prepareMountedDriveFolder(driver, localRoots, session.api::call)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // A read-only/missing NAS folder must not disable cloud browsing or other drives.
            }
        }
    }

    LaunchedEffect(session, ready, supportsDriveInfo, drives, refresh) {
        if (ready && supportsDriveInfo) {
            for (drive in drives.filter { it.ready }) launch {
                driveMetadata[drive.id] = try {
                    val info = session.api.call("drive_info", buildJsonObject { put("id", drive.id) }).jsonObject
                    DriveCardMetadata.from(info)
                } catch (e: CancellationException) { throw e }
                  catch (_: Exception) { DriveCardMetadata() }
            }
        }
    }

    LaunchedEffect(ready, path, page, refresh) {
        if (!ready || path.isEmpty()) return@LaunchedEffect
        loading = true
        entries = emptyList()
        try {
            val data = session.api.call("list", buildJsonObject { put("dir", path); put("page", page) }).jsonObject
            val (rows, count) = drivePage(data)
            entries = rows
            total = count
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val err = e.message.orEmpty()
            message = err
            maybePromptQuarkExpired(err)
        } finally {
            loading = false
        }
    }

    LaunchedEffect(drives) {
        val newlyExpired = drives.firstOrNull { d ->
            d.driver == "Quark" && !d.ready && d.id !in promptedExpiredQuarkIds
        }
        if (newlyExpired != null) {
            promptedExpiredQuarkIds = promptedExpiredQuarkIds + newlyExpired.id
            expiredQuarkDrive = newlyExpired
        }
    }

    expiredQuarkDrive?.let { d ->
        AlertDialog(
            onDismissRequest = { expiredQuarkDrive = null },
            title = {
                Text(bi("夸克网盘 Cookie 已过期", "Quark Drive cookie expired"))
            },
            text = {
                Text(
                    bi(
                        "「${d.name}」的夸克登录 Cookie 已过期或失效，需要重新登录续期后才能继续浏览与互传。续期仅更新 NAS 上的凭证，网盘与 NAS 文件不受影响。",
                        "The Quark sign-in cookie for \"${d.name}\" has expired. Sign in again to renew the NAS connection—no files are affected."
                    )
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        expiredQuarkDrive = null
                        renewQuarkDrive = d
                    }
                ) {
                    Text(bi("重新登录续期", "Sign in to renew"))
                }
            },
            dismissButton = {
                TextButton(onClick = { expiredQuarkDrive = null }) {
                    Text(bi("稍后再说", "Later"))
                }
            }
        )
    }

    renewQuarkDrive?.let { d ->
        QuarkWebImportDialog(
            nasLabel = d.name,
            onImported = { cookie ->
                renewQuarkDrive = null
                work {
                    session.api.call("delete", buildJsonObject { put("id", d.id) })
                    session.api.call(
                        "add",
                        buildJsonObject {
                            put("driver", "Quark")
                            put("name", d.name)
                            put(
                                "values",
                                buildJsonObject {
                                    put("cookie", cookie)
                                }
                            )
                        }
                    )
                    promptedExpiredQuarkIds = promptedExpiredQuarkIds - d.id
                    message = bi("夸克网盘「${d.name}」Cookie 已续期", "Quark Drive \"${d.name}\" renewed")
                    refresh++
                }
            },
            onDismiss = { renewQuarkDrive = null }
        )
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text(
                bi("网盘", "Cloud drives"),
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            if (install || !ready || packageUpdateAvailable) {
                TextButton(onClick = { showPackage = true }) {
                    Text(bi("NAS 套件", "NAS package"), maxLines = 1, softWrap = false)
                }
            }
            IconButton(onClick = { refresh++ }) {
                Icon(Icons.Outlined.Refresh, bi("刷新", "Refresh"))
            }
        }

        if (showCloudGuide) {
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.secondaryContainer,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        bi(
                            "网盘与 NAS 互传由群晖后台直连执行，退出手机或锁屏也会继续。",
                            "Transfers run directly on your NAS in the background, even after closing the app."
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                        modifier = Modifier.weight(1f)
                    )
                    TextButton(
                        onClick = {
                            FirstVisitGuide.dismiss(context, FirstVisitGuide.KEY_CLOUD_DRIVES)
                            showCloudGuide = false
                        },
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp)
                    ) { Text(bi("知道了", "Got it"), maxLines = 1, softWrap = false) }
                }
            }
        }

        if (message.isNotBlank()) {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.secondaryContainer
            ) {
                Text(
                    message,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                )
            }
        }

        if (busy || loading) {
            LinearProgressIndicator(Modifier.fillMaxWidth().clip(RoundedCornerShape(999.dp)))
        }

        val openAddPicker = {
            message = ""
            supported = names.keys
            picker = true
            if (ready) {
                work {
                    supported = session.api.call("drivers").jsonArray.map { it.jsonPrimitive.content }.toSet()
                }
            }
        }

        if (install) {
            Box(Modifier.fillMaxSize()) {
                CloudPackageInstall(client, client.activeBaseUrl(), onSwitchAccount) { refresh++ }
            }
            if (showPackage) {
                PackageStatusDialog(client, onSwitchAccount, { showPackage = false }) { refresh++ }
            }
            return@Column
        }

        if (!ready) {
            if (path.isEmpty()) {
                Button(onClick = openAddPicker, enabled = !busy, shape = RoundedCornerShape(12.dp)) {
                    Icon(Icons.Outlined.Add, null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(bi("添加网盘", "Add drive"))
                }
            }
            if (message.isEmpty()) {
                Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        CircularProgressIndicator(modifier = Modifier.size(28.dp), strokeWidth = 2.6.dp)
                        Text(bi("正在连接群晖网盘服务…", "Connecting to NAS cloud service…"), style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
            if (showPackage) {
                PackageStatusDialog(client, onSwitchAccount, { showPackage = false }) { refresh++ }
            }
            if (picker) {
                AddDriveDialog(
                    supported = supported,
                    busy = busy,
                    ready = ready,
                    nasLabel = client.activeBaseUrl(),
                    message = message,
                    close = { if (!busy) picker = false }
                ) { _, _, _ -> }
            }
            return@Column
        }

        @Composable
        fun MainPaneContent(modifier: Modifier) {
            Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (path.isEmpty()) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Button(
                            onClick = openAddPicker,
                            enabled = !busy,
                            shape = RoundedCornerShape(12.dp),
                            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp)
                        ) {
                            Icon(Icons.Outlined.Add, null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(bi("添加网盘", "Add drive"), maxLines = 1, softWrap = false)
                        }
                        Spacer(Modifier.weight(1f))
                        if (ready) {
                            TextButton(
                                onClick = { editDownloadDefault = true },
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)
                            ) {
                                Text(bi("默认下载目录", "Default download folder"), maxLines = 1, softWrap = false)
                            }
                        }
                    }

                    LazyColumn(
                        modifier = Modifier.weight(1f).fillMaxWidth(),
                        contentPadding = PaddingValues(bottom = glassBottomClearance),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        if (drives.isEmpty()) {
                            item {
                                Surface(
                                    shape = RoundedCornerShape(14.dp),
                                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Row(
                                        modifier = Modifier.padding(14.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                                    ) {
                                        Icon(
                                            Icons.Outlined.CloudQueue,
                                            null,
                                            tint = MaterialTheme.colorScheme.primary
                                        )
                                        Column(Modifier.weight(1f)) {
                                            Text(
                                                bi("尚未挂载任何网盘", "No cloud drives mounted yet"),
                                                style = MaterialTheme.typography.titleSmall,
                                                fontWeight = FontWeight.SemiBold
                                            )
                                            Text(
                                                bi("添加网盘后，上传或下载时再选择 NAS 目录。", "Add a drive, then choose a NAS folder when uploading or downloading."),
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        items(drives, key = { it.path }) { d ->
                            val isQuarkExpired = d.driver == "Quark" && !d.ready
                            Surface(
                                shape = RoundedCornerShape(14.dp),
                                color = MaterialTheme.colorScheme.surfaceContainerLow,
                                tonalElevation = 1.dp,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable(enabled = d.ready || isQuarkExpired) {
                                            if (isQuarkExpired) {
                                                expiredQuarkDrive = d
                                            } else {
                                                path = d.path
                                            }
                                        }
                                        .padding(horizontal = 12.dp, vertical = 11.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    DriveProviderMark(d.driver)
                                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                        Text(
                                            d.name + when {
                                                d.ready -> ""
                                                isQuarkExpired -> bi(" · Cookie 已过期", " · Cookie expired")
                                                else -> bi(" · 授权异常", " · Authorization failed")
                                            },
                                            style = MaterialTheme.typography.bodyMedium,
                                            fontWeight = FontWeight.SemiBold,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            when {
                                                d.ready -> bi("已连接 · 点击浏览与互传", "Connected · tap to browse & transfer")
                                                isQuarkExpired -> bi("Cookie 已过期，点击重新登录续期", "Cookie expired; tap to sign in and renew")
                                                else -> bi("凭证可能已过期，建议移除后重连", "Credentials expired; remove and reconnect")
                                            },
                                            style = MaterialTheme.typography.labelSmall,
                                            color = if (d.ready) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                         DriveAccountDetails(d.driver, driveMetadata[d.id], supportsDriveInfo, d.ready, driveName = d.name)
                                    }
                                    if (isQuarkExpired) {
                                        TextButton(onClick = { renewQuarkDrive = d }) {
                                            Text(bi("续期", "Renew"))
                                        }
                                    }
                                    IconButton(onClick = { delete = d }) {
                                        Icon(Icons.Outlined.DeleteOutline, bi("移除网盘", "Remove drive"))
                                    }
                                }
                            }
                        }
                    }
                } else {
                    val base = root(path)
                    val display = driveRootOf(path, cloudRoots)?.name.orEmpty()

                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 4.dp, vertical = 2.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            TextButton(
                                onClick = { up() },
                                modifier = Modifier.weight(1f)
                            ) {
                                Row(Modifier.fillMaxWidth()) {
                                    Text(
                                        "‹  " + display + path.removePrefix(base),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                            if (ready) {
                                TextButton(
                                    onClick = { editDownloadDefault = true },
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)
                                ) {
                                    Text(bi("默认下载目录", "Default download folder"), maxLines = 1, softWrap = false)
                                }
                            }
                        }
                    }

                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        if (selected.isNotEmpty()) {
                            Button(
                                onClick = { transfer = DriveTransfer(true, DriveBatch(path, selected.toList())) },
                                enabled = !busy,
                                shape = RoundedCornerShape(12.dp)
                            ) {
                                Text(
                                    bi("下载到 NAS", "To NAS") + " (${selected.size})",
                                    maxLines = 1,
                                    softWrap = false
                                )
                            }
                            TextButton(onClick = { selected = emptySet() }) {
                                Text(bi("清除选择", "Clear"), maxLines = 1, softWrap = false)
                            }
                        } else {
                            FilledTonalButton(
                                onClick = { transfer = DriveTransfer(false, currentCloud = path) },
                                enabled = !busy,
                                shape = RoundedCornerShape(12.dp)
                            ) {
                                Icon(Icons.Outlined.UploadFile, null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(bi("从 NAS 上传", "Upload from NAS"), maxLines = 1, softWrap = false)
                            }
                        }
                    }

                    LazyColumn(
                        modifier = Modifier.weight(1f).fillMaxWidth(),
                        contentPadding = PaddingValues(bottom = glassBottomClearance),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        items(entries, key = { it.name }) { e ->
                            val isSelected = e.name in selected
                            val toggle = {
                                selected = if (isSelected) selected - e.name else selected + e.name
                            }
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = if (isSelected) MaterialTheme.colorScheme.secondaryContainer
                                else MaterialTheme.colorScheme.surfaceContainerLow,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable(enabled = !busy) {
                                            if (e.directory) path += "/" + e.name else toggle()
                                        }
                                        .padding(horizontal = 10.dp, vertical = 9.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(36.dp)
                                            .clip(RoundedCornerShape(9.dp))
                                            .background(MaterialTheme.colorScheme.surface),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(
                                            gatewayEntryIcon(e),
                                            contentDescription = null,
                                            tint = if (e.directory) MaterialTheme.colorScheme.primary
                                            else MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.size(20.dp)
                                        )
                                    }
                                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                                        Text(
                                            e.name,
                                            style = MaterialTheme.typography.bodyMedium,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            if (e.directory) bi("文件夹", "Folder")
                                            else DsmFormatters.formatBytes(e.size),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1
                                        )
                                    }
                                    DriveCheck(e.name, isSelected, !busy, toggle)
                                }
                            }
                        }
                        if (entries.isEmpty() && !loading) {
                            item {
                                Box(
                                    modifier = Modifier.fillMaxWidth().padding(vertical = 28.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        bi("此目录为空", "Folder is empty"),
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }

                    if (page > 1 || page * 80 < total) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.Center,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            TextButton(onClick = { page-- }, enabled = page > 1) { Text("‹") }
                            Text(bi("第 $page 页", "Page $page"), style = MaterialTheme.typography.labelMedium)
                            TextButton(onClick = { page++ }, enabled = page * 80 < total) { Text("›") }
                        }
                    }
                }
            }
        }

        MainPaneContent(Modifier.weight(1f).fillMaxWidth())
        if (session.taskNote.isNotBlank()) {
            Text(
                session.taskNote,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }

    if (showPackage) {
        PackageStatusDialog(client, onSwitchAccount, { showPackage = false }) { refresh++ }
    }

    if (picker) {
        AddDriveDialog(
            supported = supported,
            busy = busy,
            ready = ready,
            nasLabel = client.activeBaseUrl(),
            message = message,
            close = { if (!busy) picker = false }
        ) { driver, name, values ->
            work {
                try {
                    session.api.call(
                        "add",
                        buildJsonObject {
                            put("driver", driver)
                            put("name", name)
                            put("values", JsonObject(values.mapValues { JsonPrimitive(it.value) }))
                        }
                    )
                    picker = false
                    message = try {
                        val target = mountedFolders.prepareMountedDriveFolder(driver, localRoots, session.api::call)
                        if (target == null) bi("网盘已添加", "Drive added")
                        else bi("网盘已添加，NAS 目录：$target", "Drive added. NAS folder: $target")
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        bi("网盘已添加，但 NAS 目录尚未就绪：${e.message}。下载时可另选位置。",
                            "Drive added, but the NAS folder is not ready: ${e.message}. You can select a different location when downloading.")
                    }
                } finally {
                    refresh++
                }
            }
        }
    }

    if (editDownloadDefault) {
        if (supportsDsmCopy) CloudDownloadDialog(session.api.owner, fileStation, null, null, session.api::call,
            { editDownloadDefault = false }, {})
        else AlertDialog(onDismissRequest = { editDownloadDefault = false }, title = { Text(bi("默认下载目录","Default download folder")) },
            text = { Text(bi("当前套件可下载到已授权的共享文件夹。要选择个人 home 或其他 File Station 目录并设置默认位置，请更新至 4.2.10-6 或更新版本。","You can still download into mapped shares. Update the NAS package to 4.2.10-6 or later to choose home or another File Station folder and set a default.")) },
            confirmButton = { TextButton(onClick = { editDownloadDefault = false; showPackage = true }) { Text(bi("NAS 套件","NAS package")) } },
            dismissButton = { TextButton(onClick = { editDownloadDefault = false }) { Text(bi("关闭","Close")) } })
    }
    transfer?.let { flow ->
        val onSubmitted: (Int) -> Unit = { count ->
            transfer = null
            selected = emptySet()
            message = if (count == 0) {
                bi("复制已完成", "Copy complete")
            } else {
                bi("NAS 已接单，可退出手机", "Queued on NAS. You may close the app.")
            }
            session.poll++
            refresh++
        }
        val trackedCall: suspend (String, JsonObject) -> JsonElement = { action, body ->
            if (action in setOf("copy", "copy_to_dsm", "copy_from_dsm")) {
                recordCloudTaskDrive(drivePrefs, session.api.owner, body, cloudRoots)
            }
            if (action == "copy_to_dsm") {
                recordCloudTaskDestination(destPrefs, session.api.owner, body, cloudRoots)
            }
            session.api.call(action, body)
        }
        if (flow.toNas && supportsDsmCopy && flow.batch != null) {
            val provider = driveRootOf(flow.batch.dir, cloudRoots)?.let { driveDownloadFolder(it.driver) }
            CloudDownloadDialog(session.api.owner, fileStation, flow.batch, provider, trackedCall,
                { transfer = null }, onSubmitted)
        } else if (!flow.toNas) {
            if (supportsDsmUpload) CloudNasUploadDialog(flow, session.api.owner, fileStation, cloudRoots, trackedCall,
                { transfer = null }, onSubmitted)
            else AlertDialog(onDismissRequest = { transfer = null },
                title = { Text(bi("请更新 NAS 网盘套件", "Update the NAS drive package")) },
                text = { Text(bi("当前套件仅支持已映射目录。请使用 DSM 管理员账号更新网盘套件，即可从当前账号可访问的共享文件夹上传。", "This package only supports mapped folders. Ask a DSM administrator to update it to upload from any share accessible to your account.")) },
                confirmButton = { TextButton(onClick = { transfer = null; showPackage = true }) { Text(bi("打开 NAS 套件", "Open NAS package")) } },
                dismissButton = { TextButton(onClick = { transfer = null }) { Text(bi("取消", "Cancel")) } })
        } else DriveTransferPicker(flow, session.api.owner, localRoots, cloudRoots, trackedCall,
            { transfer = null }, onSubmitted)
    }

    delete?.let { d ->
        AlertDialog(
            onDismissRequest = { delete = null },
            title = { Text(bi("移除网盘？", "Remove drive?")) },
            text = {
                Text(
                    d.name + " · " + bi("只解除连接，不删除网盘文件。", "Only the connection is removed; files are kept.")
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        delete = null
                        work {
                            session.api.call("delete", buildJsonObject { put("id", d.id) })
                            refresh++
                        }
                    }
                ) { Text(bi("移除", "Remove")) }
            },
            dismissButton = {
                TextButton(onClick = { delete = null }) { Text(bi("取消", "Cancel")) }
            }
        )
    }
}

@Composable
private fun PackageStatusDialog(
    client: DsmClient,
    onSwitchAccount: () -> Unit,
    onDismiss: () -> Unit,
    onRefresh: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(bi("NAS 套件", "NAS package")) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                CloudPackageInstall(client, client.activeBaseUrl(), {
                    onDismiss()
                    onSwitchAccount()
                }) { onRefresh() }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(bi("关闭", "Close")) }
        }
    )
}

@Composable
internal fun AddDriveDialog(
    supported: Set<String>,
    busy: Boolean,
    ready: Boolean,
    nasLabel: String,
    message: String,
    close: () -> Unit,
    submit: (String, String, Map<String, String>) -> Unit
) {
    var d by remember { mutableStateOf("") }
    var name by remember(d) { mutableStateOf(names[d].orEmpty()) }
    var advanced by remember(d) { mutableStateOf(false) }
    val vals = remember(d) { mutableStateMapOf<String, String>() }
    var showQuarkWeb by remember(d) { mutableStateOf(false) }
    var showAliyunQr by remember(d) { mutableStateOf(false) }
    var showHostedOAuth by remember(d) { mutableStateOf(false) }

    val supportsGuided = d in setOf("Quark", "AliyundriveOpen", "BaiduNetdisk", "115 Open")
    val showManualFields = d == "WebDav" || d in setOf("Onedrive", "GoogleDrive") || advanced

    AlertDialog(
        onDismissRequest = close,
        title = {
            Text(if (d == "") bi("添加网盘", "Add drive") else driverDisplayName(d))
        },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (d == "") {
                    names.keys.filter { it in supported }.forEach { id ->
                        val label = driverDisplayName(id)
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .clickable(enabled = !busy) { d = id }
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Icon(driverIcon(id), null, tint = MaterialTheme.colorScheme.primary)
                                Column(Modifier.weight(1f)) {
                                    Text(label, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                                    Text(
                                        driverBadge(id),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                Icon(Icons.Outlined.ChevronRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                } else {
                    TextButton(
                        onClick = { if (!busy) d = "" },
                        contentPadding = PaddingValues(horizontal = 4.dp, vertical = 0.dp)
                    ) {
                        Text(bi("‹ 更换网盘类型", "‹ Choose another drive"))
                    }

                    OutlinedTextField(
                        value = name,
                        onValueChange = { name = it },
                        label = { Text(bi("显示名称", "Display name")) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )

                    when (d) {
                        "Quark" -> {
                            Text(
                                bi(
                                    "夸克暂无官方授权接口。点击下方打开官方网页登录并确认，即可自动把凭证导入当前群晖 NAS。",
                                    "Quark has no public OAuth API. Sign in via the web page below and confirm to import directly to your NAS."
                                ),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Button(
                                onClick = { showQuarkWeb = true },
                                enabled = ready && !busy && name.isNotBlank(),
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(12.dp)
                            ) {
                                Icon(Icons.Outlined.Language, null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(bi("打开夸克网页登录并导入到 NAS", "Sign in to Quark & import to NAS"))
                            }
                        }
                        "AliyundriveOpen" -> {
                            Text(
                                bi(
                                    "无需申请开发者账号：支持手机展示二维码扫码，或直接唤起本机阿里云盘 App 一键授权。",
                                    "No developer account needed: scan the QR code or approve directly in the Aliyun Drive app."
                                ),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Button(
                                onClick = { showAliyunQr = true },
                                enabled = ready && !busy && name.isNotBlank(),
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(12.dp)
                            ) {
                                Icon(Icons.Outlined.QrCodeScanner, null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(bi("扫码 / 本机一键授权阿里云盘", "Authorize Aliyun Drive"))
                            }
                        }
                        "BaiduNetdisk", "115 Open" -> {
                            val title = driverDisplayName(d)
                            Text(
                                bi(
                                    "使用 OpenList 上游托管授权服务，无需自建开发者应用，登录并同意后自动挂载到 NAS。",
                                    "Uses OpenList's hosted OAuth service—no developer keys needed. Approve sign-in to mount automatically."
                                ),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Button(
                                onClick = { showHostedOAuth = true },
                                enabled = ready && !busy && name.isNotBlank(),
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(12.dp)
                            ) {
                                Icon(driverIcon(d), null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(bi("一键登录 $title 授权", "One-tap $title Sign-in"))
                            }
                        }
                        "WebDav" -> {
                            Text(
                                bi(
                                    "填服务商提供的 WebDAV 地址、用户名和专用密码。PikPak Premium：在 PikPak「设置 → 访问与集成 → WebDAV」创建凭证后填入。",
                                    "Use your WebDAV URL, username, and app password. PikPak Premium: create one in Settings → Access & Integrations → WebDAV."
                                ),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        else -> {
                            Text(
                                bi(
                                    "此类海外网盘需填写 OAuth 应用 Client ID、Client Secret 及已取得的 Refresh Token。",
                                    "Enter your OAuth Client ID, Client Secret, and Refresh Token."
                                ),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }

                    if (supportsGuided) {
                        TextButton(onClick = { advanced = !advanced }) {
                            Text(
                                if (advanced) bi("收起手动填写", "Hide manual entry")
                                else bi("高级：手动填写凭证", "Advanced: enter credentials manually")
                            )
                        }
                    }

                    if (showManualFields) {
                        fields(d).forEach { k ->
                            OutlinedTextField(
                                value = vals[k].orEmpty(),
                                onValueChange = { vals[k] = it },
                                label = { Text(fieldLabel(k)) },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth(),
                                visualTransformation = if (k in listOf("address", "username", "client_id")) {
                                    VisualTransformation.None
                                } else {
                                    PasswordVisualTransformation()
                                }
                            )
                        }
                    }

                    if (d in setOf("BaiduNetdisk", "AliyundriveOpen")) {
                        Text(
                            bi("令牌刷新由 OpenList 上游托管服务（api.oplist.org）协助完成。", "Token renewal uses OpenList's hosted broker (api.oplist.org)."),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    if (!ready) {
                        Text(
                            bi("请先连接群晖并启动网盘套件，然后保存。", "Connect to your NAS and start the drive package before saving."),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                    if (message.isNotBlank()) {
                        Text(message, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                    }
                }
            }
        },
        confirmButton = {
            if (d != "" && showManualFields) {
                Button(
                    enabled = ready && !busy && name.isNotBlank() && fields(d).all { !vals[it].isNullOrBlank() },
                    onClick = { submit(d, name.trim(), vals.toMap()) }
                ) {
                    Text(bi("添加", "Add"))
                }
            }
        },
        dismissButton = {
            TextButton(enabled = !busy, onClick = close) {
                Text(bi("取消", "Cancel"))
            }
        }
    )

    if (showQuarkWeb) {
        QuarkWebImportDialog(
            nasLabel = nasLabel,
            onImported = { cookie ->
                showQuarkWeb = false
                vals["cookie"] = cookie
                if (ready && !busy && name.isNotBlank()) {
                    submit("Quark", name.trim(), mapOf("cookie" to cookie))
                }
            },
            onDismiss = { showQuarkWeb = false }
        )
    }

    if (showAliyunQr) {
        AliyunQrAuthDialog(
            onAuthorized = { refreshToken ->
                showAliyunQr = false
                vals["refresh_token"] = refreshToken
                if (ready && !busy && name.isNotBlank()) {
                    submit("AliyundriveOpen", name.trim(), mapOf("refresh_token" to refreshToken))
                }
            },
            onDismiss = { showAliyunQr = false }
        )
    }

    if (showHostedOAuth) {
        OpenListOAuthWebDialog(
            providerTitle = driverDisplayName(d),
            driver = d,
            onAuthorized = { values ->
                showHostedOAuth = false
                values.forEach { (k, v) -> vals[k] = v }
                if (ready && !busy && name.isNotBlank()) {
                    submit(d, name.trim(), values)
                }
            },
            onDismiss = { showHostedOAuth = false }
        )
    }
}

internal fun gatewayEntryIcon(entry: GatewayEntry): ImageVector {
    if (entry.directory) return Icons.Outlined.Folder
    val ext = entry.name.substringAfterLast('.', "").lowercase()
    return when (ext) {
        "jpg", "jpeg", "png", "webp", "gif", "heic", "heif", "dng", "raw" -> Icons.Outlined.Image
        "mp4", "mkv", "mov", "avi", "webm", "ts", "flv" -> Icons.Outlined.VideoFile
        "mp3", "flac", "wav", "aac", "m4a", "ogg" -> Icons.Outlined.AudioFile
        "pdf", "doc", "docx", "txt", "md", "xls", "xlsx", "ppt", "pptx" -> Icons.Outlined.Description
        else -> Icons.AutoMirrored.Outlined.InsertDriveFile
    }
}
