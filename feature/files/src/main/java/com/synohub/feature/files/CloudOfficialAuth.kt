package com.synohub.feature.files

import androidx.activity.compose.rememberLauncherForActivityResult
import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.os.PersistableBundle
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.synohub.core.dsm.*
import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.InputStream

internal fun readGrantFile(stream: InputStream): String {
    val bytes = stream.readNBytesCompat(32769)
    require(bytes.size <= 32768) { "OAuth JSON exceeds 32 KiB" }
    return bytes.toString(Charsets.UTF_8).removePrefix("\uFEFF").trim()
}

private fun InputStream.readNBytesCompat(n: Int): ByteArray {
    val out = java.io.ByteArrayOutputStream()
    val buf = ByteArray(4096)
    while (out.size() < n) {
        val count = read(buf, 0, minOf(buf.size, n - out.size()))
        if (count < 0) break
        out.write(buf, 0, count)
    }
    return out.toByteArray()
}

internal fun baiduGrant(raw: String): JsonObject {
    val outer = Json.parseToJsonElement(raw).jsonObject
    val token = outer.obj("token") ?: outer.obj("data") ?: outer
    require(token.str("access_token").isNotBlank()) { "Missing access_token" }
    return buildJsonObject { put("token", buildJsonObject { put("access_token", token.str("access_token")) }) }
}

internal class BaiduDeviceAuth(
    private val api: HttpUrl = "https://openapi.baidu.com/oauth/2.0/".toHttpUrl(),
    private val http: OkHttpClient = OkHttpClient.Builder().followRedirects(false).build()
) {
    data class Challenge(val device: String, val user: String, val url: String, val seconds: Long, val interval: Long)
    private suspend fun request(path: String, args: Map<String, String>): JsonObject = withContext(Dispatchers.IO) {
        val url = checkNotNull(api.resolve(path)).newBuilder().apply { args.forEach { (k,v) -> addQueryParameter(k,v) } }.build()
        http.newCall(Request.Builder().url(url).build()).execute().use { r ->
            check(!r.isRedirect) { "OAuth redirect rejected" }
            Json.parseToJsonElement(r.body!!.string()).jsonObject
        }
    }
    suspend fun begin(id: String): Challenge {
        val data = request("device/code", mapOf("response_type" to "device_code", "scope" to "basic,netdisk", "client_id" to id))
        val url = data.str("verification_url").toHttpUrlOrNull()
        require(url != null && (url.host == "baidu.com" || url.host.endsWith(".baidu.com")) &&
            url.username.isEmpty() && url.password.isEmpty() && url.port in setOf(80,443)) { "Baidu did not issue a device code" }
        val device = data.str("device_code"); val user = data.str("user_code"); val ttl = data.longVal("expires_in",0)
        require(device.isNotBlank() && user.isNotBlank() && ttl > 0) { "Missing Baidu device code" }
        val safeUrl=url.newBuilder().scheme("https").port(443).build().toString()
        require(cloudAuthorizationUrl("baidu",safeUrl)) { "Baidu did not issue a supported verification URL" }
        return Challenge(device,user,safeUrl,ttl,data.longVal("interval",5).coerceAtLeast(1))
    }
    suspend fun poll(id: String, secret: String, c: Challenge): JsonObject {
        var interval = c.interval
        return withTimeoutOrNull(c.seconds.coerceAtMost(3600)*1000) {
            var grant: JsonObject? = null
            while (grant == null) {
                delay(interval * 1000)
                val data = request("token", mapOf("grant_type" to "device_token", "code" to c.device, "client_id" to id, "client_secret" to secret))
                when {
                    data.str("access_token").isNotBlank() -> grant = baiduGrant(data.toString())
                    data.str("error") == "authorization_pending" -> Unit
                    data.str("error") == "slow_down" -> interval += 5
                    else -> error("Baidu did not grant access")
                }
            }
            grant
        } ?: error("Baidu device code expired")
    }
    suspend fun authorize(id:String,secret:String,onChallenge:(Challenge)->Unit):JsonObject {
        val c=begin(id)
        onChallenge(c)
        return poll(id,secret,c)
    }
}

private fun Context.copyBaiduUserCode(value:String) {
    val clip=ClipData.newPlainText("Baidu device code",value)
    if(Build.VERSION.SDK_INT>=Build.VERSION_CODES.TIRAMISU)
        clip.description.extras=PersistableBundle().apply { putBoolean(ClipDescription.EXTRA_IS_SENSITIVE,true) }
    getSystemService(ClipboardManager::class.java).setPrimaryClip(clip)
}

@Composable
internal fun BaiduOfficialAuth(onAuthorized: (String) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var note by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    val file = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            try {
                val grant = withContext(Dispatchers.IO) {
                    context.contentResolver.openInputStream(uri)!!.use { baiduGrant(readGrantFile(it)).toString() }
                }
                onAuthorized(grant); note = bi("已读入授权，正在交给 NAS。","Grant loaded. Submitting to the NAS.")
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { note = bi("授权文件无效。请选择这个账号的 OAuth JSON。","Choose a valid OAuth JSON for this account.") }
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        run {
            var expanded by remember { mutableStateOf(true) }
            var id by remember { mutableStateOf("") }; var secret by remember { mutableStateOf("") }
            var challenge by remember { mutableStateOf<BaiduDeviceAuth.Challenge?>(null) }
            TextButton({expanded = !expanded}, enabled = !busy) { Text(bi("用百度官方设备码授权","Authorize with a Baidu device code")) }
            if (expanded) {
                Text(bi("使用已获网盘权限的百度应用。点下方按钮将在浏览器标签页打开百度官方验证页，粘贴用户码同意后关闭标签页返回即可；无需带码回 App。也可导入已有授权。",
                    "Use a Baidu app with Netdisk permission. Tapping below opens Baidu’s official verification page in a browser tab. Paste the code, approve, then close the tab to return—no code needed back here."), style=MaterialTheme.typography.bodySmall)
                OutlinedTextField(id,{id=it},enabled=!busy,modifier=Modifier.fillMaxWidth(),label={Text("AppKey")},singleLine=true)
                OutlinedTextField(secret,{secret=it},enabled=!busy,modifier=Modifier.fillMaxWidth(),label={Text("SecretKey")},singleLine=true,visualTransformation=PasswordVisualTransformation())
                Button({
                    scope.launch {
                        busy=true;note=""
                        try {
                            val service=BaiduDeviceAuth()
                            val grant=service.authorize(id.trim(),secret){ch->
                                challenge=ch
                                context.copyBaiduUserCode(ch.user)
                                note=if(context.openCloudAuthorization("baidu",ch.url))
                                    bi("已复制用户码。请在刚打开的百度网页粘贴并同意，完成后直接关掉网页回 SynoHub（无需带码回来）。","User code copied. Paste and approve on Baidu’s page, then return to SynoHub (no code needed back).")
                                else bi("已取得设备码，当前没有应用可打开授权页。","Device code received; no app can open the verification page.")
                            }
                            onAuthorized(grant.toString()); secret=""; note=bi("百度已授权，正在交给 NAS。","Baidu authorized. Submitting to the NAS.")
                        } catch(e:CancellationException){throw e}
                        catch(_:Exception){note=bi("百度授权未完成。检查应用权限、网络或重新获取设备码。","Baidu authorization did not finish. Check the app, network, or request a new code.")}
                        finally{busy=false;challenge=null}
                    }
                },enabled=!busy && id.isNotBlank() && secret.isNotBlank(),modifier=Modifier.fillMaxWidth(),shape=RoundedCornerShape(12.dp),contentPadding=PaddingValues(horizontal=16.dp,vertical=10.dp)){
                    Column(Modifier.fillMaxWidth()){
                        Text(bi("复制设备码并前往百度授权","Copy device code and continue to Baidu"))
                        Text(bi("去向：浏览器打开百度验证页 · 同意后直接回来，不用带码","Opens Baidu browser tab · return automatically, no code back"),
                            style=MaterialTheme.typography.labelSmall,color=LocalContentColor.current.copy(alpha=0.82f))
                    }
                }
                challenge?.let { c ->
                    androidx.compose.foundation.text.selection.SelectionContainer { Text(bi("设备码：","Device code: ")+c.user) }
                    TextButton({context.copyBaiduUserCode(c.user)}) { Text(bi("重新复制用户码","Copy user code again")) }
                    TextButton({if(!context.openCloudAuthorization("baidu",c.url))note=bi("没有可打开授权链接的应用或浏览器。","No app or browser is available for this authorization link.")}) {
                        Text(bi("重新打开百度验证页（在网页填码，回来不用填）","Reopen Baidu verification page (enter code there, no code back)"))
                    }
                }
            }
        }
        TextButton({file.launch(arrayOf("application/json","text/*","application/octet-stream"))},enabled=!busy){Text(bi("从文件导入授权 JSON","Import OAuth JSON file"))}
        if (note.isNotEmpty()) Text(note,style=MaterialTheme.typography.bodySmall)
    }
}
