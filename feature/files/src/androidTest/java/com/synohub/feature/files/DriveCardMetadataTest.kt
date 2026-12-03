package com.synohub.feature.files

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import com.synohub.core.dsm.bi
import kotlinx.serialization.json.*
import org.junit.Rule
import org.junit.Test

class DriveCardMetadataTest {
    @get:Rule val ui = createComposeRule()

    @Test fun actualAccountAndQuotaAreShownAndOnlyPaidPlanReceivesItsProvidersBadge() {
        val provider = mutableStateOf("Quark")
        val result = mutableStateOf(DriveCardMetadata.from(Json.parseToJsonElement(
            """{"account":"fixture account","membership":"SUPER_VIP","used_bytes":0,"total_bytes":1024}"""
        ).jsonObject))
        val supported = mutableStateOf(true)
        ui.setContent {
            MaterialTheme { Column {
                DriveProviderMark(provider.value)
                DriveAccountDetails(provider.value, result.value, supported.value, true)
            } }
        }
        ui.onNodeWithContentDescription(bi("夸克网盘", "Quark")).assertIsDisplayed()
        ui.onNodeWithText(bi("账号：fixture account", "Account: fixture account")).assertIsDisplayed()
        ui.onNodeWithText(bi("已用 0 B / 总量 1.0 KB", "Used 0 B / Total 1.0 KB")).assertIsDisplayed()
        ui.onNodeWithTag("cloud-vip-badge").assertIsDisplayed()
        ui.onNodeWithText(bi("夸克网盘 · SUPER_VIP", "Quark · SUPER_VIP")).assertIsDisplayed()
        ui.runOnIdle { provider.value="BaiduNetdisk"; result.value=DriveCardMetadata(membership="FREE") }
        ui.onNodeWithTag("cloud-vip-badge").assertDoesNotExist()
        ui.onNodeWithText(bi("会员：普通用户", "Membership: Free")).assertIsDisplayed()
        ui.runOnIdle { provider.value="115 Open"; result.value=DriveCardMetadata(membership="EXPIRED") }
        ui.onNodeWithTag("cloud-vip-badge").assertDoesNotExist()
        ui.onNodeWithText(bi("会员：已过期", "Membership: Expired")).assertIsDisplayed()
        ui.runOnIdle { result.value=DriveCardMetadata() }
        ui.onNodeWithText(bi("账号：未提供", "Account: Not provided")).assertIsDisplayed()
        ui.onNodeWithText(bi("会员：未提供", "Membership: Not provided")).assertIsDisplayed()
        ui.onNodeWithTag("cloud-vip-badge").assertDoesNotExist()
        ui.runOnIdle { supported.value=false }
        ui.onNodeWithText(bi("在「NAS 套件」中更新后可查看账户和容量", "Update in NAS packages to see account and storage")).assertIsDisplayed()
    }
}
