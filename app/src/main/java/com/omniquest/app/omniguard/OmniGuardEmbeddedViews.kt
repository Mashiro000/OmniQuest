package com.omniquest.app.omniguard

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.omniquest.app.appvolume.rememberAppIconBitmap
import com.omniquest.app.ui.CleanActionBtn
import com.omniquest.core.designsystem.XrSwitch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * CleanMyMac 风格「后台守护」右侧详情视图：
 * - 通透无厚重卡片外框、极细微光分割线、克制 13.5sp / 11.5sp 排版与紧凑间距
 * - 所有 Tab 均配备严格固定在底部的操作 Footer，绝不随列表滚动
 */
@Composable
internal fun GuardEmbeddedOverviewPane(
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

    Column(modifier = Modifier.fillMaxSize()) {
        LazyColumn(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            if (memory.totalMb > 0) {
                item("mem_strip") {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 10.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(Color.White.copy(alpha = 0.06f))
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Text(
                                    text = "可用内存 ${memory.availableMb} MB / ${memory.totalMb} MB",
                                    color = Color.White,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Medium
                                )
                                GuardSoftPill(
                                    text = if (isPrivileged) "通道就绪" else "未授权",
                                    color = if (isPrivileged) Color(0xFF34D399) else Color(0xFFFBBF24)
                                )
                            }
                            Text(
                                text = "已用 ${(memory.usedRatio * 100).toInt()}% · 可休眠 ${runningManagedApps.size} 项 (${managedTotalRssMb} MB)",
                                color = Color.White.copy(alpha = 0.62f),
                                fontSize = 12.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(5.dp)
                                .clip(CircleShape)
                                .background(Color.White.copy(alpha = 0.12f))
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth(memory.usedRatio.coerceIn(0.04f, 1f))
                                    .height(5.dp)
                                    .clip(CircleShape)
                                    .background(if (memory.lowMemory) Color(0xFFF87171) else Color(0xFF38BDF8))
                            )
                        }
                        Text(
                            text = if (isPrivileged && !dynamic.probeSucceeded) "保护状态未核实，已暂停限制操作" else if (isPrivileged) {
                                "特权通道已连接 · 可见空间面板 ${dynamic.visiblePackages.size} 个 · 活跃 VPN ${dynamic.activeVpnPackages.size} 个"
                            } else {
                                "未连接 Shizuku / ADB，当前仅可查看内存与编辑守护名单"
                            },
                            color = Color.White.copy(alpha = 0.54f),
                            fontSize = 11.5.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }

            item("sec_guard") {
                GuardSectionLabel("守护状态")
            }

            item("advice") {
                val missed = apps.filter { !it.isManaged && !it.isProtected && !it.isSystemApp && !it.isFrozen }
                val large = missed.filter { it.isRunning && (it.rssKb ?: 0L) > 30L * 1024 }
                GuardFlatRow("未纳管 ${missed.size} 个 · 高占用后台 ${large.size} 个",
                    if (!dynamic.probeSucceeded) "保护状态未核实，暂停实际处理"
                    else "高占用后台 RSS 合计 ${large.sumOf { it.rssKb ?: 0L } / 1024} MB · 实际释放以复测为准",
                    onClick = onOpenAppsTab, trailing = { CleanActionBtn("查看应用", onClick = onOpenAppsTab) })
            }
            item("row_list") {
                GuardFlatRow(
                    title = "守护列表",
                    subtitle = "新装第三方应用${if (config.autoEnabled && !config.dryRunOnly && config.autoEnrollNewApps) "将自动加入守护" else "暂不自动加入"} · 实时监控中",
                    onClick = onOpenAppsTab,
                    trailing = {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            GuardSoftPill("${config.managedPackages.size} 个", Color(0xFF38BDF8))
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                                contentDescription = null,
                                tint = Color.White.copy(alpha = 0.42f),
                                modifier = Modifier.size(17.dp)
                            )
                        }
                    }
                )
            }

            item("row_protect") {
                GuardFlatRow(
                    title = "智能保护护栏",
                    subtitle = "已自动识别 $protectedVpnCount 个 VPN 应用，前台游戏、输入法、无障碍与可见面板绝不误杀",
                    trailing = {
                        GuardSoftPill("6 重护栏", Color(0xFF34D399))
                    }
                )
            }

            item("row_auto") {
                GuardFlatRow(
                    title = "自动压制与息屏休眠",
                    subtitle = when {
                        !config.autoEnabled -> "当前已关闭，可切至左侧「自动规则」开启"
                        config.dryRunOnly -> "已开启（仅预览模式，仅记录日志不强停）"
                        else -> "已生效 · 退后台 ${config.autoStandbyMinutes}m 待机" +
                            if (config.screenOffHibernateEnabled) " · 息屏 ${config.screenOffDelayMinutes}m 休眠" else ""
                    },
                    trailing = {
                        GuardSoftPill(
                            text = when {
                                !config.autoEnabled -> "已关闭"
                                config.dryRunOnly -> "仅预览"
                                else -> "运行中"
                            },
                            color = when {
                                !config.autoEnabled -> Color.White.copy(alpha = 0.55f)
                                config.dryRunOnly -> Color(0xFFFBBF24)
                                else -> Color(0xFF34D399)
                            }
                        )
                    }
                )
            }

            if (lastSummary != null) {
                item("sec_last") {
                    GuardSectionLabel("最近一次批量执行实测")
                }
                item("row_last") {
                    val sign = if (lastSummary.deltaMb >= 0) "+" else ""
                    GuardFlatRow(
                        title = "${lastSummary.trigger} · 处理 ${lastSummary.processedCount} 项（核验 ${lastSummary.verifiedCount} / 跳过 ${lastSummary.skippedCount} / 失败 ${lastSummary.failedCount}）",
                        subtitle = "可用内存实测变化：${lastSummary.memBeforeKb / 1024} MB → ${lastSummary.memAfterKb / 1024} MB（${sign}${lastSummary.deltaMb} MB）",
                        showDivider = false
                    )
                }
            }
        }

        GuardPinnedFooter(
            leftText = "已守护 ${config.managedPackages.size} 个 · 当前可休眠 ${runningManagedApps.size} 个（约 $managedTotalRssMb MB）"
        ) {
            CleanActionBtn(
                text = "守护全部第三方",
                enabled = isPrivileged && !isBusy && dynamic.probeSucceeded,
                onClick = onEnrollAllThirdParty
            )
            if (!isPrivileged) {
                CleanActionBtn(
                    text = "连接 Shizuku",
                    primary = true,
                    onClick = onOpenShizuku
                )
            } else {
                CleanActionBtn(
                    text = if (isBusy) "处理中…" else if (config.dryRunOnly) "仅预览" else "复核策略 (${runningManagedApps.size})",
                    primary = true,
                    enabled = !isBusy && dynamic.probeSucceeded && runningManagedApps.isNotEmpty() && !config.dryRunOnly,
                    onClick = onHibernateAll
                )
            }
        }
    }
}

@Composable
internal fun GuardEmbeddedAppsPane(
    apps: List<GuardAppEntry>,
    searchQuery: String,
    onSearchQueryChange: (String) -> Unit,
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
                GuardAppStateFilter.CONFIGURABLE -> app.canConfigure
                GuardAppStateFilter.RUNNING -> app.isRunning
                GuardAppStateFilter.MANAGED -> app.isManaged
                GuardAppStateFilter.FROZEN -> app.isFrozen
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

    Column(modifier = Modifier.fillMaxSize()) {
        // 紧凑筛选工具栏（内嵌于右侧面板，绝不撑高顶栏导致切页位移）
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                // 轻量搜索框
                Row(
                    modifier = Modifier
                        .width(200.dp)
                        .height(32.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(Color.White.copy(alpha = 0.08f))
                        .padding(horizontal = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Search,
                        contentDescription = null,
                        tint = Color.White.copy(alpha = 0.50f),
                        modifier = Modifier.size(14.dp)
                    )
                    Box(modifier = Modifier.weight(1f)) {
                        if (searchQuery.isEmpty()) {
                            Text("搜索应用名或包名…", color = Color.White.copy(alpha = 0.42f), fontSize = 12.sp)
                        }
                        BasicTextField(
                            value = searchQuery,
                            onValueChange = onSearchQueryChange,
                            singleLine = true,
                            textStyle = TextStyle(color = Color.White, fontSize = 12.sp),
                            cursorBrush = SolidColor(Color.White),
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    if (searchQuery.isNotEmpty()) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = "清除",
                            tint = Color.White.copy(alpha = 0.55f),
                            modifier = Modifier
                                .size(14.dp)
                                .clickable { onSearchQueryChange("") }
                        )
                    }
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    GuardCompactSegment(
                        labels = GuardAppSourceFilter.entries.map { it.label },
                        selectedIndex = sourceFilter.ordinal,
                        onSelect = { onSourceFilterChange(GuardAppSourceFilter.entries[it]) }
                    )
                    GuardCompactSegment(
                        labels = GuardSortMode.entries.map { it.label },
                        selectedIndex = sortMode.ordinal,
                        onSelect = { onSortModeChange(GuardSortMode.entries[it]) }
                    )
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                GuardAppStateFilter.entries.forEach { f ->
                    val selected = stateFilter == f
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(7.dp))
                            .background(if (selected) Color.White.copy(alpha = 0.18f) else Color.White.copy(alpha = 0.06f))
                            .clickable { onStateFilterChange(f) }
                            .padding(horizontal = 10.dp, vertical = 5.dp)
                    ) {
                        Text(
                            text = f.label,
                            color = if (selected) Color.White else Color.White.copy(alpha = 0.66f),
                            fontSize = 11.5.sp,
                            fontWeight = if (selected) FontWeight.Medium else FontWeight.Normal
                        )
                    }
                }
            }
        }

        if (filtered.isEmpty()) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "没有匹配的应用，请切换筛选条件或清空搜索",
                    color = Color.White.copy(alpha = 0.54f),
                    fontSize = 13.sp
                )
            }
        } else {
            LazyColumn(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(0.dp)
            ) {
                items(filtered, key = { it.packageName }) { app ->
                    GuardEmbeddedAppRow(app = app, onClick = { onSelectApp(app) })
                }
            }
        }

        GuardPinnedFooter(
            leftText = "当前显示 ${filtered.size} 个${sourceFilter.label}应用 · 点击任意项调整休眠策略或白名单"
        ) {}
    }
}

@Composable
private fun GuardEmbeddedAppRow(
    app: GuardAppEntry,
    onClick: () -> Unit
) {
    val iconBitmap = rememberAppIconBitmap(app.packageName)
    val rssText = when {
        app.isFrozen -> "已冻结"
        app.rssKb == null -> "内存未知"
        app.rssKb == 0L -> "已休眠"
        else -> "${app.rssKb / 1024} MB"
    }
    val statusBadgeColor = when {
        app.isFrozen -> Color(0xFF818CF8)
        app.isProtected -> Color(0xFF34D399)
        app.isManaged && app.isRunning -> Color(0xFFFBBF24)
        app.isManaged -> Color(0xFF38BDF8)
        else -> Color.White.copy(alpha = 0.55f)
    }
    val statusBadgeText = when {
        app.isFrozen -> "冰箱冻结"
        app.isProtected -> (if (app.isManaged) "已守护 · " else "") + app.protectionReason.label
        app.isManaged -> "已守护 · ${app.policyLevel.shortLabel}"
        else -> "未守护"
    }

    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(9.dp))
                .clickable(onClick = onClick)
                .padding(horizontal = 8.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(11.dp)
        ) {
            if (iconBitmap != null) {
                Image(
                    bitmap = iconBitmap,
                    contentDescription = app.label,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.size(32.dp).clip(RoundedCornerShape(8.dp))
                )
            } else {
                Box(
                    modifier = Modifier
                        .size(32.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(Color.White.copy(alpha = 0.10f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(Icons.Rounded.Apps, null, tint = Color.White.copy(alpha = 0.85f), modifier = Modifier.size(17.dp))
                }
            }
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = app.label,
                        color = Color.White.copy(alpha = 0.95f),
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (app.isRunning) {
                        GuardSoftPill("运行中 · $rssText", Color(0xFF38BDF8))
                    } else {
                        Text(rssText, color = Color.White.copy(alpha = 0.45f), fontSize = 11.sp)
                    }
                }
                Text(
                    text = "${app.suggestion} · ${app.packageName}",
                    color = Color.White.copy(alpha = 0.48f),
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            GuardSoftPill(statusBadgeText, statusBadgeColor)
            Icon(
                imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                contentDescription = null,
                tint = Color.White.copy(alpha = 0.38f),
                modifier = Modifier.size(16.dp)
            )
        }
    }
}

@Composable
internal fun GuardEmbeddedAutomationPane(
    config: OmniGuardConfig,
    isBusy: Boolean,
    isPrivileged: Boolean,
    onUpdateConfig: ((OmniGuardConfig) -> OmniGuardConfig) -> Unit,
    onPreset: (GuardPreset) -> Unit,
    onRequestRestoreAll: () -> Unit
) {
    Column(modifier = Modifier.fillMaxSize()) {
        LazyColumn(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(0.dp)
        ) {
            item("modes") { GuardSectionLabel("守护预设") }
            items(GuardPreset.entries.toList(), key = { it.name }) { preset ->
                val allowed = !isBusy && (isPrivileged || preset == GuardPreset.PREVIEW)
                GuardFlatRow(
                    title = preset.label + if (preset == GuardPreset.BALANCED) " · 推荐" else "",
                    subtitle = preset.description,
                    trailing = {
                        CleanActionBtn(if (preset.applyTo(config) == config) "使用中" else "选择",
                            enabled = allowed && preset.applyTo(config) != config) { onPreset(preset) }
                    }
                )
            }
            if (!isPrivileged) {
                item("readonly") { GuardSectionLabel("未授权 · 只可预览") }
                return@LazyColumn
            }
            item("sec_enroll") { GuardSectionLabel("新装应用自适应") }
            item("auto_enroll") {
                GuardFlatToggleRow(
                    title = "新安装应用自动加入守护",
                    subtitle = "监听新装第三方应用并自动加入守护，自动跳过系统核心与 VPN 代理",
                    checked = config.autoEnrollNewApps,
                    onCheckedChange = { v -> onUpdateConfig { it.copy(autoEnrollNewApps = v) } }
                )
            }
            item("default_policy") {
                GuardFlatRow(
                    title = "默认压制等级",
                    subtitle = "新加入守护应用的默认处理策略",
                    trailing = {
                        GuardCompactSegment(
                            labels = GuardPolicyLevel.entries.filter { it != GuardPolicyLevel.FREEZE }.map { it.shortLabel },
                            selectedIndex = config.defaultPolicyLevel.ordinal,
                            onSelect = { idx ->
                                onUpdateConfig { it.copy(defaultPolicyLevel = GuardPolicyLevel.entries[idx]) }
                            }
                        )
                    }
                )
            }

            item("sec_rules") { GuardSectionLabel("自动压制与息屏休眠") }
            item("auto_enabled") {
                GuardFlatToggleRow(
                    title = "启用自动后台压制",
                    subtitle = "总开关默认关闭；建议先配合「仅预览」观察日志再正式开启",
                    checked = config.autoEnabled,
                    onCheckedChange = { v -> onUpdateConfig { it.copy(autoEnabled = v) } }
                )
            }
            item("dry_run") {
                GuardFlatToggleRow(
                    title = "仅预览模式 (Dry-Run)",
                    subtitle = "开启后自动规则仅记录计划处理的包名到日志，不实际强停或待机",
                    checked = config.dryRunOnly,
                    onCheckedChange = { v -> onUpdateConfig { it.copy(dryRunOnly = v) } }
                )
            }
            item("close_window") {
                GuardFlatToggleRow(
                    title = "关窗后待机",
                    subtitle = "在 Quest 中关闭已守护的 2D 空间面板后，延迟执行轻度待机",
                    checked = config.closeWindowHibernateEnabled,
                    onCheckedChange = { v -> onUpdateConfig { it.copy(closeWindowHibernateEnabled = v) } }
                )
            }
            if (config.closeWindowHibernateEnabled) {
                item("close_delay") {
                    val opts = listOf(3, 5, 10)
                    val idx = opts.indexOf(config.closeWindowDelaySeconds).coerceAtLeast(0)
                    GuardFlatRow(
                        title = "关窗延迟时间",
                        subtitle = "防止临时切屏误关，期间重新打开窗口会自动取消",
                        trailing = {
                            GuardCompactSegment(
                                labels = opts.map { "${it}s" },
                                selectedIndex = idx,
                                onSelect = { i -> onUpdateConfig { it.copy(closeWindowDelaySeconds = opts[i]) } }
                            )
                        }
                    )
                }
            }
            item("standby_delay") {
                val opts = listOf(5, 10, 20, 30)
                val idx = opts.indexOf(config.autoStandbyMinutes).coerceAtLeast(0)
                GuardFlatRow(
                    title = "退后台限制延迟",
                    subtitle = "离开前台且窗口不可见后限制后台，切回前台立即取消",
                    trailing = {
                        GuardCompactSegment(
                            labels = opts.map { "${it}m" },
                            selectedIndex = idx,
                            onSelect = { i -> onUpdateConfig { it.copy(autoStandbyMinutes = opts[i]) } }
                        )
                    }
                )
            }
            item("auto_hibernate") {
                GuardFlatToggleRow(
                    title = "超长后台自动休眠强停",
                    subtitle = "持续处于后台且不可见达到下方时长后，对 L3 策略应用执行 force-stop",
                    checked = config.autoHibernateEnabled,
                    onCheckedChange = { v -> onUpdateConfig { it.copy(autoHibernateEnabled = v) } }
                )
            }
            if (config.autoHibernateEnabled) {
                item("hibernate_mins") {
                    val opts = listOf(15, 30, 60)
                    val idx = opts.indexOf(config.autoHibernateMinutes).coerceAtLeast(0)
                    GuardFlatRow(
                        title = "超长后台强停时长",
                        subtitle = "达到该时长后自动回收物理内存",
                        trailing = {
                            GuardCompactSegment(
                                labels = opts.map { "${it}m" },
                                selectedIndex = idx,
                                onSelect = { i -> onUpdateConfig { it.copy(autoHibernateMinutes = opts[i]) } }
                            )
                        }
                    )
                }
            }
            item("screen_off") {
                GuardFlatToggleRow(
                    title = "息屏自动休眠（绿色守护模式）",
                    subtitle = "头显摘下息屏持续一段时间后自动休眠名单内后台，亮屏立即取消",
                    checked = config.screenOffHibernateEnabled,
                    onCheckedChange = { v -> onUpdateConfig { it.copy(screenOffHibernateEnabled = v) } }
                )
            }
            if (config.screenOffHibernateEnabled) {
                item("screen_off_delay") {
                    val opts = listOf(1, 2, 5)
                    val idx = opts.indexOf(config.screenOffDelayMinutes).coerceAtLeast(0)
                    GuardFlatRow(
                        title = "息屏延迟时间",
                        subtitle = "避免短时间摘戴头显误触发",
                        trailing = {
                            GuardCompactSegment(
                                labels = opts.map { "${it}m" },
                                selectedIndex = idx,
                                onSelect = { i -> onUpdateConfig { it.copy(screenOffDelayMinutes = opts[i]) } }
                            )
                        }
                    )
                }
            }
            item("low_mem") {
                GuardFlatToggleRow(
                    title = "低内存压力自动保护",
                    subtitle = "当可用内存持续低于阈值时自动休眠占用最高的已守护后台",
                    checked = config.lowMemGuardEnabled,
                    onCheckedChange = { v -> onUpdateConfig { it.copy(lowMemGuardEnabled = v) } },
                    showDivider = config.lowMemGuardEnabled
                )
            }
            if (config.lowMemGuardEnabled) {
                item("low_mem_threshold") {
                    val opts = listOf(1500, 1800, 2000, 2200)
                    val idx = opts.indexOf(config.lowMemThresholdMb).coerceAtLeast(0)
                    GuardFlatRow(
                        title = "低内存触发阈值",
                        subtitle = "依据系统可用内存读数触发",
                        showDivider = false,
                        trailing = {
                            GuardCompactSegment(
                                labels = opts.map { "${it}MB" },
                                selectedIndex = idx,
                                onSelect = { i -> onUpdateConfig { it.copy(lowMemThresholdMb = opts[i]) } }
                            )
                        }
                    )
                }
            }
        }

        GuardPinnedFooter(
            leftText = "所有自动规则均遵守 6 重安全护栏，随时可一键撤销后台限制"
        ) {
            CleanActionBtn(
                text = "还原所有后台限制",
                enabled = isPrivileged && !isBusy,
                onClick = onRequestRestoreAll
            )
        }
    }
}

@Composable
internal fun GuardEmbeddedLogsPane(
    logs: List<GuardActionLogItem>,
    onClearLogs: () -> Unit
) {
    val fmt = remember { SimpleDateFormat("MM-dd HH:mm:ss", Locale.getDefault()) }

    Column(modifier = Modifier.fillMaxSize()) {
        if (logs.isEmpty()) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "暂无执行日志，手动休眠或开启自动规则后将在此留痕",
                    color = Color.White.copy(alpha = 0.54f),
                    fontSize = 13.sp
                )
            }
        } else {
            LazyColumn(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(0.dp)
            ) {
                items(logs) { log ->
                    val badgeColor = when (log.outcome) {
                        GuardActionOutcome.VERIFIED -> Color(0xFF34D399)
                        GuardActionOutcome.COMMAND_OK -> Color(0xFF38BDF8)
                        GuardActionOutcome.DRY_RUN -> Color(0xFFFBBF24)
                        GuardActionOutcome.SKIPPED -> Color.White.copy(alpha = 0.52f)
                        GuardActionOutcome.FAILED -> Color(0xFFF87171)
                    }
                    val memDelta = if (log.memBeforeKb != null && log.memAfterKb != null) {
                        val d = (log.memAfterKb - log.memBeforeKb) / 1024L
                        val sign = if (d >= 0) "+" else ""
                        " · 可用内存 ${log.memBeforeKb / 1024}→${log.memAfterKb / 1024}MB ($sign${d}MB)"
                    } else ""
                    GuardFlatRow(
                        title = "${log.appLabel} · ${log.action}",
                        subtitle = "${fmt.format(Date(log.timestampMs))} · ${log.trigger} · ${log.detail}$memDelta",
                        trailing = { GuardSoftPill(log.outcome.label, badgeColor) }
                    )
                }
            }
        }

        GuardPinnedFooter(
            leftText = "共 ${logs.size} 条后台执行记录"
        ) {
            CleanActionBtn(
                text = "清空日志",
                enabled = logs.isNotEmpty(),
                onClick = onClearLogs
            )
        }
    }
}

@Composable
private fun GuardSectionLabel(text: String) {
    Text(
        text = text,
        color = Color.White.copy(alpha = 0.48f),
        fontSize = 11.5.sp,
        fontWeight = FontWeight.Medium,
        modifier = Modifier.padding(start = 8.dp, top = 10.dp, bottom = 4.dp)
    )
}

@Composable
private fun GuardFlatRow(
    title: String,
    subtitle: String? = null,
    showDivider: Boolean = true,
    onClick: (() -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(9.dp))
                .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
                .padding(horizontal = 8.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Text(
                    text = title,
                    color = Color.White.copy(alpha = 0.94f),
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (!subtitle.isNullOrBlank()) {
                    Text(
                        text = subtitle,
                        color = Color.White.copy(alpha = 0.55f),
                        fontSize = 11.5.sp,
                        lineHeight = 15.sp,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            if (trailing != null) {
                trailing()
            }
        }
    }
}

@Composable
private fun GuardFlatToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    showDivider: Boolean = true
) {
    GuardFlatRow(
        title = title,
        subtitle = subtitle,
        showDivider = showDivider,
        onClick = { onCheckedChange(!checked) },
        trailing = {
            XrSwitch(checked = checked, onCheckedChange = onCheckedChange)
        }
    )
}

@Composable
private fun GuardSoftPill(text: String, color: Color) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(6.dp))
            .background(color.copy(alpha = 0.14f))
            .padding(horizontal = 8.dp, vertical = 3.dp)
    ) {
        Text(
            text = text,
            color = color.copy(alpha = 0.96f),
            fontSize = 11.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1
        )
    }
}

@Composable
private fun GuardCompactSegment(
    labels: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit
) {
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(Color.White.copy(alpha = 0.08f))
            .padding(2.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        labels.forEachIndexed { idx, label ->
            val selected = idx == selectedIndex
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .background(if (selected) Color.White.copy(alpha = 0.22f) else Color.Transparent)
                    .clickable { onSelect(idx) }
                    .padding(horizontal = 10.dp, vertical = 4.dp)
            ) {
                Text(
                    text = label,
                    color = if (selected) Color.White else Color.White.copy(alpha = 0.64f),
                    fontSize = 11.5.sp,
                    fontWeight = if (selected) FontWeight.Medium else FontWeight.Normal,
                    maxLines = 1
                )
            }
        }
    }
}

@Composable
private fun GuardPinnedFooter(
    leftText: String,
    actions: @Composable () -> Unit
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 10.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = leftText,
                color = Color.White.copy(alpha = 0.58f),
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            Spacer(Modifier.width(12.dp))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                actions()
            }
        }
    }
}
