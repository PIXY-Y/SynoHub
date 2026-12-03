package com.synohub.feature.files

import com.synohub.core.dsm.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.serialization.json.*
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class FileStationSearchTest {
    private data class Entry(val path: String, val dir: Boolean = false) {
        fun json() = buildJsonObject {
            put("path", path); put("name", path.substringAfterLast('/')); put("isdir", dir)
        }
    }

    private class Fake(
        val shares: List<String> = emptyList(),
        val dirs: Map<String, List<Entry>> = emptyMap(),
        val denied: Map<String, Int> = emptyMap(),
        val onList: (String) -> Unit = {}
    ) {
        val calls = CopyOnWriteArrayList<Map<String, String>>()
        fun listed() = calls.filter { it["method"] == "list" }.map { it.getValue("folder_path") }
        val repo: FileStationRepository

        init {
            val origin = { "https://search.invalid" }
            val profile = ServerProfile(lanHost="search.invalid", username="test")
            val store = object : ProfileRepository {
                override val profileFlow = MutableStateFlow<ServerProfile?>(profile)
                override fun load() = profile
                override fun save(profile: ServerProfile) = Unit
                override fun clear() = Unit
            }
            // No Search API is advertised: use only the same listings the signed-in user sees.
            val api = DsmApiRegistry().apply { loadFromJson("""{"success":true,"data":{
                "SYNO.API.Auth":{"path":"entry.cgi","minVersion":1,"maxVersion":7},
                "SYNO.FileStation.List":{"path":"entry.cgi","minVersion":1,"maxVersion":2}
            }}""") }
            val http = OkHttpClient.Builder().addInterceptor { chain ->
                val r = chain.request()
                check(r.url.host == "search.invalid")
                val b = r.body as? FormBody
                val params = r.url.queryParameterNames.associateWith { r.url.queryParameter(it).orEmpty() } +
                    (if (b == null) emptyMap() else (0 until b.size).associate { b.name(it) to b.value(it) })
                val method = params.getValue("method")
                if (method != "login") calls += params
                val p = params["folder_path"]
                fun page(key: String, all: List<Entry>) = buildJsonObject {
                    val offset = params["offset"]?.toInt() ?: 0
                    val limit = params["limit"]?.toInt() ?: all.size
                    put("total", all.size); put("offset", offset)
                    put(key, JsonArray(all.drop(offset).take(limit).map { it.json() }))
                }
                val data = when (params["api"] to method) {
                    "SYNO.API.Auth" to "login" -> buildJsonObject { put("sid", "synthetic-session") }
                    "SYNO.FileStation.List" to "list_share" -> page("shares", shares.map { Entry(it, true) })
                    "SYNO.FileStation.List" to "list" -> {
                        checkNotNull(p); check(params["limit"] == "200")
                        onList(p)
                        if (p in denied) null else page("files", dirs.getValue(p))
                    }
                    else -> error("Unexpected call: ${params["api"]}/$method")
                }
                val result = buildJsonObject {
                    put("success", data != null)
                    if (data != null) put("data", data) else put("error", buildJsonObject { put("code", denied.getValue(checkNotNull(p))) })
                }
                Response.Builder().request(r).code(200).message("OK").protocol(Protocol.HTTP_1_1)
                    .body(result.toString().toResponseBody("application/json".toMediaType())).build()
            }.build()
            repo = FileStationRepository(DsmClient(api, DsmSessionManager(store,api,origin,{http}), origin,{http}))
        }
    }

    @Test fun rootSearchUsesAllDirectoryPagesAndMatchesMixedCaseExtensionsByName() = runBlocking {
        val nested = "/home/子目录"
        val top = (0 until 432).map {
            Entry(if (it == 201) "/home/旅行.JpEg" else "/home/other-$it.tmp")
        } + Entry(nested,true)
        val f = Fake(shares=listOf("/home","/家庭 \"照片\""), dirs=mapOf(
            "/home" to top, nested to listOf(Entry("$nested/天空.jpeg")), "/家庭 \"照片\"" to emptyList()))
        val hits = f.repo.search("", " .jpeg ").map { it.path }
        assertEquals(setOf("/home/旅行.JpEg", "$nested/天空.jpeg"), hits.toSet())
        assertEquals(hits.size, hits.distinct().size)
        assertEquals(listOf(0, 200, 400), f.calls.filter { it["folder_path"] == "/home" }.map { it.getValue("offset").toInt() })
        assertTrue(f.listed().containsAll(listOf("/家庭 \"照片\"", nested)))
    }

    @Test fun matchesShareAndFolderNamesButNotEveryDescendantOfAMatchingPath() = runBlocking {
        val share = "/家庭照片"; val folder = "$share/旧照片整理"
        val file = "$folder/我的照片.jpg"
        val f = Fake(shares=listOf(share), dirs=mapOf(share to listOf(Entry(folder,true)),
            folder to listOf(Entry(file), Entry("$folder/不匹配.txt"))))
        assertEquals(setOf(share, folder, file), f.repo.search("", "照片").map { it.path }.toSet())
    }

    @Test fun inaccessibleSubtreeSkippedButItsVisibleSiblingsRemainSearchable() = runBlocking {
        val root = "/my share"; val ok = "$root/ok"; val locked = "$root/locked"; val file = "$ok/file.txt"
        val f = Fake(dirs=mapOf(root to listOf(Entry(locked,true),Entry(ok,true)), ok to listOf(Entry(file))),
            denied=mapOf(locked to 407))
        var skipped = 0
        val found = f.repo.search(root, "file") { _, _, n -> skipped = maxOf(n, skipped) }
        assertEquals(listOf(file), found.map { it.path }); assertEquals(1, skipped)
        assertEquals(setOf(root,locked,ok), f.listed().toSet())
        assertFalse(f.calls.any { it["method"] == "list_share" })
    }

    @Test fun privateRecycleDirectoriesAreNeitherReturnedNorTraversed() = runBlocking {
        val root = "/SynoHub"
        val hidden = listOf("$root/.synohub-0123456789abcdef0123456789abcdef", "$root/#recycle", "$root/回收站")
        val file = "$root/回收站说明.txt"
        val f = Fake(dirs=mapOf(root to hidden.map { Entry(it,true) } + Entry(file)))
        assertEquals(listOf(file), f.repo.search(root, "回收站").map { it.path })
        assertEquals(listOf(root), f.listed())
    }

    @Test fun allRootsDeniedReportsFailureRatherThanNoMatches() = runBlocking {
        val f = Fake(shares=listOf("/A","/B"), denied=mapOf("/A" to 407, "/B" to 105))
        val failure = runCatching { f.repo.search("", "x") }.exceptionOrNull()
        assertTrue(failure is DsmException && failure.code in setOf(105,407))
        assertEquals(setOf("/A","/B"), f.listed().toSet())
    }

    @Test fun noVisibleSharesAndEmptyQueryDoNotEnumerateFolders() = runBlocking {
        val f = Fake()
        assertTrue(f.repo.search("","  ").isEmpty()); assertTrue(f.calls.isEmpty())
        assertTrue(f.repo.search("","x").isEmpty())
        assertEquals(listOf("list_share"), f.calls.map { it["method"] })
    }

    @Test fun cancelWhileParentIsBeingReadNeverRequestsAChild() = runBlocking {
        val started = CountDownLatch(1); val release = CountDownLatch(1)
        val f = Fake(dirs=mapOf("/home" to listOf(Entry("/home/sub",true))), onList={ p ->
            if (p=="/home") { started.countDown(); check(release.await(5,TimeUnit.SECONDS)) }
        })
        val job = launch(Dispatchers.IO) { f.repo.search("/home","file") }
        try { assertTrue(started.await(5,TimeUnit.SECONDS)); job.cancel() } finally { release.countDown() }
        job.join()
        assertTrue(job.isCancelled); assertEquals(listOf("/home"), f.listed())
    }
}
