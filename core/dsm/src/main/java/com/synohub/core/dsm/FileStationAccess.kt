package com.synohub.core.dsm

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import java.io.IOException

/** HTTP status from a binary download, not a DSM API error code. */
class DsmDownloadHttpException(val status: Int) : IOException(bi("下载失败: HTTP $status", "Download failed: HTTP $status"))

/** DSM exposes effective privileges in additional.perm.acl. Missing data is not a denial. */
fun JsonObject.fileStationFolderWritable(): Boolean? {
    val extra = obj("additional") ?: return null
    if (extra.obj("volume_status")?.boolVal("readonly") == true) return false
    val perm = extra.obj("perm") ?: return null
    val acl = perm.obj("acl") ?: perm
    val rights = listOfNotNull((acl["write"] as? JsonPrimitive)?.booleanOrNull,
        (acl["append"] as? JsonPrimitive)?.booleanOrNull)
    return if (rights.isEmpty()) null else rights.all { it }
}
