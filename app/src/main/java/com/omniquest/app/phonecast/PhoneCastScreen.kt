package com.omniquest.app.phonecast

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.draw.clip
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.VolumeOff
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AspectRatio
import androidx.compose.material.icons.rounded.Cast
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.GridView
import androidx.compose.material.icons.rounded.HighQuality
import androidx.compose.material.icons.rounded.Hub
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material.icons.rounded.PhotoCamera
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Smartphone
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import dev.questui.QuestDropdownButton
import dev.questui.QuestDropdownSize
import dev.questui.QuestTextField
import dev.questui.QuestVerificationCodeField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.omniquest.app.OmniContainer
import com.omniquest.app.ui.VisionButtonStyle
import com.omniquest.app.ui.VisionChevronTrailing
import com.omniquest.app.ui.VisionCircleGlassButton
import com.omniquest.app.ui.VisionContentList
import com.omniquest.app.ui.VisionGlassActionButton
import com.omniquest.app.ui.VisionGroup
import com.omniquest.app.ui.VisionHeroStatusCard
import com.omniquest.app.ui.VisionNavEntry
import com.omniquest.app.ui.VisionRow
import com.omniquest.app.ui.VisionSliderTableRow
import com.omniquest.app.ui.VisionToggleRow
import com.omniquest.app.ui.VisionToolSplitPane
import kotlinx.coroutines.launch

private enum class OmniLinkTab(
    val id: String,
    val title: String,
    val icon: ImageVector,
    val group: String = ""
) {
    DEVICES("devices", "设备连接", Icons.Rounded.Smartphone, ""),
    QUALITY("quality", "画质与音频", Icons.Rounded.HighQuality, ""),
    INTERCONNECT("interconnect", "互联增强", Icons.Rounded.Hub, ""),
    WEB_CAST("web_cast", "投屏到网页", Icons.Rounded.Cast),
    WINDOWS("windows", "活跃窗口", Icons.Rounded.GridView, "多窗口")
}

@Composable
fun PhoneCastScreen(onBack: (() -> Unit)? = null, onStartWebCast: () -> Unit) {
    val context = LocalContext.current
    val controller = remember(context) { OmniContainer.get(context).phoneCast }
    val config by controller.config.collectAsState()
    val runtime by controller.runtime.collectAsState()
    val scope = rememberCoroutineScope()

    var selectedTab by remember { mutableStateOf(OmniLinkTab.DEVICES) }
    var showManualConnectPrompt by remember { mutableStateOf(false) }
    var manualHost by remember { mutableStateOf(config.savedDevices.firstOrNull()?.host ?: "") }
    var manualPort by remember { mutableStateOf((config.savedDevices.firstOrNull()?.port ?: 5555).toString()) }

    var showPairingPrompt by remember { mutableStateOf(false) }
    var pairHost by remember { mutableStateOf(config.savedDevices.firstOrNull()?.host ?: "") }
    var pairPort by remember { mutableStateOf("") }
    var pairCode by remember { mutableStateOf("") }
    var pairingBusy by remember { mutableStateOf(false) }
    var pairingError by remember { mutableStateOf<String?>(null) }

    var showPresetPicker by remember { mutableStateOf(false) }
    var showCodecPicker by remember { mutableStateOf(false) }
    var showResolutionPicker by remember { mutableStateOf(false) }
    var showFpsPicker by remember { mutableStateOf(false) }
    var showAspectPicker by remember { mutableStateOf(false) }
    var showDpiPicker by remember { mutableStateOf(false) }
    var showAudioCodecPicker by remember { mutableStateOf(false) }
    var showAudioBufferPicker by remember { mutableStateOf(false) }
    var showDownloadsPicker by remember { mutableStateOf(false) }
    var phoneDownloads by remember { mutableStateOf<List<String>>(emptyList()) }

    val navEntries = remember(runtime.activeSessions.size) {
        OmniLinkTab.entries.map { tab ->
            VisionNavEntry(
                id = tab.id,
                label = tab.title,
                icon = tab.icon,
                group = tab.group,
                count = if (tab == OmniLinkTab.WINDOWS && runtime.activeSessions.isNotEmpty()) {
                    runtime.activeSessions.size.toString()
                } else null
            )
        }
    }

    VisionToolSplitPane(
        windowTitle = "OmniLink",
        pageTitle = selectedTab.title,
        navEntries = navEntries,
        selectedId = selectedTab.id,
        onSelectNav = { id -> selectedTab = OmniLinkTab.entries.first { it.id == id } },
        showBackButton = onBack != null,
        onBack = onBack,
        bannerMessage = runtime.lastToast ?: runtime.lastError,
        headerActions = {
            if (selectedTab == OmniLinkTab.DEVICES) {
                VisionCircleGlassButton(
                    contentDescription = "手动连接",
                    onClick = {
                        OmniLinkPromptLauncher.launchConnectWindow(
                            context = context,
                            initialHost = manualHost,
                            initialPort = manualPort
                        )
                    }
                ) {
                    Icon(Icons.Rounded.Add, contentDescription = null, tint = Color.White, modifier = Modifier.size(20.dp))
                }
                VisionCircleGlassButton(
                    contentDescription = "扫描局域网",
                    onClick = { controller.startMdnsDiscovery() }
                ) {
                    Icon(Icons.Rounded.Refresh, contentDescription = null, tint = Color.White, modifier = Modifier.size(20.dp))
                }
            }
        }
    ) {
        VisionContentList {
            when (selectedTab) {
                OmniLinkTab.DEVICES -> {
                    item {
                        VisionHeroStatusCard(
                            icon = Icons.Rounded.Smartphone,
                            accent = if (runtime.connected) Color(0xFF34D399) else Color(0xFF38BDF8),
                            title = if (runtime.connected) {
                                "${runtime.activeDevice?.model ?: "Android 手机"} 已连接"
                            } else if (runtime.connecting) {
                                runtime.statusText
                            } else {
                                "OmniLink 手机空间互联"
                            },
                            subtitle = if (runtime.connected) {
                                val dev = runtime.activeDevice
                                val bat = runtime.batteryPercent?.let { " · 电量 $it%" }.orEmpty()
                                "Android ${dev?.androidVersion ?: "?"} · ${dev?.host}:${dev?.port}$bat · scrcpy v${runtime.serverVersion}"
                            } else {
                                runtime.lastError ?: "基于 Genymobile/scrcpy 协议 · 手机零安装 · 支持单 App 独立可调比例窗口"
                            },
                            badgeText = if (runtime.connected) "已连接" else if (runtime.connecting) "连接中" else "未连接",
                            badgeColor = if (runtime.connected) Color(0xFF34D399) else Color(0xFF94A3B8),
                            trailing = {
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    if (runtime.connected) {
                                        VisionGlassActionButton("主屏手机页", style = VisionButtonStyle.Primary, icon = Icons.Rounded.GridView) {
                                            controller.jumpToHomeScreenPhoneTab()
                                        }
                                        VisionGlassActionButton("整机镜像", icon = Icons.Rounded.Cast) {
                                            controller.openFullMirrorWindow(context)
                                        }
                                        VisionGlassActionButton("断开", style = VisionButtonStyle.Destructive) {
                                            controller.disconnectPhone()
                                        }
                                    } else {
                                        VisionGlassActionButton("配对码配对", icon = Icons.Rounded.Wifi) {
                                            val discoveredPair = runtime.discoveredDevices.firstOrNull { it.isPairingService }
                                            OmniLinkPromptLauncher.launchPairWindow(
                                                context = context,
                                                initialHost = discoveredPair?.host ?: manualHost,
                                                initialPairPort = discoveredPair?.port?.toString().orEmpty(),
                                                knownConnectPort = manualPort.toIntOrNull()
                                            )
                                        }
                                        VisionGlassActionButton("无线连接手机", style = VisionButtonStyle.Primary, icon = Icons.Rounded.Link) {
                                            OmniLinkPromptLauncher.launchConnectWindow(
                                                context = context,
                                                initialHost = manualHost,
                                                initialPort = manualPort
                                            )
                                        }
                                    }
                                }
                            }
                        )
                    }

                    item {
                        VisionGroup(title = "局域网自动发现（已自动过滤头显本机）") {
                            val discovered = runtime.discoveredDevices
                            if (discovered.isEmpty()) {
                                VisionRow(
                                    title = if (runtime.isScanningMdns) "正在扫描同一 Wi-Fi 下的手机..." else "未发现局域网手机",
                                    subtitle = "请在手机「开发者选项 → 无线调试」中开启；首次连接请先点「使用配对码配对设备」",
                                    icon = Icons.Rounded.Wifi,
                                    iconTint = Color(0xFF38BDF8)
                                )
                            } else {
                                discovered.forEachIndexed { idx, dev ->
                                    val friendlyTitle = dev.displayName.ifBlank { dev.serviceName }
                                    val sub = if (dev.isPairingService) {
                                        "${dev.host}:${dev.port} · 等待 6 位配对码"
                                    } else {
                                        "${dev.host}:${dev.port} · 无线调试连接 (TLS)"
                                    }
                                    VisionRow(
                                        title = friendlyTitle,
                                        subtitle = sub,
                                        icon = if (dev.isPairingService) Icons.Rounded.Link else Icons.Rounded.Smartphone,
                                        iconTint = if (dev.isPairingService) Color(0xFFFBBF24) else Color(0xFF34D399),
                                        showDivider = idx != discovered.lastIndex,
                                        trailing = {
                                            if (dev.isPairingService) {
                                                VisionGlassActionButton("输入配对码", style = VisionButtonStyle.Primary) {
                                                    OmniLinkPromptLauncher.launchPairWindow(
                                                        context = context,
                                                        initialHost = dev.host,
                                                        initialPairPort = dev.port.toString(),
                                                        knownConnectPort = runtime.discoveredDevices.firstOrNull {
                                                            !it.isPairingService && it.host == dev.host
                                                        }?.port
                                                    )
                                                }
                                            } else {
                                                VisionGlassActionButton("连接", style = VisionButtonStyle.Primary) {
                                                    manualHost = dev.host
                                                    manualPort = dev.port.toString()
                                                    controller.connectToPhone(dev.host, dev.port, dev.serviceName)
                                                }
                                            }
                                        }
                                    )
                                }
                            }
                        }
                    }

                    if (config.savedDevices.isNotEmpty()) {
                        item {
                            VisionGroup(title = "已连接过的设备") {
                                config.savedDevices.forEachIndexed { idx, dev ->
                                    val isCurrent = runtime.connected && runtime.activeDevice?.id == dev.id
                                    VisionRow(
                                        title = dev.model,
                                        subtitle = "${dev.host}:${dev.port}" +
                                            (if (dev.autoConnect) " · 自动回连已开" else " · 自动回连已关") +
                                            (if (dev.pinnedTcpIp5555) " · 5555 固定端口" else ""),
                                        icon = Icons.Rounded.Smartphone,
                                        iconTint = if (isCurrent) Color(0xFF34D399) else Color(0xFF94A3B8),
                                        showDivider = idx != config.savedDevices.lastIndex,
                                        onClick = { controller.toggleDeviceAutoConnect(dev.id) },
                                        trailing = {
                                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                                                if (!isCurrent) {
                                                    VisionGlassActionButton("连接", style = VisionButtonStyle.Primary) {
                                                        controller.connectToPhone(dev.host, dev.port, dev.mDnsServiceName)
                                                    }
                                                }
                                                VisionCircleGlassButton(
                                                    contentDescription = "删除设备",
                                                    onClick = { controller.removeSavedDevice(dev.id) }
                                                ) {
                                                    Icon(Icons.Rounded.DeleteOutline, contentDescription = null, tint = Color(0xFFFF6B6B), modifier = Modifier.size(18.dp))
                                                }
                                            }
                                        }
                                    )
                                }
                            }
                        }
                    }

                    item {
                        VisionGroup(title = "无感自动连接与主屏联动") {
                            VisionToggleRow(
                                title = "启动时自动连接上次设备",
                                subtitle = "自动匹配已保存手机的 mDNS 随机端口或固定 IP，静默回连",
                                checked = config.autoConnectOnLaunch,
                                onCheckedChange = { c -> controller.updateConfig { it.copy(autoConnectOnLaunch = c) } },
                                showDivider = true
                            )
                            VisionToggleRow(
                                title = "断线后自动静默重连",
                                subtitle = "Wi-Fi 波动或瞬断时自动重试恢复连接",
                                checked = config.autoReconnectOnDrop,
                                onCheckedChange = { c -> controller.updateConfig { it.copy(autoReconnectOnDrop = c) } },
                                showDivider = true
                            )
                            VisionToggleRow(
                                title = "连接成功后自动跳出主屏幕「手机应用」Tab",
                                subtitle = "在主屏幕直接点击手机 App，以独立可调比例窗口打开",
                                checked = config.autoJumpHomeOnConnect,
                                onCheckedChange = { c -> controller.updateConfig { it.copy(autoJumpHomeOnConnect = c) } },
                                showDivider = true
                            )
                            VisionRow(
                                title = "为当前手机开启固定 5555 端口（tcpip:5555）",
                                subtitle = "开启后下次同 Wi-Fi 按 IP 秒连，不受随机端口影响",
                                icon = Icons.Rounded.Link,
                                iconTint = Color(0xFFFBBF24),
                                trailing = {
                                    VisionGlassActionButton("立即开启", enabled = runtime.connected) {
                                        controller.pinRemoteTcpIp5555()
                                    }
                                }
                            )
                        }
                    }
                }

                OmniLinkTab.QUALITY -> {
                    item {
                        VisionGroup(title = "视频画质与帧率") {
                            VisionRow(
                                title = "画质档位预设",
                                subtitle = config.qualityPreset.summary,
                                icon = Icons.Rounded.Speed,
                                iconTint = Color(0xFF38BDF8),
                                showDivider = true,
                                onClick = { showPresetPicker = true },
                                trailing = { VisionChevronTrailing(config.qualityPreset.label) }
                            )
                            VisionRow(
                                title = "视频编码器",
                                subtitle = "Quest 3 支持 H.265 / AV1 硬件解码",
                                icon = Icons.Rounded.HighQuality,
                                iconTint = Color(0xFFA78BFA),
                                showDivider = true,
                                onClick = { showCodecPicker = true },
                                trailing = { VisionChevronTrailing(config.videoCodec.label) }
                            )
                            VisionRow(
                                title = "分辨率上限",
                                subtitle = "限制虚拟屏长边最大像素",
                                showDivider = true,
                                onClick = { showResolutionPicker = true },
                                trailing = { VisionChevronTrailing(if (config.maxSize == 0) "原生分辨率" else "${config.maxSize}p") }
                            )
                            VisionRow(
                                title = "目标帧率上限",
                                subtitle = "配合 Quest 90 / 120Hz 高刷屏获得丝滑体验",
                                showDivider = true,
                                onClick = { showFpsPicker = true },
                                trailing = { VisionChevronTrailing(if (config.maxFps == 0) "跟随源画面" else "${config.maxFps} FPS") }
                            )
                            VisionSliderTableRow(
                                title = "视频码率",
                                valueLabel = "${config.bitrateMbps} Mbps",
                                value = config.bitrateMbps.toFloat(),
                                valueRange = 2f..40f,
                                steps = 18,
                                showDivider = true,
                                onValueChange = { v ->
                                    controller.updateConfig {
                                        it.copy(bitrateMbps = v.toInt(), qualityPreset = PhoneQualityPreset.CUSTOM)
                                    }
                                }
                            )
                            VisionRow(
                                title = "默认单 App 窗口比例",
                                subtitle = "可在每个独立窗口底部随时热切换比例",
                                icon = Icons.Rounded.AspectRatio,
                                iconTint = Color(0xFF34D399),
                                showDivider = true,
                                onClick = { showAspectPicker = true },
                                trailing = { VisionChevronTrailing(config.defaultAspectMode.label) }
                            )
                            VisionRow(
                                title = "默认虚拟屏 DPI 密度",
                                subtitle = "调低 DPI（如 240）可强制触发手机 App 平板双栏布局",
                                showDivider = true,
                                onClick = { showDpiPicker = true },
                                trailing = { VisionChevronTrailing(if (config.defaultDpi == 0) "随比例自动" else "${config.defaultDpi} DPI") }
                            )
                            VisionToggleRow(
                                title = "超低延迟硬解模式",
                                subtitle = "启用 MediaCodec KEY_LOW_LATENCY 并关闭帧缓冲队列",
                                checked = config.lowLatencyMode,
                                onCheckedChange = { c -> controller.updateConfig { it.copy(lowLatencyMode = c) } },
                                showDivider = true
                            )
                            VisionToggleRow(
                                title = "窗口右上角显示实时 FPS 与码率角标",
                                checked = config.showLiveStatsBadge,
                                onCheckedChange = { c -> controller.updateConfig { it.copy(showLiveStatsBadge = c) } }
                            )
                        }
                    }

                    item {
                        VisionGroup(title = "手机音频转发（Android 11+ 免 Root）") {
                            VisionToggleRow(
                                title = "开启手机声音转发",
                                subtitle = "通过 scrcpy 原生音频流直接转发到 Quest 扬声器/耳机",
                                checked = config.audioEnabled,
                                onCheckedChange = { c -> controller.updateConfig { it.copy(audioEnabled = c) } },
                                showDivider = true
                            )
                            VisionRow(
                                title = "音频编码格式",
                                showDivider = true,
                                onClick = { showAudioCodecPicker = true },
                                trailing = {
                                    QuestDropdownButton(
                                        label = config.audioCodec.label,
                                        size = QuestDropdownSize.Small,
                                        onClick = { showAudioCodecPicker = true }
                                    )
                                }
                            )
                            VisionRow(
                                title = "音频缓冲延迟",
                                showDivider = true,
                                onClick = { showAudioBufferPicker = true },
                                trailing = {
                                    QuestDropdownButton(
                                        label = "${config.audioBufferMs} ms",
                                        size = QuestDropdownSize.Small,
                                        onClick = { showAudioBufferPicker = true }
                                    )
                                }
                            )
                            VisionToggleRow(
                                title = "双端同时发声（audio_dup）",
                                subtitle = "关闭时仅 Quest 播放（手机自动静音），开启时两端同响",
                                checked = config.audioDup,
                                onCheckedChange = { c -> controller.updateConfig { it.copy(audioDup = c) } },
                                showDivider = true
                            )
                            VisionSliderTableRow(
                                title = "投屏主音量",
                                valueLabel = "${(config.masterVolume * 100).toInt()}%",
                                value = config.masterVolume,
                                valueRange = 0f..1f,
                                onValueChange = { v -> controller.updateConfig { it.copy(masterVolume = v) } }
                            )
                        }
                    }
                }

                OmniLinkTab.INTERCONNECT -> {
                    item {
                        VisionGroup(title = "双向剪贴板同步") {
                            VisionToggleRow(
                                title = "开启 Quest ↔ 手机双向剪贴板同步",
                                subtitle = "任意一端复制文本、链接或口令，另一端瞬间同步",
                                checked = config.clipboardSyncEnabled,
                                onCheckedChange = { c -> controller.updateConfig { it.copy(clipboardSyncEnabled = c) } },
                                showDivider = true
                            )
                            if (config.clipboardHistory.isEmpty()) {
                                VisionRow(
                                    title = "暂无剪贴板同步记录",
                                    subtitle = "连接手机后复制任意文字将自动记录在此",
                                    icon = Icons.Rounded.ContentCopy,
                                    iconTint = Color(0xFF94A3B8)
                                )
                            } else {
                                config.clipboardHistory.take(6).forEach { entry ->
                                    VisionRow(
                                        title = entry.text.take(48),
                                        subtitle = "来源：${entry.source}",
                                        icon = Icons.Rounded.ContentCopy,
                                        iconTint = Color(0xFF38BDF8),
                                        showDivider = true,
                                        trailing = {
                                            VisionGlassActionButton("复制") {
                                                controller.copyToBothClipboards(entry.text)
                                            }
                                        }
                                    )
                                }
                                VisionRow(
                                    title = "清空剪贴板历史",
                                    trailing = {
                                        VisionGlassActionButton("清空", style = VisionButtonStyle.Destructive) {
                                            controller.clearClipboardHistory()
                                        }
                                    }
                                )
                            }
                        }
                    }

                    item {
                        VisionGroup(title = "手机通知转发与验证码提取") {
                            VisionToggleRow(
                                title = "监听手机通知并转发到 Quest",
                                subtitle = "点击通知可直接以独立窗口打开对应手机 App",
                                checked = config.notificationForwardEnabled,
                                onCheckedChange = { c -> controller.updateConfig { it.copy(notificationForwardEnabled = c) } },
                                showDivider = true
                            )
                            VisionToggleRow(
                                title = "自动识别短信验证码并一键复制",
                                checked = config.otpAutoExtractEnabled,
                                onCheckedChange = { c -> controller.updateConfig { it.copy(otpAutoExtractEnabled = c) } },
                                showDivider = runtime.recentNotifications.isNotEmpty()
                            )
                            runtime.recentNotifications.take(5).forEachIndexed { idx, n ->
                                VisionRow(
                                    title = "${n.appLabel} · ${n.title}",
                                    subtitle = n.text.take(80),
                                    icon = Icons.Rounded.Notifications,
                                    iconTint = if (n.otpCode != null) Color(0xFF34D399) else Color(0xFF38BDF8),
                                    showDivider = idx != minOf(runtime.recentNotifications.size, 5) - 1,
                                    trailing = {
                                        if (n.otpCode != null) {
                                            VisionGlassActionButton("复制 ${n.otpCode}", style = VisionButtonStyle.Primary) {
                                                controller.copyToBothClipboards(n.otpCode)
                                            }
                                        } else {
                                            VisionGlassActionButton("打开") {
                                                controller.openPhoneAppWindow(PhoneAppInfo(n.packageName, n.appLabel), context)
                                            }
                                        }
                                    }
                                )
                            }
                        }
                    }

                    item {
                        VisionGroup(title = "文件快传与手机相机画中画") {
                            VisionRow(
                                title = "浏览并拉取手机 Download 文件到 Quest",
                                subtitle = "通过 ADB sync 直传，支持照片、视频、APK",
                                icon = Icons.Rounded.Download,
                                iconTint = Color(0xFF38BDF8),
                                showDivider = true,
                                trailing = {
                                    VisionGlassActionButton("浏览手机文件", enabled = runtime.connected) {
                                        scope.launch {
                                            phoneDownloads = controller.listRecentPhoneDownloads()
                                            showDownloadsPicker = true
                                        }
                                    }
                                }
                            )
                            VisionRow(
                                title = "打开手机相机空间画中画",
                                subtitle = "基于 scrcpy --video-source=camera，当前镜头：${if (config.cameraFacing == "back") "后置" else "前置"}",
                                icon = Icons.Rounded.PhotoCamera,
                                iconTint = Color(0xFFF472B6),
                                trailing = {
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        VisionGlassActionButton("切换前后置") {
                                            controller.updateConfig {
                                                it.copy(cameraFacing = if (it.cameraFacing == "back") "front" else "back")
                                            }
                                        }
                                        VisionGlassActionButton("打开相机", style = VisionButtonStyle.Primary, enabled = runtime.connected) {
                                            controller.openCameraPipWindow(context)
                                        }
                                    }
                                }
                            )
                        }
                    }

                    item {
                        VisionGroup(title = "电源、隐私与生态联动") {
                            VisionToggleRow(
                                title = "关闭独立窗口时保留手机 App 现场",
                                subtitle = "对应 vd_destroy_content=false，App 平滑迁回手机不杀进程",
                                checked = config.keepContentOnWindowClose,
                                onCheckedChange = { c -> controller.updateConfig { it.copy(keepContentOnWindowClose = c) } },
                                showDivider = true
                            )
                            VisionToggleRow(
                                title = "整机镜像时自动熄灭手机屏幕",
                                subtitle = "大幅省电并防止 OLED 烧屏",
                                checked = config.turnScreenOffOnMirror,
                                onCheckedChange = { c -> controller.updateConfig { it.copy(turnScreenOffOnMirror = c) } },
                                showDivider = true
                            )
                            VisionToggleRow(
                                title = "投屏期间保持手机唤醒",
                                checked = config.stayAwakeWhileConnected,
                                onCheckedChange = { c -> controller.updateConfig { it.copy(stayAwakeWhileConnected = c) } },
                                showDivider = true
                            )
                            VisionToggleRow(
                                title = "断开连接时自动锁屏保护隐私",
                                checked = config.lockPhoneOnDisconnect,
                                onCheckedChange = { c -> controller.updateConfig { it.copy(lockPhoneOnDisconnect = c) } },
                                showDivider = true
                            )
                            VisionToggleRow(
                                title = "联动 OmniBoost 游戏功耗保护",
                                subtitle = "VR 游戏全屏运行时自动降低后台投屏解码占用",
                                checked = config.linkOmniBoostAutoThrottle,
                                onCheckedChange = { c -> controller.updateConfig { it.copy(linkOmniBoostAutoThrottle = c) } }
                            )
                        }
                    }
                }

                OmniLinkTab.WEB_CAST -> item { WebCastPanel(onStartWebCast) }

                OmniLinkTab.WINDOWS -> {
                    item {
                        VisionGroup(title = "当前打开的手机空间窗口 (${runtime.activeSessions.size})") {
                            if (runtime.activeSessions.isEmpty()) {
                                VisionRow(
                                    title = "暂无活跃的手机应用窗口",
                                    subtitle = "连接手机后，可从主屏幕「手机应用」Tab 点击任意 App 独立打开",
                                    icon = Icons.Rounded.GridView,
                                    iconTint = Color(0xFF94A3B8),
                                    trailing = {
                                        if (runtime.connected) {
                                            VisionGlassActionButton("前往主屏手机页", style = VisionButtonStyle.Primary) {
                                                controller.jumpToHomeScreenPhoneTab()
                                            }
                                        }
                                    }
                                )
                            } else {
                                runtime.activeSessions.forEach { s ->
                                    VisionRow(
                                        title = s.appLabel,
                                        subtitle = "${s.width}×${s.height} · ${s.currentFps.toInt()} FPS · ${s.aspectMode.shortLabel}",
                                        icon = Icons.Rounded.Smartphone,
                                        iconTint = Color(0xFF34D399),
                                        showDivider = true,
                                        trailing = {
                                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                                VisionCircleGlassButton(
                                                    contentDescription = "静音切换",
                                                    onClick = { controller.getSession(s.sessionId)?.setMuted(!s.muted) }
                                                ) {
                                                    Icon(
                                                        if (s.muted) Icons.AutoMirrored.Rounded.VolumeOff else Icons.AutoMirrored.Rounded.VolumeUp,
                                                        contentDescription = null,
                                                        tint = Color.White,
                                                        modifier = Modifier.size(18.dp)
                                                    )
                                                }
                                                VisionGlassActionButton("关闭", style = VisionButtonStyle.Destructive) {
                                                    controller.closeSession(s.sessionId)
                                                }
                                            }
                                        }
                                    )
                                }
                                VisionRow(
                                    title = "全部窗口操作",
                                    trailing = {
                                        VisionGlassActionButton("一键关闭全部窗口", style = VisionButtonStyle.Destructive) {
                                            controller.closeAllSessions()
                                        }
                                    }
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    // region QuestPrompt Modals

    if (showManualConnectPrompt) {
        OmniLinkPromptDialog(
            title = "无线连接 Android 手机",
            message = "输入手机「无线调试」中显示的 IP 地址与端口（或虚拟机/ADB 转发端口）",
            onDismissRequest = { showManualConnectPrompt = false },
            badge = {
                Box(
                    modifier = Modifier
                        .size(48.dp)
                        .clip(CircleShape)
                        .background(Color(0x2838BDF8)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Wifi,
                        contentDescription = null,
                        tint = Color(0xFF38BDF8),
                        modifier = Modifier.size(24.dp)
                    )
                }
            },
            content = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    QuestTextField(
                        value = manualHost,
                        onValueChange = { manualHost = it },
                        label = "IP 地址",
                        placeholder = "IP 地址（例如 192.168.31.165）",
                        modifier = Modifier.fillMaxWidth()
                    )
                    QuestTextField(
                        value = manualPort,
                        onValueChange = { manualPort = it.filter { ch -> ch.isDigit() }.take(5) },
                        label = "端口",
                        placeholder = "端口（如 5555 或无线调试端口）",
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            actions = listOf(
                OmniLinkAction(
                    label = "立即连接",
                    primary = true,
                    enabled = manualHost.isNotBlank(),
                    onClick = {
                        val p = manualPort.toIntOrNull() ?: 5555
                        controller.connectToPhone(manualHost.trim(), p)
                        showManualConnectPrompt = false
                    }
                ),
                OmniLinkAction(
                    label = "首次连接？先用 6 位配对码配对",
                    onClick = {
                        showManualConnectPrompt = false
                        val discoveredPair = runtime.discoveredDevices.firstOrNull {
                            it.isPairingService && (manualHost.isBlank() || it.host == manualHost.trim())
                        }
                        pairHost = discoveredPair?.host ?: manualHost.trim()
                        pairPort = discoveredPair?.port?.toString().orEmpty()
                        pairCode = ""
                        pairingError = null
                        showPairingPrompt = true
                    }
                ),
                OmniLinkAction(label = "取消", onClick = { showManualConnectPrompt = false })
            )
        )
    }

    if (showPairingPrompt) {
        OmniLinkPromptDialog(
            title = "无线调试 6 位配对码配对",
            message = pairingError ?: "在手机「开发者选项 → 无线调试 → 使用配对码配对设备」中查看配对端口和 6 位配对码",
            onDismissRequest = { if (!pairingBusy) showPairingPrompt = false },
            badge = {
                Box(
                    modifier = Modifier
                        .size(48.dp)
                        .clip(CircleShape)
                        .background(Color(0x28FBBF24)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Link,
                        contentDescription = null,
                        tint = Color(0xFFFBBF24),
                        modifier = Modifier.size(24.dp)
                    )
                }
            },
            content = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    QuestTextField(
                        value = pairHost,
                        onValueChange = { pairHost = it; pairingError = null },
                        label = "手机 IP 地址",
                        placeholder = "手机 IP（例如 192.168.31.165）",
                        enabled = !pairingBusy,
                        modifier = Modifier.fillMaxWidth()
                    )
                    QuestTextField(
                        value = pairPort,
                        onValueChange = { pairPort = it.filter { ch -> ch.isDigit() }.take(5); pairingError = null },
                        label = "配对端口",
                        placeholder = "弹窗中显示的配对端口（非主界面端口）",
                        enabled = !pairingBusy,
                        modifier = Modifier.fillMaxWidth()
                    )
                    QuestVerificationCodeField(
                        value = pairCode,
                        label = "6 位无线配对码",
                        onChange = { pairCode = it; pairingError = null }
                    )
                }
            },
            actions = listOf(
                OmniLinkAction(
                    label = if (pairingBusy) "正在配对并连接..." else "立即配对并连接",
                    primary = true,
                    enabled = !pairingBusy && pairHost.isNotBlank() && pairPort.isNotBlank() && pairCode.length == 6,
                    onClick = {
                        val pPort = pairPort.toIntOrNull() ?: return@OmniLinkAction
                        val knownConnect = manualPort.toIntOrNull()?.takeIf { it != pPort }
                        pairingBusy = true
                        pairingError = null
                        scope.launch {
                            val res = controller.pairPhoneWireless(
                                host = pairHost.trim(),
                                pairingPort = pPort,
                                pairingCode = pairCode,
                                knownConnectPort = knownConnect
                            )
                            pairingBusy = false
                            res.onSuccess {
                                showPairingPrompt = false
                            }.onFailure { err ->
                                pairingError = err.message ?: "配对失败，请确认端口和 6 位配对码"
                            }
                        }
                    }
                ),
                OmniLinkAction(
                    label = "取消",
                    enabled = !pairingBusy,
                    onClick = { showPairingPrompt = false }
                )
            )
        )
    }

    if (showPresetPicker) {
        OmniLinkPromptDialog(
            title = "选择画质预设档位",
            onDismissRequest = { showPresetPicker = false },
            actions = PhoneQualityPreset.entries.filter { it != PhoneQualityPreset.CUSTOM }.map { p ->
                OmniLinkAction(
                    label = "${p.label}（${p.summary}）",
                    primary = p == config.qualityPreset,
                    onClick = {
                        controller.applyQualityPreset(p)
                        showPresetPicker = false
                    }
                )
            } + OmniLinkAction(label = "取消", onClick = { showPresetPicker = false })
        )
    }

    if (showCodecPicker) {
        OmniLinkPromptDialog(
            title = "选择视频编码器",
            onDismissRequest = { showCodecPicker = false },
            actions = PhoneVideoCodec.entries.map { c ->
                OmniLinkAction(
                    label = c.label,
                    primary = c == config.videoCodec,
                    onClick = {
                        controller.updateConfig { it.copy(videoCodec = c) }
                        showCodecPicker = false
                    }
                )
            } + OmniLinkAction(label = "取消", onClick = { showCodecPicker = false })
        )
    }

    if (showResolutionPicker) {
        val options = listOf(854 to "480p (854)", 960 to "540p (960)", 1280 to "720p (1280)", 1600 to "900p (1600)", 1920 to "1080p (1920)", 2560 to "1440p (2560)", 0 to "原生分辨率")
        OmniLinkPromptDialog(
            title = "选择分辨率上限",
            onDismissRequest = { showResolutionPicker = false },
            actions = options.map { (v, label) ->
                OmniLinkAction(
                    label = label,
                    primary = v == config.maxSize,
                    onClick = {
                        controller.updateConfig { it.copy(maxSize = v, qualityPreset = PhoneQualityPreset.CUSTOM) }
                        showResolutionPicker = false
                    }
                )
            } + OmniLinkAction(label = "取消", onClick = { showResolutionPicker = false })
        )
    }

    if (showFpsPicker) {
        OmniLinkPromptDialog(
            title = "选择帧率上限",
            onDismissRequest = { showFpsPicker = false },
            actions = listOf(30, 60, 90, 120, 0).map { fps ->
                OmniLinkAction(
                    label = if (fps == 0) "跟随源画面（不限帧）" else "$fps FPS",
                    primary = fps == config.maxFps,
                    onClick = {
                        controller.updateConfig { it.copy(maxFps = fps, qualityPreset = PhoneQualityPreset.CUSTOM) }
                        showFpsPicker = false
                    }
                )
            } + OmniLinkAction(label = "取消", onClick = { showFpsPicker = false })
        )
    }

    if (showAspectPicker) {
        OmniLinkPromptDialog(
            title = "默认单 App 窗口比例",
            onDismissRequest = { showAspectPicker = false },
            actions = PhoneAspectMode.entries.map { mode ->
                OmniLinkAction(
                    label = mode.label,
                    primary = mode == config.defaultAspectMode,
                    onClick = {
                        controller.updateConfig { it.copy(defaultAspectMode = mode) }
                        showAspectPicker = false
                    }
                )
            } + OmniLinkAction(label = "取消", onClick = { showAspectPicker = false })
        )
    }

    if (showDpiPicker) {
        val dpis = listOf(
            0 to "随比例自动（推荐）",
            160 to "160 DPI（超大视野桌面）",
            240 to "240 DPI（平板双栏）",
            320 to "320 DPI（标准高清）",
            420 to "420 DPI（手机大字）"
        )
        OmniLinkPromptDialog(
            title = "选择默认虚拟屏 DPI",
            onDismissRequest = { showDpiPicker = false },
            actions = dpis.map { (v, label) ->
                OmniLinkAction(
                    label = label,
                    primary = v == config.defaultDpi,
                    onClick = {
                        controller.updateConfig { it.copy(defaultDpi = v) }
                        showDpiPicker = false
                    }
                )
            } + OmniLinkAction(label = "取消", onClick = { showDpiPicker = false })
        )
    }

    if (showAudioCodecPicker) {
        OmniLinkPromptDialog(
            title = "选择音频编码",
            onDismissRequest = { showAudioCodecPicker = false },
            actions = PhoneAudioCodec.entries.map { c ->
                OmniLinkAction(
                    label = c.label,
                    primary = c == config.audioCodec,
                    onClick = {
                        controller.updateConfig { it.copy(audioCodec = c) }
                        showAudioCodecPicker = false
                    }
                )
            } + OmniLinkAction(label = "取消", onClick = { showAudioCodecPicker = false })
        )
    }

    if (showAudioBufferPicker) {
        OmniLinkPromptDialog(
            title = "选择音频缓冲延迟",
            onDismissRequest = { showAudioBufferPicker = false },
            actions = listOf(20 to "极低延迟 (20ms)", 50 to "均衡推荐 (50ms)", 100 to "弱网抗抖动 (100ms)").map { (ms, label) ->
                OmniLinkAction(
                    label = label,
                    primary = ms == config.audioBufferMs,
                    onClick = {
                        controller.updateConfig { it.copy(audioBufferMs = ms) }
                        showAudioBufferPicker = false
                    }
                )
            } + OmniLinkAction(label = "取消", onClick = { showAudioBufferPicker = false })
        )
    }

    if (showDownloadsPicker) {
        OmniLinkPromptDialog(
            title = "手机 Download 最近文件",
            message = if (phoneDownloads.isEmpty()) "未读取到文件或目录为空" else "点击任意文件拉取保存到 Quest Download/OmniLink/",
            onDismissRequest = { showDownloadsPicker = false },
            actions = phoneDownloads.take(8).map { name ->
                OmniLinkAction(
                    label = name,
                    onClick = {
                        showDownloadsPicker = false
                        scope.launch { controller.pullPhoneFileToQuest(name) }
                    }
                )
            } + OmniLinkAction(label = "关闭", onClick = { showDownloadsPicker = false })
        )
    }

    // endregion
}
