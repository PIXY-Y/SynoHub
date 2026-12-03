package com.synohub.ui

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import com.synohub.core.dsm.*
import com.synohub.ui.theme.ThemeMode
import com.synohub.ui.theme.ThemeModeMenuButton
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class LiveLanguageSwitchTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()

    @Test fun appearanceMenuChangesTheCurrentScreenWithoutLosingItsDraft() {
        val store = AppLanguageStore(ui.activity)
        val original = store.languageFlow.value
        try {
            ui.runOnIdle { store.setLanguage(AppLanguage.ZH) }
            ui.setContent {
                val mode by store.languageFlow.collectAsState()
                Column {
                    ThemeModeMenuButton(ThemeMode.SYSTEM, {}, appLanguage = mode, onChangeLanguage = store::setLanguage)
                    DraftField()
                }
            }
            ui.onNode(hasSetTextAction()).performTextInput("test-folder")
            ui.onNodeWithContentDescription("外观与语言").performClick()
            ui.onNodeWithText("English").performClick()
            ui.onNodeWithText("Destination").assertExists()
            ui.onNodeWithText("test-folder").assertExists()
            ui.runOnIdle { assertEquals(AppLanguage.EN, AppLanguageStore(ui.activity).languageFlow.value) }
            ui.onNodeWithContentDescription("Theme & Language").performClick()
            ui.onNodeWithText("中文").performClick()
            ui.onNodeWithText("目标位置").assertExists()
            ui.onNodeWithText("test-folder").assertExists()
        } finally {
            ui.runOnIdle { store.setLanguage(original) }
        }
    }
}

@Composable
private fun DraftField() {
    var value by remember { mutableStateOf("") }
    OutlinedTextField(value, { value = it }, label = { Text(bi("目标位置", "Destination")) })
}
