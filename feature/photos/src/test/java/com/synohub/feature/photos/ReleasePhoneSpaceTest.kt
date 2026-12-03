package com.synohub.feature.photos

import com.synohub.core.dsm.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.MockResponse
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException

class ReleasePhoneSpaceTest {
    private val root = "/home/Photos/Backup"
    private val media = BackupMedia("one.jpg", "Camera", "image/jpeg", "synthetic-local-1") { "one".byteInputStream() }
    private val hash = media.open().use { hashMedia(it) }
    private val path = "$root/2026/12/Camera/one-x.jpg"

    @Test fun scanRequiresLedgerForThisScopeAndMatchingRemoteBytesNotJustSameNameOrLength() = runBlocking {
        assertNull(verifiedCopy(media, hash, root, null) { error("unrecorded file: do not even contact NAS") })
        assertEquals(path, verifiedCopy(media, hash, root, path) { hash }?.nas)
        try { verifiedCopy(media, hash, root, path) { hashMedia("two".byteInputStream()) }; fail("different contents") }
        catch (_: IOException) { }
        for (bad in listOf("/photo/one.jpg", "$root/../one.jpg")) {
            try { verifiedCopy(media, hash, root, bad) { error("out-of-scope remote read") }; fail("foreign path") }
            catch (_: IOException) { }
        }
    }

    @Test fun noSelectionNoDeletion_andVerifyRemoteThenLocalImmediatelyBeforeEachDelete() = runBlocking {
        val item = PhoneCopy(media.uri, "Camera/one.jpg", path, hash)
        val calls = mutableListOf<String>()
        suspend fun remove(items: List<PhoneCopy>) = removeVerifiedCopies(items, { calls.add("record"); path },
            { calls.add("read NAS"); hash }, { calls.add("read device"); hash }, { calls.add("grant") },
            { calls.add("delete $it"); true })
        assertEquals(0 to emptyList<String>(), remove(emptyList()))
        assertTrue(calls.isEmpty())
        assertEquals(1 to emptyList<String>(), remove(listOf(item, item)))
        assertEquals(listOf("grant","record","read NAS","read device","grant","delete ${media.uri}"), calls)
    }

    @Test fun staleRecordChangedBytesRevokedGrantAndDeleteFailureAreNotReportedAsCleaned() = runBlocking {
        val item = PhoneCopy(media.uri, "Camera/one.jpg", path, hash)
        for (problem in listOf("record", "NAS", "local", "permission", "delete")) {
            val altered = hashMedia("two".byteInputStream())
            var gates = 0; var calls = 0
            val (count, errors) = removeVerifiedCopies(listOf(item), { if (problem == "record") null else path },
                { if (problem == "NAS") altered else hash }, { if (problem == "local") altered else hash },
                { if (++gates == 2 && problem == "permission") throw SecurityException("revoked") },
                { calls++; false })
            assertEquals(problem, 0, count); assertEquals(problem, 1, errors.size)
            assertEquals(problem, if (problem == "delete") 1 else 0, calls)
        }
    }

    @Test fun checkingExactNasFileUsesOnlyGetAndRejectsLoginPagesApiErrorsAndPartialResponses() = runBlocking {
        MockWebServer().use { server ->
            val store = object : ProfileRepository {
                override val profileFlow = MutableStateFlow<ServerProfile?>(ServerProfile())
                override fun load() = profileFlow.value
                override fun save(profile: ServerProfile) { profileFlow.value = profile }
                override fun clear() { profileFlow.value = null }
            }
            val registry = DsmApiRegistry().apply { loadFromJson("""{"success":true,"data":{
                "SYNO.FileStation.Download":{"path":"entry.cgi","minVersion":1,"maxVersion":2}
            }}""") }
            val endpoint = { server.url("/").toString().trimEnd('/') }
            val http = OkHttpClient()
            val client = DsmClient(registry, DsmSessionManager(store,registry,endpoint,{http}),endpoint,{http})
            for ((type, code) in listOf("image/jpeg" to 200, "application/json" to 200, "text/html" to 200, "image/jpeg" to 206)) {
                server.enqueue(MockResponse().setHeader("Content-Type",type).setResponseCode(code).setBody("one"))
                if (type=="image/jpeg" && code==200) assertEquals(hash,cleanupNasHash(client,path) {})
                else try { cleanupNasHash(client,path) {}; fail("not a complete original") } catch (_: IOException) { }
                val req=server.takeRequest()
                assertEquals("GET",req.method)
                assertEquals("[\"$path\"]",req.requestUrl!!.queryParameter("path"))
            }
        }
    }
}
