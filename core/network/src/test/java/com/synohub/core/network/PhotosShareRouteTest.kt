package com.synohub.core.network

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PhotosShareRouteTest {
    private val network = NetworkConfig(lanHost = "192.168.55.11", lanPort = 5000,
        easyTier = EasyTierConfig(enabled = true, networkName = "fixture", nasVirtualIp = "10.55.0.11", nasPort = 5000))
    private val receivedBase = "http://127.0.0.1:19422"

    @Test fun twoIndependentForwardsAndOneCanonicalLink() {
        val path = "/mo/sharing/family42?lang=zh%2DTW#photo=7"
        val link = network.photoShareLink("http://127.0.0.1:15120", "https://vendor.invalid$path")
        assertEquals("http://10.55.0.11:5000$path", link)
        assertEquals("$receivedBase$path", network.openPhotoShareLink(receivedBase, link!!))
        assertEquals("http://192.168.55.11:5000$path", network.openPhotoShareLink("http://192.168.55.11:5000", link))
    }

    @Test fun recognizedRequestAndVendorLaunchPassphraseOpenWithoutDsmSession() {
        for (path in listOf("/mo/request/abc", "/photos/mo/sharing/abc/", "/?launchApp=SYNO.Foto.Sharing.AppInstance&passphrase=abc#/")) {
            assertEquals("$receivedBase$path", network.openPhotoShareLink(receivedBase, "http://192.168.55.11:5000$path"))
        }
    }

    @Test fun unrelatedHostsApiPathsAndLoginCredentialsAreNeverRebased() {
        for (link in listOf("http://elsewhere.invalid:5000/mo/sharing/x", "http://10.55.0.11:5001/mo/sharing/x",
            "http://me:pw@10.55.0.11:5000/mo/sharing/x", "http://10.55.0.11:5000/webapi/entry.cgi",
            "http://10.55.0.11:5000/mo/sharing/x?_sid=private", "http://127.0.0.1:15120/mo/sharing/x")) {
            assertNull(network.openPhotoShareLink(receivedBase, link))
        }
    }
}
