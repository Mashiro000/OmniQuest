package com.omniquest.app.ui.cleaner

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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.RestoreFromTrash
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.omniquest.app.ui.CleanActionBtn
import com.omniquest.app.ui.MasterDetailNavItem
import com.omniquest.app.ui.SpatialMasterDetailShell
import com.omniquest.app.ui.SpatialSubPageTopBar
import com.omniquest.app.ui.formatCleanerBytes
import com.omniquest.core.designsystem.SpatialSliderRow
import com.omniquest.core.designsystem.XrSwitch

/**
 * 清理历史、忽略名单与可选回收站（对应提示词第 14 节）。
 */
@Composable
internal fun CleanerHistoryHubView(
    history: List<CleanHistoryUi>,
    ignoreEntries: List<IgnoreEntryUi>,
    trashEntries: List<TrashEntryUi>,
    trashRetentionIndex: Int,
    initialTab: Int = 0,
    embedded: Boolean = false,
    onChangeTrashRetention: (Int) -> Unit,
    onAddDirectory: (String) -> Boolean,
    onRemoveIgnore: (String) -> Unit,
    onRestoreTrash: (String) -> Unit,
    onEmptyTrash: () -> Unit,
    onNotice: (String) -> Unit,
    onBack: () -> Unit
) {
    var confirmEmpty by remember { mutableStateOf(false) }
    var addFolder by remember { mutableStateOf(false) }
    var folder by remember { mutableStateOf("/sdcard/Download/") }
    var activeTab by remember(initialTab) { mutableIntStateOf(initialTab) } // 0=清理历史, 1=忽略名单, 2=回收站
    var ignoreFilter by remember { mutableStateOf("全部") }

    @Composable
    fun HubContent() {
        Column(modifier = Modifier.fillMaxSize()) {
            when (activeTab) {
            // Tab 0: 清理历史
            0 -> {
                Column(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text("清理历史", color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
                        Text("仅保存在本机，记录每次清理的项数、实际释放空间与可用空间变化。", color = Color.White.copy(alpha = 0.56f), fontSize = 12.sp)
                    }
                    if (history.isEmpty()) {
                        Box(modifier = Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                            Text("暂无清理记录", color = Color.White.copy(alpha = 0.54f), fontSize = 13.5.sp)
                        }
                    } else {
                        LazyColumn(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            items(history, key = { it.id }) { rec ->
                                Row(
                                    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).padding(horizontal = 10.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                                ) {
                                    Icon(Icons.Rounded.History, contentDescription = null, tint = CleanerAccentGreen, modifier = Modifier.size(20.dp))
                                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                        Text("${rec.timestamp} · 处理 ${rec.deletedCount} 项（${rec.appsAffected} 应用）", color = Color.White.copy(alpha = 0.95f), fontSize = 13.5.sp, fontWeight = FontWeight.Medium)
                                        val sub = buildList {
                                            if (rec.categories.isNotEmpty()) add(rec.categories.joinToString(" / "))
                                            if (rec.skippedCount > 0) add("跳过 ${rec.skippedCount}")
                                            if (rec.failedCount > 0) add("失败 ${rec.failedCount}")
                                            rec.failureReason?.let { add(it) }
                                        }.joinToString(" · ")
                                        Text(sub.ifBlank { "执行完成" }, color = Color.White.copy(alpha = 0.48f), fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                    Column(horizontalAlignment = Alignment.End) {
                                        Text(formatCleanerBytes(rec.deletedBytes), color = Color.White.copy(alpha = 0.88f), fontSize = 13.sp, fontWeight = FontWeight.Medium)
                                        Text("空间 ${if (rec.freeSpaceDeltaBytes < 0) "−" else "+"}${formatCleanerBytes(kotlin.math.abs(rec.freeSpaceDeltaBytes))}", color = Color.White.copy(alpha = 0.50f), fontSize = 11.sp)
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // Tab 1: 忽略名单与保护列表
            1 -> {
                val scopes = listOf("全部", "应用", "目录", "文件", "规则")
                val filteredIgnore = remember(ignoreEntries, ignoreFilter) {
                    if (ignoreFilter == "全部") ignoreEntries else ignoreEntries.filter { it.scopeType == ignoreFilter }
                }
                Column(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Text("忽略名单", color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
                            Text("优先级：内置强制保护 > 用户忽略名单 > 活跃任务 > 规则与 AI 建议。", color = Color.White.copy(alpha = 0.56f), fontSize = 12.sp)
                        }
                        CleanActionBtn("添加目录", primary = false) { addFolder = true }
                    }
                    Row(
                        modifier = Modifier.clip(RoundedCornerShape(9.dp)).background(Color.White.copy(alpha = 0.06f)).padding(3.dp),
                        horizontalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        scopes.forEach { s ->
                            val active = ignoreFilter == s
                            Box(
                                modifier = Modifier.clip(RoundedCornerShape(7.dp))
                                    .background(if (active) Color.White.copy(alpha = 0.16f) else Color.Transparent)
                                    .clickable { ignoreFilter = s }.padding(horizontal = 10.dp, vertical = 5.dp)
                            ) {
                                Text(s, color = Color.White.copy(alpha = if (active) 0.96f else 0.64f), fontSize = 11.5.sp)
                            }
                        }
                    }
                    LazyColumn(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        items(filteredIgnore, key = { it.id }) { entry ->
                            Row(
                                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).padding(horizontal = 10.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                Icon(if (entry.isBuiltInMandatory) Icons.Rounded.Lock else Icons.Rounded.Shield, contentDescription = null, tint = if (entry.isBuiltInMandatory) CleanerAccentRed else CleanerAccentCyan, modifier = Modifier.size(19.dp))
                                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text(entry.targetName, color = Color.White.copy(alpha = 0.95f), fontSize = 13.5.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text("${entry.scopeType} · ${entry.targetPathOrId} · ${entry.addedAt}", color = Color.White.copy(alpha = 0.48f), fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                                if (entry.isBuiltInMandatory) {
                                    Text("内置保护", color = Color.White.copy(alpha = 0.46f), fontSize = 11.5.sp)
                                } else {
                                    CleanActionBtn("取消保护") { onRemoveIgnore(entry.id) }
                                }
                            }
                        }
                    }
                }
            }

            // Tab 2: 可选回收站
            else -> {
                val trashSize = remember(trashEntries) { trashEntries.sumOf { it.sizeBytes } }
                Column(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Text("回收站 · ${formatCleanerBytes(trashSize)}", color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
                            Text("移入回收站的文件尚未释放可用空间，需清空后才会真正释放。", color = Color.White.copy(alpha = 0.56f), fontSize = 12.sp)
                        }
                        CleanActionBtn("清空回收站", primary = trashEntries.isNotEmpty(), enabled = trashEntries.isNotEmpty()) { confirmEmpty = true }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("保留时长：", color = Color.White.copy(alpha = 0.56f), fontSize = 12.sp)
                        Row(
                            modifier = Modifier.clip(RoundedCornerShape(9.dp)).background(Color.White.copy(alpha = 0.06f)).padding(3.dp),
                            horizontalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            listOf("7 天", "14 天", "30 天").forEachIndexed { idx, label ->
                                val active = trashRetentionIndex == idx
                                Box(
                                    modifier = Modifier.clip(RoundedCornerShape(7.dp))
                                        .background(if (active) Color.White.copy(alpha = 0.16f) else Color.Transparent)
                                        .clickable { onChangeTrashRetention(idx) }.padding(horizontal = 10.dp, vertical = 5.dp)
                                ) {
                                    Text(label, color = Color.White.copy(alpha = if (active) 0.96f else 0.64f), fontSize = 11.5.sp)
                                }
                            }
                        }
                    }
                    if (trashEntries.isEmpty()) {
                        Box(modifier = Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                            Text("回收站为空", color = Color.White.copy(alpha = 0.54f), fontSize = 13.5.sp)
                        }
                    } else {
                        LazyColumn(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            items(trashEntries, key = { it.id }) { item ->
                                Row(
                                    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).padding(horizontal = 10.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                                ) {
                                    Icon(Icons.Rounded.RestoreFromTrash, contentDescription = null, tint = CleanerAccentAmber, modifier = Modifier.size(20.dp))
                                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                        Text(item.name, color = Color.White.copy(alpha = 0.95f), fontSize = 13.5.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        Text("${item.deletedAt} · ${item.originalPath}", color = Color.White.copy(alpha = 0.48f), fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                    Text(formatCleanerBytes(item.sizeBytes), color = Color.White.copy(alpha = 0.88f), fontSize = 13.sp, fontWeight = FontWeight.Medium)
                                    CleanActionBtn("恢复") { onRestoreTrash(item.id) }
                                }
                            }
                        }
                    }
                }
            }
        }
        }
    }

    if (embedded) {
        HubContent()
    } else {
        val navItems = remember(history.size, ignoreEntries.size, trashEntries.size) {
            listOf(
                MasterDetailNavItem("history", "清理历史", Icons.Rounded.History, "${history.size}"),
                MasterDetailNavItem("ignore", "忽略名单", Icons.Rounded.Shield, "${ignoreEntries.size}"),
                MasterDetailNavItem("trash", "回收站", Icons.Rounded.DeleteSweep, "${trashEntries.size}")
            )
        }
        val selectedNav = when (activeTab) {
            1 -> "ignore"
            2 -> "trash"
            else -> "history"
        }
        SpatialMasterDetailShell(
            sectionTitle = "清理记录与回收站",
            backLabel = "返回清理工具",
            onBack = onBack,
            navItems = navItems,
            selectedId = selectedNav,
            onSelectNav = { id ->
                activeTab = when (id) {
                    "ignore" -> 1
                    "trash" -> 2
                    else -> 0
                }
            }
        ) {
            HubContent()
        }
    }
    if (confirmEmpty) CleanerModalOverlay("永久清空回收站？",onDismiss={ confirmEmpty=false },footer={
        CleanActionBtn("取消") { confirmEmpty=false }
        CleanActionBtn("永久删除",primary=true) { confirmEmpty=false; onEmptyTrash() }
    }) { Text("清空后无法恢复这 ${trashEntries.size} 项。",color=Color.White) }
    if (addFolder) CleanerModalOverlay("添加忽略目录",onDismiss={ addFolder=false },footer={
        CleanActionBtn("取消") { addFolder=false }
        CleanActionBtn("添加",primary=true) {
            if (onAddDirectory(folder)) addFolder=false else onNotice("请输入可访问的共享存储目录")
        }
    }) {
        com.omniquest.core.designsystem.SpatialTextField(value=folder,onValueChange={folder=it},
            placeholder="/sdcard/Download/…",modifier=Modifier.fillMaxWidth())
    }

}

/**
 * 清理设置与自动管理页（对应提示词第 14 节）。
 */
@Composable
internal fun CleanerSettingsView(
    settings: CleanerSettingsUi,
    shizukuConnected: Boolean,
    embedded: Boolean = false,
    onUpdateSettings: (CleanerSettingsUi) -> Unit,
    onBack: () -> Unit
) {
    Column(modifier = Modifier.fillMaxSize()) {
        if (!embedded) {
            SpatialSubPageTopBar(
                title = "清理设置与自动管理",
                backLabel = "返回",
                onBack = onBack
            )
        }

        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // 1. Shizuku 增强扫描能力检测
            CleanerGlassCard(strong = true, cornerRadius = 16.dp, padding = 16.dp) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column {
                        Text("Shizuku 增强扫描权限状态", color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                        Text(
                            "自动复用 OmniQuest 内置 Shizuku 连接，无需重复配对或手动授权",
                            color = Color.White.copy(alpha = 0.62f),
                            fontSize = 12.sp
                        )
                    }
                    CleanerBadge(
                        text = if (shizukuConnected) "已自动接管" else "未连接（安全降级）",
                        color = if (shizukuConnected) CleanerAccentGreen else CleanerAccentAmber
                    )
                }
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    CleanerBadge("Android/data: ${if (shizukuConnected) "按实际访问结果" else "受限"}", if (shizukuConnected) CleanerAccentGreen else CleanerAccentAmber)
                    CleanerBadge("Android/obb: ${if (shizukuConnected) "按实际访问结果" else "受限"}", if (shizukuConnected) CleanerAccentGreen else CleanerAccentAmber)
                    CleanerBadge("系统缓存回收: ${if (shizukuConnected) "可用" else "不可用"}", if (shizukuConnected) CleanerAccentGreen else CleanerAccentAmber)
                    CleanerBadge("安装清单：扫描时核验", CleanerAccentGreen)
                }
            }

            // 2. 自动管理与提醒
            CleanerGlassCard(cornerRadius = 16.dp, padding = 16.dp) {
                Text("自动化扫描与空间提醒", color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(8.dp))

                SettingSwitchItem(
                    title = "VR 游戏运行中静默免打扰",
                    subtitle = "定期扫描与提醒仅在设备空闲时运行，重复文件比对由你手动启动",
                    checked = settings.vrGamingDndEnabled,
                    onCheckedChange = { onUpdateSettings(settings.copy(vrGamingDndEnabled = it)) }
                )

                SettingSwitchItem(
                    title = "定期自动垃圾扫描",
                    subtitle = "仅扫描并生成结果摘要，默认不自动删除文件",
                    checked = settings.scheduledScanEnabled,
                    onCheckedChange = { onUpdateSettings(settings.copy(scheduledScanEnabled = it)) }
                )
                if (settings.scheduledScanEnabled) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("扫描周期", color = Color.White.copy(alpha = 0.72f), fontSize = 12.sp)
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            listOf("每天", "每 3 天", "每周").forEachIndexed { idx, label ->
                                CleanerFilterChip(label, settings.scanIntervalIndex == idx, onClick = {
                                    onUpdateSettings(settings.copy(scanIntervalIndex = idx))
                                })
                            }
                        }
                    }
                }

                SettingSwitchItem(
                    title = "低存储空间提醒",
                    subtitle = "当头显剩余空间低于设定阈值时发送通知提醒",
                    checked = settings.lowSpaceAlertEnabled,
                    onCheckedChange = { onUpdateSettings(settings.copy(lowSpaceAlertEnabled = it)) }
                )
                if (settings.lowSpaceAlertEnabled) {
                    SpatialSliderRow(
                        title = "低空间提醒阈值",
                        valueLabel = "低于 ${settings.lowSpaceThresholdGb.toInt()} GB",
                        value = settings.lowSpaceThresholdGb,
                        valueRange = 5f..30f,
                        onValueChange = { onUpdateSettings(settings.copy(lowSpaceThresholdGb = it)) }
                    )
                }

                SettingSwitchItem(
                    title = "垃圾容量达到阈值提醒",
                    subtitle = "当发现的可安全清理垃圾超过阈值时提醒清理",
                    checked = settings.junkThresholdAlertEnabled,
                    onCheckedChange = { onUpdateSettings(settings.copy(junkThresholdAlertEnabled = it)) }
                )
                if (settings.junkThresholdAlertEnabled) {
                    SpatialSliderRow(
                        title = "垃圾容量提醒阈值",
                        valueLabel = "超过 %.1f GB".format(settings.junkThresholdGb),
                        value = settings.junkThresholdGb,
                        valueRange = 1f..10f,
                        onValueChange = { onUpdateSettings(settings.copy(junkThresholdGb = it)) }
                    )
                }

                SettingSwitchItem(
                    title = "自动检查并更新在线规则",
                    subtitle = "在 Wi-Fi 环境下自动校验签名并原子更新清理规则库",
                    checked = settings.autoUpdateRulesEnabled,
                    onCheckedChange = { onUpdateSettings(settings.copy(autoUpdateRulesEnabled = it)) }
                )

                SettingSwitchItem(
                    title = "扫描后自动 AI 分析疑难项目",
                    subtitle = "对规则未覆盖的未知文件自动提交脱敏元数据请求",
                    checked = settings.autoAiAnalyzeEnabled,
                    onCheckedChange = { onUpdateSettings(settings.copy(autoAiAnalyzeEnabled = it)) }
                )

                SettingSwitchItem(
                    title = "可信低风险缓存自动维护（默认关闭）",
                    subtitle = "仅自动处理 OmniQuest 自身过期的外部缓存，不自动清理其他应用",
                    checked = settings.autoSafeCacheMaintenance,
                    onCheckedChange = { onUpdateSettings(settings.copy(autoSafeCacheMaintenance = it)) }
                )
            }

            // 3. 执行与保留策略
            CleanerGlassCard(cornerRadius = 16.dp, padding = 16.dp) {
                Text("删除安全与保留策略", color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(8.dp))

                SettingSwitchItem(
                    title = "普通文件优先移入回收站",
                    subtitle = "支持可恢复的普通文件先移入回收站，清空前不虚报已释放空间",
                    checked = settings.useRecycleBin,
                    onCheckedChange = { onUpdateSettings(settings.copy(useRecycleBin = it)) }
                )

                Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically) {
                    Column {
                        Text("缓存保留期限", color = Color.White, fontSize = 14.sp)
                        Text(
                            if (settings.cacheRetentionHours == 0) "默认不限期限（仅 10 分钟写入保护）。选 24 小时更保守。"
                            else "在 10 分钟写入保护之外，${settings.cacheRetentionHours} 小时内的缓存仅供复核。",
                            color = Color.White.copy(alpha = 0.65f), fontSize = 11.sp
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf(0, 6, 24, 72, 168).forEach { hours ->
                            CleanerFilterChip(
                                when (hours) { 0 -> "默认"; 6 -> "6 小时"; else -> "${hours / 24} 天" },
                                settings.cacheRetentionHours == hours, onClick = {
                                onUpdateSettings(settings.copy(cacheRetentionHours = hours))
                            })
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column {
                        Text("日志保留策略", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                        Text("默认保留近期日志，避免误删用于故障排查的重要诊断记录", color = Color.White.copy(alpha = 0.58f), fontSize = 11.sp)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf("近 3 天", "近 7 天", "近 14 天").forEachIndexed { idx, label ->
                            CleanerFilterChip(label, settings.logRetentionIndex == idx, onClick = {
                                onUpdateSettings(settings.copy(logRetentionIndex = idx))
                            })
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SettingSwitchItem(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 7.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title, color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Medium)
            Text(subtitle, color = Color.White.copy(alpha = 0.58f), fontSize = 11.sp, lineHeight = 16.sp)
        }
        XrSwitch(checked = checked, onCheckedChange = onCheckedChange)
    }
}
