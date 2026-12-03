package com.synohub.feature.files

import org.junit.Assert.*
import org.junit.Test

class CloudNasUploadTest {
    private val flow = DriveTransfer(false,currentCloud="/SynoHub/24/百度网盘/资料")
    @Test fun sourceUsesFileStationHomeAndChineseSharesWithoutLocalMount() {
        val selected = dsmUploadSelection(flow,listOf("/home/Photos/相片.jpg","/共享资料/年度/目录","/home/Photos/附件.pdf"))
        assertEquals(flow.currentCloud,selected.currentCloud)
        assertEquals(DriveBatch("/home/Photos",listOf("相片.jpg","附件.pdf")),selected.batch)
        assertEquals(listOf(DriveBatch("/共享资料/年度",listOf("目录"))),selected.otherBatches)
        assertEquals("copy_from_dsm",dsmUploadAction("copy"))
        listOf("list","mkdir").forEach { assertEquals(it,dsmUploadAction(it)) }
    }
    @Test fun rootAndConflictingBasenamesAreRejectedBeforeQueuingAnyTransfer() {
        listOf(listOf("/home"),listOf("/home/a","/共享资料/年度/a")).forEach {
            assertTrue(runCatching { dsmUploadSelection(flow,it) }.isFailure)
        }
    }
}
