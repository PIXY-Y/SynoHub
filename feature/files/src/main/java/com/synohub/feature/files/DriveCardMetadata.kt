package com.synohub.feature.files

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Diamond
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.synohub.core.dsm.DsmFormatters
import com.synohub.core.dsm.bi
import kotlinx.serialization.json.*

internal data class DriveCardMetadata(
    val account: String? = null,
    val membership: String? = null,
    val used: Long? = null,
    val total: Long? = null
) {
    companion object {
        fun from(info: JsonObject) = DriveCardMetadata(
            info["account"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() },
            info["membership"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() },
            info["used_bytes"]?.jsonPrimitive?.longOrNull?.takeIf { it >= 0 },
            info["total_bytes"]?.jsonPrimitive?.longOrNull?.takeIf { it > 0 }
        )
    }
}

private data class DriveMark(val name: String, val letters: String, val color: Color)
private fun mark(driver: String) = when (driver) {
    "Quark" -> DriveMark(bi("夸克网盘", "Quark"), "Q", Color(0xff3157db))
    "BaiduNetdisk" -> DriveMark(bi("百度网盘", "Baidu Netdisk"), "百度", Color(0xff1559bb))
    "AliyundriveOpen" -> DriveMark(bi("阿里云盘", "Aliyun Drive"), "阿里", Color(0xff7142be))
    "115 Open" -> DriveMark(bi("115网盘", "115 Drive"), "115", Color(0xff1564ba))
    "Onedrive" -> DriveMark("OneDrive", "OD", Color(0xff0073b6))
    "GoogleDrive" -> DriveMark("Google Drive", "GD", Color(0xff18804b))
    "WebDav" -> DriveMark("WebDAV", "DAV", Color(0xff4c6577))
    else -> DriveMark(driver, "☁", Color(0xff53677b))
}

// Only named paid tiers reported by this provider get a badge. An unfamiliar
// plan is displayed verbatim without guessing its membership benefits.
internal fun showProviderVip(driver: String, tier: String?) = when(driver) {
    "Quark" -> tier in setOf("VIP", "SVIP", "Z_VIP", "MINI_VIP", "SUPER_VIP")
    "BaiduNetdisk" -> tier == "VIP" || tier == "SVIP"
    "115 Open" -> tier in setOf("VIP", "SVIP", "VIP会员", "普通VIP", "普通会员", "年费VIP", "超级VIP", "超级会员", "年费会员", "永久VIP", "永久会员")
    else -> false
}

@Composable internal fun DriveProviderMark(driver: String) {
    val badge = mark(driver)
    Box(Modifier.size(40.dp).clip(RoundedCornerShape(10.dp)).background(badge.color)
        .semantics { contentDescription = badge.name }, contentAlignment = Alignment.Center) {
        Text(badge.letters, color = Color.White, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelLarge)
    }
}

@Composable internal fun DriveAccountDetails(
    driver: String,
    meta: DriveCardMetadata?,
    supported: Boolean,
    ready: Boolean,
    driveName: String = ""
) {
    val unknown = bi("未提供", "Not provided")
    val color = MaterialTheme.colorScheme.onSurfaceVariant
    val style = MaterialTheme.typography.labelSmall
    val providerName = mark(driver).name
    if (!driveName.equals(providerName, ignoreCase = true)) {
        Text(providerName, color = color, style = style)
    }
    if (!supported) {
        Text(bi("在「NAS 套件」中更新后可查看账户和容量", "Update in NAS packages to see account and storage"), color = color, style = style)
        return
    }
    if (meta == null && ready) {
        Text(bi("正在读取网盘信息…", "Loading drive details…"), color = color, style = style)
        return
    }
    val account = meta?.account ?: unknown
    val member = when (meta?.membership) {
        "FREE", "NORMAL" -> bi("普通用户", "Free")
        "EXPIRED" -> bi("已过期", "Expired")
        else -> meta?.membership ?: unknown
    }
    val used = meta?.used?.let(DsmFormatters::formatBytes) ?: unknown
    val total = meta?.total?.let(DsmFormatters::formatBytes) ?: unknown
    Text(bi("账号：$account", "Account: $account"), color = color, style = style, maxLines = 1, overflow = TextOverflow.Ellipsis)
    if (showProviderVip(driver, meta?.membership)) {
        val provider = mark(driver)
        Row(Modifier.testTag("cloud-vip-badge").clip(RoundedCornerShape(6.dp)).background(provider.color)
            .padding(horizontal = 6.dp, vertical = 2.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Icon(Icons.Outlined.Diamond, null, Modifier.size(15.dp), tint = Color.White)
            Text("${provider.name} · $member", style = style, fontWeight = FontWeight.Bold, color = Color.White)
        }
    } else {
        Text(bi("会员：$member", "Membership: $member"), color = color, style = style)
    }
    Text(bi("已用 $used / 总量 $total", "Used $used / Total $total"), color = color, style = style)
}
