package com.synohub.feature.files

import androidx.test.platform.app.InstrumentationRegistry
import com.synohub.core.dsm.*
import com.synohub.core.network.HttpClientFactory
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.security.MessageDigest

/** Opt-in system test: existing signed APK -> its actual bundled SPK -> DSM native Package Center.
 * The console supplies an already authenticated, disposable test session, not a DSM account password.
 * Only upgrades the explicitly specified existing version; never uninstalls. */
class PhysicalDriveUpgradeTest {
    @Test fun upgradeInstalledBundle()=runBlocking {
        val ctx=InstrumentationRegistry.getInstrumentation().context
        val f=File(ctx.filesDir,"drive-upgrade-once.json");assumeTrue(f.isFile)
        val args=Json.parseToJsonElement(f.readText()).jsonObject;check(f.delete())
        fun v(key:String)=args.getValue(key).jsonPrimitive.content
        val origin=v("url");val host=java.net.URI(origin).host;val pin=v("pin");check(origin.startsWith("https://")&&pin.matches(Regex("[A-Fa-f0-9]{64}")))
        val http=HttpClientFactory.create(true,pin,setOf(host));val registry=DsmApiRegistry()
        val profile=ServerProfile(lanHost=host,username=v("account"),useHttps=true)
        val repo=object:ProfileRepository{
            override val profileFlow=MutableStateFlow<ServerProfile?>(profile)
            override fun load()=profileFlow.value
            override fun save(profile:ServerProfile){error("unexpected profile mutation")}
            override fun clear(){error("unexpected profile mutation")}
        }
        val sessions=DsmSessionManager(repo,registry,{origin},{http})
        // Test-only session seeding; all subsequent requests including role checks go to the real DSM.
        @Suppress("UNCHECKED_CAST")
        val seed=DsmSessionManager::class.java.getDeclaredField("_sid").apply{isAccessible=true}.get(sessions) as MutableStateFlow<String?>
        seed.value=v("sid")
        val dsm=DsmClient(registry,sessions,{origin},{http})
        sessions.ensureApiRegistry();val pkg=NasInstallPackage.CLOUD
        val assets=ctx.createPackageContext("com.synohub",0).assets
        val meta=assets.open(pkg.asset.removeSuffix(".spk")+".meta").bufferedReader().use{it.readLines()}
        check(pkg.version==v("to")&&meta[2]==pkg.version)
        val digest=MessageDigest.getInstance("SHA-256")
        val count=assets.open(pkg.asset).use{input->java.security.DigestInputStream(input,digest).use{stream->
            val b=ByteArray(128*1024);var n=0L;while(true){val r=stream.read(b);if(r<0)break;n+=r};n}}
        check(count==meta[0].toLong()&&digest.digest().joinToString(""){"%02x".format(it)}==meta[1])
        check(dsm.cloudPackageStatus().version==v("from"))
        dsm.installNativePackage(pkg,origin,count,{assets.open(pkg.asset)},confirmPublisher={it==4532},
            chooseVolume={error("In-place upgrade must keep the original volume")},report={},clickedAccount=profile.username,upgradeFrom=v("from"))
        val result=dsm.cloudPackageStatus();check(result.status=="running" && result.version==pkg.version)
        Unit
    }
}

