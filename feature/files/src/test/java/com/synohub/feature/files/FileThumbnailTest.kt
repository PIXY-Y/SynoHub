package com.synohub.feature.files

import com.synohub.core.dsm.DsmApiRegistry
import com.synohub.core.dsm.DsmClient
import com.synohub.core.dsm.DsmSessionManager
import com.synohub.core.dsm.ProfileRepository
import com.synohub.core.dsm.ServerProfile
import com.synohub.core.player.VideoPosterModel
import kotlinx.coroutines.flow.MutableStateFlow
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.*
import org.junit.Test

class FileThumbnailTest {
    @Test fun videoUsesAuthenticatedStreamWithoutUsingVideoAsAnImageFallback() {
        val registry = DsmApiRegistry()
        val store = object : ProfileRepository {
            override val profileFlow = MutableStateFlow<ServerProfile?>(null)
            override fun load() = profileFlow.value
            override fun save(profile: ServerProfile) { profileFlow.value = profile }
            override fun clear() { profileFlow.value = null }
        }
        val base = "http://localhost:8080"
        val session = DsmSessionManager(store,registry,{base},{error("Unexpected HTTP")})
        val repo = FileStationRepository(DsmClient(registry,session,{base},{error("Unexpected HTTP")}))
        val item = NasFileItem("夜景.mp4","/films/夜景.mp4",false,654,321)
        for (hasThumb in listOf(false,true)) {
            val thumb = if (hasThumb) ""","SYNO.FileStation.Thumb":{"path":"entry.cgi","maxVersion":2}""" else ""
            registry.loadFromJson("""{"success":true,"data":{"SYNO.FileStation.Download":{"path":"entry.cgi","maxVersion":2}$thumb}}""")
            val video = repo.thumbnailModel(item,"small",base) as VideoPosterModel
            assertEquals(item.path,video.streamUrl.toHttpUrl().queryParameter("path"))
            assertEquals("open",video.streamUrl.toHttpUrl().queryParameter("mode"))
            assertEquals(654L,video.sizeBytes)
            assertEquals("321",video.revision)
            assertEquals(if (hasThumb) "SYNO.FileStation.Thumb" else null,video.serverThumbnail?.toHttpUrl()?.queryParameter("api"))
            val image = repo.thumbnailModel(item.copy(name="夜景.webp",path="/films/夜景.webp"),"medium",base) as com.synohub.core.player.PhotoThumbnailModel
            assertEquals(if (hasThumb) "SYNO.FileStation.Thumb" else null,image.serverThumbnail?.toHttpUrl()?.queryParameter("api"))
            assertEquals("/films/夜景.webp",image.originalUrl.toHttpUrl().queryParameter("path"))
        }
    }
}
