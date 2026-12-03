package com.synohub.feature.files

import org.junit.Assert.*
import org.junit.Test

class CloudAuthorizationLinkTest {
    @Test fun usesTheActualProviderChallengeNotAnAppHomeAndDoesNotLaunchTwice() {
        val url="https://openapi.baidu.com/device?code=fixture"
        val calls=mutableListOf<Pair<String,Boolean>>()
        assertTrue(routeCloudAuthorization("baidu",url,true){u,app-> calls+=u to app;true})
        assertEquals(listOf(url to true),calls)
    }
    @Test fun fallsBackToTheSameHttpsLinkWhenNoAppHandlesIt() {
        val url="https://pan.quark.cn/open/v1/oauth/agent?session=fixture"
        val calls=mutableListOf<Pair<String,Boolean>>()
        assertTrue(routeCloudAuthorization("quark",url,true){u,app-> calls+=u to app;!app})
        assertEquals(listOf(url to true,url to false),calls)
        calls.clear()
        assertFalse(routeCloudAuthorization("quark",url,false){u,app-> calls+=u to app;false})
        assertEquals(listOf(url to false),calls)
    }
    @Test fun unrelatedUrlsOrProvidersNeverLaunch() {
        listOf("quark" to "https://pan.quark.cn.bad.test/start","quark" to "http://pan.quark.cn/login",
            "baidu" to "https://openapi.baidu.com@else.test/","baidu" to "https://pan.quark.cn/start",
            "mega" to "https://mega.nz/","pikpak" to "https://mypikpak.com/","drive" to "https://drive.google.com/")
            .forEach { (provider,url)-> assertFalse(routeCloudAuthorization(provider,url,true){_,_->error("Unexpected launch")}) }
    }
    @Test fun handoffOnlyToTheNativeClientThatCanTakeTheSpecificUrlOrToTheSameOfficialWebsite() {
        assertEquals("com.quark.clouddrive",cloudAndroidPackage("quark"))
        assertNull(cloudAndroidPackage("baidu")) // Baidu uses a browser Custom Tab, not an App callback.
        assertFalse(cloudAuthorizationUrl("pikpak","https://mypikpak.com.bad.test/drive/activate"))
        assertFalse(cloudAuthorizationUrl("pikpak","https://mypikpak.com/drive/login"))
        assertFalse(cloudAuthorizationUrl("mega-s4","https://mega.nz/fm/s4?redirect=bad"))
        assertFalse(cloudAuthorizationUrl("mega","https://mega.nz/fm/s4"))
        assertFalse(cloudAuthorizationUrl("baidu","https://openapi.baidu.com/"))
        assertFalse(cloudAuthorizationUrl("quark","https://pan.quark.cn/"))
    }
}
