package com.synohub.core.dsm

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.runTest
import okhttp3.MultipartReader
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private class InMemoryProfileRepository(initial: ServerProfile?) : ProfileRepository {
    private val flow = MutableStateFlow(initial)
    override val profileFlow: StateFlow<ServerProfile?> = flow
    override fun load(): ServerProfile? = flow.value
    override fun save(profile: ServerProfile) { flow.value = profile }
    override fun clear() { flow.value = null }
}

class DsmClientTest {

    @Test
    fun `upload preserves File Station detail without exposing filenames or retrying access denial`() = runTest {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody("""{"success":true,"data":{"sid":"fixture"}}"""))
            server.enqueue(MockResponse().setBody("""{"success":false,"error":{"code":401,"errors":[{"code":407,"path":"/home/private-name"}]}}"""))
            server.enqueue(MockResponse().setBody("""{"success":false,"error":{"code":105}}"""))
            server.enqueue(MockResponse().setResponseCode(401))
            server.start()
            val registry = DsmApiRegistry().apply {
                loadFromJson("""{"success":true,"data":{"SYNO.API.Auth":{"path":"entry.cgi","minVersion":1,"maxVersion":7},"SYNO.FileStation.Upload":{"path":"entry.cgi","minVersion":2,"maxVersion":3}}}""")
            }
            val http = OkHttpClient()
            val base = { server.url("/").toString().removeSuffix("/") }
            val session = DsmSessionManager(InMemoryProfileRepository(ServerProfile(username = "fixture", password = "fixture")), registry, base, { http })
            val client = DsmClient(registry, session, base, { http })
            suspend fun attempt() = runCatching {
                client.uploadFile("/home", "file.txt", "text/plain", 1) { byteArrayOf(65).inputStream() }
            }.exceptionOrNull()
            val fs = attempt() as DsmException
            assertEquals(401, fs.code)
            assertTrue(fs.message.contains("407") && fs.message.contains("SYNO.FileStation.Upload"))
            assertTrue(!fs.message.contains("停用") && !fs.message.contains("private-name"))
            assertEquals(105, (attempt() as DsmException).code)
            assertEquals(3, server.requestCount) // login plus two uploads, no automatic write replay
            val transport = attempt()
            assertTrue(transport !is DsmException && transport?.message?.contains("HTTP 401") == true)
            assertEquals(4, server.requestCount)
        }
    }

    @Test
    fun `thumbnail of the rendered tab keeps its endpoint if the live route has just failed`() {
        val registry = DsmApiRegistry().apply {
            loadFromJson("""{"success":true,"data":{"SYNO.FileStation.Thumb":{"path":"entry.cgi","minVersion":1,"maxVersion":2}}}""")
        }
        val disconnected: () -> String = { error("NAS 尚未连接") }
        val session = DsmSessionManager(InMemoryProfileRepository(null), registry, disconnected, { OkHttpClient() })
        val client = DsmClient(registry, session, disconnected, { OkHttpClient() })

        for (base in listOf("http://192.168.1.10:5000", "http://127.0.0.1:15000")) {
            val url = client.buildDirectUrl("SYNO.FileStation.Thumb", 2, "get", baseUrl = base)
            assertTrue(url.startsWith("$base/webapi/entry.cgi?"))
        }
    }

    private val apiInfoJson = """
        {
          "success": true,
          "data": {
            "SYNO.API.Auth": {"path": "entry.cgi", "minVersion": 1, "maxVersion": 7},
            "SYNO.Core.System": {"path": "entry.cgi", "minVersion": 1, "maxVersion": 3}
          }
        }
    """.trimIndent()

    @Test
    fun `login saves device id and client recovers once on error 119`() = runTest {
        val server = MockWebServer().apply {
            enqueue(MockResponse().setBody(apiInfoJson))
            enqueue(MockResponse().setBody("""{"success":true,"data":{"sid":"SID_1","did":"DID_SAVED"}}"""))
            enqueue(MockResponse().setBody("""{"success":false,"error":{"code":119}}"""))
            enqueue(MockResponse().setBody("""{"success":true,"data":{"sid":"SID_2"}}"""))
            enqueue(MockResponse().setBody("""{"success":true,"data":{"model":"DS920+"}}"""))
            start()
        }

        val initialProfile = ServerProfile(
            lanHost = server.hostName,
            lanPort = server.port,
            username = "admin",
            password = "secret"
        )
        val store = InMemoryProfileRepository(initialProfile)
        val registry = DsmApiRegistry()
        val okClient = OkHttpClient()
        val sessionManager = DsmSessionManager(
            profileRepository = store,
            apiRegistry = registry,
            baseUrlProvider = { "http://${server.hostName}:${server.port}" },
            httpClientProvider = { okClient }
        )
        val dsmClient = DsmClient(
            apiRegistry = registry,
            sessionManager = sessionManager,
            baseUrlProvider = { "http://${server.hostName}:${server.port}" },
            httpClientProvider = { okClient }
        )

        val sid = sessionManager.login(initialProfile, otpCode = "123456", rememberDevice = true)
        assertEquals("SID_1", sid)
        assertEquals("DID_SAVED", store.load()?.deviceId)

        val sysData = dsmClient.get("SYNO.Core.System", preferredVersion = 3, method = "info")
        assertEquals("DS920+", sysData.str("model"))
        assertEquals("SID_2", sessionManager.sid.value)

        server.shutdown()
    }

    @Test
    fun `login propagates 403 two factor required error`() = runTest {
        val server = MockWebServer().apply {
            enqueue(MockResponse().setBody(apiInfoJson))
            enqueue(MockResponse().setBody("""{"success":false,"error":{"code":403}}"""))
            start()
        }

        val profile = ServerProfile(lanHost = server.hostName, lanPort = server.port, username = "u", password = "p")
        val store = InMemoryProfileRepository(profile)
        val registry = DsmApiRegistry()
        val sessionManager = DsmSessionManager(
            profileRepository = store,
            apiRegistry = registry,
            baseUrlProvider = { "http://${server.hostName}:${server.port}" },
            httpClientProvider = { OkHttpClient() }
        )

        var caught: DsmException? = null
        try {
            sessionManager.login(profile)
        } catch (e: DsmException) {
            caught = e
        }

        assertTrue(caught != null && caught.requiresTwoFactor)
        server.shutdown()
    }

    @Test
    fun `logout clears sid and registry even when baseUrlProvider throws`() = runTest {
        val server = MockWebServer().apply {
            enqueue(MockResponse().setBody(apiInfoJson))
            enqueue(MockResponse().setBody("""{"success":true,"data":{"sid":"SID_LOGOUT","did":"DID_1"}}"""))
            start()
        }
        val profile = ServerProfile(
            lanHost = server.hostName,
            lanPort = server.port,
            username = "u",
            password = "p"
        )
        val store = InMemoryProfileRepository(profile)
        val registry = DsmApiRegistry()
        var failBaseUrl = false
        val sessionManager = DsmSessionManager(
            profileRepository = store,
            apiRegistry = registry,
            baseUrlProvider = {
                if (failBaseUrl) throw IllegalStateException("NAS 尚未连接")
                "http://${server.hostName}:${server.port}"
            },
            httpClientProvider = { OkHttpClient() }
        )

        val sid = sessionManager.login(profile)
        assertEquals("SID_LOGOUT", sid)
        failBaseUrl = true

        sessionManager.logout()

        assertEquals(null, sessionManager.sid.value)
        assertEquals(null, registry.resolve("SYNO.API.Auth", preferredMaxVersion = 7))
        server.shutdown()
    }

    @Test
    fun `login retries with trimmed password on error 400 and saves trimmed password`() = runTest {
        val server = MockWebServer().apply {
            enqueue(MockResponse().setBody(apiInfoJson))
            enqueue(MockResponse().setBody("""{"success":false,"error":{"code":400}}"""))
            enqueue(MockResponse().setBody("""{"success":true,"data":{"sid":"SID_TRIM"}}"""))
            start()
        }
        val profile = ServerProfile(
            lanHost = server.hostName,
            lanPort = server.port,
            username = " fixture-user ",
            password = "secret "
        )
        val store = InMemoryProfileRepository(profile)
        val registry = DsmApiRegistry()
        val sessionManager = DsmSessionManager(
            profileRepository = store,
            apiRegistry = registry,
            baseUrlProvider = { "http://${server.hostName}:${server.port}" },
            httpClientProvider = { OkHttpClient() }
        )

        val sid = sessionManager.login(profile)

        assertEquals("SID_TRIM", sid)
        assertEquals("fixture-user", store.load()?.username)
        assertEquals("secret", store.load()?.password)
        server.shutdown()
    }

    @Test
    fun `uploadFile uses v2 booleans and keeps file part last`() = runTest {
        assertFileUpload(2, overwrite = false, expectedOverwrite = "false", payload = byteArrayOf())
        assertFileUpload(2, overwrite = true, expectedOverwrite = "true")
    }

    @Test
    fun `uploadFile negotiates v3 on a v3-only NAS and uses its overwrite enum`() = runTest {
        assertFileUpload(3, overwrite = false, expectedOverwrite = "skip", payload = byteArrayOf())
        assertFileUpload(3, overwrite = true, expectedOverwrite = "overwrite")
    }

    @Test fun `interactive uploads omit overwrite rather than silently skipping on v2 and v3`() = runTest {
        assertFileUpload(2, null, null)
        assertFileUpload(3, null, null)
    }

    private suspend fun assertFileUpload(
        minVersion: Int,
        overwrite: Boolean?,
        expectedOverwrite: String?,
        payload: ByteArray = byteArrayOf(0, -1, 13, 10, 0x7f, -128, 42)
    ) {
        val uploadInfo = """
            {
              "success": true,
              "data": {
                "SYNO.API.Auth": {"path": "entry.cgi", "minVersion": 1, "maxVersion": 7},
                "SYNO.FileStation.Upload": {"path": "entry.cgi", "minVersion": $minVersion, "maxVersion": 3}
              }
            }
        """.trimIndent()
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody(uploadInfo))
            server.enqueue(MockResponse().setBody("""{"success":true,"data":{"sid":"SID_UP"}}"""))
            server.enqueue(MockResponse().setBody("""{"success":true,"data":{}}"""))
            server.start()

            val profile = ServerProfile(lanHost = server.hostName, lanPort = server.port, username = "u", password = "p")
            val store = InMemoryProfileRepository(profile)
            val registry = DsmApiRegistry()
            val okClient = OkHttpClient()
            val base = "http://${server.hostName}:${server.port}"
            val sessionManager = DsmSessionManager(store, registry, { base }, { okClient })
            val dsmClient = DsmClient(registry, sessionManager, { base }, { okClient })

            val folder = "/共享资料/测试目录"
            val fileName = "测试样本.bin"
            dsmClient.uploadFile(
                destFolderPath = folder,
                fileName = fileName,
                mimeType = "application/octet-stream",
                contentLength = payload.size.toLong(),
                overwrite = overwrite
            ) { payload.inputStream() }

            server.takeRequest() // API info
            server.takeRequest() // login
            val req = server.takeRequest()
            val url = req.requestUrl!!
            assertEquals("/webapi/entry.cgi", url.encodedPath)
            assertEquals("SYNO.FileStation.Upload", url.queryParameter("api"))
            assertEquals(minVersion.toString(), url.queryParameter("version"))
            assertEquals("upload", url.queryParameter("method"))
            assertEquals("SID_UP", url.queryParameter("_sid"))
            assertEquals(req.bodySize.toString(), req.getHeader("Content-Length"))
            assertNull(req.getHeader("Transfer-Encoding"))

            val partNames = mutableListOf<String>()
            val fields = mutableMapOf<String, String>()
            val boundary = req.getHeader("Content-Type")!!.substringAfter("boundary=")
            MultipartReader(req.body, boundary).use { reader ->
                while (true) {
                    val part = reader.nextPart() ?: break
                    val disp = part.headers["Content-Disposition"]!!
                    val name = disp.substringAfter("name=\"").substringBefore('"')
                    partNames += name
                    assertNull("DSM rejects part-level Content-Length on $name", part.headers["Content-Length"])
                    if (name == "file") {
                        assertTrue(disp.contains("filename=\"$fileName\""))
                        assertEquals("application/octet-stream", part.headers["Content-Type"])
                        assertArrayEquals(payload, part.body.readByteArray())
                    } else {
                        fields[name] = part.body.readUtf8()
                    }
                }
            }
            assertEquals("file", partNames.last())
            assertEquals("SYNO.FileStation.Upload", fields["api"])
            assertEquals(minVersion.toString(), fields["version"])
            assertEquals("upload", fields["method"])
            assertEquals("SID_UP", fields["_sid"])
            assertEquals(folder, fields["path"])
            assertEquals("true", fields["create_parents"])
            assertEquals(expectedOverwrite, fields["overwrite"])
        }
    }
}
