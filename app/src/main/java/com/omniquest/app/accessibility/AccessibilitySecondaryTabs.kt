package com.omniquest.app.accessibility

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.automirrored.rounded.ReceiptLong
import androidx.compose.material.icons.rounded.AccessibilityNew
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.HealthAndSafety
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.LockOpen
import androidx.compose.material.icons.rounded.OpenInNew
import androidx.compose.material.icons.rounded.ReceiptLong
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.omniquest.app.ui.VisionButtonStyle
import com.omniquest.app.ui.VisionChevronTrailing
import com.omniquest.app.ui.VisionContentList
import com.omniquest.app.ui.VisionGlassActionButton
import com.omniquest.app.ui.VisionGroup
import com.omniquest.app.ui.VisionHeroStatusCard
import com.omniquest.app.ui.VisionRow
import com.omniquest.app.ui.VisionStatusBadge
import com.omniquest.app.ui.VisionToggleRow
import com.omniquest.app.ui.VisionTokens
import com.omniquest.app.ui.openToolWindow
import dev.questui.QuestSegmentedControl
import kotlinx.coroutines.launch

@Composable
internal fun KeepAliveAndRecoveryTab(
    services: List<AccessibilityServiceEntry>,
    config: AccessibilityManagerConfig,
    perms: AccessibilityPermissionSnapshot,
    isCheckingCrash: Boolean,
    controller: AccessibilityManagerController,
    onOpenDetail: (String) -> Unit,
    onNotice: (String) -> Unit
) {
    val scope = rememberCoroutineScope()
    val lockedServices = remember(services) { services.filter { it.isLocked } }
    val intervalOptions = remember { listOf(5, 10, 15, 30, 60) }
    val intervalLabels = remember { intervalOptions.map { "${it}分钟" } }
    val selectedIntervalIndex = remember(config.periodicIntervalMinutes) {
        intervalOptions.indexOfFirst { it >= config.periodicIntervalMinutes }
            .takeIf { it >= 0 } ?: 1
    }

    VisionContentList {
        item(key = "keepalive_hero") {
            VisionHeroStatusCard(
                icon = Icons.Rounded.Shield,
                accent = if (perms.daemonRunning) VisionTokens.Green else VisionTokens.Blue,
                title = if (perms.daemonRunning) "保活守护运行中" else "保活守护待机",
                badgeText = "已锁 ${lockedServices.size} 项",
                subtitle = if (config.crashCheckEnabled) {
                    "崩溃检测已开启 · 权限状态：${if (perms.canDetectCrashes) "可用" else "缺少 DUMP/Shizuku"}"
                } else {
                    "加锁服务在被意外关闭时会自动重新拉起；可按需开启崩溃服务检测"
                },
                trailing = {
                    VisionGlassActionButton(
                        label = if (isCheckingCrash) "检测中…" else "立即检测崩溃",
                        style = VisionButtonStyle.Primary,
                        icon = Icons.Rounded.HealthAndSafety,
                        enabled = !isCheckingCrash,
                        onClick = {
                            scope.launch {
                                val res = controller.checkAndRepairCrashedServices("手动检测", forceRepairAll = false)
                                onNotice(res.getOrElse { it.message ?: "检测失败" })
                            }
                        }
                    )
                }
            )
        }

        item(key = "locked_list") {
            VisionGroup(title = "已加锁保活的服务（${lockedServices.size}）") {
                if (lockedServices.isEmpty()) {
                    VisionRow(
                        title = "暂未锁定任何服务",
                        subtitle = "在「服务管理」中点击右侧锁图标即可开启持续保活"
                    )
                } else {
                    lockedServices.forEachIndexed { idx, svc ->
                        VisionRow(
                            title = svc.appLabel,
                            subtitle = "${svc.serviceLabel} · ${if (svc.isFrozen) "已冻结(保留锁)" else if (svc.isCrashed) "检测到崩溃" else if (svc.isEnabled) "正常守护中" else "等待拉起"}",
                            icon = if (svc.isLocked) Icons.Rounded.Lock else Icons.Rounded.LockOpen,
                            iconTint = if (svc.isCrashed) VisionTokens.Red else VisionTokens.Green,
                            showDivider = idx < lockedServices.lastIndex,
                            onClick = { onOpenDetail(svc.componentId) },
                            trailing = {
                                VisionGlassActionButton(
                                    label = "解锁",
                                    style = VisionButtonStyle.Secondary,
                                    onClick = {
                                        scope.launch {
                                            onNotice(controller.setServiceLocked(svc.componentId, false).getOrElse { it.message ?: "解锁失败" })
                                        }
                                    }
                                )
                            }
                        )
                    }
                }
            }
        }

        item(key = "crash_detection_group") {
            VisionGroup(title = "崩溃服务检测与自动修复") {
                VisionToggleRow(
                    title = "开启崩溃服务检测",
                    subtitle = "通过 dumpsys accessibility 识别「已开启但假死」的服务并自动重启",
                    checked = config.crashCheckEnabled,
                    onCheckedChange = { enabled ->
                        if (enabled && !perms.canDetectCrashes) {
                            onNotice("需要 DUMP 权限或连接 Shizuku 才能执行崩溃检测")
                        }
                        controller.updateSettings { it.copy(crashCheckEnabled = enabled) }
                    },
                    showDivider = true
                )
                VisionToggleRow(
                    title = "亮屏 / 解锁时自动检测",
                    subtitle = "设备唤醒解锁时检查已加锁服务是否处于崩溃状态",
                    checked = config.unlockCrashCheck,
                    onCheckedChange = { enabled ->
                        controller.updateSettings { it.copy(unlockCrashCheck = enabled) }
                    },
                    showDivider = true
                )
                VisionToggleRow(
                    title = "定时后台巡检",
                    subtitle = "按设定间隔唤醒守护服务检查并修复崩溃服务",
                    checked = config.periodicCheckEnabled,
                    onCheckedChange = { enabled ->
                        controller.updateSettings { it.copy(periodicCheckEnabled = enabled) }
                    },
                    showDivider = true
                )
                if (config.periodicCheckEnabled) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 20.dp, vertical = 14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text(
                            text = "定时巡检间隔",
                            color = VisionTokens.TextPrimary,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Medium
                        )
                        QuestSegmentedControl(
                            labels = intervalLabels,
                            selected = selectedIntervalIndex,
                            onSelect = { idx ->
                                controller.updateSettings { it.copy(periodicIntervalMinutes = intervalOptions[idx]) }
                            },
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    HorizontalDivider(modifier = Modifier.padding(horizontal = 20.dp), color = VisionTokens.Divider)
                    VisionToggleRow(
                        title = "休眠状态允许唤醒巡检",
                        subtitle = "使用 setAndAllowWhileIdle 提高待机期间检测准时率",
                        checked = config.periodicWakeIdle,
                        onCheckedChange = { enabled ->
                            controller.updateSettings { it.copy(periodicWakeIdle = enabled) }
                        },
                        showDivider = true
                    )
                }
                VisionToggleRow(
                    title = "忽略系统应用变化触发",
                    subtitle = "系统自带无障碍服务状态变化时不触发额外 dumpsys 检测",
                    checked = config.ignoreSystemCrashTrigger,
                    onCheckedChange = { enabled ->
                        controller.updateSettings { it.copy(ignoreSystemCrashTrigger = enabled) }
                    },
                    showDivider = true
                )
                VisionToggleRow(
                    title = "修复时强杀应用后重启",
                    subtitle = if (perms.canForceStop) "先执行 am force-stop 再重建无障碍连接，应对顽固崩溃（可在服务详情中排除个别应用）"
                    else "需要连接内置 Shizuku 或本地 ADB 才能执行强杀",
                    checked = config.forceStopOnFix,
                    onCheckedChange = { enabled ->
                        if (enabled && !perms.canForceStop) {
                            onNotice("请先启动内置 Shizuku 或连接本地 ADB")
                        }
                        controller.updateSettings { it.copy(forceStopOnFix = enabled) }
                    }
                )
            }
        }

        item(key = "keepalive_behavior_group") {
            VisionGroup(title = "保活策略") {
                VisionToggleRow(
                    title = "延迟保活（1 秒）",
                    subtitle = "检测到服务被关闭后延迟 1 秒再重新拉起，减少与系统切换竞争",
                    checked = config.delayKeepAlive,
                    onCheckedChange = { enabled ->
                        controller.updateSettings { it.copy(delayKeepAlive = enabled) }
                    },
                    showDivider = true
                )
                VisionToggleRow(
                    title = "手动关闭开关时仍保持锁定",
                    subtitle = "默认关闭开关会自动解锁；开启此项后将强制保活不解锁",
                    checked = config.manualCloseKeepAlive,
                    onCheckedChange = { enabled ->
                        controller.updateSettings { it.copy(manualCloseKeepAlive = enabled) }
                    },
                    showDivider = true
                )
                VisionToggleRow(
                    title = "开机自动启动保活",
                    subtitle = "设备重启后自动拉起守护服务并恢复已锁定的无障碍服务",
                    checked = config.bootAutoStart,
                    onCheckedChange = { enabled ->
                        controller.updateSettings { it.copy(bootAutoStart = enabled) }
                    },
                    showDivider = true
                )
                VisionToggleRow(
                    title = "保活 / 修复完成显示提示",
                    subtitle = "在后台重新拉起或修复崩溃服务时弹出简短 Toast",
                    checked = config.showToast,
                    onCheckedChange = { enabled ->
                        controller.updateSettings { it.copy(showToast = enabled) }
                    }
                )
            }
        }
    }
}

@Composable
internal fun AccessibilityLogsTab(
    logs: List<AccessibilityLogItem>,
    controller: AccessibilityManagerController,
    onNotice: (String) -> Unit
) {
    val context = LocalContext.current
    var categoryIdx by remember { mutableIntStateOf(0) }
    val categories = remember { listOf("全部", "保活", "崩溃", "状态同步", "权限") }

    val filtered = remember(logs, categoryIdx) {
        logs.asReversed().filter { item ->
            when (categoryIdx) {
                1 -> item.category.contains("保活") || item.category.contains("包状态")
                2 -> item.category.contains("崩溃")
                3 -> item.category.contains("状态同步") || item.category.contains("服务") || item.category.contains("一键")
                4 -> item.category.contains("权限")
                else -> true
            }
        }
    }

    VisionContentList {
        item(key = "logs_header") {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                QuestSegmentedControl(
                    labels = categories,
                    selected = categoryIdx,
                    onSelect = { categoryIdx = it },
                    modifier = Modifier.weight(1f)
                )
                VisionGlassActionButton(
                    label = "复制日志",
                    icon = Icons.Rounded.ContentCopy,
                    enabled = logs.isNotEmpty(),
                    onClick = {
                        val text = controller.exportLogsText()
                        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                        cm?.setPrimaryClip(ClipData.newPlainText("a11y_logs", text))
                        onNotice("已复制 ${logs.size} 条日志到剪贴板")
                    }
                )
            }
        }

        item(key = "logs_body") {
            VisionGroup(title = "最近记录（保留 3 天 · 共 ${filtered.size} 条）") {
                if (filtered.isEmpty()) {
                    VisionRow(
                        title = "暂无日志记录",
                        subtitle = "开关服务、加锁保活或执行崩溃检测后，事件将实时记录在此",
                        icon = Icons.AutoMirrored.Rounded.ReceiptLong,
                        iconTint = VisionTokens.TextSecondary
                    )
                } else {
                    var lastDate = ""
                    filtered.take(150).forEachIndexed { idx, item ->
                        if (item.dateLabel != lastDate) {
                            lastDate = item.dateLabel
                            Text(
                                text = item.dateLabel,
                                color = VisionTokens.TextTertiary,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 4.dp)
                            )
                        }
                        val accent = when (item.level) {
                            AccessibilityLogLevel.SUCCESS -> VisionTokens.Green
                            AccessibilityLogLevel.WARN -> VisionTokens.Amber
                            AccessibilityLogLevel.ERROR -> VisionTokens.Red
                            AccessibilityLogLevel.INFO -> when {
                                item.category.contains("保活") -> VisionTokens.Green
                                item.category.contains("权限") -> VisionTokens.Purple
                                else -> VisionTokens.Blue
                            }
                        }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 20.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.Top,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Text(
                                text = item.timeText,
                                color = VisionTokens.TextTertiary,
                                fontSize = 12.sp,
                                fontFamily = FontFamily.Monospace
                            )
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(accent.copy(alpha = 0.18f))
                                    .padding(horizontal = 7.dp, vertical = 2.dp)
                            ) {
                                Text(
                                    text = item.category,
                                    color = accent,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                            Text(
                                text = item.message,
                                color = VisionTokens.TextPrimary,
                                fontSize = 13.sp,
                                lineHeight = 19.sp,
                                modifier = Modifier.weight(1f)
                            )
                        }
                        if (idx < filtered.take(150).lastIndex) {
                            HorizontalDivider(
                                modifier = Modifier.padding(horizontal = 20.dp),
                                color = VisionTokens.Divider
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun AccessibilitySettingsTab(
    config: AccessibilityManagerConfig,
    perms: AccessibilityPermissionSnapshot,
    controller: AccessibilityManagerController,
    onNotice: (String) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val adbCmd = remember { controller.buildAdbGrantCommand() }

    VisionContentList {
        item(key = "perm_hero") {
            val allGranted = perms.hasWriteSecureSettings && perms.hasDumpPermission
            VisionHeroStatusCard(
                icon = Icons.Rounded.Security,
                accent = if (allGranted) VisionTokens.Green else VisionTokens.Amber,
                title = if (allGranted) "核心权限已全部就绪" else "权限配置",
                badgeText = if (allGranted) "完整模式" else perms.shellBackendLabel,
                subtitle = if (allGranted) {
                    "已获得 WRITE_SECURE_SETTINGS 与 DUMP 权限，可零延迟读写无障碍列表并检测崩溃"
                } else {
                    "授予 WRITE_SECURE_SETTINGS 与 DUMP 权限后，即使 Shizuku 断开也可独立开关和保活"
                },
                trailing = {
                    if (!allGranted) {
                        VisionGlassActionButton(
                            label = if (perms.shellConnected) "一键授权" else "打开 Shizuku",
                            style = VisionButtonStyle.Primary,
                            onClick = {
                                if (perms.shellConnected) {
                                    scope.launch {
                                        onNotice(controller.grantPermissionsViaShell().getOrElse { it.message ?: "授权失败" })
                                    }
                                } else {
                                    openToolWindow(context, "shizuku")
                                }
                            }
                        )
                    }
                }
            )
        }

        item(key = "perm_checklist") {
            VisionGroup(title = "权限状态检查") {
                PermissionStatusRow(
                    title = "WRITE_SECURE_SETTINGS（安全设置写入）",
                    subtitle = "直接开关与保活无障碍服务的核心权限",
                    granted = perms.hasWriteSecureSettings,
                    showDivider = true
                )
                PermissionStatusRow(
                    title = "DUMP（服务状态转储）",
                    subtitle = "执行 dumpsys accessibility 识别崩溃服务",
                    granted = perms.hasDumpPermission,
                    showDivider = true
                )
                PermissionStatusRow(
                    title = "特权 Shell 通道（Shizuku / 本地 ADB）",
                    subtitle = "当前状态：${perms.shellBackendLabel}（用于一键授权与强杀应用重启）",
                    granted = perms.shellConnected,
                    showDivider = true
                )
                PermissionStatusRow(
                    title = "前台应用感知（OmniKey 无障碍）",
                    subtitle = if (perms.keyMapperServiceActive) "已启用，局部关闭可实时响应应用切换" else "未启用，局部关闭将回退到守护进程轮询",
                    granted = perms.keyMapperServiceActive,
                    showDivider = false
                )
            }
        }

        item(key = "adb_manual_group") {
            VisionGroup(title = "手动 ADB 授权与系统入口") {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = "电脑端 ADB 授权命令",
                        color = VisionTokens.TextPrimary,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Medium
                    )
                    Text(
                        text = adbCmd,
                        color = VisionTokens.Blue,
                        fontSize = 12.sp,
                        lineHeight = 18.sp,
                        fontFamily = FontFamily.Monospace,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(Color.Black.copy(alpha = 0.28f))
                            .padding(12.dp)
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        VisionGlassActionButton(
                            label = "复制授权命令",
                            icon = Icons.Rounded.ContentCopy,
                            onClick = {
                                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                cm?.setPrimaryClip(ClipData.newPlainText("adb_grant_a11y", adbCmd))
                                onNotice("已复制 ADB 授权命令")
                            }
                        )
                        VisionGlassActionButton(
                            label = "打开 Shizuku",
                            icon = Icons.Rounded.Terminal,
                            onClick = { openToolWindow(context, "shizuku") }
                        )
                    }
                }
                HorizontalDivider(modifier = Modifier.padding(horizontal = 20.dp), color = VisionTokens.Divider)
                VisionRow(
                    title = "尝试打开系统无障碍设置",
                    subtitle = "部分 Quest 固件会隐藏此页面，可直接在本工具内完成全部管理",
                    icon = Icons.AutoMirrored.Rounded.OpenInNew,
                    iconTint = VisionTokens.TextSecondary,
                    onClick = {
                        runCatching {
                            context.startActivity(
                                Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            )
                        }.onFailure { onNotice("当前 Quest 系统未开放原生无障碍设置页") }
                    },
                    trailing = { VisionChevronTrailing() }
                )
            }
        }

        item(key = "display_prefs_group") {
            VisionGroup(title = "界面与显示") {
                VisionToggleRow(
                    title = "默认仅显示用户应用",
                    subtitle = "隐藏未开启且未加锁的系统内置无障碍服务",
                    checked = config.userAppsOnly,
                    onCheckedChange = { checked ->
                        controller.updateSettings { it.copy(userAppsOnly = checked) }
                    },
                    showDivider = true
                )
                VisionToggleRow(
                    title = "紧凑列表模式",
                    subtitle = "隐藏服务包名副标题，单屏显示更多无障碍服务",
                    checked = config.compactList,
                    onCheckedChange = { checked ->
                        controller.updateSettings { it.copy(compactList = checked) }
                    }
                )
            }
        }
    }
}

@Composable
private fun PermissionStatusRow(
    title: String,
    subtitle: String,
    granted: Boolean,
    showDivider: Boolean
) {
    VisionRow(
        title = title,
        subtitle = subtitle,
        icon = if (granted) Icons.Rounded.CheckCircle else Icons.Rounded.ErrorOutline,
        iconTint = if (granted) VisionTokens.Green else VisionTokens.Amber,
        showDivider = showDivider,
        trailing = {
            VisionStatusBadge(
                text = if (granted) "已就绪" else "未授权",
                color = if (granted) VisionTokens.Green else VisionTokens.Amber
            )
        }
    )
}
