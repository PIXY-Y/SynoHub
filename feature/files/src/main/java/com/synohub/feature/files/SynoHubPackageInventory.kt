package com.synohub.feature.files

/** Only exact bundled package identifiers get SynoHub controls; preserve all other DSM inventory rows. */
internal fun isSynoHubPackage(id:String):Boolean=NasInstallPackage.entries.any { it.id==id }

internal fun bundledDescription(id:String, english:Boolean):String? = when(id){
    NasInstallPackage.CONNECT.id -> if(english) "Connect to this NAS from SynoHub outside your home network. Uses EasyTier to try a direct peer connection without publishing DSM ports." else "在外网用 SynoHub 访问这台 NAS。通过 EasyTier 尝试与设备打洞直连，无需把 DSM 端口映射到公网。"
    NasInstallPackage.CLOUD.id -> if(english) "Mount cloud drives and copy files between them and NAS folders. The NAS runs the transfer; the phone can disconnect after submitting a task." else "挂载网盘，在网盘与群晖目录之间双向复制文件。传输由 NAS 后台执行，下发任务后手机可以离线。"
    NasInstallPackage.BT.id -> if(english) "Download torrents or magnet links to a NAS folder. SynoHub shows progress and speed and lets you remove tasks and optionally their downloaded files." else "将种子或磁力链接下载到选定的 NAS 目录。在 App 查看进度、速度和管理任务；移除任务时可选择是否同时删除已下载文件。"
    NasInstallPackage.RECYCLE.id -> if(english) "Recover items from SynoHub Files and Photos. Restore selected items to their original folders or set retention in days. Stored in the SynoHub share, separately from DSM shared-folder recycle bins." else "接收从 SynoHub 文件和相册移入的项目。在回收站长按多选、恢复到原目录或设置保留天数。使用 SynoHub 共享文件夹，独立于 DSM 各共享目录的回收站。"
    else->null
}

internal fun synoHubInventory(all:List<DsmMarketPackage>,english:Boolean):List<DsmMarketPackage> {
    val bundled=NasInstallPackage.entries.map { spec ->
        val name=when(spec){
            NasInstallPackage.CONNECT->if(english)"SynoHub Connect (EasyTier)" else "SynoHub 远程连接（EasyTier）"
            NasInstallPackage.CLOUD->if(english)"SynoHub Drive (cloud transfers)" else "SynoHub 网盘互传"
            NasInstallPackage.BT->if(english)"SynoHub BT Downloader" else "SynoHub BT 下载"
            NasInstallPackage.RECYCLE->if(english)"SynoHub Recycle Bin" else "SynoHub 回收站"
        }
        val matches = all.filter { it.id==spec.id && it.installedVersion!=null }
        val local = matches.firstOrNull { it.status.isNotBlank() } ?: matches.firstOrNull()
        DsmMarketPackage(id=spec.id,name=name,version=spec.version,installedVersion=local?.installedVersion,
            isBeta=local?.isBeta?:false,canUpdate=local?.installedVersion?.let { canUpgradeBundled(it,spec.version) }==true,
            platform="x86_64",isOfficial=false,status=local?.status?:"non_installed",description=local?.description?.takeIf{it.isNotBlank()}?:bundledDescription(spec.id,english).orEmpty(),startable=local?.startable,uninstallable=local?.uninstallable)
    }
    return all.filterNot{isSynoHubPackage(it.id)}+bundled
}
