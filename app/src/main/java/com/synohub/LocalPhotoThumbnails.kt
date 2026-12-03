package com.synohub

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.drawable.BitmapDrawable
import coil.ImageLoader
import coil.decode.DataSource
import coil.fetch.DrawableResult
import coil.fetch.Fetcher
import coil.key.Keyer
import coil.request.CachePolicy
import coil.request.ImageRequest
import coil.request.Options
import coil.request.SuccessResult
import coil.size.Scale
import com.synohub.core.player.PhotoThumbnailModel
import com.synohub.core.player.preferredVideoCover
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Call
import okio.ByteString.Companion.encodeUtf8
import okio.buffer
import java.io.IOException

internal class LocalPhotoThumbnails(private val calls: Call.Factory): Fetcher.Factory<PhotoThumbnailModel>, Keyer<PhotoThumbnailModel> {
    // originalUrl includes the DSM session and item/album context. Never put it in a cache filename.
    private fun diskKey(m: PhotoThumbnailModel) = "photo-v1:" +
        "${m.originalUrl}\n${m.revision}\n${m.maxEdge}".encodeUtf8().sha256().hex()
    override fun key(data: PhotoThumbnailModel, options: Options) =
        diskKey(data) + ":" + android.os.SystemClock.elapsedRealtime() / 300000

    override fun create(data: PhotoThumbnailModel, options: Options, imageLoader: ImageLoader) = Fetcher {
        suspend fun decode(input: Any) = (imageLoader.execute(ImageRequest.Builder(options.context)
            .data(input).size(data.maxEdge).scale(Scale.FIT).allowHardware(false)
            .memoryCachePolicy(CachePolicy.DISABLED).diskCachePolicy(CachePolicy.DISABLED).build()) as? SuccessResult)?.drawable
        preferredVideoCover(calls, data.serverThumbnail, decode = { bytes ->
            decode(bytes)?.let { DrawableResult(it, true, DataSource.NETWORK) }
        }, extract = {
            withContext(Dispatchers.IO) {
                val cache = imageLoader.diskCache
                val key = diskKey(data)
                val cached = if (options.diskCachePolicy.readEnabled) cache?.openSnapshot(key)?.use { snapshot ->
                    cache.fileSystem.source(snapshot.data).buffer().inputStream().use { BitmapFactory.decodeStream(it) }
                } else null
                if (cached != null) return@withContext DrawableResult(BitmapDrawable(options.context.resources, cached), true, DataSource.DISK)
                val thumb = decode(data.originalUrl) as? BitmapDrawable ?: return@withContext null
                if (cache != null && options.diskCachePolicy.writeEnabled) cache.openEditor(key)?.let { editor ->
                    try {
                        cache.fileSystem.sink(editor.metadata).close()
                        val saved = cache.fileSystem.sink(editor.data).buffer().outputStream().use {
                            thumb.bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)
                        }
                        if (saved) editor.commit() else editor.abort()
                    } catch (_: IOException) { editor.abort() }
                }
                DrawableResult(thumb, true, DataSource.NETWORK)
            }
        })
    }
}
