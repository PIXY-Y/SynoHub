package com.synohub.feature.files

import java.io.File
import java.security.MessageDigest
import kotlinx.coroutines.*
import okhttp3.*
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class OfficialChatInstallTest{
    @get:Rule val tmp=TemporaryFolder()
    private val bytes="fixture signed SPK transport".toByteArray()
    private val hash=MessageDigest.getInstance("MD5").digest(bytes).joinToString(""){"%02x".format(it)}
    val start="https://archive.synology.com/download/Package/Chat/test.spk"
    private fun stub(redirect:String?=null):OkHttpClient=OkHttpClient.Builder().addInterceptor { chain ->
        val req=chain.request()
        check(req.headers["Cookie"]==null && req.headers["Authorization"]==null)
        val next=redirect.takeIf { req.url.host=="archive.synology.com" }
        Response.Builder().request(req).protocol(Protocol.HTTP_1_1).message("ok").code(if(next==null)200 else 302)
            .apply{if(next!=null)header("Location",next)}.body(bytes.toResponseBody()).build()
    }.build()
    @Test fun rejectsThirdPartyRedirectAndUserinfo(){
        listOf("http://archive.synology.com/test.spk","https://global.synologydownload.com.evil.invalid/file",
            "https://archive.synology.com@other.invalid/test","https://token@archive.synology.com/test","https://archive.synology.com:8443/pkg").forEach {assertTrue(runCatching{officialSpkUrl(it)}.isFailure)}
        runBlocking{ assertTrue(runCatching{stageOfficialSpk(tmp.root,start,bytes.size.toLong(),hash,stub("https://other.invalid/package")){fail("untrusted")}}.isFailure)}
        assertTrue(tmp.root.listFiles()!!.isEmpty())
    }
    @Test fun verifiesOfficialDownloadThenRemovesItAfterInstall()=runBlocking {
        var used=false
        val strong=MessageDigest.getInstance("SHA-256").digest(bytes).joinToString(""){"%02x".format(it)}
        stageOfficialSpk(tmp.root,start,bytes.size.toLong(),hash,stub("https://global.synologydownload.com/download/test.spk"),strong){f->
            assertArrayEquals(bytes,f.readBytes());used=true
        }
        assertTrue(used);assertTrue(tmp.root.listFiles()!!.isEmpty())
        assertTrue(runCatching { stageOfficialSpk(tmp.root,start,bytes.size.toLong(),hash,stub(),"0".repeat(64)){fail("SHA-256 mismatch")} }.isFailure)
        assertTrue(tmp.root.listFiles()!!.isEmpty())
    }
    @Test fun discardsCancelledFailedAndCorruptPackages()=runBlocking {
        for(mode in listOf("cancel","install error","checksum","length")){
            var called=false
            val result=runCatching{stageOfficialSpk(tmp.root,start,bytes.size.toLong()+(if(mode=="length")1 else 0),if(mode=="checksum")"0".repeat(32)else hash,stub()){
                called=true;if(mode=="cancel")throw CancellationException() else error("test installer failure")
            }}
            assertTrue(result.isFailure);assertEquals(mode in setOf("cancel","install error"),called);assertTrue(tmp.root.listFiles()!!.isEmpty())
        }
    }
    @Test fun onlyExplicitDownloadCenterFallbackCanStageWithoutAnUpstreamDigest()=runBlocking {
        assertTrue(runCatching{stageOfficialSpk(tmp.root,start,bytes.size.toLong(),"",stub()){fail("no digest")}}.isFailure)
        var staged=false;stageOfficialSpk(tmp.root,start,bytes.size.toLong(),"",stub(),allowSignatureOnly=true){staged=true}
        assertTrue(staged);assertTrue(tmp.root.listFiles()!!.isEmpty())
    }
}
