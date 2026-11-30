package com.synohub.core.player

/** Only construct for a video the current session is allowed to read. */
data class VideoPosterModel(
    val streamUrl: String,
    val sizeBytes: Long,
    val revision: String,
    val serverThumbnail: String?
) {
    // Authenticated URLs can contain the DSM session ID.
    override fun toString() = "VideoPosterModel"
}
