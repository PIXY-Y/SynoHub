package com.synohub.feature.photos

import android.app.Activity
import android.content.Intent
import android.provider.DocumentsContract
import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.core.app.ActivityOptionsCompat
import com.synohub.core.dsm.bi
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class BackupAutoSwitchTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()
    private val tree = DocumentsContract.buildTreeDocumentUri("com.synohub.feature.photos.test.documents", "root")
    private val app get() = ui.activity.application as BackupFixtureApp
    private val owner get() = app.photoBackupAccount()
    private val auto get() = ui.onNodeWithTag("backup-auto-switch")

    private fun withRules(options: BackupOptions, firstPermissionRun:Boolean=false, test: (BackupPrefs) -> Unit) {
        val store = BackupPrefs(app,owner)
        val old = store.options()
        val wasScheduled = periodicBackupScheduled(app,owner)
        val prompts=app.getSharedPreferences("photo_backup_permissions",0)
        val previousPrompts=prompts.all.toMap()
        prompts.edit().clear().putBoolean("notification",!firstPermissionRun).putBoolean("battery",!firstPermissionRun).commit()
        scheduleBackup(app,owner,old.copy(auto=false),false)
        store.save(options)
        try { test(store) } finally {
            scheduleBackup(app,owner,options.copy(auto=false),false)
            store.save(old)
            if(wasScheduled) scheduleBackup(app,owner,old,false)
            val editor=prompts.edit().clear();previousPrompts.forEach{(k,v)->editor.putBoolean(k,v as Boolean)};editor.commit()
        }
    }

    @Test fun switchOnFirstScreenImmediatelySchedulesAndCancelsWithoutSavingOtherEdits() {
        val options = BackupOptions(trees=setOf(tree.toString()),subfolder="switch-fixture",charging=true)
        withRules(options) { store ->
            ui.setContent { MaterialTheme { PhotoBackupScreen() } }
            auto.assertIsDisplayed().assertIsOff()
            ui.onNodeWithText(bi("共享空间","Shared")).performScrollTo().performClick()
            ui.onNodeWithTag("backup-wifi-only").performScrollTo().performClick()
            auto.performScrollTo().performClick()
            ui.waitUntil(8_000) { store.options().auto && periodicBackupScheduled(app,owner) }
            val scheduler=app.getSystemService(android.app.job.JobScheduler::class.java)
            val jobs=scheduler.allPendingJobs.filter { it.extras.getString("owner")==owner }
            assertTrue(jobs.any { !it.isPeriodic && it.isPersisted && it.isRequireCharging && it.extras.getBoolean("automatic") })
            assertTrue(jobs.any { it.isPeriodic && it.intervalMillis==BACKUP_SCAN_INTERVAL_MS })
            ui.waitForIdle()
            auto.assertIsOn()
            assertEquals(options.copy(auto=true),store.options())
            ui.onNodeWithText(bi("有未保存的修改","Unsaved changes"),substring=true).assertExists()
            auto.performClick()
            ui.waitUntil(8_000) { !store.options().auto && !periodicBackupScheduled(app,owner) }
            assertFalse(scheduler.allPendingJobs.any { it.extras.getString("owner")==owner && it.extras.getBoolean("automatic") })
            ui.waitForIdle()
            auto.assertIsOff()
            assertEquals(options,store.options())
        }
    }

    @Test fun firstUseCancellingPickerLeavesOffAndGrantingFolderEnablesActualPeriodicJob() {
        withRules(BackupOptions(charging=true),firstPermissionRun=true) { store ->
            var approve = false
            var launches = 0
            val prompts=mutableListOf<String>()
            val expectNotice=android.os.Build.VERSION.SDK_INT>=33 && app.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)!=android.content.pm.PackageManager.PERMISSION_GRANTED
            val expectBattery=!app.getSystemService(android.os.PowerManager::class.java).isIgnoringBatteryOptimizations(app.packageName)
            val expected=listOfNotNull("notice".takeIf{expectNotice},"battery".takeIf{expectBattery})
            val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION or Intent.FLAG_GRANT_PREFIX_URI_PERMISSION
            val results = object : ActivityResultRegistryOwner {
                override val activityResultRegistry = object : ActivityResultRegistry() {
                    override fun <I, O> onLaunch(requestCode:Int, contract:ActivityResultContract<I,O>, input:I, options:ActivityOptionsCompat?) {
                        if(contract is ActivityResultContracts.RequestPermission){
                            assertEquals(android.Manifest.permission.POST_NOTIFICATIONS,input)
                            prompts+="notice";dispatchResult(requestCode,Activity.RESULT_CANCELED,null);return
                        }
                        if(contract is ActivityResultContracts.StartActivityForResult){
                            val target=input as Intent
                            assertEquals(android.provider.Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,target.action)
                            assertEquals("package:"+app.packageName,target.dataString)
                            prompts+="battery";dispatchResult(requestCode,Activity.RESULT_CANCELED,null);return
                        }
                        check(contract is ActivityResultContracts.OpenDocumentTree)
                        launches++
                        if(approve) {
                            app.grantUriPermission(app.packageName, tree, flags)
                            dispatchResult(requestCode,Activity.RESULT_OK,Intent().setData(tree).setFlags(flags))
                        } else dispatchResult(requestCode,Activity.RESULT_CANCELED,null)
                    }
                }
            }
            try {
                ui.setContent { CompositionLocalProvider(LocalActivityResultRegistryOwner provides results) { MaterialTheme { PhotoBackupScreen() } } }
                fun choose() {
                    auto.assertIsDisplayed().assertIsOff().performClick()
                    ui.onNodeWithText(bi("选择自动备份的来源","Choose a backup source")).assertIsDisplayed()
                    assertFalse(periodicBackupScheduled(app,owner))
                    ui.onNodeWithText(bi("选择文件夹","Choose folder")).performClick()
                }
                choose()
                ui.waitForIdle()
                assertEquals(1,launches)
                assertTrue(store.options().trees.isEmpty())
                assertFalse(periodicBackupScheduled(app,owner))
                assertTrue(prompts.isEmpty())
                approve=true
                choose()
                ui.waitUntil(8_000){periodicBackupScheduled(app,owner) && store.options().auto}
                ui.waitForIdle()
                auto.assertIsOn()
                assertEquals(2,launches)
                assertEquals(setOf(tree.toString()),store.options().trees)
                assertEquals(expected,prompts)
                auto.performClick()
                ui.waitUntil(8_000){!store.options().auto}
                auto.performClick()
                ui.waitUntil(8_000){store.options().auto && periodicBackupScheduled(app,owner)}
                ui.waitForIdle();assertEquals("Do not reprompt after declining",expected,prompts)
            } finally {
                if(app.contentResolver.persistedUriPermissions.any{it.uri==tree})
                    app.contentResolver.releasePersistableUriPermission(tree,Intent.FLAG_GRANT_READ_URI_PERMISSION)
                app.revokeUriPermission(tree,Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        }
    }
}
