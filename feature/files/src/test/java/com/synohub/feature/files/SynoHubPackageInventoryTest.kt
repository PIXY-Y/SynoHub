package com.synohub.feature.files

import org.junit.Assert.*
import org.junit.Test

class SynoHubPackageInventoryTest{
    @Test fun freshNasShowsAllFourBundledWithoutInventingInstallations(){
        val rows=synoHubInventory(emptyList(),false);assertEquals(4,rows.size)
        assertEquals(NasInstallPackage.entries.map{it.id}.toSet(),rows.map{it.id}.toSet())
        assertTrue(rows.all{isSynoHubPackage(it.id) && !it.isOfficial && !it.canInstall && it.status=="non_installed" && it.installedVersion==null})
        assertTrue(rows.map{it.name}.any{it=="SynoHub 网盘互传"})
        assertTrue(synoHubInventory(emptyList(),true).any{it.name=="SynoHub Recycle Bin"})
    }
    @Test fun installedPreviewAndUnrecognizedPackagesKeepTheirDsmInfo(){
        val preview=DsmMarketPackage("SynoHubOpenList","old label","4.2.11-preview",installedVersion="4.2.11-preview",status="stopped",isBeta=true,description="prior release")
        val legacy=DsmMarketPackage("SynoHubLabs","Historical add-on","0.0.8",installedVersion="0.0.8",status="broken")
        val official=DsmMarketPackage("Chat","Synology Chat","2.4.9",installedVersion="2.4.9",status="run",isOfficial=true)
        val all=synoHubInventory(listOf(preview.copy(installedVersion=null),preview,legacy,official),false)
        val seen=all.single{it.id==preview.id}
        assertEquals(preview.installedVersion,seen.installedVersion);assertEquals("stopped",seen.status);assertTrue(seen.isBeta)
        assertFalse(seen.canUpdate);assertEquals("prior release",seen.description)
        assertTrue(legacy in all && official in all);assertFalse(isSynoHubPackage(legacy.id));assertEquals(4,all.count{isSynoHubPackage(it.id)})
    }
    @Test fun statusAndUpgradeAreIndependent(){
        val old=DsmMarketPackage("SynoHubConnect","Connect","0.1.0-1",installedVersion="0.1.0-1",status="start_failed",startable=false)
        val result=synoHubInventory(listOf(old),true).single{it.id==old.id}
        assertTrue(result.canUpdate);assertEquals("start_failed",result.status);assertEquals(old.installedVersion,result.installedVersion);assertEquals(false,result.startable)
    }
}
