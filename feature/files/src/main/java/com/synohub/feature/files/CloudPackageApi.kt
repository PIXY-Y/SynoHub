package com.synohub.feature.files

import com.synohub.core.dsm.*
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import java.io.IOException

internal const val CLOUD_PACKAGE_ID = "SynoHubOpenList"
internal const val CLOUD_PACKAGE_ASSET = "SynoHubCloud-x86_64.spk"

internal interface NasPackageSpec { val id:String; val asset:String; val title:String; val version:String }
internal enum class NasInstallPackage(override val id: String, override val asset: String, private val packageTitle: String, override val version:String):NasPackageSpec {
    CONNECT("SynoHubConnect", "SynoHubConnect-x86_64.spk", "SynoHub Connect", "0.1.0-7"),
    CLOUD(CLOUD_PACKAGE_ID, CLOUD_PACKAGE_ASSET, "SynoHub Drive","4.2.10-14"),
    BT("SynoHubBT", "SynoHubBT-x86_64.spk", "SynoHub BT","0.2.0-1"),
    RECYCLE("SynoHubRecycle", "SynoHubRecycle-x86_64.spk", "SynoHub 回收站","0.1.0-8");
    override val title: String get() = if(this == RECYCLE) bi(packageTitle,"SynoHub Recycle Bin") else packageTitle
}

internal data class CloudPkgStatus(val version: String = "", val status: String = "non_installed")

// Revision 4 already supports browsing and transfers. Account details in rev. 5
// are optional; do not interrupt a working NAS just because the phone updated.
internal fun CloudPkgStatus.requiresDriveInstall() =
    status != "running" || canUpgradeBundled(version, "4.2.10-4")

/** The shared heartbeat can outlive an uninstall. Use DSM's inventory on entering the BT page. */
suspend fun DsmClient.btInstalledState(): String {
    val status = cloudPackageStatus(NasInstallPackage.BT).status
    // A filtered Package Center list is not proof of uninstall. Members can read the worker via File Station.
    return if (status=="non_installed" && packageInstallAdmin()!=true) "unknown" else status
}

internal suspend fun DsmClient.cloudPackageStatus(pkg: NasPackageSpec = NasInstallPackage.CLOUD): CloudPkgStatus {
    val list = get("SYNO.Core.Package", 2, "list", mapOf("additional" to """["status"]""")).arr("packages")
        ?: throw IOException(bi("DSM 未返回套件列表", "DSM returned no package list"))
    val match = list.filterIsInstance<JsonObject>().firstOrNull { it.str("id") == pkg.id } ?: return CloudPkgStatus()
    val state = match.obj("additional")?.str("status").orEmpty().ifBlank { match.str("status") }
    val normalized = when(state) {
        "run", "running" -> "running"
        "stop", "stopped" -> "stopped"
        else -> state.ifBlank { "unknown" }
    }
    return CloudPkgStatus(match.str("version"), normalized)
}

/** File Station API Guide, SYNO.FileStation.Info v2: is_manager means the logged-in user is an administrator. */
internal suspend fun DsmClient.packageInstallAdmin(): Boolean? =
    (get("SYNO.FileStation.Info", 2, "get")["is_manager"] as? JsonPrimitive)?.booleanOrNull
