package com.synohub.core.dsm

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RemoteHistoryTest {
    private fun OperationTaskCenter.poll(id: String, state: TransferStatus, source: OperationSource = OperationSource.CLOUD_GATEWAY) =
        upsertRemote(id, source, "sample", "", null, null, null, state)

    @Test fun clearedRecordsStayGoneAcrossPollsRouteChangesAndProcessRestart() {
        var persisted = emptySet<String>()
        fun ledger() = OperationTaskCenter({ persisted }, { persisted = it })
        var center = ledger()
        val scope = "nas-drive:accountA:copy"
        val cleared = "$scope:job-1"
        center.poll(cleared, TransferStatus.COMPLETED)
        center.dismissFinished { it.id == cleared }
        assertTrue(center.tasks.value.isEmpty())
        repeat(3) { center.poll(cleared, TransferStatus.COMPLETED) }
        assertTrue("poll restored a cleared task", center.tasks.value.isEmpty())
        center.pruneRemoteQueue(scope, emptySet())
        center = ledger()
        center.poll(cleared, TransferStatus.COMPLETED)
        center.poll("$scope:job-2", TransferStatus.COMPLETED)
        center.poll("nas-drive:accountB:copy:job-1", TransferStatus.COMPLETED)
        assertEquals(setOf("$scope:job-2", "nas-drive:accountB:copy:job-1"), center.tasks.value.map { it.id }.toSet())
    }

    @Test fun clearingCloudKeepsNasAndUnfinishedJobsAndDoesNotPersistLocalIds() {
        var persisted = emptySet<String>()
        val center = OperationTaskCenter({ persisted }, { persisted = it })
        val states = TransferStatus.entries
        states.forEach { center.poll("cloud:account:${it.name}", it, OperationSource.CLOUD_UPLOAD) }
        val local = center.begin(OperationSource.CLOUD_UPLOAD, "local", "")
        center.complete(local, "done")
        center.poll("synohubbt:account:1", TransferStatus.COMPLETED, OperationSource.BT)
        center.dismissFinished { it.source == OperationSource.CLOUD_UPLOAD }
        states.forEach { center.poll("cloud:account:${it.name}", it, OperationSource.CLOUD_UPLOAD) }
        assertEquals(setOf(TransferStatus.RUNNING, TransferStatus.QUEUED, TransferStatus.PAUSED, TransferStatus.UNCONFIRMED),
            center.tasks.value.filter { it.source == OperationSource.CLOUD_UPLOAD }.map { it.status }.toSet())
        assertTrue(center.tasks.value.any { it.source == OperationSource.BT })
        assertFalse(local in persisted)
    }

    @Test fun realRetryOfDismissedJobIsVisibleAgain() {
        val center = OperationTaskCenter()
        val id = "nas-drive:acct:copy:x"
        center.poll(id, TransferStatus.FAILED)
        center.dismissFinished { it.id == id }
        center.poll(id, TransferStatus.FAILED)
        assertTrue(center.tasks.value.isEmpty())
        center.poll(id, TransferStatus.RUNNING)
        center.poll(id, TransferStatus.COMPLETED)
        assertEquals(id, center.tasks.value.single().id)
    }
}
