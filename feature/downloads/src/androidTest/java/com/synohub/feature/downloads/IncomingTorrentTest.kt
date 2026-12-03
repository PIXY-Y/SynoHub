package com.synohub.feature.downloads

import android.net.Uri
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import com.synohub.core.dsm.*
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class IncomingTorrentTest {
    @get:Rule val ui=createComposeRule()
    private fun localRepo(): BtPackageRepository {
        val profiles=object:ProfileRepository {
            override val profileFlow=MutableStateFlow<ServerProfile?>(null)
            override fun load():ServerProfile?=null
            override fun save(profile:ServerProfile)=Unit
            override fun clear()=Unit
        }
        val reg=DsmApiRegistry()
        val sessions=DsmSessionManager(profiles,reg,{error("No NAS calls expected")},{error("No NAS calls expected")})
        return BtPackageRepository(DsmClient(reg,sessions,{error("No NAS calls expected")},{error("No NAS calls expected")}))
    }

    @Test fun externalSeedRequiresDirectoryAndManualSubmit() {
        val repo=localRepo()
        var chosen:String?=null
        var sent=0
        var closed=0
        val sample=IncomingTorrent(Uri.parse("content://fixture/seed"),"selected.torrent",27)
        ui.setContent { MaterialTheme { BtTaskDialog(repo,true,{closed++},{sent++},sample,onDefaultChosen={chosen=it}) { _,_,pick,close ->
            androidx.compose.foundation.layout.Column {
                TextButton(onClick=close){Text("Back from folder picker")}
                TextButton(onClick={pick("/fixture/BT")}){Text("Pick fixture BT")}
            }
        } } }
        val submit=bi("提交给 NAS","Submit to NAS")
        ui.onNodeWithText("Back from folder picker").performClick()
        ui.onNodeWithText(sample.name).assertIsDisplayed()
        ui.onNodeWithText(submit).assertIsNotEnabled()
        ui.onNodeWithText(bi("选择目录","Choose folder"),substring=true).performClick()
        ui.onNodeWithText("Pick fixture BT").performClick()
        ui.onNodeWithText("/fixture/BT",substring=true).assertIsDisplayed()
        ui.onNodeWithText(submit).assertIsEnabled()
        ui.onNodeWithText(bi("取消","Cancel")).performClick()
        ui.runOnIdle { assertEquals(0,sent);assertEquals(1,closed);assertEquals("/fixture/BT",chosen) }
    }

    @Test fun existingDefaultCanBeOverriddenWithoutChangingAccountDefault() {
        val repo=localRepo()
        var saved=0
        ui.setContent { MaterialTheme {
            BtTaskDialog(repo, true, {}, {}, defaultDownloads="/fixture/default", onDefaultChosen={ saved++ }) { initial, all, pick, _ ->
                check(all && initial == "/fixture/default")
                TextButton(onClick={pick("/another-share/tmp")}){Text("Temporary target")}
            }
        } }
        ui.onNodeWithText("/fixture/default",substring=true).performClick()
        ui.onNodeWithText("Temporary target").performClick()
        ui.onNodeWithText("/another-share/tmp",substring=true).assertIsDisplayed()
        ui.runOnIdle { assertEquals(0,saved) }
    }

    @Test fun folderPreferencesSurviveReopenAndArePartitionedByAccount() {
        val ctx=androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext
        val key=java.util.UUID.randomUUID().toString()
        val prefs=BtFolderPreferences(ctx)
        val a="test-nas/account-a/$key";val b="test-nas/account-b/$key"
        try {
            assertEquals(null,prefs.get(a))
            prefs.set(a,"/video/BT");prefs.set(b,"/home/Downloads")
            assertEquals("/video/BT",BtFolderPreferences(ctx).get(a))
            prefs.set(a,"/media/New");assertEquals("/media/New",prefs.get(a))
            prefs.set(a,null);assertEquals(null,prefs.get(a));assertEquals("/home/Downloads",prefs.get(b))
        } finally { prefs.set(a,null);prefs.set(b,null) }
    }
}
