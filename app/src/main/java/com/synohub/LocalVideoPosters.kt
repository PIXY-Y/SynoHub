package com.synohub

import android.graphics.drawable.BitmapDrawable
import coil.ImageLoader
import coil.decode.DataSource
import coil.fetch.DrawableResult
import coil.fetch.Fetcher
import coil.key.Keyer
import coil.request.ImageRequest
import coil.request.Options
import coil.request.SuccessResult
import com.synohub.core.player.VideoPosterModel
import com.synohub.core.player.loadVideoPoster
import okhttp3.Call
import okio.ByteString.Companion.encodeUtf8

// Cache decoded frames in Coil's bounded memory cache, not in the NAS or a shared folder.
internal class LocalVideoPosters(private val calls: Call.Factory) :
    Fetcher.Factory<VideoPosterModel>, Keyer<VideoPosterModel> {
    override fun key(data: VideoPosterModel, options: Options): String =
        "video-frame:" + "${data.streamUrl}\n${data.sizeBytes}\n${data.revision}".encodeUtf8().sha256().hex()

    override fun create(data: VideoPosterModel, options: Options, imageLoader: ImageLoader) = Fetcher {
        val bitmap = loadVideoPoster(calls, data.streamUrl, data.sizeBytes)
        if (bitmap != null) {
            DrawableResult(BitmapDrawable(options.context.resources, bitmap), isSampled = true, DataSource.NETWORK)
        } else {
            // The device may lack a codec for this video. Try only the NAS's thumbnail,
            // never pass the original movie to an image loader that could download it all.
            val thumb = data.serverThumbnail ?: return@Fetcher null
            val req = ImageRequest.Builder(options.context).data(thumb).size(options.size).build()
            val fallback = imageLoader.execute(req) as? SuccessResult ?: return@Fetcher null
            DrawableResult(fallback.drawable, isSampled = true, fallback.dataSource)
        }
    }
}
