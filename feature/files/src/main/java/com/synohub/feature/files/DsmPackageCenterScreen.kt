package com.synohub.feature.files

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.synohub.core.dsm.DsmClient
import com.synohub.core.dsm.bi
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch

internal enum class MarketSection { INSTALLED, AVAILABLE, BETA }
internal fun marketRows(all:List<DsmMarketPackage>,section:MarketSection,term:String):List<DsmMarketPackage>{
    val rows=all.asSequence().filter {
        when(section) {
            MarketSection.INSTALLED -> it.installedVersion!=null
            MarketSection.AVAILABLE -> it.installedVersion==null && !it.isBeta
            MarketSection.BETA -> it.isBeta
        } && (it.name.contains(term.trim(),true)||it.id.contains(term.trim(),true))
    }.sortedWith(compareByDescending<DsmMarketPackage>{it.canUpdate}.thenBy{it.isBeta}.thenBy{it.name.lowercase()})
    return if(section==MarketSection.INSTALLED) rows.distinctBy{it.id}.toList() else rows.toList()
}

@Composable
fun DsmPackageCenterScreen(client:DsmClient,base:String,chatOnlyAtStart:Boolean,onBack:()->Unit,onSwitchAccount:()->Unit,onChanged:suspend(String)->Unit){
    val context=LocalContext.current
    val bundles=context.resources.getBoolean(com.synohub.core.dsm.R.bool.synohub_bundles_nas_packages)
    val scope=rememberCoroutineScope()
    var catalog by remember { mutableStateOf<DsmMarketCatalog?>(null) }
    var section by remember { mutableStateOf(MarketSection.INSTALLED) }
    var term by remember { mutableStateOf(if(chatOnlyAtStart) "Chat" else "") }
    var ownOnly by remember { mutableStateOf(false) }
    val english by com.synohub.core.dsm.AppLocale.isEnglishFlow.collectAsState()
    val icons=rememberMarketIcons(client,base)
    var details by remember(base) { mutableStateOf<DsmMarketPackage?>(null) }
    var removing by remember(base) { mutableStateOf<Pair<DsmMarketPackage,String?>?>(null) }
    var control by remember { mutableStateOf<Triple<DsmMarketPackage,Boolean,String?>?>(null) }
    var first by remember { mutableStateOf(true) }
    var update by remember { mutableIntStateOf(0) }
    var admin by remember { mutableStateOf<Boolean?>(null) }
    var loading by remember { mutableStateOf(true) }
    var working by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("") }
    var problem by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf<DsmMarketPackage?>(null) }
    var bundled by remember { mutableStateOf<NasInstallPackage?>(null) }
    var volume by remember { mutableStateOf<Pair<List<String>,CompletableDeferred<String?>>?>(null) }
    LaunchedEffect(update) {
        loading=true;problem=""
        try {
            admin=client.packageInstallAdmin()
            val fresh=client.dsmPackageCatalog()
            val rows=fresh.packages
            catalog=fresh
            if(first && chatOnlyAtStart) {
                section=if(rows.any{it.id=="Chat"&&it.installedVersion!=null}) MarketSection.INSTALLED else MarketSection.AVAILABLE
            }
            first=false
        }catch(e:CancellationException){throw e}catch(e:Exception){problem=e.localizedMessage?:bi("读取套件失败","Could not load package list")}
        finally{loading=false}
    }
    Column(Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal=16.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){
        Row(verticalAlignment=Alignment.CenterVertically) {
            TextButton(onBack){Text(bi("返回","Back"))}
            Text(bi("套件中心","Package Center"),Modifier.weight(1f),style=MaterialTheme.typography.titleLarge)
            TextButton({update++},enabled=!loading&&!working){Text(bi("刷新","Refresh"))}
        }
        TabRow(section.ordinal) {
            MarketSection.entries.forEach { tab->
                Tab(selected=tab==section,onClick={section=tab},text={Text(when(tab){
                    MarketSection.INSTALLED->bi("已安装","Installed")
                    MarketSection.AVAILABLE->bi("未安装","Available")
                    MarketSection.BETA->bi("测试版","Beta")
                })})
            }
        }
        FilterChip(selected=ownOnly,onClick={ownOnly=!ownOnly},modifier=Modifier.testTag("market-synohub-only"),
            label={Text(bi("仅看 SynoHub 套件","SynoHub packages only"))})
        OutlinedTextField(term,{term=it},Modifier.fillMaxWidth(),singleLine=true,label={Text(bi("搜索套件","Search packages"))})
        if(admin==false) TextButton(onSwitchAccount){Text(bi("请切换 DSM 管理员账号安装或更新","Switch to a DSM administrator to install or update"))}
        if(loading||working) LinearProgressIndicator(modifier=Modifier.fillMaxWidth())
        if(problem.isNotBlank())Text(problem,color=MaterialTheme.colorScheme.error)
        catalog?.catalogWarning?.let { Text(it, style=MaterialTheme.typography.bodySmall) }
        if(chatOnlyAtStart || term.contains("Chat",true)) catalog?.chatWarning?.let { Text(it,style=MaterialTheme.typography.bodySmall) }
        if(message.isNotBlank())Text(message,style=MaterialTheme.typography.bodyMedium)
        val rows=remember(catalog,section,term,ownOnly,english){catalog?.let {
            marketRows(synoHubInventory(it.packages,english).filter{p->!ownOnly||isSynoHubPackage(p.id)},section,term)
        }.orEmpty()}
        if(rows.isEmpty()&&!loading&&problem.isBlank()) Text(bi("没有匹配的套件","No matching packages"))
        LazyColumn(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(6.dp)) {
            items(rows,key={it.id+":"+it.isBeta}) { item->
                val local=NasInstallPackage.entries.firstOrNull{it.id==item.id}
                val upgrade=if(local!=null && item.installedVersion!=null) canUpgradeBundled(item.installedVersion,local.version) else item.canUpdate
                val desired=local?.version?:item.version
                Card(onClick={details=item},modifier=Modifier.testTag("market-row-"+item.id)) { Row(Modifier.fillMaxWidth().padding(12.dp),verticalAlignment=Alignment.CenterVertically){
                    MarketIcon(item,base,icons,40.dp)
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text(item.name, style=MaterialTheme.typography.titleMedium)
                        val stateLabel=when(item.status){"run","running"->bi("运行中","Running");"stop","stopped"->bi("已停用","Stopped");"start_failed"->bi("启动失败","Start failed");"non_installed",""->"";else->item.status}
                        Text(listOfNotNull(if(local!=null)bi("SynoHub 第三方套件","SynoHub package") else null,stateLabel.takeIf{it.isNotBlank()}).joinToString(" · "),style=MaterialTheme.typography.labelSmall)
                        Text(listOfNotNull(item.installedVersion?.let{bi("已安装 $it","Installed $it")},if(item.installedVersion==null||upgrade)desired else null,if(item.isBeta)"Beta" else null).joinToString(" · "),style=MaterialTheme.typography.bodySmall)
                    }
                    val running=item.status in setOf("running","run")
                    val startFailed=item.status=="start_failed"
                    val stopped=item.status in setOf("stopped","stop","start_failed")
                    if(item.startable!=false && item.installedVersion!=null && (running||stopped)) {
                        TextButton(enabled=admin==true&&!working, modifier=Modifier.testTag((if(running)"market-stop-" else "market-start-")+item.id),
                            onClick={control=Triple(item,!running,client.sessionManager.gatewayAccountScope())}){
                            Text(if(running)bi("停用","Stop") else if(startFailed) bi("重试启动","Retry") else bi("启用","Start"))
                        }
                    }
                    if(local!=null || item.canInstall) TextButton(enabled=(admin==true||(!bundles&&local!=null))&&!working,modifier=Modifier.testTag("market-install-"+item.id),onClick={if(local!=null)bundled=local else confirm=item}){
                        Text(if(!bundles && local!=null && (upgrade||item.installedVersion==null)) bi("手动安装","Manual install") else if(upgrade) bi("更新","Update") else if(item.installedVersion==null) bi("安装","Install") else bi("管理","Manage"))
                    }
                } }
            }
        }
    }
    details?.let{p->
        PackageDetails(p,base,icons,english,admin==true&&!working&&p.installedVersion!=null&&p.uninstallable==true&&client.isApiAvailable("SYNO.Core.Package.Uninstallation"),
            onRemove={details=null;removing=p to client.sessionManager.gatewayAccountScope()},onClose={details=null})
    }
    removing?.let{(p,account)->
        AlertDialog(onDismissRequest={removing=null},title={Text(bi("卸载","Uninstall")+" · "+p.name)},
            text={Text(bi("将从当前 NAS 卸载 ${p.name}（${p.installedVersion}）。该服务会停止，设置和任务可能受影响。本操作不主动删除共享文件；不会代选删除数据，也不会卸载其他套件。","Remove ${p.name} (${p.installedVersion}) from this NAS? Its service will stop; settings and tasks may be affected. No shared-file deletion, data-removal option or removal of other packages will be requested."))},
            confirmButton={TextButton(modifier=Modifier.testTag("market-uninstall-confirm"),onClick={
                removing=null;working=true;message=bi("正在等待 DSM 卸载…","Waiting for DSM to uninstall…");problem=""
                scope.launch { try{
                    client.uninstallMarketPackage(base,p,account)
                    message=bi("DSM 已确认卸载：","DSM confirmed removal: ")+p.name
                    update++;onChanged(p.id)
                }catch(e:CancellationException){throw e}catch(e:Exception){message="";problem=e.localizedMessage.orEmpty()}
                finally{working=false} }
            }){Text(bi("确认卸载","Confirm uninstall"),color=MaterialTheme.colorScheme.error)}},
            dismissButton={TextButton({removing=null}){Text(bi("取消","Cancel"))}})
    }
    control?.let { (p,start,owner) ->
        val action=if(start)bi("启用","Start") else bi("停用","Stop")
        AlertDialog(onDismissRequest={control=null},title={Text(action+" · "+p.name)},
            text={Text(if(start)bi("将在当前 NAS 上启动此套件。","Start this package on the current NAS.") else bi("停用会中断此套件的服务，但不会卸载或删除数据。若它提供当前远程连接，操作可能让手机离线。","Stopping interrupts this service without uninstalling it or deleting its data. Stopping the service that provides this remote connection may disconnect the phone."))},
            confirmButton={Button(modifier=Modifier.testTag("market-control-confirm"),onClick={
                control=null;working=true;problem="";message=bi("正在等待 DSM 确认…","Waiting for DSM…")
                scope.launch { try {
                    client.setPackageRunning(base,p,start,owner)
                    message=p.name+" · "+if(start)bi("DSM 已确认运行","DSM confirmed running") else bi("DSM 已确认停止","DSM confirmed stopped")
                    update++;onChanged(p.id)
                }catch(e:CancellationException){throw e}catch(e:Exception){message="";problem=e.localizedMessage.orEmpty()}
                 finally{working=false} }
            }){Text(action)}},dismissButton={TextButton({control=null}){Text(bi("取消","Cancel"))}})
    }
    bundled?.let { pkg ->
        AlertDialog(onDismissRequest={bundled=null},title={Text(pkg.title)},text={
            androidx.compose.foundation.lazy.LazyColumn { item {
                NasPackageInstall(client,base,pkg,onSwitchAccount){bundled=null;update++}
            } }
        },confirmButton={TextButton({bundled=null}){Text(bi("关闭","Close"))}})
    }
    confirm?.let { pkg ->
        AlertDialog(onDismissRequest={confirm=null},title={Text(pkg.name+" · "+pkg.version)},text={
            Text((if(pkg.isBeta) bi("这是测试版。","This is a beta release. ") else "")+
                bi("确认后从群晖官方下载到手机临时目录，再提交给当前 NAS 的 DSM 校验签名并安装。结束后删除手机上的安装包。",
                    "After you confirm, SynoHub downloads the official package to temporary phone storage and submits it to the current NAS for signature verification and installation. The temporary package is then removed."))
        },confirmButton={Button(onClick={
            confirm=null; working=true; problem=""
            scope.launch { try {
                client.installOfficialSpk(context,base,pkg,chooseVolume={opts->
                    val answer=CompletableDeferred<String?>();volume=opts to answer
                    try {answer.await()}finally{volume=null}
                },report={message=it})
                message=bi("DSM 已确认安装：","DSM confirmed installation: ")+pkg.name+" "+pkg.version
                update++;onChanged(pkg.id)
            }catch(e:CancellationException){throw e}catch(e:Exception){problem=e.localizedMessage.orEmpty();message=""}finally{working=false} }
        }){Text(if(pkg.canUpdate) bi("确认更新","Confirm update") else bi("安装到 NAS","Install on NAS"))}},
            dismissButton={TextButton({confirm=null}){Text(bi("取消","Cancel"))}})
    }
    volume?.let { (names, answer) ->
        AlertDialog(onDismissRequest={answer.complete(null)},title={Text(bi("选择安装卷","Choose an installation volume"))},
            text={Column { names.forEach{v->TextButton({answer.complete(v)}){Text(v)}} }},confirmButton={},
            dismissButton={TextButton({answer.complete(null)}){Text(bi("取消","Cancel"))}})
    }
}
