package com.omniquest.app.omniguard

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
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
 * 顶部引擎状态与核心指标栏：
 * 运行中 / 未运行 + 原因 + 一键启动，以及 名单数量 / 近 1 小时拦截拉起次数 / 可用内存。
 */
@Composable
internal fun GuardEngineHeaderStrip(
    engineState: EngineState,
    memory: MemorySnapshot,
    enrolledCount: Int,
    privileged: Boolean,
    busy: Boolean,
    onStartEngine: () -> Unit,
    onOpenWizard: () -> Unit
) {
    val statusColor = when (engineState.runState) {
        EngineRunState.RUNNING -> Color(0xFF34D399)
        EngineRunState.STARTING -> Color(0xFF38BDF8)
        EngineRunState.STOPPED -> Color(0xFFFBBF24)
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(Color.White.copy(alpha = 0.06f))
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.weight(1f)
            ) {
                Box(
                    modifier = Modifier
                        .size(9.dp)
                        .clip(CircleShape)
                        .background(statusColor)
                )
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = "引擎：${engineState.runState.label}",
                            color = Color.White,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Medium
                        )
                        if (engineState.isRunning && engineState.modeLabel.isNotBlank()) {
                            GuardSoftPill(engineState.modeLabel, Color(0xFF34D399))
                        }
                    }
                    if (!engineState.isRunning) {
                        Text(
                            text = engineState.stopReason ?: if (!privileged) "未授权 Shizuku 或本地 ADB" else "点击右侧一键启动常驻引擎",
                            color = Color(0xFFFDE68A),
                            fontSize = 12.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (enrolledCount == 0 && privileged) {
                    CleanActionBtn("启用向导", enabled = !busy, onClick = onOpenWizard)
                }
                if (!engineState.isRunning) {
                    CleanActionBtn(
                        text = if (privileged) "一键启动" else "连接权限",
                        primary = true,
                        enabled = !busy,
                        onClick = onStartEngine
                    )
                }
            }
        }

        // 指标行：名单数量 · 近 1 小时拦截拉起 · 可用内存
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            GuardMetricPill("黑域名单", "$enrolledCount 个", Color(0xFF38BDF8))
            GuardMetricPill("近 1 小时拦截", "${engineState.blockedWakeupsLastHour} 次", Color(0xFFA78BFA))
            val memText = if (memory.totalMb > 0) "${memory.availableMb} / ${memory.totalMb} MB" else "读取中"
            GuardMetricPill("可用内存", memText, if (memory.lowMemory) Color(0xFFF87171) else Color(0xFF34D399))
        }
    }
}

@Composable
private fun GuardMetricPill(label: String, value: String, accent: Color) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Text(label, color = Color.White.copy(alpha = 0.56f), fontSize = 12.sp)
        Text(value, color = accent, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
    }
}

/**
 * 首次启用向导：展示「将做什么」，按内存与唤醒次数推荐候选应用，用户确认后直接生效。
 */
@Composable
internal fun GuardOnboardingWizardPane(
    apps: List<GuardAppEntry>,
    privileged: Boolean,
    busy: Boolean,
    onCancel: () -> Unit,
    onConfirm: (Set<String>, GuardMode) -> Unit
) {
    val candidates = remember(apps) {
        apps.filter { !it.isSystemApp && !it.isHardProtected && !it.isSoftProtected && !it.isFrozen }
            .sortedWith(
                compareByDescending<GuardAppEntry> { it.wakeupCount }
                    .thenByDescending { it.rssKb ?: 0L }
                    .thenBy { it.label.lowercase() }
            )
    }
    var selected by remember(candidates) {
        mutableStateOf(
            candidates.filter { it.isRunning || it.wakeupCount > 0 }.take(12).map { it.packageName }.toSet()
        )
    }
    var defaultMode by remember { mutableStateOf(GuardMode.FORCE_STOP) }

    Column(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(Color.White.copy(alpha = 0.06f))
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Text("首次启用 · 将做什么", color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
            Text(
                "• 名单制：只管理你勾选加入「黑域名单」的应用，名单外的应用完全不碰。\n" +
                    "• 持久限制：为名单应用写入 RUN_IN_BACKGROUND / RUN_ANY_IN_BACKGROUND=ignore 与 restricted 分组，并记录原值。\n" +
                    "• 事件驱动：在 Shell 独立进程中监听离开前台与后台被拉起，随时支持一键还原。",
                color = Color.White.copy(alpha = 0.78f),
                fontSize = 12.5.sp,
                lineHeight = 19.sp
            )
            Row(
                modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("默认压制模式", color = Color.White.copy(alpha = 0.85f), fontSize = 13.sp)
                GuardCompactSegment(
                    labels = GuardMode.entries.map { it.label },
                    selectedIndex = defaultMode.ordinal,
                    onSelect = { defaultMode = GuardMode.entries[it] }
                )
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                "推荐候选（按内存与唤醒次数排序 · 已选 ${selected.size} / ${candidates.size}）",
                color = Color.White.copy(alpha = 0.65f),
                fontSize = 12.sp
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                CleanActionBtn("全选") { selected = candidates.map { it.packageName }.toSet() }
                CleanActionBtn("清空") { selected = emptySet() }
            }
        }

        LazyColumn(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            items(candidates, key = { it.packageName }) { app ->
                val checked = app.packageName in selected
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 54.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(if (checked) Color(0xFF38BDF8).copy(alpha = 0.14f) else Color.Transparent)
                        .clickable {
                            selected = if (checked) selected - app.packageName else selected + app.packageName
                        }
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Icon(
                        imageVector = if (checked) Icons.Rounded.CheckCircle else Icons.Rounded.RadioButtonUnchecked,
                        contentDescription = null,
                        tint = if (checked) Color(0xFF38BDF8) else Color.White.copy(alpha = 0.40f),
                        modifier = Modifier.size(20.dp)
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(app.label, color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                        Text(
                            "${app.statusText} · ${app.packageName}",
                            color = Color.White.copy(alpha = 0.52f),
                            fontSize = 11.5.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }

        GuardPinnedFooter(leftText = if (busy) "正在一次性批量写入限制，请稍候…" else "确认后一次性写入限制并启动 Shell 常驻引擎") {
            CleanActionBtn("取消", enabled = !busy, onClick = onCancel)
            CleanActionBtn(
                text = if (busy) "正在加入 (${selected.size})…" else "确认启用 (${selected.size})",
                primary = true,
                enabled = privileged && !busy,
                onClick = { onConfirm(selected, defaultMode) }
            )
        }
    }
}

/**
 * 三段式应用列表：黑域名单 / 未管理 / 受保护（显示原因）。
 * 每行展示实时状态、模式切换（待机 / 强停），长按或点击设置图标进入例外设置。
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun GuardThreeSectionAppsPane(
    apps: List<GuardAppEntry>,
    searchQuery: String,
    onSearchQueryChange: (String) -> Unit,
    sortMode: GuardSortMode,
    onSortModeChange: (GuardSortMode) -> Unit,
    showSystemApps: Boolean,
    onToggleSystemApps: (Boolean) -> Unit,
    privileged: Boolean,
    busy: Boolean,
    onEnroll: (GuardAppEntry) -> Unit,
    onSwitchMode: (GuardAppEntry, GuardMode) -> Unit,
    onOpenExceptionSettings: (GuardAppEntry) -> Unit
) {
    val filtered = remember(apps, searchQuery, sortMode, showSystemApps) {
        val q = searchQuery.trim().lowercase()
        val base = apps.filter { app ->
            val matchSystem = showSystemApps || !app.isSystemApp || app.isManaged || app.isHardProtected
            val matchQuery = q.isEmpty() ||
                app.label.lowercase().contains(q) ||
                app.packageName.lowercase().contains(q)
            matchSystem && matchQuery
        }
        when (sortMode) {
            GuardSortMode.RSS_DESC -> base.sortedWith(
                compareByDescending<GuardAppEntry> { it.rssKb ?: -1L }.thenBy { it.label.lowercase() }
            )
            GuardSortMode.WAKEUP_DESC -> base.sortedWith(
                compareByDescending<GuardAppEntry> { it.wakeupCount }
                    .thenByDescending { it.rssKb ?: -1L }
                    .thenBy { it.label.lowercase() }
            )
            GuardSortMode.NAME_ASC -> base.sortedBy { it.label.lowercase() }
        }
    }

    val enrolled = remember(filtered) { filtered.filter { it.section == GuardAppSection.ENROLLED } }
    val unmanaged = remember(filtered) { filtered.filter { it.section == GuardAppSection.UNMANAGED } }
    val protectedApps = remember(filtered) { filtered.filter { it.section == GuardAppSection.PROTECTED } }

    Column(modifier = Modifier.fillMaxSize()) {
        // 顶部紧凑筛选栏
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                modifier = Modifier
                    .width(220.dp)
                    .height(34.dp)
                    .clip(RoundedCornerShape(9.dp))
                    .background(Color.White.copy(alpha = 0.08f))
                    .padding(horizontal = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Icon(Icons.Rounded.Search, null, tint = Color.White.copy(alpha = 0.50f), modifier = Modifier.size(15.dp))
                Box(modifier = Modifier.weight(1f)) {
                    if (searchQuery.isEmpty()) {
                        Text("搜索应用名或包名…", color = Color.White.copy(alpha = 0.42f), fontSize = 12.sp)
                    }
                    BasicTextField(
                        value = searchQuery,
                        onValueChange = onSearchQueryChange,
                        singleLine = true,
                        textStyle = TextStyle(color = Color.White, fontSize = 12.5.sp),
                        cursorBrush = SolidColor(Color.White),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                if (searchQuery.isNotEmpty()) {
                    Icon(
                        Icons.Rounded.Close,
                        contentDescription = "清除",
                        tint = Color.White.copy(alpha = 0.55f),
                        modifier = Modifier.size(15.dp).clickable { onSearchQueryChange("") }
                    )
                }
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(if (showSystemApps) Color(0xFF38BDF8).copy(alpha = 0.22f) else Color.White.copy(alpha = 0.07f))
                        .clickable { onToggleSystemApps(!showSystemApps) }
                        .padding(horizontal = 10.dp, vertical = 6.dp)
                ) {
                    Text(
                        text = if (showSystemApps) "含系统应用" else "仅第三方",
                        color = if (showSystemApps) Color(0xFFBAE6FD) else Color.White.copy(alpha = 0.70f),
                        fontSize = 11.5.sp
                    )
                }
                GuardCompactSegment(
                    labels = GuardSortMode.entries.map { it.label },
                    selectedIndex = sortMode.ordinal,
                    onSelect = { onSortModeChange(GuardSortMode.entries[it]) }
                )
            }
        }

        LazyColumn(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            // 第一段：黑域名单
            item("sec_enrolled") {
                GuardSectionLabel("黑域名单 (${enrolled.size}) · 长按或点右侧进入例外设置")
            }
            if (enrolled.isEmpty()) {
                item("empty_enrolled") {
                    Text(
                        "黑域名单为空。名单外的应用绝不会被限制，请在下方「未管理」中按需加入。",
                        color = Color.White.copy(alpha = 0.48f),
                        fontSize = 12.5.sp,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 10.dp)
                    )
                }
            } else {
                items(enrolled, key = { "enrolled:${it.packageName}" }) { app ->
                    GuardAppRow(
                        app = app,
                        privileged = privileged,
                        busy = busy,
                        onEnroll = { onEnroll(app) },
                        onSwitchMode = { mode -> onSwitchMode(app, mode) },
                        onOpenSettings = { onOpenExceptionSettings(app) }
                    )
                }
            }

            // 第二段：未管理
            item("sec_unmanaged") {
                GuardSectionLabel("未管理 (${unmanaged.size})")
            }
            items(unmanaged, key = { "unmanaged:${it.packageName}" }) { app ->
                GuardAppRow(
                    app = app,
                    privileged = privileged,
                    busy = busy,
                    onEnroll = { onEnroll(app) },
                    onSwitchMode = { mode -> onSwitchMode(app, mode) },
                    onOpenSettings = { onOpenExceptionSettings(app) }
                )
            }

            // 第三段：受保护（硬保护，显示原因）
            item("sec_protected") {
                GuardSectionLabel("受保护 (${protectedApps.size}) · 硬保护不可加入名单")
            }
            items(protectedApps, key = { "protected:${it.packageName}" }) { app ->
                GuardAppRow(
                    app = app,
                    privileged = privileged,
                    busy = busy,
                    onEnroll = {},
                    onSwitchMode = { _ -> },
                    onOpenSettings = { onOpenExceptionSettings(app) }
                )
            }
        }

        GuardPinnedFooter(
            leftText = "名单 ${enrolled.size} · 未管理 ${unmanaged.size} · 硬保护 ${protectedApps.size}"
        ) {}
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun GuardAppRow(
    app: GuardAppEntry,
    privileged: Boolean,
    busy: Boolean,
    onEnroll: () -> Unit,
    onSwitchMode: (GuardMode) -> Unit,
    onOpenSettings: () -> Unit
) {
    val iconBitmap = rememberAppIconBitmap(app.packageName)
    val stateColor = when (app.runtimeState) {
        GuardRuntimeState.FOREGROUND -> Color(0xFF34D399)
        GuardRuntimeState.BACKGROUND_RUNNING -> Color(0xFFFBBF24)
        GuardRuntimeState.STANDBY -> Color(0xFF38BDF8)
        GuardRuntimeState.STOPPED -> Color.White.copy(alpha = 0.55f)
        GuardRuntimeState.FROZEN -> Color(0xFF818CF8)
        GuardRuntimeState.UNKNOWN -> Color.White.copy(alpha = 0.45f)
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 60.dp)
            .clip(RoundedCornerShape(10.dp))
            .combinedClickable(
                onClick = { onOpenSettings() },
                onLongClick = { onOpenSettings() }
            )
            .padding(horizontal = 10.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        if (iconBitmap != null) {
            Image(
                bitmap = iconBitmap,
                contentDescription = app.label,
                contentScale = ContentScale.Crop,
                modifier = Modifier.size(34.dp).clip(RoundedCornerShape(9.dp))
            )
        } else {
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .clip(RoundedCornerShape(9.dp))
                    .background(Color.White.copy(alpha = 0.10f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(Icons.Rounded.Apps, null, tint = Color.White.copy(alpha = 0.85f), modifier = Modifier.size(18.dp))
            }
        }

        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(
                    text = app.label,
                    color = Color.White.copy(alpha = 0.95f),
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                GuardSoftPill(app.statusText, stateColor)
                if (app.inBackoff) {
                    GuardSoftPill("退避告警", Color(0xFFF87171))
                }
            }
            val sub = buildString {
                if (app.isHardProtected) {
                    append("硬保护 · ${app.protectionReason.label}")
                } else if (app.isSoftProtected) {
                    append("软保护 · ${app.softProtectionReasons.joinToString(" / ") { it.label }}")
                } else if (app.isManaged && app.entry != null) {
                    if (app.entry.allowSync) append("允许同步 · ")
                    if (app.entry.keepWhilePlaying) append("播放保护 · ")
                    if (app.entry.escalateMinutes > 0 && app.mode == GuardMode.STANDBY) {
                        append("${app.entry.escalateMinutes}m 升级强停 · ")
                    }
                    append(app.packageName)
                } else {
                    append(app.packageName)
                }
            }
            Text(
                text = sub,
                color = Color.White.copy(alpha = 0.50f),
                fontSize = 11.5.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }

        when {
            app.isHardProtected -> {
                GuardSoftPill(app.protectionReason.label, Color(0xFF34D399))
            }
            app.isManaged -> {
                GuardCompactSegment(
                    labels = GuardMode.entries.map { it.shortLabel },
                    selectedIndex = app.mode.ordinal,
                    onSelect = { idx ->
                        val next = GuardMode.entries[idx]
                        if (next != app.mode && !busy && privileged) onSwitchMode(next)
                    }
                )
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                    contentDescription = "例外设置",
                    tint = Color.White.copy(alpha = 0.45f),
                    modifier = Modifier.size(18.dp)
                )
            }
            else -> {
                CleanActionBtn(
                    text = if (app.needsSoftOverrideConfirmation) "谨慎加入" else "加入名单",
                    enabled = privileged && !busy,
                    onClick = onEnroll
                )
            }
        }
    }
}

/**
 * 单个应用的「例外设置」详情页（通过长按或点击行进入）。
 */
@Composable
internal fun GuardAppExceptionDetailPane(
    app: GuardAppEntry,
    guard: OmniGuardController,
    privileged: Boolean,
    busy: Boolean,
    onEnroll: (GuardMode) -> Unit,
    onUpdateEntry: ((GuardEntry) -> GuardEntry) -> Unit,
    onUnenroll: () -> Unit,
    onEnforceSingle: () -> Unit
) {
    var detail by remember(app.packageName) { mutableStateOf<GuardAppLiveDetail?>(null) }
    var rev by remember(app.packageName) { mutableIntStateOf(0) }

    LaunchedEffect(app.packageName, privileged, rev) {
        detail = if (privileged) runCatching { guard.inspectAppDetail(app.packageName) }.getOrNull() else null
    }

    val entry = app.entry
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text(app.packageName, color = Color.White.copy(alpha = 0.62f), fontSize = 12.5.sp)

        // 实时状态摘要
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(Color.White.copy(alpha = 0.06f))
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Text("实时状态：${app.statusText}", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Medium)
            val live = detail
            Text(
                "RUN_IN_BACKGROUND: ${live?.runInBackgroundMode ?: "未知"}   ·   RUN_ANY_IN_BACKGROUND: ${live?.runAnyInBackgroundMode ?: "未知"}",
                color = Color.White.copy(alpha = 0.78f),
                fontSize = 12.5.sp
            )
            Text(
                "待机分组: ${live?.standbyBucket ?: "未知"}   ·   Idle: ${live?.isIdle ?: "未知"}   ·   PSS: ${live?.pssKb?.let { "${it / 1024} MB" } ?: "未知"}   ·   服务: ${live?.serviceCount ?: "未知"}",
                color = Color.White.copy(alpha = 0.78f),
                fontSize = 12.5.sp
            )
            if (!app.lastWakeupCaller.isNullOrBlank()) {
                Text(
                    "最近一次后台拉起方：${app.lastWakeupCaller}",
                    color = Color(0xFFFDE68A),
                    fontSize = 12.5.sp
                )
            }
        }

        if (app.isHardProtected) {
            Text(
                "此应用属于硬保护（${app.protectionReason.label}），不可加入黑域名单。",
                color = Color(0xFF34D399),
                fontSize = 14.sp
            )
            return
        }

        if (!app.isManaged || entry == null) {
            if (app.isSoftProtected) {
                Text(
                    "软保护提示：${app.softProtectionReasons.joinToString("、") { it.label }}。加入名单前需确认风险。",
                    color = Color(0xFFFBBF24),
                    fontSize = 13.sp
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                CleanActionBtn("加入黑域名单（强停）", primary = true, enabled = privileged && !busy) {
                    onEnroll(GuardMode.FORCE_STOP)
                }
                CleanActionBtn("加入黑域名单（待机）", enabled = privileged && !busy) {
                    onEnroll(GuardMode.STANDBY)
                }
            }
        } else {
            GuardSectionLabel("压制模式与例外开关")

            GuardFlatRow(
                title = "压制模式",
                subtitle = "待机：离开前台立即 make-uid-idle + inactive；强停：离开前台 N 秒后 force-stop，被拉起 1 秒内再压",
                trailing = {
                    GuardCompactSegment(
                        labels = GuardMode.entries.map { it.label },
                        selectedIndex = entry.mode.ordinal,
                        onSelect = { idx ->
                            val next = GuardMode.entries[idx]
                            if (next != entry.mode) onUpdateEntry { it.copy(mode = next) }
                        }
                    )
                }
            )

            GuardFlatToggleRow(
                title = "允许同步 / 推送",
                subtitle = "开启后保留 RUN_ANY_IN_BACKGROUND 与待机分组原值，仅限制 RUN_IN_BACKGROUND",
                checked = entry.allowSync,
                onCheckedChange = { v -> onUpdateEntry { it.copy(allowSync = v) } }
            )

            GuardFlatToggleRow(
                title = "播放时不强停",
                subtitle = "检测到该应用正在播放音频（或音频状态未知）时，跳过本次强停、仅执行待机",
                checked = entry.keepWhilePlaying,
                onCheckedChange = { v -> onUpdateEntry { it.copy(keepWhilePlaying = v) } }
            )

            val escOpts = listOf(0, 15, 30, 60)
            val escIdx = escOpts.indexOf(entry.escalateMinutes).coerceAtLeast(0)
            GuardFlatRow(
                title = "待机超时升级强停",
                subtitle = "待机满指定分钟后自动升级为 force-stop（两种模式均支持）",
                trailing = {
                    GuardCompactSegment(
                        labels = escOpts.map { if (it == 0) "关闭" else "${it}m" },
                        selectedIndex = escIdx,
                        onSelect = { i -> onUpdateEntry { it.copy(escalateMinutes = escOpts[i]) } }
                    )
                }
            )

            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.padding(top = 6.dp)) {
                CleanActionBtn("立即执行 (${entry.mode.label})", primary = true, enabled = privileged && !busy) {
                    onEnforceSingle()
                    rev++
                }
                CleanActionBtn("移出名单并还原", enabled = privileged && !busy) {
                    onUnenroll()
                }
                CleanActionBtn("刷新回读", enabled = privileged && !busy) { rev++ }
            }
        }
    }
}

/**
 * 唤醒链日志页：谁在什么时间拉起了谁，OmniGuard 做了什么处理。
 */
@Composable
internal fun GuardWakeupChainPane(
    events: List<GuardEvent>,
    onClearLogs: () -> Unit
) {
    val fmt = remember { SimpleDateFormat("MM-dd HH:mm:ss", Locale.getDefault()) }
    Column(modifier = Modifier.fillMaxSize()) {
        if (events.isEmpty()) {
            Box(modifier = Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                Text(
                    "暂无唤醒链记录。开启后台管理并加入黑域名单后，进程离开前台与被外部拉起的拦截记录会实时展示在此。",
                    color = Color.White.copy(alpha = 0.54f),
                    fontSize = 13.sp
                )
            }
        } else {
            LazyColumn(
                modifier = Modifier.weight(1f).fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                items(events, key = { "${it.id}_${it.timestampMs}" }) { ev ->
                    val badgeColor = when (ev.outcome) {
                        GuardOutcome.RESTRICTED -> Color(0xFF38BDF8)
                        GuardOutcome.STOPPED -> Color(0xFF34D399)
                        GuardOutcome.RESTARTED_BY -> Color(0xFFFBBF24)
                        GuardOutcome.SKIPPED -> Color.White.copy(alpha = 0.56f)
                        GuardOutcome.FAILED -> Color(0xFFF87171)
                    }
                    val chainTitle = buildString {
                        if (!ev.callerPackage.isNullOrBlank()) {
                            append("${ev.callerPackage} → ")
                        }
                        append(ev.appLabel.ifBlank { ev.packageName })
                        append(" · ${ev.action}")
                    }
                    val chainSub = buildString {
                        append(fmt.format(Date(ev.timestampMs)))
                        append(" · ${ev.trigger}")
                        if (!ev.hostingType.isNullOrBlank()) {
                            append(" · [${ev.hostingType}]")
                        }
                        if (!ev.hostingComponent.isNullOrBlank()) {
                            append(" ${ev.hostingComponent}")
                        }
                        if (ev.detail.isNotBlank()) {
                            append(" · ${ev.detail}")
                        }
                    }
                    GuardFlatRow(
                        title = chainTitle,
                        subtitle = chainSub,
                        trailing = { GuardSoftPill(ev.outcome.label, badgeColor) }
                    )
                }
            }
        }

        GuardPinnedFooter(leftText = "共 ${events.size} 条唤醒链与压制记录") {
            CleanActionBtn("清空记录", enabled = events.isNotEmpty(), onClick = onClearLogs)
        }
    }
}

/**
 * 精简自动规则与一键还原面板。
 */
@Composable
internal fun GuardRulesAndRestorePane(
    config: OmniGuardConfig,
    engineState: EngineState,
    privileged: Boolean,
    busy: Boolean,
    onToggleEngine: (Boolean) -> Unit,
    onUpdateConfig: ((OmniGuardConfig) -> OmniGuardConfig) -> Unit,
    onOpenWizard: () -> Unit,
    onRequestRestoreAll: () -> Unit
) {
    Column(modifier = Modifier.fillMaxSize()) {
        LazyColumn(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            item("sec_engine") { GuardSectionLabel("常驻引擎") }
            item("engine_toggle") {
                GuardFlatToggleRow(
                    title = "启用后台管理 · OmniGuard",
                    subtitle = "在独立 Shell UID 进程中监听事件流，杀掉 OmniQuest App 后依然持续工作",
                    checked = config.enabled && engineState.isRunning,
                    onCheckedChange = { if (privileged && !busy) onToggleEngine(it) }
                )
            }

            item("sec_timing") { GuardSectionLabel("触发时机") }
            item("leave_delay") {
                val opts = listOf(3, 5, 10, 15)
                val idx = opts.indexOf(config.leaveDelaySeconds).coerceAtLeast(0)
                GuardFlatRow(
                    title = "离开前台强停延迟",
                    subtitle = "强停模式应用离开前台且不在任何可见面板后，等待该秒数执行 force-stop",
                    trailing = {
                        GuardCompactSegment(
                            labels = opts.map { "${it}s" },
                            selectedIndex = idx,
                            onSelect = { i -> onUpdateConfig { it.copy(leaveDelaySeconds = opts[i]) } }
                        )
                    }
                )
            }
            item("screen_off") {
                val opts = listOf(0, 1, 2, 5, 10)
                val idx = opts.indexOf(config.screenOffMinutes).coerceAtLeast(0)
                GuardFlatRow(
                    title = "息屏 / 摘头显批量强停",
                    subtitle = "在 Shell 进程中独立计时，不依赖 App 协程或唤醒锁；亮屏自动取消",
                    trailing = {
                        GuardCompactSegment(
                            labels = opts.map { if (it == 0) "关闭" else "${it}m" },
                            selectedIndex = idx,
                            onSelect = { i -> onUpdateConfig { it.copy(screenOffMinutes = opts[i]) } }
                        )
                    }
                )
            }

            item("sec_lowmem") { GuardSectionLabel("可选触发") }
            item("low_mem_toggle") {
                GuardFlatToggleRow(
                    title = "低内存按占用强停名单内后台",
                    subtitle = "可用内存低于阈值时，按 RSS 从大到小强停名单内后台应用（5 分钟冷却）",
                    checked = config.lowMemAutoEnabled,
                    onCheckedChange = { v -> onUpdateConfig { it.copy(lowMemAutoEnabled = v) } }
                )
            }
            if (config.lowMemAutoEnabled) {
                item("low_mem_thresh") {
                    val opts = listOf(1500, 1800, 2000, 2200)
                    val idx = opts.indexOf(config.lowMemThresholdMb).coerceAtLeast(0)
                    GuardFlatRow(
                        title = "低内存阈值",
                        subtitle = "依据 /proc/meminfo 可用内存触发",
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

        GuardPinnedFooter(leftText = "写入限制前已记录原值，可随时完整还原") {
            CleanActionBtn("重新打开启用向导", enabled = privileged && !busy, onClick = onOpenWizard)
            CleanActionBtn(
                text = "一键还原所有限制",
                primary = true,
                enabled = privileged && !busy,
                onClick = onRequestRestoreAll
            )
        }
    }
}

/**
 * 独立「应用冻结」工具（pm suspend），与黑域待机/强停完全分离。
 */
@Composable
internal fun GuardFreezeToolPane(
    apps: List<GuardAppEntry>,
    privileged: Boolean,
    busy: Boolean,
    onSetFrozen: (GuardAppEntry, Boolean) -> Unit,
    onThawAndLaunch: (GuardAppEntry) -> Unit
) {
    val frozenApps = remember(apps) { apps.filter { it.isFrozen } }
    val candidates = remember(apps) {
        apps.filter { !it.isFrozen && !it.isSystemApp && !it.isHardProtected && !it.isGame }
            .sortedBy { it.label.lowercase() }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        LazyColumn(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            item("freeze_note") {
                Text(
                    "应用冻结（pm suspend）为独立工具，不混入黑域后台管理模式。适合极少使用的第三方 2D 应用。",
                    color = Color.White.copy(alpha = 0.62f),
                    fontSize = 12.5.sp,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp)
                )
            }
            item("sec_frozen") { GuardSectionLabel("已冻结 (${frozenApps.size})") }
            if (frozenApps.isEmpty()) {
                item("no_frozen") {
                    Text(
                        "当前没有已冻结的应用",
                        color = Color.White.copy(alpha = 0.45f),
                        fontSize = 12.5.sp,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)
                    )
                }
            } else {
                items(frozenApps, key = { "frozen:${it.packageName}" }) { app ->
                    GuardFlatRow(
                        title = app.label,
                        subtitle = app.packageName,
                        trailing = {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                CleanActionBtn("解冻并启动", enabled = privileged && !busy) { onThawAndLaunch(app) }
                                CleanActionBtn("解冻", enabled = privileged && !busy) { onSetFrozen(app, false) }
                            }
                        }
                    )
                }
            }
            item("sec_freeze_cand") { GuardSectionLabel("可冻结的第三方 2D 应用 (${candidates.size})") }
            items(candidates, key = { "cand:${it.packageName}" }) { app ->
                GuardFlatRow(
                    title = app.label,
                    subtitle = "${app.statusText} · ${app.packageName}",
                    trailing = {
                        CleanActionBtn("冻结", enabled = privileged && !busy) { onSetFrozen(app, true) }
                    }
                )
            }
        }
        GuardPinnedFooter(leftText = "已冻结 ${frozenApps.size} 个应用") {}
    }
}

@Composable
private fun GuardSectionLabel(text: String) {
    Text(
        text = text,
        color = Color.White.copy(alpha = 0.52f),
        fontSize = 12.sp,
        fontWeight = FontWeight.Medium,
        modifier = Modifier.padding(start = 8.dp, top = 10.dp, bottom = 4.dp)
    )
}

@Composable
private fun GuardSoftPill(text: String, color: Color) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(6.dp))
            .background(color.copy(alpha = 0.16f))
            .padding(horizontal = 7.dp, vertical = 2.dp)
    ) {
        Text(
            text = text,
            color = color,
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
            .clip(RoundedCornerShape(9.dp))
            .background(Color.White.copy(alpha = 0.08f))
            .padding(2.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        labels.forEachIndexed { idx, label ->
            val active = idx == selectedIndex
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(7.dp))
                    .background(if (active) Color(0xFF38BDF8).copy(alpha = 0.28f) else Color.Transparent)
                    .clickable { onSelect(idx) }
                    .padding(horizontal = 10.dp, vertical = 5.dp)
            ) {
                Text(
                    text = label,
                    color = if (active) Color.White else Color.White.copy(alpha = 0.65f),
                    fontSize = 12.sp,
                    fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal
                )
            }
        }
    }
}

@Composable
private fun GuardFlatRow(
    title: String,
    subtitle: String,
    showDivider: Boolean = true,
    onClick: (() -> Unit)? = null,
    trailing: @Composable (() -> Unit)? = null
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 60.dp)
                .clip(RoundedCornerShape(9.dp))
                .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
                .padding(horizontal = 10.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(
                    text = title,
                    color = Color.White.copy(alpha = 0.95f),
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                if (subtitle.isNotBlank()) {
                    Text(
                        text = subtitle,
                        color = Color.White.copy(alpha = 0.56f),
                        fontSize = 12.sp,
                        lineHeight = 17.sp,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            trailing?.invoke()
        }
        if (showDivider) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 10.dp)
                    .height(0.5.dp)
                    .background(Color.White.copy(alpha = 0.08f))
            )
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
        trailing = { XrSwitch(checked = checked, onCheckedChange = onCheckedChange) }
    )
}

@Composable
private fun GuardPinnedFooter(
    leftText: String,
    actions: @Composable RowScope.() -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 8.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(Color.White.copy(alpha = 0.05f))
            .padding(horizontal = 14.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = leftText,
            color = Color.White.copy(alpha = 0.65f),
            fontSize = 12.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
            content = actions
        )
    }
}
