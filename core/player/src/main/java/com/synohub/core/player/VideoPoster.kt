package com.synohub.core.player

import android.graphics.Bitmap
import android.media.MediaDataSource
import android.media.MediaMetadataRetriever
import android.os.Build
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.job
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Request
import java.io.IOException
import java.util.concurrent.TimeUnit

private const val BLOCK_BYTES = 64 * 1024
private const val POSTER_BUDGET = 2 * 1024 * 1024
private val posterSlots = Semaphore(2)

/** Extract one preview only when the caller already has permission to read the original. */
suspend fun loadVideoPoster(calls: Call.Factory, url: String, sizeBytes: Long): Bitmap? {
    if (sizeBytes <= 0L) return null
    return posterSlots.withPermit {
        withContext(Dispatchers.IO) {
            val source = PosterRanges(calls, url, sizeBytes, currentCoroutineContext().job)
            val media = MediaMetadataRetriever()
            try {
                media.setDataSource(source)
                val w = media.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: return@withContext null
                val h = media.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: return@withContext null
                if (w <= 0 || h <= 0) return@withContext null
                val scale = minOf(1.0, 384.0 / maxOf(w, h))
                val outW = maxOf(1, (scale * w).toInt())
                val outH = maxOf(1, (scale * h).toInt())
                if (Build.VERSION.SDK_INT >= 27) {
                    media.getScaledFrameAtTime(1_000_000L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, outW, outH)
                } else {
                    val frame = media.getFrameAtTime(1_000_000L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                        ?: return@withContext null
                    Bitmap.createScaledBitmap(frame, outW, outH, true).also { if (it !== frame) frame.recycle() }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: RuntimeException) {
                null // The device may not recognize this container or have a decoder for this codec.
            } catch (_: IOException) {
                null
            } finally {
                try { media.release() } finally { source.close() }
            }
        }
    }
}

private class PosterRanges(
    private val calls: Call.Factory, url: String, private val length: Long, private val job: Job
) : MediaDataSource() {
    private val request = Request.Builder().url(url).header("Accept-Encoding", "identity").build()
    private val chunks = HashMap<Long, ByteArray>()
    private var budget = POSTER_BUDGET
    private var stopped = false

    override fun getSize(): Long = length

    @Synchronized override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int): Int {
        if (size == 0) return 0
        if (position !in 0 until length || stopped || !job.isActive) return -1
        val start = position / BLOCK_BYTES * BLOCK_BYTES
        val chunk = chunks[start] ?: run {
            val count = minOf(BLOCK_BYTES.toLong(), length - start).toInt()
            if (count > budget) { stopped = true; return -1 }
            budget -= count
            val end = start + count - 1
            val call = calls.newCall(request.newBuilder().header("Range", "bytes=$start-$end").build())
            call.timeout().timeout(8, TimeUnit.SECONDS)
            try {
                call.execute().use { response ->
                    if (response.code != 206 || response.header("Content-Range") != "bytes $start-$end/$length") {
                        // Do not consume a full-size 200 body if the NAS ignores Range.
                        call.cancel()
                        stopped = true
                        return -1
                    }
                    val body = response.body ?: throw IOException("Missing range body")
                    body.source().readByteArray(count.toLong()).also { chunks[start] = it }
                }
            } catch (_: IOException) {
                stopped = true
                return -1
            }
        }
        val index = (position - start).toInt()
        val count = minOf(size, chunk.size - index)
        chunk.copyInto(buffer, offset, index, index + count)
        return count
    }

    @Synchronized override fun close() { stopped = true; chunks.clear() }
}
