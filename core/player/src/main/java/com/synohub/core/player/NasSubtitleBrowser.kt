package com.synohub.core.player

import com.synohub.core.dsm.DsmClient
import com.synohub.core.dsm.arr
import com.synohub.core.dsm.boolVal
import com.synohub.core.dsm.str
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import java.io.ByteArrayOutputStream
import java.util.Locale

/**
 * Lightweight NAS File Station browser for discovering and downloading external subtitles inside the player.
 */
class NasSubtitleRepository(
    private val client: DsmClient
) {
    suspend fun listShares(): List<NasSubtitleEntry> {
        val data = client.get(
            api = "SYNO.FileStation.List",
            preferredVersion = 2,
            method = "list_share"
        )
        return parseEntries(data, "shares", includeFiles = false)
    }

    suspend fun listFolder(folderPath: String): List<NasSubtitleEntry> {
        val data = client.get(
            api = "SYNO.FileStation.List",
            preferredVersion = 2,
            method = "list",
            params = mapOf(
                "folder_path" to folderPath,
                "sort_by" to "name",
                "sort_direction" to "asc"
            )
        )
        return parseEntries(data, "files", includeFiles = true)
            .sortedWith(compareByDescending<NasSubtitleEntry> { it.isDir }.thenBy { it.name.lowercase(Locale.ROOT) })
    }

    suspend fun downloadSubtitleBytes(path: String, baseUrl: String, maxBytes: Int = 5 * 1024 * 1024): ByteArray {
        val url = client.buildDirectUrl(
            baseUrl = baseUrl,
            api = "SYNO.FileStation.Download",
            preferredVersion = 2,
            method = "download",
            params = mapOf("path" to path, "mode" to "open")
        )
        val out = ByteArrayOutputStream()
        client.downloadToStream(url) { input, _ ->
            val buf = ByteArray(8 * 1024)
            var total = 0
            while (total < maxBytes) {
                val read = input.read(buf, 0, minOf(buf.size, maxBytes - total))
                if (read <= 0) break
                out.write(buf, 0, read)
                total += read
            }
        }
        return out.toByteArray()
    }

    private fun parseEntries(data: JsonObject, key: String, includeFiles: Boolean): List<NasSubtitleEntry> =
        data.arr(key)?.mapNotNull { el ->
            val obj = el.jsonObject
            val name = obj.str("name")
            val path = obj.str("path")
            val isDir = obj.boolVal("isdir", false)
            if (isDir || (includeFiles && isSubtitleFileName(name))) {
                NasSubtitleEntry(name = name, path = path, isDir = isDir)
            } else {
                null
            }
        }.orEmpty()
}
