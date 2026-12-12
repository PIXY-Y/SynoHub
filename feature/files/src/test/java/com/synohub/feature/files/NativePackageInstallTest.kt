package com.synohub.feature.files

import com.synohub.core.dsm.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import okhttp3.OkHttpClient
import okhttp3.ResponseBody.Companion.toResponseBody
import okhttp3.mockwebserver.*
import org.junit.Assert.*
import org.junit.Test
import java.net.URLDecoder
import java.util.concurrent.CopyOnWriteArrayList

class NativePackageInstallTest {
    @Test fun officialChatCatalogIsReadOnlyUntilConfirmedThenStagesAndInstallsVerifiedPackage()=runBlocking {
        val blob="offline-Chat-SPK-fixture".toByteArray()
        fun hash(algorithm:String)=java.security.MessageDigest.getInstance(algorithm).digest(blob).joinToString(""){"%02x".format(it)}
        val getCount=java.util.concurrent.atomic.AtomicInteger()
        val cdn=OkHttpClient.Builder().addInterceptor { chain ->
            getCount.incrementAndGet();okhttp3.Response.Builder().request(chain.request()).protocol(okhttp3.Protocol.HTTP_1_1).code(200).message("OK").body(blob.toResponseBody()).build()
        }.build()
        val cache=java.nio.file.Files.createTempDirectory("official-chat-test").toFile()
        try { Fixture(OfficialSpec("Chat","Synology Chat Server","2.4.9-22206")).use {f->
            f.singleVolume=true
            f.market="""{"packages":[{"id":"Chat","dname":"Synology Chat Server","source":"syno","version":"2.4.9-22206","link":"https://global.synologydownload.com/fixture/Chat.spk","sha256":"${hash("SHA-256")}","md5":"${hash("MD5")}","size":${blob.size},"arch":"x86_64"}]}"""
            val market=f.client.dsmPackageCatalog().packages.single()
            assertEquals(0,getCount.get());assertFalse(f.calls.contains("upload"));assertTrue(cache.listFiles()!!.isEmpty())
            f.client.installOfficialSpk(cache,cdn,f.base,market,{it.single()},{})
            assertEquals(1,getCount.get());assertEquals("running",f.status);assertEquals(1,f.calls.count{it=="upload"})
            assertTrue(f.apply().getValue("check_codesign").jsonPrimitive.boolean);assertTrue(cache.listFiles()!!.isEmpty())
        }}finally{cache.delete()}
    }
    @Test fun officialChatNeverOverridesDsmPublisherWarnings(){
        for(code in listOf(4532,4533,402)) Fixture(OfficialSpec("Chat","Chat","2.4.9-22206"),code).use {f->
            assertTrue(runCatching{f.run{error("user must not be offered an override")}}.isFailure)
            assertFalse(f.calls.contains("request"));assertTrue(f.calls.contains("clean"))
        }
        Fixture(OfficialSpec("Chat","Chat","2.4.9-22206"),0).use {f->f.run();assertTrue(f.apply()["check_codesign"]!!.jsonPrimitive.boolean)}
    }
    private class Fixture(val pkg:NasPackageSpec, var warning:Int?=null, val admin:Boolean=true):AutoCloseable {
        var market="""{"packages":[]}"""
        val calls=CopyOnWriteArrayList<String>()
        val reqs=CopyOnWriteArrayList<Map<String,String>>()
        val http=MockWebServer()
        val base=http.url("/").toString().trimEnd('/')
        var stagedId=pkg.id
        var status="non_installed"
        var version=pkg.version
        var installedVolume="/volume7"
        var stalePollsAfterUpgrade=0
        var priorVersion=""
        var upgraded=false
        var after="running"
        var afterStart="running"
        var reference="task_id"
        var stage:JsonPrimitive=JsonPrimitive("fixture-stage")
        var commitHttp=200
        var checkError=0
        val compounds=mutableListOf<JsonArray>()
        fun apply()=compounds.single()[1].jsonObject
        var defaultVolume="/volume1"
        var singleVolume=false
        var defaultError=0
        val registry = DsmApiRegistry().apply {
            val apis=listOf("SYNO.Core.Package","SYNO.Core.Package.Server","SYNO.Core.Package.Installation","SYNO.Core.Package.Setting",
                "SYNO.Core.Package.Setting.Volume","SYNO.FileStation.Info","SYNO.Core.Package.Control","SYNO.API.Auth","SYNO.Entry.Request")
            loadFromJson("""{"success":true,"data":{"""+apis.joinToString(","){""""$it":{"path":"entry.cgi","minVersion":1,"maxVersion":2}"""}+"}}")
        }
        val store=object: ProfileRepository {
            override val profileFlow=MutableStateFlow<ServerProfile?>(ServerProfile(username="test-admin"))
            override fun load()=profileFlow.value
            override fun save(profile:ServerProfile){profileFlow.value=profile}
            override fun clear(){profileFlow.value=null}
        }
        val active=MutableStateFlow(base)
        private val transport=OkHttpClient()
        val client=DsmClient(registry,DsmSessionManager(store,registry,{active.value},{transport}),{active.value},{transport})
        init {
            http.dispatcher=object:Dispatcher(){
                override fun dispatch(r:RecordedRequest):MockResponse {
                    val u=r.requestUrl!!
                    val f=if(r.getHeader("Content-Type").orEmpty().startsWith("application/x-www-form-urlencoded")) {
                        r.body.clone().readUtf8().split('&').associate { val pair=it.split('=',limit=2)
                            URLDecoder.decode(pair[0],"UTF-8") to URLDecoder.decode(pair.getOrElse(1){""},"UTF-8") }
                    } else u.queryParameterNames.associateWith{u.queryParameter(it).orEmpty()}
                    val m=f["method"];calls+=m.orEmpty();reqs+=f
                    val data=when(m) {
                        "login"->"""{"sid":"fixture"}"""
                        "get"->when(f["api"]) {
                            "SYNO.FileStation.Info"->"""{"is_manager":$admin}"""
                            "SYNO.Core.Package.Setting"->if(singleVolume) """{"volume_list":[{"mount_point":"/volume7"}]}"""
                                else """{"volume_list":[{"mount_point":"/volume1"},{"mount_point":"/volume2"}]}"""
                            "SYNO.Core.Package.Setting.Volume"-> {
                                if(defaultError!=0) return MockResponse().setBody("""{"success":false,"error":{"code":$defaultError}}""")
                                """{"default_vol":"$defaultVolume"}"""
                            }
                            else->error("unexpected API")
                        }
                        "list"->if(f["api"]=="SYNO.Core.Package.Server") market else if(status=="non_installed") """{"packages":[]}""" else {
                            val reported=if(upgraded && stalePollsAfterUpgrade-- > 0) priorVersion else version
                            """{"packages":[{"id":"${pkg.id}","version":"$reported","additional":{"status":"$status"}}]}"""
                        }
                        "upload" -> {
                            val body=r.body.clone().readUtf8()
                            check(body.contains("filename=\""+pkg.asset+"\""))
                            check(!body.contains("\r\nContent-Length:", ignoreCase=true)) { "DSM rejects per-part lengths with 108" }
                            check(r.getHeader("Content-Length")?.toLong() == r.bodySize)
                            """{"id":"$stagedId","version":"${pkg.version}","$reference":$stage,"additional":{"status":"$status","install_on_cold_storage":false}"""+(warning?.let{""","codesign_error":$it"""}?:"")+"}"
                        }
                        "request"->{
                            check(f["api"]=="SYNO.Entry.Request" && f["version"]=="1")
                            check(f["stop_when_error"]=="true" && f["mode"]=="\"sequential\"")
                            val steps=Json.parseToJsonElement(f.getValue("compound")).jsonArray;compounds+=listOf(steps)
                            if(commitHttp!=200) return MockResponse().setResponseCode(commitHttp)
                            val apply=steps[1].jsonObject;val method=apply.getValue("method").jsonPrimitive.content
                            check(steps.size==3 && steps[0].jsonObject.getValue("method")==JsonPrimitive("check") && steps[2].jsonObject.getValue("method")==JsonPrimitive("get"))
                            check(method==if(status=="non_installed") "install" else "upgrade")
                            if(checkError==0){upgraded=method=="upgrade";priorVersion=version;status=after;version=pkg.version}
                            buildJsonObject {
                                put("has_fail",checkError!=0);put("result",buildJsonArray {
                                    for((i,p) in steps.withIndex()){
                                        val s=p.jsonObject;add(buildJsonObject {
                                            for(k in listOf("api","method","version")) put(k,s.getValue(k))
                                            put("success",checkError==0)
                                            if(checkError!=0) put("error",buildJsonObject{put("code",checkError)}) else
                                                put("data",if(i==2) buildJsonObject{put("id",pkg.id)} else buildJsonObject{})
                                        });if(checkError!=0) break
                                    }
                                })
                            }.toString()
                        }
                        "start"->{status=afterStart;"{}"}
                        "check"->"""{"is_occupied":false,"volume_count":1,"volume_list":[{"mount_point":"/volume2"}],"volume_path":"$installedVolume"}"""
                        "feasibility_check","clean","delete"->"{}"
                        else->error("unexpected method: $m")
                    }
                    return MockResponse().setBody("""{"success":true,"data":$data}""")
                }
            }
        }
        fun run(upgradeFrom:String?=null,agree:suspend(Int)->Boolean = {error("unexpected publisher prompt")})=runBlocking {
            client.installNativePackage(pkg,base,3,{"spk".byteInputStream()},agree,{ it.last() },{}, {},upgradeFrom=upgradeFrom)
        }
        override fun close()=http.close()
    }
    @Test fun bothBundledPackagesInstallAndReadBackRunningWithoutSshOrPicker(){
        for(p in NasInstallPackage.entries) Fixture(p).use { f->
            f.run()
            assertEquals(listOf("login","get","list","upload","feasibility_check","get","get","request","list"),f.calls)
            val form=f.apply()
            assertEquals(JsonPrimitive(true),form["check_codesign"]);assertEquals(JsonPrimitive(false),form["force"])
            assertEquals(JsonPrimitive(true),form["installrunpackage"]);assertEquals(f.stage,form["task_id"])
            assertEquals(JsonPrimitive("/volume1"),form["volume_path"]);assertEquals(JsonPrimitive("{}"),form["extra_values"])
            assertEquals(JsonPrimitive(0),form["type"])
            val steps=f.compounds.single()
            assertEquals(JsonPrimitive(2),steps[0].jsonObject["version"]);assertEquals(JsonPrimitive(1),form["version"])
            val checks=steps[0].jsonObject
            assertEquals(JsonPrimitive(""),checks["install_type"]);assertEquals(JsonPrimitive(false),checks["install_on_cold_storage"])
            assertEquals(JsonNull,checks["breakpkgs"]);assertEquals(JsonNull,checks["replacepkgs"]);assertEquals(JsonPrimitive(true),checks["blCheckDep"])
            assertEquals(JsonPrimitive("SYNO.Core.Package"),steps[2].jsonObject["api"])
            assertEquals(Json.parseToJsonElement("""["status","dsm_apps"]"""),steps[2].jsonObject["additional"])
        }
    }
    @Test fun publisherMustExplicitlyApproveAndOnlyForThatUpload(){
        Fixture(NasInstallPackage.CLOUD,4532).use { f->
            f.reference="filename";f.defaultVolume="";f.after="stopped"
            f.run{warning->assertEquals(4532,warning);assertFalse("request" in f.calls);true}
            val form=f.apply()
            assertEquals(JsonPrimitive(false),form["check_codesign"]);assertEquals(f.stage,form["path"])
            assertEquals(JsonPrimitive("/volume2"),form["volume_path"]);assertEquals(listOf("start","list"),f.calls.takeLast(2))
        }
        Fixture(NasInstallPackage.BT,4532).use { f->
            assertThrows(IllegalStateException::class.java){ f.run{false} }
            assertEquals("clean",f.calls.last());assertFalse("request" in f.calls)
        }
    }
    @Test fun wrongPackageHardErrorsAndNonadminsNeverInstall(){
        for(code in listOf(4501,4533,4534,4535,4557,9999)) Fixture(NasInstallPackage.BT,code).use { f->
            assertThrows(IllegalStateException::class.java){f.run{true}}; assertFalse("request" in f.calls)
        }
        Fixture(NasInstallPackage.CLOUD).use { f->
            f.stagedId="Other";assertThrows(IllegalStateException::class.java){f.run()}
            assertFalse("check" in f.calls);assertEquals("clean",f.calls.last())
        }
        Fixture(NasInstallPackage.BT,admin=false).use { f->
            assertThrows(IllegalStateException::class.java){f.run()};assertEquals(listOf("login","get"),f.calls)
        }
    }
    @Test fun changedOriginDuringApprovalDoesNotSendInstallOrCleanupToNewHost(){
        Fixture(NasInstallPackage.BT,4532).use { f->
            assertThrows(IllegalStateException::class.java){ f.run{f.active.value="https://unroutable.invalid";true} }
            assertFalse("request" in f.calls);assertFalse("clean" in f.calls)
        }
    }
    @Test fun neverReportsStartFailedAsDone(){
        Fixture(NasInstallPackage.BT).use { f->
            f.after="start_failed"
            assertTrue(assertThrows(IllegalStateException::class.java){f.run()}.message!!.contains("start_failed"))
            assertEquals(1,f.calls.count{it=="request"});assertFalse("start" in f.calls)
        }
    }
    @Test fun brokenRecycleWorkerUpdatesInPlaceAndStartsOnceOnlyAfterNewVersionIsListed(){
        for(old in listOf("0.1.0-1","0.1.0-2","0.1.0-3","0.1.0-4","0.1.0-5","0.1.0-6")) Fixture(NasInstallPackage.RECYCLE).use { f->
            f.status="start_failed";f.version=old;f.after="start_failed";f.stalePollsAfterUpgrade=1
            f.run(old)
            val command=f.apply()
            assertEquals(JsonPrimitive("upgrade"),command["method"])
            assertEquals(JsonPrimitive("/volume7"),command["volume_path"])
            assertEquals(JsonPrimitive(false),command["force"])
            assertEquals(JsonPrimitive(false),command["installrunpackage"])
            assertEquals(listOf("request","list","list","start","list"),f.calls.dropWhile{it!="request"})
            assertEquals(NasInstallPackage.RECYCLE.version,f.version)
            assertEquals("running",f.status)
        }
    }
    @Test fun sameFailureAfterRecycleRepairIsReportedAndOtherStatesAreNotRepairable(){
        Fixture(NasInstallPackage.RECYCLE).use { f->
            f.status="start_failed";f.version="0.1.0-1";f.after="start_failed";f.afterStart="start_failed"
            assertTrue(assertThrows(IllegalStateException::class.java){f.run(f.version)}.message.orEmpty().contains("start_failed"))
            assertEquals(1,f.calls.count{it=="start"})
        }
        for((p,state) in listOf(NasInstallPackage.CLOUD to "start_failed", NasInstallPackage.RECYCLE to "volume_unmounted",
                                NasInstallPackage.RECYCLE to "broken")) Fixture(p).use { f->
            f.status=state;f.version="0.1.0-1"
            assertThrows(IllegalStateException::class.java){f.run(f.version)}
            assertFalse("upload" in f.calls);assertFalse("request" in f.calls)
        }
    }
    @Test fun x86CompatibilityIsNotHardcodedToTheDevelopersNasOrModel(){
        fun system(s:String)=kotlinx.serialization.json.Json.parseToJsonElement(s).let { it as kotlinx.serialization.json.JsonObject }
        for(vendor in listOf("Intel","AMD",""))
            assertNull(bundledPackageIncompatibility(system("""{"cpu_vendor":"$vendor","firmware_ver":"DSM 7.3.1-99999","model":"some-other-model"}""")))
        assertNotNull(bundledPackageIncompatibility(system("""{"arch":"aarch64","firmware_ver":"DSM 7.4"}""")))
        assertNotNull(bundledPackageIncompatibility(system("""{"cpu_vendor":"Realtek","firmware_ver":"DSM 7.4"}""")))
        assertNotNull(bundledPackageIncompatibility(system("""{"cpu_vendor":"Intel","firmware_ver":"DSM 7.1.1"}""")))
    }
    @Test fun actualDsmStopAndRunAliasesDoNotReinstallAnAlreadyInstalledPackage(){
        for(pkg in NasInstallPackage.entries) Fixture(pkg).use { f->
            f.status="stop"; f.run()
            assertEquals(listOf("login","get","list","start","list"),f.calls)
            f.calls.clear(); f.status="run"; f.run()
            assertEquals(listOf("get","list"),f.calls)
        }
    }
    @Test fun realDsmSingleVolumeDoesNotNeedDefaultApiAndMultipleVolumesCanChooseOn4501(){
        Fixture(NasInstallPackage.CLOUD).use { f->
            f.singleVolume=true; f.defaultError=4501; f.after="run"; f.run()
            assertFalse(f.reqs.any{it["api"]=="SYNO.Core.Package.Setting.Volume"})
            assertEquals(JsonPrimitive("/volume7"),f.apply()["volume_path"])
        }
        Fixture(NasInstallPackage.BT).use { f->
            f.defaultError=4501; f.run()
            assertEquals(JsonPrimitive("/volume2"),f.apply()["volume_path"])
            assertFalse(f.reqs.any{it["api"]=="SYNO.Core.Package.Setting.Volume" && it["method"]=="set"})
        }
    }
    @Test fun startButtonCannotBecomeInstallWhenDsmStateChanges(){
        Fixture(NasInstallPackage.BT).use { f->
            assertThrows(IllegalStateException::class.java){runBlocking {
                f.client.installNativePackage(f.pkg,f.base,3,{"spk".byteInputStream()},{true},{it.first()},{},{},startOnly=true)
            }}
            assertFalse("upload" in f.calls);assertFalse("request" in f.calls)
        }
    }
    @Test fun upgradesBothOlderPackagesInPlaceAndRequiresNewVersionNotJustRunning(){
        for(p in NasInstallPackage.entries)Fixture(p,4532).use{f->
            val old=if(p.version=="0.1.0-1") "0.1.0-0" else "0.1.0-1"
            f.status=if(p==NasInstallPackage.BT)"running" else "stop"; f.version=old
            if(p==NasInstallPackage.BT) f.stage=JsonPrimitive(81357)
            f.stalePollsAfterUpgrade=2;f.run(old){it==4532}
            val req=f.apply()
            assertEquals(JsonPrimitive("upgrade"),req["method"]);assertEquals(JsonPrimitive("/volume7"),req["volume_path"])
            assertEquals(JsonPrimitive(p==NasInstallPackage.BT),req["installrunpackage"])
            assertEquals(JsonPrimitive(false),req["force"]);assertEquals(f.stage,req["task_id"])
            assertFalse(f.calls.any{it in setOf("install","uninstall","delete")});assertEquals(listOf("list","list","list"),f.calls.takeLast(3))
            assertFalse(f.reqs.any{it["api"]=="SYNO.Core.Package.Setting" || it["api"]=="SYNO.Core.Package.Setting.Volume"})
        }
    }
    @Test fun comparisonIsNumericNeverDowngradesOrTreatsAnUnknownVersionAsOld(){
        assertTrue(canUpgradeBundled("0.1.0-1",NasInstallPackage.BT.version));assertTrue(canUpgradeBundled("0.1.1-1",NasInstallPackage.CLOUD.version));assertTrue(canUpgradeBundled("1.9.10-12","1.10-1"))
        assertTrue(canUpgradeBundled("1.2-1","1.2.0-2"));assertFalse(canUpgradeBundled("1.2-1","1.2.0-1"))
        for(v in listOf(NasInstallPackage.BT.version,"1.0-1",NasInstallPackage.BT.version.substringBeforeLast("-")+"-999","","0.1.0-beta","-1"))
            assertFalse(canUpgradeBundled(v,NasInstallPackage.BT.version))
        Fixture(NasInstallPackage.BT,4532).use{f->
            f.version="1.2.0-1";f.status="running"
            assertThrows(IllegalStateException::class.java){f.run("0.1.0-1"){true}}
            assertFalse("upload" in f.calls)
        }
    }
    @Test fun neverGuessAnotherVolumeOrCallInstallIfOriginalInstallationVolumeIsMissing(){
        Fixture(NasInstallPackage.CLOUD).use{f->
            f.version="0.1.0-1";f.status="running";f.installedVolume=""
            assertThrows(IllegalStateException::class.java){f.run("0.1.0-1")}
            assertFalse("request" in f.calls);assertEquals("clean",f.calls.last())
        }
    }
    @Test fun ambiguousGatewayFailureOnlyReadsInstalledStateAndNeverStartsOrReplays(){
        Fixture(NasInstallPackage.CLOUD).use{f->
            f.status="stop";f.version="0.1.0-1";f.commitHttp=502
            val err=assertThrows(IllegalStateException::class.java){f.run("0.1.0-1")}
            assertTrue(err.message.orEmpty().contains("502"));assertTrue(err.message.orEmpty().contains("upgrade"))
            assertEquals(listOf("request","list"),f.calls.dropWhile { it!="request" })
        }
    }
    @Test fun brokenBtWorkerUpdatesInPlaceAndRetriesStartFromStartFailed(){
        Fixture(NasInstallPackage.BT,4532).use { f->
            f.status="start_failed";f.version="0.1.3-3";f.after="start_failed";f.stalePollsAfterUpgrade=1
            f.run("0.1.3-3"){it==4532}
            val command=f.apply()
            assertEquals(JsonPrimitive("upgrade"),command["method"])
            assertEquals(listOf("request","list","list","start","list"),f.calls.dropWhile{it!="request"})
            assertEquals(NasInstallPackage.BT.version,f.version)
            assertEquals("running",f.status)
        }
        Fixture(NasInstallPackage.BT).use { f->
            f.status="start_failed";f.version="0.1.3-4"
            runBlocking {
                f.client.installNativePackage(f.pkg,f.base,3,{"spk".byteInputStream()},{true},{it.first()},{},{},startOnly=true)
            }
            assertEquals(listOf("login","get","list","start","list"),f.calls)
            assertEquals("running",f.status)
        }
        Fixture(NasInstallPackage.BT).use { f->
            f.status="start_failed";f.version="0.1.3-4";f.afterStart="start_failed"
            assertTrue(assertThrows(IllegalStateException::class.java){runBlocking {
                f.client.installNativePackage(f.pkg,f.base,3,{"spk".byteInputStream()},{true},{it.first()},{},{},startOnly=true)
            }}.message.orEmpty().contains("start_failed"))
            assertEquals(1,f.calls.count{it=="start"})
        }
    }
    @Test fun failedDependencyStopsTheCompoundAndReportsTheExactMemberError(){
        Fixture(NasInstallPackage.BT).use{f->
            f.checkError=4521
            val err=assertThrows(IllegalStateException::class.java){f.run()}
            assertTrue(err.message.orEmpty().contains("check · 4521"));assertEquals("request",f.calls.last())
            assertEquals(1,f.compounds.size);assertEquals("non_installed",f.status)
        }
    }
}
