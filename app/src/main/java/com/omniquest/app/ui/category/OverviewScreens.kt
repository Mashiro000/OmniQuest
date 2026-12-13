package com.omniquest.app.ui.category

import com.omniquest.core.model.cpuUsageLabel
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.BarChart
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.CleaningServices
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material.icons.rounded.Screenshot
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.Storage
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import com.omniquest.app.OmniQuestViewModel
import com.omniquest.core.designsystem.CapabilityBadge
import com.omniquest.core.designsystem.LocalSpatialTokens
import com.omniquest.core.designsystem.SpatialActionButton
import com.omniquest.core.designsystem.SpatialGlassSurface
import com.omniquest.core.designsystem.SpatialMetricTile
import com.omniquest.core.designsystem.StatusChip
import com.omniquest.core.model.AdbConnectionState
import com.omniquest.app.ui.formatSize
import com.omniquest.app.ui.formatSpeed
import com.omniquest.app.ui.formatUptime

/**
 * 概览 → 设备状态。
 *
 * 全部数值来自 `RealTelemetryCollector` 的真实采样，没有模拟数据；ADB 未连接时
 * 明确标注哪些字段因此不可用，而不是伪造数字。
 */
@Composable
fun DeviceStatusScreen(vm: OmniQuestViewModel) {
    val tokens = LocalSpatialTokens.current
    val t by vm.telemetry.collectAsState()
    val info = vm.staticInfo
    val adb by vm.adbState.collectAsState()
    val caps by vm.capabilities.collectAsState()

    CategoryList {
        item {
            SectionCard(title = "头显状态", subtitle = "每 ${(t.timestampMs > 0).let { _ -> 1500 }} ms 采样一次的真实读数") {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    SpatialMetricTile(
                        title = "电量",
                        value = "${t.batteryPercent}%",
                        subtitle = if (t.isCharging) "充电中 · ${t.chargeSource}" else "放电中",
                        modifier = Modifier.weight(1f)
                    )
                    SpatialMetricTile(
                        title = "电池温度",
                        value = "%.1f °C".format(t.batteryTempC),
                        subtitle = "电压 ${t.batteryVoltageMv} mV",
                        modifier = Modifier.weight(1f)
                    )
                    SpatialMetricTile(
                        title = "SOC 温度",
                        value = "%.1f °C".format(t.socTempC),
                        subtitle = t.thermalStatusLabel,
                        modifier = Modifier.weight(1f)
                    )
                }
                Row(modifier = Modifier.fillMaxWidth().padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    SpatialMetricTile(
                        title = "剩余可用",
                        value = t.estimatedRemainingMinutes?.let { "${it / 60}h ${it % 60}m" } ?: "—",
                        subtitle = "系统估算",
                        modifier = Modifier.weight(1f)
                    )
                    SpatialMetricTile(
                        title = "手柄电量",
                        value = "${t.leftController.batteryPercent ?: "—"}% / ${t.rightController.batteryPercent ?: "—"}%",
                        subtitle = "左 / 右",
                        modifier = Modifier.weight(1f)
                    )
                    SpatialMetricTile(
                        title = "运行时间",
                        value = formatUptime(t.uptimeSeconds),
                        subtitle = "自上次启动",
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }

        item {
            SectionCard(title = "计算与内存", subtitle = "CPU / GPU 使用率需 ADB 或系统接口权限") {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    SpatialMetricTile(title = "CPU", value = "${t.cpuUsageLabel}", subtitle = "${t.cpuFreqMhz} MHz · level ${t.cpuLevel ?: "—"}", modifier = Modifier.weight(1f))
                    SpatialMetricTile(title = "GPU", value = t.gpuUsagePercent?.let { "$it%" } ?: "—", subtitle = t.gpuFreqMhz?.let { "$it MHz" } ?: "需要 ADB", modifier = Modifier.weight(1f))
                    SpatialMetricTile(title = "内存", value = formatSize(t.ramUsedBytes), subtitle = "共 ${formatSize(t.ramTotalBytes)}", modifier = Modifier.weight(1f))
                }
                Row(modifier = Modifier.fillMaxWidth().padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    SpatialMetricTile(title = "存储", value = formatSize(t.storageUsedBytes), subtitle = "共 ${formatSize(t.storageTotalBytes)}", modifier = Modifier.weight(1f))
                    SpatialMetricTile(title = "刷新率", value = "${t.currentRefreshRateHz} Hz", subtitle = "渲染 ${t.renderWidth}×${t.renderHeight}", modifier = Modifier.weight(1f))
                    SpatialMetricTile(title = "温控等级", value = t.thermalStatusLabel, subtitle = "code ${t.thermalStatusCode}", modifier = Modifier.weight(1f))
                }
            }
        }

        item {
            SectionCard(title = "网络") {
                InfoRow("Wi-Fi", if (t.wifiConnected) t.wifiSsid.ifBlank { "已连接" } else "未连接")
                InfoRow("IP 地址", t.ipAddress.ifBlank { "—" })
                InfoRow("链路速率", "${t.linkSpeedMbps} Mbps")
                InfoRow("下行 / 上行", "${formatSpeed(t.rxBytesPerSec)} / ${formatSpeed(t.txBytesPerSec)}")
                InfoRow("Ping", t.pingMs?.let { "$it ms" } ?: "—")
            }
        }

        item {
            SectionCard(title = "设备标识") {
                InfoRow("型号", info.questModel.displayName)
                InfoRow("设备代号", info.systemDeviceName.ifBlank { "—" })
                InfoRow("Android", "${info.androidVersion} (API ${info.sdkInt})")
                InfoRow("Horizon OS", info.firmwareBuild.ifBlank { "—" })
                InfoRow("增量版本", info.incrementalVersion.ifBlank { "—" })
                InfoRow("安全补丁", info.securityPatch.ifBlank { "—" })
                InfoRow("SoC", info.socModel.ifBlank { "—" })
                InfoRow("主板", info.hardwareBoard.ifBlank { "—" })
                InfoRow("ADB", adb.name, valueColor = when (adb) {
                    AdbConnectionState.CONNECTED -> tokens.accentGreen
                    AdbConnectionState.ERROR, AdbConnectionState.UNAUTHORIZED -> tokens.accentRed
                    else -> tokens.textSecondary
                })
                if (adb != AdbConnectionState.CONNECTED) {
                    Row(modifier = Modifier.fillMaxWidth().padding(top = 10.dp), horizontalArrangement = Arrangement.End) {
                        SpatialActionButton("连接本地 ADB", icon = Icons.Rounded.Bolt, compact = true, onClick = { vm.connectAdb() })
                    }
                }
            }
        }

        item {
            SectionCard(title = "能力矩阵", subtitle = "按 Quest 型号 / Horizon OS / 权限 / ADB 动态检测") {
                caps.forEachIndexed { index, cap ->
                    Row(modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(cap.title, style = MaterialTheme.typography.bodyMedium, color = tokens.textPrimary, modifier = Modifier.weight(1f))
                        CapabilityBadge(cap.status)
                    }
                    if (cap.reason.isNotBlank()) {
                        Text(cap.reason, style = MaterialTheme.typography.bodySmall, color = tokens.textTertiary)
                    }
                    if (index != caps.lastIndex) {
                        androidx.compose.material3.HorizontalDivider(color = tokens.divider, modifier = Modifier.padding(top = 6.dp))
                    }
                }
            }
        }
    }
}

/**
 * 概览 → 使用统计。
 */
@Composable
fun UsageStatsScreen(vm: OmniQuestViewModel) {
    val usage by vm.usageSummary.collectAsState()
    val apps by vm.apps.collectAsState()
    val perms by vm.permissions.collectAsState()
    val usageGranted = perms.firstOrNull { it.key == "usage_stats" }?.granted ?: false
    val periods = remember { listOf(1 to "今日", 7 to "近 7 天", 30 to "近 30 天", 365 to "近一年") }
    var periodIdx by remember { mutableIntStateOf(1) }

    val totalMin = usage.totalDurationMs / 60_000
    val totalLabel = if (totalMin >= 60) "${totalMin / 60} 小时 ${totalMin % 60} 分钟" else "$totalMin 分钟"
    val localLaunchTotal = remember(apps) { apps.sumOf { it.launchCount } }
    val topEntry = usage.appUsageRanking.firstOrNull()

    com.omniquest.app.ui.VisionContentList {
        item(key = "usage_hero") {
            com.omniquest.app.ui.VisionHeroStatusCard(
                icon = Icons.Rounded.BarChart,
                accent = if (usageGranted) com.omniquest.app.ui.VisionTokens.Blue else com.omniquest.app.ui.VisionTokens.Amber,
                title = "${usage.periodLabel} · $totalLabel",
                badgeText = if (usageGranted) "${usage.appUsageRanking.size} 个应用" else "未授权",
                subtitle = buildString {
                    append("本地累计启动 $localLaunchTotal 次")
                    topEntry?.let {
                        val m = it.durationMs / 60_000
                        append(" · 最常使用 ${it.label.ifBlank { it.packageName }} (${m}m)")
                    }
                },
                trailing = {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        com.omniquest.app.ui.VisionGlassActionButton(
                            label = if (usageGranted) "权限管理" else "前往授权",
                            style = if (usageGranted) com.omniquest.app.ui.VisionButtonStyle.Secondary else com.omniquest.app.ui.VisionButtonStyle.Primary,
                            onClick = { vm.openPermission("usage_stats") }
                        )
                        com.omniquest.app.ui.VisionCircleGlassButton(
                            contentDescription = "重新查询",
                            onClick = {
                                val (days, label) = periods[periodIdx]
                                vm.loadUsageStats(days, label)
                            }
                        ) {
                            Icon(Icons.Rounded.Refresh, contentDescription = null, tint = com.omniquest.app.ui.VisionTokens.TextPrimary, modifier = Modifier.size(19.dp))
                        }
                    }
                }
            )
        }

        item(key = "usage_period") {
            dev.questui.QuestSegmentedControl(
                labels = periods.map { it.second },
                selected = periodIdx,
                onSelect = { idx ->
                    periodIdx = idx
                    val (days, label) = periods[idx]
                    vm.loadUsageStats(days, label)
                },
                modifier = Modifier.fillMaxWidth()
            )
        }

        if (!usageGranted) {
            item(key = "usage_perm") {
                com.omniquest.app.ui.VisionGroup(title = "需要「使用情况访问权限」") {
                    com.omniquest.app.ui.VisionRow(
                        title = "授予系统使用情况访问权限",
                        subtitle = "Android 要求手动授权后才能读取各应用的前台使用时长与最近使用时间；未授权时不会显示伪造数据。",
                        icon = Icons.Rounded.Security,
                        iconTint = com.omniquest.app.ui.VisionTokens.Amber,
                        onClick = { vm.openPermission("usage_stats") },
                        trailing = { com.omniquest.app.ui.VisionChevronTrailing("前往授权") }
                    )
                }
            }
        }

        item(key = "usage_ranking") {
            com.omniquest.app.ui.VisionGroup(title = "应用使用排行 · ${usage.periodLabel}") {
                if (usage.appUsageRanking.isEmpty()) {
                    com.omniquest.app.ui.VisionRow(
                        title = if (usageGranted) "该周期没有使用记录" else "尚未授予使用情况访问权限",
                        subtitle = if (usageGranted) "可切换统计周期或点击右上角刷新" else "授权后这里将展示真实的应用使用时长与明细",
                        icon = Icons.Rounded.BarChart,
                        iconTint = com.omniquest.app.ui.VisionTokens.TextSecondary
                    )
                } else {
                    val ranking = usage.appUsageRanking.take(40)
                    ranking.forEachIndexed { index, entry ->
                        val installed = apps.firstOrNull { it.packageName == entry.packageName }
                        val mins = entry.durationMs / 60_000
                        val durText = if (mins >= 60) "${mins / 60}h ${mins % 60}m" else "${mins} 分钟"
                        val lastUsedText = if (entry.lastUsedMs > 0L) {
                            java.text.SimpleDateFormat("MM-dd HH:mm", java.util.Locale.getDefault())
                                .format(java.util.Date(entry.lastUsedMs))
                        } else "—"
                        val localLaunches = installed?.launchCount ?: entry.launchCount
                        com.omniquest.app.ui.VisionRow(
                            title = "${index + 1}. ${entry.label.ifBlank { entry.packageName }}",
                            subtitle = "$durText · 最近 $lastUsedText" + if (localLaunches > 0) " · 启动 $localLaunches 次" else "",
                            showDivider = index < ranking.lastIndex,
                            onClick = if (installed != null) ({ vm.launchApp(installed) }) else null,
                            trailing = if (installed != null) {
                                {
                                    com.omniquest.app.ui.VisionCircleGlassButton(
                                        contentDescription = "启动 ${entry.label}",
                                        onClick = { vm.launchApp(installed) }
                                    ) {
                                        Icon(Icons.Rounded.PlayArrow, contentDescription = null, tint = com.omniquest.app.ui.VisionTokens.TextPrimary, modifier = Modifier.size(18.dp))
                                    }
                                }
                            } else null
                        )
                    }
                }
            }
        }
    }
}

/**
 * 概览 → 快捷操作。
 */
@Composable
fun QuickActionsScreen(
    vm: OmniQuestViewModel,
    onNavigateSection: (String) -> Unit
) {
    val t by vm.telemetry.collectAsState()
    val adb by vm.adbState.collectAsState()

    data class Action(val icon: ImageVector, val label: String, val hint: String, val run: () -> Unit)

    val actions = listOf(
        Action(Icons.Rounded.Tune, "游戏画质优化", "应用一键优化配置", { onNavigateSection("global") }),
        Action(Icons.Rounded.Speed, "性能监控", "查看实时帧率与温度", { onNavigateSection("monitor") }),
        Action(Icons.Rounded.Apps, "全部应用", "浏览已安装应用", { onNavigateSection("all") }),
        Action(Icons.Rounded.Screenshot, "立即截图", "保存到 Pictures/OmniQuest", { vm.takeScreenshot(0) }),
        Action(Icons.Rounded.CleaningServices, "清理后台", "am kill-all 结束后台进程", { vm.runAdbCommand("am kill-all", "QUICK") }),
        Action(Icons.Rounded.RestartAlt, "恢复默认画质", "还原所有被修改的画质属性", { vm.resetOptimization() }),
        Action(Icons.Rounded.Memory, "重新采样", "立即刷新一次遥测数据", { vm.refreshMediaLibrary() }),
        Action(Icons.Rounded.Storage, "存储分析", "查找大文件与重复文件", { onNavigateSection("storage") }),
        Action(Icons.Rounded.Folder, "内部存储", "浏览 /sdcard 文件", { onNavigateSection("local") }),
        Action(Icons.Rounded.Bolt, if (adb == AdbConnectionState.CONNECTED) "断开 ADB" else "连接 ADB", "本地无线 ADB 通道", {
            if (adb == AdbConnectionState.CONNECTED) vm.disconnectAdb() else vm.connectAdb()
        })
    )

    LazyVerticalGrid(
        columns = GridCells.Adaptive(minSize = 220.dp),
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        contentPadding = PaddingValues(bottom = 24.dp)
    ) {
        items(actions) { action ->
            SpatialGlassSurface(
                cornerRadius = 20.dp,
                padding = PaddingValues(16.dp),
                onClick = action.run
            ) {
                androidx.compose.material3.Icon(
                    imageVector = action.icon,
                    contentDescription = null,
                    tint = LocalSpatialTokens.current.textPrimary,
                    modifier = Modifier.padding(bottom = 10.dp)
                )
                Text(action.label, style = MaterialTheme.typography.titleMedium, color = LocalSpatialTokens.current.textPrimary)
                Text(action.hint, style = MaterialTheme.typography.bodySmall, color = LocalSpatialTokens.current.textTertiary)
            }
        }
    }
}
