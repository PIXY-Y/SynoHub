package com.synohub.feature.files

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.CloudDownload
import androidx.compose.material.icons.outlined.CloudQueue
import androidx.compose.material.icons.outlined.CloudUpload
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.synohub.core.dsm.*
import kotlinx.coroutines.*
import java.util.UUID


@Composable
fun ObserveNasCloudTasks(repository: FileStationRepository, operations: OperationTaskCenter, account: String) {
    val context = LocalContext.current.applicationContext
    LaunchedEffect(repository, account, operations) {
        val store = CloudTicketStore(context, account)
        val restored = mutableSetOf<String>()
        while (isActive) {
            for (ticket in store.list()) {
                val last = store.last(ticket.id)
                val finished = last?.str("state") in setOf("succeeded", "failed")
                if (finished && ticket.id in restored) continue
                val result = if (finished) last else try { repository.controlRead(ticket.id) }
                    catch (e: CancellationException) { throw e } catch (_: Exception) { null }
                if (result != null && !finished && result != last) store.remember(ticket.id, result)
                val state = when (result?.str("state")) {
                    "queued" -> TransferStatus.QUEUED
                    "running" -> TransferStatus.RUNNING
                    "succeeded" -> TransferStatus.COMPLETED
                    "failed" -> TransferStatus.FAILED
                    else -> TransferStatus.UNCONFIRMED
                }
                val total = result?.longVal("total", -1)?.takeIf { it > 0 }
                val done = result?.longVal("bytes", -1)?.takeIf { it >= 0 }
                val source = if (ticket.direction == "upload") OperationSource.CLOUD_UPLOAD else OperationSource.CLOUD_DOWNLOAD
                val stage = when (state) {
                    TransferStatus.UNCONFIRMED -> bi("等待 NAS 返回状态；未确认完成", "Awaiting NAS status; completion unconfirmed")
                    TransferStatus.QUEUED -> bi("NAS 排队中", "Queued on NAS")
                    TransferStatus.RUNNING -> bi("NAS 正在传输", "Transferring on NAS")
                    TransferStatus.COMPLETED -> bi("NAS 已完成", "Completed by NAS")
                    else -> result?.str("errorCode").orEmpty().ifEmpty { bi("NAS 任务失败", "NAS job failed") }
                }
                operations.upsertRemote(
                    "cloud:$account:${ticket.id}",
                    source,
                    ticket.name + " · " + ticket.remote,
                    stage,
                    if (done != null && total != null) (done.toDouble() / total).toFloat().coerceIn(0f, 1f) else null,
                    done,
                    total,
                    state
                )
                restored.add(ticket.id)
            }
            delay(2500)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CloudSyncScreen(
    repository: FileStationRepository,
    modifier: Modifier = Modifier,
    accountKey: String,
    operations: OperationTaskCenter,
    onOpenTasks: (OperationSource) -> Unit,
    onSwitchAccount: (() -> Unit)? = null
) = key(accountKey, repository) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val store = remember { CloudTicketStore(context, accountKey) }
    var info by remember { mutableStateOf<WorkerInfo?>(null) }
    var pkg by remember { mutableStateOf<CloudPkgStatus?>(null) }
    var loading by remember { mutableStateOf(true) }
    var statusNote by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var msg by remember { mutableStateOf("") }
    var alias by rememberSaveable { mutableStateOf("") }
    var upload by rememberSaveable { mutableStateOf(true) }
    var local by rememberSaveable { mutableStateOf("") }
    var remote by rememberSaveable { mutableStateOf("") }
    var pickNas by remember { mutableStateOf(false) }
    var browse by remember { mutableStateOf(false) }
    var selected by rememberSaveable { mutableStateOf<String?>(null) }
    var manage by remember { mutableStateOf(false) }
    var allCloudJobsOpen by rememberSaveable { mutableStateOf(false) }
    var showAddMore by rememberSaveable { mutableStateOf(false) }
    var confirm by remember { mutableStateOf(false) }

    val allTasks by operations.tasks.collectAsStateWithLifecycle()
    val cloudTasks = remember(allTasks) {
        allTasks.filter { it.source == OperationSource.CLOUD_UPLOAD || it.source == OperationSource.CLOUD_DOWNLOAD }
            .sortedBy { when (it.status) {
                TransferStatus.RUNNING -> 0
                TransferStatus.QUEUED -> 1
                TransferStatus.UNCONFIRMED, TransferStatus.PAUSED -> 2
                else -> 3
            } }
    }

    fun runWork(block: suspend () -> Unit) {
        if (busy) return
        busy = true
        msg = ""
        scope.launch {
            try { block() }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { msg = e.localizedMessage ?: "Error" }
            finally { busy = false }
        }
    }

    suspend fun refresh() {
        loading = true
        try {
            val s = try { repository.client.cloudPackageStatus() }
                catch (e: CancellationException) { throw e }
                catch (_: Exception) { null } // Ordinary users may lack Package Center access; a valid worker is still usable.
            // An ordinary account may receive a successful, filtered list without this package.
            // For an administrator a missing package trumps an orphaned but still recent heartbeat.
            val filtered = s?.status == "non_installed" && try { repository.client.packageInstallAdmin() == false }
                catch (e: CancellationException) { throw e } catch (_: Exception) { false }
            pkg = if (filtered) null else s
            if (s != null && !filtered && s.status != "running") {
                info = null
                statusNote = ""
                return
            }
            val v = repository.worker()
            info = v
            statusNote = ""
            if (alias !in v.remotes) {
                alias = v.remotes.firstOrNull().orEmpty()
                remote = ""
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            info = null
            statusNote = e.localizedMessage.orEmpty()
        } finally {
            loading = false
        }
    }

    LaunchedEffect(repository) { refresh() }

    LaunchedEffect(repository, selected, info?.quarkComponentState) {
        if (selected == "quark" && info?.quarkComponentState in listOf("installing", "retrying")) {
            while (true) { delay(2500); try { info = repository.worker() }
                catch (e: CancellationException) { throw e } catch (_: java.io.IOException) { break } catch (_: IllegalStateException) { break } }
        }
    }
    val worker = info
    val isConnected = worker != null && worker.remotes.isNotEmpty()
    val isExpanded = LocalConfiguration.current.screenWidthDp >= 640
    val heading = when {
        worker != null -> bi("NAS 套件在线", "NAS worker online")
        loading -> bi("正在读取套件状态…", "Checking the NAS…")
        pkg?.status == "non_installed" -> bi("网盘套件未安装", "Cloud package not installed")
        pkg?.status == "stopped" -> bi("网盘套件已停止", "Cloud package stopped")
        pkg?.status == "running" -> bi("DSM 套件已运行，未读到后台状态", "Package running; worker status unavailable")
        else -> bi("未确认后台状态，请检查连接和账号权限", "Worker status unknown; check your connection and permissions")
    }

    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = if (isExpanded) 960.dp else 720.dp)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // Compact Page Header
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        bi("网盘直传", "NAS cloud transfers"),
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        bi("由 NAS 直接收发，手机关掉也能继续。", "Transferred by your NAS even after closing the app."),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                IconButton(
                    onClick = { runWork { refresh() } },
                    enabled = !busy && !loading,
                    modifier = Modifier.size(36.dp)
                ) {
                    Icon(Icons.Outlined.Refresh, contentDescription = bi("刷新", "Refresh"), modifier = Modifier.size(20.dp))
                }
            }

            if (busy || loading) LinearProgressIndicator(Modifier.fillMaxWidth().clip(RoundedCornerShape(999.dp)))
            if (msg.isNotBlank()) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.secondaryContainer
                ) {
                    Text(
                        msg,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 9.dp)
                    )
                }
            }

            if (!isConnected) {
                // UNCONNECTED STATE: Make picking a cloud provider immediate and unmistakable
                CloudSectionCard {
                    Text(
                        bi("选择要连接的网盘", "Choose a cloud drive to connect"),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        bi("点下方任一网盘开始授权或配置账号；连接后即可在 NAS 与网盘间直传。", "Tap a cloud provider below to connect an account, then start transfers."),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    CloudProviderGrid(
                        worker = worker,
                        enabled = !busy,
                        onPick = { selected = it }
                    )
                }

                // Package status / installation right below when needed
                CloudPackageFooterStrip(
                    heading = heading,
                    statusNote = if (!loading && worker == null) statusNote else "",
                    canManageToggle = worker != null,
                    manageExpanded = manage,
                    busy = busy,
                    loading = loading,
                    onToggleManage = { manage = !manage },
                    onRefresh = { runWork { refresh() } }
                )
                if ((!loading && worker == null) || manage) {
                    CloudPackageInstall(
                        repository.client,
                        repository.client.activeBaseUrl(),
                        onSwitchAccount = onSwitchAccount,
                        onReady = { scope.launch { refresh() } }
                    )
                }
            } else {
                // CONNECTED STATE: Prioritize Account + Upload/Download + Task Progress
                val accountCard: @Composable () -> Unit = {
                    CloudSectionCard {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                bi("已连接账号", "Connected account"),
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.weight(1f)
                            )
                            TextButton(
                                onClick = { showAddMore = true },
                                enabled = !busy,
                                modifier = Modifier.testTag("cloud-add-drive"),
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                            ) {
                                Icon(Icons.Outlined.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text(bi("添加网盘", "Add drive"), maxLines = 1, softWrap = false)
                            }
                        }

                        if (worker.configErrors.isNotEmpty()) {
                            Text(
                                bi("后台未接受这些账号：", "Accounts rejected by the NAS: ") + worker.configErrors.joinToString(),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error
                            )
                        }

                        var menu by remember { mutableStateOf(false) }
                        Box(Modifier.fillMaxWidth()) {
                            OutlinedButton(
                                onClick = { menu = true },
                                modifier = Modifier.fillMaxWidth().testTag("cloud-account-select"),
                                enabled = !busy
                            ) {
                                Icon(Icons.Outlined.CloudQueue, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(8.dp))
                                Text(alias, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Icon(Icons.Outlined.KeyboardArrowDown, contentDescription = null, modifier = Modifier.size(18.dp))
                            }
                            DropdownMenu(menu, { menu = false }) {
                                worker.remotes.forEach { name ->
                                    DropdownMenuItem(
                                        modifier = Modifier.testTag("cloud-account-$name"),
                                        text = { Text(name) },
                                        onClick = {
                                            if (name != alias) remote = ""
                                            alias = name
                                            menu = false
                                        }
                                    )
                                }
                            }
                        }
                    }
                }

                val transferCard: @Composable () -> Unit = {
                    CloudSectionCard {
                        Text(
                            bi("直传文件", "Transfer files"),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            TransferDirectionCard(
                                selected = upload,
                                enabled = !busy,
                                title = bi("上传到网盘", "Upload to cloud"),
                                subtitle = bi("NAS → 网盘", "NAS → Cloud"),
                                icon = Icons.Outlined.CloudUpload,
                                modifier = Modifier.weight(1f).testTag("transfer-upload"),
                                onClick = {
                                    if (!upload) {
                                        local = ""
                                        remote = ""
                                        upload = true
                                    }
                                }
                            )
                            TransferDirectionCard(
                                selected = !upload,
                                enabled = !busy,
                                title = bi("下载到 NAS", "Download to NAS"),
                                subtitle = bi("网盘 → NAS", "Cloud → NAS"),
                                icon = Icons.Outlined.CloudDownload,
                                modifier = Modifier.weight(1f).testTag("transfer-download"),
                                onClick = {
                                    if (upload) {
                                        local = ""
                                        remote = ""
                                        upload = false
                                    }
                                }
                            )
                        }

                        OutlinedButton(
                            onClick = { pickNas = true },
                            enabled = !busy,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Icon(Icons.Outlined.FolderOpen, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text(
                                local.ifEmpty {
                                    if (upload) bi("选择 NAS 源文件", "Choose NAS source file")
                                    else bi("选择 NAS 目标目录", "Choose NAS destination")
                                },
                                modifier = Modifier.weight(1f),
                                softWrap = true
                            )
                        }

                        OutlinedButton(
                            onClick = { browse = true },
                            enabled = alias.isNotBlank() && !busy,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Icon(Icons.Outlined.CloudQueue, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text(
                                if (upload) bi("选择网盘目录", "Choose cloud folder")
                                else bi("选择网盘文件", "Choose cloud file"),
                                modifier = Modifier.weight(1f),
                                softWrap = true
                            )
                        }

                        OutlinedTextField(
                            value = remote,
                            onValueChange = { remote = it },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                            label = {
                                Text(
                                    if (upload) bi("网盘目标目录（留空为根）", "Cloud destination (blank = root)")
                                    else bi("网盘源文件路径", "Cloud source file path")
                                )
                            }
                        )

                        Button(
                            onClick = { confirm = true },
                            enabled = !busy && alias.isNotBlank() && local.isNotBlank() && (upload || remote.isNotBlank()),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(bi("提交给 NAS", "Send job to NAS"))
                        }
                    }
                }

                val taskProgressCard: @Composable () -> Unit = {
                    CloudSectionCard {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text(bi("任务进度", "Task progress"), Modifier.weight(1f),
                                style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                            if (cloudTasks.isNotEmpty()) TextButton(
                                onClick = { allCloudJobsOpen = true }, modifier = Modifier.testTag("cloud-all-jobs")
                            ) { Text(bi("全部任务", "All jobs") + " (" + cloudTasks.size + ")") }
                        }
                        if (cloudTasks.isEmpty()) {
                            Text(
                                bi("当前暂无进行中的网盘传输任务。提交任务后可在此查看 NAS 进度。", "No cloud jobs yet. Submitted tasks show live NAS progress here."),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        } else {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                cloudTasks.take(3).forEach { task ->
                                    CloudTaskRow(task)
                                }
                            }
                        }

                        FlowRow(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            OutlinedButton(onClick = { onOpenTasks(OperationSource.CLOUD_UPLOAD) }, modifier = Modifier.testTag("cloud-upload-history")) {
                                Text(bi("全部上传任务", "All uploads"))
                            }
                            OutlinedButton(onClick = { onOpenTasks(OperationSource.CLOUD_DOWNLOAD) }, modifier = Modifier.testTag("cloud-download-history")) {
                                Text(bi("全部下载任务", "All downloads"))
                            }
                        }
                    }
                }

                val packageCard: @Composable () -> Unit = {
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(14.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerLow
                    ) {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            CloudPackageFooterStrip(
                                heading = heading,
                                statusNote = "",
                                canManageToggle = true,
                                manageExpanded = manage,
                                busy = busy,
                                loading = loading,
                                onToggleManage = { manage = !manage },
                                onRefresh = { runWork { refresh() } }
                            )
                            if (manage) {
                                CloudPackageInstall(
                                    repository.client,
                                    repository.client.activeBaseUrl(),
                                    onSwitchAccount = onSwitchAccount,
                                    onReady = { scope.launch { refresh() } }
                                )
                            }
                        }
                    }
                }

                if (isExpanded) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                        verticalAlignment = Alignment.Top
                    ) {
                        Column(
                            modifier = Modifier.weight(1.05f),
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            accountCard()
                            transferCard()
                        }
                        Column(
                            modifier = Modifier.weight(0.95f),
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            taskProgressCard()
                            packageCard()
                        }
                    }
                } else {
                    accountCard()
                    transferCard()
                    taskProgressCard()
                    HorizontalDivider(
                        modifier = Modifier.padding(top = 4.dp),
                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
                    )
                    packageCard()
                }
            }
        }
    }

    if (showAddMore && isConnected) AlertDialog(
        onDismissRequest = { showAddMore = false },
        title = { Text(bi("选择要连接的网盘", "Choose a cloud drive to connect")) },
        text = { Column(Modifier.verticalScroll(rememberScrollState())) {
            CloudProviderGrid(worker, enabled = !busy, onPick = { showAddMore = false; selected = it })
        } },
        confirmButton = { TextButton({ showAddMore = false }) { Text(bi("关闭", "Close")) } }
    )
    if (allCloudJobsOpen) AlertDialog(
        onDismissRequest = { allCloudJobsOpen = false },
        title = { Text(bi("全部网盘任务", "All cloud jobs")) },
        text = { LazyColumn(Modifier.heightIn(max = 440.dp).testTag("cloud-all-jobs-list"),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(cloudTasks, key = { it.id }) { task -> CloudTaskRow(task) }
        } },
        confirmButton = { TextButton({ allCloudJobsOpen = false }) { Text(bi("关闭", "Close")) } }
    )

    val provider = cloudProviders.find { it.id == selected }
    if (provider != null) key(provider.id) {
        val close = { selected = null }
        when (provider.action(worker)) {
            CloudProviderAction.CHECK_PACKAGE, CloudProviderAction.UNAVAILABLE -> AlertDialog(
                onDismissRequest = close,
                title = { Text(provider.name) },
                text = {
                    Text(
                        if (worker == null) {
                            heading + "。" + bi(
                                "页面上的套件卡可直接安装或启动；账号信息还未提交。",
                                "Use this page’s package card to install or start it. No credentials have been submitted."
                            )
                        } else {
                            bi(
                                "当前后台没有报告这个服务商的接入能力。可在 App 检查套件更新。",
                                "Your worker does not advertise this provider. Check the package in the app."
                            )
                        }
                    )
                },
                confirmButton = {
                    TextButton({ close(); manage = true }) { Text(bi("查看套件", "View package")) }
                },
                dismissButton = {
                    TextButton(close) { Text(bi("关闭", "Close")) }
                }
            )
            CloudProviderAction.SET_UP_QUARK -> AlertDialog(
                onDismissRequest = close,
                title = { Text(provider.name) },
                text = {
                    Column(Modifier.verticalScroll(rememberScrollState())) {
                        QuarkSetupCard(
                            repository,
                            checkNotNull(worker),
                            accountKey = accountKey,
                            onManage = { close(); manage = true },
                            onBound = { a -> close(); alias = a; remote = ""; scope.launch { refresh() } }
                        ) { scope.launch { refresh() } }
                    }
                },
                confirmButton = { TextButton(close) { Text(bi("关闭", "Close")) } }
            )
            CloudProviderAction.ADD_ACCOUNT -> CloudAccountDialog(
                repository.client, provider,
                checkNotNull(worker),
                authTransport(repository.client.activeBaseUrl()),
                onClose = close
            ) { kind, a, grant ->
                repository.registerCloud(a, kind, grant)
                // The upload only delivers configuration. The worker publishes the imported alias on its next heartbeat.
                var accepted = false
                for (i in 1..10) {
                    delay(1500)
                    val next = repository.worker()
                    require(a !in next.configErrors) { bi("NAS 拒绝了此配置，请检查账号或授权。", "The NAS rejected this configuration; check the credentials.") }
                    if (a in next.remotes) {
                        info = next
                        alias = a
                        remote = ""
                        accepted = true
                        break
                    }
                }
                close()
                msg = if (accepted && kind == "quark") bi("已为 NAS 上的夸克账号添加别名。", "Alias added for the Quark account on this NAS.")
                else if (accepted) bi("已添加账号。选择传输方向，或浏览网盘来验证授权。", "Account added. Select a transfer direction, or browse to verify access.")
                else bi("配置已提交，NAS 尚未确认导入。稍后点刷新查看。", "Configuration submitted; import not confirmed. Refresh to check.")
            }
        }
    }

    if (pickNas) CloudNasPicker(
        repository,
        foldersOnly = !upload,
        initial = "",
        onPick = { path, file ->
            val p = file?.path ?: path
            try {
                nasLocation(if (upload) p else "$p/.destination-check", info!!.shares)
                local = p
                msg = ""
            } catch (e: Exception) {
                msg = e.localizedMessage.orEmpty()
            }
            pickNas = false
        },
        onClose = { pickNas = false },
        allowedRoots = listOf(PAYLOAD) + info?.shares.orEmpty().map { "/$it" }
    )

    if (browse) RemoteCloudPicker(
        repository,
        alias,
        upload,
        onClose = { browse = false },
        onPick = { remote = it; browse = false }
    )

    if (confirm) {
        val cp = if (upload) listOf(remote.trimEnd('/'), local.substringAfterLast('/')).filter { it.isNotEmpty() }.joinToString("/") else remote
        val np = if (upload) local else local.trimEnd('/') + "/" + remote.substringAfterLast('/')
        AlertDialog(
            onDismissRequest = { confirm = false },
            title = { Text(bi("确认直传", "Confirm NAS transfer")) },
            text = { Text("NAS: $np\n$alias: $cp") },
            dismissButton = { TextButton({ confirm = false }) { Text(bi("取消", "Cancel")) } },
            confirmButton = {
                TextButton({
                    confirm = false
                    runWork {
                        val state = repository.worker()
                        require(alias in state.remotes)
                        val id = UUID.randomUUID().toString()
                        val dir = if (upload) "upload" else "download"
                        val body = jobBody(id, dir, alias, cp, nasLocation(np, state.shares))
                        val ticket = QueuedCloud(id, dir, np.substringAfterLast('/'), alias)
                        store.add(ticket)
                        try { repository.submitCloud(body) }
                        catch (e: DsmException) { store.forget(id); throw e }
                        val source = if (upload) OperationSource.CLOUD_UPLOAD else OperationSource.CLOUD_DOWNLOAD
                        operations.upsertRemote("cloud:$accountKey:$id", source, ticket.name, bi("已提交给 NAS", "Submitted to NAS"), null, null, null, TransferStatus.QUEUED)
                        msg = bi("已提交；可在当前页或任务中心查看 NAS 实际进度。", "Submitted. See live NAS progress below or in Task Center.")
                    }
                }) { Text(bi("开始", "Start")) }
            }
        )
    }
}

@Composable
private fun CloudSectionCard(content: @Composable ColumnScope.() -> Unit) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            content = content
        )
    }
}

@Composable
private fun CloudProviderGrid(
    worker: WorkerInfo?,
    enabled: Boolean,
    onPick: (String) -> Unit
) {
    val cols = if (LocalConfiguration.current.screenWidthDp >= 560) 3 else 2
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        cloudProviders.chunked(cols).forEach { row ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                row.forEach { p ->
                    OutlinedCard(
                        onClick = { onPick(p.id) },
                        modifier = Modifier.weight(1f).testTag("provider-" + p.id),
                        enabled = enabled,
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Column(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalArrangement = Arrangement.spacedBy(3.dp)
                        ) {
                            Text(p.name, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                            Text(
                                when (p.action(worker)) {
                                    CloudProviderAction.SET_UP_QUARK -> bi("查看授权状态", "Check authorization")
                                    CloudProviderAction.UNAVAILABLE -> bi("当前套件未提供", "Not in this worker")
                                    CloudProviderAction.CHECK_PACKAGE -> bi("需先安装或启动套件", "Install / check package")
                                    CloudProviderAction.ADD_ACCOUNT -> when (p.id) {
                                        "baidu" -> bi("个人账号 · 无需开发者密钥", "Personal account · no developer keys")
                                        else -> bi("已授权 · 添加同账号别名", "Already authorized · add an alias")
                                    }
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
                repeat(cols - row.size) {
                    Spacer(Modifier.weight(1f))
                }
            }
        }
    }
}

@Composable
private fun CloudTaskRow(task: TransferTask) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    if (task.source == OperationSource.CLOUD_UPLOAD) bi("上传到网盘", "Upload")
                    else bi("下载到 NAS", "Download"),
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.primary
                )
                Text(
                    task.name,
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Text(
                    task.status.label,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            val bytesText = if (task.bytesKnown && task.totalBytes > 0) {
                "${DsmFormatters.formatBytes(task.transferredBytes)} / ${DsmFormatters.formatBytes(task.totalBytes)}"
            } else if (task.bytesKnown) {
                DsmFormatters.formatBytes(task.transferredBytes)
            } else ""
            Text(
                listOf(task.stage, bytesText).filter { it.isNotBlank() }.joinToString(" · "),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (task.status == TransferStatus.RUNNING || task.status == TransferStatus.QUEUED) {
                val prog = task.reportedProgress
                if (prog != null) {
                    LinearProgressIndicator(
                        progress = { prog },
                        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(999.dp))
                    )
                } else {
                    LinearProgressIndicator(
                        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(999.dp))
                    )
                }
            }
        }
    }
}

@Composable
private fun TransferDirectionCard(
    selected: Boolean,
    enabled: Boolean,
    title: String,
    subtitle: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Surface(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier,
        shape = RoundedCornerShape(12.dp),
        color = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(
            width = if (selected) 1.5.dp else 1.dp,
            color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
        )
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            Icon(
                icon,
                contentDescription = null,
                modifier = Modifier.size(18.dp),
                tint = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(
                title,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface
            )
            Text(
                subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.8f)
                else MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun CloudPackageFooterStrip(
    heading: String,
    statusNote: String,
    canManageToggle: Boolean,
    manageExpanded: Boolean,
    busy: Boolean,
    loading: Boolean,
    onToggleManage: () -> Unit,
    onRefresh: () -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Icon(
                Icons.Outlined.Settings,
                contentDescription = null,
                modifier = Modifier.size(16.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(
                heading,
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (canManageToggle) {
                TextButton(
                    onClick = onToggleManage,
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                ) {
                    Text(
                        if (manageExpanded) bi("收起套件", "Hide") else bi("管理套件", "Package"),
                        maxLines = 1,
                        softWrap = false
                    )
                }
            }
            TextButton(
                onClick = onRefresh,
                enabled = !busy && !loading,
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
            ) {
                Text(bi("刷新", "Refresh"), maxLines = 1, softWrap = false)
            }
        }
        if (statusNote.isNotBlank()) {
            Text(statusNote, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun RemoteCloudPicker(repo: FileStationRepository, alias: String, directories: Boolean, onClose: () -> Unit, onPick: (String) -> Unit) {
    var path by remember { mutableStateOf("") }
    var rows by remember { mutableStateOf<List<RemoteEntry>?>(null) }
    var notice by remember { mutableStateOf("") }
    LaunchedEffect(path, alias) {
        rows = null
        notice = ""
        try {
            val (e, truncated) = repo.cloudList(alias, path)
            rows = e
            if (truncated) notice = bi("目录较大，仅列部分项目；也可手动输入路径。", "Large listing truncated; you may enter the path manually.")
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            notice = e.localizedMessage.orEmpty()
        }
    }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("$alias: /$path") },
        text = {
            Column {
                if (path.isNotEmpty()) TextButton({ path = path.substringBeforeLast('/', "") }) { Text(bi("↑ 上一级", "↑ Parent")) }
                if (rows == null && notice.isEmpty()) LinearProgressIndicator(Modifier.fillMaxWidth())
                if (notice.isNotEmpty()) Text(notice, style = MaterialTheme.typography.bodySmall)
                LazyColumn(Modifier.heightIn(max = 320.dp)) {
                    items(rows.orEmpty().filter { it.dir || !directories }) { entry ->
                        TextButton({
                            val next = listOf(path, entry.name).filter(String::isNotEmpty).joinToString("/")
                            if (entry.dir) path = next else onPick(next)
                        }) {
                            Text((if (entry.dir) "▸ " else "") + entry.name)
                        }
                    }
                }
            }
        },
        confirmButton = {
            if (directories) TextButton({ onPick(path) }, enabled = rows != null) { Text(bi("选此目录", "Use folder")) }
        },
        dismissButton = { TextButton(onClose) { Text(bi("关闭", "Close")) } }
    )
}

@Composable
private fun CloudAccountDialog(
    client: DsmClient, provider: CloudProvider,
    worker: WorkerInfo,
    secure: Boolean,
    onClose: () -> Unit,
    onSave: suspend (String, String, String) -> Unit
) {
    val remotes = worker.remotes
    var advanced by remember { mutableStateOf(false) }
    val p = provider.id
    val scope = rememberCoroutineScope()
    var alias by remember { mutableStateOf(newCloudAlias(p, remotes)) }
    var busy by remember { mutableStateOf(false) }
    var note by remember { mutableStateOf("") }
    val allowed = secure || p == "quark"
    val validAlias = remoteAlias.matches(alias) && alias != "folders" && alias !in remotes
    fun submit(grant: String) {
        if(busy || !allowed || !validAlias) return
        busy = true
        note = ""
        scope.launch {
            try {
                onSave(p, alias, grant)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                note = e.localizedMessage ?: bi("添加失败", "Could not add account")
            } finally {
                busy = false
            }
        }
    }
    AlertDialog(
        onDismissRequest = { if (!busy) onClose() },
        title = { Text(provider.name + " · " + if (p == "quark") bi("添加别名", "Add alias") else bi("添加账号", "Add account")) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (p=="baidu") {
                    BaiduPersonalConnection(client)
                    TextButton({ advanced=!advanced }) {
                        Text(if (advanced) bi("收起开发者授权","Hide developer options") else bi("高级：使用自己的百度开放平台应用","Advanced: use your own Baidu developer app"))
                    }
                }
                if (p=="quark" || advanced) {
                if (!allowed) {
                    Text(
                        bi("当前连接是明文 HTTP。请先用受信任的 DSM HTTPS 或已加密的本地隧道重新连接，再提交网盘凭据。",
                            "This connection uses plain HTTP. Connect via trusted DSM HTTPS or the local encrypted tunnel before submitting credentials."),
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall
                    )
                }
                OutlinedTextField(
                    alias,
                    { alias = it },
                    Modifier.fillMaxWidth().testTag("cloud-account-name"),
                    enabled = !busy,
                    singleLine = true,
                    label = { Text(if (p == "quark") bi("连接别名", "Connection alias") else bi("给这个账号取名", "Account label")) },
                    supportingText = { Text(bi("小写字母开头，可用数字、-、_", "Start with a lowercase letter; digits, - and _ allowed")) }
                )
                when {
                    p == "quark" -> Text(
                        bi("所有夸克别名都使用 NAS 上已授权的同一个账号。这里只添加别名，不会登录另一个账号。", "All Quark aliases use the same authorized account on this NAS. This adds a label, not a second login."),
                        style = MaterialTheme.typography.bodySmall
                    )
                    allowed && validAlias && !busy -> BaiduOfficialAuth { submit(it) }
                }
                if (p != "quark") Text(
                    bi("授权只交给当前 NAS，手机不保存密码。导入后可浏览目录验证账号。", "Credentials go to this NAS and are not stored in phone settings. Browse to verify access after import."),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                }
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                if (note.isNotBlank()) Text(note, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = {
            if (p == "quark") TextButton(
                onClick = { submit("") }, modifier = Modifier.testTag("cloud-connect"), enabled = !busy && validAlias
            ) { Text(bi("保存别名", "Save alias")) }
        },
        dismissButton = { TextButton(onClose, enabled = !busy) { Text(bi("取消", "Cancel")) } }
    )
}
