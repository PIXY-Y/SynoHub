package com.synohub.feature.photos

import android.app.Application
import android.app.job.JobScheduler
import android.database.MatrixCursor
import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import android.provider.DocumentsProvider
import androidx.test.platform.app.InstrumentationRegistry
import com.synohub.core.dsm.*
import kotlinx.coroutines.flow.MutableStateFlow
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList

/** Device-only application: neither media, transport nor server credentials leave the test APK. */
class BackupFixtureApp: Application(), PhotoBackupHost {
    val uploads=CopyOnWriteArrayList<String>()
    val folderCalls=CopyOnWriteArrayList<String>()
    @Volatile var beforeUpload:(()->Unit)?=null
    override fun photoBackupAccount()="fixture-account"
    private val transport=OkHttpClient.Builder().addInterceptor { c ->
        val req=c.request()
        val data=if(req.url.queryParameter("api")=="SYNO.FileStation.Upload"){
            beforeUpload?.invoke()
            val payload=Buffer().apply{req.body!!.writeTo(this)}.readUtf8()
            check(payload.contains("fixture-photo-pixels") && !payload.contains("not-a-photo"))
            uploads += payload
            "{}"
        }else if(req.url.queryParameter("api")=="SYNO.FileStation.List"){
            folderCalls+=req.url.queryParameter("method").orEmpty()
            val writable="""{"name":"Family","path":"/Family","isdir":true,"additional":{"perm":{"acl":{"write":true,"append":true}}}}"""
            val readOnly="""{"name":"ReadOnly","path":"/ReadOnly","isdir":true,"additional":{"perm":{"acl":{"write":false,"append":false}}}}"""
            if(req.url.queryParameter("method")=="list_share") """{"shares":[$writable,$readOnly]}"""
            else if(req.url.queryParameter("folder_path")?.trim('"')=="/Family") """{"files":[{"name":"Phone","path":"/Family/Phone","isdir":true,"additional":{"perm":{"acl":{"write":true,"append":true}}}}]}"""
            else """{"files":[]}"""
        }else """{"sid":"isolated-test-session"}"""
        Response.Builder().request(req).protocol(Protocol.HTTP_1_1).code(200).message("OK")
            .body("""{"success":true,"data":$data}""".toResponseBody("application/json".toMediaType())).build()
    }.build()
    private val remote by lazy {
        val prefs=object:ProfileRepository{
            override val profileFlow=MutableStateFlow<ServerProfile?>(ServerProfile())
            override fun load()=profileFlow.value
            override fun save(profile:ServerProfile){profileFlow.value=profile}
            override fun clear(){profileFlow.value=null}
        }
        val reg=DsmApiRegistry().apply{loadFromJson("""{"success":true,"data":{"SYNO.FileStation.Upload":{"path":"entry.cgi","minVersion":1,"maxVersion":2},"SYNO.FileStation.List":{"path":"entry.cgi","minVersion":1,"maxVersion":2}}}""")}
        val base={"https://fixture.invalid"};val ses=DsmSessionManager(prefs,reg,base,{transport})
        DsmClient(reg,ses,base,{transport})
    }
    override suspend fun photoBackupClient()=remote
}
class BackupFixtureDocuments:DocumentsProvider(){
    companion object { @Volatile var includeNew = false }
    private val cols=arrayOf(Document.COLUMN_DOCUMENT_ID,Document.COLUMN_DISPLAY_NAME,Document.COLUMN_MIME_TYPE)
    override fun onCreate()=true
    override fun isChildDocument(parentDocumentId:String,documentId:String)=documentId.startsWith("$parentDocumentId/")
    override fun queryRoots(projection:Array<out String>?):MatrixCursor=MatrixCursor(projection?:arrayOf(DocumentsContract.Root.COLUMN_ROOT_ID))
    private fun doc(c:MatrixCursor,id:String){
        val row=c.newRow()
        for(k in c.columnNames)row.add(when(k){
            Document.COLUMN_DOCUMENT_ID->id
            Document.COLUMN_DISPLAY_NAME->id.substringAfterLast('/')
            Document.COLUMN_MIME_TYPE->if(id in listOf("root","root/DCIM","second"))Document.MIME_TYPE_DIR else
                if(id.endsWith(".jpg"))"image/jpeg" else if(id.endsWith(".mp4"))"video/mp4" else "text/plain"
            else->null
        })
    }
    override fun queryDocument(documentId:String,projection:Array<out String>?)=MatrixCursor(projection?:cols).also{doc(it,documentId)}
    override fun queryChildDocuments(parentDocumentId:String,projection:Array<out String>?,sortOrder:String?) =
        MatrixCursor(projection?:cols).also{c->when(parentDocumentId){
            "root"->listOf("root/DCIM","root/info.txt")
            "root/DCIM"->listOf("root/DCIM/a.jpg","root/DCIM/copy.jpg") + if(includeNew) listOf("root/DCIM/new.jpg","root/DCIM/movie.mp4") else emptyList()
            "second"->listOf("second/existing.jpg")
            else->emptyList()
        }.forEach {doc(c,it)}}
    override fun openDocument(documentId:String,mode:String,signal:CancellationSignal?):ParcelFileDescriptor {
        require(documentId.endsWith(".jpg"));val sample=File(context!!.cacheDir,"backup-fixture.jpg")
        sample.writeText("fixture-photo-pixels")
        return ParcelFileDescriptor.open(sample,ParcelFileDescriptor.MODE_READ_ONLY)
    }
}
class PhotoBackupJobTest {
    private fun forceOneOff(pkg:String,scheduler:JobScheduler) {
        val id=scheduler.allPendingJobs.firstOrNull{it.service.className==PhotoBackupJob::class.java.name && !it.isPeriodic}?.id ?: return
        val fd=InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand("cmd jobscheduler run -f $pkg $id")
        ParcelFileDescriptor.AutoCloseInputStream(fd).use{it.readBytes()}
    }
    @Test fun newOnlyUsesSavedUrisEvenWithoutDatesAndIgnoresNewVideosInPhotosOnlyMode() = kotlinx.coroutines.runBlocking {
        val app=InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as BackupFixtureApp
        val owner=app.photoBackupAccount();val store=BackupPrefs(app,owner)
        val scheduler=app.getSystemService(JobScheduler::class.java)
        val uri=DocumentsContract.buildTreeDocumentUri("com.synohub.feature.photos.test.documents","root")
        val second=DocumentsContract.buildTreeDocumentUri("com.synohub.feature.photos.test.documents","second")
        val opt=BackupOptions(trees=setOf(uri.toString()),subfolder="since-"+System.nanoTime(),newOnly=true,
            photosOnly=true,charging=true,byMonth=true,wifi=false)
        BackupFixtureDocuments.includeNew=false
        try {
            store.save(BackupOptions());app.uploads.clear()
            val saved=applyBackupRules(app,owner,opt,false)
            val original=saved.baselines.getValue(uri.toString())
            assertTrue(saved.since>0)
            assertTrue(mediaInTree(app,uri).all{it.modifiedAt==null})
            BackupFixtureDocuments.includeNew=true
            val amended=applyBackupRules(app,owner,saved.copy(trees=saved.trees+second.toString()),false)
            assertEquals(saved.since,amended.since);assertEquals(original,amended.baselines[uri.toString()])
            assertEquals(amended,BackupPrefs(app,owner).options())
            BackupLedger(app).use{db->
                val rows=mediaInTree(app,uri).associateBy{it.name}
                assertTrue(db.existed(original,rows.getValue("a.jpg").uri))
                assertFalse(db.existed(original,rows.getValue("new.jpg").uri))
                assertTrue(db.existed(amended.baselines.getValue(second.toString()),mediaInTree(app,second).single().uri))
            }
            store.status(BackupStatus("queued"))
            scheduleBackup(app,owner,amended,true)
            val rule=scheduler.allPendingJobs.firstOrNull{it.service.className==PhotoBackupJob::class.java.name&&!it.isPeriodic}
            if(rule!=null)assertTrue(rule.isRequireCharging)
            forceOneOff(app.packageName,scheduler)
            val deadline=android.os.SystemClock.elapsedRealtime()+20000
            while(store.status().state!="done"&&android.os.SystemClock.elapsedRealtime()<deadline)kotlinx.coroutines.delay(75)
            val s=store.status();assertEquals(s.toString(),"done",s.state)
            assertEquals(1,s.done);assertEquals(4,s.filtered);assertEquals(1,app.uploads.size)
            val expected=monthRoot("/home/Photos/"+opt.subfolder,mediaInTree(app,uri).first(),s.time,java.time.ZoneId.systemDefault())
            assertTrue(app.uploads.single().contains("$expected/DCIM"));assertTrue(app.uploads.single().contains("new.jpg"))
            scheduleBackup(app,owner,amended.copy(auto=true),false)
            assertTrue(scheduler.allPendingJobs.single{it.isPeriodic&&it.service.className==PhotoBackupJob::class.java.name}.isRequireCharging)
            val all=applyBackupRules(app,owner,amended.copy(newOnly=false),false)
            assertTrue(all.baselines.isEmpty());assertEquals(0L,all.since)
        }finally {
            BackupFixtureDocuments.includeNew=false
            scheduler.allPendingJobs.filter{it.service.className==PhotoBackupJob::class.java.name}.forEach{scheduler.cancel(it.id)}
        }
    }
    @Test fun persistedSchedulerBacksUpNestedSafMediaAndSkipsConfirmedHashesOnTheNextRun() {
        val ins=InstrumentationRegistry.getInstrumentation()
        val app=ins.targetContext.applicationContext as BackupFixtureApp
        val tree=DocumentsContract.buildTreeDocumentUri("com.synohub.feature.photos.test.documents","root")
        val store=BackupPrefs(app,app.photoBackupAccount())
        val opt=BackupOptions(setOf(tree.toString()),shared=true,subfolder="qa-"+System.nanoTime(),wifi=false,auto=true)
        val pkg=app.packageName;val scheduler=app.getSystemService(JobScheduler::class.java)
        fun await(check:()->Boolean) {
            val deadline=android.os.SystemClock.elapsedRealtime()+20000
            while(!check() && android.os.SystemClock.elapsedRealtime()<deadline)Thread.sleep(100)
            assertTrue("Backup status: "+store.status(),check())
        }
        try{
            val listed=mediaInTree(app,tree).toList();assertEquals(listOf("a.jpg","copy.jpg"),listed.map{it.name})
            assertTrue(listed.all{it.parent=="DCIM"})
            app.uploads.clear();store.save(opt)
            fun runJob(){
                store.status(BackupStatus("queued"))
                scheduleBackup(app,app.photoBackupAccount(),opt,true)
                forceOneOff(pkg,scheduler)
                await{store.status().state=="done"}
            }
            runJob()
            assertEquals(1,store.status().done);assertEquals(1,store.status().skipped);assertEquals(1,app.uploads.size)
            assertTrue(app.uploads.single().contains("/photo/"+opt.subfolder+"/DCIM"))
            runJob()
            assertEquals(0,store.status().done);assertEquals(2,store.status().skipped);assertEquals(1,app.uploads.size)
            scheduleBackup(app,app.photoBackupAccount(),opt.copy(wifi=true),false)
            val periodic=scheduler.allPendingJobs.single{it.isPeriodic&&it.service.className==PhotoBackupJob::class.java.name}
            assertTrue(periodic.isPersisted)
            if(android.os.Build.VERSION.SDK_INT>=31)assertTrue(periodic.requiredNetwork!!.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI))
            scheduleBackup(app,app.photoBackupAccount(),opt.copy(auto=false),false)
            assertNull(scheduler.getPendingJob(periodic.id))
        }finally{scheduler.allPendingJobs.filter{it.service.className==PhotoBackupJob::class.java.name}.forEach{scheduler.cancel(it.id)}}
    }
}
