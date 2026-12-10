package com.synohub.feature.photos

import android.app.job.*
import android.content.ComponentName
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.Uri
import android.os.Build
import android.os.PersistableBundle
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import com.synohub.core.dsm.DsmClient
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.io.IOException

interface PhotoBackupHost {
    fun photoBackupAccount(): String?
    suspend fun photoBackupClient(): DsmClient
}

@Serializable
internal data class BackupOptions(val trees: Set<String> = emptySet(), val shared: Boolean = false,
                                  val subfolder: String = "SynoHub", val wifi: Boolean = true, val auto: Boolean = false,
                                  val newOnly: Boolean = false, val photosOnly: Boolean = false, val charging: Boolean = false,
                                  val byMonth: Boolean = false, val since: Long = 0, val baselines: Map<String,String> = emptyMap(),
                                  val nasDirectory: String? = null)
@Serializable
internal data class BackupStatus(val state: String = "idle", val done: Int = 0, val skipped: Int = 0, val filename: String = "",
                                val reason: String = "", val time: Long = System.currentTimeMillis(), val filtered: Int = 0)
internal class BackupPrefs(context: Context, account: String) {
    val prefs = context.getSharedPreferences("photos_backup_" + account,Context.MODE_PRIVATE)
    fun options() = prefs.getString("options",null)?.let { Json.decodeFromString<BackupOptions>(it) } ?: BackupOptions()
    fun save(o: BackupOptions) { check(prefs.edit().putString("options",Json.encodeToString(o)).commit()) { "Could not save backup rules" } }
    fun status() = prefs.getString("status",null)?.let { Json.decodeFromString<BackupStatus>(it) } ?: BackupStatus()
    fun status(v: BackupStatus) { prefs.edit().putString("status",Json.encodeToString(v)).apply() }
}
internal class BackupLedger(context: Context) : SQLiteOpenHelper(context,"photo-backups.db",null,2), BackupHistory {
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE sent (scope TEXT NOT NULL, sha TEXT NOT NULL, path TEXT NOT NULL, PRIMARY KEY(scope,sha))")
        onUpgrade(db,1,2)
    }
    override fun onUpgrade(db: SQLiteDatabase,oldVersion:Int,newVersion:Int) {
        if(oldVersion<2) db.execSQL("CREATE TABLE baseline (token TEXT NOT NULL, uri TEXT NOT NULL, PRIMARY KEY(token,uri))")
    }
    override fun has(scope:String,sha:String) = readableDatabase.rawQuery("SELECT 1 FROM sent WHERE scope=? AND sha=?",arrayOf(scope,sha)).use { it.moveToFirst() }
    override fun record(scope:String,sha:String,path:String) = writableDatabase.execSQL("INSERT OR REPLACE INTO sent VALUES(?,?,?)",arrayOf(scope,sha,path))
    fun snapshot(token:String,uris:Sequence<String>) {
        val db=writableDatabase;db.beginTransaction()
        try {
            db.compileStatement("INSERT OR IGNORE INTO baseline(token,uri) VALUES(?,?)").use { st->
                st.bindString(1,token)
                // Empty URI marks a complete baseline, including an originally empty tree.
                for(uri in sequenceOf("")+uris){st.bindString(2,uri);st.executeInsert()}
            };db.setTransactionSuccessful()
        } finally {db.endTransaction()}
    }
    fun existed(token:String,uri:String)=readableDatabase.rawQuery("SELECT 1 FROM baseline WHERE token=? AND uri=?",arrayOf(token,uri)).use {it.moveToFirst()}
    fun forget(token:String){writableDatabase.delete("baseline","token=?",arrayOf(token))}
}
private const val NOW=0x534801
private const val PERIODIC=0x534802
internal const val BACKUP_SCAN_INTERVAL_MS=15*60*1000L
internal fun periodicBackupScheduled(context:Context, owner:String):Boolean =
    context.getSystemService(JobScheduler::class.java).getPendingJob(PERIODIC)?.extras?.getString("owner")==owner
internal fun restoreBackupSchedule(context:Context, owner:String) {
    val configured=BackupPrefs(context,owner).options()
    if(!configured.auto || configured.trees.isEmpty()) return
    val job=context.getSystemService(JobScheduler::class.java).getPendingJob(PERIODIC)
    if(job?.extras?.getString("owner")!=owner || job.intervalMillis!=BACKUP_SCAN_INTERVAL_MS)
        scheduleBackup(context,owner,configured,false)
}
internal fun scheduleBackup(context: Context, account: String, opt: BackupOptions, now: Boolean,
                            automatic: Boolean = !now, explicitTransfer: Boolean = false) {
    val scheduler=context.getSystemService(JobScheduler::class.java)
    val id=if(now) NOW else PERIODIC
    if (!now && !opt.auto) {
        if(periodicBackupScheduled(context,account)) scheduler.cancel(id)
        scheduler.getPendingJob(NOW)?.extras?.let { if(it.getString("owner")==account && it.getBoolean("automatic")) scheduler.cancel(NOW) }
        return
    }
    require(opt.trees.isNotEmpty()) { "Select a source folder" }
    val job=JobInfo.Builder(id, ComponentName(context,PhotoBackupJob::class.java))
        .setPersisted(true).setRequiresCharging(opt.charging).setExtras(PersistableBundle().apply {putString("owner",account);putBoolean("automatic",automatic)})
    if (opt.wifi && Build.VERSION.SDK_INT>=28) job.setRequiredNetwork(NetworkRequest.Builder()
        .addTransportType(NetworkCapabilities.TRANSPORT_WIFI).build())
    else job.setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
    // Only a user pressing Back up now starts a user-initiated transfer. Never promote periodic scans.
    if (!now) job.setPeriodic(BACKUP_SCAN_INTERVAL_MS)
    else if(explicitTransfer && Build.VERSION.SDK_INT>=34) job.setUserInitiated(true)
    else job.setMinimumLatency(0L)
    check(scheduler.schedule(job.build())==JobScheduler.RESULT_SUCCESS) { "Android did not schedule the backup" }
}
/** Establish a new-only cutoff locally when the user saves, not later when Wi-Fi/charging returns. */
internal suspend fun applyBackupRules(context:Context,owner:String,draft:BackupOptions,now:Boolean):BackupOptions=withContext(Dispatchers.IO) {
    draft.destinationRoot()
    require(draft.trees.isNotEmpty() || (!now&&!draft.auto)) { com.synohub.core.dsm.bi("请先选择来源目录","Select a source folder first") }
    val old=BackupPrefs(context,owner).options()
    if(draft.auto && (!periodicBackupScheduled(context,owner) || draft.trees!=old.trees)) {
        for(raw in draft.trees) {
            val tree=Uri.parse(raw)
            val doc=DocumentsContract.buildDocumentUriUsingTree(tree,DocumentsContract.getTreeDocumentId(tree))
            val readable=try { context.contentResolver.query(doc,arrayOf(Document.COLUMN_MIME_TYPE),null,null,null)?.use {
                it.moveToFirst() && it.getString(0)==Document.MIME_TYPE_DIR
            } == true } catch(_:SecurityException){false}
            check(readable){com.synohub.core.dsm.bi("来源文件夹已不可读，请重新选择并授权。","A source folder is no longer readable. Select it again and grant access.")}
        }
    }
    val since=if(draft.newOnly) old.since.takeIf{old.newOnly&&it>0} ?: System.currentTimeMillis() else 0L
    val tokens=mutableMapOf<String,String>(); val ctx=currentCoroutineContext()
    BackupLedger(context).use { db->
        if(draft.newOnly) for(tree in draft.trees) {
            val token=old.baselines[tree]?.takeIf {old.newOnly && db.existed(it,"")}
            tokens[tree]=token ?: java.util.UUID.randomUUID().toString().also { id->
                db.snapshot(id,mediaInTree(context,Uri.parse(tree)).map {ctx.ensureActive();it.uri})
            }
        }
        val saved=draft.copy(since=since,baselines=tokens.toMap())
        ctx.ensureActive()
        check((context.applicationContext as PhotoBackupHost).photoBackupAccount()==owner) { "Backup account changed" }
        val sched=context.getSystemService(JobScheduler::class.java)
        val prior=sched.getPendingJob(NOW)?.takeIf{it.extras.getString("owner")==owner}
        val queued=prior!=null && (saved.auto || !prior.extras.getBoolean("automatic"))
        val dataChanged=old.copy(auto=saved.auto)!=saved
        val store=BackupPrefs(context,owner);store.save(saved)
        try { scheduleBackup(context,owner,saved,false) } catch(e:Exception) {
            store.save(old)
            (tokens.values-old.baselines.values.toSet()).forEach(db::forget)
            throw e
        }
        if(queued && dataChanged) sched.cancel(NOW)
        val enabled=saved.auto && !old.auto
        if(now || enabled || (queued && dataChanged && saved.trees.isNotEmpty())) {
            store.status(BackupStatus("queued"));scheduleBackup(context,owner,saved,true,
                automatic = !now && (enabled || prior?.extras?.getBoolean("automatic")==true), explicitTransfer=now)
        }
        (old.baselines.values-tokens.values.toSet()).forEach(db::forget)
        saved
    }
}
private val backupLock=Mutex()
private val MediaFallback = mapOf("heic" to "image/heic","heif" to "image/heif","jpg" to "image/jpeg","jpeg" to "image/jpeg",
    "png" to "image/png","webp" to "image/webp","gif" to "image/gif","dng" to "image/x-adobe-dng",
    "mp4" to "video/mp4","mov" to "video/quicktime","mkv" to "video/x-matroska","webm" to "video/webm","3gp" to "video/3gpp")
internal fun mediaInTree(context: Context, tree: Uri): Sequence<BackupMedia> = sequence {
    val resolver=context.contentResolver
    val pending=ArrayDeque<Pair<String,String>>(); pending.add(DocumentsContract.getTreeDocumentId(tree) to "")
    val visited=HashSet<String>()
    while(pending.isNotEmpty()) {
        val (id,parent)=pending.removeFirst()
        if(!visited.add(id)) continue
        val children=DocumentsContract.buildChildDocumentsUriUsingTree(tree,id)
        val rows=resolver.query(children,arrayOf(Document.COLUMN_DOCUMENT_ID,Document.COLUMN_DISPLAY_NAME,Document.COLUMN_MIME_TYPE,Document.COLUMN_LAST_MODIFIED),null,null,null)
            ?: throw IOException("Directory provider returned no result")
        // Close the provider cursor before suspending to back up a file.
        val media=mutableListOf<BackupMedia>()
        rows.use { c -> while(c.moveToNext()) {
            val child=c.getString(0);val name=c.getString(1) ?: continue; val mime=c.getString(2).orEmpty()
            if (!safeComponent(name)) throw IOException("Unsupported filename in source folder")
            if(mime==Document.MIME_TYPE_DIR) pending.add(child to listOf(parent,name).filter(String::isNotEmpty).joinToString("/"))
            else {
                val type=if(mime.startsWith("image/") || mime.startsWith("video/")) mime else MediaFallback[name.substringAfterLast('.').lowercase()]
                if(type!=null) {
                    val uri=DocumentsContract.buildDocumentUriUsingTree(tree,child)
                    val timeColumn=c.getColumnIndex(Document.COLUMN_LAST_MODIFIED)
                    val time=if(timeColumn>=0 && !c.isNull(timeColumn)) c.getLong(timeColumn).takeIf{it>0} else null
                    media+=BackupMedia(name,parent,type,uri.toString(),time) { resolver.openInputStream(uri) ?: throw IOException("Source no longer readable: $name") }
                }
            }
        } }
        yieldAll(media)
    }
}
class PhotoBackupJob : JobService() {
    private val scope=CoroutineScope(SupervisorJob()+Dispatchers.Main.immediate)
    private val running=mutableMapOf<Int,Job>()
    override fun onStartJob(params:JobParameters):Boolean {
        val owner=params.extras.getString("owner") ?: return false
        val host=application as PhotoBackupHost
        if(owner != host.photoBackupAccount()) return false
        val automatic=params.jobId==PERIODIC || params.extras.getBoolean("automatic")
        val store=BackupPrefs(this,owner)
        if(Build.VERSION.SDK_INT>=34 && params.isUserInitiatedJob)
            setNotification(params,params.jobId,backupNotification(this,0),JOB_END_NOTIFICATION_POLICY_REMOVE)
        running[params.jobId]=scope.launch {
            var retry=false
            try {
                withContext(Dispatchers.IO) { backupLock.withLock {
                    val opt=store.options(); if(opt.trees.isEmpty() || (automatic && !opt.auto)) return@withLock
                    val cm=getSystemService(ConnectivityManager::class.java)
                    fun allowed() = cm.getNetworkCapabilities(cm.activeNetwork)?.let {
                        !opt.wifi || it.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
                    } == true
                    val ctx=currentCoroutineContext()
                    fun checkRoute() {
                        ctx.ensureActive()
                        val current=store.options()
                        if(current.copy(auto=opt.auto)!=opt || automatic&&!current.auto) throw CancellationException("Backup rules changed")
                        if(owner!=host.photoBackupAccount()) throw SecurityException("Backup account changed")
                        if(!allowed()) throw IOException("Waiting for the selected network")
                    }
                    checkRoute()
                    val root=opt.destinationRoot()
                    var result=BackupStatus(state="scanning");store.status(result)
                    showBackupNotification(this@PhotoBackupJob, params.jobId, result.done)
                    val dsm = host.photoBackupClient()
                    val remote = DsmBackupRemote(dsm, com.synohub.core.dsm.DsmResumableUploads(dsm, owner))
                    val staging=File(cacheDir,"photo-backup-stage").apply { mkdirs() }
                    // Only one active writer owns this private staging directory; remove leftovers after process death.
                    staging.listFiles()?.filter { it.name.startsWith("photo-") && it.name.endsWith(".part") }?.forEach(File::delete)
                    var lastCheck=0L
                    var lastNotice=android.os.SystemClock.elapsedRealtime()
                    val gate:()->Unit={ctx.ensureActive();val t=android.os.SystemClock.elapsedRealtime()
                        if(t-lastCheck>350){checkRoute();lastCheck=t}}
                    BackupLedger(this@PhotoBackupJob).use { db ->
                        for(tree in opt.trees) {
                            val token=if(opt.newOnly) opt.baselines[tree]?.takeIf{db.existed(it,"")}
                                ?: error("Missing folder baseline; save the backup rules again") else null
                            for(media in mediaInTree(this@PhotoBackupJob,Uri.parse(tree))) {
                            ctx.ensureActive()
                            if((opt.photosOnly && !media.mime.startsWith("image/")) || (token!=null && db.existed(token,media.uri))) {
                                result=result.copy(filtered=result.filtered+1)
                                if(result.filtered%200==0) store.status(result)
                                continue
                            }
                            checkRoute();result=result.copy(state="running",filename=media.name);store.status(result)
                            val folder=if(opt.byMonth) monthRoot(root,media,result.time,java.time.ZoneId.systemDefault()) else root
                            val sent=backupOne(media,folder,owner+"|"+root,staging,db,remote,gate)
                            result=result.copy(done=result.done+if(sent)1 else 0,skipped=result.skipped+if(sent)0 else 1)
                            store.status(result)
                            if(android.os.SystemClock.elapsedRealtime()-lastNotice>=3000L){
                                showBackupNotification(this@PhotoBackupJob,params.jobId,result.done)
                                lastNotice=android.os.SystemClock.elapsedRealtime()
                            }
                        }
                        }
                    }
                    store.status(result.copy(state="done",filename="",time=System.currentTimeMillis()))
                } }
            } catch(e:CancellationException){throw e}
            catch(e:Exception) {
                retry=e is IOException && params.jobId==NOW
                store.status(store.status().copy(state=if(retry)"retry" else "error",reason=e.localizedMessage ?: e.javaClass.simpleName))
            } finally { if (isActive) { dismissBackupNotification(this@PhotoBackupJob,params.jobId);running.remove(params.jobId);jobFinished(params,retry) } }
        }
        return true
    }
    override fun onStopJob(params:JobParameters):Boolean {
        running.remove(params.jobId)?.cancel()
        dismissBackupNotification(this,params.jobId)
        params.extras.getString("owner")?.let { val s=BackupPrefs(this,it);s.status(s.status().copy(state="paused")) }
        return true
    }
    override fun onDestroy(){scope.cancel();super.onDestroy()}
}
