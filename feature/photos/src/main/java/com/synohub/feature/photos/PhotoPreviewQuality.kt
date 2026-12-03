package com.synohub.feature.photos

import android.content.Context

internal enum class PhotoPreviewQuality { DATA_SAVER, HIGH, ORIGINAL }
internal fun currentPhotoQuality(context:Context):PhotoPreviewQuality =
    PhotoPreviewQuality.entries.firstOrNull { it.name == context.getSharedPreferences("photo_preview",0).getString("quality",null) } ?: PhotoPreviewQuality.HIGH
internal fun savePhotoQuality(context:Context, q:PhotoPreviewQuality) { context.getSharedPreferences("photo_preview",0).edit().putString("quality",q.name).apply() }
internal fun PhotosRepository.viewerModel(item:PhotoItem,base:String,q:PhotoPreviewQuality):Any? {
    if(q==PhotoPreviewQuality.ORIGINAL && !item.isVideo && !item.receivedAlbum && item.allowDownload &&
        client.isApiAvailable("${if(item.albumId != null) PhotoSpace.PERSONAL.apiPrefix else item.space.apiPrefix}.Download"))
        return downloadUrl(item,base)
    return thumbnailModel(item,q!=PhotoPreviewQuality.DATA_SAVER,base)
}
