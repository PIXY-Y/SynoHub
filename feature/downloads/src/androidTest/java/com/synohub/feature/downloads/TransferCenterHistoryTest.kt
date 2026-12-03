package com.synohub.feature.downloads

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import com.synohub.core.dsm.*
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import java.util.UUID

class TransferCenterHistoryTest {
    @get:Rule val ui = createComposeRule()

    @Test fun cloudHistoryStaysClearedAfterPollingAndReopeningWithoutClearingNas() {
        // This library test runs in its own package; no production profile, task or NAS connection.
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val profile = object : ProfileRepository {
            override val profileFlow = MutableStateFlow<ServerProfile?>(null)
            override fun load(): ServerProfile? = null
            override fun save(profile: ServerProfile) = error("Offline test")
            override fun clear() = error("Offline test")
        }
        val registry = DsmApiRegistry()
        val sessions = DsmSessionManager(profile, registry, { error("Offline test") }, { error("Offline test") })
        val client = DsmClient(registry, sessions, { error("Offline test") }, { error("Offline test") })
        fun newManager() = TransferManager(context, client, OperationTaskCenter.onDevice(context))
        val owner = UUID.randomUUID().toString()
        val scope = "nas-drive:$owner:copy"
        val other = "nas-drive:other-$owner:copy"
        val manager = newManager()
        fun row(m: TransferManager, key: String, status: TransferStatus, name: String, queue: String = scope) {
            m.operations.upsertRemote("$queue:$key", OperationSource.CLOUD_GATEWAY, name, "test", null, null, null, status)
        }
        val nas = manager.operations.begin(OperationSource.ARCHIVE, "Fixture NAS archive", "test")
        manager.operations.complete(nas, "test")
        row(manager, "a", TransferStatus.COMPLETED, "Fixture cloud completed")
        row(manager, "b", TransferStatus.RUNNING, "Fixture cloud active")
        val section = mutableStateOf(TransferSection.NAS)
        ui.setContent {
            MaterialTheme { TransfersScreen(manager, section.value, { section.value = it }) }
        }
        ui.onNodeWithText("Fixture NAS archive").assertIsDisplayed()
        ui.onNodeWithText("Fixture cloud completed").assertDoesNotExist()
        ui.onNodeWithText(bi("网盘传输", "Cloud transfers")).performClick()
        ui.onNodeWithText("Fixture cloud completed").assertIsDisplayed()
        ui.onNodeWithText(bi("清理记录", "Clear history")).performClick()
        ui.runOnIdle { row(manager, "a", TransferStatus.COMPLETED, "Fixture cloud completed") }
        ui.onNodeWithText("Fixture cloud completed").assertDoesNotExist()
        ui.onNodeWithText("Fixture cloud active").assertIsDisplayed()
        ui.runOnIdle { row(manager, "c", TransferStatus.COMPLETED, "Fixture cloud new") }
        ui.onNodeWithText("Fixture cloud new").assertIsDisplayed()
        ui.onNodeWithContentDescription(bi("移除记录", "Remove record")).performClick()
        ui.onNodeWithText(bi("NAS 上传/下载", "NAS transfers")).performClick()
        ui.onNodeWithText("Fixture NAS archive").assertIsDisplayed()

        // Re-create the real preferences-backed ledger, as on a new application start.
        val reopened = newManager()
        row(reopened, "a", TransferStatus.COMPLETED, "Fixture cloud completed")
        row(reopened, "c", TransferStatus.COMPLETED, "Fixture cloud new")
        row(reopened, "b", TransferStatus.RUNNING, "Fixture cloud active")
        row(reopened, "a", TransferStatus.COMPLETED, "Fixture other NAS", other)
        assertEquals(setOf("$scope:b", "$other:a"), reopened.tasks.value.map { it.id }.toSet())
    }
}
