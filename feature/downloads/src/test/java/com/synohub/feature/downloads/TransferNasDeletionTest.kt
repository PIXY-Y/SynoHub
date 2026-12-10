package com.synohub.feature.downloads

import com.synohub.core.dsm.OperationSource
import com.synohub.core.dsm.TransferDirection
import com.synohub.core.dsm.TransferStatus
import com.synohub.core.dsm.TransferTask
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TransferNasDeletionTest {

    private class FakeRemovalOps : TransferRemovalOps {
        val log = mutableListOf<String>()
        override suspend fun discardCheckpoint(id: String) { log += "discardCheckpoint:$id" }
        override suspend fun controlRemote(id: String, action: String) { log += "controlRemote:$id:$action" }
        override fun removeRemoteTask(id: String) { log += "removeRemoteTask:$id" }
        override suspend fun removeWithDownloadedCopy(task: TransferTask) { log += "removeWithDownloadedCopy:${task.id}" }
        override fun remove(id: String) { log += "remove:$id" }
    }

    @Test fun completedPhoneUploadDeleteOutputFollowsRecycleSetting() = runBlocking {
        val task = TransferTask(
            id = "up-1",
            name = "movie.mp4",
            direction = TransferDirection.UPLOAD,
            totalBytes = 100L,
            transferredBytes = 100L,
            rateBytesPerSec = null,
            status = TransferStatus.COMPLETED,
            savedLocation = "/video/movie.mp4",
            source = OperationSource.FILES,
            canDeleteNasOutput = true,
            nasOutputPaths = listOf("/video/movie.mp4")
        )

        val opsRecycle = FakeRemovalOps()
        val deletedRecycle = mutableListOf<Pair<List<String>, Boolean>>()
        executeTransferRowRemoval(
            row = task,
            deleteOutput = true,
            ops = opsRecycle,
            nasOutputDeleter = NasOutputDeleteHandler(
                recycleEnabled = true,
                deletePaths = { paths, useRecycle -> deletedRecycle += paths to useRecycle }
            )
        )
        assertEquals(listOf(listOf("/video/movie.mp4") to true), deletedRecycle)
        assertEquals(listOf("remove:up-1"), opsRecycle.log)

        val opsPerm = FakeRemovalOps()
        val deletedPerm = mutableListOf<Pair<List<String>, Boolean>>()
        executeTransferRowRemoval(
            row = task,
            deleteOutput = true,
            ops = opsPerm,
            nasOutputDeleter = NasOutputDeleteHandler(
                recycleEnabled = false,
                deletePaths = { paths, useRecycle -> deletedPerm += paths to useRecycle }
            )
        )
        assertEquals(listOf(listOf("/video/movie.mp4") to false), deletedPerm)
        assertEquals(listOf("remove:up-1"), opsPerm.log)

        val opsKeep = FakeRemovalOps()
        val deletedKeep = mutableListOf<Pair<List<String>, Boolean>>()
        executeTransferRowRemoval(
            row = task,
            deleteOutput = false,
            ops = opsKeep,
            nasOutputDeleter = NasOutputDeleteHandler(
                recycleEnabled = false,
                deletePaths = { paths, useRecycle -> deletedKeep += paths to useRecycle }
            )
        )
        assertTrue(deletedKeep.isEmpty())
        assertEquals(listOf("remove:up-1"), opsKeep.log)
    }

    @Test fun completedCloudDownloadHonorsRecycleOrPermanentDelete() = runBlocking {
        val task = TransferTask(
            id = "nas-drive:acct:copy:dsmx-1",
            name = "doc.pdf",
            direction = TransferDirection.DOWNLOAD,
            totalBytes = 50L,
            transferredBytes = 50L,
            rateBytesPerSec = null,
            status = TransferStatus.COMPLETED,
            savedLocation = "",
            source = OperationSource.CLOUD_GATEWAY,
            isRemote = true,
            canDeleteNasOutput = true,
            canDiscardRemote = true,
            nasOutputPaths = listOf("/home/Downloads/夸克网盘/doc.pdf")
        )

        // Recycle ON -> trashes NAS path via FileRecycleClient path and discards job record
        val opsRecycle = FakeRemovalOps()
        val deletedRecycle = mutableListOf<Pair<List<String>, Boolean>>()
        executeTransferRowRemoval(
            row = task,
            deleteOutput = true,
            ops = opsRecycle,
            nasOutputDeleter = NasOutputDeleteHandler(
                recycleEnabled = true,
                deletePaths = { paths, useRecycle -> deletedRecycle += paths to useRecycle }
            )
        )
        assertEquals(listOf(listOf("/home/Downloads/夸克网盘/doc.pdf") to true), deletedRecycle)
        assertEquals(
            listOf("controlRemote:nas-drive:acct:copy:dsmx-1:discard", "remove:nas-drive:acct:copy:dsmx-1"),
            opsRecycle.log
        )

        // Recycle OFF -> delegates verified permanent deletion to remote delete_output & notifies
        val opsPerm = FakeRemovalOps()
        val notified = mutableListOf<List<String>>()
        executeTransferRowRemoval(
            row = task,
            deleteOutput = true,
            ops = opsPerm,
            nasOutputDeleter = NasOutputDeleteHandler(
                recycleEnabled = false,
                deletePaths = { _, _ -> error("Should use verified remote delete_output when recycle is off") },
                onPermanentPathsRemoved = { notified += it }
            )
        )
        assertEquals(listOf(listOf("/home/Downloads/夸克网盘/doc.pdf")), notified)
        assertEquals(
            listOf(
                "controlRemote:nas-drive:acct:copy:dsmx-1:delete_output",
                "controlRemote:nas-drive:acct:copy:dsmx-1:discard",
                "remove:nas-drive:acct:copy:dsmx-1"
            ),
            opsPerm.log
        )
    }

    @Test fun legacyCloudDownloadWithoutRecordedPathThrowsWhenRecycleEnabledInsteadOfPermanentDelete() = runBlocking {
        val legacyTask = TransferTask(
            id = "nas-drive:acct:copy:legacy",
            name = "old.zip",
            direction = TransferDirection.DOWNLOAD,
            totalBytes = 50L,
            transferredBytes = 50L,
            rateBytesPerSec = null,
            status = TransferStatus.COMPLETED,
            savedLocation = "",
            source = OperationSource.CLOUD_GATEWAY,
            isRemote = true,
            canDeleteNasOutput = true,
            nasOutputPaths = emptyList()
        )
        val ops = FakeRemovalOps()
        val res = runCatching {
            executeTransferRowRemoval(
                row = legacyTask,
                deleteOutput = true,
                ops = ops,
                nasOutputDeleter = NasOutputDeleteHandler(recycleEnabled = true, deletePaths = { _, _ -> })
            )
        }
        assertTrue(res.isFailure)
        assertTrue(ops.log.isEmpty())
    }

    @Test fun pausedResumableCloudDownloadRecyclesOnlyCommittedOutputsAndDiscardsPartials() = runBlocking {
        val pausedResumable = TransferTask(
            id = "nas-drive:acct:copy:partial-1",
            name = "album",
            direction = TransferDirection.DOWNLOAD,
            totalBytes = 500L,
            transferredBytes = 120L,
            rateBytesPerSec = null,
            status = TransferStatus.PAUSED,
            savedLocation = "",
            source = OperationSource.CLOUD_GATEWAY,
            isRemote = true,
            canDeleteNasOutput = true,
            canResumeRemote = true,
            canDiscardRemote = true,
            nasOutputPaths = listOf("/photo/album/first.jpg")
        )

        val opsDelete = FakeRemovalOps()
        val trashed = mutableListOf<Pair<List<String>, Boolean>>()
        executeTransferRowRemoval(
            row = pausedResumable,
            deleteOutput = true,
            ops = opsDelete,
            nasOutputDeleter = NasOutputDeleteHandler(
                recycleEnabled = true,
                deletePaths = { paths, useRecycle -> trashed += paths to useRecycle }
            )
        )
        assertEquals(listOf(listOf("/photo/album/first.jpg") to true), trashed)
        assertEquals(
            listOf(
                "controlRemote:nas-drive:acct:copy:partial-1:discard",
                "removeRemoteTask:nas-drive:acct:copy:partial-1"
            ),
            opsDelete.log
        )

        val opsKeepCommitted = FakeRemovalOps()
        val kept = mutableListOf<Pair<List<String>, Boolean>>()
        executeTransferRowRemoval(
            row = pausedResumable,
            deleteOutput = false,
            ops = opsKeepCommitted,
            nasOutputDeleter = NasOutputDeleteHandler(
                recycleEnabled = true,
                deletePaths = { paths, useRecycle -> kept += paths to useRecycle }
            )
        )
        assertTrue(kept.isEmpty())
        assertEquals(
            listOf(
                "controlRemote:nas-drive:acct:copy:partial-1:discard",
                "removeRemoteTask:nas-drive:acct:copy:partial-1"
            ),
            opsKeepCommitted.log
        )
    }

    @Test fun pausedLocalResumableUploadDiscardsCheckpointWithoutTouchingRecycleBin() = runBlocking {
        val pausedUpload = TransferTask(
            id = "local-up-1",
            name = "video.mov",
            direction = TransferDirection.UPLOAD,
            totalBytes = 1000L,
            transferredBytes = 400L,
            rateBytesPerSec = null,
            status = TransferStatus.PAUSED,
            savedLocation = "/home/Videos/video.mov",
            source = OperationSource.FILES,
            hasUploadCheckpoint = true
        )
        val ops = FakeRemovalOps()
        var recycleCalled = false
        executeTransferRowRemoval(
            row = pausedUpload,
            deleteOutput = true,
            ops = ops,
            nasOutputDeleter = NasOutputDeleteHandler(
                recycleEnabled = true,
                deletePaths = { _, _ -> recycleCalled = true }
            )
        )
        assertTrue(!recycleCalled)
        assertEquals(listOf("discardCheckpoint:local-up-1"), ops.log)
    }
}
