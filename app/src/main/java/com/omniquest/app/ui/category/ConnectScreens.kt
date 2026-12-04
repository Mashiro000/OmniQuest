package com.omniquest.app.ui.category

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Cable
import androidx.compose.material.icons.rounded.Cast
import androidx.compose.material.icons.rounded.Computer
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.Devices
import androidx.compose.material.icons.rounded.Keyboard
import androidx.compose.material.icons.rounded.Lan
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.Mouse
import androidx.compose.material.icons.rounded.Phonelink
import androidx.compose.material.icons.rounded.QrCode2
import androidx.compose.material.icons.rounded.Router
import androidx.compose.material.icons.rounded.ScreenShare
import androidx.compose.material.icons.rounded.Screenshot
import androidx.compose.material.icons.rounded.SettingsRemote
import androidx.compose.material.icons.rounded.Smartphone
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import com.omniquest.core.designsystem.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import com.omniquest.app.OmniQuestViewModel
import com.omniquest.core.designsystem.DangerousConfirmDialog
import com.omniquest.core.designsystem.GlassEmptyState
import com.omniquest.core.designsystem.LocalSpatialTokens
import com.omniquest.core.designsystem.PermissionRequiredCard
import com.omniquest.core.designsystem.SpatialActionButton
import com.omniquest.core.designsystem.SpatialGlassSurface
import com.omniquest.core.designsystem.SpatialMetricTile
import com.omniquest.core.designsystem.SpatialToggleRow
import com.omniquest.core.designsystem.StatusChip
import com.omniquest.core.designsystem.UnsupportedCapabilityBanner
import com.omniquest.core.model.AdbConnectionState
import com.omniquest.core.model.ControllerStatus
import kotlinx.coroutines.launch

/**
 * 互联分类的 8 个页面。
 *
 * 所有这些页面的能力都由工程内真实的 [com.omniquest.core.system.CompanionRemoteServer]
 * 支撑：它在本机起一个 NanoHTTPD 服务，端点包含 /api/pair、/api/telemetry、/api/input、
 * /api/clipboard、/api/launch、/api/stop、/api/screenshot、/api/files、/api/file/download、
 * /api/cast/frame.jpg，并用 `x-omni-token` 做会话鉴权。所以「远程控制 / 跨设备输入 /
 * 跨设备剪贴板 / 无线文件传输」都有真实服务端实现，不是占位。
 *
 * 平台限制（系统剪贴板在后台被限制读取、投屏需 MediaProjection 授权等）用
 * `UnsupportedCapabilityBanner` / `PermissionRequiredCard` 如实说明。
 */

// ---------------------------------------------------------------------------
// 1. 已连接设备
// ---------------------------------------------------------------------------

@Composable
fun ConnectedDevicesScreen(vm: OmniQuestViewModel) {
    val tokens = LocalSpatialTokens.current
    val t by vm.telemetry.collectAsState()
    val adb by vm.adbState.collectAsState()
    val running by vm.remoteServerRunning.collectAsState()
    val remotes by vm.connectedRemoteDevices.collectAsState()
    val scope = rememberCoroutineScope()

    var controllers by remember { mutableStateOf<Pair<ControllerStatus, ControllerStatus>?>(null) }
    var controllerError by remember { mutableStateOf<String?>(null) }

    CategoryList {
        item {
            SectionCard(title = "头显网络", subtitle = "来自 RealTelemetryCollector 的实时采样") {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    SpatialMetricTile(
                        title = "局域网地址",
                        value = t.ipAddress.ifBlank { "未连接" },
                        subtitle = if (t.wifiConnected) "已连 ${t.wifiSsid}" else "Wi-Fi 未连接",
                        modifier = Modifier.weight(1f)
                    )
                    SpatialMetricTile(
                        title = "链路速率",
                        value = if (t.linkSpeedMbps > 0) "${t.linkSpeedMbps} Mbps" else "—",
                        subtitle = "下行 ${formatRate(t.rxBytesPerSec)} · 上行 ${formatRate(t.txBytesPerSec)}",
                        modifier = Modifier.weight(1f)
                    )
                    SpatialMetricTile(
                        title = "互联服务",
                        value = if (running) "运行中" else "未启动",
                        subtitle = if (running) "已配对 ${remotes.size} 台" else "在「无线投屏」里开启",
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }

        item {
            SectionCard(
                title = "手柄与追踪",
                subtitle = "通过 dumpsys 读取的真实控制器状态（需 ADB 已连接）",
                trailing = {
                    SpatialActionButton(
                        text = "刷新",
                        compact = true,
                        enabled = adb == AdbConnectionState.CONNECTED,
                        onClick = {
                            scope.launch {
                                runCatching { vm.container.commandGateway.queryControllers() }
                                    .onSuccess { controllers = it; controllerError = null }
                                    .onFailure { controllerError = it.message ?: "查询失败" }
                            }
                        }
                    )
                }
            ) {
                if (adb != AdbConnectionState.CONNECTED) {
                    PermissionRequiredCard(
                        title = "需要本地 ADB 授权",
                        description = "手柄电量、型号、固件与追踪状态需要通过 dumpsys 读取，请先连接本地无线 ADB。",
                        isAdbRequirement = true,
                        onGrantClick = { vm.connectAdb() }
                    )
                }
                val pair = controllers
                if (pair == null) {
                    InfoRow("左/右手柄", if (adb == AdbConnectionState.CONNECTED) "尚未读取" else "等待 ADB 连接")
                    if (controllerError != null) InfoRow("错误", controllerError!!, valueColor = tokens.textSecondary)
                } else {
                    ControllerRow(pair.first, t.leftController)
                    ControllerRow(pair.second, t.rightController)
                }
                val live = t.leftController.connected || t.rightController.connected
                InfoRow("遥测通道手柄", if (live) "在线" else "未上报")
            }
        }

        item {
            SectionCard(title = "ADB 通道", subtitle = "本地回环 ADB，用于画质优化与系统参数读写") {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("当前状态", style = MaterialTheme.typography.bodyMedium, color = tokens.textSecondary)
                    Spacer(Modifier.width(12.dp))
                    StatusChip(
                        label = adb.name,
                        color = if (adb == AdbConnectionState.CONNECTED) tokens.accentGreen else tokens.textSecondary
                    )
                }
                val settings by vm.settings.collectAsState()
                InfoRow("目标地址", "${settings.adbHost}:${settings.adbPort}")
                InfoRow("自动连接", if (settings.autoConnectAdb) "已启用" else "已关闭")
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    SpatialActionButton(
                        text = if (adb == AdbConnectionState.CONNECTED) "断开" else "连接",
                        compact = true,
                        onClick = {
                            if (adb == AdbConnectionState.CONNECTED) vm.disconnectAdb() else vm.connectAdb()
                        }
                    )
                    SpatialActionButton(
                        text = "刷新权限与能力",
                        compact = true,
                        onClick = { vm.refreshPermissionsAndCapabilities() }
                    )
                }
            }
        }

        item {
            SectionCard(
                title = "已配对远程设备",
                subtitle = "浏览器 / 手机 / 电脑通过 PIN 配对后出现在这里"
            ) {
                if (remotes.isEmpty()) {
                    GlassEmptyState(
                        title = "暂无已配对设备",
                        subtitle = if (running) {
                            "互联服务已开启，在浏览器打开 https://${t.ipAddress.ifBlank { "头显IP" }}:${vm.container.companionServer.port} 输入 PIN 即可配对。"
                        } else {
                            "先到「无线投屏」开启互联服务，再用其他设备访问本机地址并输入 PIN 配对。"
                        },
                        icon = Icons.Rounded.Devices
                    )
                } else {
                    remotes.forEach { d ->
                        IconValueRow(
                            icon = Icons.Rounded.Computer,
                            title = d.deviceName,
                            subtitle = "${d.ipAddress} · 最近活动 ${formatAgo(d.lastActiveMs)}",
                            trailing = {
                                SpatialActionButton(
                                    text = "撤销",
                                    compact = true,
                                    onClick = { vm.revokeRemoteDevice(d.token) }
                                )
                            }
                        )
                    }
                    Spacer(Modifier.height(6.dp))
                    InfoRow("会话总数", "${remotes.size} 台")
                }
            }
        }
    }
}

@Composable
private fun ControllerRow(live: ControllerStatus, fallback: ControllerStatus) {
    val tokens = LocalSpatialTokens.current
    val c = if (live.model.isNotBlank() || live.connected) live else fallback
    IconValueRow(
        icon = Icons.Rounded.SettingsRemote,
        title = if (c.hand == "Left") "左手柄" else "右手柄",
        subtitle = buildString {
            append(if (c.connected) "已连接" else "未连接")
            if (c.model.isNotBlank()) append(" · ").append(c.model)
            if (c.firmware.isNotBlank()) append(" · 固件 ").append(c.firmware)
            append(" · 追踪 ").append(c.trackingStatus)
        },
        trailing = {
            Text(
                text = c.batteryPercent?.let { "$it%" } ?: "—",
                style = MaterialTheme.typography.bodyMedium,
                color = tokens.textPrimary
            )
        }
    )
}

// ---------------------------------------------------------------------------
// 2. 无线投屏
// ---------------------------------------------------------------------------

@Composable
fun CastScreen(vm: OmniQuestViewModel, onRequestCast: () -> Unit, onStopCast: () -> Unit) {
    val tokens = LocalSpatialTokens.current
    val t by vm.telemetry.collectAsState()
    val casting by vm.isCasting.collectAsState()
    val running by vm.remoteServerRunning.collectAsState()
    val settings by vm.settings.collectAsState()

    val base = "https://${t.ipAddress.ifBlank { "127.0.0.1" }}:${settings.remoteServerPort}"

    CategoryList {
        item {
            SectionCard(
                title = "无线投屏",
                subtitle = "主窗口通过 MediaProjection 抓帧，互联服务把 JPEG 帧推给浏览器"
            ) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    SpatialMetricTile(
                        title = "抓帧状态",
                        value = if (casting) "进行中" else "未开始",
                        subtitle = if (casting) "960 × 540 · JPEG" else "需要系统授权",
                        modifier = Modifier.weight(1f)
                    )
                    SpatialMetricTile(
                        title = "互联服务",
                        value = if (running) "运行中" else "已停止",
                        subtitle = "端口 ${settings.remoteServerPort}",
                        modifier = Modifier.weight(1f)
                    )
                    SpatialMetricTile(
                        title = "观看端",
                        value = if (running) "可访问" else "不可访问",
                        subtitle = t.ipAddress.ifBlank { "无局域网地址" },
                        modifier = Modifier.weight(1f)
                    )
                }
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    SpatialActionButton(
                        text = if (casting) "停止投屏" else "开始投屏",
                        icon = if (casting) Icons.Rounded.Stop else Icons.Rounded.Cast,
                        accent = if (casting) tokens.accentRed else null,
                        onClick = { if (casting) onStopCast() else onRequestCast() }
                    )
                    SpatialActionButton(
                        text = if (running) "停止互联服务" else "启动互联服务",
                        icon = Icons.Rounded.Router,
                        onClick = { vm.toggleCompanionServer() }
                    )
                }
            }
        }

        item {
            SectionCard(title = "浏览器观看", subtitle = "任意同局域网设备的浏览器都能看，不需要装客户端") {
                CopyableLine(label = "控制台首页", value = base)
                CopyableLine(label = "投屏画面帧", value = "$base/api/cast/frame.jpg")
                Spacer(Modifier.height(6.dp))
                Text(
                    text = "打开控制台首页，输入头显端 6 位配对 PIN 后点「观看无线投屏」，页面会以约 4 fps 轮询拍到的 JPEG 帧。帧率受抓帧与网络带宽限制，属于真实链路能力。",
                    style = MaterialTheme.typography.bodySmall,
                    color = tokens.textTertiary
                )
                Spacer(Modifier.height(10.dp))
                InfoRow("配对 PIN", settings.remotePinCode.ifBlank { "未设置" })
                if (running) {
                    InfoRow("TLS 证书 SHA-256", vm.container.companionServer.certificateFingerprint)
                }
                InfoRow("凭证头", "x-omni-token（配对后由服务端下发）")
            }
        }

        item {
            SectionCard(title = "观看端地址二维码", subtitle = "用手机扫码直达控制台首页") {
                val bmp = remember(base) { runCatching { qrBitmap(base, 512) }.getOrNull() }
                if (bmp == null) {
                    GlassEmptyState(
                        title = "暂时无法生成二维码",
                        subtitle = "请确认头显已连上 Wi-Fi 并拿到局域网地址。",
                        icon = Icons.Rounded.QrCode2
                    )
                } else {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Image(
                            bitmap = bmp.asImageBitmap(),
                            contentDescription = "控制台首页二维码",
                            modifier = Modifier
                                .size(180.dp)
                                .padding(end = 16.dp)
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(base, style = MaterialTheme.typography.bodyMedium, color = tokens.textPrimary)
                            Spacer(Modifier.height(6.dp))
                            Text(
                                "扫码 → 输入 PIN → 配对成功后可远程输入文字、同步剪贴板、截图、查看实时状态与投屏。",
                                style = MaterialTheme.typography.bodySmall,
                                color = tokens.textTertiary
                            )
                        }
                    }
                }
            }
        }

        item {
            UnsupportedCapabilityBanner(
                title = "系统级录屏启停不由应用直接控制",
                reason = "Horizon OS 的录屏开关由系统面板持有，第三方应用无法直接启停系统录屏。本页的「投屏」走 MediaProjection 抓帧 + HTTP 推流，是应用自身画面，属于真实可用路径。"
            )
        }
    }
}

// ---------------------------------------------------------------------------
// 3. 远程控制
// ---------------------------------------------------------------------------

@Composable
fun RemoteControlScreen(vm: OmniQuestViewModel) {
    val tokens = LocalSpatialTokens.current
    val t by vm.telemetry.collectAsState()
    val running by vm.remoteServerRunning.collectAsState()
    val remotes by vm.connectedRemoteDevices.collectAsState()
    val adb by vm.adbState.collectAsState()
    val settings by vm.settings.collectAsState()

    CategoryList {
        item {
            SectionCard(
                title = "远程控制台",
                subtitle = "控制台网页内置实时指标、远程输入、剪贴板同步、截图与投屏"
            ) {
                SpatialToggleRow(
                    title = "启用互联服务",
                    subtitle = "在端口 ${settings.remoteServerPort} 上提供 PIN 鉴权的 HTTP 控制台",
                    checked = running,
                    onCheckedChange = { vm.toggleCompanionServer() }
                )
                InfoRow("控制台地址", "https://${t.ipAddress.ifBlank { "本机IP" }}:${settings.remoteServerPort}")
                InfoRow("已配对会话", "${remotes.size} 台")
                InfoRow("远程输入能力", if (adb == AdbConnectionState.CONNECTED) "可用（input text）" else "需先连 ADB")
            }
        }

        item {
            SectionCard(title = "可用远程指令", subtitle = "全部由 CompanionRemoteServer 的真实端点实现") {
                EndpointRow("POST /api/input", "把文字注入当前焦点输入框（走 ADB input text）", Icons.Rounded.Keyboard)
                EndpointRow("POST /api/clipboard", "把文字写入头显系统剪贴板", Icons.Rounded.ContentPaste)
                EndpointRow("GET /api/clipboard", "读取头显当前剪贴板内容", Icons.Rounded.ContentCopy)
                EndpointRow("POST /api/launch", "按包名启动应用", Icons.Rounded.Link)
                EndpointRow("POST /api/stop", "按包名强制停止应用（ADB am force-stop）", Icons.Rounded.Stop)
                EndpointRow("POST /api/screenshot", "触发一次真实截图并落盘", Icons.Rounded.Screenshot)
                EndpointRow("GET /api/telemetry", "返回完整 DeviceTelemetry JSON", Icons.Rounded.Devices)
                EndpointRow("GET /api/files", "列出指定目录", Icons.Rounded.Lan)
                EndpointRow("GET /api/file/download", "下载单个文件", Icons.Rounded.Phonelink)
                EndpointRow("GET /api/cast/frame.jpg", "取当前投屏 JPEG 帧", Icons.Rounded.ScreenShare)
            }
        }

        item {
            SectionCard(title = "会话管理", subtitle = "撤销后该浏览器/设备需要重新输入 PIN 配对") {
                if (remotes.isEmpty()) {
                    GlassEmptyState(
                        title = "还没有远程会话",
                        subtitle = "在浏览器打开控制台并输入 PIN 后，会话会出现在这里。",
                        icon = Icons.Rounded.Computer
                    )
                } else {
                    remotes.forEach { d ->
                        IconValueRow(
                            icon = Icons.Rounded.Computer,
                            title = d.deviceName,
                            subtitle = "${d.ipAddress} · 连接于 ${formatAgo(d.connectedAtMs)}",
                            trailing = {
                                SpatialActionButton(
                                    text = "撤销",
                                    compact = true,
                                    onClick = { vm.revokeRemoteDevice(d.token) }
                                )
                            }
                        )
                    }
                    Spacer(Modifier.height(8.dp))
                    var confirmAll by remember { mutableStateOf(false) }
                    SpatialActionButton(
                        text = "撤销全部会话",
                        compact = true,
                        accent = tokens.accentRed,
                        onClick = { confirmAll = true }
                    )
                    if (confirmAll) {
                        DangerousConfirmDialog(
                            title = "撤销全部远程会话？",
                            message = "所有已配对设备都会立即失去访问权限，需要重新输入 PIN 才能再次连接。",
                            confirmLabel = "全部撤销",
                            onConfirm = {
                                vm.container.companionServer.revokeAll()
                                vm.showNotice("已撤销全部远程会话")
                                confirmAll = false
                            },
                            onDismiss = { confirmAll = false }
                        )
                    }
                }
            }
        }

        item {
            SectionCard(title = "当前前台应用") {
                InfoRow("应用名", t.foregroundAppLabel.ifBlank { "未知" })
                InfoRow("包名", t.foregroundPackage.ifBlank { "未知" })
                InfoRow("可用操作", "通过 /api/launch 与 /api/stop 远程切换")
            }
        }
    }
}

@Composable
private fun EndpointRow(path: String, description: String, icon: androidx.compose.ui.graphics.vector.ImageVector) {
    IconValueRow(icon = icon, title = path, subtitle = description)
}

// ---------------------------------------------------------------------------
// 4. 设备配对
// ---------------------------------------------------------------------------

@Composable
fun PairingScreen(vm: OmniQuestViewModel) {
    val tokens = LocalSpatialTokens.current
    val t by vm.telemetry.collectAsState()
    val running by vm.remoteServerRunning.collectAsState()
    val settings by vm.settings.collectAsState()
    val remotes by vm.connectedRemoteDevices.collectAsState()

    val base = "https://${t.ipAddress.ifBlank { "127.0.0.1" }}:${settings.remoteServerPort}"
    val pairUrl = "$base/"

    CategoryList {
        item {
            SectionCard(
                title = "配对方式",
                subtitle = "头显和待配对设备连同一个局域网，浏览器输入 PIN 即可"
            ) {
                StepRow(1, "在头显开启互联服务", if (running) "已开启" else "未开启，点下面按钮")
                StepRow(2, "另一台设备打开 $base", "首次连接请核对设备的自签名证书")
                if (running) {
                    InfoRow("TLS 证书 SHA-256", vm.container.companionServer.certificateFingerprint)
                }
                StepRow(3, "输入 6 位 PIN 并命名本机", "请使用头显设置的 PIN")
                StepRow(4, "配对成功后自动下发 x-omni-token", "此后无需重复输入 PIN")
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    SpatialActionButton(
                        text = if (running) "关闭互联服务" else "开启互联服务",
                        icon = Icons.Rounded.Router,
                        onClick = { vm.toggleCompanionServer() }
                    )
                    SpatialActionButton(
                        text = "撤销全部已配对",
                        compact = true,
                        accent = tokens.accentRed,
                        enabled = remotes.isNotEmpty(),
                        onClick = {
                            vm.container.companionServer.revokeAll()
                            vm.showNotice("已撤销全部配对")
                        }
                    )
                }
            }
        }

        item {
            SectionCard(title = "配对二维码", subtitle = "带 PIN 的直达链接，扫码即可进入配对页") {
                val bmp = remember(pairUrl, settings.remotePinCode) {
                    runCatching { qrBitmap(pairUrl, 512) }.getOrNull()
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (bmp != null) {
                        Image(
                            bitmap = bmp.asImageBitmap(),
                            contentDescription = "配对二维码",
                            modifier = Modifier
                                .size(180.dp)
                                .padding(end = 16.dp)
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Rounded.QrCode2,
                            contentDescription = null,
                            tint = tokens.textTertiary,
                            modifier = Modifier.size(96.dp)
                        )
                        Spacer(Modifier.width(16.dp))
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        CopyableLine(label = "配对链接", value = pairUrl)
                        Spacer(Modifier.height(6.dp))
                        Text(
                            "二维码只包含控制台地址。核对头显显示的证书指纹后，再输入配对 PIN。",
                            style = MaterialTheme.typography.bodySmall,
                            color = tokens.textTertiary
                        )
                    }
                }
            }
        }

        item {
            SectionCard(title = "PIN 码", subtitle = "建议改成只有你知道的 6 位数字") {
                var draft by remember(settings.remotePinCode) { mutableStateOf(settings.remotePinCode) }
                OutlinedTextField(
                    value = draft,
                    onValueChange = { v -> draft = v.filter(Char::isDigit).take(8) },
                    label = { Text("配对 PIN") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    SpatialActionButton(
                        text = "保存 PIN",
                        compact = true,
                        enabled = draft.length == 6 && draft != settings.remotePinCode,
                        onClick = {
                            vm.updateSettings { it.copy(remotePinCode = draft) }
                            vm.showNotice("配对 PIN 已更新")
                        }
                    )
                    SpatialActionButton(
                        text = "随机生成",
                        compact = true,
                        onClick = {
                            val generated = (100000 + java.security.SecureRandom().nextInt(900000)).toString()
                            draft = generated
                            vm.updateSettings { it.copy(remotePinCode = generated) }
                            vm.showNotice("已生成新 PIN")
                        }
                    )
                }
                Spacer(Modifier.height(6.dp))
                Text(
                    "PIN 变更在重启互联服务后生效，重启时所有已有会话失效。",
                    style = MaterialTheme.typography.bodySmall,
                    color = tokens.textTertiary
                )
            }
        }

        item {
            SectionCard(title = "已配对设备", subtitle = "共 ${remotes.size} 台") {
                if (remotes.isEmpty()) {
                    GlassEmptyState(
                        title = "尚未配对任何设备",
                        subtitle = "把上面的二维码给手机或电脑扫一下即可开始。",
                        icon = Icons.Rounded.QrCode2
                    )
                } else {
                    remotes.forEach { d ->
                        IconValueRow(
                            icon = Icons.Rounded.Smartphone,
                            title = d.deviceName,
                            subtitle = "${d.ipAddress} · ${formatAgo(d.connectedAtMs)}",
                            trailing = {
                                SpatialActionButton(
                                    text = "撤销",
                                    compact = true,
                                    onClick = { vm.revokeRemoteDevice(d.token) }
                                )
                            }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun StepRow(index: Int, title: String, detail: String) {
    val tokens = LocalSpatialTokens.current
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = "$index",
            style = MaterialTheme.typography.titleSmall,
            color = tokens.textPrimary,
            modifier = Modifier.width(24.dp)
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyMedium, color = tokens.textPrimary)
            Text(detail, style = MaterialTheme.typography.bodySmall, color = tokens.textTertiary)
        }
    }
}

// ---------------------------------------------------------------------------
// 5. 无线文件传输
// ---------------------------------------------------------------------------

@Composable
fun TransferScreen(vm: OmniQuestViewModel) {
    val tokens = LocalSpatialTokens.current
    val t by vm.telemetry.collectAsState()
    val running by vm.remoteServerRunning.collectAsState()
    val settings by vm.settings.collectAsState()
    val downloads by vm.downloadTasks.collectAsState()

    val base = "https://${t.ipAddress.ifBlank { "127.0.0.1" }}:${settings.remoteServerPort}"
    val sdcard = "/sdcard"

    CategoryList {
        item {
            SectionCard(
                title = "无线文件传输",
                subtitle = "浏览器直接浏览与下载头显文件，无需数据线"
            ) {
                SpatialToggleRow(
                    title = "启用互联服务",
                    subtitle = "文件接口需要会话 token，未配对不可访问",
                    checked = running,
                    onCheckedChange = { vm.toggleCompanionServer() }
                )
                CopyableLine(label = "列目录", value = "$base/api/files?path=$sdcard")
                CopyableLine(label = "下载文件", value = "$base/api/file/download?path=/sdcard/Download/example.apk")
                Spacer(Modifier.height(6.dp))
                Text(
                    "两个接口都需要请求头 x-omni-token，token 由 /api/pair 配对成功后下发。单次列目录最多返回 200 项，避免大目录把页面拖死。",
                    style = MaterialTheme.typography.bodySmall,
                    color = tokens.textTertiary
                )
            }
        }

        item {
            SectionCard(title = "常用目录", subtitle = "点一下复制完整地址") {
                CopyableLine(label = "内部存储", value = "$base/api/files?path=/sdcard")
                CopyableLine(label = "下载目录", value = "$base/api/files?path=/sdcard/Download")
                CopyableLine(label = "截图目录", value = "$base/api/files?path=/sdcard/Oculus/Screenshots")
                CopyableLine(label = "应用 OBB", value = "$base/api/files?path=/sdcard/Android/obb")
            }
        }

        item {
            SectionCard(title = "本机下载队列", subtitle = "从 URL 拉文件到本机，与远端传输互补") {
                if (downloads.isEmpty()) {
                    GlassEmptyState(
                        title = "下载队列为空",
                        subtitle = "在「应用 → 下载管理」里填直链即可入队。",
                        icon = Icons.Rounded.Phonelink
                    )
                } else {
                    val active = downloads.count { it.status.name == "RUNNING" || it.status.name == "QUEUED" }
                    InfoRow("任务总数", "${downloads.size}")
                    InfoRow("进行中", "$active")
                    InfoRow("最近任务", downloads.lastOrNull()?.title ?: "—")
                }
            }
        }

        item {
            UnsupportedCapabilityBanner(
                title = "ADB push / pull 需要宿主端 adb 可执行文件",
                reason = "应用内的 ADB 客户端走的是 socket 协议（可执行 shell 命令），但不携带宿主机的 adb 可执行文件，因此无法在头显上直接做二进制 push/pull。文件双向传输本页用 HTTP 接口实现，是真实可用替代方案。"
            )
        }
    }
}

// ---------------------------------------------------------------------------
// 6. 跨设备剪贴板
// ---------------------------------------------------------------------------

@Composable
fun ClipboardScreen(vm: OmniQuestViewModel) {
    val tokens = LocalSpatialTokens.current
    val context = LocalContext.current
    val running by vm.remoteServerRunning.collectAsState()
    val t by vm.telemetry.collectAsState()
    val settings by vm.settings.collectAsState()

    var localText by remember { mutableStateOf("") }
    var history by remember { mutableStateOf(listOf<String>()) }
    var draft by remember { mutableStateOf("") }

    fun readClipboard() {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val text = cm.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.text?.toString().orEmpty()
        localText = text
        if (text.isNotBlank() && history.firstOrNull() != text) {
            history = (listOf(text) + history).take(20)
        }
    }

    CategoryList {
        item {
            SectionCard(
                title = "头显剪贴板",
                subtitle = "Android 10 起后台应用读剪贴板受限，此页在前台读取"
            ) {
                SpatialActionButton(
                    text = "读取当前剪贴板",
                    compact = true,
                    icon = Icons.Rounded.ContentCopy,
                    onClick = { readClipboard() }
                )
                Spacer(Modifier.height(10.dp))
                if (localText.isBlank()) {
                    Text(
                        "还没有读取。点上面的按钮把当前系统剪贴板拉过来。",
                        style = MaterialTheme.typography.bodySmall,
                        color = tokens.textTertiary
                    )
                } else {
                    SpatialGlassSurface(modifier = Modifier.fillMaxWidth()) {
                        Text(
                            text = localText,
                            style = MaterialTheme.typography.bodyMedium,
                            color = tokens.textPrimary,
                            maxLines = 8,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }

        item {
            SectionCard(title = "写入剪贴板", subtitle = "写进去之后，其他应用粘贴即可拿到") {
                OutlinedTextField(
                    value = draft,
                    onValueChange = { draft = it },
                    label = { Text("要写入剪贴板的文字") },
                    minLines = 3,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    SpatialActionButton(
                        text = "写入头显剪贴板",
                        compact = true,
                        enabled = draft.isNotBlank(),
                        onClick = {
                            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                            cm.setPrimaryClip(ClipData.newPlainText("OmniQuest", draft))
                            localText = draft
                            history = (listOf(draft) + history).take(20)
                            vm.showNotice("已写入头显剪贴板")
                        }
                    )
                    SpatialActionButton(
                        text = "清空输入",
                        compact = true,
                        enabled = draft.isNotBlank(),
                        onClick = { draft = "" }
                    )
                }
            }
        }

        item {
            SectionCard(title = "跨设备同步", subtitle = "手机/电脑把文字推到 /api/clipboard 即可直接写进头显剪贴板") {
                SpatialToggleRow(
                    title = "互联服务",
                    subtitle = if (running) "已开启，端口 ${settings.remoteServerPort}" else "未开启，跨设备同步不可用",
                    checked = running,
                    onCheckedChange = { vm.toggleCompanionServer() }
                )
                CopyableLine(
                    label = "写入端点",
                    value = "POST https://${t.ipAddress.ifBlank { "本机IP" }}:${settings.remoteServerPort}/api/clipboard?text=..."
                )
                CopyableLine(
                    label = "读取端点",
                    value = "GET https://${t.ipAddress.ifBlank { "本机IP" }}:${settings.remoteServerPort}/api/clipboard"
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    "两个端点都要求 x-omni-token 头。控制台网页里已经内置了「同步到头显剪贴板」按钮，平时用网页更方便。",
                    style = MaterialTheme.typography.bodySmall,
                    color = tokens.textTertiary
                )
            }
        }

        item {
            SectionCard(title = "本次浏览历史", subtitle = "只保存在当前页面内存，退出即清空") {
                if (history.isEmpty()) {
                    GlassEmptyState(
                        title = "暂无记录",
                        subtitle = "读取或写入剪贴板后，这里会保存最近 20 条。",
                        icon = Icons.Rounded.ContentPaste
                    )
                } else {
                    history.forEach { item ->
                        IconValueRow(
                            icon = Icons.Rounded.ContentPaste,
                            title = item.take(120),
                            subtitle = "${item.length} 字符",
                            trailing = {
                                SpatialActionButton(
                                    text = "填入",
                                    compact = true,
                                    onClick = { draft = item }
                                )
                            }
                        )
                    }
                }
            }
        }
    }
}

// ---------------------------------------------------------------------------
// 7. 跨设备输入
// ---------------------------------------------------------------------------

@Composable
fun InputScreen(vm: OmniQuestViewModel) {
    val tokens = LocalSpatialTokens.current
    val t by vm.telemetry.collectAsState()
    val adb by vm.adbState.collectAsState()
    val running by vm.remoteServerRunning.collectAsState()
    val settings by vm.settings.collectAsState()
    val scope = rememberCoroutineScope()

    var draft by remember { mutableStateOf("") }
    var lastResult by remember { mutableStateOf<String?>(null) }
    var sending by remember { mutableStateOf(false) }

    CategoryList {
        item {
            SectionCard(
                title = "向头显注入文字",
                subtitle = "通过 ADB input text 打到当前焦点输入框"
            ) {
                if (adb != AdbConnectionState.CONNECTED) {
                    PermissionRequiredCard(
                        title = "需要本地 ADB 授权",
                        description = "input text 依赖 ADB shell，请先连接本地无线 ADB。",
                        isAdbRequirement = true,
                        onGrantClick = { vm.connectAdb() }
                    )
                }
                OutlinedTextField(
                    value = draft,
                    onValueChange = { draft = it },
                    label = { Text("要发送到 Quest 的文字") },
                    minLines = 3,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    SpatialActionButton(
                        text = if (sending) "发送中…" else "发送到焦点输入框",
                        icon = Icons.Rounded.Keyboard,
                        enabled = adb == AdbConnectionState.CONNECTED && draft.isNotBlank() && !sending,
                        onClick = {
                            sending = true
                            scope.launch {
                                val res = runCatching { vm.container.commandGateway.inputText(draft) }
                                lastResult = res.fold(
                                    onSuccess = { r -> r.getOrElse { it.message ?: "执行失败" } },
                                    onFailure = { it.message ?: "执行异常" }
                                )
                                sending = false
                                if (res.isSuccess && res.getOrNull()?.isSuccess == true) {
                                    vm.showNotice("已发送 ${draft.length} 个字符")
                                }
                            }
                        }
                    )
                    SpatialActionButton(
                        text = "清空",
                        compact = true,
                        enabled = draft.isNotBlank(),
                        onClick = { draft = "" }
                    )
                }
                if (lastResult != null) {
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = lastResult!!.ifBlank { "（无输出）" },
                        style = MaterialTheme.typography.bodySmall,
                        color = tokens.textTertiary
                    )
                }
            }
        }

        item {
            SectionCard(title = "远程键盘", subtitle = "其他设备把文字 POST 到 /api/input，同样落到焦点输入框") {
                SpatialToggleRow(
                    title = "互联服务",
                    subtitle = if (running) "已开启，端口 ${settings.remoteServerPort}" else "未开启，远程键盘不可用",
                    checked = running,
                    onCheckedChange = { vm.toggleCompanionServer() }
                )
                CopyableLine(
                    label = "输入端点",
                    value = "POST https://${t.ipAddress.ifBlank { "本机IP" }}:${settings.remoteServerPort}/api/input?text=..."
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    "使用顺序：先在头显里点一下目标输入框让它拿到焦点，再从手机/电脑发送文字。焦点不在输入框时，input text 不会落到你想去的地方。",
                    style = MaterialTheme.typography.bodySmall,
                    color = tokens.textTertiary
                )
            }
        }

        item {
            SectionCard(title = "当前前台", subtitle = "确认文字会注入到哪个应用") {
                InfoRow("应用", t.foregroundAppLabel.ifBlank { "未知" })
                InfoRow("包名", t.foregroundPackage.ifBlank { "未知" })
                InfoRow("ADB", adb.name)
            }
        }

        item {
            UnsupportedCapabilityBanner(
                title = "系统输入法本身无法被替换",
                reason = "Horizon OS 的键盘由系统面板提供，第三方应用不能替换系统输入法，也无法在其他应用之上常驻虚拟键盘。本页走 ADB input text 与 HTTP 远程输入两条真实路径。"
            )
        }
    }
}

// ---------------------------------------------------------------------------
// 8. 手机与电脑互联
// ---------------------------------------------------------------------------

@Composable
fun DesktopLinkScreen(vm: OmniQuestViewModel) {
    val tokens = LocalSpatialTokens.current
    val t by vm.telemetry.collectAsState()
    val running by vm.remoteServerRunning.collectAsState()
    val remotes by vm.connectedRemoteDevices.collectAsState()
    val settings by vm.settings.collectAsState()
    val info = vm.staticInfo

    val base = "https://${t.ipAddress.ifBlank { "127.0.0.1" }}:${settings.remoteServerPort}"

    CategoryList {
        item {
            SectionCard(
                title = "跨设备互联总览",
                subtitle = "同一个 HTTP 控制台，手机和电脑浏览器都能用"
            ) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    SpatialMetricTile(
                        title = "头显",
                        value = info.questModel.displayName,
                        subtitle = "Android ${info.androidVersion} · API ${info.sdkInt}",
                        modifier = Modifier.weight(1f)
                    )
                    SpatialMetricTile(
                        title = "服务",
                        value = if (running) "在线" else "离线",
                        subtitle = "端口 ${settings.remoteServerPort}",
                        modifier = Modifier.weight(1f)
                    )
                    SpatialMetricTile(
                        title = "会话",
                        value = "${remotes.size}",
                        subtitle = "已配对设备",
                        modifier = Modifier.weight(1f)
                    )
                }
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    SpatialActionButton(
                        text = if (running) "停止服务" else "启动服务",
                        icon = Icons.Rounded.Router,
                        onClick = { vm.toggleCompanionServer() }
                    )
                    SpatialActionButton(
                        text = "刷新状态",
                        compact = true,
                        onClick = { vm.refreshPermissionsAndCapabilities() }
                    )
                }
            }
        }

        item {
            SectionCard(title = "链接与二维码", subtitle = "扫码或复制链接，无需安装任何客户端") {
                CopyableLine(label = "控制台", value = base)
                Spacer(Modifier.height(10.dp))
                val bmp = remember(base) { runCatching { qrBitmap(base, 512) }.getOrNull() }
                if (bmp != null) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Image(
                            bitmap = bmp.asImageBitmap(),
                            contentDescription = "互联控制台二维码",
                            modifier = Modifier
                                .size(170.dp)
                                .padding(end = 16.dp)
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text("手机 / 电脑", style = MaterialTheme.typography.bodyMedium, color = tokens.textPrimary)
                            Text(
                                "同一局域网内打开上面的地址，输入 PIN ${settings.remotePinCode.ifBlank { "—" }} 完成配对。",
                                style = MaterialTheme.typography.bodySmall,
                                color = tokens.textTertiary
                            )
                        }
                    }
                }
            }
        }

        item {
            SectionCard(title = "配对后能做什么", subtitle = "网页端功能全部对接真实端点") {
                IconValueRow(Icons.Rounded.Wifi, "实时状态", "电量 / CPU / 温度 / 刷新率 / 前台应用，2.5 秒轮询 /api/telemetry")
                IconValueRow(Icons.Rounded.Keyboard, "远程输入", "把文字打到头显焦点输入框（/api/input）")
                IconValueRow(Icons.Rounded.ContentPaste, "剪贴板同步", "读写头显剪贴板（/api/clipboard 双向）")
                IconValueRow(Icons.Rounded.Screenshot, "远程截图", "触发真实截图落盘（/api/screenshot）")
                IconValueRow(Icons.Rounded.ScreenShare, "观看投屏", "轮询 /api/cast/frame.jpg 显示当前画面")
                IconValueRow(Icons.Rounded.Lan, "文件浏览", "列目录与下载单个文件（/api/files、/api/file/download）")
                IconValueRow(Icons.Rounded.Link, "启停应用", "远程启动与强制停止任意已装应用（/api/launch、/api/stop）")
            }
        }

        item {
            SectionCard(title = "网络前提", subtitle = "服务只监听局域网，不做公网穿透") {
                InfoRow("局域网地址", t.ipAddress.ifBlank { "未连接" })
                InfoRow("Wi-Fi", if (t.wifiConnected) t.wifiSsid else "未连接")
                InfoRow("监听端口", "${settings.remoteServerPort}")
                InfoRow("最大并发会话", "由 PIN 配对产生的会话数决定，无硬上限")
                Spacer(Modifier.height(8.dp))
                Text(
                    "如果手机/电脑打不开，先确认和头显在同一 Wi-Fi、路由器没有开 AP 隔离；在头显里可以用「系统 → ADB 终端」跑 ping 验证连通性。",
                    style = MaterialTheme.typography.bodySmall,
                    color = tokens.textTertiary
                )
            }
        }

        item {
            UnsupportedCapabilityBanner(
                title = "公网远程访问需要额外基建",
                reason = "本服务是纯局域网 HTTP，没有内网穿透、TLS 与账号体系，因此不宣称支持跨公网远程控制。若确需公网访问，应自行搭反向代理并加 TLS，同时把 PIN 换成更长的密钥。"
            )
        }
    }
}

// ---------------------------------------------------------------------------
// 共用小部件
// ---------------------------------------------------------------------------

@Composable
private fun CopyableLine(label: String, value: String) {
    val tokens = LocalSpatialTokens.current
    val context = LocalContext.current
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.bodySmall, color = tokens.textTertiary)
            Text(
                value,
                style = MaterialTheme.typography.bodyMedium,
                color = tokens.textPrimary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
        Spacer(Modifier.width(10.dp))
        SpatialActionButton(
            text = "复制",
            compact = true,
            onClick = {
                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("OmniQuest", value))
            }
        )
    }
}

/** 用 zxing 生成二维码位图（离线生成，不依赖网络）。 */
internal fun qrBitmap(content: String, sizePx: Int): Bitmap {
    val matrix = QRCodeWriter().encode(content, BarcodeFormat.QR_CODE, sizePx, sizePx)
    val pixels = IntArray(sizePx * sizePx)
    for (y in 0 until sizePx) {
        val offset = y * sizePx
        for (x in 0 until sizePx) {
            pixels[offset + x] = if (matrix.get(x, y)) 0xFF000000.toInt() else 0xFFFFFFFF.toInt()
        }
    }
    return Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888).apply {
        setPixels(pixels, 0, sizePx, 0, 0, sizePx, sizePx)
    }
}

private fun formatRate(bytesPerSec: Long): String = when {
    bytesPerSec >= 1024L * 1024 -> "%.1f MB/s".format(bytesPerSec / 1024f / 1024f)
    bytesPerSec >= 1024L -> "%.0f KB/s".format(bytesPerSec / 1024f)
    else -> "$bytesPerSec B/s"
}

private fun formatAgo(epochMs: Long): String {
    if (epochMs <= 0L) return "—"
    val delta = (System.currentTimeMillis() - epochMs).coerceAtLeast(0L)
    val sec = delta / 1000
    return when {
        sec < 60 -> "${sec} 秒前"
        sec < 3600 -> "${sec / 60} 分钟前"
        sec < 86400 -> "${sec / 3600} 小时前"
        else -> "${sec / 86400} 天前"
    }
}
