package com.synohub.ui

import androidx.activity.ComponentActivity
import androidx.compose.material3.Text
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import com.synohub.SynoHubApp
import com.synohub.core.dsm.AppLanguage
import com.synohub.core.dsm.ServerProfile
import com.synohub.core.dsm.bi
import com.synohub.ui.theme.ThemeMode
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class DockSmokeTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()

    @Test fun easyTierUplinkIsAnIndependentOptInSwitch() {
        val direct = mutableStateOf(false)
        ui.setContent { EasyTierDirectUplinkToggle(direct.value, { direct.value = it }) }
        val toggle = ui.onNode(
            SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Switch) and
                hasText(bi("仅 EasyTier 直走 Wi-Fi 或移动数据", "Use Wi-Fi or mobile data for EasyTier only"))
        )
        toggle.assertIsOff().performClick().assertIsOn()
        toggle.performClick().assertIsOff()
    }

    @Test fun workspaceLogoutRequiresConfirmation() {
        val app = ui.activity.application as SynoHubApp
        var logoutCalls = 0
        ui.setContent {
            MainScreen(
                container = app.container, profile = ServerProfile(name = "Workspace QA", username = "fixture"),
                sessionKey = "workspace-logout-test", themeMode = ThemeMode.LIGHT, onChangeThemeMode = {},
                appLanguage = AppLanguage.SYSTEM, onChangeLanguage = {}, syncBannerMessage = null,
                isDetectingEasyTier = false, easyTierDetectStatus = null, onConsumeSyncBanner = {},
                onAutoDetectEasyTier = {}, onChangeRoutePreference = {}, onDirectUplinkChange = {}, onRedetectRoute = {}, onEditServer = {},
                onLogout = { logoutCalls++ }, cloudSyncContent = { _, _ -> }, accountsContent = {}
            )
        }
        val signOut = bi("退出登录", "Sign Out")
        val question = bi("确认退出登录？", "Sign Out?")
        ui.onNode(hasContentDescription("工作台") and SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button)).performClick()
        ui.onNodeWithText(signOut).assertIsDisplayed().performClick()
        ui.onNodeWithText(question).assertIsDisplayed()
        ui.onNodeWithText(bi("取消", "Cancel")).performClick()
        ui.onNodeWithText(question).assertDoesNotExist()
        ui.runOnIdle { assertEquals(0, logoutCalls) }
        ui.onNodeWithText(signOut).assertIsDisplayed().performClick()
        ui.onNode(hasText(signOut) and hasAnyAncestor(isDialog())).performClick()
        ui.runOnIdle { assertEquals(1, logoutCalls) }
    }

    @Test fun replaceHomeMoveSaveReloadLaunchUnpinnedAndRestoreOffline() {
        val app = ui.activity.application as SynoHubApp
        val prefs = app.getSharedPreferences("synohub_dock", 0)
        val previous = prefs.getString("order", null)
        prefs.edit().remove("order").commit()
        try {
            val instance = mutableIntStateOf(0)
            ui.setContent {
                key(instance.intValue) {
                    MainScreen(
                        container = app.container, profile = ServerProfile(name = "Dock QA"), sessionKey = "dock-test",
                        themeMode = ThemeMode.LIGHT, onChangeThemeMode = {}, appLanguage = AppLanguage.SYSTEM,
                        onChangeLanguage = {}, syncBannerMessage = null, isDetectingEasyTier = false,
                        easyTierDetectStatus = null, onConsumeSyncBanner = {}, onAutoDetectEasyTier = {},
                        onChangeRoutePreference = {}, onDirectUplinkChange = {}, onRedetectRoute = {}, onEditServer = {}, onLogout = {},
                        cloudSyncContent = { _, _ -> Text("Cloud sync destination") }, accountsContent = { Text("Accounts destination") }
                    )
                }
            }
            val tabRole = SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab)
            fun tab(t: MainTab) = ui.onNode(tabRole and hasText(t.displayLabel()))
            fun dialogText(text: String) = ui.onNode(hasText(text) and hasAnyAncestor(isDialog()))
            fun edit() {
                ui.onNodeWithContentDescription("工作台").performClick()
                ui.onNodeWithText(bi("照片备份", "Backup")).assertDoesNotExist()
                ui.onNodeWithText(MainTab.TRANSFERS.displayLabel()).assertDoesNotExist()
                ui.onNodeWithText(bi("编辑 Dock", "Edit Dock")).performClick()
                dialogText(bi("照片备份", "Backup")).assertDoesNotExist()
                dialogText(MainTab.TRANSFERS.displayLabel()).assertDoesNotExist()
            }
            fun save() = dialogText(bi("保存", "Save")).performClick()

            tab(MainTab.DASHBOARD).assertIsSelected()
            tab(MainTab.FILES).assertExists()
            tab(MainTab.PHOTOS).assertExists()
            tab(MainTab.CHAT).assertDoesNotExist()
            ui.onNodeWithContentDescription(bi("传输中心", "Transfer center")).performClick()
            ui.onNodeWithText(bi("NAS 上传/下载", "NAS transfers")).assertIsSelected()
            ui.onNodeWithText(bi("网盘传输", "Cloud transfers")).performClick().assertIsSelected()
            ui.onNodeWithContentDescription(bi("传输中心", "Transfer center")).assertDoesNotExist()
            ui.runOnIdle { ui.activity.onBackPressedDispatcher.onBackPressed() }
            tab(MainTab.DASHBOARD).assertIsSelected()
            edit()
            dialogText(MainTab.DASHBOARD.displayLabel()).performClick()
            dialogText(MainTab.ACCOUNTS.displayLabel()).performScrollTo().performClick()
            ui.onNodeWithContentDescription(bi("上移", "Move up") + " " + MainTab.FILES.displayLabel()).performClick()
            save()
            assertEquals("FILES,ACCOUNTS,PHOTOS", prefs.getString("order", null))
            ui.runOnIdle { instance.intValue++ }
            tab(MainTab.FILES).assertIsSelected()
            tab(MainTab.DASHBOARD).assertDoesNotExist()
            tab(MainTab.ACCOUNTS).performClick()
            ui.onNodeWithText("Accounts destination").assertIsDisplayed()

            ui.onNodeWithContentDescription("工作台").performClick()
            ui.onNodeWithText(MainTab.DASHBOARD.displayLabel()).performClick()
            ui.onNodeWithText("Dock QA").assertIsDisplayed()
            ui.runOnIdle { ui.activity.onBackPressedDispatcher.onBackPressed() }
            ui.onNodeWithText(bi("编辑 Dock", "Edit Dock")).performClick()
            dialogText(bi("恢复默认", "Restore defaults")).performScrollTo().performClick()
            save()
            ui.runOnIdle { instance.intValue++ }
            tab(MainTab.DASHBOARD).assertIsSelected()
            tab(MainTab.ACCOUNTS).assertDoesNotExist()
            assertEquals(DockLayout.DEFAULT.encode(), prefs.getString("order", null))
        } finally {
            prefs.edit().putString("order", previous).commit()
        }
    }
}
