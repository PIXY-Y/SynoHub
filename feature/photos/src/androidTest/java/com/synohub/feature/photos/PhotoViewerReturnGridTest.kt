package com.synohub.feature.photos

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.MutableSharedFlow
import org.junit.Rule
import org.junit.Test

class PhotoViewerReturnGridTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()

    @Test fun gridShowsLastViewedPhotoEvenWhenOriginalTapWasAtTheOtherEnd() {
        val photos = (100L downTo 1).map { PhotoItem(it, "$it.jpg", 1, 1, "photo", "", 0, PhotoSpace.PERSONAL) }
        val returns = MutableSharedFlow<PhotoItem>(extraBufferCapacity = 1)
        ui.setContent {
            CompositionLocalProvider(LocalPhotoViewerReturn provides returns) {
                LazyVerticalGrid(GridCells.Fixed(2), Modifier.height(180.dp),
                    state = photoReturnGrid { target -> photoReturnIndex(photos, target) { it } }) {
                    items(photos.size) { i -> Text(photos[i].filename, Modifier.height(60.dp)) }
                }
            }
        }
        ui.onNodeWithText("100.jpg").assertIsDisplayed()
        ui.onNodeWithText("3.jpg").assertDoesNotExist()
        ui.runOnIdle { returns.tryEmit(photos.first { it.id == 3L }) }
        ui.onNodeWithText("3.jpg").assertIsDisplayed()
    }
}
