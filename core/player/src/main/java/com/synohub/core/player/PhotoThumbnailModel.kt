package com.synohub.core.player

/** A server thumbnail and the authenticated original the current account can read. */
data class PhotoThumbnailModel(val serverThumbnail: String?, val originalUrl: String,
    val revision: String, val maxEdge: Int) {
    override fun toString() = "PhotoThumbnailModel"
}
