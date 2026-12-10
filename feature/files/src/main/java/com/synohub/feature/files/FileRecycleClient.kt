package com.synohub.feature.files

import com.synohub.core.dsm.DsmClient
import com.synohub.core.dsm.bi
import com.synohub.core.dsm.str
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

data class FileRecycleResult(val moved: Set<String>, val remaining: List<String>, val firstError: String?)

/** The same account-scoped recycle bin for Files and Photos. */
class FileRecycleClient(private val client: DsmClient, private val owner: String, origin: String) {
    private val api = NasDriveControl(client, owner, origin, PackageControlEndpoint.RECYCLE)

    suspend fun verifyReady() {
        check(api.call("list").jsonObject["central_storage"]?.jsonPrimitive?.booleanOrNull == true) {
            bi("请在工作台安装或更新回收站套件。", "Install or update the recycle package in Workspace.")
        }
    }

    suspend fun trash(paths: List<String>, onMoved: suspend (Set<String>) -> Unit = {}): FileRecycleResult {
        val requested = paths.distinct()
        val moved = mutableSetOf<String>()
        var firstError: String? = null
        for (batch in requested.chunked(150)) {
            val rows = recycleRows(api.call("trash", recycleBody("paths", batch)))
            val acknowledged = batch.toSet() - remainingRecyclePaths(batch, rows).toSet()
            if (acknowledged.isNotEmpty()) {
                moved += acknowledged
                onMoved(acknowledged)
                client.notifyLibraryFilesChanged(owner, acknowledged)
            }
            if (firstError == null) firstError = rows.firstOrNull { !recycleSucceeded(it) }
                ?.get("error")?.jsonPrimitive?.contentOrNull
        }
        return FileRecycleResult(moved, requested.filterNot(moved::contains), firstError)
    }

    internal suspend fun restore(ids: List<String>): JsonElement {
        val results = mutableListOf<JsonObject>()
        for (batch in ids.distinct().chunked(150)) {
            val rows = recycleRows(api.call("restore", recycleBody("ids", batch)))
            results += rows
            val restored = confirmedRestorePaths(batch, rows)
            if (restored.isNotEmpty()) client.notifyLibraryFilesChanged(owner, restored, restored = true)
        }
        return buildJsonObject { put("items", JsonArray(results)) }
    }
}

internal fun recycleBody(key: String, values: List<String>) = buildJsonObject {
    put(key, JsonArray(values.map(::JsonPrimitive)))
}

internal fun recycleRows(data: JsonElement): List<JsonObject> =
    data.jsonObject.getValue("items").jsonArray.map { it.jsonObject }

internal fun recycleSucceeded(row: JsonObject): Boolean = row["ok"]?.jsonPrimitive?.booleanOrNull == true

internal fun remainingRecyclePaths(paths: List<String>, results: List<JsonObject>): List<String> {
    val moved = results.filter(::recycleSucceeded).map { it.str("path") }.toSet()
    return paths.filterNot(moved::contains)
}

internal fun confirmedRestorePaths(ids: List<String>, results: List<JsonObject>): Set<String> =
    results.asSequence().filter { recycleSucceeded(it) && it.str("id") in ids }.map { it.str("path") }
        .filter { it.startsWith('/') }.toSet()

internal fun filePathForAccount(raw: String, username: String): String {
    val physicalHome = "/homes/$username"
    return (if (username.isNotBlank() && (raw == physicalHome || raw.startsWith("$physicalHome/"))) {
        "/home" + raw.removePrefix(physicalHome)
    } else raw).trimEnd('/')
}

internal fun showsRestoredPath(folder: String, searching: Boolean, paths: Set<String>, username: String): Boolean {
    val current = filePathForAccount(folder, username)
    return paths.any { raw ->
        val restored = filePathForAccount(raw, username)
        val parent = restored.substringBeforeLast('/', "")
        parent == current || restored == current || current.startsWith("$restored/") ||
            searching && parent.startsWith("$current/")
    }
}
