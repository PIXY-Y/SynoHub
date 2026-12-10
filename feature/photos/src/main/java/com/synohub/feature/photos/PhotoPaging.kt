package com.synohub.feature.photos

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.staticCompositionLocalOf
import kotlinx.coroutines.flow.first

internal const val PHOTO_GRID_PREFETCH = 12
internal const val PHOTO_VIEWER_PREFETCH = 5

internal fun PhotoItem.viewerIdentity(): String = "${space.name}:$id"

internal fun nearPhotoPageEnd(index: Int, count: Int, window: Int): Boolean =
    count == 0 || (index in 0 until count && count - index <= window)

/** Keep the sequence already opened by the user even if a newly fetched page regroups the grid. */
internal fun extendViewerPhotos(opened: List<PhotoItem>, latest: List<PhotoItem>): List<PhotoItem> {
    val unseen = latest.associateByTo(linkedMapOf(), PhotoItem::viewerIdentity)
    return opened.map { unopened -> unseen.remove(unopened.viewerIdentity()) ?: unopened } + unseen.values
}

internal data class PhotoPageView(
    val items: List<PhotoItem>,
    val hasMore: Boolean,
    val loading: Boolean,
    val error: String?
)

internal class PhotoPageSource(val read: () -> PhotoPageView, val request: (retry: Boolean) -> Unit)

internal val LocalPagedPhotoViewer = staticCompositionLocalOf<((PhotoPageSource, PhotoItem) -> Unit)?> { null }
internal val LocalPhotoGridPageSource = staticCompositionLocalOf<PhotoPageSource?> { null }

@Composable
internal fun rememberPhotoPageSource(
    page: PhotoPageView,
    load: (retry: Boolean) -> Unit
): PhotoPageSource {
    val current = rememberUpdatedState(page)
    val request = rememberUpdatedState(load)
    return remember { PhotoPageSource({ current.value }, { request.value(it) }) }
}

/** One observer per grid or viewer, not one request coroutine per visible tile. */
@Composable
internal fun PrefetchPhotoPage(
    count: Int,
    hasMore: Boolean,
    loading: Boolean,
    error: String?,
    window: Int = PHOTO_GRID_PREFETCH,
    lastVisible: () -> Int,
    load: () -> Unit
) {
    val index = rememberUpdatedState(lastVisible)
    val request = rememberUpdatedState(load)
    LaunchedEffect(count, hasMore, loading, error, window) {
        if (hasMore && !loading && error == null) {
            snapshotFlow { nearPhotoPageEnd(index.value(), count, window) }.first { it }
            request.value()
        }
    }
}
