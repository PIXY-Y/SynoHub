package com.synohub.core.dsm

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.io.RandomAccessFile
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Response
import kotlin.coroutines.coroutineContext

internal const val PARALLEL_DOWNLOAD_THRESHOLD_BYTES = 4L * 1024L * 1024L
internal const val PARALLEL_CHUNK_BYTES = 1024 * 1024
internal const val PARALLEL_WORKERS = 6

private val chunkMapJson = Json { ignoreUnknownKeys = true; encodeDefaults = true }

@Serializable
internal data class ParallelChunkMap(
    val validator: String,
    val total: Long,
    val chunkBytes: Int,
    val prefixBytes: Long,
    val completed: List<Int>
)

internal fun parallelChunkMapFile(part: File): File = File(part.parentFile, part.name + ".chunks")

internal fun loadParallelChunkMap(part: File, checkpoint: DownloadCheckpoint): ParallelChunkMap? {
    val file = parallelChunkMapFile(part)
    if (!file.isFile || !part.isFile) return null
    val parsed = runCatching {
        chunkMapJson.decodeFromString(ParallelChunkMap.serializer(), file.readText(Charsets.UTF_8))
    }.getOrNull() ?: return null
    val expectedValidator = checkpoint.validator ?: return null
    if (parsed.validator != expectedValidator || parsed.total <= 0L ||
        (checkpoint.total != null && parsed.total != checkpoint.total) ||
        parsed.chunkBytes <= 0 || parsed.prefixBytes !in 0L..parsed.total ||
        part.length() != parsed.total
    ) {
        return null
    }
    val tailLen = parsed.total - parsed.prefixBytes
    val chunkCount = if (tailLen <= 0L) 0 else ((tailLen + parsed.chunkBytes - 1L) / parsed.chunkBytes).toInt()
    if (parsed.completed.any { it < 0 || it >= chunkCount }) return null
    return parsed
}

internal fun saveParallelChunkMap(part: File, map: ParallelChunkMap) {
    part.parentFile?.mkdirs()
    val file = parallelChunkMapFile(part)
    val tmp = File(part.parentFile, part.name + ".chunks.tmp")
    val encoded = chunkMapJson.encodeToString(ParallelChunkMap.serializer(), map)
    tmp.writeText(encoded, Charsets.UTF_8)
    if (!tmp.renameTo(file)) {
        file.writeText(encoded, Charsets.UTF_8)
        tmp.delete()
    }
}

internal fun deleteParallelChunkMap(part: File) {
    parallelChunkMapFile(part).delete()
    File(part.parentFile, part.name + ".chunks.tmp").delete()
}

internal fun persistedDownloadBytes(part: File, checkpoint: DownloadCheckpoint): Long {
    val map = loadParallelChunkMap(part, checkpoint) ?: return part.length()
    var total = map.prefixBytes
    for (idx in map.completed.distinct()) {
        val cStart = map.prefixBytes + idx.toLong() * map.chunkBytes.toLong()
        if (cStart < map.total) {
            val cEnd = minOf(cStart + map.chunkBytes.toLong() - 1L, map.total - 1L)
            total += (cEnd - cStart + 1L)
        }
    }
    return total.coerceAtMost(map.total)
}

internal sealed interface RangeProbeOutcome {
    data class Partial(
        val start: Long,
        val end: Long,
        val total: Long,
        val validator: String,
        val bytes: ByteArray
    ) : RangeProbeOutcome

    data class FullStream(val totalBytes: Long) : RangeProbeOutcome
}

private data class ParsedContentRange(val start: Long, val end: Long, val total: Long)

private class RangeIntegrityException(message: String) : IOException(message)

private val parallelContentRange = Regex("""bytes (\d+)-(\d+)/(\d+)""")

internal fun isLoopbackTunnelUrl(baseUrl: String): Boolean {
    val host = baseUrl.toHttpUrlOrNull()?.host?.lowercase() ?: return false
    return host == "127.0.0.1" || host == "localhost" || host == "::1"
}

private fun parseContentRange(header: String?): ParsedContentRange? {
    val groups = parallelContentRange.matchEntire(header.orEmpty())?.groupValues ?: return null
    val start = groups[1].toLongOrNull() ?: return null
    val end = groups[2].toLongOrNull() ?: return null
    val total = groups[3].toLongOrNull() ?: return null
    return ParsedContentRange(start, end, total)
}

private fun requireIdentityEncoding(response: Response) {
    val encoding = response.header("Content-Encoding")
    if (response.code in setOf(200, 206) && encoding != null && !encoding.equals("identity", ignoreCase = true)) {
        throw RangeIntegrityException(bi("服务器返回了不支持的下载编码", "The server returned an unsupported download encoding"))
    }
}

private suspend fun readExactChunkBytes(
    input: InputStream,
    expectedLen: Int,
    onChunkBytes: (Int) -> Unit
): ByteArray {
    val out = ByteArrayOutputStream(expectedLen)
    val buffer = ByteArray(64 * 1024)
    var remaining = expectedLen
    while (remaining > 0) {
        coroutineContext.ensureActive()
        val n = input.read(buffer, 0, minOf(buffer.size, remaining))
        if (n < 0) {
            throw IOException(bi("下载分片提前结束", "The download chunk ended early"))
        }
        if (n > 0) {
            out.write(buffer, 0, n)
            remaining -= n
            onChunkBytes(n)
        }
    }
    return out.toByteArray()
}

/**
 * Downloads a file over HTTP/1.1 using up to [workers] concurrent byte-range sockets while
 * writing completed chunks directly into a preallocated [RandomAccessFile] tracked by a `.chunks`
 * bitmap sidecar so pause/resume preserves all completed chunks with near-zero progress loss.
 */
internal suspend fun executeParallelRangeDownload(
    part: File,
    startOffset: Long,
    previous: DownloadCheckpoint,
    fetchRange: suspend (start: Long, endInclusive: Long, validator: String?, read: suspend (Response) -> Any) -> Any,
    saveCheckpoint: (DownloadCheckpoint) -> Unit,
    copyFullStream: suspend (InputStream, OutputStream, Long, Long?) -> Long,
    onFallback200: () -> Unit = {},
    onProgress: (downloadedBytes: Long, totalBytes: Long) -> Unit,
    chunkBytes: Int = PARALLEL_CHUNK_BYTES,
    workers: Int = PARALLEL_WORKERS
): Long {
    require(chunkBytes > 0)
    require(workers > 0)

    val existingMap = loadParallelChunkMap(part, previous)
    if (existingMap != null) {
        val tailLen = existingMap.total - existingMap.prefixBytes
        val chunkCount = if (tailLen <= 0L) 0 else ((tailLen + existingMap.chunkBytes - 1L) / existingMap.chunkBytes).toInt()
        val completedSet = existingMap.completed.toMutableSet()
        val missing = (0 until chunkCount).filter { it !in completedSet }
        if (missing.isEmpty()) {
            deleteParallelChunkMap(part)
            check(part.length() == existingMap.total)
            return existingMap.total
        }

        val liveBytes = AtomicLong(persistedDownloadBytes(part, previous))
        val firstIdx = missing.first()
        val firstStart = existingMap.prefixBytes + firstIdx.toLong() * existingMap.chunkBytes.toLong()
        val firstEnd = minOf(firstStart + existingMap.chunkBytes.toLong() - 1L, existingMap.total - 1L)
        val probe = fetchRange(firstStart, firstEnd, existingMap.validator) { response ->
            requireIdentityEncoding(response)
            when (response.code) {
                200 -> {
                    deleteParallelChunkMap(part)
                    onFallback200()
                    val total = receiveDownload(response, 0L, previous, part, saveCheckpoint, copyFullStream)
                    RangeProbeOutcome.FullStream(total)
                }
                206 -> {
                    val range = parseContentRange(response.header("Content-Range"))
                    val validator = response.downloadValidator()
                    val bodySize = response.body?.contentLength()?.takeIf { it >= 0 }
                    val expectedLen = firstEnd - firstStart + 1L
                    if (range == null || range.start != firstStart || range.end != firstEnd ||
                        range.total != existingMap.total || validator != existingMap.validator ||
                        (bodySize != null && bodySize != expectedLen)
                    ) {
                        throw RangeIntegrityException(bi("下载续传响应与原文件不符", "The resume response does not match the original file"))
                    }
                    val input = response.body?.byteStream()
                        ?: throw IOException(bi("下载响应体为空", "The download response was empty"))
                    val bytes = readExactChunkBytes(input, expectedLen.toInt()) { delta ->
                        onProgress(liveBytes.addAndGet(delta.toLong()), range.total)
                    }
                    RangeProbeOutcome.Partial(range.start, range.end, range.total, validator, bytes)
                }
                else -> throw DsmDownloadHttpException(response.code)
            }
        } as RangeProbeOutcome

        val firstChunk = when (probe) {
            is RangeProbeOutcome.FullStream -> return probe.totalBytes
            is RangeProbeOutcome.Partial -> probe
        }

        var currentMap: ParallelChunkMap = existingMap
        RandomAccessFile(part, "rw").use { raf ->
            withContext(NonCancellable) {
                raf.seek(firstChunk.start)
                raf.write(firstChunk.bytes)
                completedSet.add(firstIdx)
                currentMap = currentMap.copy(completed = completedSet.sorted())
                saveParallelChunkMap(part, currentMap)
            }
            val remaining = missing.drop(1)
            if (remaining.isNotEmpty()) {
                val writeMutex = Mutex()
                coroutineScope {
                    val indexQueue = Channel<Int>(Channel.UNLIMITED)
                    for (idx in remaining) indexQueue.trySend(idx)
                    indexQueue.close()
                    val workerCount = minOf(workers, remaining.size)
                    repeat(workerCount) {
                        launch(Dispatchers.IO) {
                            for (idx in indexQueue) {
                                coroutineContext.ensureActive()
                                val cStart = currentMap.prefixBytes + idx.toLong() * currentMap.chunkBytes.toLong()
                                val cEnd = minOf(cStart + currentMap.chunkBytes.toLong() - 1L, currentMap.total - 1L)
                                val bytes = fetchValidatedChunkWithRetry(
                                    cStart = cStart,
                                    cEnd = cEnd,
                                    expectedTotal = currentMap.total,
                                    validator = currentMap.validator,
                                    liveBytes = liveBytes,
                                    fetchRange = fetchRange,
                                    onProgress = onProgress
                                )
                                writeMutex.withLock {
                                    withContext(NonCancellable) {
                                        raf.seek(cStart)
                                        raf.write(bytes)
                                        completedSet.add(idx)
                                        currentMap = currentMap.copy(completed = completedSet.sorted())
                                        saveParallelChunkMap(part, currentMap)
                                    }
                                }
                            }
                        }
                    }
                }
            }
            raf.fd.sync()
        }
        deleteParallelChunkMap(part)
        check(part.length() == existingMap.total) {
            bi("已接收字节数与文件长度不同", "The download stopped before receiving the full file")
        }
        return existingMap.total
    }

    check(startOffset == 0L || part.length() == startOffset)

    val liveBytes = AtomicLong(startOffset)
    val firstEnd = startOffset + chunkBytes.toLong() - 1L
    val initialValidator = if (startOffset > 0L) previous.validator else null

    val probe = fetchRange(startOffset, firstEnd, initialValidator) { response ->
        requireIdentityEncoding(response)
        when (response.code) {
            200 -> {
                deleteParallelChunkMap(part)
                onFallback200()
                val total = receiveDownload(response, startOffset, previous, part, saveCheckpoint, copyFullStream)
                RangeProbeOutcome.FullStream(total)
            }
            206 -> {
                val range = parseContentRange(response.header("Content-Range"))
                val validator = response.downloadValidator()
                val bodySize = response.body?.contentLength()?.takeIf { it >= 0 }
                if (range == null || range.start != startOffset || range.end < range.start || range.total <= range.end ||
                    validator == null || (startOffset > 0L && (previous.validator == null || previous.validator != validator ||
                        (previous.total != null && previous.total != range.total)))
                ) {
                    throw RangeIntegrityException(bi("下载续传响应与原文件不符", "The resume response does not match the original file"))
                }
                val chunkLenLong = range.end - range.start + 1L
                if (chunkLenLong > chunkBytes.toLong() || (bodySize != null && bodySize != chunkLenLong)) {
                    throw RangeIntegrityException(bi("下载分片长度与预期不符", "The download chunk size did not match expectations"))
                }
                val input = response.body?.byteStream()
                    ?: throw IOException(bi("下载响应体为空", "The download response was empty"))
                val bytes = readExactChunkBytes(input, chunkLenLong.toInt()) { delta ->
                    onProgress(liveBytes.addAndGet(delta.toLong()), range.total)
                }
                RangeProbeOutcome.Partial(range.start, range.end, range.total, validator, bytes)
            }
            else -> throw DsmDownloadHttpException(response.code)
        }
    } as RangeProbeOutcome

    val first = when (probe) {
        is RangeProbeOutcome.FullStream -> return probe.totalBytes
        is RangeProbeOutcome.Partial -> probe
    }

    val nextStart = first.end + 1L
    if (nextStart >= first.total) {
        FileOutputStream(part, startOffset > 0L).use { out ->
            out.write(first.bytes)
            out.flush()
        }
        saveCheckpoint(DownloadCheckpoint(first.validator, first.total))
        deleteParallelChunkMap(part)
        check(part.length() == first.total)
        return first.total
    }

    val tailLen = first.total - nextStart
    val chunkCount = ((tailLen + chunkBytes.toLong() - 1L) / chunkBytes.toLong()).toInt()
    RandomAccessFile(part, "rw").use { raf ->
        val completedSet = mutableSetOf<Int>()
        var currentMap = ParallelChunkMap(first.validator, first.total, chunkBytes, nextStart, emptyList())
        withContext(NonCancellable) {
            raf.setLength(first.total)
            raf.seek(startOffset)
            raf.write(first.bytes)
            saveCheckpoint(DownloadCheckpoint(first.validator, first.total))
            saveParallelChunkMap(part, currentMap)
        }
        val writeMutex = Mutex()
        coroutineScope {
            val indexQueue = Channel<Int>(Channel.UNLIMITED)
            for (idx in 0 until chunkCount) indexQueue.trySend(idx)
            indexQueue.close()
            val workerCount = minOf(workers, chunkCount)
            repeat(workerCount) {
                launch(Dispatchers.IO) {
                    for (idx in indexQueue) {
                        coroutineContext.ensureActive()
                        val cStart = nextStart + idx.toLong() * chunkBytes.toLong()
                        val cEnd = minOf(cStart + chunkBytes.toLong() - 1L, first.total - 1L)
                        val bytes = fetchValidatedChunkWithRetry(
                            cStart = cStart,
                            cEnd = cEnd,
                            expectedTotal = first.total,
                            validator = first.validator,
                            liveBytes = liveBytes,
                            fetchRange = fetchRange,
                            onProgress = onProgress
                        )
                        writeMutex.withLock {
                            withContext(NonCancellable) {
                                raf.seek(cStart)
                                raf.write(bytes)
                                completedSet.add(idx)
                                currentMap = currentMap.copy(completed = completedSet.sorted())
                                saveParallelChunkMap(part, currentMap)
                            }
                        }
                    }
                }
            }
        }
        raf.fd.sync()
    }

    deleteParallelChunkMap(part)
    check(part.length() == first.total) {
        bi("已接收字节数与文件长度不同", "The download stopped before receiving the full file")
    }
    return first.total
}

private suspend fun fetchValidatedChunkWithRetry(
    cStart: Long,
    cEnd: Long,
    expectedTotal: Long,
    validator: String,
    liveBytes: AtomicLong,
    fetchRange: suspend (start: Long, endInclusive: Long, validator: String?, read: suspend (Response) -> Any) -> Any,
    onProgress: (downloadedBytes: Long, totalBytes: Long) -> Unit
): ByteArray {
    val expectedLen = (cEnd - cStart + 1L).toInt()
    var lastError: IOException? = null
    for (attempt in 0..1) {
        coroutineContext.ensureActive()
        var attemptBytes = 0L
        try {
            return fetchRange(cStart, cEnd, validator) { response ->
                requireIdentityEncoding(response)
                if (response.code != 206) {
                    if (response.code == 200) {
                        throw RangeIntegrityException(bi("下载续传响应与原文件不符", "The resume response does not match the original file"))
                    }
                    throw DsmDownloadHttpException(response.code)
                }
                val range = parseContentRange(response.header("Content-Range"))
                val actualValidator = response.downloadValidator()
                val bodySize = response.body?.contentLength()?.takeIf { it >= 0 }
                if (range == null || range.start != cStart || range.end != cEnd || range.total != expectedTotal ||
                    actualValidator != validator || (bodySize != null && bodySize != expectedLen.toLong())
                ) {
                    throw RangeIntegrityException(bi("下载续传响应与原文件不符", "The resume response does not match the original file"))
                }
                val input = response.body?.byteStream()
                    ?: throw IOException(bi("下载响应体为空", "The download response was empty"))
                readExactChunkBytes(input, expectedLen) { delta ->
                    attemptBytes += delta.toLong()
                    onProgress(liveBytes.addAndGet(delta.toLong()), expectedTotal)
                }
            } as ByteArray
        } catch (e: RangeIntegrityException) {
            if (attemptBytes > 0L) liveBytes.addAndGet(-attemptBytes)
            throw e
        } catch (e: DsmDownloadHttpException) {
            if (attemptBytes > 0L) liveBytes.addAndGet(-attemptBytes)
            throw e
        } catch (e: IOException) {
            if (attemptBytes > 0L) liveBytes.addAndGet(-attemptBytes)
            lastError = e
            if (attempt == 1) throw e
        }
    }
    throw lastError ?: IOException(bi("下载分片失败", "Failed to download file chunk"))
}
