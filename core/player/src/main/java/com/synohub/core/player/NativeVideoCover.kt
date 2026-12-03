package com.synohub.core.player

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*
import okhttp3.Call
import okhttp3.Request
import java.io.IOException

sealed interface NativeVideoCover {
    data class Image(val bytes:ByteArray):NativeVideoCover
    data object Missing:NativeVideoCover
    data object Unavailable:NativeVideoCover
}

/** Only confirmed missing thumbnails may trigger a read of the authenticated original. */
suspend fun readNativeVideoCover(calls:Call.Factory,url:String?):NativeVideoCover {
    if(url==null)return NativeVideoCover.Missing
    return withContext(Dispatchers.IO){
        try{
            calls.newCall(Request.Builder().url(url).build()).execute().use { response ->
                val status=response.code
                if(status in setOf(401,403) || !response.isSuccessful && status!=404)return@use NativeVideoCover.Unavailable
                if(status==204)return@use NativeVideoCover.Missing
                val body=response.body ?: return@use if(status==404)NativeVideoCover.Missing else NativeVideoCover.Unavailable
                val source=body.source();val head=source.peek().apply{request(16)}.buffer.snapshot().hex()
                val mime=body.contentType()?.let{"${it.type}/${it.subtype}"}.orEmpty()
                val json=mime.contains("json") || source.peek().apply{request(96)}.buffer.clone().readUtf8().trimStart().startsWith("{")
                if(json){
                    if(source.request(32*1024L+1))return@use NativeVideoCover.Unavailable
                    val payload=runCatching{Json.parseToJsonElement(source.readUtf8()) as? JsonObject}.getOrNull()
                    val err=payload?.get("error") as? JsonObject
                    val code=(err?.get("code") as? JsonPrimitive)?.intOrNull
                    val reason=(err?.get("reason") as? JsonPrimitive)?.contentOrNull
                    if(code in setOf(105,106,107,119,401,403,407))return@use NativeVideoCover.Unavailable
                    if(code==408 || reason in setOf("thumbnail_not_found","thumbnail_not_generated"))return@use NativeVideoCover.Missing
                    return@use if(status==404 && err==null)NativeVideoCover.Missing else NativeVideoCover.Unavailable
                }
                if(status==404)return@use NativeVideoCover.Missing
                val imageType=mime.startsWith("image/") || head.startsWith("ffd8ff") || head.startsWith("89504e470d0a1a0a") || head.startsWith("47494638") || head.startsWith("52494646")&&head.substringAfter("52494646").contains("57454250")
                if(!imageType || source.request(12*1024*1024L+1))return@use NativeVideoCover.Unavailable
                val bytes=source.readByteArray()
                if(bytes.isEmpty()) NativeVideoCover.Unavailable else NativeVideoCover.Image(bytes)
            }
        } catch(e:CancellationException){throw e} catch(_:IOException){NativeVideoCover.Unavailable}
    }
}

/** Never invoke frame extraction after a permission, transport or thumbnail-decoder error. */
suspend fun <T> preferredVideoCover(calls:Call.Factory,url:String?,decode:suspend(ByteArray)->T?,extract:suspend()->T?):T?=
    when(val thumb=readNativeVideoCover(calls,url)){
        is NativeVideoCover.Image->decode(thumb.bytes)
        NativeVideoCover.Missing->extract()
        NativeVideoCover.Unavailable->null
    }
