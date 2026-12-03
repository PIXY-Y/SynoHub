package com.synohub.feature.files

import android.content.ActivityNotFoundException
import android.content.ContextWrapper
import android.content.Intent
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test

class BaiduVerificationTabTest {
    @Test fun defaultBrowserTabShowsTheExactBaiduOriginAndFallsBackIfThatBrowserGoesAway() {
        val real=InstrumentationRegistry.getInstrumentation().targetContext
        val url="https://openapi.baidu.com/device"
        val browser=real.baiduVerificationTabPackage(url)
        assertNotNull("This Android 16 test image includes Chrome Custom Tabs",browser)
        var loseBrowser=false
        val calls=mutableListOf<Intent>()
        val capture=object:ContextWrapper(real){
            override fun startActivity(intent:Intent) {
                calls+=intent
                if(loseBrowser && intent.hasExtra(CLOUD_TAB_SESSION))throw ActivityNotFoundException("closed")
            }
        }
        assertTrue(capture.openCloudAuthorization("baidu",url))
        val first=calls.single()
        assertEquals(Intent.ACTION_VIEW,first.action);assertEquals(url,first.data.toString())
        assertEquals(browser,first.`package`);assertTrue(first.hasExtra(CLOUD_TAB_SESSION))
        assertNotNull(real.packageManager.resolveActivity(first,0))
        calls.clear();loseBrowser=true
        assertTrue(capture.openCloudAuthorization("baidu",url))
        assertEquals(2,calls.size);assertEquals(url,calls.last().data.toString())
        assertFalse(calls.last().hasExtra(CLOUD_TAB_SESSION));assertNull(calls.last().`package`)
        calls.clear();assertFalse(capture.openCloudAuthorization("baidu","https://other.invalid/device"))
        assertTrue(calls.isEmpty())
    }
}
