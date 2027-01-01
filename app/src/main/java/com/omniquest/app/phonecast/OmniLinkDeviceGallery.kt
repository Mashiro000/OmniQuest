package com.omniquest.app.phonecast

import android.content.Context
import android.graphics.BitmapFactory
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AspectRatio
import androidx.compose.material.icons.rounded.Cast
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Computer
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.DesktopWindows
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.GridView
import androidx.compose.material.icons.rounded.HighQuality
import androidx.compose.material.icons.rounded.Keyboard
import androidx.compose.material.icons.rounded.LaptopMac
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material.icons.rounded.PhotoCamera
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Smartphone
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.omniquest.app.ui.VisionButtonStyle
import com.omniquest.app.ui.VisionCircleGlassButton
import com.omniquest.app.ui.VisionGlassActionButton
import com.omniquest.app.ui.VisionGroup
import com.omniquest.app.ui.VisionRow
import com.omniquest.app.ui.VisionSliderTableRow
import com.omniquest.app.ui.VisionToggleRow
import com.omniquest.app.ui.VisionTokens
import com.omniquest.core.designsystem.OmniVisionMenuDivider
import com.omniquest.core.designsystem.OmniVisionMenuRow
import com.omniquest.core.designsystem.SpatialDropdownMenu
import dev.questui.QuestSegmentedControl
import dev.questui.QuestTextField
import java.io.File

internal data class ComputerCardModel(
    val id: String,
    val name: String,
    val os: String,
    val host: String,
    val port: Int,
    val connected: Boolean,
    val saved: SavedDesktopHost?
)

internal fun loadPreviewBitmap(context: Context, fileName: String): ImageBitmap? {
    val file = File(File(context.filesDir, "omnilink_previews"), fileName)
    if (!file.exists() || file.length() <= 0L) return null
    return runCatching {
        BitmapFactory.decodeFile(file.absolutePath)?.asImageBitmap()
    }.getOrNull()
}

internal fun LazyListScope.omniLinkPhoneGalleryContent(
    context: Context,
    controller: PhoneCastController,
    config: PhoneCastConfig,
    runtime: PhoneCastRuntimeState,
    phoneSubTab: Int,
    onSelectPhoneSubTab: (Int) -> Unit,
    manualHost: String,
    manualPort: String,
    onUpdateManualTarget: (String, String) -> Unit,
    onRequestPhoneDisconnect: (PhoneDeviceRecord) -> Unit
) {
    item("phone_top_segment") {
        val countSuffix = if (config.savedDevices.isNotEmpty()) " (${config.savedDevices.size})" else ""
        QuestSegmentedControl(
            labels = listOf("手机$countSuffix", "设置"),
            selected = phoneSubTab,
            onSelect = onSelectPhoneSubTab,
            modifier = Modifier.fillMaxWidth()
        )
    }

    if (phoneSubTab == 0) {
        val pairingDevices = runtime.discoveredDevices.filter { it.isPairingService }
        if (pairingDevices.isNotEmpty()) {
            item("phone_pairing_spotlight") {
                VisionGroup(title = "发现等待配对的手机") {
                    pairingDevices.forEachIndexed { idx, dev ->
                        val friendlyTitle = dev.displayName.ifBlank { dev.serviceName }
                        val openPairDialog = {
                            OmniLinkPromptLauncher.launchPairWindow(
                                context = context,
                                initialHost = dev.host,
                                initialPairPort = dev.port.toString(),
                                knownConnectPort = runtime.discoveredDevices.firstOrNull {
                                    !it.isPairingService && it.host == dev.host
                                }?.port
                            )
                        }
                        VisionRow(
                            title = friendlyTitle,
                            subtitle = "${dev.host}:${dev.port} · 已开启配对码，点击直接输入 6 位配对码",
                            icon = Icons.Rounded.Link,
                            iconTint = VisionTokens.Amber,
                            showDivider = idx != pairingDevices.lastIndex,
                            onClick = openPairDialog,
                            trailing = {
                                VisionGlassActionButton(
                                    label = "输入配对码",
                                    style = VisionButtonStyle.Primary,
                                    onClick = openPairDialog
                                )
                            }
                        )
                    }
                }
            }
        }

        val allPhones = buildList {
            runtime.activeDevice?.let { add(it) }
            config.savedDevices.forEach { saved ->
                if (none { it.id == saved.id }) add(saved)
            }
        }

        if (allPhones.isEmpty()) {
            item("phone_empty_stage") {
                SpatialOnboardingHeroCard(
                    title = "连接新手机",
                    subtitle = "在手机「开发者选项 → 无线调试」点击「使用配对码配对设备」，保持该弹窗不要关闭，上方会自动发现你的手机，点击直接输入 6 位配对码即可，无需手动填写 IP。",
                    hardwarePreview = {
                        ParametricPhoneFrame(
                            previewBitmap = null,
                            brandHint = "Android",
                            connected = false,
                            compact = true
                        )
                    },
                    primaryLabel = "6 位配对码配对",
                    onPrimary = {
                        val discoveredPair = runtime.discoveredDevices.firstOrNull { it.isPairingService }
                        OmniLinkPromptLauncher.launchPairWindow(
                            context = context,
                            initialHost = discoveredPair?.host ?: manualHost,
                            initialPairPort = discoveredPair?.port?.toString().orEmpty(),
                            knownConnectPort = manualPort.toIntOrNull()
                        )
                    },
                    secondaryLabel = "手动 IP 连接",
                    onSecondary = {
                        OmniLinkPromptLauncher.launchConnectWindow(
                            context = context,
                            initialHost = manualHost,
                            initialPort = manualPort
                        )
                    }
                )
            }
        } else {
            val gridItems: List<PhoneDeviceRecord?> = allPhones + listOf(null)
            val rows = gridItems.chunked(2)
            rows.forEachIndexed { rowIdx, pair ->
                item("phone_gallery_row_$rowIdx") {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(16.dp)
                    ) {
                        pair.forEach { device ->
                            if (device != null) {
                                val isCurrent = runtime.connected && runtime.activeDevice?.id == device.id
                                PhoneGalleryModuleCard(
                                    modifier = Modifier.weight(1f),
                                    device = device,
                                    connected = isCurrent,
                                    batteryPercent = if (isCurrent) runtime.batteryPercent else null,
                                    onClickPreview = {
                                        if (isCurrent) {
                                            controller.jumpToHomeScreenPhoneTab()
                                        } else {
                                            controller.connectToPhone(device.host, device.port, device.mDnsServiceName)
                                        }
                                    },
                                    onClickToggleConnect = {
                                        if (isCurrent) {
                                            onRequestPhoneDisconnect(device)
                                        } else {
                                            controller.connectToPhone(device.host, device.port, device.mDnsServiceName)
                                        }
                                    },
                                    moreMenuContent = { dismiss ->
                                        OmniVisionMenuRow(
                                            label = "手机应用（主屏手机页）",
                                            leadingIcon = Icons.Rounded.GridView,
                                            enabled = isCurrent,
                                            onClick = {
                                                dismiss()
                                                controller.jumpToHomeScreenPhoneTab()
                                            }
                                        )
                                        OmniVisionMenuRow(
                                            label = "整机镜像",
                                            leadingIcon = Icons.Rounded.Smartphone,
                                            enabled = isCurrent,
                                            onClick = {
                                                dismiss()
                                                controller.openFullMirrorWindow(context)
                                            }
                                        )
                                        OmniVisionMenuRow(
                                            label = "在 OmniFiles 中浏览文件",
                                            leadingIcon = Icons.Rounded.Folder,
                                            enabled = isCurrent,
                                            onClick = {
                                                dismiss()
                                                controller.openPhoneFileManager(context)
                                            }
                                        )
                                        OmniVisionMenuRow(
                                            label = "打开手机相机空间画中画",
                                            leadingIcon = Icons.Rounded.PhotoCamera,
                                            enabled = isCurrent,
                                            onClick = {
                                                dismiss()
                                                controller.openCameraPipWindow(context)
                                            }
                                        )
                                        OmniVisionMenuDivider()
                                        OmniVisionMenuRow(
                                            label = "开启固定 5555 端口",
                                            leadingIcon = Icons.Rounded.Link,
                                            enabled = isCurrent,
                                            onClick = {
                                                dismiss()
                                                controller.pinRemoteTcpIp5555()
                                            }
                                        )
                                        OmniVisionMenuDivider()
                                        OmniVisionMenuRow(
                                            label = "移除此手机",
                                            leadingIcon = Icons.Rounded.DeleteOutline,
                                            destructive = true,
                                            onClick = {
                                                dismiss()
                                                if (isCurrent) controller.disconnectPhone()
                                                controller.removeSavedDevice(device.id)
                                            }
                                        )
                                    }
                                )
                            } else {
                                val unsavedDiscoveredCount = runtime.discoveredDevices.count { d ->
                                    allPhones.none { it.host == d.host }
                                }
                                DashedAddDeviceCard(
                                    modifier = Modifier.weight(1f),
                                    title = "添加新手机",
                                    subtitle = if (unsavedDiscoveredCount > 0) {
                                        "局域网内还有 $unsavedDiscoveredCount 台待连接手机"
                                    } else {
                                        "手机打开「使用配对码配对设备」且不要关闭，上方会自动发现"
                                    },
                                    onClick = {
                                        OmniLinkPromptLauncher.launchConnectWindow(
                                            context = context,
                                            initialHost = manualHost,
                                            initialPort = manualPort
                                        )
                                    }
                                )
                            }
                        }
                        if (pair.size == 1) {
                            Spacer(modifier = Modifier.weight(1f))
                        }
                    }
                }
            }
        }

        if (!runtime.connected && config.pendingPairedHost != null) {
            item("phone_pending_paired") {
                VisionGroup(title = "已配对，尚未连接") {
                    VisionRow(
                        title = config.pendingPairedHost.orEmpty(),
                        subtitle = "保持无线调试开启，无需重新输入配对码。",
                        icon = Icons.Rounded.Smartphone,
                        trailing = {
                            VisionGlassActionButton("重试连接", enabled = !runtime.connecting) {
                                controller.retryPairedPhone()
                            }
                        }
                    )
                }
            }
        }

        val unsavedDiscovered = runtime.discoveredDevices.filter { d ->
            !d.isPairingService && allPhones.none { it.host == d.host }
        }
        if (allPhones.isEmpty() || unsavedDiscovered.isNotEmpty()) {
            item("phone_lan_discovery") {
                VisionGroup(title = "局域网自动发现（已自动过滤头显本机）") {
                    if (unsavedDiscovered.isEmpty()) {
                        VisionRow(
                            title = if (runtime.isScanningMdns) "正在扫描同一 Wi-Fi 下的手机…" else "未发现局域网手机",
                            subtitle = "请在手机「开发者选项 → 无线调试」点击「使用配对码配对设备」并保持弹窗不要关闭，上方会自动发现（无需手输 IP）",
                            icon = Icons.Rounded.Wifi,
                            iconTint = VisionTokens.Blue
                        )
                    } else {
                        unsavedDiscovered.forEachIndexed { idx, dev ->
                            val friendlyTitle = dev.displayName.ifBlank { dev.serviceName }
                            val sub = "${dev.host}:${dev.port} · 点击连接（首次未配对将自动弹出配对码框）"
                            val onConnectDiscovered = {
                                onUpdateManualTarget(dev.host, dev.port.toString())
                                controller.connectToPhone(dev.host, dev.port, dev.serviceName)
                            }
                            VisionRow(
                                title = friendlyTitle,
                                subtitle = sub,
                                icon = Icons.Rounded.Smartphone,
                                iconTint = VisionTokens.Green,
                                showDivider = idx != unsavedDiscovered.lastIndex,
                                onClick = onConnectDiscovered,
                                trailing = {
                                    VisionGlassActionButton("连接", style = VisionButtonStyle.Primary, onClick = onConnectDiscovered)
                                }
                            )
                        }
                    }
                }
            }
        }
    } else {
        // 顶部「设置」Tab：手机连接相关设置全部收纳在此
        item("phone_settings_autoconnect") {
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
                    iconTint = VisionTokens.Amber,
                    trailing = {
                        VisionGlassActionButton("立即开启", enabled = runtime.connected) {
                            controller.pinRemoteTcpIp5555()
                        }
                    }
                )
            }
        }
    }
}

internal fun LazyListScope.omniLinkComputerGalleryContent(
    context: Context,
    desktopState: MacCompanionState,
    keyboardSettings: DesktopKeyboardSettings,
    pcSubTab: Int,
    onSelectPcSubTab: (Int) -> Unit,
    pcSettingsCat: Int,
    onSelectPcSettingsCat: (Int) -> Unit,
    onOpenKeyboardTab: () -> Unit,
    onRequestMicPermission: () -> Unit,
    onRequestComputerDisconnect: (ComputerCardModel) -> Unit
) {
    val allHosts = buildList {
        if (desktopState.connected) {
            val savedMatch = desktopState.savedHosts.firstOrNull {
                it.hostId == desktopState.connectedHostId || it.host == desktopState.connectedAddress
            }
            add(
                ComputerCardModel(
                    id = desktopState.connectedHostId.ifBlank { desktopState.connectedAddress },
                    name = desktopState.connectedHostName.ifBlank { "已连接电脑" },
                    os = desktopState.connectedOs,
                    host = desktopState.connectedAddress,
                    port = desktopState.connectedPort,
                    connected = true,
                    saved = savedMatch
                )
            )
        }
        desktopState.savedHosts.forEach { saved ->
            val already = any {
                (saved.hostId.isNotBlank() && it.id == saved.hostId) || it.host == saved.host
            }
            if (!already) {
                val disc = desktopState.discoveredHosts.firstOrNull {
                    (saved.hostId.isNotBlank() && it.hostId == saved.hostId) ||
                        (it.host == saved.host && it.port == saved.port)
                }
                add(
                    ComputerCardModel(
                        id = saved.hostId.ifBlank { saved.host },
                        name = saved.hostName,
                        os = saved.os,
                        host = disc?.host ?: saved.host,
                        port = disc?.port ?: saved.port,
                        connected = false,
                        saved = saved
                    )
                )
            }
        }
    }

    item("computer_top_segment") {
        val countSuffix = if (allHosts.isNotEmpty()) " (${allHosts.size})" else ""
        QuestSegmentedControl(
            labels = listOf("电脑$countSuffix", "设置"),
            selected = pcSubTab,
            onSelect = onSelectPcSubTab,
            modifier = Modifier.fillMaxWidth()
        )
    }

    if (pcSubTab == 0) {
        if (allHosts.isEmpty()) {
            item("computer_empty_stage") {
                SpatialOnboardingHeroCard(
                    title = "配对新电脑",
                    subtitle = "在 Mac 或 Windows 打开「OmniQuest 小帮手」，连接时自动识别系统与屏幕比例（16:10 / 16:9 / 21:9），无需手动选择系统。",
                    hardwarePreview = {
                        ParametricComputerFrame(
                            isMac = true,
                            aspectRatio = 16f / 10f,
                            previewBitmap = null,
                            compact = true
                        )
                    },
                    primaryLabel = "配对新电脑",
                    onPrimary = {
                        OmniLinkPromptLauncher.launchDesktopPairWindow(
                            context = context,
                            initialHost = desktopState.discoveredHosts.firstOrNull()?.host.orEmpty(),
                            initialPort = "45880"
                        )
                    },
                    secondaryLabel = "扫描局域网",
                    onSecondary = {
                        MacCompanionClient.startDiscovery(context)
                    }
                )
            }
        } else {
            val mainDisplay = desktopState.displays.firstOrNull { it.isMain } ?: desktopState.displays.firstOrNull()
            val detectedRatio = if (mainDisplay != null && mainDisplay.physicalWidth > 0 && mainDisplay.physicalHeight > 0) {
                mainDisplay.physicalWidth.toFloat() / mainDisplay.physicalHeight.toFloat()
            } else {
                null
            }
            val gridItems: List<ComputerCardModel?> = allHosts + listOf(null)
            val rows = gridItems.chunked(2)
            rows.forEachIndexed { rowIdx, pair ->
                item("computer_gallery_row_$rowIdx") {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(16.dp)
                    ) {
                        pair.forEach { hostItem ->
                            if (hostItem != null) {
                                val isMac = hostItem.os.equals("macos", ignoreCase = true)
                                val ratio = if (hostItem.connected && detectedRatio != null) {
                                    detectedRatio
                                } else if (isMac) {
                                    16f / 10f
                                } else {
                                    16f / 9f
                                }
                                ComputerGalleryModuleCard(
                                    modifier = Modifier.weight(1f),
                                    item = hostItem,
                                    aspectRatio = ratio,
                                    connecting = desktopState.connecting,
                                    onClickPreview = {
                                        if (hostItem.connected) {
                                            if (desktopState.canCastDesktop && !desktopState.startingCast) {
                                                MacCompanionClient.startDesktopCast(autoLaunchWindow = true)
                                            }
                                        } else if (hostItem.saved != null && !desktopState.connecting) {
                                            MacCompanionClient.connectWithSavedToken(
                                                context = context,
                                                saved = hostItem.saved,
                                                overrideHost = hostItem.host,
                                                overridePort = hostItem.port
                                            )
                                        }
                                    },
                                    onClickToggleConnect = {
                                        if (hostItem.connected) {
                                            onRequestComputerDisconnect(hostItem)
                                        } else if (hostItem.saved != null && !desktopState.connecting) {
                                            MacCompanionClient.connectWithSavedToken(
                                                context = context,
                                                saved = hostItem.saved,
                                                overrideHost = hostItem.host,
                                                overridePort = hostItem.port
                                            )
                                        }
                                    },
                                    moreMenuContent = { dismiss ->
                                        val subCount = desktopState.virtualScreenSlots.size
                                        if (hostItem.connected && desktopState.canCastDesktop) {
                                            OmniVisionMenuRow(
                                                label = "桌面投屏",
                                                leadingIcon = Icons.Rounded.Cast,
                                                enabled = !desktopState.startingCast,
                                                onClick = {
                                                    dismiss()
                                                    MacCompanionClient.startDesktopCast(autoLaunchWindow = true)
                                                }
                                            )
                                            OmniVisionMenuRow(
                                                label = "新建虚拟扩展屏（$subCount/2）",
                                                leadingIcon = Icons.Rounded.DesktopWindows,
                                                enabled = subCount < 2 && !desktopState.creatingSubScreen,
                                                onClick = {
                                                    dismiss()
                                                    MacCompanionClient.createVirtualSubScreen()
                                                }
                                            )
                                            OmniVisionMenuDivider()
                                        }
                                        OmniVisionMenuRow(
                                            label = "打开 / 关闭独立虚拟键盘",
                                            leadingIcon = Icons.Rounded.Keyboard,
                                            onClick = {
                                                dismiss()
                                                DesktopKeyboardWindowActivity.toggle(context)
                                            }
                                        )
                                        if (hostItem.connected) {
                                            OmniVisionMenuDivider()
                                            OmniVisionMenuRow(
                                                label = if (desktopState.micUploadActive) "停止头显麦克风回传" else "将头显用作电脑麦克风",
                                                leadingIcon = Icons.Rounded.Mic,
                                                onClick = {
                                                    dismiss()
                                                    if (desktopState.micUploadActive) {
                                                        MacCompanionClient.stopMicUpload()
                                                    } else if (QuestMicStreamer.hasRecordPermission(context)) {
                                                        MacCompanionClient.startMicUpload(context)
                                                    } else {
                                                        onRequestMicPermission()
                                                    }
                                                }
                                            )
                                            OmniVisionMenuRow(
                                                label = "把剪贴板发到电脑",
                                                leadingIcon = Icons.Rounded.ContentCopy,
                                                onClick = {
                                                    dismiss()
                                                    MacCompanionClient.pushClipboardToDesktop(context)
                                                }
                                            )
                                            OmniVisionMenuRow(
                                                label = "从电脑拉取剪贴板",
                                                leadingIcon = Icons.Rounded.ContentCopy,
                                                onClick = {
                                                    dismiss()
                                                    MacCompanionClient.pullClipboardFromDesktop()
                                                }
                                            )
                                        }
                                        OmniVisionMenuDivider()
                                        OmniVisionMenuRow(
                                            label = "移除此电脑",
                                            leadingIcon = Icons.Rounded.DeleteOutline,
                                            destructive = true,
                                            onClick = {
                                                dismiss()
                                                if (hostItem.connected) MacCompanionClient.unpairCurrent()
                                                else hostItem.saved?.let { MacCompanionClient.removeSavedHost(it.hostId) }
                                            }
                                        )
                                    }
                                )
                            } else {
                                val unsavedCount = desktopState.discoveredHosts.count {
                                    MacCompanionClient.findSavedFor(it) == null
                                }
                                DashedAddDeviceCard(
                                    modifier = Modifier.weight(1f),
                                    title = "配对新电脑",
                                    subtitle = if (unsavedCount > 0) {
                                        "局域网内还有 $unsavedCount 台待配对电脑"
                                    } else {
                                        "自动识别 macOS 与 Windows 型号比例"
                                    },
                                    onClick = {
                                        OmniLinkPromptLauncher.launchDesktopPairWindow(
                                            context = context,
                                            initialHost = desktopState.discoveredHosts.firstOrNull()?.host.orEmpty(),
                                            initialPort = "45880"
                                        )
                                    }
                                )
                            }
                        }
                        if (pair.size == 1) {
                            Spacer(modifier = Modifier.weight(1f))
                        }
                    }
                }
            }
        }

        val unsavedDiscovered = desktopState.discoveredHosts.filter {
            MacCompanionClient.findSavedFor(it) == null
        }
        if (allHosts.isEmpty() || unsavedDiscovered.isNotEmpty()) {
            item("computer_lan_discovery") {
                VisionGroup(title = "局域网发现的电脑（自动识别 macOS / Windows）") {
                    if (unsavedDiscovered.isEmpty()) {
                        VisionRow(
                            title = if (desktopState.scanning) "正在扫描局域网 Mac / Windows 小帮手…" else "未发现新电脑",
                            subtitle = "请在 Mac 或 Windows 打开「OmniQuest 小帮手 → 连接电脑」并开启局域网广播",
                            icon = Icons.Rounded.Computer,
                            iconTint = VisionTokens.Blue
                        )
                    } else {
                        unsavedDiscovered.forEachIndexed { idx, host ->
                            val isMac = host.os.equals("macos", ignoreCase = true)
                            val osTag = if (isMac) "macOS" else "Windows"
                            VisionRow(
                                title = host.displayName,
                                subtitle = "$osTag · ${host.host}:${host.port} · 首次连接需 6 位配对码",
                                icon = if (isMac) Icons.Rounded.LaptopMac else Icons.Rounded.DesktopWindows,
                                iconTint = if (isMac) Color(0xFFE2E8F0) else VisionTokens.Blue,
                                showDivider = idx != unsavedDiscovered.lastIndex,
                                trailing = {
                                    VisionGlassActionButton("首次配对", style = VisionButtonStyle.Primary) {
                                        OmniLinkPromptLauncher.launchDesktopPairWindow(
                                            context = context,
                                            initialHost = host.host,
                                            initialPort = host.port.toString(),
                                            hostName = host.displayName
                                        )
                                    }
                                }
                            )
                        }
                    }
                }
            }
        }
    } else {
        // 顶部「设置」Tab：电脑参数分类放置（画质与编码 / 声音与显示 / 操控与权限）
        val isMac = desktopState.connectedOs.equals("macos", ignoreCase = true)
        val dCfg = desktopState.settings

        item("computer_settings_category") {
            QuestSegmentedControl(
                labels = listOf("画质与编码", "声音与显示", "操控与权限"),
                selected = pcSettingsCat,
                onSelect = onSelectPcSettingsCat,
                modifier = Modifier.fillMaxWidth()
            )
        }

        when (pcSettingsCat) {
            0 -> {
                item("pc_cfg_stream") {
                    VisionGroup(title = "画质、帧率与编码设置（实时生效）") {
                        CastMenuOption(
                            title = if (isMac) "清晰度" else "分辨率",
                            subtitle = if (isMac) {
                                "默认按当前内网网速自动匹配最高清晰度（${dCfg.autoClarityLabel(desktopState.lanLinkSpeedMbps, desktopState.rttMs)}）"
                            } else {
                                "支持自动按内网网速或自定义任意分辨率（640..3840 × 480..2160）"
                            },
                            icon = Icons.Rounded.AspectRatio,
                            iconTint = VisionTokens.Blue,
                            showDivider = true,
                            selected = dCfg.resolutionPreset,
                            options = listOf("auto", "native", "4k", "1440p", "1080p", "720p", "custom"),
                            label = {
                                when (it) {
                                    "auto" -> "自动（${dCfg.autoClarityLabel(desktopState.lanLinkSpeedMbps, desktopState.rttMs)}）"
                                    "native" -> if (isMac) "原画超清" else "原生最高物理分辨率"
                                    "4k" -> if (isMac) "4K 超清" else "4K (3840×2160)"
                                    "1440p" -> if (isMac) "2K 高清" else "2K (2560×1440)"
                                    "1080p" -> if (isMac) "1080p 标清" else "1080p (1920×1080)"
                                    "720p" -> if (isMac) "720p 流畅" else "720p (1280×720)"
                                    "custom" -> "自定义（${dCfg.customWidth}×${dCfg.customHeight}）"
                                    else -> "自动"
                                }
                            }
                        ) { preset ->
                            MacCompanionClient.updateSettings(restartCastIfActive = preset != "custom") { it.copy(resolutionPreset = preset) }
                        }
                        if (dCfg.resolutionPreset == "custom") {
                            var widthInput by remember(dCfg.customWidth) { mutableStateOf(dCfg.customWidth.toString()) }
                            var heightInput by remember(dCfg.customHeight) { mutableStateOf(dCfg.customHeight.toString()) }
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp, vertical = 10.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    QuestTextField(
                                        value = widthInput,
                                        onValueChange = { s -> widthInput = s.filter { it.isDigit() }.take(4) },
                                        label = "宽度",
                                        placeholder = "640-3840",
                                        modifier = Modifier.width(140.dp)
                                    )
                                    Text("×", color = Color.White.copy(alpha = 0.7f), fontSize = 15.sp, fontWeight = FontWeight.Bold)
                                    QuestTextField(
                                        value = heightInput,
                                        onValueChange = { s -> heightInput = s.filter { it.isDigit() }.take(4) },
                                        label = "高度",
                                        placeholder = "480-2160",
                                        modifier = Modifier.width(140.dp)
                                    )
                                    VisionGlassActionButton("应用", style = VisionButtonStyle.Primary) {
                                        val w = (widthInput.toIntOrNull() ?: dCfg.customWidth).coerceIn(640, 3840) and 1.inv()
                                        val h = (heightInput.toIntOrNull() ?: dCfg.customHeight).coerceIn(480, 2160) and 1.inv()
                                        widthInput = w.toString()
                                        heightInput = h.toString()
                                        MacCompanionClient.updateSettings(restartCastIfActive = true) {
                                            it.copy(resolutionPreset = "custom", customWidth = w, customHeight = h)
                                        }
                                    }
                                }
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .horizontalScroll(rememberScrollState()),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    listOf(
                                        "带鱼屏 2560×1080" to (2560 to 1080),
                                        "超宽 3440×1440" to (3440 to 1440),
                                        "16:10 1920×1200" to (1920 to 1200),
                                        "竖屏 1080×1920" to (1080 to 1920)
                                    ).forEach { (chipLabel, wh) ->
                                        VisionGlassActionButton(chipLabel) {
                                            widthInput = wh.first.toString()
                                            heightInput = wh.second.toString()
                                            MacCompanionClient.updateSettings(restartCastIfActive = true) {
                                                it.copy(resolutionPreset = "custom", customWidth = wh.first, customHeight = wh.second)
                                            }
                                        }
                                    }
                                }
                            }
                        }
                        CastMenuOption(
                            title = "目标帧率",
                            subtitle = "实际帧率上限受显示器刷新率（60Hz / 120Hz）影响",
                            icon = Icons.Rounded.Speed,
                            iconTint = VisionTokens.Green,
                            showDivider = true,
                            selected = dCfg.fps,
                            options = listOf(30, 60, 90, 120),
                            label = { "$it FPS" }
                        ) { fps ->
                            MacCompanionClient.updateSettings(restartCastIfActive = true) { it.copy(fps = fps) }
                        }
                        CastMenuOption(
                            title = "视频编码器",
                            subtitle = "H.265 (HEVC) 同画质带宽省 ~40%，更稳更流畅",
                            icon = Icons.Rounded.HighQuality,
                            iconTint = VisionTokens.Purple,
                            showDivider = true,
                            selected = dCfg.codec,
                            options = listOf("hevc", "h264"),
                            label = { if (it == "hevc") "H.265 / HEVC（推荐）" else "H.264（通用兼容）" }
                        ) { codec ->
                            MacCompanionClient.updateSettings(restartCastIfActive = true) { it.copy(codec = codec) }
                        }
                        VisionSliderTableRow(
                            title = "视频码率上限",
                            valueLabel = "${dCfg.bitrateMbps} Mbps",
                            value = dCfg.bitrateMbps.toFloat(),
                            onValueChange = { v ->
                                MacCompanionClient.updateSettings(restartCastIfActive = false) {
                                    it.copy(bitrateMbps = v.toInt().coerceIn(4, 40))
                                }
                            },
                            onValueChangeFinished = {
                                if (desktopState.activeCast != null) MacCompanionClient.startDesktopCast()
                            },
                            valueRange = 4f..40f,
                            steps = 17,
                            showDivider = false
                        )
                    }
                }
            }
            1 -> {
                item("pc_cfg_audio") {
                    VisionGroup(title = "声音回传与头显麦克风") {
                        CastMenuOption(
                            title = "声音播放位置",
                            subtitle = "默认仅在头显播放（投屏时自动静音电脑，断开后恢复）",
                            icon = Icons.AutoMirrored.Rounded.VolumeUp,
                            iconTint = VisionTokens.Blue,
                            showDivider = true,
                            selected = dCfg.audioMode,
                            options = listOf("headset", "both", "computer"),
                            label = {
                                when (it) {
                                    "headset" -> "仅在头显播放（默认）"
                                    "both" -> "电脑与头显同时播放"
                                    else -> "仅在电脑播放"
                                }
                            }
                        ) { mode ->
                            MacCompanionClient.updateAudioMode(mode)
                        }
                        VisionToggleRow(
                            title = "将头显用作电脑麦克风",
                            subtitle = if (desktopState.micUploadActive) {
                                if (desktopState.micHasVirtualDriver) "正在传输 → ${desktopState.micOutputDevice}"
                                else "通道已开启，电脑端需安装虚拟声卡（BlackHole / VB-Cable）"
                            } else {
                                "开启后实时把 Quest 麦克风回传到电脑"
                            },
                            checked = desktopState.micUploadActive,
                            onCheckedChange = { enabled ->
                                if (enabled) {
                                    if (QuestMicStreamer.hasRecordPermission(context)) MacCompanionClient.startMicUpload(context)
                                    else onRequestMicPermission()
                                } else {
                                    MacCompanionClient.stopMicUpload()
                                }
                            },
                            showDivider = true
                        )
                        VisionToggleRow(
                            title = "连接电脑后自动开启头显麦克风",
                            subtitle = "每次连上电脑时自动启用 Quest 麦克风",
                            checked = dCfg.autoEnableQuestMic,
                            onCheckedChange = { enabled ->
                                MacCompanionClient.setAutoEnableQuestMic(enabled)
                                if (enabled && desktopState.connected && !desktopState.micUploadActive) {
                                    if (QuestMicStreamer.hasRecordPermission(context)) MacCompanionClient.startMicUpload(context)
                                    else onRequestMicPermission()
                                }
                            },
                            showDivider = false
                        )
                    }
                }
                item("pc_cfg_displays") {
                    VisionGroup(title = "多屏扩展与显示设置") {
                        if (desktopState.displays.isNotEmpty()) {
                            CastMenuOption(
                                title = "当前投屏显示器",
                                subtitle = "共检测到 ${desktopState.displays.size} 块显示器",
                                icon = Icons.Rounded.Computer,
                                iconTint = VisionTokens.Green,
                                showDivider = true,
                                selected = dCfg.selectedDisplayId,
                                options = listOf(0) + desktopState.displays.map { it.id },
                                label = { id ->
                                    if (id == 0) "自动（主显示器）"
                                    else desktopState.displays.firstOrNull { it.id == id }?.let {
                                        "${it.name}（${it.physicalWidth}×${it.physicalHeight} @ ${it.refreshRate}Hz）"
                                    } ?: "显示器 $id"
                                }
                            ) { dispId ->
                                MacCompanionClient.updateSettings(restartCastIfActive = true) { it.copy(selectedDisplayId = dispId) }
                            }
                        }
                        VisionToggleRow(
                            title = "显示电脑鼠标光标",
                            subtitle = "在投屏画面中实时绘制系统鼠标指针",
                            checked = dCfg.showCursor,
                            onCheckedChange = { c -> MacCompanionClient.updateSettings(restartCastIfActive = true) { it.copy(showCursor = c) } },
                            showDivider = true
                        )
                        VisionToggleRow(
                            title = "显示性能统计 HUD",
                            subtitle = "在投屏顶栏实时显示 FPS、编码器、码率与延迟（ms）",
                            checked = dCfg.showStatsHud,
                            onCheckedChange = { c -> MacCompanionClient.updateSettings { it.copy(showStatsHud = c) } },
                            showDivider = false
                        )
                    }
                }
            }
            else -> {
                item("pc_cfg_controls") {
                    VisionGroup(title = "操控、虚拟键盘与剪贴板") {
                        VisionToggleRow(
                            title = "手势与控制器",
                            subtitle = "开启后允许通过手势和手柄点击操控电脑；关闭后变为纯投屏观看模式",
                            checked = !dCfg.viewOnly,
                            onCheckedChange = { enabled ->
                                if (!enabled) DesktopKeyboardWindowActivity.closeIfOpen()
                                MacCompanionClient.updateSettings { it.copy(viewOnly = !enabled) }
                            },
                            showDivider = true
                        )
                        VisionToggleRow(
                            title = "电脑输入（跨屏控制头显）",
                            subtitle = "将电脑鼠标滑过边缘直接进入 Quest 控制（Ctrl+Opt+Esc 收回）",
                            checked = dCfg.pcInputToQuest,
                            onCheckedChange = { enabled -> MacCompanionClient.setPcInput(enabled) },
                            showDivider = true
                        )
                        VisionToggleRow(
                            title = "触控板相对移动模式",
                            subtitle = "关闭：直接指向点击；开启：像笔记本触控板一样相对拖动光标",
                            checked = dCfg.trackpadMode,
                            onCheckedChange = { c -> MacCompanionClient.updateSettings { it.copy(trackpadMode = c) } },
                            showDivider = true
                        )
                        VisionToggleRow(
                            title = "自然滚动方向",
                            subtitle = "匹配 macOS 滚轮方向习惯",
                            checked = dCfg.naturalScroll,
                            onCheckedChange = { c -> MacCompanionClient.updateSettings { it.copy(naturalScroll = c) } },
                            showDivider = true
                        )
                        VisionSliderTableRow(
                            title = "滚轮滚动速度",
                            valueLabel = "${String.format("%.1f", dCfg.scrollSpeed)}x",
                            value = dCfg.scrollSpeed,
                            onValueChange = { v -> MacCompanionClient.updateSettings { it.copy(scrollSpeed = v.coerceIn(0.5f, 3.0f)) } },
                            valueRange = 0.5f..3.0f,
                            steps = 4,
                            showDivider = true
                        )
                        VisionRow(
                            title = "虚拟键盘样式与独立窗口",
                            subtitle = "当前：${keyboardSettings.theme.title} · 音效：${keyboardSettings.effectiveSound.title}",
                            icon = Icons.Rounded.Keyboard,
                            iconTint = VisionTokens.Blue,
                            showDivider = true,
                            trailing = {
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    VisionGlassActionButton("外观样式", onClick = onOpenKeyboardTab)
                                    VisionGlassActionButton("打开键盘", style = VisionButtonStyle.Primary) {
                                        DesktopKeyboardWindowActivity.toggle(context)
                                    }
                                }
                            }
                        )
                        VisionRow(
                            title = "双向剪贴板同步",
                            subtitle = "在 Quest 与电脑之间一键互传剪贴板文本",
                            icon = Icons.Rounded.ContentCopy,
                            iconTint = VisionTokens.Purple,
                            showDivider = false,
                            trailing = {
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    VisionGlassActionButton("发到电脑") { MacCompanionClient.pushClipboardToDesktop(context) }
                                    VisionGlassActionButton("从电脑拉取") { MacCompanionClient.pullClipboardFromDesktop() }
                                }
                            }
                        )
                    }
                }
                if (desktopState.connected) {
                    item("pc_cfg_perms") {
                        VisionGroup(title = if (isMac) "macOS 系统权限同步" else "Windows 运行状态") {
                            if (isMac) {
                                VisionRow(
                                    title = "屏幕录制权限",
                                    subtitle = if (desktopState.screenRecordingGranted) "已授权 · 可直接投屏 Mac 桌面" else "未授权 · 授权后可开启桌面投屏",
                                    icon = Icons.Rounded.CheckCircle,
                                    iconTint = if (desktopState.screenRecordingGranted) VisionTokens.Green else VisionTokens.Amber,
                                    showDivider = true,
                                    trailing = {
                                        if (!desktopState.screenRecordingGranted) {
                                            VisionGlassActionButton("在 Mac 上请求", style = VisionButtonStyle.Primary) {
                                                MacCompanionClient.requestPermission("screen_recording")
                                            }
                                        }
                                    }
                                )
                                VisionRow(
                                    title = "辅助功能权限",
                                    subtitle = if (desktopState.accessibilityGranted) "已授权 · 支持远程控制鼠标与键盘" else "未授权 · 当前仅可观看画面",
                                    icon = Icons.Rounded.CheckCircle,
                                    iconTint = if (desktopState.accessibilityGranted) VisionTokens.Green else VisionTokens.Amber,
                                    showDivider = true,
                                    trailing = {
                                        if (!desktopState.accessibilityGranted) {
                                            VisionGlassActionButton("在 Mac 上请求", style = VisionButtonStyle.Primary) {
                                                MacCompanionClient.requestPermission("accessibility")
                                            }
                                        }
                                    }
                                )
                            } else {
                                VisionRow(
                                    title = "Windows 状态",
                                    subtitle = if (desktopState.isElevated) "已连接（管理员权限运行）" else "已连接（标准用户权限）",
                                    icon = Icons.Rounded.CheckCircle,
                                    iconTint = VisionTokens.Green,
                                    showDivider = true
                                )
                            }
                            VisionRow(
                                title = "取消信任此电脑",
                                subtitle = "移除免码配对凭证，下次连接需重新输入 6 位配对码",
                                icon = Icons.Rounded.DeleteOutline,
                                iconTint = VisionTokens.Red,
                                trailing = {
                                    VisionGlassActionButton("取消配对", style = VisionButtonStyle.Destructive) {
                                        MacCompanionClient.unpairCurrent()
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

@Composable
private fun SpatialOnboardingHeroCard(
    title: String,
    subtitle: String,
    hardwarePreview: @Composable () -> Unit,
    primaryLabel: String,
    onPrimary: () -> Unit,
    secondaryLabel: String? = null,
    onSecondary: (() -> Unit)? = null
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(22.dp))
            .background(Color(0x28000000))
            .border(1.dp, Color.White.copy(alpha = 0.12f), RoundedCornerShape(22.dp))
            .padding(horizontal = 28.dp, vertical = 28.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        hardwarePreview()
        Spacer(Modifier.height(4.dp))
        Text(
            text = title,
            color = VisionTokens.TextPrimary,
            fontSize = 22.sp,
            fontWeight = FontWeight.Bold,
            textAlign = TextAlign.Center
        )
        Text(
            text = subtitle,
            color = VisionTokens.TextSecondary,
            fontSize = 14.sp,
            lineHeight = 20.sp,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(horizontal = 16.dp)
        )
        Spacer(Modifier.height(4.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            VisionGlassActionButton(
                label = primaryLabel,
                style = VisionButtonStyle.Primary,
                icon = Icons.Rounded.Add,
                onClick = onPrimary
            )
            if (secondaryLabel != null && onSecondary != null) {
                VisionGlassActionButton(
                    label = secondaryLabel,
                    onClick = onSecondary
                )
            }
        }
    }
}

@Composable
private fun PhoneGalleryModuleCard(
    modifier: Modifier,
    device: PhoneDeviceRecord,
    connected: Boolean,
    batteryPercent: Int?,
    onClickPreview: () -> Unit,
    onClickToggleConnect: () -> Unit,
    moreMenuContent: @Composable ColumnScope.(dismiss: () -> Unit) -> Unit
) {
    val context = LocalContext.current
    var moreExpanded by remember(device.id) { mutableStateOf(false) }
    val previewBmp = remember(device.id, connected) {
        loadPreviewBitmap(context, "phone_${device.id}.jpg")
    }
    val borderColor = if (connected) VisionTokens.Green.copy(alpha = 0.34f) else Color.White.copy(alpha = 0.12f)

    Column(
        modifier = modifier
            .clip(RoundedCornerShape(22.dp))
            .background(Color(0x2B000000))
            .border(1.dp, borderColor, RoundedCornerShape(22.dp))
    ) {
        // Studio Preview Stage
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(206.dp)
                .background(
                    Brush.radialGradient(
                        colors = listOf(Color(0x16FFFFFF), Color(0x36000000))
                    )
                )
                .clickable(onClick = onClickPreview)
                .padding(14.dp),
            contentAlignment = Alignment.Center
        ) {
            ParametricPhoneFrame(
                previewBitmap = previewBmp,
                brandHint = device.model,
                connected = connected,
                compact = false
            )
        }

        // Tightly grouped nameplate (3dp gap between title & status, [⋯][断开] vertically centered on right)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 13.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                Text(
                    text = device.model,
                    color = VisionTokens.TextPrimary,
                    fontSize = 16.sp,
                    lineHeight = 20.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(7.dp)
                            .clip(CircleShape)
                            .background(if (connected) VisionTokens.Green else VisionTokens.TextTertiary)
                    )
                    val meta = if (connected) {
                        if (batteryPercent != null) "已连接 · $batteryPercent%" else "已连接"
                    } else {
                        "已离线 · ${device.host}"
                    }
                    Text(
                        text = meta,
                        color = VisionTokens.TextSecondary,
                        fontSize = 13.sp,
                        lineHeight = 16.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Box {
                    VisionCircleGlassButton(
                        contentDescription = "更多快捷功能",
                        onClick = { moreExpanded = !moreExpanded }
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.MoreHoriz,
                            contentDescription = null,
                            tint = VisionTokens.TextPrimary,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                    SpatialDropdownMenu(
                        expanded = moreExpanded,
                        onDismissRequest = { moreExpanded = false },
                        width = 260.dp
                    ) {
                        moreMenuContent { moreExpanded = false }
                    }
                }
                VisionGlassActionButton(
                    label = if (connected) "断开" else "连接",
                    style = if (connected) VisionButtonStyle.Destructive else VisionButtonStyle.Primary,
                    onClick = onClickToggleConnect
                )
            }
        }
    }
}

@Composable
private fun ComputerGalleryModuleCard(
    modifier: Modifier,
    item: ComputerCardModel,
    aspectRatio: Float,
    connecting: Boolean,
    onClickPreview: () -> Unit,
    onClickToggleConnect: () -> Unit,
    moreMenuContent: @Composable ColumnScope.(dismiss: () -> Unit) -> Unit
) {
    val context = LocalContext.current
    var moreExpanded by remember(item.id) { mutableStateOf(false) }
    val isMac = item.os.equals("macos", ignoreCase = true)
    val previewBmp = remember(item.id, item.connected) {
        loadPreviewBitmap(context, "pc_${item.id}.jpg")
    }
    val borderColor = if (item.connected) VisionTokens.Green.copy(alpha = 0.34f) else Color.White.copy(alpha = 0.12f)
    val ratioLabel = when {
        aspectRatio >= 2.1f -> "21:9"
        aspectRatio <= 1.65f -> "16:10"
        else -> "16:9"
    }

    Column(
        modifier = modifier
            .clip(RoundedCornerShape(22.dp))
            .background(Color(0x2B000000))
            .border(1.dp, borderColor, RoundedCornerShape(22.dp))
    ) {
        // Studio Preview Stage with Parametric Mac / Windows Aspect Frame
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(206.dp)
                .background(
                    Brush.radialGradient(
                        colors = listOf(Color(0x16FFFFFF), Color(0x36000000))
                    )
                )
                .clickable(onClick = onClickPreview)
                .padding(16.dp),
            contentAlignment = Alignment.Center
        ) {
            ParametricComputerFrame(
                isMac = isMac,
                aspectRatio = aspectRatio,
                previewBitmap = previewBmp,
                compact = false
            )
            Text(
                text = ratioLabel,
                color = VisionTokens.TextTertiary,
                fontSize = 11.sp,
                modifier = Modifier.align(Alignment.BottomEnd)
            )
        }

        // Tightly grouped nameplate
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 13.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(32.dp)
                    .clip(RoundedCornerShape(9.dp))
                    .background(if (isMac) Color.White.copy(alpha = 0.12f) else VisionTokens.Blue.copy(alpha = 0.18f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = if (isMac) Icons.Rounded.LaptopMac else Icons.Rounded.DesktopWindows,
                    contentDescription = null,
                    tint = if (isMac) Color.White else VisionTokens.Blue,
                    modifier = Modifier.size(18.dp)
                )
            }

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                Text(
                    text = item.name,
                    color = VisionTokens.TextPrimary,
                    fontSize = 16.sp,
                    lineHeight = 20.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(7.dp)
                            .clip(CircleShape)
                            .background(if (item.connected) VisionTokens.Green else VisionTokens.TextTertiary)
                    )
                    Text(
                        text = "${if (isMac) "macOS" else "Windows"} · ${if (item.connected) "已连接" else "已离线"}",
                        color = VisionTokens.TextSecondary,
                        fontSize = 13.sp,
                        lineHeight = 16.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Box {
                    VisionCircleGlassButton(
                        contentDescription = "更多快捷功能",
                        onClick = { moreExpanded = !moreExpanded }
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.MoreHoriz,
                            contentDescription = null,
                            tint = VisionTokens.TextPrimary,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                    SpatialDropdownMenu(
                        expanded = moreExpanded,
                        onDismissRequest = { moreExpanded = false },
                        width = 260.dp
                    ) {
                        moreMenuContent { moreExpanded = false }
                    }
                }
                VisionGlassActionButton(
                    label = if (item.connected) "断开" else if (connecting) "连接中" else "连接",
                    style = if (item.connected) VisionButtonStyle.Destructive else VisionButtonStyle.Primary,
                    enabled = item.connected || !connecting,
                    onClick = onClickToggleConnect
                )
            }
        }
    }
}

@Composable
private fun DashedAddDeviceCard(
    modifier: Modifier,
    title: String,
    subtitle: String,
    onClick: () -> Unit
) {
    val dashColor = Color.White.copy(alpha = 0.22f)
    Column(
        modifier = modifier
            .height(276.dp)
            .clip(RoundedCornerShape(22.dp))
            .drawBehind {
                drawRoundRect(
                    color = dashColor,
                    cornerRadius = CornerRadius(22.dp.toPx(), 22.dp.toPx()),
                    style = Stroke(
                        width = 1.5.dp.toPx(),
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(12f, 10f), 0f)
                    )
                )
            }
            .clickable(onClick = onClick)
            .padding(20.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Box(
            modifier = Modifier
                .size(48.dp)
                .clip(CircleShape)
                .background(Color.White.copy(alpha = 0.09f))
                .border(1.dp, Color.White.copy(alpha = 0.16f), CircleShape),
            contentAlignment = Alignment.Center
        ) {
            Icon(Icons.Rounded.Add, contentDescription = null, tint = Color.White, modifier = Modifier.size(22.dp))
        }
        Spacer(Modifier.height(12.dp))
        Text(
            text = title,
            color = VisionTokens.TextPrimary,
            fontSize = 16.sp,
            fontWeight = FontWeight.SemiBold
        )
        Spacer(Modifier.height(4.dp))
        Text(
            text = subtitle,
            color = VisionTokens.TextSecondary,
            fontSize = 13.sp,
            lineHeight = 18.sp,
            textAlign = TextAlign.Center
        )
    }
}

@Composable
private fun ParametricPhoneFrame(
    previewBitmap: ImageBitmap?,
    brandHint: String,
    connected: Boolean,
    compact: Boolean
) {
    val frameW = if (compact) 76.dp else 94.dp
    val frameH = if (compact) 144.dp else 178.dp
    val isPixel = brandHint.contains("pixel", ignoreCase = true)
    val bezelBrush = if (isPixel) {
        Brush.linearGradient(listOf(Color(0xFFB5BCC7), Color(0xFF525866), Color(0xFF7B8291)))
    } else {
        Brush.linearGradient(listOf(Color(0xFF646A76), Color(0xFF262932), Color(0xFF454A56)))
    }

    Box(
        modifier = Modifier
            .width(frameW)
            .height(frameH)
            .clip(RoundedCornerShape(20.dp))
            .background(bezelBrush)
            .border(1.dp, Color.White.copy(alpha = 0.28f), RoundedCornerShape(20.dp))
            .padding(4.5.dp)
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .clip(RoundedCornerShape(15.5.dp))
                .background(
                    if (isPixel) {
                        Brush.linearGradient(listOf(Color(0xFF34D399), Color(0xFF0D9488), Color(0xFF0F172A)))
                    } else {
                        Brush.linearGradient(listOf(Color(0xFF0EA5E9), Color(0xFF2563EB), Color(0xFF1E1B4B)))
                    }
                )
        ) {
            if (previewBitmap != null) {
                Image(
                    bitmap = previewBitmap,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            } else {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = 7.dp, vertical = 10.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.SpaceBetween
                ) {
                    Spacer(Modifier.height(8.dp))
                    Icon(
                        imageVector = Icons.Rounded.Smartphone,
                        contentDescription = null,
                        tint = Color.White.copy(alpha = if (connected) 0.9f else 0.65f),
                        modifier = Modifier.size(if (compact) 22.dp else 28.dp)
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(7.dp))
                            .background(Color.White.copy(alpha = 0.18f))
                            .padding(4.dp),
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        listOf(Color(0xFF34D399), Color(0xFF38BDF8), Color(0xFFFB7185), Color(0xFFFBBF24)).forEach { c ->
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .aspectRatio(1f)
                                    .clip(RoundedCornerShape(3.5.dp))
                                    .background(c)
                            )
                        }
                    }
                }
            }
            // Center punch-hole camera
            Box(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 5.dp)
                    .size(6.dp)
                    .clip(CircleShape)
                    .background(Color(0xFF090B0F))
            )
        }
    }
}

@Composable
private fun ParametricComputerFrame(
    isMac: Boolean,
    aspectRatio: Float,
    previewBitmap: ImageBitmap?,
    compact: Boolean
) {
    val clampedRatio = aspectRatio.coerceIn(1.33f, 2.38f)
    val maxW = if (compact) 174.dp else if (clampedRatio >= 2.1f) 244.dp else 224.dp

    Column(
        modifier = Modifier.width(maxW),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(clampedRatio)
                .clip(RoundedCornerShape(10.dp))
                .background(Brush.linearGradient(listOf(Color(0xFF4B505D), Color(0xFF16181F))))
                .border(1.dp, Color.White.copy(alpha = 0.22f), RoundedCornerShape(10.dp))
                .padding(4.5.dp)
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .clip(RoundedCornerShape(6.dp))
                    .background(
                        if (isMac) {
                            Brush.linearGradient(listOf(Color(0xFFEA580C), Color(0xFF0EA5E9), Color(0xFF1E1B4B)))
                        } else if (clampedRatio >= 2.1f) {
                            Brush.linearGradient(listOf(Color(0xFFEC4899), Color(0xFF0EA5E9), Color(0xFF17122B)))
                        } else {
                            Brush.linearGradient(listOf(Color(0xFF38BDF8), Color(0xFF1D4ED8), Color(0xFF07142B)))
                        }
                    )
            ) {
                if (previewBitmap != null) {
                    Image(
                        bitmap = previewBitmap,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                } else {
                    if (isMac) {
                        // macOS menu bar + mini dock
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(11.dp)
                                .background(Color.Black.copy(alpha = 0.28f))
                                .align(Alignment.TopCenter)
                        )
                        Row(
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .padding(bottom = 5.dp)
                                .clip(RoundedCornerShape(4.dp))
                                .background(Color.White.copy(alpha = 0.26f))
                                .padding(horizontal = 5.dp, vertical = 2.dp),
                            horizontalArrangement = Arrangement.spacedBy(3.dp)
                        ) {
                            listOf(Color(0xFF38BDF8), Color(0xFF34D399), Color(0xFFFB7185), Color(0xFFFBBF24)).forEach { c ->
                                Box(Modifier.size(6.dp).clip(RoundedCornerShape(1.5.dp)).background(c))
                            }
                        }
                    } else {
                        // Windows centered taskbar
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(12.dp)
                                .background(Color(0xA60F172A))
                                .align(Alignment.BottomCenter),
                            horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterHorizontally),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            listOf(Color(0xFF38BDF8), Color(0xFF94A3B8), Color(0xFFFBBF24), Color(0xFF34D399)).forEach { c ->
                                Box(Modifier.size(5.dp).clip(RoundedCornerShape(1.dp)).background(c))
                            }
                        }
                    }
                }
                if (isMac) {
                    // MacBook Pro notch
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .width(24.dp)
                            .height(6.dp)
                            .clip(RoundedCornerShape(bottomStart = 4.dp, bottomEnd = 4.dp))
                            .background(Color(0xFF111318))
                    )
                }
            }
        }

        if (isMac) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(0.96f)
                    .height(5.dp)
                    .clip(RoundedCornerShape(bottomStart = 6.dp, bottomEnd = 6.dp))
                    .background(Brush.verticalGradient(listOf(Color(0xFFB8BEC8), Color(0xFF686E7A))))
            )
        } else {
            Box(
                modifier = Modifier
                    .width(20.dp)
                    .height(9.dp)
                    .background(Brush.verticalGradient(listOf(Color(0xFF4B505D), Color(0xFF23262F))))
            )
            Box(
                modifier = Modifier
                    .width(60.dp)
                    .height(3.5.dp)
                    .clip(CircleShape)
                    .background(Color(0xFF5A606E))
            )
        }
    }
}
