package com.synohub.core.dsm

import java.io.File
import java.io.IOException
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import okio.Buffer
import org.junit.Assert.*
import org.junit.Test

class DownloadCheckpointTest {
    @Test fun resumeUsesConfirmedOffsetAndYieldsTheOriginalFile() = runBlocking {
        MockWebServer().use { server ->
            val blob = ByteArray(300_000) { ((it * 29 + it / 257) and 255).toByte() }
            server.enqueue(MockResponse().setHeader("ETag", "\"demo-v1\"")
                .setBody(Buffer().write(blob)).setSocketPolicy(SocketPolicy.DISCONNECT_DURING_RESPONSE_BODY))
            val part = File.createTempFile("synohub-", ".part")
            try {
                val http = OkHttpClient()
                fun request() = Request.Builder().url(server.url("/webapi/entry.cgi"))
                var checkpoint = DownloadCheckpoint()
                fun persist(c: DownloadCheckpoint) { checkpoint = c }
                val first = runCatching {
                    http.newCall(request().build()).execute().use { resp ->
                        receiveDownload(resp, 0L, checkpoint, part, ::persist) { i, o, at, total ->
                            copyTransferBytes(i, o, at, total) {}
                        }
                    }
                }
                assertTrue(first.exceptionOrNull() is IOException)
                val offset = resumableOffset(checkpoint, part.length())
                assertTrue(offset in 1 until blob.size.toLong())
                server.enqueue(MockResponse().setResponseCode(206).setHeader("ETag", "\"demo-v1\"")
                    .setHeader("Content-Range", "bytes $offset-${blob.lastIndex}/${blob.size}")
                    .setBody(Buffer().write(blob.copyOfRange(offset.toInt(), blob.size))))
                val done = http.newCall(request().header("Range", "bytes=$offset-")
                    .header("If-Range", checkpoint.validator!!).build()).execute().use { resp ->
                    receiveDownload(resp, offset, checkpoint, part, ::persist) { i, o, at, total ->
                        copyTransferBytes(i, o, at, total) {}
                    }
                }
                assertEquals(blob.size.toLong(), done)
                assertArrayEquals(blob, part.readBytes())
                server.takeRequest()
                val resumed = server.takeRequest()
                assertEquals("bytes=$offset-", resumed.getHeader("Range"))
                assertEquals("\"demo-v1\"", resumed.getHeader("If-Range"))
            } finally { part.delete() }
        }
        Unit
    }

    @Test fun fullResponseAfterRangeReplacesInsteadOfAppending() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setHeader("ETag", "\"new\"").setBody("new data"))
            val f = File.createTempFile("synohub-", ".part").apply { writeText("OLD") }
            try {
                OkHttpClient().newCall(Request.Builder().url(server.url("/")).build()).execute().use {
                    val size = receiveDownload(it, 3, DownloadCheckpoint("\"old\"", 10), f, {}) { i,o,at,total ->
                        copyTransferBytes(i,o,at,total){}
                    }
                    assertEquals(8L, size)
                    assertEquals("new data", f.readText())
                }
            } finally { f.delete() }
        }
        Unit
    }

    @Test fun rejectsWrongOffsetMissingValidatorAndChangedEntityBeforeWriting() {
        val request = Request.Builder().url("https://fixture.invalid/webapi/entry.cgi").build()
        for ((range, validator) in listOf("bytes 1-7/8" to "\"v1\"", "bytes 3-7/8" to "\"v2\"", "bytes 3-7/8" to null)) {
            val partial = okhttp3.Response.Builder().request(request).message("Partial").protocol(okhttp3.Protocol.HTTP_1_1)
                .code(206).header("Content-Range", range).apply { if (validator != null) header("ETag", validator) }.build()
            assertThrows(IOException::class.java) { checkpointForResponse(partial, 3, DownloadCheckpoint("\"v1\"", 8)) }
        }
        assertEquals(0L, resumableOffset(DownloadCheckpoint(total = 8), 3))
        assertEquals(0L, resumableOffset(DownloadCheckpoint("\"v1\"", 8), 8))
    }

    @Test fun persistsOnlyWhitelistedApiArgumentsNotTheNasUrlOrSession() {
        val url = "https://demo.invalid:5001/webapi/entry.cgi?api=SYNO.FileStation.Download&version=2&method=download&path=/home/Demo.bin&mode=download&_sid=private&SynoToken=other"
        val source = DownloadSource.fromUrl(url, "https://demo.invalid:5001")!!
        assertEquals(mapOf("path" to "/home/Demo.bin", "mode" to "download"), source.params)
        assertNull(DownloadSource.fromUrl(url, "https://other.invalid:5001"))
        assertNull(DownloadSource.fromUrl(url.replace("FileStation.Download","FileStation.Delete"), "https://demo.invalid:5001"))
    }

    @Test fun copyTransferBytesStopsImmediatelyAtExpectedTotalWithoutWaitingForEof() = runBlocking {
        val payload = "hello-nas".toByteArray()
        val nonTerminatingStream = object : java.io.InputStream() {
            private var pos = 0
            override fun read(): Int = if (pos < payload.size) payload[pos++].toInt() and 0xFF else error("Must not block/read past expected total")
            override fun read(b: ByteArray, off: Int, len: Int): Int {
                if (pos >= payload.size) error("Must not block/read past expected total")
                val n = minOf(len, payload.size - pos)
                System.arraycopy(payload, pos, b, off, n)
                pos += n
                return n
            }
        }
        val out = java.io.ByteArrayOutputStream()
        val copied = copyTransferBytes(nonTerminatingStream, out, 0L, payload.size.toLong()) {}
        assertEquals(payload.size.toLong(), copied)
        assertArrayEquals(payload, out.toByteArray())
    }
}

