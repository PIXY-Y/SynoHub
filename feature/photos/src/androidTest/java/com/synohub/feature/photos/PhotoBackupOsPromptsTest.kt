package com.synohub.feature.photos

import android.Manifest
import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.PowerManager
import android.os.SystemClock
import android.provider.DocumentsContract
import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

/** Clean installation of the isolated photos APK, without adb install -g. No production permissions are touched. */
@SdkSuppress(minSdkVersion = 33)
class PhotoBackupOsPromptsTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()

    @Test fun enablingBackupReallyOpensAndroidNotificationThenBatteryDialogs() {
        val app = ui.activity.application as BackupFixtureApp
        val prefs = BackupPrefs(app, app.photoBackupAccount())
        val old = prefs.options()
        val promptFlags = app.getSharedPreferences("photo_backup_permissions", Context.MODE_PRIVATE)
        val tree = DocumentsContract.buildTreeDocumentUri("com.synohub.feature.photos.test.documents", "root").toString()
        assertEquals(PackageManager.PERMISSION_DENIED, app.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS))
        val power = app.getSystemService(PowerManager::class.java)
        assertFalse("Requires a non-exempt isolated fixture", power.isIgnoringBatteryOptimizations(app.packageName))
        val automation = InstrumentationRegistry.getInstrumentation().uiAutomation
        fun waitForPackage(description:String, expected: (String) -> Boolean) {
            var pkg = ""
            val until = SystemClock.elapsedRealtime() + 12_000
            while (SystemClock.elapsedRealtime() < until) {
                pkg = automation.rootInActiveWindow?.packageName?.toString().orEmpty()
                if (expected(pkg)) return
                SystemClock.sleep(100)
            }
            fail("Expected $description system window; last window belongs to $pkg")
        }
        scheduleBackup(app, app.photoBackupAccount(), old.copy(auto = false), false)
        promptFlags.edit().clear().commit()
        prefs.save(BackupOptions(trees = setOf(tree), charging = true))
        try {
            ui.setContent { MaterialTheme { PhotoBackupScreen() } }
            ui.onNodeWithTag("backup-auto-switch").performClick()
            // Drive Compose frames while reading settings: the DB save and follow-up recomposition happen after the click.
            ui.waitUntil(12_000) { prefs.options().auto && promptFlags.getBoolean("notification", false) }
            waitForPackage("notification permission controller") { it.endsWith(".permissioncontroller") || it.endsWith(".packageinstaller") }
            assertTrue(automation.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK))
            ui.waitUntil(12_000) { promptFlags.getBoolean("battery", false) }
            waitForPackage("battery optimization request") { it == "com.android.settings" }
            assertTrue(automation.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK))
            waitForPackage("return to SynoHub") { it == app.packageName }
            assertTrue(prefs.options().auto)
            assertTrue(periodicBackupScheduled(app, app.photoBackupAccount()))
            assertFalse(power.isIgnoringBatteryOptimizations(app.packageName))
        } finally {
            scheduleBackup(app, app.photoBackupAccount(), old.copy(auto = false), false)
            prefs.save(old)
            promptFlags.edit().clear().commit()
        }
    }
}
