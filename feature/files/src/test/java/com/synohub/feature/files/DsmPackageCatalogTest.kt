package com.synohub.feature.files

import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class DsmPackageCatalogTest {
    private fun obj(s:String)=Json.parseToJsonElement(s).jsonObject
    private val cdn="https://global.synologydownload.com/download/Package/spk/pkg.spk"
    private fun remote(id:String,ver:String="2.0-2",src:String="syno",url:String=cdn)="""{"id":"$id","version":"$ver","source":"$src","dname":"display","link":"$url","size":22,"md5":"aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa","sha256":"bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb"}"""
    private val local=obj("""{"packages":[{"id":"A","name":"local A","version":"1.0-1","additional":{"status":"run","available_operation":{"upgrade":{"package":"A","beta":false}}}},{"id":"SynoHubBT","version":"0.1-2","additional":{"status":"stopped"}}]}""")
    @Test fun ownLocalUnionOfficialAndSeparateChannels() {
        val c=parseMarketCatalog(local,obj("""{"packages":[${remote("A")},${remote("Third","4.0-7","community")}],"beta_packages":[${remote("A","3.0-1")},${remote("Beta","1.0-4")}]}"""))
        assertEquals(4,c.packages.size);assertNull(c.catalogWarning)
        val release=c.packages.single{it.id=="A"&&!it.isBeta}; assertEquals("1.0-1",release.installedVersion);assertTrue(release.canUpdate);assertEquals("b".repeat(64),release.sha256)
        assertFalse(c.packages.single{it.id=="A"&&it.isBeta}.canUpdate)
        assertTrue(c.packages.single{it.id=="Beta"}.canInstall)
        val third=c.packages.single{it.id=="SynoHubBT"};assertFalse(third.isOfficial);assertFalse(third.canInstall);assertEquals("stopped",third.status)
    }
    @Test fun oldInventoryKeptDuringCatalogOutage() {
        val c=parseMarketCatalog(local,null,"offline");assertEquals(setOf("A","SynoHubBT"),c.packages.map{it.id}.toSet());assertTrue(c.packages.none{it.canInstall});assertEquals("offline",c.catalogWarning)
        assertNull(parseMarketCatalog(obj("""{"packages":[]}"""),obj("""{"packages":[]}""")).catalogWarning)
    }
    @Test fun changedDigestUrlOrAvailabilityBlocksEvenIfDisplayedEarlier() {
        val ready=parseMarketCatalog(local,obj("""{"packages":[${remote("A")}]}"""))
        val row=ready.packages.first();assertEquals(row,verifyOfficialMarketSelection(row,ready))
        for(changed in listOf(row.copy(link="https://example.com/x"),row.copy(sha256="aa"),row.copy(isOfficial=false),row.copy(isBeta=true),row.copy(version="2.0-3"))){
            assertTrue(runCatching{verifyOfficialMarketSelection(changed,ready)}.isFailure)
        }
        val untrusted=parseMarketCatalog(local,obj("""{"packages":[${remote("Other","1.0-2","syno","https://example.com/f.spk")}]}""")).packages.first()
        assertFalse(untrusted.canInstall);assertTrue(untrusted.link.isEmpty())
    }
    @Test fun newerVersionAloneAndExplicitDowngradeAreNotUpgrades(){
        val noAction=obj("""{"packages":[{"id":"A","version":"1.0-1","additional":{"available_operation":{}}}]}""")
        assertFalse(parseMarketCatalog(noAction,obj("""{"packages":[${remote("A")}]}""")).packages.single().canUpdate)
        assertFalse(parseMarketCatalog(local,obj("""{"packages":[${remote("A","0.9-3")}]}""")).packages.first().canUpdate)
    }

    @Test fun chatDownloadCenterBindsModelBranchBuildAndExactRelease() {
        val sys=obj("""{"model":"DS225+","firmware_ver":"DSM 7.4.1-90080 Update 2"}""")
        val target=requireNotNull(downloadCenterTarget(sys));assertEquals(DcTarget("DS225+","7.4",90080),target)
        val standard="https://global.synologydownload.com/download/Package/spk/Chat/2.4.9-22206/Chat-x86_64-2.4.9-22206.spk?model=DS225%2B&dsm_version=7.4.1&build_number=90080"
        fun payload(link:String,branch:String="7.4")=obj("""{"success":true,"info":{"productVer":"$branch","packages":{"detail":[{"items":[{"package":"Chat","version":"2.4.9-22206","dname":"Synology Chat Server","beta":false,"files":[{"url":"$link"}]}]}]}}}""")
        val row=downloadCenterChatRow(target,payload(standard),null)!!;assertTrue(row.isOfficial && row.fromDownloadCenter);assertEquals("x86_64",row.platform);assertTrue(row.sha256.isEmpty());assertFalse(row.canInstall)
        val sized=row.copy(size=37267499);assertTrue(sized.canInstall);assertEquals(sized,verifyOfficialMarketSelection(sized,DsmMarketCatalog(listOf(sized))))
        assertFalse(row.copy(fromDownloadCenter=false,size=37267499).canInstall)
        for(link in listOf(standard.replace("DS225","DS999"),standard.replace("90080","99999"),standard.replace("7.4.1","7.3.1"),standard.replace("Chat-x86","Other-x86"),standard.replace("global.synologydownload.com","invalid.example"))){assertNull(downloadCenterChatRow(target,payload(link),null))}
        assertNull(downloadCenterChatRow(target,payload(standard,"7.3"),null));assertNull(downloadCenterTarget(obj("""{"model":"DS225+","firmware_ver":"unknown"}""")))
    }
}
