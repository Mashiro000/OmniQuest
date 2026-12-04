package com.omniquest.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.omniquest.app.OmniQuestViewModel
import com.omniquest.core.designsystem.GlassLoadingState
import com.omniquest.core.designsystem.LocalSpatialTokens
import com.omniquest.core.designsystem.OutlinedTextField
import com.omniquest.core.designsystem.SpatialActionButton
import com.omniquest.core.designsystem.SpatialGlassSurface
import com.omniquest.core.designsystem.SpatialMetricTile
import com.omniquest.core.designsystem.SpatialSegmentedPill
import com.omniquest.core.designsystem.StatusChip
import com.omniquest.core.model.InstalledAppInfo
import dev.izumi.appopsnext.AppOpsNextApplication
import dev.izumi.appopsnext.appops.command.AppOpMode
import dev.izumi.appopsnext.appops.model.AppOpEntry
import dev.izumi.appopsnext.appops.model.AppOpIdentifier
import dev.izumi.appopsnext.appops.model.AppOpModeChangeResult
import dev.izumi.appopsnext.appops.model.AppOpNames
import dev.izumi.appopsnext.appops.model.PackageOpsLoadResult
import dev.izumi.appopsnext.presentation.app_detail.AppOpDisplayCatalog
import dev.izumi.appopsnext.presentation.app_detail.AppOpDisplayItem
import dev.izumi.appopsnext.shizuku.model.PrivilegedServiceState
import kotlinx.coroutines.launch

private val QuickModeOptions = listOf(
    AppOpMode.ALLOW to "允许",
    AppOpMode.FOREGROUND to "前台",
    AppOpMode.IGNORE to "忽略",
    AppOpMode.DENY to "拒绝",
    AppOpMode.DEFAULT to "默认"
)

private fun appOpModeLabel(rawMode: String): String = when (rawMode.lowercase()) {
    "allow" -> "允许"
    "foreground" -> "仅前台"
    "ignore" -> "忽略"
    "deny" -> "拒绝"
    "default" -> "默认"
    "ask" -> "询问"
    else -> rawMode
}

/**
 * 融合在「应用管理」内的 AppOps 快捷权限控制弹窗。
 * 直接调用 AppOpsNext 的真实 AppOpsRepository / AppOpChangeLog / GuardRepository / PermissionTemplateRepository，
 * 修改后自动回读校验，并可一键展开完整 AppOpsNext 窗口。
 */
@Composable
fun AppOpsQuickControlDialog(
    app: InstalledAppInfo,
    vm: OmniQuestViewModel,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val appOpsApp = remember(context) { context.applicationContext as? AppOpsNextApplication }
    val tokens = LocalSpatialTokens.current
    val scope = rememberCoroutineScope()

    val privState by (appOpsApp?.privilegedServiceClient?.state?.collectAsState()
        ?: remember { mutableStateOf<PrivilegedServiceState>(PrivilegedServiceState.Disconnected) })
    val changeRecords by (appOpsApp?.appOpChangeLog?.records?.collectAsState(initial = emptyList())
        ?: remember { mutableStateOf(emptyList()) })
    val guardRules by (appOpsApp?.guardRepository?.rules?.collectAsState(initial = emptyList())
        ?: remember { mutableStateOf(emptyList()) })
    val templates by (appOpsApp?.permissionTemplateRepository?.templates?.collectAsState(initial = emptyList())
        ?: remember { mutableStateOf(emptyList()) })

    var entries by remember(app.packageName) { mutableStateOf<List<AppOpEntry>>(emptyList()) }
    var loading by remember(app.packageName) { mutableStateOf(true) }
    var loadError by remember(app.packageName) { mutableStateOf<String?>(null) }
    var query by remember(app.packageName) { mutableStateOf("") }
    var filterTab by remember(app.packageName) { mutableIntStateOf(0) } // 0:常用 1:已改/非默认 2:全部
    var busyOp by remember(app.packageName) { mutableStateOf<String?>(null) }
    var statusFeedback by remember(app.packageName) { mutableStateOf<String?>(null) }

    val connected = privState is PrivilegedServiceState.Connected

    fun reload() {
        val repo = appOpsApp?.appOpsRepository ?: return
        scope.launch {
            loading = true
            loadError = null
            appOpsApp.privilegedServiceClient.syncEmbeddedBridgeState()
            if (appOpsApp.privilegedServiceClient.state.value !is PrivilegedServiceState.Connected) {
                appOpsApp.privilegedServiceClient.ensureConnected(4_000L)
            }
            when (val res = repo.loadPackageOps(app.packageName)) {
                is PackageOpsLoadResult.Success -> {
                    entries = res.snapshot.entries
                }
                is PackageOpsLoadResult.Failure -> {
                    loadError = "读取失败（${res.reason.name}），请确认内置 Shizuku 或 ADB 已连接"
                }
            }
            loading = false
        }
    }

    LaunchedEffect(app.packageName, connected) {
        reload()
    }

    val modifiedStableNames = remember(changeRecords, app.packageName) {
        changeRecords.filter { it.packageName == app.packageName }.map { it.stableOperationName }.toSet()
    }
    val guardedStableNames = remember(guardRules, app.packageName) {
        guardRules.filter { it.packageName == app.packageName }.map { it.stableOperationName }.toSet()
    }

    val displayItems = remember(entries, query, filterTab, modifiedStableNames) {
        val all = AppOpDisplayCatalog.build(
            entries = entries,
            query = query,
            labelResolver = { resId -> runCatching { context.getString(resId) }.getOrDefault("") }
        )
        when (filterTab) {
            0 -> all.filter { it.priority < 100 || !it.isImplicitDefault }.take(40)
            1 -> all.filter {
                !it.isImplicitDefault || AppOpNames.stableName(it.operationName) in modifiedStableNames
            }
            else -> all
        }
    }

    androidx.compose.ui.window.Dialog(onDismissRequest = onDismiss) {
        dev.questui.QuestPrompt(
            title = "${app.effectiveLabel} · 权限控制",
            message = "${app.packageName} · ${if (connected) "AppOps 已连接" else "未连接"}",
            containerColor = tokens.panelBaseColor,
            modifier = Modifier.widthIn(min = 460.dp, max = 600.dp)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 280.dp, max = 460.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (!connected) {
                    SpatialGlassSurface(cornerRadius = 14.dp, padding = PaddingValues(12.dp)) {
                        Text(
                            "需要内置 Shizuku 或本地 ADB 通道才能读取和修改 AppOps 权限。",
                            style = MaterialTheme.typography.bodySmall,
                            color = tokens.accentAmber
                        )
                        Spacer(Modifier.height(8.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            SpatialActionButton("打开 Shizuku", compact = true, onClick = { openToolWindow(context, "shizuku") })
                            SpatialActionButton("连接 ADB", compact = true, onClick = { vm.connectAdb(); reload() })
                        }
                    }
                }

                // Quick template bar
                if (connected && templates.isNotEmpty()) {
                    LazyRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        item {
                            Text("套用模板：", style = MaterialTheme.typography.labelSmall, color = tokens.textSecondary)
                        }
                        items(templates, key = { it.id }) { tpl ->
                            SpatialActionButton(
                                text = tpl.name,
                                compact = true,
                                enabled = busyOp == null,
                                onClick = {
                                    val repo = appOpsApp?.appOpsRepository ?: return@SpatialActionButton
                                    scope.launch {
                                        busyOp = "__template__"
                                        var ok = 0
                                        var fail = 0
                                        tpl.rules.forEach { rule ->
                                            val opId = AppOpIdentifier(
                                                stableName = rule.stableOperationName,
                                                shellName = AppOpNames.shellName(rule.stableOperationName)
                                            )
                                            val r = repo.applyMode(app.packageName, opId, rule.scope, rule.mode)
                                            if (r is AppOpModeChangeResult.Success) ok++ else fail++
                                        }
                                        statusFeedback = "模板「${tpl.name}」已套用：成功 $ok 项" + if (fail > 0) "，失败 $fail 项" else ""
                                        busyOp = null
                                        reload()
                                    }
                                }
                            )
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedTextField(
                        value = query,
                        onValueChange = { query = it },
                        placeholder = { Text("搜索权限（相机/定位/剪贴板…）") },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    SpatialActionButton(
                        text = "刷新",
                        icon = Icons.Rounded.Refresh,
                        compact = true,
                        onClick = { reload() }
                    )
                }

                SpatialSegmentedPill(
                    options = listOf("常用隐私", "已修改/非默认", "全部权限"),
                    selectedIndex = filterTab,
                    onSelect = { filterTab = it }
                )

                statusFeedback?.let { msg ->
                    Text(msg, style = MaterialTheme.typography.bodySmall, color = tokens.accentCyan)
                }
                loadError?.let { err ->
                    Text(err, style = MaterialTheme.typography.bodySmall, color = tokens.accentRed)
                }

                if (loading) {
                    GlassLoadingState("正在读取 AppOps 状态…")
                } else if (displayItems.isEmpty()) {
                    Text(
                        "当前筛选条件下没有权限条目。",
                        style = MaterialTheme.typography.bodySmall,
                        color = tokens.textTertiary
                    )
                } else {
                    LazyColumn(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        items(displayItems, key = { it.operationName }) { item ->
                            AppOpsQuickRow(
                                item = item,
                                isModified = AppOpNames.stableName(item.operationName) in modifiedStableNames,
                                isGuarded = AppOpNames.stableName(item.operationName) in guardedStableNames,
                                busy = busyOp == item.operationName,
                                enabled = connected && busyOp == null,
                                onSelectMode = { mode ->
                                    val repo = appOpsApp?.appOpsRepository ?: return@AppOpsQuickRow
                                    scope.launch {
                                        busyOp = item.operationName
                                        val opId = AppOpIdentifier(
                                            stableName = AppOpNames.stableName(item.operationName),
                                            shellName = item.operationName
                                        )
                                        val result = repo.applyMode(app.packageName, opId, item.scope, mode)
                                        statusFeedback = when (result) {
                                            is AppOpModeChangeResult.Success ->
                                                "已将 ${item.labelRes?.let { context.getString(it) } ?: item.operationName} 设为「${appOpModeLabel(mode.shellValue)}」并校验通过"
                                            is AppOpModeChangeResult.Failure ->
                                                "修改失败（${result.phase.name}），当前实际模式：${result.observedMode?.shellValue ?: "未知"}"
                                        }
                                        busyOp = null
                                        reload()
                                    }
                                }
                            )
                        }
                    }
                }
            }
            dev.questui.QuestSeparator()
            Column(modifier = Modifier.fillMaxWidth()) {
                dev.questui.QuestPromptAction(
                    label = "完整权限详情",
                    role = dev.questui.QuestPromptRole.PRIMARY,
                    onClick = {
                        onDismiss()
                        openAppOpsForPackage(context, app.packageName)
                    }
                )
                dev.questui.QuestPromptAction(
                    label = "关闭",
                    role = dev.questui.QuestPromptRole.SECONDARY,
                    onClick = onDismiss
                )
            }
        }
    }
}

@Composable
private fun AppOpsQuickRow(
    item: AppOpDisplayItem,
    isModified: Boolean,
    isGuarded: Boolean,
    busy: Boolean,
    enabled: Boolean,
    onSelectMode: (AppOpMode) -> Unit
) {
    val context = LocalContext.current
    val tokens = LocalSpatialTokens.current
    val title = remember(item.labelRes, item.operationName) {
        item.labelRes?.let { runCatching { context.getString(it) }.getOrNull() }?.takeIf { it.isNotBlank() }
            ?: item.operationName
    }
    val modeColor = when (item.mode.lowercase()) {
        "allow" -> tokens.accentGreen
        "foreground" -> tokens.accentCyan
        "ignore" -> tokens.accentAmber
        "deny" -> tokens.accentRed
        else -> tokens.textSecondary
    }

    SpatialGlassSurface(cornerRadius = 14.dp, padding = PaddingValues(12.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleSmall,
                        color = tokens.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (isModified) StatusChip("已改", tokens.accentCyan)
                    if (isGuarded) StatusChip("守护", tokens.accentPurple)
                }
                Text(
                    text = item.operationName,
                    style = MaterialTheme.typography.bodySmall,
                    color = tokens.textTertiary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Spacer(Modifier.width(8.dp))
            StatusChip(if (busy) "写入中…" else appOpModeLabel(item.mode), modeColor)
        }
        Spacer(Modifier.height(8.dp))
        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            items(QuickModeOptions, key = { it.first.name }) { (mode, label) ->
                val isCurrent = item.mode.equals(mode.shellValue, ignoreCase = true)
                SpatialActionButton(
                    text = label,
                    compact = true,
                    enabled = enabled && !isCurrent,
                    accent = if (isCurrent) modeColor else null,
                    onClick = { onSelectMode(mode) }
                )
            }
        }
    }
}

/**
 * 融合在「权限管理」与「设置 → 权限」中的 AppOpsNext 全局状态卡片。
 */
@Composable
fun AppOpsOverviewCard(vm: OmniQuestViewModel) {
    val context = LocalContext.current
    val tokens = LocalSpatialTokens.current
    val appOpsApp = remember(context) { context.applicationContext as? AppOpsNextApplication }
    val privState by (appOpsApp?.privilegedServiceClient?.state?.collectAsState()
        ?: remember { mutableStateOf<PrivilegedServiceState>(PrivilegedServiceState.Disconnected) })
    val records by (appOpsApp?.appOpChangeLog?.records?.collectAsState(initial = emptyList())
        ?: remember { mutableStateOf(emptyList()) })
    val guardRules by (appOpsApp?.guardRepository?.rules?.collectAsState(initial = emptyList())
        ?: remember { mutableStateOf(emptyList()) })
    val templates by (appOpsApp?.permissionTemplateRepository?.templates?.collectAsState(initial = emptyList())
        ?: remember { mutableStateOf(emptyList()) })

    val connected = privState is PrivilegedServiceState.Connected
    val modifiedAppsCount = remember(records) { records.map { it.packageName }.toSet().size }

    SpatialGlassSurface(cornerRadius = 20.dp, padding = PaddingValues(16.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text("AppOpsNext 应用权限控制", style = MaterialTheme.typography.titleMedium, color = tokens.textPrimary)
                Text(
                    "已完整集成 AppOps 权限控制、修改校验、模板批量套用、权限历史、访问监测与设置守护",
                    style = MaterialTheme.typography.bodySmall,
                    color = tokens.textSecondary
                )
            }
            Spacer(Modifier.width(10.dp))
            StatusChip(
                label = if (connected) "引擎已连接" else "待连接通道",
                color = if (connected) tokens.accentGreen else tokens.accentAmber
            )
        }
        Spacer(Modifier.height(12.dp))
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            SpatialMetricTile("已改应用", "$modifiedAppsCount", "经 AppOps 修改", modifier = Modifier.weight(1f))
            SpatialMetricTile("已改权限", "${records.size}", "含漂移追踪", modifier = Modifier.weight(1f))
            SpatialMetricTile("守护规则", "${guardRules.size}", "自动恢复保护", modifier = Modifier.weight(1f))
            SpatialMetricTile("权限模板", "${templates.size}", "支持新装自动套用", modifier = Modifier.weight(1f))
        }
        Spacer(Modifier.height(12.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            SpatialActionButton(
                text = "打开权限管理 (AppOpsNext)",
                icon = Icons.Rounded.Security,
                accent = tokens.accentCyan,
                onClick = { openToolWindow(context, "appops") }
            )
            if (!connected) {
                SpatialActionButton(
                    text = "启动内置 Shizuku",
                    compact = true,
                    onClick = { openToolWindow(context, "shizuku") }
                )
                SpatialActionButton(
                    text = "连接 ADB",
                    compact = true,
                    onClick = { vm.connectAdb() }
                )
            }
        }
    }
}
