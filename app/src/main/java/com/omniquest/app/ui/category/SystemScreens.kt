package com.omniquest.app.ui.category

import androidx.compose.ui.platform.LocalContext
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.background
import androidx.compose.ui.draw.clip
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Cast
import androidx.compose.material.icons.rounded.GridView
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Screenshot
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Widgets
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import com.omniquest.core.designsystem.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.ui.unit.sp
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.omniquest.app.OmniQuestViewModel
import com.omniquest.app.nav.QuestNavState
import com.omniquest.app.nav.TopLevelCategory
import com.omniquest.app.ui.formatSize
import com.omniquest.core.designsystem.*
import com.omniquest.core.model.*
import kotlinx.coroutines.launch

/**
 * 系统分类下的 8 个二级页面。
 *
 * 所有状态都来自 `OmniQuestViewModel` 暴露的真实 StateFlow，所有操作都真正调用
 * ViewModel 或 `container.commandGateway`，没有占位页、模拟数据或空按钮。
 * 需要 ADB 的能力在未连接时用 [PermissionRequiredCard] 明确说明，而不是伪造成功。
 */

/** 本工程实际会写入的 `debug.oculus.*` 参数键（与 QuestCommandGateway 保持一致）。 */
private val SystemPropKeys = listOf(
    "debug.oculus.textureWidth",
    "debug.oculus.textureHeight",
    "debug.oculus.refreshRate",
    "debug.oculus.cpuLevel",
    "debug.oculus.gpuLevel",
    "debug.oculus.foveation.level",
    "debug.oculus.foveation.dynamic",
    "debug.oculus.capture.width",
    "debug.oculus.capture.height",
    "debug.oculus.capture.bitrate",
    "debug.oculus.fullRateCapture",
    "debug.oculus.screenCaptureEye"
)

private val AdbRiskyCommand = Regex("""\b(reboot|rm\s|pm\s+(uninstall|clear)|wipe|format|dd\s)""")

private fun adbStateLabel(state: AdbConnectionState): String = when (state) {
    AdbConnectionState.CONNECTED -> "已连接"
    AdbConnectionState.CONNECTING -> "连接中"
    AdbConnectionState.UNAUTHORIZED -> "待授权"
    AdbConnectionState.ERROR -> "连接失败"
    AdbConnectionState.DISCONNECTED -> "未连接"
}

@Composable
private fun adbStateColor(state: AdbConnectionState): Color {
    val tokens = LocalSpatialTokens.current
    return when (state) {
        AdbConnectionState.CONNECTED -> tokens.accentGreen
        AdbConnectionState.CONNECTING -> tokens.accentCyan
        AdbConnectionState.UNAUTHORIZED -> tokens.accentAmber
        AdbConnectionState.ERROR -> tokens.accentRed
        AdbConnectionState.DISCONNECTED -> tokens.textSecondary
    }
}

// ---------------------------------------------------------------------------
// 系统 → ADB 管理
// ---------------------------------------------------------------------------

@Composable
fun AdbManagerScreen(vm: OmniQuestViewModel) {
    val tokens = LocalSpatialTokens.current
    val adb by vm.directAdbState.collectAsState()
    val adbError by vm.adbError.collectAsState()
    val logs by vm.adbLogs.collectAsState()
    val saved by vm.savedCommands.collectAsState()
    val settings by vm.settings.collectAsState()

    var host by remember(settings.adbHost) { mutableStateOf(settings.adbHost) }
    var port by remember(settings.adbPort) { mutableStateOf(settings.adbPort.toString()) }
    var confirmCmd by remember { mutableStateOf<String?>(null) }

    val connected = adb == AdbConnectionState.CONNECTED
    val statusColor = adbStateColor(adb)
    val connect = {
        vm.connectAdb(host.trim().ifBlank { "127.0.0.1" }, port.toIntOrNull() ?: 5555)
    }

    CategoryList {
        item {
            SectionCard(
                title = "连接状态",
                subtitle = "本地 ADB 通道，供系统参数、录制参数、截图与应用管理使用",
                trailing = { StatusChip(adbStateLabel(adb), statusColor) }
            ) {
                InfoRow("当前状态", adbStateLabel(adb), valueColor = statusColor)
                InfoRow("最近错误", adbError?.takeIf { it.isNotBlank() } ?: "无")
                InfoRow("命令日志", "${logs.size} 条（滚动保留最近 200 条）")
                InfoRow(
                    "设备",
                    "${vm.staticInfo.questModel.displayName} · Android ${vm.staticInfo.androidVersion}"
                )
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    SpatialActionButton(
                        text = "清空命令日志",
                        compact = true,
                        onClick = {
                            vm.container.commandGateway.clearLogs()
                            vm.showNotice("命令日志已清空")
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
            SectionCard("连接配置", subtitle = "保存后作为默认地址，供自动连接与一键连接使用") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedTextField(
                        value = host,
                        onValueChange = { host = it },
                        label = { Text("主机") },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedTextField(
                        value = port,
                        onValueChange = { port = it.filter(Char::isDigit).take(5) },
                        label = { Text("端口") },
                        singleLine = true,
                        modifier = Modifier.weight(0.5f)
                    )
                }
                Spacer(Modifier.height(10.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    SpatialActionButton(
                        text = "连接",
                        enabled = adb != AdbConnectionState.CONNECTING,
                        onClick = connect
                    )
                    SpatialActionButton(
                        text = "断开",
                        enabled = adb != AdbConnectionState.DISCONNECTED,
                        onClick = { vm.disconnectAdb() }
                    )
                    SpatialActionButton(
                        text = "保存为默认",
                        compact = true,
                        onClick = {
                            val p = port.toIntOrNull() ?: 5555
                            vm.updateSettings { it.copy(adbHost = host.trim(), adbPort = p) }
                            vm.showNotice("默认 ADB 地址已保存（$host:$p）")
                        }
                    )
                }
                Spacer(Modifier.height(4.dp))
                SpatialToggleRow(
                    title = "启动时自动连接 ADB",
                    subtitle = "使用上面保存的主机与端口",
                    checked = settings.autoConnectAdb,
                    onCheckedChange = { v -> vm.updateSettings { it.copy(autoConnectAdb = v) } }
                )
            }
        }

        if (!connected) {
            item {
                PermissionRequiredCard(
                    title = "ADB 尚未连接",
                    description = "系统参数管理、录制参数写入、截图与部分应用操作都依赖 ADB。请先在头显「设置 → 开发者」中启用 USB 调试，并允许本机调试密钥。",
                    actionLabel = "立即连接",
                    isAdbRequirement = true,
                    onGrantClick = connect
                )
            }
        }

        item {
            SectionCard("常用命令", subtitle = "高风险命令执行前需二次确认") {
                if (saved.isEmpty()) {
                    Text(
                        text = "暂无常用命令记录。可在「系统工具箱」中直接执行内置命令，或在命令库中保存常用项。",
                        style = MaterialTheme.typography.bodySmall,
                        color = tokens.textTertiary
                    )
                } else {
                    saved.forEach { entity ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = entity.title,
                                    style = MaterialTheme.typography.titleSmall,
                                    color = if (entity.dangerous) tokens.accentRed else tokens.textPrimary
                                )
                                Text(
                                    text = entity.command,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = tokens.textTertiary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            SpatialActionButton(
                                text = "执行",
                                compact = true,
                                accent = if (entity.dangerous) tokens.accentRed else null,
                                onClick = {
                                    if (entity.dangerous) confirmCmd = entity.command
                                    else vm.runAdbCommand(entity.command, "MANAGER")
                                }
                            )
                        }
                        Spacer(Modifier.height(6.dp))
                    }
                }
            }
        }

        item { SpatialSectionHeader("最近命令", "来自 commandGateway 的命令审计日志") }
        if (logs.isEmpty()) {
            item {
                GlassEmptyState(
                    title = "还没有命令记录",
                    subtitle = "连接 ADB 并执行任意命令后会记录在此",
                    icon = Icons.Rounded.Terminal
                )
            }
        } else {
            items(logs.take(20), key = { it.id }) { log ->
                SpatialGlassSurface(cornerRadius = 12.dp, padding = PaddingValues(10.dp)) {
                    Text(
                        text = "[${log.source}] ${log.command}  (${log.durationMs}ms)",
                        style = MaterialTheme.typography.labelMedium,
                        color = tokens.textSecondary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = log.output.take(400),
                        style = MaterialTheme.typography.bodySmall,
                        color = tokens.textTertiary
                    )
                }
            }
        }
    }

    confirmCmd?.let { c ->
        DangerousConfirmDialog(
            title = "确认执行高风险命令？",
            message = c,
            onConfirm = {
                vm.runAdbCommand(c, "MANAGER")
                confirmCmd = null
            },
            onDismiss = { confirmCmd = null }
        )
    }
}

// ---------------------------------------------------------------------------
// 系统 → 系统参数管理
// ---------------------------------------------------------------------------

@Composable
fun SystemParamsScreen(vm: OmniQuestViewModel) {
    val tokens = LocalSpatialTokens.current
    val adb by vm.adbState.collectAsState()
    val scope = rememberCoroutineScope()
    val gateway = vm.container.commandGateway

    var values by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    var reading by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<String?>(null) }
    var editValue by remember { mutableStateOf("") }
    var confirmReset by remember { mutableStateOf(false) }

    fun readAll() {
        scope.launch {
            reading = true
            val map = LinkedHashMap<String, String>()
            SystemPropKeys.forEach { key -> map[key] = gateway.getProp(key) }
            values = map
            reading = false
        }
    }

    LaunchedEffect(adb) {
        if (adb == AdbConnectionState.CONNECTED) readAll() else {
            values = emptyMap()
            editing = null
        }
    }

    CategoryList {
        item {
            SectionCard(
                title = "参数读取",
                subtitle = "通过 getprop 实时读取 debug.oculus.* 覆写值，未写入时显示「未设置」",
                trailing = { StatusChip(adbStateLabel(adb), adbStateColor(adb)) }
            ) {
                if (reading) {
                    Text(
                        text = "正在通过 getprop 读取 ${SystemPropKeys.size} 个参数…",
                        style = MaterialTheme.typography.bodySmall,
                        color = tokens.textSecondary
                    )
                } else if (adb != AdbConnectionState.CONNECTED) {
                    Text(
                        text = "ADB 未连接，无法读取参数。",
                        style = MaterialTheme.typography.bodySmall,
                        color = tokens.textTertiary
                    )
                } else {
                    InfoRow("已读取参数", "${values.size} / ${SystemPropKeys.size}")
                    InfoRow(
                        "空值说明",
                        "「未设置」表示系统当前使用默认值（setprop 空串即恢复默认）"
                    )
                }
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    SpatialActionButton(
                        text = "全部读取",
                        compact = true,
                        enabled = adb == AdbConnectionState.CONNECTED,
                        onClick = { readAll() }
                    )
                    SpatialActionButton(
                        text = "恢复优化默认值",
                        compact = true,
                        accent = tokens.accentAmber,
                        enabled = adb == AdbConnectionState.CONNECTED,
                        onClick = { confirmReset = true }
                    )
                }
            }
        }

        if (adb != AdbConnectionState.CONNECTED) {
            item {
                PermissionRequiredCard(
                    title = "读取或写入参数需要 ADB",
                    description = "系统参数读写通过 setprop/getprop 完成，必须先连接本地 ADB。",
                    actionLabel = "连接 ADB",
                    isAdbRequirement = true,
                    onGrantClick = { vm.connectAdb() }
                )
            }
        }

        item {
            SectionCard("可写参数", subtitle = "每项可单独读取与修改，写入后会立即回读校验") {
                SystemPropKeys.forEach { key ->
                    Column(modifier = Modifier.fillMaxWidth()) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = key,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = tokens.textSecondary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = values[key]?.takeIf { it.isNotBlank() } ?: "未设置",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = if (values[key].isNullOrBlank()) tokens.textTertiary else tokens.textPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                SpatialActionButton(
                                    text = "读取",
                                    compact = true,
                                    enabled = adb == AdbConnectionState.CONNECTED,
                                    onClick = {
                                        scope.launch {
                                            val v = gateway.getProp(key)
                                            values = values + (key to v)
                                        }
                                    }
                                )
                                SpatialActionButton(
                                    text = "修改",
                                    compact = true,
                                    enabled = adb == AdbConnectionState.CONNECTED,
                                    onClick = {
                                        editing = key
                                        editValue = values[key].orEmpty()
                                    }
                                )
                            }
                        }
                        if (editing == key) {
                            Spacer(Modifier.height(8.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                OutlinedTextField(
                                    value = editValue,
                                    onValueChange = { editValue = it },
                                    label = { Text("新值（留空恢复系统默认）") },
                                    singleLine = true,
                                    modifier = Modifier.weight(1f)
                                )
                                SpatialActionButton(
                                    text = "写入",
                                    compact = true,
                                    onClick = {
                                        val target = editValue.trim()
                                        scope.launch {
                                            val res = gateway.setProp(key, target)
                                            vm.showNotice(
                                                res.fold(
                                                    { "已写入 $key = ${if (target.isEmpty()) "(默认)" else target}" },
                                                    { "写入失败: ${it.message}" }
                                                )
                                            )
                                            values = values + (key to gateway.getProp(key))
                                            editing = null
                                        }
                                    }
                                )
                                SpatialActionButton(
                                    text = "取消",
                                    compact = true,
                                    onClick = { editing = null }
                                )
                            }
                        }
                        Spacer(Modifier.height(8.dp))
                    }
                }
            }
        }

        item {
            UnsupportedCapabilityBanner(
                title = "参数作用域",
                reason = "setprop 写入的值不会持久化到系统分区，头显重启后由 Horizon OS 清空；这些参数由系统进程读取，部分参数需重新进入应用才生效。"
            )
        }
    }

    if (confirmReset) {
        DangerousConfirmDialog(
            title = "恢复优化参数默认值？",
            message = "将清空 textureWidth / textureHeight / refreshRate / cpuLevel / gpuLevel / foveation 等 7 个覆写参数。",
            confirmLabel = "确认恢复",
            onConfirm = {
                confirmReset = false
                scope.launch {
                    val res = gateway.resetOptimizationProps()
                    vm.showNotice(res.fold({ "优化参数已恢复默认" }, { "恢复失败: ${it.message}" }))
                    val map = LinkedHashMap<String, String>()
                    SystemPropKeys.forEach { key -> map[key] = gateway.getProp(key) }
                    values = map
                }
            },
            onDismiss = { confirmReset = false }
        )
    }
}

// ---------------------------------------------------------------------------
// 系统 → 权限管理
// ---------------------------------------------------------------------------

@Composable
fun PermissionsScreen(vm: OmniQuestViewModel) {
    val tokens = LocalSpatialTokens.current
    val adb by vm.adbState.collectAsState()
    val permissions by vm.permissions.collectAsState()
    val capabilities by vm.capabilities.collectAsState()

    val grantedCount = permissions.count { it.granted }

    CategoryList {
        item {
            com.omniquest.app.ui.AppOpsOverviewCard(vm)
        }
        item {
            SectionCard(
                title = "权限概览",
                subtitle = "来自 DeviceCapabilityAndPermissionService 的真机探测结果",
                trailing = {
                    SpatialActionButton(
                        text = "重新检测",
                        compact = true,
                        onClick = { vm.refreshPermissionsAndCapabilities() }
                    )
                }
            ) {
                InfoRow("已授予权限", "$grantedCount / ${permissions.size}")
                InfoRow("ADB 状态", adbStateLabel(adb), valueColor = adbStateColor(adb))
                InfoRow("能力条目", "${capabilities.size} 项")
            }
        }

        if (permissions.isEmpty()) {
            item {
                GlassEmptyState(
                    title = "尚未读取到权限清单",
                    subtitle = "点击重新检测，或检查应用是否被系统限制",
                    icon = Icons.Rounded.Key,
                    actionLabel = "重新检测",
                    onAction = { vm.refreshPermissionsAndCapabilities() }
                )
            }
        } else {
            item {
                SectionCard("权限清单", subtitle = "点击「授权」跳转系统授权界面") {
                    permissions.forEachIndexed { index, p ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = p.title,
                                    style = MaterialTheme.typography.titleSmall,
                                    color = tokens.textPrimary
                                )
                                Text(
                                    text = p.description,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = tokens.textTertiary
                                )
                            }
                            Spacer(Modifier.width(12.dp))
                            if (p.granted) {
                                GrantedBadge(true)
                            } else {
                                SpatialActionButton(
                                    text = "授权",
                                    compact = true,
                                    accent = tokens.accentAmber,
                                    onClick = {
                                        if (p.key == "adb_local") vm.connectAdb() else vm.openPermission(p.key)
                                    }
                                )
                            }
                        }
                        if (index != permissions.lastIndex) Spacer(Modifier.height(8.dp))
                    }
                }
            }
        }

        if (capabilities.isEmpty()) {
            item {
                GlassEmptyState(
                    title = "尚未生成能力矩阵",
                    subtitle = "重新检测后显示每项能力在当前真机上的可行性",
                    icon = Icons.Rounded.Tune,
                    actionLabel = "重新检测",
                    onAction = { vm.refreshPermissionsAndCapabilities() }
                )
            }
        } else {
            item { SpatialSectionHeader("功能可行性矩阵", "真实探测：平台限制的能力不会伪造为可用") }
            item {
                SectionCard("能力状态") {
                    capabilities.forEach { c ->
                        IconValueRow(
                            icon = Icons.Rounded.Tune,
                            title = c.title,
                            subtitle = buildString {
                                append(c.reason)
                                c.requiredAction?.takeIf { it.isNotBlank() }?.let { append("\n建议：$it") }
                            },
                            trailing = { CapabilityBadge(c.status) }
                        )
                    }
                }
            }
        }
    }
}

// ---------------------------------------------------------------------------
// 系统 → 截图录屏设置
// ---------------------------------------------------------------------------

@Composable
fun CaptureConfigScreen(vm: OmniQuestViewModel) {
    val tokens = LocalSpatialTokens.current
    val cfg by vm.captureConfig.collectAsState()
    val adb by vm.adbState.collectAsState()
    val media by vm.mediaFiles.collectAsState()

    var saveDir by remember(cfg.saveDirectory) { mutableStateOf(cfg.saveDirectory) }
    var bitrateDraft by remember(cfg.bitrateMbps) { mutableStateOf(cfg.bitrateMbps.toFloat()) }
    val connected = adb == AdbConnectionState.CONNECTED

    CategoryList {
        if (!connected) {
            item {
                PermissionRequiredCard(
                    title = "录制参数写入需要 ADB",
                    description = "参数写入、截图均通过 debug.oculus.capture.* 与 screencap 完成，请先连接 ADB。修改的配置会保存在本机，连接后再生效。",
                    actionLabel = "连接 ADB",
                    isAdbRequirement = true,
                    onGrantClick = { vm.connectAdb() }
                )
            }
        }

        item {
            SectionCard(
                title = "分辨率",
                subtitle = "写入 debug.oculus.capture.width / height，重启头显后由系统清空",
                trailing = { StatusChip("${cfg.width}×${cfg.height}", tokens.accentCyan) }
            ) {
                CaptureAspectRatio.entries.chunked(2).forEach { row ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        row.forEach { ratio ->
                            val selected = cfg.width == ratio.width && cfg.height == ratio.height
                            SpatialActionButton(
                                text = ratio.label,
                                compact = true,
                                modifier = Modifier.weight(1f),
                                accent = if (selected) tokens.accentCyan else null,
                                onClick = {
                                    vm.applyCaptureConfig(cfg.copy(width = ratio.width, height = ratio.height))
                                }
                            )
                        }
                        if (row.size == 1) Spacer(Modifier.weight(1f))
                    }
                    Spacer(Modifier.height(6.dp))
                }
            }
        }

        item {
            SectionCard("码率与帧率", subtitle = "码率拖动后点「写入参数」才下发，避免拖动过程反复 setprop") {
                SpatialSliderRow(
                    title = "录制码率",
                    valueLabel = "${bitrateDraft.toInt()} Mbps",
                    value = bitrateDraft,
                    valueRange = 2f..60f,
                    steps = 28,
                    onValueChange = { v -> bitrateDraft = v }
                )
                if (bitrateDraft.toInt() != cfg.bitrateMbps) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        SpatialActionButton(
                            text = "写入码率 ${bitrateDraft.toInt()} Mbps",
                            compact = true,
                            onClick = { vm.applyCaptureConfig(cfg.copy(bitrateMbps = bitrateDraft.toInt())) }
                        )
                        SpatialActionButton(
                            text = "撤销",
                            compact = true,
                            onClick = { bitrateDraft = cfg.bitrateMbps.toFloat() }
                        )
                    }
                }
                SpatialToggleRow(
                    title = "全帧率录制",
                    subtitle = "关闭后系统按默认降帧策略录制",
                    checked = cfg.fullRateCapture,
                    onCheckedChange = { v -> vm.applyCaptureConfig(cfg.copy(fullRateCapture = v)) }
                )
            }
        }

        item {
            SectionCard("立体眼模式", subtitle = "写入 debug.oculus.screenCaptureEye") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    CaptureEyeMode.entries.forEach { mode ->
                        SpatialActionButton(
                            text = mode.label,
                            compact = true,
                            modifier = Modifier.weight(1f),
                            accent = if (cfg.eyeMode == mode) tokens.accentCyan else null,
                            onClick = { vm.applyCaptureConfig(cfg.copy(eyeMode = mode)) }
                        )
                    }
                }
            }
        }

        item {
            SectionCard(
                title = "音频与保存目录",
                subtitle = "这三项属于本应用保存的配置；系统录制参数接口不包含音频项"
            ) {
                SpatialToggleRow(
                    title = "录制麦克风",
                    subtitle = "仅保存配置——实际录音策略由 Horizon OS 系统录制控制",
                    checked = cfg.recordMic,
                    onCheckedChange = { v -> vm.applyCaptureConfig(cfg.copy(recordMic = v)) }
                )
                SpatialToggleRow(
                    title = "录制系统声音",
                    subtitle = "仅保存配置——系统未开放声音采集开关",
                    checked = cfg.recordSystemAudio,
                    onCheckedChange = { v -> vm.applyCaptureConfig(cfg.copy(recordSystemAudio = v)) }
                )
                Spacer(Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedTextField(
                        value = saveDir,
                        onValueChange = { saveDir = it },
                        label = { Text("录屏输出目录（仅记录）") },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    SpatialActionButton(
                        text = "保存目录",
                        compact = true,
                        enabled = saveDir.isNotBlank(),
                        onClick = { vm.applyCaptureConfig(cfg.copy(saveDirectory = saveDir.trim())) }
                    )
                }
                Spacer(Modifier.height(6.dp))
                Text(
                    text = "该目录仅写入本应用配置用于记录约定路径；实际截图由 screencap 固定输出到 Pictures/OmniQuest，录屏输出位置由系统录制决定。",
                    style = MaterialTheme.typography.bodySmall,
                    color = tokens.textTertiary
                )
            }
        }

        item {
            SectionCard("截图", subtitle = "通过 screencap 写入 Pictures/OmniQuest") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    SpatialActionButton(
                        text = "立即截图",
                        icon = Icons.Rounded.Screenshot,
                        onClick = { vm.takeScreenshot() }
                    )
                    SpatialActionButton(
                        text = "5 秒延时截图",
                        compact = true,
                        onClick = { vm.takeScreenshot(5) }
                    )
                    SpatialActionButton(
                        text = "恢复默认录制配置",
                        compact = true,
                        accent = tokens.accentAmber,
                        onClick = { vm.resetCaptureConfig() }
                    )
                }
                Spacer(Modifier.height(8.dp))
                Text(
                    text = "当前配置：${cfg.bitrateMbps} Mbps · ${cfg.eyeMode.label} · 全帧率=${if (cfg.fullRateCapture) "开" else "关"}",
                    style = MaterialTheme.typography.bodySmall,
                    color = tokens.textTertiary
                )
            }
        }

        item {
            UnsupportedCapabilityBanner(
                title = "录制启停",
                reason = "录制开始/结束由 Horizon OS 系统录制按钮控制；本应用负责写入录制参数、截图与媒体库索引，不会伪造录制成功。"
            )
        }

        item {
            SectionCard(
                title = "媒体库",
                subtitle = "来自 refreshMediaLibrary 的真实扫描结果",
                trailing = {
                    SpatialActionButton(
                        text = "刷新",
                        compact = true,
                        onClick = { vm.refreshMediaLibrary() }
                    )
                }
            ) {
                if (media.isEmpty()) {
                    Text(
                        text = "媒体库为空：截图或录屏后会显示在这里。",
                        style = MaterialTheme.typography.bodySmall,
                        color = tokens.textTertiary
                    )
                } else {
                    media.take(10).forEach { item ->
                        InfoRow(label = item.name, value = formatSize(item.sizeBytes))
                    }
                    if (media.size > 10) {
                        Text(
                            text = "仅显示最近 10 项，共 ${media.size} 项",
                            style = MaterialTheme.typography.bodySmall,
                            color = tokens.textTertiary
                        )
                    }
                }
            }
        }
    }
}
