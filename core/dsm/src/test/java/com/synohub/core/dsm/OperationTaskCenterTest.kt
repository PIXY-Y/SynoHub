package com.synohub.core.dsm

import org.junit.Assert.*
import org.junit.Test

class OperationTaskCenterTest {
    @Test fun stagesUseMeasuredTotalsOnlyAndConfirmedTerminalStateIsPreserved() {
        val c = OperationTaskCenter()
        val id = c.begin(OperationSource.ARCHIVE, "test.7z", "submit")
        assertNull(c.tasks.value.single().progress)
        c.report(id, "compress", progress = .35f)
        assertEquals(.35f, c.tasks.value.single().progress!!, 0f)
        c.report(id, "finishing")
        assertNull(c.tasks.value.single().progress)
        c.complete(id, "created")
        c.fail(id, "late")
        assertEquals(TransferStatus.COMPLETED, c.tasks.value.single().status)
        assertEquals(1f, c.tasks.value.single().progress!!, 0f)
    }
    @Test fun copiedBytesDoNotConfirmACloudProviderHandoffOrAFailedTask() {
        val c = OperationTaskCenter()
        val id = c.begin(OperationSource.CLOUD_UPLOAD, "file", "copy")
        c.report(id, "copy", doneBytes = 42, totalBytes = 84)
        assertEquals(.5f, c.tasks.value.single().progress!!, 0f)
        c.handoff(id, "provider owns upload")
        val other = c.begin(OperationSource.CLOUD_DOWNLOAD, "file", "import")
        c.fail(other, "not found")
        assertEquals("not found", c.tasks.value.first().errorMessage)
        assertEquals(listOf(TransferStatus.FAILED, TransferStatus.HANDED_OFF), c.tasks.value.map { it.status })
        assertFalse(c.tasks.value.any { it.isActive || it.status == TransferStatus.COMPLETED })
    }
    @Test fun pollingReusesRemoteIdentityAndServerCanResolveAnUnknownOutcome() {
        val c = OperationTaskCenter()
        fun record(state: TransferStatus, done: Long?) =
            c.upsertRemote("account:job1", OperationSource.CLOUD_DOWNLOAD, "sample", "status", null, done, 600, state)
        record(TransferStatus.RUNNING, 150)
        assertEquals(.25f, c.tasks.value.single().progress!!, 0f)
        record(TransferStatus.UNCONFIRMED, null)
        record(TransferStatus.COMPLETED, 600)
        assertEquals(TransferStatus.COMPLETED, c.tasks.value.single().status)
    }
    @Test fun multipartByteCountsReflectEachPayloadReadWithoutDoubleCounting() {
        val bytes = ByteArray(4099) { it.toByte() }
        var nanos = 0L
        val counts = mutableListOf<Long>()
        val stream = progressInputStream(bytes.inputStream(), { nanos }) { done, _ -> counts += done }
        stream.use {
            nanos += 250_000_000
            it.read()
            nanos += 250_000_000
            it.read(ByteArray(1000))
            it.readBytes()
        }
        assertEquals(listOf(1L, 1001L, 4099L), counts)
    }
}
