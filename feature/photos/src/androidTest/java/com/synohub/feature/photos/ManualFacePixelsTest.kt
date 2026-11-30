package com.synohub.feature.photos

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream

@RunWith(AndroidJUnit4::class)
class ManualFacePixelsTest {
    @Test fun previewAndUploadedJpegCoverOnlyTheSelectedPartOfTheUprightFixture() {
        val source=Bitmap.createBitmap(800,400,Bitmap.Config.ARGB_8888)
        source.eraseColor(Color.BLUE)
        Canvas(source).drawRect(400f,0f,800f,400f,Paint().apply{color=Color.GREEN})
        val crop=cropFace(source,FaceBox(.5f,0f,1f,1f))
        assertEquals(256,crop.width);assertEquals(256,crop.height)
        assertEquals(Color.GREEN,crop.getPixel(2,2))
        val bytes=ByteArrayOutputStream().use { assertTrue(crop.compress(Bitmap.CompressFormat.JPEG,92,it));it.toByteArray() }
        val jpg=BitmapFactory.decodeByteArray(bytes,0,bytes.size)
        assertEquals(256,jpg.width);assertEquals(256,jpg.height)
        val pixel=jpg.getPixel(120,200)
        assertTrue(Color.green(pixel)>240 && Color.blue(pixel)<10 && Color.red(pixel)<10)
    }
}
