package com.omniquest.app.ui.category

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.SportsEsports
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.StarBorder
import com.omniquest.core.designsystem.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import com.omniquest.core.designsystem.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.omniquest.app.OmniQuestViewModel
import com.omniquest.app.ui.formatSize
import com.omniquest.app.ui.formatSpeed
import com.omniquest.core.designsystem.DangerousConfirmDialog
import com.omniquest.core.designsystem.GlassEmptyState
import com.omniquest.core.designsystem.GlassLoadingState
import com.omniquest.core.designsystem.LocalSpatialTokens
import com.omniquest.core.designsystem.PermissionRequiredCard
import com.omniquest.core.designsystem.SpatialActionButton
import com.omniquest.core.designsystem.SpatialGlassSurface
import com.omniquest.core.designsystem.SpatialMetricTile
import com.omniquest.core.designsystem.SpatialSegmentedPill
import com.omniquest.core.designsystem.SpatialToggleRow
import com.omniquest.core.designsystem.SpatialTokens
import com.omniquest.core.designsystem.StatusChip
import com.omniquest.core.designsystem.UnsupportedCapabilityBanner
import com.omniquest.core.model.AppDisplayType
import com.omniquest.core.model.BackupRecord
import com.omniquest.core.model.DownloadStatus
import com.omniquest.core.model.DownloadTaskItem
import com.omniquest.core.model.InstalledAppInfo
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 应用分类的 4 个补充页面。
 *
 * | 页面 | 数据来源 | 真实动作 |
 * | --- | --- | --- |
 * | [GamesLibraryScreen] | `vm.apps`（Manifest 显示类型 / 分组 / 启动次数） | 启动、收藏、Dock、刷新 |
 * | [DownloadManagerScreen] | `vm.downloadTasks`（DownloadManagerService 真实任务队列） | 入队 / 暂停 / 续传 / 取消 |
 * | [BackupRestoreScreen] | `vm.apps` + `vm.backupRecords`（FileAndBackupService 真实落盘记录） | 备份 |
 * | [AppUsageScreen] | `vm.usageSummary`（UsageStatsManager 查询结果） | 按周期查询、授权、启动应用 |
 *
 * 平台限制（/data/data 私有存档、未授权的使用情况访问）一律用
 * `UnsupportedCapabilityBanner` / `PermissionRequiredCard` 如实说明，不伪造数据。
 */

// ---------------------------------------------------------------------------
// 1. 游戏库
// ---------------------------------------------------------------------------

@Composable
fun GamesLibraryScreen(vm: OmniQuestViewModel) {
    val tokens = LocalSpatialTokens.current
    val apps by vm.apps.collectAsState()
    val loading by vm.appsLoading.collectAsState()
    var filter by remember { mutableIntStateOf(0) }

    val games = remember(apps) {
        apps.filter { isGameCandidate(it) }
            .sortedWith(compareByDescending<InstalledAppInfo> { it.launchCount }.thenBy { it.effectiveLabel })
    }
    val filtered = remember(games, filter) {
        when (filter) {
            1 -> games.filter { it.displayType == AppDisplayType.VR }
            2 -> games.filter { it.displayType == AppDisplayType.MR }
            3 -> games.filter { it.isFavorite }
            4 -> games.filter { it.launchCount >= 3 }
            else -> games
        }
    }

    Column(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        SectionCard(
            title = "游戏库",
            subtitle = "候选来自 Manifest 的 VR/MR 显示类型、分组名与高频启动记录，共 ${games.size} 个",
            trailing = {
                SpatialActionButton(
                    text = "刷新",
                    icon = Icons.Rounded.Refresh,
                    compact = true,
                    onClick = { vm.refreshApps() }
                )
            }
        ) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                SpatialMetricTile(
                    title = "VR",
                    value = "${games.count { it.displayType == AppDisplayType.VR }}",
                    subtitle = "沉浸应用",
                    modifier = Modifier.weight(1f)
                )
                SpatialMetricTile(
                    title = "MR",
                    value = "${games.count { it.displayType == AppDisplayType.MR }}",
                    subtitle = "混合现实",
                    modifier = Modifier.weight(1f)
                )
                SpatialMetricTile(
                    title = "已收藏",
                    value = "${games.count { it.isFavorite }}",
                    subtitle = "常用游戏",
                    modifier = Modifier.weight(1f)
                )
                SpatialMetricTile(
                    title = "已优化",
                    value = "${games.count { it.boundProfileId != null }}",
                    subtitle = "已绑定画质配置",
                    modifier = Modifier.weight(1f)
                )
            }
            Spacer(Modifier.height(10.dp))
            SpatialSegmentedPill(
                options = listOf("全部", "VR", "MR", "收藏", "高频"),
                selectedIndex = filter,
                onSelect = { filter = it }
            )
        }

        when {
            loading -> GlassLoadingState("正在扫描已安装应用的 VR/MR 元数据…")

            filtered.isEmpty() -> GlassEmptyState(
                title = "没有符合条件的游戏",
                subtitle = "当前过滤条件下没有应用；可在「全部应用」中为应用设置分组或显示类型后再回到这里。",
                icon = Icons.Rounded.SportsEsports
            )

            else -> LazyVerticalGrid(
                columns = GridCells.Adaptive(minSize = 280.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                contentPadding = PaddingValues(bottom = 24.dp),
                modifier = Modifier.weight(1f)
            ) {
                items(filtered, key = { it.packageName }) { app ->
                    SpatialGlassSurface(
                        cornerRadius = 22.dp,
                        padding = PaddingValues(14.dp),
                        onClick = { vm.launchApp(app) }
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            StatusChip(app.displayType.label, tokens.textSecondary)
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                if (app.boundProfileId != null) StatusChip("已优化", tokens.accentGreen)
                                if (app.inDock) StatusChip("Dock", tokens.accentBlue)
                                if (!app.isEnabled) StatusChip("已停用", tokens.accentRed)
                            }
                        }
                        Spacer(Modifier.height(12.dp))
                        Text(
                            text = app.effectiveLabel,
                            style = MaterialTheme.typography.titleMedium,
                            color = tokens.textPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = buildString {
                                append(app.groupName.ifBlank { app.originCategory.label })
                                append(" · v${app.versionName}")
                                append(" · ${formatSize(app.apkSizeBytes)}")
                                if (app.launchCount > 0) append(" · 启动 ${app.launchCount} 次")
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = tokens.textTertiary,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                        Spacer(Modifier.height(12.dp))
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            SpatialActionButton(
                                text = "启动",
                                icon = Icons.Rounded.PlayArrow,
                                compact = true,
                                onClick = { vm.launchApp(app) }
                            )
                            SpatialActionButton(
                                text = if (app.isFavorite) "已收藏" else "收藏",
                                icon = if (app.isFavorite) Icons.Rounded.Star else Icons.Rounded.StarBorder,
                                compact = true,
                                onClick = { vm.toggleAppFavorite(app) }
                            )
                            SpatialActionButton(
                                text = if (app.inDock) "移出" else "Dock",
                                compact = true,
                                onClick = { vm.toggleAppDock(app) }
                            )
                        }
                    }
                }
            }
        }
    }
}

// ---------------------------------------------------------------------------
// 2. 下载管理
// ---------------------------------------------------------------------------

@Composable
fun DownloadManagerScreen(vm: OmniQuestViewModel) {
    val tokens = LocalSpatialTokens.current
    val tasks by vm.downloadTasks.collectAsState()
    var url by remember { mutableStateOf("") }
    var expectedSha256 by remember { mutableStateOf("") }
    var autoExtract by remember { mutableStateOf(true) }
    var autoInstall by remember { mutableStateOf(false) }
    var cancelTarget by remember { mutableStateOf<DownloadTaskItem?>(null) }

    val running = tasks.count { it.status == DownloadStatus.RUNNING || it.status == DownloadStatus.QUEUED }
    val completed = tasks.count { it.status == DownloadStatus.COMPLETED }
    val failed = tasks.count { it.status == DownloadStatus.FAILED }
    val totalSpeed = tasks.sumOf { it.speedBytesPerSec }

    CategoryList {
        item {
            SectionCard(
                title = "下载概览",
                subtitle = "DownloadManagerService 的真实任务队列 · 断点续传 · 失败自动重试 2 次"
            ) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    SpatialMetricTile(
                        title = "进行中",
                        value = "$running",
                        subtitle = "排队 / 下载中",
                        modifier = Modifier.weight(1f)
                    )
                    SpatialMetricTile(
                        title = "已完成",
                        value = "$completed",
                        subtitle = "本地文件已落盘",
                        accent = if (completed > 0) tokens.accentGreen else null,
                        modifier = Modifier.weight(1f)
                    )
                    SpatialMetricTile(
                        title = "失败",
                        value = "$failed",
                        subtitle = "可重试",
                        accent = if (failed > 0) tokens.accentRed else null,
                        modifier = Modifier.weight(1f)
                    )
                    SpatialMetricTile(
                        title = "当前速率",
                        value = formatSpeed(totalSpeed),
                        subtitle = "所有任务合计",
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }

        item {
            SectionCard(
                title = "新建下载",
                subtitle = "输入 http(s) 直链，保存到公共下载目录 OmniQuest/ 下；可按开关自动解压、自动安装"
            ) {
                OutlinedTextField(
                    value = url,
                    onValueChange = { url = it },
                    label = { Text("资源直链 (https://…)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = expectedSha256,
                    onValueChange = { expectedSha256 = it.trim().take(64) },
                    label = { Text("SHA-256 校验值（可选）") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(8.dp))
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    SpatialToggleRow(
                        title = "下载后自动解压",
                        subtitle = "支持 zip / 7z / xapk 等归档",
                        checked = autoExtract,
                        onCheckedChange = { autoExtract = it },
                        modifier = Modifier.weight(1f)
                    )
                    SpatialToggleRow(
                        title = "解压后自动安装",
                        subtitle = "静默安装需 ADB 已连接",
                        checked = autoInstall,
                        onCheckedChange = { autoInstall = it },
                        modifier = Modifier.weight(1f)
                    )
                }
                Spacer(Modifier.height(10.dp))
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SpatialActionButton(
                        text = "加入下载队列",
                        accent = tokens.accentBlue,
                        enabled = url.startsWith("http"),
                        onClick = {
                            vm.enqueueDownload(url.trim(), autoExtract, autoInstall, expectedSha256.ifBlank { null })
                        }
                    )
                    SpatialActionButton(
                        text = "暂停全部",
                        compact = true,
                        enabled = tasks.any { it.status == DownloadStatus.RUNNING || it.status == DownloadStatus.QUEUED },
                        onClick = {
                            tasks.filter { it.status == DownloadStatus.RUNNING || it.status == DownloadStatus.QUEUED }
                                .forEach { vm.container.downloadService.pauseTask(it.id) }
                        }
                    )
                    SpatialActionButton(
                        text = "继续全部",
                        compact = true,
                        enabled = tasks.any { it.status == DownloadStatus.PAUSED },
                        onClick = {
                            tasks.filter { it.status == DownloadStatus.PAUSED }
                                .forEach { vm.container.downloadService.startTask(it.id) }
                        }
                    )
                    SpatialActionButton(
                        text = "重试失败",
                        compact = true,
                        enabled = failed > 0,
                        onClick = {
                            tasks.filter { it.status == DownloadStatus.FAILED }
                                .forEach { vm.container.downloadService.startTask(it.id) }
                        }
                    )
                }
            }
        }

        if (tasks.isEmpty()) {
            item {
                GlassEmptyState(
                    title = "暂无下载任务",
                    subtitle = "在上方输入直链加入队列；也可以在「文件 → 下载」中查看同一任务列表。",
                    icon = Icons.Rounded.Apps
                )
            }
        } else {
            items(tasks, key = { it.id }) { task ->
                SectionCard(
                    title = task.title,
                    subtitle = task.url,
                    trailing = { StatusChip(downloadStatusLabel(task.status), downloadStatusColor(task.status, tokens)) }
                ) {
                    if (task.totalBytes > 0) {
                        LinearProgressIndicator(
                            progress = { (task.downloadedBytes.toFloat() / task.totalBytes).coerceIn(0f, 1f) },
                            modifier = Modifier.fillMaxWidth()
                        )
                        Spacer(Modifier.height(8.dp))
                        InfoRow(
                            label = "进度",
                            value = "${formatSize(task.downloadedBytes)} / ${formatSize(task.totalBytes)}" +
                                " (${(task.downloadedBytes * 100 / task.totalBytes.coerceAtLeast(1L))}%)"
                        )
                    } else if (task.status == DownloadStatus.RUNNING) {
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                        Spacer(Modifier.height(8.dp))
                        InfoRow(label = "进度", value = "服务器未返回长度 · 已下载 ${formatSize(task.downloadedBytes)}")
                    } else {
                        InfoRow(label = "进度", value = "已下载 ${formatSize(task.downloadedBytes)}")
                    }
                    InfoRow(label = "速率", value = formatSpeed(task.speedBytesPerSec))
                    InfoRow(label = "保存路径", value = task.destinationPath)
                    InfoRow(
                        label = "自动解压 / 自动安装",
                        value = (if (task.autoExtract) "开" else "关") + " / " + (if (task.autoInstall) "开" else "关")
                    )
                    if (task.retryCount > 0) {
                        InfoRow(label = "重试次数", value = "${task.retryCount}")
                    }
                    task.errorMessage?.let { message ->
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = message,
                            style = MaterialTheme.typography.bodySmall,
                            color = tokens.accentRed
                        )
                    }
                    Spacer(Modifier.height(10.dp))
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        SpatialActionButton(
                            text = "暂停",
                            compact = true,
                            enabled = task.status == DownloadStatus.RUNNING || task.status == DownloadStatus.QUEUED,
                            onClick = { vm.container.downloadService.pauseTask(task.id) }
                        )
                        // startTask 走 HTTP Range 断点续传：只对「有未完成的目标文件」的
                        // PAUSED / FAILED / CANCELLED（文件已被删除，故从头开始）有意义。
                        // COMPLETED 若再次 startTask 会带 Range: bytes=<整文件长> 触发 416，
                        // 因此这里禁用，改由「删除」清掉文件后再继续。
                        SpatialActionButton(
                            text = "继续",
                            compact = true,
                            enabled = task.status == DownloadStatus.PAUSED ||
                                task.status == DownloadStatus.FAILED ||
                                task.status == DownloadStatus.CANCELLED,
                            onClick = { vm.container.downloadService.startTask(task.id) }
                        )
                        SpatialActionButton(
                            text = if (task.status == DownloadStatus.COMPLETED) "删除" else "取消",
                            compact = true,
                            enabled = task.status != DownloadStatus.CANCELLED,
                            onClick = { cancelTarget = task }
                        )
                    }
                }
            }
        }
    }

    cancelTarget?.let { task ->
        DangerousConfirmDialog(
            title = if (task.status == DownloadStatus.COMPLETED) "确认删除已下载文件？" else "确认取消下载？",
            message = "任务：${task.title}\n将删除本地文件：${task.destinationPath}\n该操作不可恢复。",
            confirmLabel = "删除文件",
            onConfirm = {
                vm.container.downloadService.cancelTask(task.id)
                cancelTarget = null
            },
            onDismiss = { cancelTarget = null }
        )
    }
}

// ---------------------------------------------------------------------------
// 3. 备份与恢复
// ---------------------------------------------------------------------------

@Composable
fun BackupRestoreScreen(vm: OmniQuestViewModel) {
    val tokens = LocalSpatialTokens.current
    val apps by vm.apps.collectAsState()
    val records by vm.backupRecords.collectAsState()
    var query by remember { mutableStateOf("") }
    var restoreTarget by remember { mutableStateOf<BackupRecord?>(null) }
    restoreTarget?.let { record ->
        DangerousConfirmDialog(
            "从备份重新安装应用？",
            "将校验备份并提交 ${record.appLabel} 的 APK 及归档内 OBB。安装可能更新现有应用。画质配置和私有存档不在本次恢复范围。",
            onConfirm = { vm.restoreBackupPackage(record); restoreTarget = null },
            onDismiss = { restoreTarget = null }
        )
    }


    val userApps = remember(apps) { apps.filter { !it.isSystemApp } }
    val candidates = remember(userApps, query) {
        userApps.filter { app ->
            query.isBlank() || app.effectiveLabel.contains(query, true) || app.packageName.contains(query, true)
        }
    }
    val sandboxNote = records.firstOrNull()?.sandboxLimitationNote
        ?: "Android 沙盒限制访问其他应用的私有存档。备份所含内容以各条记录为准。"

    CategoryList {
        item {
            UnsupportedCapabilityBanner(
                title = "游戏私有存档 (/data/data) 无法备份 · 已如实标注",
                reason = sandboxNote
            )
        }

        item {
            SectionCard(title = "备份概览", subtitle = "记录来自 FileAndBackupService 的真实落盘结果，写入本地数据库") {
                InfoRow(label = "可备份应用", value = "${userApps.size} 个（非系统应用）")
                InfoRow(label = "备份记录", value = "${records.size} 条")
                InfoRow(
                    label = "备份总占用",
                    value = formatSize(records.sumOf { it.totalSizeBytes })
                )
                InfoRow(
                    label = "最近备份",
                    value = records.maxByOrNull { it.createdAtMs }?.let { formatDateTimeMs(it.createdAtMs) } ?: "—"
                )
            }
        }

        item {
            SectionCard(
                title = "选择应用备份",
                subtitle = "备份 APK + OBB + 已绑定的画质配置；压缩为 zip 存放到 Documents/OmniQuest/Backups/",
                trailing = {
                    SpatialActionButton(
                        text = "刷新",
                        icon = Icons.Rounded.Refresh,
                        compact = true,
                        onClick = { vm.refreshApps() }
                    )
                }
            ) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    label = { Text("搜索应用名称或包名") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(8.dp))
                if (candidates.isEmpty()) {
                    Text(
                        text = if (userApps.isEmpty()) "未扫描到非系统应用，请先刷新应用列表。" else "没有匹配的应用。",
                        style = MaterialTheme.typography.bodyMedium,
                        color = tokens.textSecondary
                    )
                } else {
                    candidates.take(30).forEach { app ->
                        IconValueRow(
                            icon = Icons.Rounded.Apps,
                            title = app.effectiveLabel,
                            subtitle = "${app.packageName} · v${app.versionName} · ${formatSize(app.apkSizeBytes)}",
                            trailing = {
                                SpatialActionButton(
                                    text = "备份",
                                    compact = true,
                                    onClick = { vm.backupApp(app) }
                                )
                            }
                        )
                    }
                    if (candidates.size > 30) {
                        Text(
                            text = "共 ${candidates.size} 个匹配，仅显示前 30 个；请输入关键词缩小范围。",
                            style = MaterialTheme.typography.bodySmall,
                            color = tokens.textTertiary
                        )
                    }
                }
            }
        }

        if (records.isEmpty()) {
            item {
                GlassEmptyState(
                    title = "暂无备份记录",
                    subtitle = "在上方选择应用执行备份；项目会真实复制 APK/OBB 并压缩，随后出现记录。",
                    icon = Icons.Rounded.Apps
                )
            }
        } else {
            items(records, key = { it.id }) { record ->
                BackupRecordCard(record, onRestore = { restoreTarget = record })
            }
        }
    }
}

@Composable
private fun BackupRecordCard(record: BackupRecord, onRestore: () -> Unit) {
    val tokens = LocalSpatialTokens.current
    SectionCard(
        title = "${record.appLabel} · v${record.versionName}",
        subtitle = formatDateTimeMs(record.createdAtMs),
        trailing = { StatusChip(formatSize(record.totalSizeBytes), tokens.textSecondary) }
    ) {
        InfoRow(label = "包名", value = record.packageName)
        InfoRow(
            label = "APK / OBB",
            value = "${if (record.backedUpApk) "✓ 已备份" else "✗ 缺失"} / ${if (record.backedUpObb) "✓ 已备份" else "✗ 无"}"
        )
        InfoRow(label = "外部数据", value = if (record.backedUpExternalData) "✓ 已备份" else "✗ 未包含")
        InfoRow(label = "画质配置", value = if (record.backedUpProfile) "✓ 已导出至归档" else "✗ 无绑定配置")
        InfoRow(label = "私有存档", value = if (record.privateDataSandboxBlocked) "✗ 沙盒限制" else "✓ 可读")
        InfoRow(
            label = "SHA-256",
            value = record.sha256.takeIf { it.length == 64 } ?: "无完整校验值"
        )
        if (record.backedUpApk && record.sha256.length == 64) {
            SpatialActionButton("重新安装应用", onClick = onRestore, compact = true)
        }
        Spacer(Modifier.height(4.dp))
        Text(
            text = record.backupDirPath,
            style = MaterialTheme.typography.bodySmall,
            color = tokens.textTertiary,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
        Spacer(Modifier.height(6.dp))
        Text(
            text = record.sandboxLimitationNote,
            style = MaterialTheme.typography.bodySmall,
            color = tokens.textTertiary
        )
    }
}

// ---------------------------------------------------------------------------
// 4. 应用使用记录
// ---------------------------------------------------------------------------

@Composable
fun AppUsageScreen(vm: OmniQuestViewModel) {
    val tokens = LocalSpatialTokens.current
    val usage by vm.usageSummary.collectAsState()
    val perms by vm.permissions.collectAsState()
    val apps by vm.apps.collectAsState()
    val granted = perms.firstOrNull { it.key == "usage_stats" }?.granted ?: false

    // 系统 UsageStatsManager 只给出时长与最近使用时间，不提供区间启动次数；
    // 这里改用 OmniQuest 自己在本地记录的累计启动次数（appCustomMeta.launchCount），并如实标注来源。
    val localLaunchTotal = apps.sumOf { it.launchCount }
    val topEntry = usage.appUsageRanking.maxByOrNull { it.durationMs }

    CategoryList {
        item {
            SectionCard(title = "统计周期", subtitle = "查询 UsageStatsManager 的真实前台使用记录，不缓存也不估算") {
                // 选中项按天数反推，可从其它页面（如「文件 → 使用统计」用 "近 365 天" 标签）
                // 进入本页时仍然对齐，不会出现「选中今日却显示一年数据」的错觉。
                val currentDays = periodDaysFromLabel(usage.periodLabel)
                SpatialSegmentedPill(
                    options = usagePeriods.map { it.second },
                    selectedIndex = usagePeriods.indexOfFirst { it.first == currentDays }.coerceAtLeast(0),
                    onSelect = { index ->
                        val (days, label) = usagePeriods[index]
                        vm.loadUsageStats(days, label)
                    }
                )
                Spacer(Modifier.height(10.dp))
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SpatialActionButton(
                        text = "重新查询",
                        icon = Icons.Rounded.Refresh,
                        compact = true,
                        onClick = {
                            val days = periodDaysFromLabel(usage.periodLabel)
                            vm.loadUsageStats(days, labelForPeriodDays(days))
                        }
                    )
                    SpatialActionButton(
                        text = if (granted) "管理使用情况权限" else "前往授权",
                        compact = true,
                        onClick = { vm.openPermission("usage_stats") }
                    )
                }
            }
        }

        if (!granted) {
            item {
                PermissionRequiredCard(
                    title = "需要「使用情况访问权限」",
                    description = "Android 要求用户在系统设置中手动授予该权限后，才能读取各应用的前台使用时长与最近使用时间。未授权时本页不会显示任何伪造数据；启动次数取自 OmniQuest 自己的本地记录。",
                    actionLabel = "前往授权",
                    onGrantClick = { vm.openPermission("usage_stats") },
                    isAdbRequirement = false
                )
            }
        }

        item {
            SectionCard(
                title = "${usage.periodLabel} 总览",
                subtitle = if (granted) "数据来自系统 UsageStatsManager" else "授予权限后显示真实数据"
            ) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    SpatialMetricTile(
                        title = "总使用时长",
                        value = formatDurationMs(usage.totalDurationMs),
                        subtitle = usage.periodLabel,
                        modifier = Modifier.weight(1f)
                    )
                    SpatialMetricTile(
                        title = "有记录应用",
                        value = "${usage.appUsageRanking.size}",
                        subtitle = "至少前台使用一次",
                        modifier = Modifier.weight(1f)
                    )
                }
                Spacer(Modifier.height(12.dp))
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    SpatialMetricTile(
                        title = "本地记录启动",
                        value = "$localLaunchTotal",
                        subtitle = "OmniQuest 累计（非系统统计）",
                        modifier = Modifier.weight(1f)
                    )
                    SpatialMetricTile(
                        title = "使用最多",
                        value = topEntry?.label?.take(8) ?: "—",
                        subtitle = topEntry?.let { formatDurationMs(it.durationMs) } ?: "暂无记录",
                        accent = topEntry?.let { tokens.accentCyan },
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }

        if (usage.appUsageRanking.isEmpty()) {
            item {
                GlassEmptyState(
                    title = if (granted) "该周期没有使用记录" else "尚未授予使用情况访问权限",
                    subtitle = if (granted) "系统 UsageStats 在该区间内没有返回任何应用记录，可切换周期再查询。" else "授权后这里会显示真实的应用使用排行。",
                    icon = Icons.Rounded.Apps
                )
            }
        } else {
            items(usage.appUsageRanking, key = { it.packageName }) { entry ->
                val installed = apps.firstOrNull { it.packageName == entry.packageName }
                val ratio = (entry.durationMs.toFloat() / usage.appUsageRanking.first().durationMs.coerceAtLeast(1L))
                    .coerceIn(0f, 1f)
                SpatialGlassSurface(cornerRadius = 18.dp, padding = PaddingValues(14.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = entry.label.ifBlank { entry.packageName },
                                style = MaterialTheme.typography.titleMedium,
                                color = tokens.textPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = buildString {
                                    append(entry.packageName)
                                    append(" · 最近 ")
                                    append(formatDateTimeMs(entry.lastUsedMs))
                                    val localLaunches = installed?.launchCount ?: 0
                                    if (localLaunches > 0) append(" · 本地启动 $localLaunches 次")
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = tokens.textTertiary,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            StatusChip(formatDurationMs(entry.durationMs), tokens.textSecondary)
                            SpatialActionButton(
                                text = "启动",
                                icon = Icons.Rounded.PlayArrow,
                                compact = true,
                                enabled = installed != null,
                                onClick = {
                                    if (installed != null) {
                                        vm.launchApp(installed)
                                    } else {
                                        vm.showNotice("${entry.label} 当前未安装，无法启动")
                                    }
                                }
                            )
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    LinearProgressIndicator(progress = { ratio }, modifier = Modifier.fillMaxWidth())
                }
            }
        }
    }
}

// ---------------------------------------------------------------------------
// file-local helpers
// ---------------------------------------------------------------------------

/** 统计周期选项（天数 → 展示标签），与 `ToolScreens` 的使用统计保持同一套天数。 */
private val usagePeriods: List<Pair<Int, String>> = listOf(
    1 to "今日",
    7 to "近 7 天",
    30 to "近 30 天",
    365 to "近一年"
)

/** 由 `UsageSummary.periodLabel` 反推天数；未知标签按默认 7 天处理。 */
private fun periodDaysFromLabel(label: String): Int = when (label) {
    "今日" -> 1
    "近 30 天" -> 30
    "近一年", "近 365 天", "近一年（365 天）" -> 365
    else -> 7
}

/** 天数 → 展示标签，用于「重新查询」按钮保持标签一致。 */
private fun labelForPeriodDays(days: Int): String =
    usagePeriods.firstOrNull { it.first == days }?.second ?: "近 7 天"

/**
 * 游戏候选判定（Quest 上没有公开的「游戏」分类字段，只能组合现有真实属性）：
 * 1. Manifest 声明了 VR / MR 显示类型（`com.oculus.vr.focusaware` 等，见 AppInventory 服务）；
 * 2. 用户分组名包含「游戏 / game」；
 * 3. 启动次数 ≥ 3 的高频应用。
 */
private fun isGameCandidate(app: InstalledAppInfo): Boolean {
    if (app.displayType != AppDisplayType.FLAT_2D) return true
    if (app.groupName.contains("游戏", ignoreCase = true)) return true
    if (app.groupName.contains("game", ignoreCase = true)) return true
    return app.launchCount >= 3
}

private fun downloadStatusLabel(status: DownloadStatus): String = when (status) {
    DownloadStatus.QUEUED -> "排队中"
    DownloadStatus.RUNNING -> "下载中"
    DownloadStatus.PAUSED -> "已暂停"
    DownloadStatus.COMPLETED -> "已完成"
    DownloadStatus.FAILED -> "失败"
    DownloadStatus.CANCELLED -> "已取消"
}

private fun downloadStatusColor(
    status: DownloadStatus,
    tokens: SpatialTokens
): Color = when (status) {
    DownloadStatus.RUNNING, DownloadStatus.QUEUED -> tokens.accentBlue
    DownloadStatus.COMPLETED -> tokens.accentGreen
    DownloadStatus.FAILED -> tokens.accentRed
    DownloadStatus.PAUSED -> tokens.accentAmber
    DownloadStatus.CANCELLED -> tokens.textSecondary
}

private fun formatDateTimeMs(ms: Long): String {
    if (ms <= 0L) return "—"
    return SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(Date(ms))
}

private fun formatDurationMs(ms: Long): String {
    val totalMinutes = ms / 60_000
    if (totalMinutes <= 0) return "0 分钟"
    val hours = totalMinutes / 60
    val minutes = totalMinutes % 60
    return if (hours > 0) "${hours}h ${minutes}m" else "${minutes} 分钟"
}
