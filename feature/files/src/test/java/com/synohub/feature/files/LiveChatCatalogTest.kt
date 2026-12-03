package com.synohub.feature.files

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

/** Public Download Center and CDN HEAD only. Never reaches DSM and cannot install anything. */
class LiveChatCatalogTest {
    @Test fun ds225RealOfficialReadOnlyLookup()= runBlocking {
        assumeTrue(System.getenv("SYNOHUB_VERIFY_PUBLIC_CHAT")=="1")
        val row=requireNotNull(downloadCenterChat(DcTarget("DS225+","7.4",90080),null))
        assertTrue(row.fromDownloadCenter && row.isOfficial && row.canInstall)
        assertEquals("Chat",row.id); assertEquals("x86_64",row.platform);assertTrue(row.size>0)
        assertTrue(row.sha256.isEmpty());println("Verified Chat ${row.version} (${row.platform}, ${row.size} bytes); official Download Center+CDN HEAD")
    }
}
