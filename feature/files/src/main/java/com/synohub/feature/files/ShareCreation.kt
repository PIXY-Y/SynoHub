package com.synohub.feature.files

import com.synohub.core.dsm.DsmClient
import com.synohub.core.dsm.arr
import com.synohub.core.dsm.bi
import com.synohub.core.dsm.boolVal
import com.synohub.core.dsm.str
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

internal data class ShareVolume(val path: String, val title: String)

private val internalVolumePath = Regex("/volume[1-9][0-9]*")

internal suspend fun DsmClient.writableShareVolumes(): List<ShareVolume> {
    check(packageInstallAdmin() == true) {
        bi("请用 DSM 管理员账号新建共享文件夹。", "Use a DSM administrator account to create a shared folder.")
    }
    val data = get("SYNO.Core.Storage.Volume", 1, "list", mapOf(
        "limit" to "-1", "offset" to "0", "location" to JsonPrimitive("internal").toString()
    ))
    return data.arr("volumes").orEmpty().mapNotNull { raw ->
        val volume = raw as? JsonObject ?: return@mapNotNull null
        val path = volume.str("volume_path")
        if (!internalVolumePath.matches(path) || volume.boolVal("readonly")) return@mapNotNull null
        ShareVolume(path, volume.str("display_name").ifBlank { path })
    }.sortedBy { it.path.removePrefix("/volume").toIntOrNull() ?: Int.MAX_VALUE }
}

internal suspend fun DsmClient.createFileStationShare(name: String, volume: ShareVolume) {
    require(name.isNotBlank() && name !in setOf(".", "..") && name.none { it == '/' || it == '\\' || it.isISOControl() }) {
        bi("请输入有效的共享文件夹名称。", "Enter a valid shared folder name.")
    }
    // Mirror DSM Control Panel: the root is a set of shares, not a File Station directory.
    val shareInfo = buildJsonObject {
        put("name", name)
        put("name_org", "")
        put("vol_path", volume.path)
        put("desc", "")
    }
    post("SYNO.Core.Share", 1, "create", mapOf(
        "name" to JsonPrimitive(name).toString(),
        "shareinfo" to shareInfo.toString()
    ))
}
