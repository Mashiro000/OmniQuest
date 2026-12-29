package com.omniquest.app.phonecast

import android.graphics.BitmapFactory
import android.util.Base64
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.sp
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.VolumeOff
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AspectRatio
import androidx.compose.material.icons.rounded.Cast
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Computer
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.DirectionsCar
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.GridView
import androidx.compose.material.icons.rounded.HighQuality
import androidx.compose.material.icons.rounded.Hub
import androidx.compose.material.icons.rounded.Keyboard
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material.icons.rounded.PhotoCamera
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Smartphone
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.StarOutline
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import dev.questui.QuestTextField
import dev.questui.QuestVerificationCodeField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import com.omniquest.app.phonecast.protocol.protocolHubTabContent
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
    DEVICES("devices", "手机互联", Icons.Rounded.Smartphone, ""),
    COMPUTERS("computers", "电脑互联", Icons.Rounded.Computer, ""),
    KEYBOARD("keyboard", "键盘外观", Icons.Rounded.Keyboard, ""),
    PROTOCOLS("protocols", "协议互联", Icons.Rounded.DirectionsCar, ""),
    QUALITY("quality", "画质与音频", Icons.Rounded.HighQuality, ""),
    INTERCONNECT("interconnect", "互联增强", Icons.Rounded.Hub, ""),
    QUEST_CAST("quest_cast", "投屏到 Quest", Icons.Rounded.Cast),
    WEB_CAST("web_cast", "投屏到网页", Icons.Rounded.Cast),
    WINDOWS("windows", "活跃窗口", Icons.Rounded.GridView, "多窗口")
}

@Composable
fun PhoneCastScreen(onBack: (() -> Unit)? = null, onStartWebCast: () -> Unit, onSwitchToProjection: () -> Unit) {
    val context = LocalContext.current
    val controller = remember(context) { OmniContainer.get(context).phoneCast }
    val protocolHub = remember(context) { OmniContainer.get(context).protocolHub }
    val config by controller.config.collectAsState()
    val runtime by controller.runtime.collectAsState()
    val protocolConfig by protocolHub.config.collectAsState()
    val protocolRuntime by protocolHub.runtime.collectAsState()
    val desktopState by MacCompanionClient.state.collectAsState()
    val keyboardSettings by DesktopKeyboardPrefs.settings.collectAsState()
    val scope = rememberCoroutineScope()
    val micPermissionLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
        contract = androidx.activity.result.contract.ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            MacCompanionClient.startMicUpload(context)
        }
    }

    LaunchedEffect(Unit) {
        MacCompanionClient.ensureInit(context)
        MacCompanionClient.startDiscovery(context)
        DesktopKeyboardPrefs.ensureInit(context)
    }

    LaunchedEffect(desktopState.needsRepairHost) {
        val repairHost = desktopState.needsRepairHost
        if (!repairHost.isNullOrBlank()) {
            OmniLinkPromptLauncher.launchDesktopPairWindow(
                context = context,
                initialHost = repairHost,
                initialPort = desktopState.needsRepairPort.toString()
            )
        }
    }

    var selectedTab by remember { mutableStateOf(if (protocolRuntime.activeProtocol != null) OmniLinkTab.PROTOCOLS else OmniLinkTab.DEVICES) }
    var phoneSubTab by remember { mutableStateOf(0) }
    var pcSubTab by remember { mutableStateOf(0) }
    var pcSettingsCat by remember { mutableStateOf(0) }
    var morePhoneTarget by remember { mutableStateOf<PhoneDeviceRecord?>(null) }
    var disconnectPhoneTarget by remember { mutableStateOf<PhoneDeviceRecord?>(null) }
    var moreComputerTarget by remember { mutableStateOf<ComputerCardModel?>(null) }
    var disconnectComputerTarget by remember { mutableStateOf<ComputerCardModel?>(null) }
    var showManualConnectPrompt by remember { mutableStateOf(false) }
    var manualHost by remember { mutableStateOf(config.pendingPairedHost ?: config.savedDevices.firstOrNull()?.host ?: "") }
    var manualPort by remember { mutableStateOf((config.savedDevices.firstOrNull()?.port ?: 5555).toString()) }

    var showPairingPrompt by remember { mutableStateOf(false) }
    var pairHost by remember { mutableStateOf(config.savedDevices.firstOrNull()?.host ?: "") }
    var pairPort by remember { mutableStateOf("") }
    var pairCode by remember { mutableStateOf("") }
    var pairingBusy by remember { mutableStateOf(false) }
    var pairingError by remember { mutableStateOf<String?>(null) }


    val navEntries = remember(runtime.activeSessions.size, desktopState.connected) {
        OmniLinkTab.entries.map { tab ->
            VisionNavEntry(
                id = tab.id,
                label = tab.title,
                icon = tab.icon,
                group = tab.group,
                count = when {
                    tab == OmniLinkTab.WINDOWS && runtime.activeSessions.isNotEmpty() ->
                        runtime.activeSessions.size.toString()
                    tab == OmniLinkTab.COMPUTERS && desktopState.connected -> "已连"
                    else -> null
                }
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
        bannerMessage = runtime.lastToast ?: runtime.lastError ?: desktopState.lastError ?: desktopState.lastNotice,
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
            } else if (selectedTab == OmniLinkTab.COMPUTERS) {
                VisionCircleGlassButton(
                    contentDescription = "手动配对电脑",
                    onClick = {
                        OmniLinkPromptLauncher.launchDesktopPairWindow(
                            context = context,
                            initialHost = desktopState.savedHosts.firstOrNull()?.host.orEmpty(),
                            initialPort = "45880"
                        )
                    }
                ) {
                    Icon(Icons.Rounded.Add, contentDescription = null, tint = Color.White, modifier = Modifier.size(20.dp))
                }
                VisionCircleGlassButton(
                    contentDescription = "扫描局域网电脑",
                    onClick = { MacCompanionClient.startDiscovery(context) }
                ) {
                    Icon(Icons.Rounded.Refresh, contentDescription = null, tint = Color.White, modifier = Modifier.size(20.dp))
                }
            }
        }
    ) {
        VisionContentList {
            when (selectedTab) {
                OmniLinkTab.COMPUTERS -> {
                    omniLinkComputerGalleryContent(
                        context = context,
                        desktopState = desktopState,
                        keyboardSettings = keyboardSettings,
                        pcSubTab = pcSubTab,
                        onSelectPcSubTab = { pcSubTab = it },
                        pcSettingsCat = pcSettingsCat,
                        onSelectPcSettingsCat = { pcSettingsCat = it },
                        onOpenKeyboardTab = { selectedTab = OmniLinkTab.KEYBOARD },
                        onRequestMicPermission = { micPermissionLauncher.launch(android.Manifest.permission.RECORD_AUDIO) },
                        onOpenComputerMore = { moreComputerTarget = it },
                        onRequestComputerDisconnect = { disconnectComputerTarget = it }
                    )
                }
                OmniLinkTab.KEYBOARD -> {
                    desktopKeyboardStudioTabContent(
                        context = context,
                        settings = keyboardSettings,
                        onOpenVirtualKeyboard = { DesktopKeyboardWindowActivity.toggle(context) }
                    )
                }
                OmniLinkTab.PROTOCOLS -> {
                    protocolHubTabContent(
                        hub = protocolHub,
                        config = protocolConfig,
                        runtime = protocolRuntime
                    )
                }
                OmniLinkTab.DEVICES -> {
                    omniLinkPhoneGalleryContent(
                        context = context,
                        controller = controller,
                        config = config,
                        runtime = runtime,
                        phoneSubTab = phoneSubTab,
                        onSelectPhoneSubTab = { phoneSubTab = it },
                        manualHost = manualHost,
                        manualPort = manualPort,
                        onUpdateManualTarget = { h, pt -> manualHost = h; manualPort = pt },
                        onOpenPhoneMore = { morePhoneTarget = it },
                        onRequestPhoneDisconnect = { disconnectPhoneTarget = it }
                    )
                }

                OmniLinkTab.QUALITY -> {
                    item {
                        VisionGroup(title = "视频画质与帧率") {
                            CastMenuOption(
                                title = "画质档位预设",
                                subtitle = config.qualityPreset.summary,
                                icon = Icons.Rounded.Speed,
                                iconTint = Color(0xFF38BDF8),
                                showDivider = true,
                                selected = config.qualityPreset,
                                options = PhoneQualityPreset.entries.filter { it != PhoneQualityPreset.CUSTOM },
                                label = { it.label },
                                optionSubtitle = { it.summary },
                            ) {
                                controller.applyQualityPreset(it)
                            }
                            CastMenuOption(
                                title = "视频编码器",
                                subtitle = "Quest 3 支持 H.265 / AV1 硬件解码",
                                icon = Icons.Rounded.HighQuality,
                                iconTint = Color(0xFFA78BFA),
                                showDivider = true,
                                selected = config.videoCodec,
                                options = PhoneVideoCodec.entries,
                                label = { it.label },
                            ) {
                                controller.updateConfig { config -> config.copy(videoCodec = it) }
                            }
                            CastMenuOption(
                                title = "分辨率上限",
                                subtitle = "限制虚拟屏长边最大像素",
                                showDivider = true,
                                selected = config.maxSize,
                                options = listOf(854, 960, 1280, 1600, 1920, 2560, 0),
                                label = { if (it == 0) "原生分辨率" else "${((it * 9 + 8) / 16)}p ($it)" },
                            ) {
                                controller.updateConfig { config -> config.copy(maxSize = it, qualityPreset = PhoneQualityPreset.CUSTOM) }
                            }
                            CastMenuOption(
                                title = "目标帧率上限",
                                subtitle = "配合 Quest 90 / 120Hz 高刷屏获得丝滑体验",
                                showDivider = true,
                                selected = config.maxFps,
                                options = listOf(30, 60, 90, 120, 0),
                                label = { if (it == 0) "跟随源画面（不限帧）" else "$it FPS" },
                            ) {
                                controller.updateConfig { config -> config.copy(maxFps = it, qualityPreset = PhoneQualityPreset.CUSTOM) }
                            }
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
                            CastMenuOption(
                                title = "默认单 App 窗口比例",
                                subtitle = "可在每个独立窗口底部随时热切换比例",
                                icon = Icons.Rounded.AspectRatio,
                                iconTint = Color(0xFF34D399),
                                showDivider = true,
                                selected = config.defaultAspectMode,
                                options = PhoneAspectMode.entries,
                                label = { it.label },
                            ) {
                                controller.updateConfig { config -> config.copy(defaultAspectMode = it) }
                            }
                            CastMenuOption(
                                title = "默认虚拟屏 DPI 密度",
                                subtitle = "调低 DPI（如 240）可强制触发手机 App 平板双栏布局",
                                showDivider = true,
                                selected = config.defaultDpi,
                                options = listOf(0, 160, 240, 320, 420),
                                label = { if (it == 0) "随比例自动（推荐）" else "$it DPI" },
                                optionSubtitle = {
                                    when (it) {
                                        160 -> "超大视野桌面"
                                        240 -> "平板双栏"
                                        320 -> "标准高清"
                                        420 -> "手机大字"
                                        else -> null
                                    }
                                },
                            ) {
                                controller.updateConfig { config -> config.copy(defaultDpi = it) }
                            }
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
                            CastMenuOption(
                                title = "音频编码格式",
                                showDivider = true,
                                selected = config.audioCodec,
                                options = PhoneAudioCodec.entries,
                                label = { it.label },
                            ) {
                                controller.updateConfig { config -> config.copy(audioCodec = it) }
                            }
                            CastMenuOption(
                                title = "音频缓冲延迟",
                                showDivider = true,
                                selected = config.audioBufferMs,
                                options = listOf(20, 50, 100),
                                label = { "$it ms" },
                                optionSubtitle = {
                                    when (it) {
                                        20 -> "极低延迟"
                                        50 -> "均衡推荐"
                                        100 -> "弱网抗抖动"
                                        else -> null
                                    }
                                },
                            ) {
                                controller.updateConfig { config -> config.copy(audioBufferMs = it) }
                            }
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
                        if (runtime.connected) VisionGroup(title = "手机应用") {
                            var query by remember { mutableStateOf("") }
                            QuestTextField(value=query,onValueChange={ query=it },label="搜索应用",placeholder="名称或包名",
                                modifier=Modifier.fillMaxWidth())
                            val filtered = remember(runtime.remoteApps,query) {
                                runtime.remoteApps.filter { it.label.contains(query,true) || it.packageName.contains(query,true) }
                            }
                            var count by remember(query) { mutableStateOf(8) }
                            filtered.take(count).forEach { app ->
                                VisionRow(title = app.label, subtitle = app.packageName,
                                    icon = Icons.Rounded.GridView, iconTint = Color(0xFF38BDF8),
                                    trailing = { VisionGlassActionButton("导入到 Quest") { startImport(context,app.packageName) } })
                            }
                            if (count < filtered.size) VisionGlassActionButton("显示更多") { count+=16 }
                        }
                    }
                    item {
                        VisionGroup(title = "文件快传与手机相机画中画") {
                            VisionRow(
                                title = "在 OmniFiles 中管理手机文件",
                                subtitle = "局域网直连 · 支持双向复制与剪切",
                                icon = Icons.Rounded.Download,
                                iconTint = Color(0xFF38BDF8),
                                showDivider = true,
                                trailing = {
                                    VisionGlassActionButton("浏览手机文件", enabled = runtime.connected) {
                                        controller.openPhoneFileManager(context)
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
                                title = "连接手机时立刻关闭手机屏幕",
                                subtitle = "连接后立即熄灭手机物理屏幕（不锁屏、保持可点击），彻底避免手机自动黑屏超时",
                                checked = config.turnScreenOffOnConnect,
                                onCheckedChange = { c ->
                                    controller.updateConfig { it.copy(turnScreenOffOnConnect = c) }
                                    if (c && runtime.connected) {
                                        runtime.activeSessions.forEach { s ->
                                            controller.getSession(s.sessionId)?.sendDisplayPower(false)
                                        }
                                    }
                                },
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
                                title = "关闭镜像时自动将手机媒体静音",
                                subtitle = "关闭整机镜像或断开连接时将手机媒体音量设为 0，防止外放社死",
                                checked = config.mutePhoneOnMirrorClose,
                                onCheckedChange = { c -> controller.updateConfig { it.copy(mutePhoneOnMirrorClose = c) } },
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

                OmniLinkTab.QUEST_CAST -> item { com.omniquest.app.phonecast.receive.QuestCastPanel() }
                OmniLinkTab.WEB_CAST -> item { WebCastPanel(onStartWebCast, onSwitchToProjection) }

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
                        placeholder = "IP 地址（例如 192.168.1.100）",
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
                        placeholder = "手机 IP（例如 192.168.1.100）",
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

    morePhoneTarget?.let { target ->
        val isCurrent = runtime.connected && runtime.activeDevice?.id == target.id
        OmniLinkPromptDialog(
            title = target.model,
            message = "${target.host}:${target.port}" + (if (isCurrent && runtime.batteryPercent != null) " · 电量 ${runtime.batteryPercent}%" else ""),
            onDismissRequest = { morePhoneTarget = null },
            actions = listOf(
                OmniLinkAction("手机应用（主屏手机页）", primary = true, enabled = isCurrent) {
                    morePhoneTarget = null
                    controller.jumpToHomeScreenPhoneTab()
                },
                OmniLinkAction("整机镜像", enabled = isCurrent) {
                    morePhoneTarget = null
                    controller.openFullMirrorWindow(context)
                },
                OmniLinkAction("在 OmniFiles 中浏览文件", enabled = isCurrent) {
                    morePhoneTarget = null
                    controller.openPhoneFileManager(context)
                },
                OmniLinkAction("打开手机相机空间画中画", enabled = isCurrent) {
                    morePhoneTarget = null
                    controller.openCameraPipWindow(context)
                },
                OmniLinkAction("开启固定 5555 端口", enabled = isCurrent) {
                    morePhoneTarget = null
                    controller.pinRemoteTcpIp5555()
                },
                OmniLinkAction("移除此手机", destructive = true) {
                    morePhoneTarget = null
                    if (isCurrent) controller.disconnectPhone()
                    controller.removeSavedDevice(target.id)
                },
                OmniLinkAction("关闭") { morePhoneTarget = null }
            )
        )
    }

    disconnectPhoneTarget?.let { target ->
        OmniLinkPromptDialog(
            title = "断开 ${target.model}？",
            message = "断开后会保留已保存的配对密钥与卡片。若只是暂时收起画面，推荐「仅关闭窗口（保持连接）」，避免部分手机关闭无线调试后需要重新配对。",
            onDismissRequest = { disconnectPhoneTarget = null },
            actions = listOf(
                OmniLinkAction("仅关闭窗口（保持连接）", primary = true) {
                    disconnectPhoneTarget = null
                    controller.closeAllSessions()
                },
                OmniLinkAction("确认断开", destructive = true) {
                    disconnectPhoneTarget = null
                    controller.disconnectPhone()
                },
                OmniLinkAction("取消") { disconnectPhoneTarget = null }
            )
        )
    }

    moreComputerTarget?.let { target ->
        val isMac = target.os.equals("macos", ignoreCase = true)
        val subCount = desktopState.virtualScreenSlots.size
        OmniLinkPromptDialog(
            title = target.name,
            message = "${if (isMac) "macOS" else "Windows"} · ${target.host}:${target.port}",
            onDismissRequest = { moreComputerTarget = null },
            actions = buildList {
                if (target.connected && desktopState.canCastDesktop) {
                    add(OmniLinkAction("桌面投屏", primary = true, enabled = !desktopState.startingCast) {
                        moreComputerTarget = null
                        MacCompanionClient.startDesktopCast(autoLaunchWindow = true)
                    })
                    add(OmniLinkAction("新建虚拟扩展屏（$subCount/2）", enabled = subCount < 2 && !desktopState.creatingSubScreen) {
                        moreComputerTarget = null
                        MacCompanionClient.createVirtualSubScreen()
                    })
                }
                add(OmniLinkAction("打开 / 关闭独立虚拟键盘") {
                    moreComputerTarget = null
                    DesktopKeyboardWindowActivity.toggle(context)
                })
                if (target.connected) {
                    add(OmniLinkAction(if (desktopState.micUploadActive) "停止头显麦克风回传" else "将头显用作电脑麦克风") {
                        moreComputerTarget = null
                        if (desktopState.micUploadActive) {
                            MacCompanionClient.stopMicUpload()
                        } else if (QuestMicStreamer.hasRecordPermission(context)) {
                            MacCompanionClient.startMicUpload(context)
                        } else {
                            micPermissionLauncher.launch(android.Manifest.permission.RECORD_AUDIO)
                        }
                    })
                    add(OmniLinkAction("把剪贴板发到电脑") {
                        moreComputerTarget = null
                        MacCompanionClient.pushClipboardToDesktop(context)
                    })
                    add(OmniLinkAction("从电脑拉取剪贴板") {
                        moreComputerTarget = null
                        MacCompanionClient.pullClipboardFromDesktop()
                    })
                }
                add(OmniLinkAction("移除此电脑", destructive = true) {
                    moreComputerTarget = null
                    if (target.connected) MacCompanionClient.unpairCurrent()
                    else target.saved?.let { MacCompanionClient.removeSavedHost(it.hostId) }
                })
                add(OmniLinkAction("关闭") { moreComputerTarget = null })
            }
        )
    }

    disconnectComputerTarget?.let { target ->
        OmniLinkPromptDialog(
            title = "断开 ${target.name}？",
            message = "断开后将保留免码信任凭证，下次点击「连接」即可一键免码回连。",
            onDismissRequest = { disconnectComputerTarget = null },
            actions = listOf(
                OmniLinkAction("确认断开", destructive = true) {
                    disconnectComputerTarget = null
                    MacCompanionClient.disconnect()
                },
                OmniLinkAction("取消", primary = true) { disconnectComputerTarget = null }
            )
        )
    }

    // endregion
}

@Composable
private fun MacWindowIconBadge(iconBase64: String, sizeDp: Int = 36) {
    val bmp = remember(iconBase64) {
        if (iconBase64.isBlank()) null
        else runCatching {
            val bytes = Base64.decode(iconBase64, Base64.DEFAULT)
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
        }.getOrNull()
    }
    if (bmp != null) {
        Image(
            bitmap = bmp,
            contentDescription = null,
            modifier = Modifier
                .size(sizeDp.dp)
                .clip(RoundedCornerShape(8.dp))
        )
    } else {
        Box(
            modifier = Modifier
                .size(sizeDp.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(Color(0x3338BDF8)),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = Icons.Rounded.Computer,
                contentDescription = null,
                tint = Color(0xFF7DD3FC),
                modifier = Modifier.size((sizeDp * 0.56f).dp)
            )
        }
    }
}

@Composable
private fun MacDockWindowTile(window: RemoteWindowInfo, onLaunch: () -> Unit) {
    Column(
        modifier = Modifier
            .width(96.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(Color.White.copy(alpha = 0.08f))
            .border(1.dp, Color.White.copy(alpha = 0.14f), RoundedCornerShape(14.dp))
            .clickable(onClick = onLaunch)
            .padding(horizontal = 8.dp, vertical = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        MacWindowIconBadge(window.iconBase64, sizeDp = 40)
        Text(
            text = window.appName,
            color = Color.White,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}
