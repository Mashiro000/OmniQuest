package com.omniquest.app.phonecast.protocol

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.content.BroadcastReceiver
import android.content.IntentFilter
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.omniquest.app.ui.*
import dev.questui.QuestSegmentedControl

// Horizon's Bluetooth panel can omit phones. Android's pairing activity starts classic discovery.
internal fun Context.openIphonePairing() {
    val opened = listOf(
        "android.settings.BLUETOOTH_PAIRING_SETTINGS",
        Settings.ACTION_BLUETOOTH_SETTINGS
    ).any { action ->
        runCatching {
            startActivity(Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }.isSuccess
    }
    if (!opened) {
        android.widget.Toast.makeText(this, "请打开系统蓝牙设置", android.widget.Toast.LENGTH_SHORT).show()
    }
}

private fun requiredWirelessPermissions(): Array<String> = buildList {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        add(Manifest.permission.BLUETOOTH_CONNECT)
        add(Manifest.permission.BLUETOOTH_SCAN)
        add(Manifest.permission.BLUETOOTH_ADVERTISE)
    }
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        add(Manifest.permission.NEARBY_WIFI_DEVICES)
    }
    add(Manifest.permission.RECORD_AUDIO)
}.toTypedArray()

private fun hasWirelessPermissions(context: Context): Boolean =
    requiredWirelessPermissions().all {
        ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED
    }

@SuppressLint("MissingPermission")
private fun readBondedBluetoothDevices(context: Context): List<Pair<String, String>> {
    if (!hasWirelessPermissions(context)) return emptyList()
    return runCatching {
        val adapter = context.getSystemService(BluetoothManager::class.java)?.adapter ?: return emptyList()
        adapter.bondedDevices.orEmpty().map { dev ->
            (dev.name ?: dev.address) to dev.address
        }.sortedBy { it.first }
    }.getOrDefault(emptyList())
}

/**
 * 协议互联主内容区：顶部分段按钮仅展示协议名称，界面保持极简清晰。
 */
internal fun LazyListScope.protocolHubTabContent(
    hub: ProtocolHubManager,
    config: ProtocolHubConfig,
    runtime: ProtocolRuntimeState
) {
    val selected = config.selectedProtocol
    val isThisRunning = runtime.activeProtocol == selected && runtime.phase != ProtocolConnectionPhase.STOPPED
    val isConnected = isThisRunning && runtime.phase == ProtocolConnectionPhase.CONNECTED

    // 1. 顶部分段按钮（使用组件库 QuestSegmentedControl，仅展示协议名称）
    item("protocol_segmented_selector") {
        val protocols = ProjectionProtocol.entries
        QuestSegmentedControl(
            labels = protocols.map { it.shortName },
            selected = protocols.indexOf(selected).coerceAtLeast(0),
            onSelect = { idx -> hub.selectProtocol(protocols[idx]) },
            modifier = Modifier.fillMaxWidth()
        )
    }

    // 2. 当前协议状态卡（仅在真正连上后自动弹出窗口）
    item("protocol_hero") {
        val context = LocalContext.current
        var permsGranted by remember { mutableStateOf(hasWirelessPermissions(context)) }

        val permLauncher = rememberLauncherForActivityResult(
            ActivityResultContracts.RequestMultiplePermissions()
        ) {
            permsGranted = hasWirelessPermissions(context)
            hub.startProtocol(selected)
        }

        LaunchedEffect(isConnected) {
            if (isConnected && hub.claimProjectionLaunch()) {
                ProtocolProjectionWindowActivity.launch(context)
            }
        }

        VisionHeroStatusCard(
            icon = when (selected) {
                ProjectionProtocol.CARPLAY -> Icons.Rounded.PhoneIphone
                ProjectionProtocol.ANDROID_AUTO -> Icons.Rounded.DirectionsCar
                ProjectionProtocol.HICAR -> Icons.Rounded.Phonelink
                ProjectionProtocol.CARLINK -> Icons.Rounded.CastConnected
                ProjectionProtocol.CARLIFE -> Icons.Rounded.Navigation
            },
            accent = if (isConnected) Color(0xFF34D399) else selected.accentColor,
            title = selected.shortName,
            subtitle = if (isThisRunning) {
                buildString {
                    append(runtime.statusText)
                    if (runtime.localIp.isNotBlank()) append(" · ").append(runtime.localIp)
                }
            } else {
                selected.ecosystemLabel
            },
            badgeText = when {
                !isThisRunning -> "未启动"
                isConnected -> "已连接"
                runtime.phase == ProtocolConnectionPhase.PAIRING -> "等待配对"
                runtime.phase == ProtocolConnectionPhase.ERROR -> "异常"
                else -> "等待连接"
            },
            badgeColor = when {
                !isThisRunning -> Color(0xFF94A3B8)
                isConnected -> Color(0xFF34D399)
                runtime.phase == ProtocolConnectionPhase.ERROR -> Color(0xFFF87171)
                else -> selected.accentColor
            },
            trailing = {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (isThisRunning && runtime.phase != ProtocolConnectionPhase.ERROR) {
                        if (isConnected) {
                            VisionGlassActionButton("打开投屏", style = VisionButtonStyle.Primary, icon = Icons.Rounded.Cast) {
                                ProtocolProjectionWindowActivity.launch(context)
                            }
                            if (selected.supportsClusterHud) {
                                VisionGlassActionButton("副屏 HUD", icon = Icons.Rounded.Map) {
                                    CarPlayClusterHudWindowActivity.launch(context)
                                }
                            }
                        }
                        VisionGlassActionButton("停止", style = VisionButtonStyle.Destructive) {
                            hub.stopActiveProtocol()
                        }
                    } else {
                        VisionGlassActionButton(
                            if (isThisRunning) "重试" else "启动",
                            style = VisionButtonStyle.Primary,
                            icon = Icons.Rounded.PlayArrow
                        ) {
                            if (!permsGranted) {
                                permLauncher.launch(requiredWirelessPermissions())
                            } else {
                                hub.startProtocol(selected)
                            }
                        }
                    }
                }
            }
        )
    }

    // 3. CarPlay 蓝牙配对（仅无线模式显示）
    if (selected == ProjectionProtocol.CARPLAY && config.carPlay.transportMode != ProtocolTransportMode.USB_WIRED) {
        item("carplay_connection_prep") {
            val context = LocalContext.current
            var permsGranted by remember { mutableStateOf(hasWirelessPermissions(context)) }
            var bonded by remember(permsGranted) { mutableStateOf(readBondedBluetoothDevices(context)) }

            val permLauncher = rememberLauncherForActivityResult(
                ActivityResultContracts.RequestMultiplePermissions()
            ) {
                permsGranted = hasWirelessPermissions(context)
                bonded = readBondedBluetoothDevices(context)
            }

            DisposableEffect(context, permsGranted) {
                val receiver = object : BroadcastReceiver() {
                    override fun onReceive(context: Context, intent: Intent) {
                        bonded = readBondedBluetoothDevices(context)
                    }
                }
                ContextCompat.registerReceiver(
                    context, receiver, IntentFilter(BluetoothDevice.ACTION_BOND_STATE_CHANGED),
                    ContextCompat.RECEIVER_EXPORTED
                )
                onDispose { context.unregisterReceiver(receiver) }
            }

            val cp = config.carPlay
            VisionGroup(title = "蓝牙配对") {
                if (!permsGranted) {
                    VisionRow(
                        title = "蓝牙权限",
                        subtitle = "未授权",
                        trailing = {
                            VisionGlassActionButton("授权", style = VisionButtonStyle.Primary) {
                                permLauncher.launch(requiredWirelessPermissions())
                            }
                        }
                    )
                }
                VisionRow(
                    title = "iPhone 蓝牙",
                    subtitle = if (bonded.isEmpty()) "未配对设备" else "已配对 ${bonded.size} 台",
                    trailing = {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            VisionGlassActionButton("配对 iPhone", style = VisionButtonStyle.Primary) {
                                context.openIphonePairing()
                            }
                            VisionGlassActionButton("刷新") {
                                permsGranted = hasWirelessPermissions(context)
                                bonded = readBondedBluetoothDevices(context)
                            }
                        }
                    }
                )
                bonded.forEach { (name, mac) ->
                    val chosen = cp.targetBluetoothAddress.equals(mac, ignoreCase = true)
                    VisionRow(
                        title = name,
                        subtitle = mac,
                        trailing = {
                            VisionGlassActionButton(
                                label = if (chosen) "已选定" else "选择",
                                style = if (chosen) VisionButtonStyle.Primary else VisionButtonStyle.Secondary
                            ) {
                                hub.updateConfig {
                                    it.copy(carPlay = it.carPlay.copy(targetBluetoothAddress = if (chosen) "" else mac))
                                }
                            }
                        }
                    )
                }
            }
        }
    }

    // 4. HiCar 6 位连接码（仅配对中显示）
    if (isThisRunning && !runtime.pairingPin.isNullOrBlank()) {
        item("protocol_pin") {
            VisionGroup(title = "连接码") {
                VisionRow(
                    title = "手机端输入此配对码",
                    trailing = {
                        Text(
                            text = runtime.pairingPin.orEmpty(),
                            color = Color(0xFF60A5FA),
                            fontSize = 22.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 3.sp
                        )
                    }
                )
            }
        }
    }

    // 5. 各协议专属设置（精简无废话）
    item("protocol_specific_settings_${selected.id}") {
        when (selected) {
            ProjectionProtocol.CARPLAY -> CarPlaySpecificSettings(hub, config.carPlay, runtime)
            ProjectionProtocol.ANDROID_AUTO -> AndroidAutoSpecificSettings(hub, config.androidAuto)
            ProjectionProtocol.HICAR -> HiCarSpecificSettings(hub, config.hiCar)
            ProjectionProtocol.CARLINK -> CarLinkSpecificSettings(hub, config.carLink)
            ProjectionProtocol.CARLIFE -> CarLifeSpecificSettings(hub, config.carLife)
        }
    }
}

@Composable
private fun CarPlaySpecificSettings(
    hub: ProtocolHubManager,
    cp: CarPlayProtocolSettings,
    runtime: ProtocolRuntimeState
) {
    VisionGroup(title = "CarPlay 设置") {
        VisionRow(
            title = "连接通道",
            subtitle = cp.transportMode.label,
            trailing = {
                VisionGlassActionButton("切换") {
                    val entries = ProtocolTransportMode.entries
                    val next = entries[(entries.indexOf(cp.transportMode) + 1) % entries.size]
                    hub.updateConfig { it.copy(carPlay = it.carPlay.copy(transportMode = next)) }
                }
            }
        )
        VisionRow(
            title = "分辨率与帧率",
            subtitle = "长边 ${cp.maxLongEdgePx} px · ${cp.targetFps} fps · 重新连接后生效",
            trailing = {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    VisionGlassActionButton("${cp.maxLongEdgePx} px") {
                        val next = when (cp.maxLongEdgePx) { 1280 -> 1920; 1920 -> 2560; else -> 1280 }
                        hub.updateConfig { it.copy(carPlay = it.carPlay.copy(maxLongEdgePx = next)) }
                    }
                    VisionGlassActionButton("${cp.targetFps}fps") {
                        val next = if (cp.targetFps >= 60) 30 else 60
                        hub.updateConfig { it.copy(carPlay = it.carPlay.copy(targetFps = next)) }
                    }
                }
            }
        )
        if (runtime.activeProtocol == ProjectionProtocol.CARPLAY && runtime.phase == ProtocolConnectionPhase.CONNECTED) {
            VisionGlassActionButton("应用设置并重连 CarPlay") {
                hub.startProtocol(ProjectionProtocol.CARPLAY)
            }
        }
        VisionRow(
            title = "界面密度",
            subtitle = "${cp.uiDensity.label} · ${runtime.physicalWidthMm}×${runtime.physicalHeightMm} mm",
            trailing = {
                VisionGlassActionButton("切换") {
                    val entries = ProtocolUiDensity.entries
                    val next = entries[(entries.indexOf(cp.uiDensity) + 1) % entries.size]
                    hub.updateConfig { it.copy(carPlay = it.carPlay.copy(uiDensity = next)) }
                }
            }
        )
        VisionSliderTableRow(
            title = "物理宽度微调",
            value = cp.manualWidthOffsetMm.toFloat(),
            valueRange = -50f..50f,
            valueLabel = "${if (cp.manualWidthOffsetMm >= 0) "+" else ""}${cp.manualWidthOffsetMm} mm",
            onValueChange = { v ->
                hub.updateConfig { it.copy(carPlay = it.carPlay.copy(manualWidthOffsetMm = v.toInt())) }
            }
        )
        VisionToggleRow(
            title = "动态 ViewArea 热切换",
            checked = cp.dynamicViewAreaHotSwitch,
            onCheckedChange = { v -> hub.updateConfig { it.copy(carPlay = it.carPlay.copy(dynamicViewAreaHotSwitch = v)) } }
        )
        VisionToggleRow(
            title = "HEVC (H.265) 解码",
            checked = cp.preferHevc,
            onCheckedChange = { v -> hub.updateConfig { it.copy(carPlay = it.carPlay.copy(preferHevc = v)) } }
        )
        VisionRow(
            title = "外观模式",
            subtitle = cp.nightMode.label,
            trailing = {
                VisionGlassActionButton("切换") {
                    val entries = ProtocolNightMode.entries
                    val next = entries[(entries.indexOf(cp.nightMode) + 1) % entries.size]
                    hub.updateConfig { it.copy(carPlay = it.carPlay.copy(nightMode = next)) }
                }
            }
        )
        VisionToggleRow(
            title = "副屏地图与导航 HUD",
            checked = cp.enableClusterHud,
            onCheckedChange = { v -> hub.updateConfig { it.copy(carPlay = it.carPlay.copy(enableClusterHud = v)) } }
        )
        if (cp.enableClusterHud) {
            VisionRow(
                title = "副屏显示模式",
                subtitle = cp.clusterMode.label,
                trailing = {
                    VisionGlassActionButton("切换") {
                        val entries = CarPlayClusterMode.entries
                        val next = entries[(entries.indexOf(cp.clusterMode) + 1) % entries.size]
                        hub.updateConfig { it.copy(carPlay = it.carPlay.copy(clusterMode = next)) }
                    }
                }
            )
        }
        VisionToggleRow(
            title = "Siri 麦克风",
            checked = cp.enableSiriMic,
            onCheckedChange = { v -> hub.updateConfig { it.copy(carPlay = it.carPlay.copy(enableSiriMic = v)) } }
        )
        VisionSliderTableRow(
            title = "音频缓冲",
            value = cp.mediaBufferMs.toFloat(),
            valueRange = 80f..400f,
            valueLabel = "${cp.mediaBufferMs} ms",
            onValueChange = { v -> hub.updateConfig { it.copy(carPlay = it.carPlay.copy(mediaBufferMs = v.toInt())) } }
        )
    }
}

@Composable
private fun AndroidAutoSpecificSettings(
    hub: ProtocolHubManager,
    aa: AndroidAutoProtocolSettings
) {
    VisionGroup(title = "Android Auto 设置") {
        VisionRow(
            title = "连接通道",
            subtitle = "${aa.transportMode.label} · ${aa.tcpPort}",
            trailing = {
                VisionGlassActionButton("切换") {
                    val entries = ProtocolTransportMode.entries
                    val next = entries[(entries.indexOf(aa.transportMode) + 1) % entries.size]
                    hub.updateConfig { it.copy(androidAuto = it.androidAuto.copy(transportMode = next)) }
                }
            }
        )
        VisionRow(
            title = "分辨率与帧率",
            subtitle = "${aa.maxLongEdgePx}p · ${aa.targetFps} fps",
            trailing = {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    VisionGlassActionButton("${aa.maxLongEdgePx}p") {
                        val next = when (aa.maxLongEdgePx) { 1280 -> 1920; 1920 -> 2560; else -> 1280 }
                        hub.updateConfig { it.copy(androidAuto = it.androidAuto.copy(maxLongEdgePx = next)) }
                    }
                    VisionGlassActionButton("${aa.targetFps}fps") {
                        val next = if (aa.targetFps >= 60) 30 else 60
                        hub.updateConfig { it.copy(androidAuto = it.androidAuto.copy(targetFps = next)) }
                    }
                }
            }
        )
        VisionRow(
            title = "界面密度",
            subtitle = aa.uiDensity.label,
            trailing = {
                VisionGlassActionButton("切换") {
                    val entries = ProtocolUiDensity.entries
                    val next = entries[(entries.indexOf(aa.uiDensity) + 1) % entries.size]
                    hub.updateConfig { it.copy(androidAuto = it.androidAuto.copy(uiDensity = next)) }
                }
            }
        )
        VisionSliderTableRow(
            title = "自定义 DPI",
            value = aa.customDpi.toFloat(),
            valueRange = 0f..360f,
            valueLabel = if (aa.customDpi == 0) "自动" else "${aa.customDpi}",
            onValueChange = { v -> hub.updateConfig { it.copy(androidAuto = it.androidAuto.copy(customDpi = v.toInt())) } }
        )
        VisionRow(
            title = "外观模式",
            subtitle = aa.nightMode.label,
            trailing = {
                VisionGlassActionButton("切换") {
                    val entries = ProtocolNightMode.entries
                    val next = entries[(entries.indexOf(aa.nightMode) + 1) % entries.size]
                    hub.updateConfig { it.copy(androidAuto = it.androidAuto.copy(nightMode = next)) }
                }
            }
        )
        VisionToggleRow(
            title = "媒体音频",
            checked = aa.enableMediaAudio,
            onCheckedChange = { v -> hub.updateConfig { it.copy(androidAuto = it.androidAuto.copy(enableMediaAudio = v)) } }
        )
        VisionToggleRow(
            title = "导航语音",
            checked = aa.enableGuidanceAudio,
            onCheckedChange = { v -> hub.updateConfig { it.copy(androidAuto = it.androidAuto.copy(enableGuidanceAudio = v)) } }
        )
        VisionToggleRow(
            title = "语音麦克风",
            checked = aa.enableVoiceMic,
            onCheckedChange = { v -> hub.updateConfig { it.copy(androidAuto = it.androidAuto.copy(enableVoiceMic = v)) } }
        )
        VisionToggleRow(
            title = "断线自动重连",
            checked = aa.autoReconnect,
            onCheckedChange = { v -> hub.updateConfig { it.copy(androidAuto = it.androidAuto.copy(autoReconnect = v)) } }
        )
    }
}

@Composable
private fun HiCarSpecificSettings(
    hub: ProtocolHubManager,
    hc: HiCarProtocolSettings
) {
    VisionGroup(title = "HiCar 设置") {
        VisionRow(
            title = "连接通道",
            subtitle = hc.transportMode.label,
            trailing = {
                VisionGlassActionButton("切换") {
                    val entries = ProtocolTransportMode.entries
                    val next = entries[(entries.indexOf(hc.transportMode) + 1) % entries.size]
                    hub.updateConfig { it.copy(hiCar = it.hiCar.copy(transportMode = next)) }
                }
            }
        )
        VisionToggleRow(
            title = "BLE 发现广播",
            checked = hc.enableBleBroadcast,
            onCheckedChange = { v -> hub.updateConfig { it.copy(hiCar = it.hiCar.copy(enableBleBroadcast = v)) } }
        )
        VisionRow(
            title = "分辨率与帧率",
            subtitle = "${hc.maxLongEdgePx}p · ${hc.targetFps} fps",
            trailing = {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    VisionGlassActionButton("${hc.maxLongEdgePx}p") {
                        val next = when (hc.maxLongEdgePx) { 1280 -> 1920; 1920 -> 2560; else -> 1280 }
                        hub.updateConfig { it.copy(hiCar = it.hiCar.copy(maxLongEdgePx = next)) }
                    }
                    VisionGlassActionButton("${hc.targetFps}fps") {
                        val next = if (hc.targetFps >= 60) 30 else 60
                        hub.updateConfig { it.copy(hiCar = it.hiCar.copy(targetFps = next)) }
                    }
                }
            }
        )
        VisionRow(
            title = "密度与外观",
            subtitle = "${hc.uiDensity.label} · ${hc.nightMode.label}",
            trailing = {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    VisionGlassActionButton("密度") {
                        val entries = ProtocolUiDensity.entries
                        val next = entries[(entries.indexOf(hc.uiDensity) + 1) % entries.size]
                        hub.updateConfig { it.copy(hiCar = it.hiCar.copy(uiDensity = next)) }
                    }
                    VisionGlassActionButton("外观") {
                        val entries = ProtocolNightMode.entries
                        val next = entries[(entries.indexOf(hc.nightMode) + 1) % entries.size]
                        hub.updateConfig { it.copy(hiCar = it.hiCar.copy(nightMode = next)) }
                    }
                }
            }
        )
        VisionSliderTableRow(
            title = "媒体音量",
            value = hc.mediaVolume,
            valueRange = 0f..1f,
            valueLabel = "${(hc.mediaVolume * 100).toInt()}%",
            onValueChange = { v -> hub.updateConfig { it.copy(hiCar = it.hiCar.copy(mediaVolume = v)) } }
        )
        VisionSliderTableRow(
            title = "导航音量",
            value = hc.navVolume,
            valueRange = 0f..1f,
            valueLabel = "${(hc.navVolume * 100).toInt()}%",
            onValueChange = { v -> hub.updateConfig { it.copy(hiCar = it.hiCar.copy(navVolume = v)) } }
        )
        VisionSliderTableRow(
            title = "通话音量",
            value = hc.callVolume,
            valueRange = 0f..1f,
            valueLabel = "${(hc.callVolume * 100).toInt()}%",
            onValueChange = { v -> hub.updateConfig { it.copy(hiCar = it.hiCar.copy(callVolume = v)) } }
        )
        VisionToggleRow(
            title = "语音麦克风",
            checked = hc.enableVoiceMic,
            onCheckedChange = { v -> hub.updateConfig { it.copy(hiCar = it.hiCar.copy(enableVoiceMic = v)) } }
        )
        VisionToggleRow(
            title = "免码自动重连",
            checked = hc.autoReconnect,
            onCheckedChange = { v -> hub.updateConfig { it.copy(hiCar = it.hiCar.copy(autoReconnect = v)) } }
        )
    }
}

@Composable
private fun CarLinkSpecificSettings(
    hub: ProtocolHubManager,
    cl: CarLinkProtocolSettings
) {
    VisionGroup(title = "CarLink 设置") {
        VisionRow(
            title = "连接通道",
            subtitle = cl.transportMode.label,
            trailing = {
                VisionGlassActionButton("切换") {
                    val entries = ProtocolTransportMode.entries
                    val next = entries[(entries.indexOf(cl.transportMode) + 1) % entries.size]
                    hub.updateConfig { it.copy(carLink = it.carLink.copy(transportMode = next)) }
                }
            }
        )
        VisionRow(
            title = "窗口方向",
            subtitle = cl.orientationPolicy.label,
            trailing = {
                VisionGlassActionButton("切换") {
                    val entries = ProtocolOrientationPolicy.entries
                    val next = entries[(entries.indexOf(cl.orientationPolicy) + 1) % entries.size]
                    hub.updateConfig { it.copy(carLink = it.carLink.copy(orientationPolicy = next)) }
                }
            }
        )
        VisionRow(
            title = "分辨率与密度",
            subtitle = "${cl.maxLongEdgePx}p · ${cl.uiDensity.label}",
            trailing = {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    VisionGlassActionButton("${cl.maxLongEdgePx}p") {
                        val next = when (cl.maxLongEdgePx) { 1280 -> 1920; 1920 -> 2560; else -> 1280 }
                        hub.updateConfig { it.copy(carLink = it.carLink.copy(maxLongEdgePx = next)) }
                    }
                    VisionGlassActionButton("密度") {
                        val entries = ProtocolUiDensity.entries
                        val next = entries[(entries.indexOf(cl.uiDensity) + 1) % entries.size]
                        hub.updateConfig { it.copy(carLink = it.carLink.copy(uiDensity = next)) }
                    }
                }
            }
        )
        VisionSliderTableRow(
            title = "视频码率",
            value = cl.bitrateMbps.toFloat(),
            valueRange = 4f..24f,
            valueLabel = "${cl.bitrateMbps} Mbps",
            onValueChange = { v -> hub.updateConfig { it.copy(carLink = it.carLink.copy(bitrateMbps = v.toInt())) } }
        )
        VisionToggleRow(
            title = "多点触控",
            checked = cl.enableUibcMultiTouch,
            onCheckedChange = { v -> hub.updateConfig { it.copy(carLink = it.carLink.copy(enableUibcMultiTouch = v)) } }
        )
        VisionToggleRow(
            title = "音频焦点",
            checked = cl.enableAudioFocus,
            onCheckedChange = { v -> hub.updateConfig { it.copy(carLink = it.carLink.copy(enableAudioFocus = v)) } }
        )
        VisionToggleRow(
            title = "自动重连",
            checked = cl.autoReconnect,
            onCheckedChange = { v -> hub.updateConfig { it.copy(carLink = it.carLink.copy(autoReconnect = v)) } }
        )
    }
}

@Composable
private fun CarLifeSpecificSettings(
    hub: ProtocolHubManager,
    cf: CarLifeProtocolSettings
) {
    VisionGroup(title = "CarLife 设置") {
        VisionRow(
            title = "连接通道",
            subtitle = cf.transportMode.label,
            trailing = {
                VisionGlassActionButton("切换") {
                    val next = if (cf.transportMode == ProtocolTransportMode.SAME_LAN) {
                        ProtocolTransportMode.USB_WIRED
                    } else ProtocolTransportMode.SAME_LAN
                    hub.updateConfig { it.copy(carLife = it.carLife.copy(transportMode = next)) }
                }
            }
        )
        VisionRow(
            title = "分辨率与帧率",
            subtitle = "${cf.maxLongEdgePx}p · ${cf.targetFps} fps",
            trailing = {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    VisionGlassActionButton("${cf.maxLongEdgePx}p") {
                        val next = when (cf.maxLongEdgePx) { 1280 -> 1920; 1920 -> 2560; else -> 1280 }
                        hub.updateConfig { it.copy(carLife = it.carLife.copy(maxLongEdgePx = next)) }
                    }
                    VisionGlassActionButton("${cf.targetFps}fps") {
                        val next = if (cf.targetFps >= 60) 30 else 60
                        hub.updateConfig { it.copy(carLife = it.carLife.copy(targetFps = next)) }
                    }
                }
            }
        )
        VisionToggleRow(
            title = "强制横屏",
            checked = cf.forceLandscape,
            onCheckedChange = { v -> hub.updateConfig { it.copy(carLife = it.carLife.copy(forceLandscape = v)) } }
        )
        VisionToggleRow(
            title = "导航语音",
            checked = cf.enableTtsAudio,
            onCheckedChange = { v -> hub.updateConfig { it.copy(carLife = it.carLife.copy(enableTtsAudio = v)) } }
        )
        VisionToggleRow(
            title = "导航压低音乐",
            checked = cf.duckMusicOnNav,
            onCheckedChange = { v -> hub.updateConfig { it.copy(carLife = it.carLife.copy(duckMusicOnNav = v)) } }
        )
        VisionToggleRow(
            title = "语音麦克风",
            checked = cf.enableVoiceMic,
            onCheckedChange = { v -> hub.updateConfig { it.copy(carLife = it.carLife.copy(enableVoiceMic = v)) } }
        )
        VisionToggleRow(
            title = "虚拟导航栏",
            checked = cf.showVirtualNavBar,
            onCheckedChange = { v -> hub.updateConfig { it.copy(carLife = it.carLife.copy(showVirtualNavBar = v)) } }
        )
    }
}
