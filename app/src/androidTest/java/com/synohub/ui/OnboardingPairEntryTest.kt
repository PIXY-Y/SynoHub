package com.synohub.ui

import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import com.synohub.core.dsm.*
import com.synohub.core.network.EasyTierConfig
import com.synohub.core.network.RoutePreference
import com.synohub.ui.login.OnboardingSetupSteps
import com.synohub.ui.theme.ThemeMode
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class OnboardingPairEntryTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()

    @Test fun newNasCanPairWithoutBlockingLanOrReplacingManualSettings() {
        val profile = mutableStateOf(ServerProfile())
        val detecting = mutableStateOf(true)
        var installClicks = 0
        var nextClicks = 0
        ui.setContent { MaterialTheme {
            OnboardingSetupSteps(
                step=2, profile=profile.value, isDetectingEasyTier=detecting.value, easyTierDetectStatus=null,
                onSelectNetworkMode={profile.value=profile.value.copy(routePreference=it)}, onRetryEasyTierDetect={},
                onInstallAndPair={installClicks++}, onPasteEasyTierConfig={null}, themeMode=ThemeMode.SYSTEM,
                onChangeThemeMode={}, visualStyle=VisualStyle.CLASSIC, onChangeVisualStyle={}, glassOpacity=.5f,
                onChangeGlassOpacity={}, appLanguage=AppLanguage.SYSTEM, onChangeLanguage={},
                onPrevStep={}, onNextStep={nextClicks++}, onFinish={}
            )
        } }
        val pair = ui.onNodeWithText(bi("一键安装并配对","Install and pair"))
        pair.performScrollTo().performClick()
        ui.runOnIdle { assertEquals(1, installClicks) }
        ui.onNodeWithText(bi("纯局域网使用","LAN Only")).performScrollTo().performClick()
        pair.assertDoesNotExist()
        ui.onNodeWithText(bi("下一步","Continue")).assertIsEnabled().performClick()
        ui.runOnIdle {
            assertEquals(1, nextClicks)
            detecting.value=false
            profile.value=ServerProfile(easyTier=EasyTierConfig(networkName="existing-manual"))
        }
        pair.assertDoesNotExist()
        ui.onNodeWithText(bi("手动粘贴配置","Paste config")).assertExists()
        ui.runOnIdle { profile.value=profile.value.copy(easyTier=EasyTierConfig(enabled=true,networkName="existing",nasVirtualIp="10.1.1.1")) }
        pair.assertDoesNotExist()
        ui.onNodeWithText(bi("EasyTier 已配置就绪：existing (10.1.1.1)","EasyTier ready: existing (10.1.1.1)")).assertExists()
    }
}
