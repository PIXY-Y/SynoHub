package com.synohub.core.dsm

import android.util.AtomicFile
import java.io.File
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
internal data class PendingDownload(
    val id: String,
    val account: String,
    val name: String,
    val subfolder: String,
    val operation: OperationSource,
    val source: DownloadSource,
    val expected: Long,
    val checkpoint: DownloadCheckpoint = DownloadCheckpoint(),
    val readyToPublish: Boolean = false,
    val targetTreeUri: String? = null,
    val targetDisplayRoot: String? = null
)

internal class PendingDownloads(root: File) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val dir = File(root, "transfer_parts")
    private fun record(id: String) = AtomicFile(File(dir, "$id.json"))
    fun part(id: String) = File(dir, "$id.part")
    fun save(download: PendingDownload) {
        dir.mkdirs()
        val entry = record(download.id)
        val stream = entry.startWrite()
        try {
            stream.write(json.encodeToString(PendingDownload.serializer(), download).toByteArray(Charsets.UTF_8))
            entry.finishWrite(stream)
        } catch (e: Exception) {
            entry.failWrite(stream)
            throw e
        }
    }
    fun get(id: String): PendingDownload? {
        return try {
            json.decodeFromString(PendingDownload.serializer(), record(id).readFully().toString(Charsets.UTF_8))
                .takeIf { it.id == id }
        } catch (_: java.io.FileNotFoundException) {
            null
        } catch (_: kotlinx.serialization.SerializationException) {
            null
        }
    }
    fun forAccount(account: String) = dir.listFiles().orEmpty()
        .map { it.name.removeSuffix(".bak").removeSuffix(".new") }
        .filter { it.matches(Regex("[0-9a-f-]{36}\\.json")) }.distinct()
        .mapNotNull { get(it.removeSuffix(".json")) }.filter { it.account == account }

    fun removeRecordOnly(id: String) {
        deleteParallelChunkMap(part(id))
        record(id).delete()
    }

    fun remove(id: String) {
        val file = part(id)
        deleteParallelChunkMap(file)
        if (file.exists() && !file.delete()) throw java.io.IOException(bi("未能删除续传文件", "Could not delete the partial file"))
        record(id).delete()
    }
}

