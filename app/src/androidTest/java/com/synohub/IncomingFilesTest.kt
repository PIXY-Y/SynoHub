package com.synohub

import android.content.*
import android.database.MatrixCursor
import android.net.Uri
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.core.app.ActivityScenario
import org.junit.Assert.*
import org.junit.Test
import com.synohub.core.dsm.*
import kotlinx.coroutines.flow.MutableStateFlow
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer

class IncomingFilesTest {
    val instrumentation=InstrumentationRegistry.getInstrumentation()
    val ctx=instrumentation.targetContext
    private val authority=instrumentation.context.packageName+".incomingfixture"
    private fun uri(name:String)=Uri.parse("content://$authority/$name")
    private val read=Intent.FLAG_GRANT_READ_URI_PERMISSION

    @Test fun systemResolvesShareAndOnlyTorrentViews() {
        fun matches(i:Intent)=ctx.packageManager.queryIntentActivities(i.setPackage(ctx.packageName), android.content.pm.PackageManager.MATCH_DEFAULT_ONLY).any { it.activityInfo.name==MainActivity::class.java.name }
        assertTrue(matches(Intent(Intent.ACTION_SEND).setType("image/jpeg")))
        assertTrue(matches(Intent(Intent.ACTION_SEND_MULTIPLE).setType("application/pdf")))
        assertTrue(matches(Intent(Intent.ACTION_VIEW).setDataAndType(uri("seed"),"application/x-bittorrent")))
        assertTrue(matches(Intent(Intent.ACTION_VIEW).setDataAndType(uri("multi.part.torrent"),"application/octet-stream")))
        assertFalse(matches(Intent(Intent.ACTION_VIEW).setDataAndType(uri("a.bin"),"application/octet-stream")))
        assertFalse(matches(Intent(Intent.ACTION_VIEW).setDataAndType(Uri.parse("file:///test.torrent"),"application/x-bittorrent")))
    }

    @Test fun sharesUseOnlyGrantedExternalStreamsAndDoNotTreatSharedSeedsAsView() {
        ctx.contentResolver.call(uri("fixture"),"grant",null,null)
        try {
            val share=Intent(Intent.ACTION_SEND_MULTIPLE).setType("*/*").addFlags(read)
                .putParcelableArrayListExtra(Intent.EXTRA_STREAM,arrayListOf(uri("a.bin"),uri("b.bin")))
            share.clipData=ClipData.newRawUri("same attachment",uri("a.bin"))
            val parsed=readIncomingFiles(ctx,share)
            assertFalse(parsed.isTorrent);assertEquals(listOf("a.bin","b.bin"),parsed.items.map{it.name})
            val open=Intent(Intent.ACTION_VIEW).setDataAndType(uri("seed"),"application/x-bittorrent").addFlags(read)
            assertEquals("from-file-manager.torrent",readIncomingFiles(ctx,open).items.single().name)
            assertTrue(readIncomingFiles(ctx,open).isTorrent)
            assertFalse(readIncomingFiles(ctx,Intent(Intent.ACTION_SEND).addFlags(read).putExtra(Intent.EXTRA_STREAM,uri("example.torrent"))).isTorrent)
            listOf(uri("a.bin"),Uri.parse("file:///test.torrent"),Uri.parse("content://${ctx.packageName}.installspk/file.torrent")).forEach { bad ->
                assertTrue(runCatching {readIncomingFiles(ctx,Intent(Intent.ACTION_VIEW).setDataAndType(bad,"application/octet-stream").addFlags(read))}.isFailure)
            }
            share.flags=0
            assertTrue(runCatching{readIncomingFiles(ctx,share)}.isFailure)
        }finally{ctx.contentResolver.call(uri("fixture"),"revoke",null,null)}
    }

    @Test fun pendingFileSurvivesLoginScreenAndWarmReplacementButNotConsumption() {
        // Synthetic QA package only: no user's saved NAS profile is read.
        org.junit.Assume.assumeTrue(ctx.packageName.endsWith(".logoutqa"))
        check(ConnectionNotice.accept(ctx)) // This test starts after onboarding.
        ctx.contentResolver.call(uri("fixture"),"grant",null,null)
        try {
            val launch=Intent(Intent.ACTION_SEND).setClass(ctx,MainActivity::class.java).setType("application/octet-stream")
                .putExtra(Intent.EXTRA_STREAM,uri("a.bin")).addFlags(read or Intent.FLAG_ACTIVITY_NEW_TASK)
            ActivityScenario.launch<MainActivity>(launch).use { scenario ->
                fun awaitName(expected:String) {
                    val until=android.os.SystemClock.elapsedRealtime()+6000
                    do {
                        var found=false
                        scenario.onActivity { found=it.incoming?.items?.singleOrNull()?.name==expected }
                        if(found)return
                        Thread.sleep(40)
                    }while(android.os.SystemClock.elapsedRealtime()<until)
                    throw AssertionError("Did not receive $expected")
                }
                awaitName("a.bin")
                scenario.recreate()
                awaitName("a.bin")
                val warm=Intent(Intent.ACTION_VIEW).setClass(ctx,MainActivity::class.java).setDataAndType(uri("seed"),"application/x-bittorrent").addFlags(read)
                scenario.onActivity { instrumentation.callActivityOnNewIntent(it,warm) }
                awaitName("from-file-manager.torrent")
                scenario.onActivity {
                    assertTrue(it.incoming!!.isTorrent);it.consumeIncoming()
                    // ActivityScenario tracks the original Intent; restore it before simulating OS recreation.
                    val saved=Bundle();instrumentation.callActivityOnSaveInstanceState(it,saved)
                    assertTrue(saved.getBoolean("incoming-file-consumed"));it.intent=launch
                }
                scenario.recreate()
                scenario.onActivity { assertNull(it.incoming) }
            }
        }finally{ctx.contentResolver.call(uri("fixture"),"revoke",null,null)}
    }

    @Test fun shareEnqueuesBothFileContentsToChosenNasFolderOnlyAfterConfirmation() {
        val seen=java.util.concurrent.CopyOnWriteArrayList<String>()
        val profile=ServerProfile(username="qa",lanHost="share-upload.invalid")
        val profiles=object:ProfileRepository {
            override val profileFlow=MutableStateFlow<ServerProfile?>(profile)
            override fun load()=profile
            override fun save(profile:ServerProfile)=Unit
            override fun clear()=Unit
        }
        val registry=DsmApiRegistry().apply {loadFromJson("""{"success":true,"data":{"SYNO.API.Auth":{"path":"auth.cgi","minVersion":1,"maxVersion":7},"SYNO.FileStation.Upload":{"path":"entry.cgi","minVersion":2,"maxVersion":3}}}""")}
        val http=OkHttpClient.Builder().addInterceptor { chain ->
            val r=chain.request()
            check(r.url.host=="share-upload.invalid")
            if (r.url.encodedPath.endsWith("/cloud.cgi")) {
                // This fixture represents a NAS with no SynoHub upload-capable package.
                return@addInterceptor Response.Builder().request(r).protocol(Protocol.HTTP_1_1)
                    .code(404).message("Not found").body("".toResponseBody()).build()
            }
            val data=if(r.url.encodedPath.endsWith("auth.cgi")) """{"sid":"fixture"}""" else {
                val wire=Buffer().also { r.body!!.writeTo(it) }.readUtf8()
                val file=listOf("a.bin","b.bin").single { wire.contains("filename=\"$it\"") }
                check(wire.contains("/Fixture/chosen") && wire.contains("from-$file".padEnd(17,'!')))
                seen.add(file);"{}"
            }
            Response.Builder().request(r).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body("""{"success":true,"data":$data}""".toResponseBody("application/json".toMediaType())).build()
        }.build()
        val base={"https://share-upload.invalid"}
        val client=DsmClient(registry,DsmSessionManager(profiles,registry,base,{http}),base,{http})
        val transfers=TransferManager(ctx,client)
        ctx.contentResolver.call(uri("fixture"),"grant",null,null)
        try {
            val request=readIncomingFiles(ctx,Intent(Intent.ACTION_SEND_MULTIPLE).setType("*/*").addFlags(read)
                .putParcelableArrayListExtra(Intent.EXTRA_STREAM,arrayListOf(uri("a.bin"),uri("b.bin"))))
            assertTrue(transfers.tasks.value.isEmpty())
            request.uploadToNas(ctx,transfers,"/Fixture/chosen")
            val until=android.os.SystemClock.elapsedRealtime()+8000
            while(transfers.tasks.value.any { it.isActive } && android.os.SystemClock.elapsedRealtime()<until) Thread.sleep(25)
            assertEquals(listOf("a.bin","b.bin"),seen.sorted())
            assertEquals(2,transfers.tasks.value.count { it.status==TransferStatus.COMPLETED })
        }finally{ctx.contentResolver.call(uri("fixture"),"revoke",null,null)}
    }
}
