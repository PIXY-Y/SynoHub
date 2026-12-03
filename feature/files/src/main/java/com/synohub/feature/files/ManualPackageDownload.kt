package com.synohub.feature.files

import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalUriHandler
import com.synohub.core.dsm.bi

@Composable internal fun ManualPackageDownload(pkg: NasInstallPackage) {
    val links = LocalUriHandler.current
    val file = "${pkg.id}-${pkg.version}-x86_64.spk"
    Text(bi("Light 版不内置此套件。请从 SynoHub 的 GitHub Releases 下载 $file，由管理员在 DSM「套件中心 → 手动安装」装好并启动，再回此页刷新。",
        "Light does not bundle this package. Download $file from SynoHub Releases. An administrator can install it in DSM → Package Center → Manual Install. Start it, then refresh here."),
        style = MaterialTheme.typography.bodySmall)
    OutlinedButton(onClick = { links.openUri("https://github.com/PIXY-Y/SynoHub/releases") }) {
        Text(bi("去仓库下载套件", "Download package from Releases"))
    }
}
