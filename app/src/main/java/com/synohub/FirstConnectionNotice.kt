package com.synohub

import android.content.Context
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.synohub.core.dsm.bi

internal object ConnectionNotice {
    private fun prefs(c: Context) = c.getSharedPreferences("connection_notice", Context.MODE_PRIVATE)
    fun accepted(c: Context) = prefs(c).getInt("revision", 0) == 1
    fun accept(c: Context) = prefs(c).edit().putInt("revision", 1).commit()
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun FirstConnectionNotice(onAgree: () -> Unit, onExit: () -> Unit) {
    var checked by rememberSaveable { mutableStateOf(false) }
    Surface(Modifier.fillMaxSize()) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .safeDrawingPadding(),
            contentAlignment = Alignment.TopCenter
        ) {
            Column(
                modifier = Modifier
                    .fillMaxHeight()
                    .widthIn(max = 600.dp)
                    .padding(horizontal = 20.dp)
            ) {
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .verticalScroll(rememberScrollState())
                        .padding(vertical = 18.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text(
                        bi("使用前说明", "Before You Start"),
                        style = MaterialTheme.typography.headlineMedium,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        bi(
                            "在连接您的群晖 NAS 前，请先了解数据如何传输以及如何保护设备安全。",
                            "Before connecting to your Synology NAS, review how traffic is routed and how your data stays protected."
                        ),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    NoticeItem(
                        title = bi("1. 文件与数据怎么传输？", "1. How are files transferred?"),
                        body = bi(
                            "在同一局域网内时，App 会优先直连您的群晖 NAS，不经过外网。身处外网时，配置好远程连接（EasyTier）后可通过加密通道访问群晖。手机相册备份会把选中的照片和视频直接发送给 NAS；网盘与 NAS 互传时，手机仅下发操作指令，文件本身由群晖在后台直接传输。",
                            "On your home Wi-Fi, the app connects directly to your NAS over the LAN. When away, once EasyTier is configured, it connects through an encrypted tunnel. Phone backups upload selected media straight to the NAS; cloud-to-NAS transfers run directly on your NAS after your phone sends the command."
                        )
                    )
                    NoticeItem(
                        title = bi("2. 远程连接（打洞与中继）如何工作？", "2. How does remote tunneling work?"),
                        body = bi(
                            "开启远程连接后，手机与群晖会联系引导节点确认彼此在线位置。网络环境允许时，两端会直接建立点对点（P2P）加密连接；若所在网络限制严格导致直连失败，加密流量可能经过中继服务器转发，或暂时无法连通。同一组网内的节点可以看到彼此的接入网络地址。",
                            "When remote tunneling is enabled, your phone and NAS contact a bootstrap node to locate each other. When network conditions permit, they communicate directly over an encrypted P2P tunnel; otherwise encrypted traffic may travel via a relay or fail to connect. Participating peers can see network addresses."
                        )
                    )
                    NoticeItem(
                        title = bi("3. 会不会把群晖后台暴露到公网？", "3. Does this expose DSM to the public internet?"),
                        body = bi(
                            "使用本应用的默认配置，不会把群晖 5000/5001 管理端口发布到公网，也不会开启 UPnP、新增路由器端口映射或将您的 NAS 当作外部网络中继。只有持有同一组网密钥并通过加密通道接入的设备才能访问服务，且每次访问仍必须验证群晖账号密码。",
                            "Default setup never publishes DSM ports 5000/5001, enables UPnP, adds router port forwarding, or uses your NAS as a public relay. Only devices holding the same network secret can enter the tunnel, and DSM login credentials are still required."
                        )
                    )
                    NoticeItem(
                        title = bi("4. 您需要注意的安全事项", "4. Security responsibilities"),
                        body = bi(
                            "配网文件与分享码内含组网密钥，请妥善保管并勿公开分享。本应用不会关闭您此前已在路由器或群晖上开启的端口转发、反向代理或放行规则。请保持群晖防火墙开启、尽量使用 HTTPS 并及时更新 DSM。本说明不构成对您家庭网络公网暴露情况的检测。",
                            "Keep pairing files and share codes private because they contain your network secret. Existing port forwarding, reverse proxies, or firewall rules remain under your control. Keep the NAS firewall enabled, use HTTPS, and update DSM regularly. This notice is not an external exposure audit of your network."
                        )
                    )
                }

                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("notice-checkbox")
                            .toggleable(value = checked, role = Role.Checkbox, onValueChange = { checked = it })
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Checkbox(checked, onCheckedChange = null)
                        Spacer(Modifier.width(10.dp))
                        Text(
                            bi("我已阅读并了解上述传输方式与安全说明", "I have read and understood this connection and security notice"),
                            style = MaterialTheme.typography.bodyMedium
                        )
                    }
                }

                FlowRow(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    TextButton(
                        onClick = onExit,
                        modifier = Modifier.testTag("notice-decline")
                    ) {
                        Text(bi("不同意，退出", "Decline and exit"), maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
                    }
                    Button(
                        onClick = onAgree,
                        enabled = checked,
                        modifier = Modifier.testTag("notice-continue"),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Text(bi("同意并继续", "Agree and continue"), maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }
}

@Composable
private fun NoticeItem(title: String, body: String) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            Text(body, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
