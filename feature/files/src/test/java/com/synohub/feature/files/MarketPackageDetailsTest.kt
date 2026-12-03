package com.synohub.feature.files

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.*
import org.junit.Test

class MarketPackageDetailsTest {
    @Test fun installedIconUsesSameNasAndJsonEncodedParameters(){
        val u=installedMarketIcon("https://nas.test:5001","Chat","2.4.9-22206","fixture",64).toHttpUrl()
        assertEquals("nas.test",u.host);assertEquals(5001,u.port);assertEquals("/webapi/entry.cgi",u.encodedPath)
        assertEquals("SYNO.Core.Package.Thumb",u.queryParameter("api"));assertEquals("\"Chat\"",u.queryParameter("name"))
        assertEquals("\"2.4.9-22206\"",u.queryParameter("ver"));assertEquals("64",u.queryParameter("size"))
    }
    @Test fun catalogParsesRealImageAndDescriptionWithoutOfferingRemovalOfProtectedPackages(){
        val installed=Json.parseToJsonElement("""{"packages":[{"id":"Example","name":"Example","version":"1.0","additional":{"ctl_uninstall":false,"description":"Installed description"}}]}""").jsonObject
        val url="https://global.synologydownload.com/download/Package/img/Example/thumb_256.png"
        val remote=Json.parseToJsonElement("""{"packages":[{"id":"Example","version":"1.0","source":"syno","thumbnail_retina":["$url"],"thumbnail":["https://bad.test/x"]}]}""").jsonObject
        val item=parseMarketCatalog(installed,remote).packages.single()
        assertEquals(url,item.catalogIcon);assertEquals("Installed description",item.description);assertEquals(false,item.uninstallable)
        assertNull(Json.parseToJsonElement("""{"thumbnail":"https://synology.com.bad.test/x"}""").jsonObject.catalogIconUrl())
    }
    @Test fun eachBundledPackageExplainsItsFunctionInBothLanguages(){
        for(english in listOf(true,false)){
            val rows=synoHubInventory(emptyList(),english)
            assertEquals(4,rows.map{it.description}.distinct().size);assertTrue(rows.all{it.description.length>20})
        }
    }
}
