package com.synohub.feature.files

import java.io.File
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

// Optional read-only distribution test. Fixture contains only the public file metadata chosen by DSM,
// no DSM address, credential or session. Never constructs a DsmClient or submits an installation.
class LiveOfficialChatSpkTest {
    @get:Rule val cache=TemporaryFolder()
    @Test fun onlyDownloadsTheChatServerSelectedByDsmOnConfirmation()=runBlocking {
        val path=System.getenv("SYNOHUB_VERIFY_CHAT_SPK") ?: "";assumeTrue(path.isNotBlank())
        val info=Json.parseToJsonElement(File(path).readText(Charsets.UTF_8).removePrefix("\uFEFF")).jsonObject
        fun value(k:String)=info[k]?.jsonPrimitive?.content.orEmpty()
        assertEquals("Chat",value("id"));val size=value("size").toLong()
        val link=value("url").ifBlank{value("link")}
        assertTrue(cache.root.listFiles()!!.isEmpty())
        stageOfficialSpk(cache.root,link,size,value("md5"),sha256=value("sha256")){file ->
            assertEquals(size,file.length());assertEquals(1,cache.root.listFiles()!!.size)
            println("Verified real DSM-selected Chat ${value("version")} / ${value("platform")}: $size bytes, SHA256 ${value("sha256")}. No install.")
        }
        assertTrue(cache.root.listFiles()!!.isEmpty())
    }
}
