package com.synohub.feature.photos

import com.synohub.core.dsm.bi
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.FormBody
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request
import okio.ByteString.Companion.decodeHex
import java.io.OutputStream

// The web client's single-item menu requires XL=ready in the absence of Image Assistant.
internal fun canExportJpeg(item: PhotoItem, previewReady: Boolean): Boolean =
    item.id > 0 && item.allowDownload && previewReady &&
        item.type in setOf("photo", "photo360", "live", "burst", "motion_photo") &&
        item.filename.substringAfterLast('.').lowercase() !in setOf("gif", "webp") &&
        (!item.receivedAlbum || (item.albumId != null && !item.receivedAccess?.passphrase.isNullOrBlank()))

internal suspend fun PhotosRepository.exportJpeg(
    item: PhotoItem, previewReady: Boolean, baseUrl: String, openOutput: () -> OutputStream
) = withContext(Dispatchers.IO) {
    require(canExportJpeg(item, previewReady)) { bi("此项目未提供可下载的 JPEG 预览", "This item does not offer a downloadable JPEG preview") }
    val library = if (item.albumId != null) PhotoSpace.PERSONAL else item.space
    val api = "${library.apiPrefix}.Download"
    val target = client.buildDirectUrl(api, 2, "download", baseUrl = baseUrl).toHttpUrl()
    val form = FormBody.Builder().apply {
        target.queryParameterNames.forEach { add(it, target.queryParameter(it).orEmpty()) }
        add("item_id", "[${item.id}]")
        add("download_type", JsonPrimitive("optimized_jpeg").toString())
        add("force_download", "true")
        if (item.receivedAlbum) add("passphrase", JsonPrimitive(requireNotNull(item.receivedAccess).passphrase).toString())
        else item.albumId?.let { add("album_id", it.toString()) }
    }.build()
    val request = Request.Builder().url(target.newBuilder().query(null).build()).post(form).build()
    client.mediaCallFactory().newCall(request).execute().use { response ->
        check(response.isSuccessful) { bi("JPEG 下载失败：HTTP ${response.code}", "JPEG download failed: HTTP ${response.code}") }
        val source = requireNotNull(response.body).source()
        // When conversion fails Photos can return the original file instead. Never label it as JPEG.
        check(source.rangeEquals(0, "ffd8ff".decodeHex())) { bi("群晖未返回 JPEG，未写入所选文件", "The NAS did not return a JPEG. Nothing was written to the selected file.") }
        openOutput().use { source.inputStream().copyTo(it) }
    }
}

@Composable
internal fun PhotoJpegExport(item: PhotoItem, previewReady: Boolean, repo: PhotosRepository, baseUrl: String) {
    if (!canExportJpeg(item, previewReady)) return
    val resolver = LocalContext.current.contentResolver
    val scope = rememberCoroutineScope()
    var busy by remember(item) { mutableStateOf(false) }
    var status by remember(item) { mutableStateOf<String?>(null) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("image/jpeg")) { uri ->
        if (uri != null) {
            busy = true
            scope.launch {
                photoRequest({ status = it }) {
                    repo.exportJpeg(item, previewReady, baseUrl) {
                        requireNotNull(resolver.openOutputStream(uri, "wt")) { bi("所选位置未提供写入权限", "The selected location did not grant write access") }
                    }
                    status = bi("JPEG 已保存", "JPEG saved")
                }
                busy = false
            }
        }
    }
    FilledTonalButton(
        enabled = !busy,
        modifier = Modifier.fillMaxWidth(),
        onClick = { picker.launch((item.filename.substringBeforeLast('.').ifBlank { "photo" }) + ".jpg") }
    ) {
        Icon(Icons.Outlined.Download, contentDescription = null, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(6.dp))
        Text(if (busy) bi("正在保存 JPEG…", "Saving JPEG…") else bi("下载为 JPEG（优化尺寸）", "Download optimized JPEG"))
    }
    status?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
}
