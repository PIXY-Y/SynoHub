package com.synohub.core.dsm

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

class UploadNameConflictTest {
    private val exists = DsmException.fromCode(1805, "SYNO.FileStation.Upload")

    @Test fun renameCanCollideAgainAndOnlyExplicitOverwriteReplaces() = runTest {
        val attempts = mutableListOf<Pair<String,Boolean?>>()
        val asked = mutableListOf<String>()
        val stored = resolveUploadName("a.jpg", ask = {
            asked += it
            if (it == "a.jpg") UploadNameChoice.Rename("b.jpg") else UploadNameChoice.Overwrite
        }) { name, mode -> attempts += name to mode; if (mode != true) throw exists }
        assertEquals("b.jpg", stored)
        assertEquals(listOf("a.jpg","b.jpg"), asked)
        assertEquals(listOf("a.jpg" to null,"b.jpg" to null,"b.jpg" to true), attempts)
    }

    @Test fun skipDoesNotWriteOrClaimSuccessAndPermissionErrorDoesNotPrompt() = runTest {
        var calls = 0
        val stored = resolveUploadName("a", { UploadNameChoice.Skip }) { _, _ -> calls++
            throw DsmException.fromCode(401,"SYNO.FileStation.Upload",listOf(414)) }
        assertNull(stored); assertEquals(1,calls)
        val denied = DsmException.fromCode(401,"SYNO.FileStation.Upload",listOf(407))
        val actual = runCatching { resolveUploadName("a", { error("unexpected prompt") }) { _,_ -> throw denied } }
        assertSame(denied,actual.exceptionOrNull())
    }

    @Test fun batchSameDestinationNeverOverlapsAndCancelledPromptIsRemoved() = runTest {
        val names = UploadPathLocks()
        val entered = CompletableDeferred<Unit>()
        val finish = CompletableDeferred<Unit>()
        var afterFirst = false
        val first = async { names.withPath("account","/dest/A") { entered.complete(Unit); finish.await(); afterFirst=true } }
        entered.await()
        val second = async { names.withPath("account","/dest/a") { assertTrue(afterFirst) } }
        finish.complete(Unit); awaitAll(first,second)
        val queue = UploadNamePrompts()
        val waiter = async(start=kotlinx.coroutines.CoroutineStart.UNDISPATCHED) { queue.ask("user","/dest","a") }
        assertEquals("a",queue.requests.value.single().name)
        waiter.cancel(); waiter.join()
        assertTrue(queue.requests.value.isEmpty())
        assertTrue(validUploadName("夏天.webp")); assertFalse(validUploadName("../old"))
    }
}
