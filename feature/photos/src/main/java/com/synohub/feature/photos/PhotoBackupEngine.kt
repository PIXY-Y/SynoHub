package com.synohub.feature.photos

import com.synohub.core.dsm.DsmClient
import com.synohub.core.dsm.DsmException
import com.synohub.core.dsm.DsmResumableUploads
import com.synohub.core.dsm.DsmUploadSpec
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest
import java.util.UUID
import kotlinx.serialization.json.JsonPrimitive

internal data class BackupMedia(val name: String, val parent: String, val mime: String,
                               val uri: String = "", val modifiedAt: Long? = null, val open: () -> InputStream)
internal fun monthRoot(root: String, media: BackupMedia, now: Long, zone: java.time.ZoneId): String {
    val day=java.time.Instant.ofEpochMilli(media.modifiedAt?.takeIf { it>0 } ?: now).atZone(zone)
    return "$root/" + java.time.format.DateTimeFormatter.ofPattern("uuuu/MM",java.util.Locale.ROOT).format(day)
}
internal data class BackupTarget(val folder: String, val name: String) { val path get() = "$folder/$name" }
internal data class ContentHash(val sha: String, val size: Long)
internal fun hashMedia(input: InputStream, copy: OutputStream? = null, check: () -> Unit = {}): ContentHash {
    val digest = MessageDigest.getInstance("SHA-256")
    var size = 0L
    val buf = ByteArray(64 * 1024)
    while (true) {
        check()
        val n = input.read(buf)
        if (n < 0) break
        digest.update(buf,0,n); copy?.write(buf,0,n); size += n
    }
    return ContentHash(digest.digest().joinToString("") { "%02x".format(it) }, size)
}
internal fun safeComponent(name: String) = name.isNotBlank() && name !in setOf(".","..") && name.none { it == '/' || it == '\\' || it.isISOControl() }
internal fun backupFolder(shared: Boolean, sub: String): String {
    val path = sub.trim().trim('/')
    require(path.isEmpty() || path.split('/').all(::safeComponent)) { "Invalid destination folder" }
    return (if (shared) "/photo" else "/home/Photos") + if (path.isEmpty()) "" else "/$path"
}
/** NAS paths come from the current account's File Station picker, never a physical /volumeN path. */
internal fun BackupOptions.destinationRoot(): String {
    val path=nasDirectory ?: return backupFolder(shared,subfolder)
    require(path.startsWith('/') && path.drop(1).split('/').all(::safeComponent)) { "Invalid DSM directory" }
    return path
}
internal fun isNamedHomePhotos(path: String): Boolean {
    val parts=path.split('/')
    return parts.size>=4 && parts[0].isEmpty() && parts[1]=="homes" && safeComponent(parts[2]) && parts[3]=="Photos"
}
internal fun inPhotosSpace(path: String): Boolean =
    isNamedHomePhotos(path) || listOf("/home/Photos", "/photo").any { path==it || path.startsWith("$it/") }
internal interface BackupRemote {
    /** false means a path collision, never a successful skip. */
    suspend fun create(target: BackupTarget, media: BackupMedia, content: ContentHash, open: () -> InputStream): Boolean
    suspend fun existingHash(target: BackupTarget, check: () -> Unit): ContentHash
}
internal fun backupUploadId(target: BackupTarget, content: ContentHash): String =
    UUID.nameUUIDFromBytes("photo-backup\u0000${target.path}\u0000${content.sha}".toByteArray(Charsets.UTF_8)).toString()

internal class DsmBackupRemote(
    private val client: DsmClient,
    private val resumable: DsmResumableUploads? = null
) : BackupRemote {
    private var supportsResume: Boolean? = null

    override suspend fun create(target: BackupTarget, media: BackupMedia, content: ContentHash, open: () -> InputStream): Boolean {
        val useResume = resumable != null &&
            (supportsResume ?: resumable.available().also { supportsResume = it })
        val id = if (useResume) backupUploadId(target, content) else null
        return try {
            if (id != null) {
                checkNotNull(resumable).transfer(
                    DsmUploadSpec(id, target.folder, target.name, media.mime, content.size, content.sha),
                    openStream = open
                )
            } else {
                // File Station specifies 1805 when overwrite is omitted; overwrite=false can report success on a skipped file.
                client.uploadFile(target.folder, target.name, media.mime, content.size, overwrite = null, openStream = open)
            }
            true
        } catch (e: DsmException) {
            if (e.code != 1805 && e.code != 414) throw e
            if (id != null) checkNotNull(resumable).discard(id)
            false
        }
    }
    override suspend fun existingHash(target: BackupTarget, check: () -> Unit): ContentHash {
        val url = client.buildDirectUrl("SYNO.FileStation.Download",2,"download",
            mapOf("path" to "[${JsonPrimitive(target.path)}]","mode" to "download"))
        var digest: ContentHash? = null
        client.downloadToStream(url) { stream, _ -> digest = hashMedia(stream, check = check) }
        return checkNotNull(digest)
    }
}
internal interface BackupHistory {
    fun has(scope: String, sha: String): Boolean
    fun record(scope: String, sha: String, path: String)
}
/** The immutable one-file snapshot makes both the digest and all upload retries describe identical bytes. */
internal suspend fun backupOne(media: BackupMedia, root: String, scope: String, cache: File,
                               history: BackupHistory, remote: BackupRemote, check: () -> Unit): Boolean {
    require(safeComponent(media.name) && (media.parent.isEmpty() || media.parent.split('/').all(::safeComponent)))
    check()
    // Routine scans must not need a second file's worth of free phone storage for existing backups.
    val sourceHash = media.open().use { hashMedia(it, check = check) }
    if (history.has(scope,sourceHash.sha)) return false
    val temp = File.createTempFile("photo-", ".part", cache)
    try {
        val hash = media.open().use { src -> temp.outputStream().use { hashMedia(src,it,check) } }
        if (hash != sourceHash) throw IOException("Source changed during backup: " + media.name)
        val dir = if (media.parent.isEmpty()) root else "$root/${media.parent}"
        suspend fun save(name: String): Boolean? {
            check()
            val target = BackupTarget(dir,name)
            val made = remote.create(target,media,hash) {
                object : java.io.FilterInputStream(temp.inputStream()) {
                    override fun read(b: ByteArray, off: Int, len: Int): Int { check(); return super.read(b,off,len) }
                }
            }
            if (!made && remote.existingHash(target,check) != hash) return null
            history.record(scope,hash.sha,target.path)
            return made
        }
        save(media.name)?.let { return it }
        val dot = media.name.lastIndexOf('.').takeIf { it > 0 } ?: media.name.length
        val ext = media.name.substring(dot)
        // Leave room for suffix even when the original filename is already near the filesystem byte limit.
        var stem = media.name.substring(0,dot)
        val suffix = "-" + hash.sha.take(16) + ext
        while ((stem + suffix).toByteArray().size > 250 && stem.isNotEmpty()) stem = stem.dropLast(1)
        return save(stem + suffix) ?: throw IOException("Backup name collision: " + media.name)
    } finally { temp.delete() }
}
