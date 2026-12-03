package com.synohub.core.dsm

import okhttp3.MultipartBody
import okhttp3.RequestBody
import okio.Buffer
import okio.BufferedSink

// DSM expects one length for the whole request, not one per field. On DSM 7.4.1,
// per-part Content-Length reproduces File Station error 401 and Package Center error 108.
internal fun MultipartBody.forDsmUpload(): RequestBody {
    fun formWithData(includeData: Boolean): MultipartBody {
        val builder = MultipartBody.Builder(boundary).setType(type)
        for (part in parts) {
            // RequestBody's default length of -1 makes OkHttp omit the per-part header.
            builder.addPart(part.headers, object : RequestBody() {
                override fun contentType() = part.body.contentType()
                override fun writeTo(sink: BufferedSink) {
                    if (includeData) part.body.writeTo(sink)
                }
            })
        }
        return builder.build()
    }

    // Count only the envelope (headers, separators and final boundary) in memory.
    // The original file stream is opened once, when the real request is written.
    val envelopeSize = Buffer().also { formWithData(false).writeTo(it) }.size
    val length = envelopeSize + parts.sumOf {
        it.body.contentLength().also { size -> require(size >= 0) { bi("File Station 上传需要已知的文件大小", "File Station requires a known upload size") } }
    }
    val form = formWithData(true)
    return object : RequestBody() {
        override fun contentType() = form.contentType()
        override fun contentLength() = length
        override fun writeTo(sink: BufferedSink) = form.writeTo(sink)
    }
}
