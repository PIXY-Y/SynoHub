package com.synohub.feature.photos

import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import com.synohub.core.dsm.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class PhotoLanguageSwitchTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()

    private fun withChinese(block: () -> Unit) {
        val previous = AppLocale.language.value
        val oldSystem = if (AppLocale.isEnglish) "en" else "zh"
        ui.runOnIdle { AppLocale.update(AppLanguage.ZH) }
        try { block() } finally { ui.runOnIdle { AppLocale.update(previous, oldSystem) } }
    }

    @Test fun switchingLanguageWhileRenamingKeepsTheOpenDialogAndDraft() = withChinese {
        // Renaming does not query a destination folder; any network access fails this test.
        val profiles = object : ProfileRepository {
            override val profileFlow = MutableStateFlow<ServerProfile?>(null)
            override fun load() = profileFlow.value
            override fun clear() = Unit
            override fun save(profile: ServerProfile) = Unit
        }
        val registry = DsmApiRegistry()
        val noHttp = { error("No NAS access is needed for an open rename dialog") }
        val url = { "https://fixture.invalid" }
        val repo = PhotosRepository(DsmClient(registry, DsmSessionManager(profiles, registry, url, noHttp), url, noHttp))
        ui.setContent {
            MaterialTheme {
                LibraryActionDialog(repo, LibraryAction.RENAME, LibraryEntry(PhotoSpace.SHARED, 12, "original.webp", false), {}, {})
            }
        }
        ui.onNodeWithText("重命名").assertIsDisplayed()
        ui.onNode(hasSetTextAction()).performTextReplacement("edited.webp")
        ui.runOnIdle { AppLocale.update(AppLanguage.EN) }
        ui.onNodeWithText("Rename").assertIsDisplayed()
        ui.onNodeWithText("Cancel").assertIsDisplayed()
        ui.onNodeWithText("edited.webp").assertIsDisplayed()
        ui.runOnIdle { AppLocale.update(AppLanguage.ZH) }
        ui.onNodeWithText("重命名").assertIsDisplayed()
        ui.onNodeWithText("edited.webp").assertIsDisplayed()
    }

    @Test fun cachedDiscoveryGroupAndTimelinePhotoSwitchWithoutNewNasData() = withChinese {
        val group = parseDiscoveryGroups(Json.parseToJsonElement("""{"list":[{"id":7,"name":""}]}""").jsonObject, DiscoveryCategory.PEOPLE).single()
        val photo = PhotoItem(1, "example.webp", 0, 86400L, "photo", "", 0, PhotoSpace.SHARED)
        assertEquals("未命名人物 #7", group.title)
        assertEquals("1970年01月02日", photo.dateGroupLabel())
        assertEquals("相机", quickLabels["camera"])
        ui.runOnIdle { AppLocale.update(AppLanguage.EN) }
        assertEquals("Unnamed person #7", group.title)
        assertEquals("Jan 2, 1970", photo.dateGroupLabel())
        assertEquals("Camera", quickLabels["camera"])
        assertEquals("Shared Space", PhotoSpace.SHARED.label)
        assertEquals("/photo", PhotoSpace.SHARED.uploadFolder)
        assertEquals("SynoHub 共同收藏", SHARED_FAVORITE_TAG)
    }
}

