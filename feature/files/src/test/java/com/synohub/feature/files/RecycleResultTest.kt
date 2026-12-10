package com.synohub.feature.files

import kotlinx.serialization.json.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RecycleResultTest {
    private val both=listOf("/home/a","/home/b")
    private fun result(p:String,ok:Boolean)=buildJsonObject { put("path",p);put("ok",ok) }
    @Test fun zeroOrMissingAcknowledgmentsStayPending() {
        assertEquals(both, remainingRecyclePaths(both,listOf(result(both.first(),false))))
        assertEquals(both, remainingRecyclePaths(both,emptyList()))
    }
    @Test fun onlyConfirmedSuccessesAreRemoved() {
        assertEquals(listOf(both.last()),remainingRecyclePaths(both,listOf(result(both.last(),false),result(both.first(),true))))
        assertEquals(emptyList<String>(),remainingRecyclePaths(both,both.map { result(it,true) }))
    }

    @Test fun restoreNotifiesOnlyConfirmedOriginalPathsForRequestedIds() {
        fun row(id: String, path: String, ok: Boolean) = buildJsonObject {
            put("id", id); put("path", path); put("ok", ok)
        }
        assertEquals(setOf("/homes/tester/Photos/a.jpg"), confirmedRestorePaths(listOf("a", "b", "c"), listOf(
            row("a", "/homes/tester/Photos/a.jpg", true),
            row("b", "/home/Photos/b.jpg", false),
            row("c", "", true), row("other", "/home/Photos/unrequested.jpg", true)
        )))
    }

    @Test fun restoringRefreshesTheOpenHomeFolderUnderEitherAlias() {
        val actual = setOf("/homes/tester/Photos/sets/a.jpg")
        assertTrue(showsRestoredPath("/home/Photos/sets", false, actual, "tester"))
        assertTrue(showsRestoredPath("/home/Photos", true, actual, "tester"))
        assertTrue(showsRestoredPath("/homes/tester/Photos/sets", false, setOf("/home/Photos/sets/a.jpg"), "tester"))
        assertFalse(showsRestoredPath("/home/Photos", false, actual, "tester"))
        assertFalse(showsRestoredPath("/home/Photos/sets", false, actual, "another"))
    }
}
