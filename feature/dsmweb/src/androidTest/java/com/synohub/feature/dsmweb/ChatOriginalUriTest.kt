package com.synohub.feature.dsmweb

import android.content.ContentValues
import android.provider.MediaStore
import androidx.lifecycle.viewModelScope
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import com.synohub.core.dsm.*
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = 29)
class ChatOriginalUriTest {
    private data class Upload(val disposition: String?, val mime: String?, val bytes: ByteArray)

    @Test fun photoAndFileCallbacksUploadTheOriginalContentUriBytes() {
        val instr = InstrumentationRegistry.getInstrumentation()
        val context = instr.targetContext
        val resolver = context.contentResolver
        val original = instr.context.assets.open("chat-original-fixture.png").use { it.readBytes() }
        val expectedDigest = "bc227395884e70cc236ffa83ee865d5c0513572f19dc47c94f48d80431805038"
        val name = "SynoHub-${UUID.randomUUID()}.png"
        val images = MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        val uri = requireNotNull(resolver.insert(images, ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, name)
            put(MediaStore.Images.Media.MIME_TYPE, "image/png")
            put(MediaStore.Images.Media.IS_PENDING, 1)
        }))
        try {
            requireNotNull(resolver.openOutputStream(uri)).use { it.write(original) }
            resolver.update(uri, ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }, null, null)
            val sent = LinkedBlockingQueue<Upload>()
            val http = OkHttpClient.Builder().addInterceptor { chain ->
                val r = chain.request()
                val body = r.body
                val data = when {
                    body is MultipartBody -> {
                        val file = body.parts.single { it.headers?.get("Content-Disposition")?.contains("filename=") == true }
                        val bytes = Buffer().also { file.body.writeTo(it) }.readByteArray()
                        sent.add(Upload(file.headers?.get("Content-Disposition"), file.body.contentType()?.toString(), bytes))
                        """{"post_id":12}"""
                    }
                    r.method == "POST" -> """{"sid":"fixture"}"""
                    else -> """{"posts":[]}"""
                }
                Response.Builder().request(r).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                    .body("""{"success":true,"data":$data}""".toResponseBody("application/json".toMediaType())).build()
            }.build()
            val store = object : ProfileRepository {
                override val profileFlow = MutableStateFlow<ServerProfile?>(ServerProfile())
                override fun load() = profileFlow.value
                override fun save(profile: ServerProfile) { profileFlow.value = profile }
                override fun clear() { profileFlow.value = null }
            }
            val registry = DsmApiRegistry().apply {
                loadFromJson("""{"success":true,"data":{"SYNO.Chat.Post":{"path":"entry.cgi","minVersion":1,"maxVersion":8}}}""")
            }
            val base = { "https://nas.invalid" }
            val client = DsmClient(registry, DsmSessionManager(store, registry, base, { http }), base, { http })
            val vm = ChatViewModel(ChatRepository(client), TransferManager(context, client))
            try {
                instr.runOnMainSync { vm.openChannel(ChatChannel(42, "fixture", "private", "", 0, 0, 1, false, emptyList())) }
                for (asPhoto in listOf(true, false)) {
                    instr.runOnMainSync { vm.sendAttachment(context, 42, uri, asPhoto) }
                    val uploaded = checkNotNull(sent.poll(8, TimeUnit.SECONDS)) { vm.uiState.value.errorMessage ?: "No attachment sent" }
                    assertEquals("form-data; name=\"file\"; filename=\"$name\"", uploaded.disposition)
                    assertEquals("image/png", uploaded.mime)
                    assertArrayEquals(original, uploaded.bytes)
                    assertEquals(expectedDigest, MessageDigest.getInstance("SHA-256").digest(uploaded.bytes)
                        .joinToString("") { "%02x".format(it) })
                    runBlocking { withTimeout(5000L) { vm.uiState.first { !it.isSending } } }
                }
            } finally { instr.runOnMainSync { vm.viewModelScope.cancel() } }
        } finally { resolver.delete(uri, null, null) }
    }
}
