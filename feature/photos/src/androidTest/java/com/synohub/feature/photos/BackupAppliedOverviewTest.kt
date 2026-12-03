package com.synohub.feature.photos

import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import com.synohub.core.dsm.bi
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class BackupAppliedOverviewTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()

    @Test fun selectWritableFolderOutsidePhotosWithoutTyping() {
        val app=ui.activity.application as BackupFixtureApp
        val store=BackupPrefs(app,app.photoBackupAccount())
        val previous=store.options()
        try {
            val source=android.provider.DocumentsContract.buildTreeDocumentUri("com.synohub.feature.photos.test.documents","second")
            store.save(BackupOptions(trees=setOf(source.toString()),wifi=false))
            app.uploads.clear()
            BackupLedger(app).use { it.writableDatabase.delete("sent","scope=?",arrayOf(app.photoBackupAccount()+"|/Family/Phone")) }
            ui.setContent { MaterialTheme { PhotoBackupScreen() } }
            ui.onNodeWithTag("backup-nas-directory").performScrollTo().performClick()
            val ro=bi("ReadOnly（只读）","ReadOnly (read-only)")
            try {
                ui.waitUntil(8_000){ui.onAllNodesWithText(ro).fetchSemanticsNodes().isNotEmpty()}
            } catch (e: Throwable) {
                val texts=ui.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.Text))
                    .fetchSemanticsNodes().mapNotNull { it.config[SemanticsProperties.Text].joinToString() }
                throw AssertionError("Isolated fixture: request methods="+app.folderCalls+"; texts="+texts,e)
            }
            ui.onNodeWithText(ro).performClick()
            ui.onNodeWithText(bi("选此目录","Use folder")).assertIsNotEnabled()
            ui.onNodeWithText(bi("↑ 上一级","↑ Parent folder")).performClick()
            ui.waitUntil(8_000){ui.onAllNodesWithText("Family").fetchSemanticsNodes().isNotEmpty()}
            ui.onNodeWithText("Family").performClick()
            ui.waitUntil(8_000){ui.onAllNodesWithText("Phone").fetchSemanticsNodes().isNotEmpty()}
            ui.onNodeWithText("Phone").performClick()
            ui.waitUntil(8_000){ui.onAllNodes(hasText(bi("选此目录","Use folder")) and isEnabled()).fetchSemanticsNodes().isNotEmpty()}
            ui.onNodeWithText(bi("选此目录","Use folder")).performClick()
            ui.onNodeWithText(bi("保存设置","Save settings")).performScrollTo().performClick()
            ui.waitUntil(8_000){store.options().nasDirectory=="/Family/Phone"}
            assertEquals("/Family/Phone",store.options().destinationRoot())
            ui.onNodeWithText(bi("存至 NAS 目录 · /Family/Phone","Saves to NAS folder · /Family/Phone")).assertExists()
            val uploadEntered=java.util.concurrent.CountDownLatch(1)
            val allowUpload=java.util.concurrent.CountDownLatch(1)
            app.beforeUpload={uploadEntered.countDown();check(allowUpload.await(20,java.util.concurrent.TimeUnit.SECONDS))}
            ui.onNodeWithText(bi("立即备份","Back up now")).performScrollTo().performClick()
            val jobs=app.getSystemService(android.app.job.JobScheduler::class.java)
            ui.waitUntil(10_000){app.uploads.isNotEmpty()||jobs.allPendingJobs.any{!it.isPeriodic&&it.service.className==PhotoBackupJob::class.java.name}}
            jobs.allPendingJobs.firstOrNull{!it.isPeriodic&&it.service.className==PhotoBackupJob::class.java.name}?.let{
                if(android.os.Build.VERSION.SDK_INT>=34)org.junit.Assert.assertTrue("Explicit transfer must be a user-initiated job",it.isUserInitiated)
                val f=androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().uiAutomation
                    .executeShellCommand("cmd jobscheduler run -f "+app.packageName+" "+it.id)
                android.os.ParcelFileDescriptor.AutoCloseInputStream(f).use{it.readBytes()}
            }
            try {
                org.junit.Assert.assertTrue(uploadEntered.await(12,java.util.concurrent.TimeUnit.SECONDS))
                val activity=ui.activity
                ui.runOnUiThread{org.junit.Assert.assertTrue(activity.moveTaskToBack(true))}
                ui.waitUntil(5_000){!activity.lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED)}
            } finally {allowUpload.countDown()}
            ui.waitUntil(20_000){store.status().state=="done" && app.uploads.size==1}
            org.junit.Assert.assertTrue(app.uploads.single().contains("\r\n\r\n/Family/Phone\r\n"))
            org.junit.Assert.assertTrue(app.uploads.single().contains("existing.jpg"))
        } finally { app.beforeUpload=null;store.save(previous) }
    }

    @Test fun unsavedNetworkAndDestinationMustNotReplaceAppliedOverview() {
        val app = ui.activity.application as BackupFixtureApp
        val store = BackupPrefs(app, app.photoBackupAccount())
        val previous = store.prefs.getString("options", null)
        val applied = BackupOptions(shared = false, subfolder = "QA-only", wifi = true)
        try {
            store.save(applied)
            ui.setContent { MaterialTheme { PhotoBackupScreen() } }
            val prefix = bi("存至 ", "Saves to ")
            val inOverview = hasAnyAncestor(hasTestTag("backup-current-overview"))
            fun visibleDestination() = ui.onNode(inOverview and hasText(prefix, substring = true))
                .fetchSemanticsNode().config[SemanticsProperties.Text].single().text
            val expectedDestination = prefix + bi("个人空间", "Personal Space") + " · /home/Photos/QA-only"
            val sharedDestination = prefix + bi("共享空间", "Shared Space") + " · /photo/QA-only"
            assertEquals(expectedDestination, visibleDestination())

            ui.onNodeWithText(bi("共享空间", "Shared")).performScrollTo().performClick()
            ui.onNodeWithTag("backup-wifi-only").performScrollTo().performClick()
            ui.onNodeWithText(bi("允许使用移动网络或 Wi-Fi 备份", "Allow mobile data and Wi-Fi")).assertExists()
            ui.onNodeWithText("/photo/QA-only").assertExists()
            ui.onNode(inOverview and hasText(prefix, substring = true)).performScrollTo()
            assertEquals("No save/action was requested", applied, store.options())
            assertEquals(expectedDestination, visibleDestination())
            ui.onNode(inOverview and hasText(bi("仅 Wi-Fi", "Wi-Fi only"))).assertExists()
            ui.onNodeWithTag("backup-auto-switch").assertIsOff()
            val dirty = inOverview and hasText(bi("有未保存的修改", "Unsaved changes"), substring = true)
            ui.onNode(dirty).assertExists()

            // Applying with auto off and no source folders submits no transfer.
            ui.onNodeWithText(bi("保存设置", "Save settings")).performScrollTo().performClick()
            ui.waitUntil(10_000) { store.options().shared && !store.options().wifi }
            ui.waitUntil(5_000) { ui.onAllNodes(dirty).fetchSemanticsNodes().isEmpty() }
            assertEquals(sharedDestination, visibleDestination())
            ui.onNode(inOverview and hasText(bi("不限", "Any net"))).assertExists()
        } finally {
            store.prefs.edit().putString("options", previous).commit()
        }
    }
}
