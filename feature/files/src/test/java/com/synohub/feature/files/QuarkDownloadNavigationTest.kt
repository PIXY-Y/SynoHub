package com.synohub.feature.files

import com.synohub.feature.files.QuarkNavigationAction.*
import org.junit.Assert.*
import org.junit.Test

class QuarkDownloadNavigationTest {
    private val landing = "https://h5.sm.cn/blm/mobile-entry-97/index?from=pan"

    @Test fun knownWebAndAppDownloadRoutesAreRecognized() {
        listOf(landing, "https://pan.quark.cn/download", "https://pan.quark.cn/download/android",
            "quark://pan/home", "intent://pan.quark.cn/#Intent;end",
            "market://details?id=com.quark.clouddrive", "market://details?referrer=pan&id=com.quark.clouddrive"
        ).forEach { assertTrue(it, isQuarkMobileDownloadRedirect(it)) }
    }

    @Test fun loginQueriesFileNamesAndLookalikeHostsAreNotDownloadRoutes() {
        listOf(QUARK_PAN_HOME_URL, "https://passport.quark.cn/login?return=mobile-entry",
            "https://pan.quark.cn/s/example.apk", "https://pan.quark.cn/s/abc?filename=example.apk",
            "https://pan.quark.cn/s/abc#/download", "https://pan.quark.cn/downloaded",
            "https://login.sm.cn/account", "https://h5.sm.cn/something-else/mobile-entry-97",
            "https://notquark.cn/download", "https://pan.quark.cn.example.com/download",
            "https://pan.quark.cn@outside.example/download", "https://h5.sm.cn:8443/blm/mobile-entry-97/index",
            "https://passport.quark.cn/login?id=com.quark.clouddrive",
            "market://details?id=another.app", "market://details?referrer=id=com.quark.clouddrive",
            "quark://oauth/callback", "intent://unrelated.example/#Intent;end"
        ).forEach { assertFalse(it, isQuarkMobileDownloadRedirect(it)) }
    }

    @Test fun persistentTopLevelRedirectStopsUntilTheUserRetries() {
        val nav = QuarkDownloadNavigation()
        assertEquals(ALLOW, nav.navigate(QUARK_PAN_HOME_URL, true))
        assertEquals(RETURN_HOME, nav.navigate(landing, true))
        assertEquals(ALLOW, nav.navigate(QUARK_PAN_HOME_URL, true))
        assertEquals(PAUSE, nav.navigate(landing, true))
        repeat(4) {
            assertEquals(BLOCK, nav.navigate(QUARK_PAN_HOME_URL, true))
            assertEquals(BLOCK, nav.navigate(landing, true))
        }
        assertTrue(nav.paused)
        nav.retry()
        assertFalse(nav.paused)
        assertEquals(ALLOW, nav.navigate(QUARK_PAN_HOME_URL, true))
        assertEquals(RETURN_HOME, nav.navigate(landing, true))
        assertEquals(ALLOW, nav.navigate("https://pan.quark.cn/login?next=mobile-entry", true))
        assertEquals(PAUSE, nav.navigate(landing, true))
    }

    @Test fun subframesAndUnrelatedAppIntentsCannotMoveTheMainPageOrSpendItsRetry() {
        val nav = QuarkDownloadNavigation()
        repeat(4) { assertEquals(ALLOW, nav.navigate(landing, false)) }
        assertEquals(BLOCK, nav.navigate("market://details?id=another.app", true))
        assertEquals(BLOCK, nav.navigate("intent://unrelated.example/#Intent;end", true))
        assertEquals(ALLOW, nav.navigate("https://passport.quark.cn/login", false))
        assertEquals(RETURN_HOME, nav.navigate(landing, true))
        assertFalse(nav.paused)
    }

    @Test fun knownWebLoginOriginCanNavigateWithoutSpendingRecovery() {
        val nav = QuarkDownloadNavigation()
        listOf(QUARK_PAN_HOME_URL, "https://PAN.QUARK.CN:443/list", "https://pan.quark.cn/s/photo.apk",
            "https://pan.quark.cn/login?next=https%3A%2F%2Fh5.sm.cn%2Fblm%2Fmobile-entry-97",
            "https://pan.quark.cn/list#/download").forEach { assertEquals(it, ALLOW, nav.navigate(it, true)) }
        assertEquals(RETURN_HOME, nav.navigate(landing, true))
    }

    @Test fun offsiteAndNonWebMainNavigationsStayPutWithoutSpendingRecovery() {
        val nav = QuarkDownloadNavigation()
        listOf("https://h5.sm.cn/new-mobile/", "https://outside.example/app",
            "https://m.quark.cn/landing", "https://pan.quark.cn.example.org/",
            "https://pan.quark.cn@outside.example/", "https://outside.example@pan.quark.cn/",
            "https://pan.quark.cn:8443/", "http://pan.quark.cn/", "//pan.quark.cn/",
            "custom://app/download", "file:///download", "data:text/plain,download",
            "about:blank", "not a URL").forEach { assertEquals(it, BLOCK, nav.navigate(it, true)) }
        // Cross-origin login elements still load inside the web page; none take over the main frame.
        assertEquals(ALLOW, nav.navigate("https://passport.quark.cn/login", false))
        assertEquals(ALLOW, nav.navigate("https://cdn.example/qr-widget", false))
        assertEquals(ALLOW, nav.navigate(QUARK_PAN_HOME_URL, true))
        assertEquals(RETURN_HOME, nav.navigate(landing, true))
        assertFalse(nav.paused)
    }
}
