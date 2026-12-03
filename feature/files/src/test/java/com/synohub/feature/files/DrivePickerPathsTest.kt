package com.synohub.feature.files

import kotlinx.serialization.json.*
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.async
import kotlinx.coroutines.yield
import org.junit.Assert.*
import org.junit.Test

class DrivePickerPathsTest{
    private val nas=listOf(DriveRoot("Inbox","/NAS"),DriveRoot("Extra","/shares/archive"))
    private val clouds=listOf(DriveRoot("First","/SynoHub/8/A"),DriveRoot("Second","/SynoHub/8/B"))
    @Test fun remembersPerAccountAndDirectionAndRejectsRemovedMounts(){
        assertNotEquals(driveDestinationKey("u1",true),driveDestinationKey("u2",true))
        assertNotEquals(driveDestinationKey("u1",true),driveDestinationKey("u1",false))
        assertEquals("/shares/archive/music",startDriveFolder(nas,"","/shares/archive/music"))
        assertEquals("",startDriveFolder(nas,"","/NAS-private/some-folder"))
        assertEquals("",startDriveFolder(clouds,"","/SynoHub/8/deleted"))
        assertEquals("/NAS",startDriveFolder(nas.take(1),"","/old-share"))
    }
    @Test fun explicitCloudDirectoryWinsForUploadFromNas(){
        assertEquals("/SynoHub/8/B/current",startDriveFolder(clouds,"/SynoHub/8/B/current","/SynoHub/8/A/previous"))
        assertEquals("/SynoHub/8/A/previous",startDriveFolder(clouds,"/removed","/SynoHub/8/A/previous"))
    }
    @Test fun selectedFilesAndDirectoriesTravelTogetherAsOneControlMessage(){
        val j=driveCopyBody(DriveBatch("/NAS/音乐",listOf("track.ogg","disc 2")),"/SynoHub/8/B/items")
        assertEquals(setOf("dir","destination","names"),j.keys)
        assertEquals(listOf("track.ogg","disc 2"),j.getValue("names").jsonArray.map{it.jsonPrimitive.content})
        assertEquals("/SynoHub/8/B/items",j.getValue("destination").jsonPrimitive.content)
    }
    @Test fun knownDriverIdsHaveStableFoldersIndependentOfLanguageOrMountAlias(){
        val expected=mapOf("Quark" to "夸克网盘","BaiduNetdisk" to "百度网盘","AliyundriveOpen" to "阿里云盘","115 Open" to "115网盘","WebDav" to "WebDAV","Onedrive" to "OneDrive","GoogleDrive" to "Google Drive")
        expected.forEach{(driver,folder)->assertEquals(folder,driveDownloadFolder(driver))}
        assertNull(driveDownloadFolder("Personal alias"))
    }
    @Test fun preexistingProviderFolderOnSecondPageIsReused()=runBlocking {
        val calls= mutableListOf<String>();val batch=DriveBatch("/cloud/A",listOf("x","y"))
        val jobs=submitDriveCopy(batch,"/NAS/2026","WebDAV"){op,q->
            calls+=op
            when(op){
                "list"->{
                    val page=q.getValue("page").jsonPrimitive.int
                    if(page==1) Json.parseToJsonElement("""{"content":[],"total":81}""")
                    else Json.parseToJsonElement("""{"content":[{"name":"WebDAV","is_dir":true,"size":0}],"total":81}""")
                }
                "copy"->{assertEquals(driveCopyBody(batch,"/NAS/2026/WebDAV"),q);JsonPrimitive(2)}
                else->error("Unexpected $op")
            }
        }
        assertEquals(listOf("list","list","copy"),calls);assertEquals(2,jobs)
    }
    @Test fun mountPrefersDedicatedShareAndKeepsPermissionErrorsVisible()=runBlocking {
        val shares=listOf(DriveRoot("Team","/NAS/team"),DriveRoot("SynoHubDrive","/NAS"))
        val calls=mutableListOf<String>()
        val folders=MountedDriveFolders("fixture",{false},{})
        val folder=folders.prepareMountedDriveFolder("BaiduNetdisk",shares){op,q->
            calls+=op;assertEquals("/NAS",q.getValue("dir").jsonPrimitive.content)
            if(op=="list")Json.parseToJsonElement("""{"total":0,"content":[]}""")
            else{assertEquals("百度网盘",q.getValue("name").jsonPrimitive.content);JsonPrimitive(true)}
        }
        assertEquals(listOf("list","mkdir"),calls);assertEquals("SynoHubDrive/百度网盘",folder)
        assertTrue(runCatching{folders.prepareMountedDriveFolder("Quark",emptyList()){_,_->throw AssertionError("Unexpected request")}}.exceptionOrNull() is IllegalStateException)
        assertEquals("Permission denied",runCatching{folders.prepareMountedDriveFolder("Quark",shares){_,_->error("Permission denied")}}.exceptionOrNull()?.message)
    }
    @Test fun backfillAndNewMountShareOneMarkerPerOwnerRootAndDriver()=runBlocking {
        val saved=mutableSetOf<String>()
        fun store(owner:String)=MountedDriveFolders(owner,saved::contains){saved+=it}
        val folders=store("account@nas")
        val root=listOf(DriveRoot("Team","/NAS/team"))
        var requests=0
        val existing:suspend (String,JsonObject)->JsonElement={op,_->
            assertEquals("list",op);requests++;yield()
            Json.parseToJsonElement("""{"total":2,"content":[{"name":"夸克网盘","is_dir":true,"size":0},{"name":"百度网盘","is_dir":true,"size":0}]}""")
        }
        val backfill=async{folders.prepareMountedDriveFolder("Quark",root,existing)}
        val added=async{folders.prepareMountedDriveFolder("Quark",root,existing)}
        assertEquals(setOf("Team/夸克网盘",null),setOf(backfill.await(),added.await()))
        assertNull(store("account@nas").prepareMountedDriveFolder("Quark",root){_,_->error("Do not re-create a moved folder")})
        assertEquals(1,requests)
        assertNotNull(store("other@nas").prepareMountedDriveFolder("Quark",root,existing))
        assertNotNull(folders.prepareMountedDriveFolder("Quark",listOf(DriveRoot("New","/NAS/new")),existing))
        assertNotNull(folders.prepareMountedDriveFolder("BaiduNetdisk",root,existing))
        assertEquals(4,requests)
    }
    @Test fun conflictingFileAndMkdirPermissionErrorDoNotStartCopy()=runBlocking {
        for(conflict in listOf(true,false)){
            val calls= mutableListOf<String>()
            val error=runCatching{submitDriveCopy(DriveBatch("/a",listOf("x")),"/NAS","网盘"){op,_->
                calls+=op
                when(op){
                    "list"->Json.parseToJsonElement(if(conflict)"""{"total":1,"content":[{"name":"网盘","is_dir":false,"size":0}]}""" else """{"total":0,"content":[]}""")
                    "mkdir"->error("Permission denied")
                    else->error("Unexpected $op")
                }
            }}.exceptionOrNull()
            assertNotNull(error)
            assertEquals(if(conflict)listOf("list") else listOf("list","mkdir"),calls)
            if(!conflict)assertEquals("Permission denied",error!!.message)
        }
    }
}
