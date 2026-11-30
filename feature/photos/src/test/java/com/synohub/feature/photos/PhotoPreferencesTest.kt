package com.synohub.feature.photos

import com.synohub.core.dsm.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.Assert.*
import org.junit.Test
import java.net.URLDecoder
import java.util.concurrent.CopyOnWriteArrayList

class PhotoPreferencesTest {
    private class Fixture(var admin: Boolean) : java.io.Closeable {
        val writes = CopyOnWriteArrayList<Map<String,String>>()
        val server = MockWebServer()
        val repo: PhotosRepository
        init {
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    val query = request.requestUrl!!
                    val params = if (request.method == "POST") request.body.readUtf8().split("&").associate {
                        it.substringBefore("=") to URLDecoder.decode(it.substringAfter("="),"UTF-8")
                    } else query.queryParameterNames.associateWith { query.queryParameter(it).orEmpty() }
                    val data = when {
                        params["api"] == "SYNO.API.Auth" -> """{"sid":"fixture"}"""
                        params["method"] == "set" -> { writes.add(params); "{}" }
                        params["api"] == "SYNO.Foto.Setting.Admin" -> """{"enable_person":true,"enable_concept":true,"enable_similar":false}"""
                        params["api"] == "SYNO.Foto.Setting.User" -> """{"enable_person":false,"enable_concept":false,"enable_similar":false,"auto_generate_thumbnail":true}"""
                        params["api"] == "SYNO.Foto.Setting.Wizard" -> """{"info":{"enable_home_service":true}}"""
                        params["api"] == "SYNO.Foto.Setting.TeamSpace" -> """{"enabled":true,"enable_person":true,"enable_concept":true,"enable_similar":true}"""
                        params["api"] == "SYNO.Foto.UserInfo" -> """{"is_admin":$admin}"""
                        params["api"] == "SYNO.FotoTeam.Index" -> """{"basic":3,"thumbnail":2,"face_extraction":7,"concept_detection":5}"""
                        params["api"] == "SYNO.FotoTeam.Browse.Similar" -> """{"waiting_count":4,"similar_clustering_stage":"running"}"""
                        else -> return MockResponse().setResponseCode(400)
                    }
                    return MockResponse().setBody("""{"success":true,"data":$data}""")
                }
            }
            server.start()
            val registry = DsmApiRegistry().apply {
                val names = listOf("SYNO.Foto.Setting.Admin","SYNO.Foto.Setting.User","SYNO.Foto.Setting.TeamSpace",
                    "SYNO.Foto.Setting.Wizard","SYNO.Foto.UserInfo","SYNO.FotoTeam.Index","SYNO.FotoTeam.Browse.Similar")
                val info = names.joinToString(",") { """"$it":{"path":"entry.cgi","minVersion":1,"maxVersion":1}""" }
                loadFromJson("""{"success":true,"data":{$info}}""")
            }
            val store = object : ProfileRepository {
                override val profileFlow = MutableStateFlow<ServerProfile?>(ServerProfile())
                override fun load() = profileFlow.value
                override fun save(profile: ServerProfile) { profileFlow.value = profile }
                override fun clear() { profileFlow.value = null }
            }
            val endpoint = { server.url("/").toString().removeSuffix("/") }
            val http = OkHttpClient()
            repo = PhotosRepository(DsmClient(registry,DsmSessionManager(store,registry,endpoint,{http}),endpoint,{http}))
        }
        override fun close() = server.shutdown()
    }

    @Test fun openingSettingsIsReadOnlyAndSavePostsOnlyTheChangedAllowedSwitch() = runTest {
        Fixture(admin = true).use { f ->
            val personal = f.repo.recognitionSettings(PhotoSpace.PERSONAL)
            val team = f.repo.recognitionSettings(PhotoSpace.SHARED)
            assertTrue(personal.values.values.none { it })
            assertTrue(team.values.values.all { it })
            assertTrue(PhotoRecognition.SIMILAR !in personal.editable)
            f.repo.saveRecognition(personal,personal.values)
            assertTrue(f.writes.isEmpty())
            f.repo.saveRecognition(personal, personal.values + (PhotoRecognition.PEOPLE to true))
            f.repo.saveRecognition(team,team.values + (PhotoRecognition.SUBJECTS to false))
            val payloads = f.writes.map { it - setOf("version","method","_sid") }
            assertEquals(listOf(
                mapOf("api" to "SYNO.Foto.Setting.User", "enable_person" to "true"),
                mapOf("api" to "SYNO.Foto.Setting.TeamSpace", "enable_concept" to "false")
            ), payloads)
        }
    }

    @Test fun ordinaryUserSeesSharedValuesAndQueueButCannotSubmitSharedChanges() = runTest {
        Fixture(admin = false).use { f ->
            val settings = f.repo.recognitionSettings(PhotoSpace.SHARED)
            assertTrue(settings.editable.isEmpty())
            assertTrue(settings.values.values.all { it })
            assertTrue(runCatching { f.repo.saveRecognition(settings, mapOf(PhotoRecognition.PEOPLE to false)) }.isFailure)
            assertEquals(listOf("人物识别：待处理 12","主题识别：待处理 10","相似照片：待处理 4 · 处理中"),
                f.repo.recognitionQueue(PhotoSpace.SHARED))
            assertTrue(f.writes.isEmpty())
        }
    }
}
