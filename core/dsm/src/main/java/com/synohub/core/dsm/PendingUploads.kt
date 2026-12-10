package com.synohub.core.dsm

import android.content.ContentResolver
import android.net.Uri
import android.util.AtomicFile
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json

@Serializable
internal data class PendingUpload(
    val id: String, val account: String, val folder: String, val name: String,
    val mime: String, val operation: OperationSource, val size: Long, val sha256: String,
    val sourceUri: String? = null, val overwrite: Boolean? = null, val confirmed: Long = 0L,
    val remoteAttempted: Boolean = false
) {
    fun specification() = DsmUploadSpec(id = id, folder = folder, name = name, mimeType = mime,
        totalBytes = size, overwrite = overwrite, sha256 = sha256)
}

internal class PendingUploads(root: File, private val resolver: ContentResolver) {
    private val dir = File(root, "upload_parts")
    private fun source(id: String) = File(dir, "$id.source")
    private fun record(id: String) = AtomicFile(File(dir, "$id.json"))
    private val entryName = Regex("[0-9a-f-]{36}\\.json")

    suspend fun prepare(
        id: String, account: String, folder: String, name: String, mime: String,
        operation: OperationSource, uri: Uri, openStream: () -> InputStream
    ): PendingUpload {
        val durable = resolver.persistedUriPermissions.any { it.uri == uri && it.isReadPermission }
        val digest = MessageDigest.getInstance("SHA-256")
        var length = 0L
        if (!durable) dir.mkdirs()
        try {
            val file = if (durable) null else source(id)
            file?.outputStream().use { out ->
                openStream().use { input ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        coroutineContext.ensureActive()
                        val n = input.read(buffer)
                        if (n < 0) break
                        out?.write(buffer, 0, n)
                        digest.update(buffer, 0, n)
                        length += n
                    }
                }
            }
            val sha = digest.digest().joinToString("") { "%02x".format(it) }
            return PendingUpload(id, account, folder, name, mime, operation, length, sha, uri.toString().takeIf { durable })
                .also(::save)
        } catch (e: Exception) {
            source(id).delete()
            throw e
        }
    }

    fun open(upload: PendingUpload): InputStream =
        if (upload.sourceUri == null) source(upload.id).inputStream()
        else resolver.openInputStream(Uri.parse(upload.sourceUri))
            ?: throw IOException(bi("原文件已无法读取", "Cannot read the original file"))

    fun save(upload: PendingUpload) {
        dir.mkdirs()
        val entry = record(upload.id)
        val stream = entry.startWrite()
        try {
            stream.write(Json.encodeToString(PendingUpload.serializer(), upload).toByteArray(Charsets.UTF_8))
            entry.finishWrite(stream)
        } catch (e: Exception) {
            entry.failWrite(stream)
            throw e
        }
    }

    fun get(id: String): PendingUpload? = try {
        Json.decodeFromString(PendingUpload.serializer(), record(id).readFully().toString(Charsets.UTF_8)).takeIf { it.id == id }
    } catch (_: FileNotFoundException) { null }
      catch (_: SerializationException) { null }

    fun forAccount(account: String): List<PendingUpload> = dir.listFiles().orEmpty()
        .map { it.name.removeSuffix(".bak").removeSuffix(".new") }.filter(entryName::matches).distinct()
        .mapNotNull { get(it.removeSuffix(".json")) }.filter { it.account == account }

    fun remove(id: String) {
        val file = source(id)
        if (file.exists() && !file.delete()) throw IOException(bi("未能删除本机上传暂存文件", "Could not remove the local upload staging file"))
        record(id).delete()
    }
}

