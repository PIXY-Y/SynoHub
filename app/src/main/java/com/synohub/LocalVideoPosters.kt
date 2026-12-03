package com.synohub

import android.graphics.Bitmap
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
import com.synohub.core.player.preferredVideoCover
import okhttp3.Call
import okio.ByteString.Companion.encodeUtf8

internal class LocalVideoPosters(private val calls:Call.Factory):Fetcher.Factory<VideoPosterModel>,Keyer<VideoPosterModel>{
    override fun key(data:VideoPosterModel,options:Options):String =
        // Revisit DSM on a later browse even if a device-generated frame was cached earlier.
        "nas-first-video:${android.os.SystemClock.elapsedRealtime()/300000}:"+"${data.serverThumbnail}\n${data.streamUrl}\n${data.sizeBytes}\n${data.revision}".encodeUtf8().sha256().hex()
    override fun create(data:VideoPosterModel,options:Options,imageLoader:ImageLoader)=Fetcher{
        preferredVideoCover(calls,data.serverThumbnail,
            decode={bytes->
                val req=ImageRequest.Builder(options.context).data(bytes).size(options.size).scale(options.scale)
                    .bitmapConfig(options.config).allowHardware(options.config==Bitmap.Config.HARDWARE).build()
                (imageLoader.execute(req) as? SuccessResult)?.let{DrawableResult(it.drawable,isSampled=true,DataSource.NETWORK)}
            },
            extract={loadVideoPoster(calls,data.streamUrl,data.sizeBytes)?.let{
                DrawableResult(BitmapDrawable(options.context.resources,it),isSampled=true,DataSource.NETWORK)
            }})
    }
}
