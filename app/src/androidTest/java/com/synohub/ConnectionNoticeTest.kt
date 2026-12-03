package com.synohub

import android.content.Context
import android.content.Intent
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import com.synohub.core.network.ConnectionState
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test

class ConnectionNoticeTest {
    @get:Rule val compose = createEmptyComposeRule()
    @Test fun coldStartChecksConsentDeclineDoesNotPersistAndAcceptanceSurvivesRelaunch() {
        val ctx=InstrumentationRegistry.getInstrumentation().targetContext
        assumeTrue(ctx.packageName.endsWith(".logoutqa"))
        val prefs=ctx.getSharedPreferences("connection_notice",Context.MODE_PRIVATE)
        prefs.edit().clear().commit()
        val launcher=Intent(ctx,MainActivity::class.java).setAction(Intent.ACTION_MAIN).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        try {
            ActivityScenario.launch<MainActivity>(launcher).use { first ->
                compose.onNodeWithTag("notice-continue").assertIsNotEnabled()
                compose.onNodeWithTag("notice-checkbox").assertIsOff()
                first.onActivity {
                    assertNull(it.incoming); assertEquals(ConnectionState.Disconnected,(it.application as SynoHubApp).container.router.state.value)
                    assertNull((it.application as SynoHubApp).photoBackupAccount())
                }
                compose.onNodeWithTag("notice-decline").performClick()
            }
            assertFalse(ConnectionNotice.accepted(ctx))
            ActivityScenario.launch<MainActivity>(launcher).use {
                compose.onNodeWithTag("notice-checkbox").performClick().assertIsOn()
                compose.onNodeWithTag("notice-continue").assertIsEnabled().performClick()
                compose.waitForIdle()
                assertTrue(ConnectionNotice.accepted(ctx))
                compose.onNodeWithTag("notice-checkbox").assertDoesNotExist()
            }
            ActivityScenario.launch<MainActivity>(launcher).use {
                compose.onNodeWithTag("notice-continue").assertDoesNotExist()
            }
        } finally { prefs.edit().clear().commit() }
    }
}
