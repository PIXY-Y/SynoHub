package com.synohub.core.dsm

import java.io.File
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.runBlocking
import okhttp3.ConnectionPool
import okhttp3.Dispatcher
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.mockwebserver.Dispatcher as MockDispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okio.Buffer
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ParallelRangeDownloaderTest {

    private fun parallelTestHttpClient(): OkHttpClient = OkHttpClient.Builder()
        .protocols(listOf(Protocol.HTTP_1_1))
        .connectionPool(ConnectionPool(8, 5, TimeUnit.MINUTES))
        .dispatcher(Dispatcher().apply {
            maxRequests = 32
            maxRequestsPerHost = 16
        })
        .build()

    @Test
    fun `downloads multi-megabyte file concurrently over HTTP 1_1 and commits in order`() = runBlocking {
        val blob = ByteArray(5 * 1024 * 1024 + 137) { ((it * 31 + it / 251) and 255).toByte() }
        val inFlight = AtomicInteger(0)
        val maxInFlight = AtomicInteger(0)
        val rangeReq = Regex("""bytes=(\d+)-(\d+)""")

        MockWebServer().use { server ->
            server.dispatcher = object : MockDispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    val m = rangeReq.matchEntire(request.getHeader("Range").orEmpty())
                        ?: return MockResponse().setResponseCode(400)
                    val start = m.groupValues[1].toInt()
                    val end = minOf(m.groupValues[2].toInt(), blob.lastIndex)
                    val cur = inFlight.incrementAndGet()
                    maxInFlight.updateAndGet { maxOf(it, cur) }
                    return try {
                        Thread.sleep(40)
                        MockResponse()
                            .setResponseCode(206)
                            .setHeader("ETag", "\"blob-v1\"")
                            .setHeader("Content-Range", "bytes $start-$end/${blob.size}")
                            .setBody(Buffer().write(blob, start, end - start + 1))
                    } finally {
                        inFlight.decrementAndGet()
                    }
                }
            }

            val client = parallelTestHttpClient()
            val part = File.createTempFile("synohub-par-", ".part")
            var savedCheckpoint = DownloadCheckpoint()
            var lastReported = 0L
            try {
                val total = executeParallelRangeDownload(
                    part = part,
                    startOffset = 0L,
                    previous = DownloadCheckpoint(),
                    fetchRange = { rStart, rEnd, validator, read ->
                        val req = Request.Builder()
                            .url(server.url("/webapi/entry.cgi"))
                            .header("Accept-Encoding", "identity")
                            .header("Range", "bytes=$rStart-$rEnd")
                            .apply { if (validator != null) header("If-Range", validator) }
                            .build()
                        client.newCall(req).execute().use { resp -> read(resp) }
                    },
                    saveCheckpoint = { savedCheckpoint = it },
                    copyFullStream = { i, o, at, t -> copyTransferBytes(i, o, at, t) {} },
                    onProgress = { downloaded, _ -> lastReported = maxOf(lastReported, downloaded) }
                )

                assertEquals(blob.size.toLong(), total)
                assertEquals(DownloadCheckpoint("\"blob-v1\"", blob.size.toLong()), savedCheckpoint)
                assertEquals(blob.size.toLong(), lastReported)
                assertArrayEquals(blob, part.readBytes())
                assertTrue("Expected concurrent chunk downloads, maxInFlight=${maxInFlight.get()}", maxInFlight.get() >= 2)
            } finally {
                part.delete()
                client.dispatcher.executorService.shutdown()
                client.connectionPool.evictAll()
            }
        }
        Unit
    }

    @Test
    fun `resumes from non-zero prefix and appends remaining chunks cleanly`() = runBlocking {
        val blob = ByteArray(4 * 1024 * 1024 + 777) { ((it * 17 + 9) and 255).toByte() }
        val resumeOffset = 1_500_000
        val rangeReq = Regex("""bytes=(\d+)-(\d+)""")

        MockWebServer().use { server ->
            server.dispatcher = object : MockDispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    assertEquals("\"resume-v1\"", request.getHeader("If-Range"))
                    val m = rangeReq.matchEntire(request.getHeader("Range").orEmpty())
                        ?: return MockResponse().setResponseCode(400)
                    val start = m.groupValues[1].toInt()
                    val end = minOf(m.groupValues[2].toInt(), blob.lastIndex)
                    return MockResponse()
                        .setResponseCode(206)
                        .setHeader("ETag", "\"resume-v1\"")
                        .setHeader("Content-Range", "bytes $start-$end/${blob.size}")
                        .setBody(Buffer().write(blob, start, end - start + 1))
                }
            }

            val client = parallelTestHttpClient()
            val part = File.createTempFile("synohub-par-resume-", ".part").apply {
                writeBytes(blob.copyOfRange(0, resumeOffset))
            }
            var savedCheckpoint = DownloadCheckpoint("\"resume-v1\"", blob.size.toLong())
            try {
                val total = executeParallelRangeDownload(
                    part = part,
                    startOffset = resumeOffset.toLong(),
                    previous = savedCheckpoint,
                    fetchRange = { rStart, rEnd, validator, read ->
                        val req = Request.Builder()
                            .url(server.url("/webapi/entry.cgi"))
                            .header("Accept-Encoding", "identity")
                            .header("Range", "bytes=$rStart-$rEnd")
                            .apply { if (validator != null) header("If-Range", validator) }
                            .build()
                        client.newCall(req).execute().use { resp -> read(resp) }
                    },
                    saveCheckpoint = { savedCheckpoint = it },
                    copyFullStream = { i, o, at, t -> copyTransferBytes(i, o, at, t) {} },
                    onProgress = { _, _ -> }
                )

                assertEquals(blob.size.toLong(), total)
                assertArrayEquals(blob, part.readBytes())
            } finally {
                part.delete()
                client.dispatcher.executorService.shutdown()
                client.connectionPool.evictAll()
            }
        }
        Unit
    }

    @Test
    fun `falls back to full stream when server returns 200 instead of 206`() = runBlocking {
        val blob = ByteArray(1_500_000) { ((it * 13) and 255).toByte() }
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setResponseCode(200).setHeader("ETag", "\"full-v1\"").setBody(Buffer().write(blob)))
            val client = parallelTestHttpClient()
            val part = File.createTempFile("synohub-par-200-", ".part")
            var fallbackNotified = false
            try {
                val total = executeParallelRangeDownload(
                    part = part,
                    startOffset = 0L,
                    previous = DownloadCheckpoint(),
                    fetchRange = { rStart, rEnd, validator, read ->
                        val req = Request.Builder()
                            .url(server.url("/webapi/entry.cgi"))
                            .header("Range", "bytes=$rStart-$rEnd")
                            .apply { if (validator != null) header("If-Range", validator) }
                            .build()
                        client.newCall(req).execute().use { resp -> read(resp) }
                    },
                    saveCheckpoint = {},
                    copyFullStream = { i, o, at, t -> copyTransferBytes(i, o, at, t) {} },
                    onFallback200 = { fallbackNotified = true },
                    onProgress = { _, _ -> }
                )

                assertTrue(fallbackNotified)
                assertEquals(blob.size.toLong(), total)
                assertEquals(1, server.requestCount)
                assertArrayEquals(blob, part.readBytes())
            } finally {
                part.delete()
                client.dispatcher.executorService.shutdown()
                client.connectionPool.evictAll()
            }
        }
        Unit
    }

    @Test
    fun `persists out-of-order chunks to RandomAccessFile bitmap on pause and resumes without losing progress`() = runBlocking {
        val blob = ByteArray(5 * 1024 * 1024 + 555) { ((it * 23 + 11) and 255).toByte() }
        val rangeReq = Regex("""bytes=(\d+)-(\d+)""")
        val requestedOffsets = java.util.concurrent.CopyOnWriteArrayList<Int>()
        val otherChunksDispatched = java.util.concurrent.CountDownLatch(4)
        var failChunk2 = true

        MockWebServer().use { server ->
            server.dispatcher = object : MockDispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    val m = rangeReq.matchEntire(request.getHeader("Range").orEmpty())
                        ?: return MockResponse().setResponseCode(400)
                    val start = m.groupValues[1].toInt()
                    val end = minOf(m.groupValues[2].toInt(), blob.lastIndex)
                    requestedOffsets.add(start)
                    if (failChunk2 && start == 2 * 1024 * 1024) {
                        otherChunksDispatched.await(3, TimeUnit.SECONDS)
                        Thread.sleep(100)
                        return MockResponse().setResponseCode(503)
                    }
                    if (start > 0 && start != 2 * 1024 * 1024) {
                        otherChunksDispatched.countDown()
                    }
                    return MockResponse()
                        .setResponseCode(206)
                        .setHeader("ETag", "\"bitmap-v1\"")
                        .setHeader("Content-Range", "bytes $start-$end/${blob.size}")
                        .setBody(Buffer().write(blob, start, end - start + 1))
                }
            }

            val client = parallelTestHttpClient()
            val part = File.createTempFile("synohub-par-bmp-", ".part")
            var savedCheckpoint = DownloadCheckpoint()
            try {
                val firstErr = runCatching {
                    executeParallelRangeDownload(
                        part = part,
                        startOffset = 0L,
                        previous = savedCheckpoint,
                        fetchRange = { rStart, rEnd, validator, read ->
                            val req = Request.Builder()
                                .url(server.url("/webapi/entry.cgi"))
                                .header("Accept-Encoding", "identity")
                                .header("Range", "bytes=$rStart-$rEnd")
                                .apply { if (validator != null) header("If-Range", validator) }
                                .build()
                            client.newCall(req).execute().use { resp -> read(resp) }
                        },
                        saveCheckpoint = { savedCheckpoint = it },
                        copyFullStream = { i, o, at, t -> copyTransferBytes(i, o, at, t) {} },
                        onProgress = { _, _ -> }
                    )
                }.exceptionOrNull()
                assertTrue(firstErr is DsmDownloadHttpException)
                assertTrue(parallelChunkMapFile(part).isFile)
                val persisted = persistedDownloadBytes(part, savedCheckpoint)
                assertEquals(blob.size.toLong() - 1024L * 1024L, persisted)

                failChunk2 = false
                requestedOffsets.clear()
                val total = executeParallelRangeDownload(
                    part = part,
                    startOffset = persisted,
                    previous = savedCheckpoint,
                    fetchRange = { rStart, rEnd, validator, read ->
                        val req = Request.Builder()
                            .url(server.url("/webapi/entry.cgi"))
                            .header("Accept-Encoding", "identity")
                            .header("Range", "bytes=$rStart-$rEnd")
                            .apply { if (validator != null) header("If-Range", validator) }
                            .build()
                        client.newCall(req).execute().use { resp -> read(resp) }
                    },
                    saveCheckpoint = { savedCheckpoint = it },
                    copyFullStream = { i, o, at, t -> copyTransferBytes(i, o, at, t) {} },
                    onProgress = { _, _ -> }
                )
                assertEquals(blob.size.toLong(), total)
                assertFalse(parallelChunkMapFile(part).exists())
                assertEquals(listOf(2 * 1024 * 1024), requestedOffsets)
                assertArrayEquals(blob, part.readBytes())
            } finally {
                deleteParallelChunkMap(part)
                part.delete()
                client.dispatcher.executorService.shutdown()
                client.connectionPool.evictAll()
            }
        }
        Unit
    }

    @Test
    fun `detects loopback tunnel urls accurately`() {
        assertTrue(isLoopbackTunnelUrl("http://127.0.0.1:15000"))
        assertTrue(isLoopbackTunnelUrl("https://127.0.0.1:15001"))
        assertTrue(isLoopbackTunnelUrl("http://localhost:15000"))
        assertTrue(isLoopbackTunnelUrl("https://[::1]:15001"))
        assertFalse(isLoopbackTunnelUrl("http://192.168.1.3:5000"))
        assertFalse(isLoopbackTunnelUrl("https://192.168.124.20:5001"))
        assertFalse(isLoopbackTunnelUrl(""))
    }
}
