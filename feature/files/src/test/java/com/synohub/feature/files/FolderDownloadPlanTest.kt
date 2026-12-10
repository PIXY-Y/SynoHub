package com.synohub.feature.files

import com.synohub.core.dsm.DsmApiRegistry
import com.synohub.core.dsm.DsmClient
import com.synohub.core.dsm.DsmSessionManager
import com.synohub.core.dsm.ProfileRepository
import com.synohub.core.dsm.ServerProfile
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.Assert.assertEquals
import org.junit.Test

class FolderDownloadPlanTest {
    @Test
    fun collectFilesForDownloadTraversesNestedFoldersPreservesHierarchyAndCountsSkipped() = runBlocking {
        MockWebServer().use { server ->
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    val url = request.requestUrl!!
                    if (request.method == "POST" || url.queryParameter("api") == "SYNO.API.Auth") {
                        return MockResponse().setBody("""{"success":true,"data":{"sid":"fixture-sid","did":"fixture-did"}}""")
                    }
                    val folder = url.queryParameter("folder_path").orEmpty()
                    val body = when (folder) {
                        "/Share/Trip" -> """{"success":true,"data":{"files":[
                            {"name":"cover.jpg","path":"/Share/Trip/cover.jpg","isdir":false,"additional":{"size":100,"time":{"mtime":1}}},
                            {"name":"Day1","path":"/Share/Trip/Day1","isdir":true,"additional":{"size":0,"time":{"mtime":2}}},
                            {"name":"EmptyDir","path":"/Share/Trip/EmptyDir","isdir":true,"additional":{"size":0,"time":{"mtime":3}}},
                            {"name":"Locked","path":"/Share/Trip/Locked","isdir":true,"additional":{"size":0,"time":{"mtime":4}}}
                        ]}}"""
                        "/Share/Trip/Day1" -> """{"success":true,"data":{"files":[
                            {"name":"clip.mp4","path":"/Share/Trip/Day1/clip.mp4","isdir":false,"additional":{"size":500,"time":{"mtime":5}}}
                        ]}}"""
                        "/Share/Trip/EmptyDir" -> """{"success":true,"data":{"files":[]}}"""
                        "/Share/Trip/Locked" -> """{"success":false,"error":{"code":408}}"""
                        else -> """{"success":true,"data":{"files":[]}}"""
                    }
                    return MockResponse().setBody(body)
                }
            }
            server.start()
            val base = server.url("/").toString().removeSuffix("/")
            val registry = DsmApiRegistry().apply {
                loadFromJson(
                    """{"success":true,"data":{""" +
                        """"SYNO.API.Auth":{"path":"entry.cgi","minVersion":1,"maxVersion":3},""" +
                        """"SYNO.FileStation.List":{"path":"entry.cgi","minVersion":2,"maxVersion":2}""" +
                        """}}"""
                )
            }
            val store = object : ProfileRepository {
                override val profileFlow = MutableStateFlow<ServerProfile?>(
                    ServerProfile(username = "tester", password = "pw", lanHost = "demo.invalid")
                )
                override fun load() = profileFlow.value
                override fun save(profile: ServerProfile) { profileFlow.value = profile }
                override fun clear() { profileFlow.value = null }
            }
            val http = OkHttpClient()
            val session = DsmSessionManager(store, registry, { base }, { http })
            session.refreshSession()
            val repo = FileStationRepository(DsmClient(registry, session, { base }, { http }))

            val plan = repo.collectFilesForDownload(
                listOf(
                    NasFileItem("readme.txt", "/Share/readme.txt", isDir = false, sizeBytes = 42, modifiedEpochSec = 1),
                    NasFileItem("Trip", "/Share/Trip", isDir = true, sizeBytes = 0, modifiedEpochSec = 1)
                )
            )

            assertEquals(
                listOf(
                    "readme.txt" to "",
                    "cover.jpg" to "Trip",
                    "clip.mp4" to "Trip/Day1"
                ),
                plan.files.map { it.item.name to it.relativeSubfolder }
            )
            assertEquals(listOf("Trip/EmptyDir"), plan.emptyFolders)
            assertEquals(1, plan.skippedFolders)
        }
    }
}
