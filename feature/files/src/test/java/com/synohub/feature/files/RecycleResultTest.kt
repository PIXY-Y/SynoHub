package com.synohub.feature.files

import kotlinx.serialization.json.*
import org.junit.Assert.assertEquals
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
}
