package com.synohub.ui.login

import com.synohub.feature.files.hasUsablePairing
import android.content.Context
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.synohub.core.dsm.*
import com.synohub.core.network.RoutePreference
import com.synohub.ui.theme.LiveGlassOpacityPreview
import com.synohub.ui.theme.LiveNeonNixiePreview
import com.synohub.ui.theme.LocalGlassOpacity
import com.synohub.ui.theme.LocalVisualStyle
import com.synohub.ui.theme.ThemeMode
import kotlin.math.roundToInt

internal object OnboardingPrefs {
    private const val PREFS_NAME = "synohub_onboarding"
    private const val KEY_COMPLETED = "completed_v1"

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun isCompleted(context: Context): Boolean = prefs(context).getBoolean(KEY_COMPLETED, false)

    fun markCompleted(context: Context) {
        prefs(context).edit().putBoolean(KEY_COMPLETED, true).commit()
    }
}

@Composable
internal fun OnboardingProgressDots(currentStep: Int, totalSteps: Int = 4, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically
    ) {
        for (i in 1..totalSteps) {
            val active = i == currentStep
            val done = i < currentStep
            Box(
                modifier = Modifier
                    .padding(horizontal = 4.dp)
                    .height(6.dp)
                    .width(if (active) 24.dp else 8.dp)
                    .clip(CircleShape)
                    .background(
                        when {
                            active -> MaterialTheme.colorScheme.primary
                            done -> MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)
                            else -> MaterialTheme.colorScheme.outlineVariant
                        }
                    )
            )
        }
    }
}

/** An incomplete manual profile still belongs to its owner; do not replace it by installing a new network. */
internal fun ServerProfile.hasEasyTierSettings() = with(easyTier) {
    networkName.isNotBlank() || nasVirtualIp.isNotBlank() || networkSecret.isNotBlank()
}

/** Null means keep the working route until the user has paired or supplied a usable profile. */
internal fun ServerProfile.onboardingRoute(pref: RoutePreference): ServerProfile? {
    val tunnel = easyTier.copy(enabled = pref != RoutePreference.LAN_ONLY)
    return if (pref == RoutePreference.EASYTIER_ONLY && !tunnel.hasUsablePairing()) null
    else copy(routePreference = pref, easyTier = tunnel)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun OnboardingSetupSteps(
    step: Int,
    profile: ServerProfile,
    isDetectingEasyTier: Boolean,
    easyTierDetectStatus: String?,
    onSelectNetworkMode: (RoutePreference) -> Unit,
    onRetryEasyTierDetect: () -> Unit,
    onInstallAndPair: () -> Unit,
    onPasteEasyTierConfig: (String) -> String?,
    themeMode: ThemeMode,
    onChangeThemeMode: (ThemeMode) -> Unit,
    visualStyle: VisualStyle,
    onChangeVisualStyle: (VisualStyle) -> Unit,
    glassOpacity: Float,
    onChangeGlassOpacity: (Float) -> Unit,
    appLanguage: AppLanguage,
    onChangeLanguage: (AppLanguage) -> Unit,
    onPrevStep: () -> Unit,
    onNextStep: () -> Unit,
    onFinish: () -> Unit
) {
    var showPaste by remember { mutableStateOf(false) }
    var pasteText by remember { mutableStateOf("") }
    var pasteFeedback by remember { mutableStateOf<String?>(null) }

    Surface(Modifier.fillMaxSize()) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .safeDrawingPadding()
                .imePadding(),
            contentAlignment = Alignment.TopCenter
        ) {
            Column(
                modifier = Modifier
                    .fillMaxHeight()
                    .widthIn(max = 540.dp)
                    .padding(horizontal = 20.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                OnboardingProgressDots(currentStep = step)

                Column(
                    modifier = Modifier
                        .weight(1f)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(9.dp)
                ) {
                    when (step) {
                        2 -> {
                            Text(
                                bi("选择连接模式", "Choose Connection Mode"),
                                style = MaterialTheme.typography.headlineSmall,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                bi(
                                    "在家可直接局域网连接；如果在外网也要访问家里群晖，请选择自动切换或开启 EasyTier。",
                                    "Use LAN at home, or enable EasyTier for encrypted remote access away from home."
                                ),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )

                            val modes = listOf(
                                Triple(
                                    RoutePreference.AUTO,
                                    bi("自动切换（推荐）", "Auto Switch (Recommended)"),
                                    bi("在家优先走局域网，出门自动切到 EasyTier 加密隧道（将自动读取群晖 EasyTier 配置）",
                                        "Uses LAN at home and automatically switches to EasyTier outside")
                                ),
                                Triple(
                                    RoutePreference.EASYTIER_ONLY,
                                    bi("开启 EasyTier 打洞", "Enable EasyTier Tunnel"),
                                    if (androidx.compose.ui.platform.LocalContext.current.resources.getBoolean(com.synohub.core.dsm.R.bool.synohub_bundles_nas_packages))
                                        bi("使用已有的 EasyTier 配置，或在新群晖上一键安装并配对","Use existing EasyTier settings, or install and pair a new NAS")
                                    else bi("使用已有配置；新群晖请先手动安装 Connect，再在这里配对。","Use existing settings, or manually install Connect on a new NAS and pair here.")
                                ),
                                Triple(
                                    RoutePreference.LAN_ONLY,
                                    bi("纯局域网使用", "LAN Only"),
                                    bi("仅在同一个局域网内使用，不开启 EasyTier 打洞与远程连接",
                                        "Use only on your local network without remote tunneling")
                                )
                            )
                            modes.forEach { (pref, title, desc) ->
                                OnboardingChoiceCard(
                                    selected = profile.routePreference == pref,
                                    icon = when (pref) {
                                        RoutePreference.AUTO -> Icons.Outlined.AutoAwesome
                                        RoutePreference.EASYTIER_ONLY -> Icons.Outlined.Hub
                                        RoutePreference.LAN_ONLY -> Icons.Outlined.Wifi
                                    },
                                    title = title,
                                    subtitle = desc,
                                    onClick = { onSelectNetworkMode(pref) }
                                )
                            }

                            if (profile.routePreference != RoutePreference.LAN_ONLY) {
                                Surface(
                                    shape = RoundedCornerShape(16.dp),
                                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                        if (isDetectingEasyTier) {
                                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                                CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                                                Text(bi("正在读取群晖已有的 EasyTier 配置…", "Checking your NAS for existing EasyTier settings…"), style = MaterialTheme.typography.bodyMedium)
                                            }
                                        } else {
                                            Text(
                                                easyTierDetectStatus ?: if (profile.easyTier.enabled && profile.easyTier.hasUsablePairing()) {
                                                    bi("EasyTier 已配置就绪：${profile.easyTier.networkName} (${profile.easyTier.nasVirtualIp})",
                                                        "EasyTier ready: ${profile.easyTier.networkName} (${profile.easyTier.nasVirtualIp})")
                                                } else {
                                                    bi("等待从群晖读取 EasyTier 配置", "Ready to auto-configure EasyTier from NAS")
                                                },
                                                style = MaterialTheme.typography.bodySmall,
                                                color = if (profile.easyTier.enabled && profile.easyTier.hasUsablePairing()) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                            FlowRow(
                                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                                verticalArrangement = Arrangement.spacedBy(6.dp)
                                            ) {
                                                OutlinedButton(onClick = onRetryEasyTierDetect) {
                                                    Text(bi("重新一键读取", "Re-detect"), maxLines = 1, softWrap = false)
                                                }
                                                TextButton(onClick = { pasteFeedback = null; showPaste = true }) {
                                                    Text(bi("手动粘贴配置", "Paste config"), maxLines = 1, softWrap = false)
                                                }
                                            }
                                        }
                                        if (!isDetectingEasyTier) {
                                            FilledTonalButton(onClick = onInstallAndPair) {
                                                Text(if (profile.easyTier.hasUsablePairing()) bi("重新配对 EasyTier", "Pair EasyTier again") else if (androidx.compose.ui.platform.LocalContext.current.resources.getBoolean(com.synohub.core.dsm.R.bool.synohub_bundles_nas_packages))
                                                    bi("一键安装并配对", "Install and pair") else bi("检查套件并配对", "Check package and pair"))
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        3 -> {
                            Text(
                                bi("选择界面外观", "Appearance"),
                                style = MaterialTheme.typography.headlineSmall,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                bi("您可以随时在右上角「工作台 → 应用设置」里修改。", "You can change this anytime in Workspace → App Settings."),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )

                            Text(bi("界面主题风格", "Visual Style"), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                            OnboardingChoiceCard(
                                selected = visualStyle == VisualStyle.CLASSIC,
                                icon = Icons.Outlined.Contrast,
                                title = bi("氖气辉光（默认）", "Neon Nixie (Default)"),
                                subtitle = bi("黑曜石深色玻璃与单色氖橙灯丝辉光", "Obsidian smoked glass with single-hue neon filament"),
                                onClick = { onChangeVisualStyle(VisualStyle.CLASSIC) }
                            )
                            AnimatedVisibility(visible = visualStyle == VisualStyle.CLASSIC) {
                                LiveNeonNixiePreview()
                            }
                            OnboardingChoiceCard(
                                selected = visualStyle == VisualStyle.GLASS,
                                icon = Icons.Outlined.BlurOn,
                                title = bi("液态玻璃", "Liquid Glass"),
                                subtitle = bi("通透浅/深双色悬浮玻璃卡片与胶囊底栏", "Translucent light/dark liquid glass with frosted Dock"),
                                onClick = { onChangeVisualStyle(VisualStyle.GLASS) }
                            )
                            AnimatedVisibility(visible = visualStyle == VisualStyle.GLASS) {
                                val isGlass = LocalVisualStyle.current == VisualStyle.GLASS
                                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                    Text(bi("明暗模式（液态玻璃）", "Brightness (Liquid Glass)"), style = MaterialTheme.typography.labelLarge)
                                    ThemeMode.entries.forEach { mode ->
                                        OnboardingChoiceCard(
                                            selected = themeMode == mode,
                                            icon = when (mode) {
                                                ThemeMode.SYSTEM -> Icons.Outlined.BrightnessAuto
                                                ThemeMode.LIGHT -> Icons.Outlined.LightMode
                                                ThemeMode.DARK -> Icons.Outlined.DarkMode
                                            },
                                            title = mode.displayLabel(),
                                            subtitle = when (mode) {
                                                ThemeMode.SYSTEM -> bi("自动随手机系统深浅色切换", "Match device dark/light mode")
                                                ThemeMode.LIGHT -> bi("明亮通透的浅色界面", "Clean bright interface")
                                                ThemeMode.DARK -> bi("柔和护眼的暗色界面", "Low-light dark interface")
                                            },
                                            onClick = { onChangeThemeMode(mode) }
                                        )
                                    }
                                    Surface(
                                        shape = RoundedCornerShape(16.dp),
                                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                                        border = if (isGlass) BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant) else null,
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Column(Modifier.padding(horizontal = 14.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                                Text(bi("毛玻璃透明度", "Glass Opacity"), style = MaterialTheme.typography.labelLarge)
                                                Text("${(glassOpacity * 100).roundToInt()}%", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                                            }
                                            LiveGlassOpacityPreview(glassOpacity = glassOpacity)
                                            Slider(
                                                value = glassOpacity,
                                                onValueChange = onChangeGlassOpacity,
                                                valueRange = AppVisualState.MIN_GLASS_OPACITY..AppVisualState.MAX_GLASS_OPACITY
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        else -> {
                            Text(
                                bi("选择界面语言", "Choose Language"),
                                style = MaterialTheme.typography.headlineSmall,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                bi("语言切换后立即生效。", "Changes take effect immediately."),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )

                            val langs = listOf(
                                Triple(AppLanguage.SYSTEM, bi("跟随系统", "System Default"), bi("根据手机系统语言自动选择中文或英文", "Follow device language")),
                                Triple(AppLanguage.ZH, "简体中文", bi("始终使用简体中文界面", "Always use Simplified Chinese")),
                                Triple(AppLanguage.EN, "English", bi("始终使用英文界面", "Always use English"))
                            )
                            langs.forEach { (lang, title, desc) ->
                                OnboardingChoiceCard(
                                    selected = appLanguage == lang,
                                    icon = Icons.Outlined.Translate,
                                    title = title,
                                    subtitle = desc,
                                    onClick = { onChangeLanguage(lang) }
                                )
                            }
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    if (step > 2) {
                        OutlinedButton(
                            onClick = onPrevStep,
                            modifier = Modifier.weight(1f).height(48.dp),
                            shape = RoundedCornerShape(14.dp)
                        ) {
                            Text(bi("上一步", "Back"))
                        }
                    }
                    Button(
                        onClick = { if (step < 4) onNextStep() else onFinish() },
                        enabled = !(step == 2 && isDetectingEasyTier && profile.routePreference != RoutePreference.LAN_ONLY),
                        modifier = Modifier.weight(2f).height(48.dp),
                        shape = RoundedCornerShape(14.dp)
                    ) {
                        Text(
                            if (step < 4) bi("下一步", "Continue")
                            else bi("开始使用 SynoHub", "Enter SynoHub")
                        )
                    }
                }
            }
        }
    }

    if (showPaste) {
        AlertDialog(
            onDismissRequest = { showPaste = false },
            title = { Text(bi("粘贴 EasyTier 配置或分享码", "Paste EasyTier Config")) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = pasteText,
                        onValueChange = { pasteText = it },
                        minLines = 4,
                        maxLines = 8,
                        modifier = Modifier.fillMaxWidth(),
                        placeholder = { Text(bi("synohub://join/... 或 TOML / YAML", "synohub://join/... or TOML / YAML")) }
                    )
                    pasteFeedback?.let {
                        Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val err = onPasteEasyTierConfig(pasteText)
                    if (err == null) showPaste = false else pasteFeedback = err
                }) { Text(bi("解析并应用", "Apply")) }
            },
            dismissButton = {
                TextButton(onClick = { showPaste = false }) { Text(bi("取消", "Cancel")) }
            }
        )
    }
}

@Composable
private fun OnboardingChoiceCard(
    selected: Boolean,
    icon: ImageVector,
    title: String,
    subtitle: String,
    onClick: () -> Unit
) {
    val isGlass = LocalVisualStyle.current == VisualStyle.GLASS
    val opacity = LocalGlassOpacity.current
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(18.dp),
        color = when {
            selected -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = if (isGlass) opacity else 1f)
            else -> MaterialTheme.colorScheme.surfaceContainerLow
        },
        border = if (selected) {
            BorderStroke(1.5.dp, MaterialTheme.colorScheme.primary)
        } else if (isGlass) {
            BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
        } else null,
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 11.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Icon(
                icon,
                contentDescription = null,
                tint = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
            )
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface
                )
                Text(
                    subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.85f) else MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            if (selected) {
                Icon(Icons.Outlined.CheckCircle, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
            }
        }
    }
}
