package com.synohub.ui

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.synohub.core.dsm.bi
import com.synohub.core.dsm.DsmClient
import com.synohub.core.dsm.readWiredWakeMac
import com.synohub.core.network.WakeOnLan
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.io.IOException

private fun Context.wakePrefs() = getSharedPreferences("synohub_wol", Context.MODE_PRIVATE)

/** A failed optional lookup leaves manual MAC entry available, without changing sign-in. */
internal suspend fun cacheWakeMac(context: Context, client: DsmClient, lanHost: String) {
    val host = lanHost.trim().lowercase()
    val prefs = context.wakePrefs()
    if (host.isBlank() || prefs.contains(host)) return
    val mac = try { client.readWiredWakeMac(host) }
        catch (e: CancellationException) { throw e }
        catch (_: Exception) { null }
    if (mac != null && !prefs.contains(host)) prefs.edit().putString(host, mac).apply()
}

@Composable
fun WakeNasDialog(lanHost: String, onDismiss: () -> Unit) {
    val context = LocalContext.current.applicationContext
    val prefs = remember(context) { context.wakePrefs() }
    val host = lanHost.trim().lowercase()
    var mac by remember(host) { mutableStateOf(prefs.getString(host, "").orEmpty()) }
    var busy by remember { mutableStateOf(false) }
    var status by remember(host) { mutableStateOf("") }
    val canonical = WakeOnLan.canonicalMac(mac)
    val scope = rememberCoroutineScope()
    AlertDialog(onDismissRequest = { if (!busy) onDismiss() }, title = { Text(bi("局域网唤醒 NAS", "Wake NAS on LAN")) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(if (host.isEmpty()) bi("请先填写 NAS 的局域网地址。", "Set the NAS LAN address first.") else bi("NAS 局域网地址：", "NAS LAN address: ") + host)
                Text(bi("NAS 须保持接电、网线连接，并已在 DSM「控制面板 → 硬件和电源」启用局域网唤醒。手机须在同一局域网，EasyTier 无法唤醒已关机的节点。", "Keep the NAS plugged in and wired, and enable Wake-on-LAN in DSM → Control Panel → Hardware & Power. Connect this device to the same LAN; an offline NAS cannot receive EasyTier traffic."), style = MaterialTheme.typography.bodySmall)
                OutlinedTextField(value = mac, onValueChange = { mac = it; status = "" }, enabled = !busy, singleLine = true,
                    label = { Text(bi("NAS 有线网口 MAC 地址", "Wired NAS MAC address")) },
                    placeholder = { Text("00:11:22:33:44:55") },
                    modifier = Modifier.fillMaxWidth())
                if (status.isNotEmpty()) Text(status, style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = {
            TextButton(enabled = !busy && canonical != null && host.isNotEmpty(), onClick = {
                val address = canonical ?: return@TextButton
                prefs.edit().putString(host, address).apply()
                busy = true
                scope.launch {
                    try {
                        status = if (WakeOnLan.send(context, host, address))
                            bi("已发送唤醒包；请等待 NAS 启动后重新连接。", "Wake packet sent. Reconnect after the NAS starts.")
                        else bi("未找到与 NAS 同网段的 Wi-Fi 或有线网络，没有发送。", "No Wi-Fi or Ethernet interface shares the NAS subnet. No packet sent.")
                    } catch (e: IOException) {
                        status = bi("唤醒包发送失败：", "Could not send the wake packet: ") + e.localizedMessage.orEmpty()
                    } catch (e: SecurityException) {
                        status = bi("系统未允许局域网访问。", "Local network access is not allowed by the system.")
                    } finally { busy = false }
                }
            }) { Text(bi("发送唤醒包", "Send wake packet")) }
        },
        dismissButton = { TextButton(enabled = !busy, onClick = onDismiss) { Text(bi("关闭", "Close")) } })
}
