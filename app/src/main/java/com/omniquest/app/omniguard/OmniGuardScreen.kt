package com.omniquest.app.omniguard

import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ReceiptLong
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.AutoMode
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.material.icons.rounded.CleaningServices
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.OpenInNew
import androidx.compose.material.icons.rounded.PauseCircleOutline
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.omniquest.app.OmniQuestViewModel
import com.omniquest.app.appvolume.rememberAppIconBitmap
import com.omniquest.app.ui.VisionButtonStyle
import com.omniquest.app.ui.VisionChevronTrailing
import com.omniquest.app.ui.VisionContentList
import com.omniquest.app.ui.VisionGlassActionButton
import com.omniquest.app.ui.VisionGroup
import com.omniquest.app.ui.VisionHeroStatusCard
import com.omniquest.app.ui.VisionNavEntry
import com.omniquest.app.ui.VisionRow
import com.omniquest.app.ui.VisionStatusBadge
import com.omniquest.app.ui.VisionToggleRow
import com.omniquest.app.ui.VisionTokens
import com.omniquest.app.ui.VisionToolSplitPane
import com.omniquest.app.ui.openToolWindow
import dev.questui.QuestButton
import dev.questui.QuestButtonSize
import dev.questui.QuestPrompt
import dev.questui.QuestPromptAction
import dev.questui.QuestPromptRole
import dev.questui.QuestSegmentedControl
import dev.questui.QuestSeparator
import dev.questui.QuestTextField
import dev.questui.QuestTextFieldShape
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

internal enum class OmniGuardTab(
    val id: String,
    val label: String,
    val icon: ImageVector,
    val group: String
) {
    OVERVIEW("overview", "概览与休眠", Icons.Rounded.Bedtime, ""),
    APPS("apps", "应用管理", Icons.Rounded.Apps, ""),
    AUTO("auto", "自动规则", Icons.Rounded.AutoMode, "智能策略"),
    LOGS("logs", "执行日志", Icons.AutoMirrored.Rounded.ReceiptLong, "智能策略")
}

@Composable
fun OmniGuardScreen(vm: OmniQuestViewModel) {
    val context = LocalContext.current
    val controller = vm.container.omniGuard

    val config by controller.config.collectAsState()
    val apps by controller.apps.collectAsState()
    val memory by controller.memory.collectAsState()
    val dynamic by controller.dynamicSnapshot.collectAsState()
    val isRefreshing by controller.isRefreshing.collectAsState()
    val isBusy by controller.isBusy.collectAsState()
    val lastSummary by controller.lastBatchSummary.collectAsState()
    val logs by controller.logs.collectAsState()
    val shizukuStatus by vm.container.shizuku.status.collectAsState()
    val adbState by vm.container.commandGateway.connectionState.collectAsState()

    val isPrivileged = shizukuStatus.connected || adbState == com.omniquest.core.model.AdbConnectionState.CONNECTED

    var currentTab by remember { mutableStateOf(OmniGuardTab.OVERVIEW) }
    var searchQuery by remember { mutableStateOf("") }
    var sourceFilter by remember { mutableStateOf(GuardAppSourceFilter.THIRD_PARTY) }
    var stateFilter by remember { mutableStateOf(GuardAppStateFilter.ALL) }
    var sortMode by remember { mutableStateOf(GuardSortMode.RSS_DESC) }
    var selectedApp by remember { mutableStateOf<GuardAppEntry?>(null) }
    var confirmRestoreAll by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        controller.refreshAll()
    }

    val runningManagedApps = remember(apps) {
        apps.filter { it.isManaged && it.isRunning && !it.isProtected }
    }
    val navEntries = remember(runningManagedApps.size, logs.size, config.autoEnabled) {
        listOf(
            VisionNavEntry(
                id = OmniGuardTab.OVERVIEW.id,
                label = OmniGuardTab.OVERVIEW.label,
                icon = OmniGuardTab.OVERVIEW.icon,
                count = if (runningManagedApps.isNotEmpty()) "${runningManagedApps.size}" else null
            ),
            VisionNavEntry(
                id = OmniGuardTab.APPS.id,
                label = OmniGuardTab.APPS.label,
                icon = OmniGuardTab.APPS.icon
            ),
            VisionNavEntry(
                id = OmniGuardTab.AUTO.id,
                label = OmniGuardTab.AUTO.label,
                icon = OmniGuardTab.AUTO.icon,
                group = OmniGuardTab.AUTO.group,
                count = if (config.autoEnabled) "开" else null
            ),
            VisionNavEntry(
                id = OmniGuardTab.LOGS.id,
                label = OmniGuardTab.LOGS.label,
                icon = OmniGuardTab.LOGS.icon,
                group = OmniGuardTab.LOGS.group,
                count = if (logs.isNotEmpty()) "${logs.size}" else null
            )
        )
    }

    VisionToolSplitPane(
        windowTitle = "智域守护",
        pageTitle = currentTab.label,
        navEntries = navEntries,
        selectedId = currentTab.id,
        onSelectNav = { id ->
            currentTab = OmniGuardTab.entries.firstOrNull { it.id == id } ?: OmniGuardTab.OVERVIEW
        },
        titleAlignStart = true,
        headerActions = {
            VisionGlassActionButton(
                label = if (isRefreshing) "刷新中" else "刷新",
                icon = Icons.Rounded.Refresh,
                enabled = !isRefreshing && !isBusy,
                onClick = { controller.refreshAll() }
            )
            if (currentTab == OmniGuardTab.APPS) {
                QuestTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    label = "",
                    placeholder = "搜索应用名或包名…",
                    shape = QuestTextFieldShape.Pill,
                    modifier = Modifier.width(240.dp)
                )
            }
        }
    ) {
        when (currentTab) {
            OmniGuardTab.OVERVIEW -> OverviewTab(
                memory = memory,
                dynamic = dynamic,
                isPrivileged = isPrivileged,
                isBusy = isBusy,
                config = config,
                apps = apps,
                runningManagedApps = runningManagedApps,
                lastSummary = lastSummary,
                onOpenShizuku = { openToolWindow(context, "shizuku") },
                onHibernateAll = {
                    controller.hibernateAllManagedNow { summary ->
                        val sign = if (summary.deltaMb >= 0) "+" else ""
                        Toast.makeText(
                            context,
                            "已处理 ${summary.processedCount} 项，可用内存变化 ${sign}${summary.deltaMb} MB",
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                },
                onEnrollAllThirdParty = {
                    controller.enrollAllThirdPartyApps()
                    Toast.makeText(context, "已将所有非保护第三方应用纳入智域守护", Toast.LENGTH_SHORT).show()
                },
                onOpenAppsTab = { currentTab = OmniGuardTab.APPS }
            )

            OmniGuardTab.APPS -> AppsTab(
                apps = apps,
                searchQuery = searchQuery,
                sourceFilter = sourceFilter,
                stateFilter = stateFilter,
                sortMode = sortMode,
                onSourceFilterChange = { sourceFilter = it },
                onStateFilterChange = { stateFilter = it },
                onSortModeChange = { sortMode = it },
                onSelectApp = { selectedApp = it }
            )

            OmniGuardTab.AUTO -> AutomationTab(
                config = config,
                isBusy = isBusy,
                isPrivileged = isPrivileged,
                onUpdateConfig = { controller.updateConfig(it) },
                onRequestRestoreAll = { confirmRestoreAll = true }
            )

            OmniGuardTab.LOGS -> LogsTab(
                logs = logs,
                onClearLogs = { controller.clearLogs() }
            )
        }
    }

    selectedApp?.let { app ->
        val latest = apps.firstOrNull { it.packageName == app.packageName } ?: app
        AppDetailDialog(
            app = latest,
            isPrivileged = isPrivileged,
            isBusy = isBusy,
            onDismiss = { selectedApp = null },
            onToggleManaged = { controller.toggleManaged(latest.packageName) },
            onToggleProtected = { controller.toggleUserProtected(latest.packageName) },
            onSetPolicy = { controller.setAppPolicy(latest.packageName, it) },
            onRunAction = { action ->
                controller.executeSingleAction(latest.packageName, action) { msg ->
                    Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                }
            },
            onOpenApp = {
                selectedApp = null
                controller.openApp(latest.packageName)
            }
        )
    }

    if (confirmRestoreAll) {
        Dialog(onDismissRequest = { confirmRestoreAll = false }) {
            QuestPrompt(
                title = "一键还原所有后台限制？",
                message = "将对所有已纳管应用解除待机（set-inactive false / active）并恢复 AppOps 后台运行权限（allow）。",
                containerColor = VisionTokens.PromptSurface,
                modifier = Modifier.widthIn(min = 360.dp, max = 460.dp)
            ) {
                QuestSeparator()
                Column(Modifier.fillMaxWidth()) {
                    QuestPromptAction(
                        label = "确认还原",
                        role = QuestPromptRole.PRIMARY,
                        onClick = {
                            confirmRestoreAll = false
                            controller.restoreAllRestrictions { msg ->
                                Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                            }
                        }
                    )
                    QuestPromptAction(
                        label = "取消",
                        role = QuestPromptRole.SECONDARY,
                        onClick = { confirmRestoreAll = false }
                    )
                }
            }
        }
    }
}

@Composable
private fun OverviewTab(
    memory: MemorySnapshot,
    dynamic: DynamicProtectionSnapshot,
    isPrivileged: Boolean,
    isBusy: Boolean,
    config: OmniGuardConfig,
    apps: List<GuardAppEntry>,
    runningManagedApps: List<GuardAppEntry>,
    lastSummary: GuardBatchSummary?,
    onOpenShizuku: () -> Unit,
    onHibernateAll: () -> Unit,
    onEnrollAllThirdParty: () -> Unit,
    onOpenAppsTab: () -> Unit
) {
    val managedTotalRssMb = remember(runningManagedApps) {
        runningManagedApps.sumOf { it.rssKb ?: 0L } / 1024L
    }
    val protectedVpnCount = remember(apps) { apps.count { it.isStaticVpn } }

    VisionContentList {
        item {
            VisionHeroStatusCard(
                icon = Icons.Rounded.Bedtime,
                accent = when {
                    !isPrivileged -> Color(0xFFFBBF24)
                    memory.lowMemory -> Color(0xFFF87171)
                    else -> Color(0xFF34D399)
                },
                title = if (memory.totalMb > 0) "可用内存 ${memory.availableMb} MB / ${memory.totalMb} MB" else "内存状态读取中",
                subtitle = if (isPrivileged) {
                    "已连接特权通道 · 可见面板 ${dynamic.visiblePackages.size} 个 · 活跃 VPN ${dynamic.activeVpnPackages.size} 个"
                } else {
                    "未连接 Shizuku / ADB，仅可查看内存与编辑名单"
                },
                badgeText = if (isPrivileged) "通道就绪" else "未授权",
                badgeColor = if (isPrivileged) Color(0xFF34D399) else Color(0xFFFBBF24),
                trailing = {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (!isPrivileged) {
                            VisionGlassActionButton(
                                label = "连接 Shizuku",
                                icon = Icons.Rounded.Lock,
                                style = VisionButtonStyle.Primary,
                                onClick = onOpenShizuku
                            )
                        } else {
                            VisionGlassActionButton(
                                label = if (isBusy) "休眠中…" else "一键休眠 (${runningManagedApps.size})",
                                icon = Icons.Rounded.CleaningServices,
                                style = VisionButtonStyle.Primary,
                                enabled = !isBusy && runningManagedApps.isNotEmpty(),
                                onClick = onHibernateAll
                            )
                        }
                        VisionGlassActionButton(
                            label = "纳管全部第三方",
                            icon = Icons.Rounded.Apps,
                            enabled = !isBusy,
                            onClick = onEnrollAllThirdParty
                        )
                    }
                }
            )
        }

        if (memory.totalMb > 0) {
            item {
                VisionGroup(title = "系统内存水位") {
                    Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(
                                "已用 ${memory.usedMb} MB (${(memory.usedRatio * 100).toInt()}%)",
                                color = VisionTokens.TextPrimary,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Medium
                            )
                            Text(
                                "可休眠后台：${runningManagedApps.size} 个 · 约 $managedTotalRssMb MB RSS",
                                color = VisionTokens.TextSecondary,
                                fontSize = 13.sp
                            )
                        }
                        LinearProgressIndicator(
                            progress = { memory.usedRatio },
                            modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(999.dp)),
                            color = if (memory.lowMemory) Color(0xFFF87171) else Color(0xFF38BDF8),
                            trackColor = Color.White.copy(alpha = 0.12f)
                        )
                    }
                }
            }
        }

        item {
            VisionGroup(title = "当前守护概览") {
                VisionRow(
                    title = "已纳管应用",
                    subtitle = "新装第三方应用${if (config.autoEnrollNewApps) "将自动加入" else "暂不自动加入"}",
                    trailing = {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            VisionStatusBadge("${config.managedPackages.size} 个", Color(0xFF38BDF8))
                            VisionChevronTrailing()
                        }
                    },
                    onClick = onOpenAppsTab
                )
                VisionRow(
                    title = "自动保护（VPN / 输入法 / 无障碍 / 可见面板）",
                    subtitle = "已自动识别 $protectedVpnCount 个 VPN 应用，活跃连接与可见面板绝不误杀",
                    trailing = {
                        VisionStatusBadge("6 重护栏", Color(0xFF34D399))
                    }
                )
                VisionRow(
                    title = "自动压制与息屏休眠",
                    subtitle = when {
                        !config.autoEnabled -> "当前已关闭（可前往「自动规则」开启）"
                        config.dryRunOnly -> "已开启（当前为「仅预览」安全模式）"
                        else -> "已正式生效 · 退后台 ${config.autoStandbyMinutes}m 待机" +
                            if (config.screenOffHibernateEnabled) " · 息屏 ${config.screenOffDelayMinutes}m 休眠" else ""
                    },
                    trailing = {
                        VisionStatusBadge(
                            text = when {
                                !config.autoEnabled -> "已关闭"
                                config.dryRunOnly -> "仅预览"
                                else -> "运行中"
                            },
                            color = when {
                                !config.autoEnabled -> VisionTokens.TextTertiary
                                config.dryRunOnly -> Color(0xFFFBBF24)
                                else -> Color(0xFF34D399)
                            }
                        )
                    }
                )
            }
        }

        if (lastSummary != null) {
            item {
                val sign = if (lastSummary.deltaMb >= 0) "+" else ""
                VisionGroup(title = "最近一次批量执行实测") {
                    VisionRow(
                        title = "${lastSummary.trigger} · 处理 ${lastSummary.processedCount} 项（核验 ${lastSummary.verifiedCount} / 跳过 ${lastSummary.skippedCount} / 失败 ${lastSummary.failedCount}）",
                        subtitle = "可用内存实测变化：${lastSummary.memBeforeKb / 1024} MB → ${lastSummary.memAfterKb / 1024} MB（${sign}${lastSummary.deltaMb} MB，含系统自然波动）"
                    )
                }
            }
        }
    }
}

@Composable
private fun AppsTab(
    apps: List<GuardAppEntry>,
    searchQuery: String,
    sourceFilter: GuardAppSourceFilter,
    stateFilter: GuardAppStateFilter,
    sortMode: GuardSortMode,
    onSourceFilterChange: (GuardAppSourceFilter) -> Unit,
    onStateFilterChange: (GuardAppStateFilter) -> Unit,
    onSortModeChange: (GuardSortMode) -> Unit,
    onSelectApp: (GuardAppEntry) -> Unit
) {
    val filtered = remember(apps, searchQuery, sourceFilter, stateFilter, sortMode) {
        val q = searchQuery.trim().lowercase()
        val list = apps.filter { app ->
            val matchSource = when (sourceFilter) {
                GuardAppSourceFilter.THIRD_PARTY -> !app.isSystemApp
                GuardAppSourceFilter.SYSTEM -> app.isSystemApp
                GuardAppSourceFilter.ALL -> true
            }
            val matchState = when (stateFilter) {
                GuardAppStateFilter.ALL -> true
                GuardAppStateFilter.RUNNING -> app.isRunning
                GuardAppStateFilter.MANAGED -> app.isManaged
                GuardAppStateFilter.PROTECTED -> app.isProtected
            }
            val matchQuery = q.isEmpty() ||
                app.label.lowercase().contains(q) ||
                app.packageName.lowercase().contains(q)
            matchSource && matchState && matchQuery
        }
        when (sortMode) {
            GuardSortMode.RSS_DESC -> list.sortedWith(
                compareByDescending<GuardAppEntry> { it.rssKb ?: -1L }.thenBy { it.label.lowercase() }
            )
            GuardSortMode.NAME_ASC -> list.sortedBy { it.label.lowercase() }
            GuardSortMode.STATE -> list.sortedWith(
                compareByDescending<GuardAppEntry> { it.isRunning }
                    .thenByDescending { it.isManaged }
                    .thenBy { it.label.lowercase() }
            )
        }
    }

    VisionContentList {
        item {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    QuestSegmentedControl(
                        labels = GuardAppSourceFilter.entries.map { it.label },
                        selected = sourceFilter.ordinal,
                        onSelect = { onSourceFilterChange(GuardAppSourceFilter.entries[it]) }
                    )
                    QuestSegmentedControl(
                        labels = GuardSortMode.entries.map { it.label },
                        selected = sortMode.ordinal,
                        onSelect = { onSortModeChange(GuardSortMode.entries[it]) }
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    GuardAppStateFilter.entries.forEach { f ->
                        QuestButton(
                            label = f.label,
                            size = QuestButtonSize.Small,
                            selected = stateFilter == f,
                            onClick = { onStateFilterChange(f) }
                        )
                    }
                }
            }
        }

        item {
            VisionGroup(title = "${sourceFilter.label}应用 (${filtered.size})") {
                if (filtered.isEmpty()) {
                    VisionRow(
                        title = "没有匹配的应用",
                        subtitle = "尝试切换「第三方 / 系统 / 全部」或清空搜索条件"
                    )
                } else {
                    filtered.forEach { app ->
                        GuardAppRow(app = app, onClick = { onSelectApp(app) })
                    }
                }
            }
        }
    }
}

@Composable
private fun GuardAppRow(
    app: GuardAppEntry,
    onClick: () -> Unit
) {
    val iconBitmap = rememberAppIconBitmap(app.packageName)
    val rssText = when {
        app.rssKb == null -> "内存未知"
        app.rssKb == 0L -> "已休眠"
        else -> "${app.rssKb / 1024} MB"
    }
    val statusBadgeColor = when {
        app.isProtected -> Color(0xFF34D399)
        app.isManaged && app.isRunning -> Color(0xFFFBBF24)
        app.isManaged -> Color(0xFF38BDF8)
        else -> VisionTokens.TextTertiary
    }
    val statusBadgeText = when {
        app.isProtected -> app.protectionReason.label
        app.isManaged -> "已纳管 · ${app.policyLevel.shortLabel}"
        else -> "未纳管"
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        if (iconBitmap != null) {
            Image(
                bitmap = iconBitmap,
                contentDescription = app.label,
                contentScale = ContentScale.Crop,
                modifier = Modifier.size(38.dp).clip(RoundedCornerShape(10.dp))
            )
        } else {
            Box(
                modifier = Modifier
                    .size(38.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(Color.White.copy(alpha = 0.12f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(Icons.Rounded.Apps, null, tint = Color.White, modifier = Modifier.size(20.dp))
            }
        }
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = app.label,
                    color = VisionTokens.TextPrimary,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (app.isRunning) {
                    VisionStatusBadge("运行中 · $rssText", Color(0xFF38BDF8))
                } else {
                    Text(rssText, color = VisionTokens.TextTertiary, fontSize = 12.sp)
                }
            }
            Text(
                text = app.packageName,
                color = VisionTokens.TextTertiary,
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        VisionStatusBadge(statusBadgeText, statusBadgeColor)
        VisionChevronTrailing()
    }
}

@Composable
private fun AutomationTab(
    config: OmniGuardConfig,
    isBusy: Boolean,
    isPrivileged: Boolean,
    onUpdateConfig: ((OmniGuardConfig) -> OmniGuardConfig) -> Unit,
    onRequestRestoreAll: () -> Unit
) {
    VisionContentList {
        item {
            VisionGroup(title = "黑域自适应纳管") {
                VisionToggleRow(
                    title = "新安装应用自动加入列表",
                    subtitle = "监听新装第三方应用并自动纳管（自动跳过系统核心与已识别的 VPN 代理应用）",
                    checked = config.autoEnrollNewApps,
                    onCheckedChange = { v -> onUpdateConfig { it.copy(autoEnrollNewApps = v) } }
                )
                VisionRow(
                    title = "默认压制等级",
                    subtitle = "新纳管应用的默认处理策略",
                    trailing = {
                        QuestSegmentedControl(
                            labels = GuardPolicyLevel.entries.map { it.shortLabel },
                            selected = config.defaultPolicyLevel.ordinal,
                            onSelect = { idx ->
                                onUpdateConfig { it.copy(defaultPolicyLevel = GuardPolicyLevel.entries[idx]) }
                            }
                        )
                    }
                )
            }
        }

        item {
            VisionGroup(title = "自动压制与绿色守护式息屏休眠") {
                VisionToggleRow(
                    title = "启用自动后台压制",
                    subtitle = "总开关默认关闭；建议先配合下方「仅预览」运行观察日志再正式放开",
                    checked = config.autoEnabled,
                    onCheckedChange = { v -> onUpdateConfig { it.copy(autoEnabled = v) } }
                )
                VisionToggleRow(
                    title = "仅预览模式 (Dry-Run)",
                    subtitle = "开启后自动规则只记录计划处理的包名到日志，不实际执行强停或待机",
                    checked = config.dryRunOnly,
                    onCheckedChange = { v -> onUpdateConfig { it.copy(dryRunOnly = v) } }
                )
                VisionRow(
                    title = "退后台待机延迟",
                    subtitle = "离开前台且窗口不可见后自动待机（单调时钟计时，切回立即取消）",
                    trailing = {
                        val opts = listOf(5, 10, 20, 30)
                        val idx = opts.indexOf(config.autoStandbyMinutes).coerceAtLeast(0)
                        QuestSegmentedControl(
                            labels = opts.map { "${it}m" },
                            selected = idx,
                            onSelect = { i -> onUpdateConfig { it.copy(autoStandbyMinutes = opts[i]) } }
                        )
                    }
                )
                VisionToggleRow(
                    title = "超长后台自动休眠强停",
                    subtitle = "单独开关：达到下方时长后对 L3 策略应用执行 force-stop 回收物理内存",
                    checked = config.autoHibernateEnabled,
                    onCheckedChange = { v -> onUpdateConfig { it.copy(autoHibernateEnabled = v) } }
                )
                if (config.autoHibernateEnabled) {
                    VisionRow(
                        title = "超长后台强停时长",
                        subtitle = "持续处于后台且不可见达到该时长后触发",
                        trailing = {
                            val opts = listOf(15, 30, 60)
                            val idx = opts.indexOf(config.autoHibernateMinutes).coerceAtLeast(0)
                            QuestSegmentedControl(
                                labels = opts.map { "${it}m" },
                                selected = idx,
                                onSelect = { i -> onUpdateConfig { it.copy(autoHibernateMinutes = opts[i]) } }
                            )
                        }
                    )
                }
                VisionToggleRow(
                    title = "息屏自动休眠（绿色守护模式）",
                    subtitle = "头显摘下息屏持续一段时间后自动休眠名单内后台；亮屏立即取消",
                    checked = config.screenOffHibernateEnabled,
                    onCheckedChange = { v -> onUpdateConfig { it.copy(screenOffHibernateEnabled = v) } }
                )
                if (config.screenOffHibernateEnabled) {
                    VisionRow(
                        title = "息屏延迟时间",
                        subtitle = "避免短时间摘戴头显误触发",
                        trailing = {
                            val opts = listOf(1, 2, 5)
                            val idx = opts.indexOf(config.screenOffDelayMinutes).coerceAtLeast(0)
                            QuestSegmentedControl(
                                labels = opts.map { "${it}m" },
                                selected = idx,
                                onSelect = { i -> onUpdateConfig { it.copy(screenOffDelayMinutes = opts[i]) } }
                            )
                        }
                    )
                }
                VisionToggleRow(
                    title = "低内存压力自动保护",
                    subtitle = "当可用内存持续低于阈值时自动休眠占用最高的纳管后台（带冷却防抖）",
                    checked = config.lowMemGuardEnabled,
                    onCheckedChange = { v -> onUpdateConfig { it.copy(lowMemGuardEnabled = v) } }
                )
                if (config.lowMemGuardEnabled) {
                    VisionRow(
                        title = "低内存触发阈值",
                        subtitle = "读取 /proc/meminfo MemAvailable（零开销）",
                        trailing = {
                            val opts = listOf(1500, 1800, 2200)
                            val idx = opts.indexOf(config.lowMemThresholdMb).coerceAtLeast(1)
                            QuestSegmentedControl(
                                labels = opts.map { "${it}MB" },
                                selected = idx,
                                onSelect = { i -> onUpdateConfig { it.copy(lowMemThresholdMb = opts[i]) } }
                            )
                        }
                    )
                }
            }
        }

        item {
            VisionGroup(title = "安全与恢复") {
                VisionRow(
                    title = "一键还原所有后台与待机限制",
                    subtitle = "撤销已下发的待机状态与 AppOps RUN_ANY_IN_BACKGROUND 限制",
                    trailing = {
                        VisionGlassActionButton(
                            label = "立即还原",
                            icon = Icons.Rounded.RestartAlt,
                            enabled = isPrivileged && !isBusy,
                            onClick = onRequestRestoreAll
                        )
                    }
                )
            }
        }
    }
}

@Composable
private fun LogsTab(
    logs: List<GuardActionLogItem>,
    onClearLogs: () -> Unit
) {
    val fmt = remember { SimpleDateFormat("MM-dd HH:mm:ss", Locale.getDefault()) }
    VisionContentList {
        item {
            VisionGroup(title = "执行记录 (${logs.size})") {
                if (logs.isEmpty()) {
                    VisionRow(
                        title = "暂无执行日志",
                        subtitle = "执行手动休眠、待机或开启仅预览自动模式后，每条操作都会在此留痕"
                    )
                } else {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.End
                    ) {
                        VisionGlassActionButton(
                            label = "清空日志",
                            icon = Icons.Rounded.DeleteOutline,
                            onClick = onClearLogs
                        )
                    }
                    logs.forEach { log ->
                        val badgeColor = when (log.outcome) {
                            GuardActionOutcome.VERIFIED -> Color(0xFF34D399)
                            GuardActionOutcome.COMMAND_OK -> Color(0xFF38BDF8)
                            GuardActionOutcome.DRY_RUN -> Color(0xFFFBBF24)
                            GuardActionOutcome.SKIPPED -> VisionTokens.TextTertiary
                            GuardActionOutcome.FAILED -> Color(0xFFF87171)
                        }
                        val memDelta = if (log.memBeforeKb != null && log.memAfterKb != null) {
                            val d = (log.memAfterKb - log.memBeforeKb) / 1024L
                            val sign = if (d >= 0) "+" else ""
                            " · 可用内存 ${log.memBeforeKb / 1024}→${log.memAfterKb / 1024}MB ($sign${d}MB)"
                        } else ""
                        VisionRow(
                            title = "${log.appLabel} · ${log.action}",
                            subtitle = "${fmt.format(Date(log.timestampMs))} · ${log.trigger} · ${log.detail}$memDelta",
                            trailing = { VisionStatusBadge(log.outcome.label, badgeColor) }
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AppDetailDialog(
    app: GuardAppEntry,
    isPrivileged: Boolean,
    isBusy: Boolean,
    onDismiss: () -> Unit,
    onToggleManaged: () -> Unit,
    onToggleProtected: () -> Unit,
    onSetPolicy: (GuardPolicyLevel) -> Unit,
    onRunAction: (String) -> Unit,
    onOpenApp: () -> Unit
) {
    Dialog(onDismissRequest = onDismiss) {
        QuestPrompt(
            title = app.label,
            message = buildString {
                append(app.packageName)
                append(if (app.isSystemApp) " · 系统应用" else " · 第三方应用")
                if (app.rssKb != null && app.rssKb > 0L) append(" · 约 ${app.rssKb / 1024} MB RSS")
                if (app.isProtected) append("\n保护原因：${app.protectionReason.label}")
            },
            containerColor = VisionTokens.PromptSurface,
            modifier = Modifier.widthIn(min = 420.dp, max = 560.dp)
        ) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                if (!app.protectionReason.isHardLock) {
                    Text("管理状态与策略", color = VisionTokens.TextSecondary, fontSize = 13.sp)
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        QuestButton(
                            label = if (app.isManaged) "移出智域守护" else "加入智域守护",
                            size = QuestButtonSize.Small,
                            selected = app.isManaged,
                            onClick = onToggleManaged
                        )
                        QuestButton(
                            label = if (app.isUserProtected) "取消允许后台" else "允许后台(保护)",
                            size = QuestButtonSize.Small,
                            selected = app.isUserProtected,
                            onClick = onToggleProtected
                        )
                    }
                    QuestSegmentedControl(
                        labels = GuardPolicyLevel.entries.map { it.label },
                        selected = app.policyLevel.ordinal,
                        onSelect = { onSetPolicy(GuardPolicyLevel.entries[it]) }
                    )
                }

                if (isPrivileged && !app.protectionReason.isHardLock) {
                    Text("立即执行", color = VisionTokens.TextSecondary, fontSize = 13.sp)
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        QuestButton(
                            label = "休眠强停",
                            size = QuestButtonSize.Small,
                            enabled = !isBusy,
                            leadingIcon = { tint -> Icon(Icons.Rounded.Stop, null, tint = tint, modifier = Modifier.size(15.dp)) },
                            onClick = { onRunAction("hibernate") }
                        )
                        QuestButton(
                            label = "进入待机",
                            size = QuestButtonSize.Small,
                            enabled = !isBusy,
                            leadingIcon = { tint -> Icon(Icons.Rounded.PauseCircleOutline, null, tint = tint, modifier = Modifier.size(15.dp)) },
                            onClick = { onRunAction("standby") }
                        )
                        QuestButton(
                            label = "解除待机",
                            size = QuestButtonSize.Small,
                            enabled = !isBusy,
                            leadingIcon = { tint -> Icon(Icons.Rounded.PlayArrow, null, tint = tint, modifier = Modifier.size(15.dp)) },
                            onClick = { onRunAction("unstandby") }
                        )
                        QuestButton(
                            label = "禁止后台",
                            size = QuestButtonSize.Small,
                            enabled = !isBusy,
                            onClick = { onRunAction("restrict_bg") }
                        )
                        QuestButton(
                            label = "恢复后台",
                            size = QuestButtonSize.Small,
                            enabled = !isBusy,
                            onClick = { onRunAction("restore_bg") }
                        )
                    }
                }
            }
            QuestSeparator()
            Column(Modifier.fillMaxWidth()) {
                QuestPromptAction(
                    label = "打开应用",
                    role = QuestPromptRole.PRIMARY,
                    onClick = onOpenApp
                )
                QuestPromptAction(
                    label = "关闭",
                    role = QuestPromptRole.SECONDARY,
                    onClick = onDismiss
                )
            }
        }
    }
}
