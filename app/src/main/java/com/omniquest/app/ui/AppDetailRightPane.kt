package com.omniquest.app.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.Backup
import androidx.compose.material.icons.rounded.CleaningServices
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.PowerSettingsNew
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.StarBorder
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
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
import com.omniquest.app.OmniQuestViewModel
import com.omniquest.app.appvolume.rememberAppIconBitmap
import com.omniquest.app.nav.QuestNavState
import com.omniquest.app.nav.TopLevelCategory
import com.omniquest.app.overview.StartupAuditScanner
import com.omniquest.core.model.AdbConnectionState
import com.omniquest.core.model.InstalledAppInfo
import com.omniquest.core.model.OptimizationProfile
import dev.questui.QuestButton
import dev.questui.QuestButtonSize
import dev.questui.QuestTextField
import dev.questui.QuestToggle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/**
 * 应用管理右侧详情页（取代原弹窗）：
 * 顶部概览 + 基础指标 + 自启动管理（BOOT_COMPLETED 管控） + 快捷操作 + 自定义元数据绑定。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AppDetailRightPane(
    app: InstalledAppInfo,
    vm: OmniQuestViewModel,
    profiles: List<OptimizationProfile>,
    modifiedPermCount: Int,
    guardedRuleCount: Int,
    onOpenPermissions: () -> Unit,
    onRequestUninstall: () -> Unit,
    onSaved: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val shizukuStatus by vm.container.shizuku.status.collectAsState()
    val adbState by vm.container.commandGateway.connectionState.collectAsState()
    val privileged = shizukuStatus.connected || adbState == AdbConnectionState.CONNECTED

    var customName by remember(app.packageName) { mutableStateOf(app.customLabel.orEmpty()) }
    var group by remember(app.packageName) { mutableStateOf(app.groupName) }
    var boundProfile by remember(app.packageName) { mutableStateOf(app.boundProfileId.orEmpty()) }

    // Per-app autostart state queried via existing StartupAuditScanner
    var startupLoading by remember(app.packageName, privileged) { mutableStateOf(true) }
    var startupWriting by remember(app.packageName) { mutableStateOf(false) }
    var startupItem by remember(app.packageName) { mutableStateOf<StartupAppItem?>(null) }

    LaunchedEffect(app.packageName, privileged) {
        startupLoading = true
        startupItem = try {
            val report = StartupAuditScanner(context, vm.container).scan(refreshGuard = false)
            report.items.firstOrNull { it.packageName == app.packageName }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        } finally {
            startupLoading = false
        }
    }

    val iconBitmap = rememberAppIconBitmap(app.packageName)
    val cardShape = RoundedCornerShape(16.dp)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(bottom = 18.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        // 1. 头部应用信息与主操作
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(cardShape)
                .background(Color.White.copy(alpha = 0.08f))
                .border(0.75.dp, Color.White.copy(alpha = 0.12f), cardShape)
                .padding(horizontal = 18.dp, vertical = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(56.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(Color.White.copy(alpha = 0.12f)),
                contentAlignment = Alignment.Center,
            ) {
                if (iconBitmap != null) {
                    Image(
                        bitmap = iconBitmap,
                        contentDescription = app.effectiveLabel,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                } else {
                    Icon(
                        imageVector = Icons.Rounded.Apps,
                        contentDescription = null,
                        tint = Color.White.copy(alpha = 0.72f),
                        modifier = Modifier.size(28.dp),
                    )
                }
            }
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(
                    text = app.effectiveLabel,
                    color = Color.White,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = "${app.packageName} · v${app.versionName} (${app.versionCode})",
                    color = Color.White.copy(alpha = 0.62f),
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    AppTagPill(app.originCategory.label)
                    AppTagPill(if (app.isSystemApp) "系统组件" else app.displayType.name)
                    if (!app.isEnabled) AppTagPill("已停用", Color(0xFFFF6961))
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                CleanActionBtn("强行停止") { vm.forceStopApp(app.packageName) }
                CleanActionBtn("启动") { vm.launchApp(app) }
            }
        }

        // 2. 基础统计指标
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            AppMetricTile("安装大小", formatBytesCompact(app.apkSizeBytes), Modifier.weight(1f))
            AppMetricTile(
                "权限状态",
                "${app.grantedPermissions.size}/${app.requestedPermissions.size}" +
                    if (modifiedPermCount > 0) " (改$modifiedPermCount)" else "",
                Modifier.weight(1f),
            )
            AppMetricTile("累计使用", if (app.totalUsageMs > 0) "${app.totalUsageMs / 60000} 分钟" else "暂无", Modifier.weight(1f))
            AppMetricTile(
                "启动 / 守护",
                "${app.launchCount} 次" + if (guardedRuleCount > 0) " · 守$guardedRuleCount" else "",
                Modifier.weight(1f),
            )
        }

        // 3. 自启动管理（原独立菜单项整合至此）
        AppDetailGroup(
            title = "自启动管理",
            icon = Icons.Rounded.PowerSettingsNew,
            iconTint = Color(0xFF34D399),
        ) {
            val item = startupItem
            when {
                startupLoading -> {
                    Text(
                        text = "正在检查开机自启权限…",
                        color = Color.White.copy(alpha = 0.62f),
                        fontSize = 13.sp,
                    )
                }

                item == null -> {
                    Text(
                        text = if (app.packageName == context.packageName) {
                            "OmniQuest 自身的开机启动方式可在「设置中心」调整。"
                        } else {
                            "该应用未声明 BOOT_COMPLETED 开机自启广播，无需管控。"
                        },
                        color = Color.White.copy(alpha = 0.66f),
                        fontSize = 13.sp,
                    )
                }

                else -> {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .padding(end = 12.dp),
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            Text(
                                text = "允许开机自启动",
                                color = Color.White,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Medium,
                            )
                            Text(
                                text = when {
                                    !privileged -> "需要连接 Shizuku 或本机 ADB 后才能修改"
                                    item.isProtected -> "保护项：${item.protectReason.ifBlank { item.advice.label }}"
                                    item.bootAllowed -> "当前允许 · ${item.advice.label}" +
                                        if (item.protectReason.isNotBlank()) "（${item.protectReason}）" else ""
                                    else -> "已禁止开机自启"
                                },
                                color = Color.White.copy(alpha = 0.64f),
                                fontSize = 12.sp,
                            )
                        }
                        QuestToggle(
                            checked = item.bootAllowed,
                            enabled = privileged && !startupWriting && !item.isProtected && !item.system,
                            onCheckedChange = { allow ->
                                if (startupWriting || !privileged) return@QuestToggle
                                startupWriting = true
                                scope.launch {
                                    val ok = try {
                                        StartupAuditScanner(context, vm.container)
                                            .setAllowed(item, allow, systemPage = false)
                                    } catch (e: CancellationException) {
                                        throw e
                                    } catch (_: Exception) {
                                        false
                                    }
                                    startupWriting = false
                                    if (ok) {
                                        startupItem = item.copy(bootAllowed = allow)
                                        vm.showNotice(
                                            if (allow) "已允许「${app.effectiveLabel}」开机自启"
                                            else "已禁止「${app.effectiveLabel}」开机自启"
                                        )
                                    } else {
                                        vm.showNotice("系统未允许或未能核实更改")
                                    }
                                }
                            },
                        )
                    }
                }
            }
        }

        // 4. 快捷操作
        AppDetailGroup(
            title = "管理与操作",
            icon = Icons.Rounded.Apps,
            iconTint = Color(0xFF60A5FA),
        ) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                QuestButton(
                    label = if (app.isFavorite) "取消收藏" else "收藏",
                    size = QuestButtonSize.Small,
                    selected = app.isFavorite,
                    leadingIcon = { tint ->
                        Icon(
                            if (app.isFavorite) Icons.Rounded.Star else Icons.Rounded.StarBorder,
                            null, tint = tint, modifier = Modifier.size(15.dp),
                        )
                    },
                    onClick = { vm.toggleAppFavorite(app) },
                )
                QuestButton(
                    label = if (app.inDock) "移出 Dock" else "固定 Dock",
                    size = QuestButtonSize.Small,
                    selected = app.inDock,
                    onClick = { vm.toggleAppDock(app) },
                )
                QuestButton(
                    label = "权限控制",
                    size = QuestButtonSize.Small,
                    leadingIcon = { tint -> Icon(Icons.Rounded.Security, null, tint = tint, modifier = Modifier.size(15.dp)) },
                    onClick = onOpenPermissions,
                )
                QuestButton(
                    label = "画质优化",
                    size = QuestButtonSize.Small,
                    leadingIcon = { tint -> Icon(Icons.Rounded.Speed, null, tint = tint, modifier = Modifier.size(15.dp)) },
                    onClick = { QuestNavState.navigate(TopLevelCategory.Overview, "qgo_hub") },
                )
                QuestButton(
                    label = "独立音量",
                    size = QuestButtonSize.Small,
                    leadingIcon = { tint -> Icon(Icons.AutoMirrored.Rounded.VolumeUp, null, tint = tint, modifier = Modifier.size(15.dp)) },
                    onClick = { openToolWindow(context, "appvolume") },
                )
                QuestButton(
                    label = "提取 APK",
                    size = QuestButtonSize.Small,
                    leadingIcon = { tint -> Icon(Icons.Rounded.Download, null, tint = tint, modifier = Modifier.size(15.dp)) },
                    onClick = { vm.extractApk(app) },
                )
                QuestButton(
                    label = "备份应用",
                    size = QuestButtonSize.Small,
                    leadingIcon = { tint -> Icon(Icons.Rounded.Backup, null, tint = tint, modifier = Modifier.size(15.dp)) },
                    onClick = { vm.backupApp(app) },
                )
                QuestButton(
                    label = "清除数据",
                    size = QuestButtonSize.Small,
                    leadingIcon = { tint -> Icon(Icons.Rounded.CleaningServices, null, tint = tint, modifier = Modifier.size(15.dp)) },
                    onClick = {
                        vm.runAdbCommand("pm clear ${app.packageName}", "APPS") { vm.showNotice("清数据结果: $it") }
                    },
                )
                QuestButton(
                    label = if (app.isEnabled) "停用应用" else "启用应用",
                    size = QuestButtonSize.Small,
                    leadingIcon = { tint ->
                        Icon(
                            if (app.isEnabled) Icons.Rounded.Stop else Icons.Rounded.PlayArrow,
                            null, tint = tint, modifier = Modifier.size(15.dp),
                        )
                    },
                    onClick = {
                        val act = if (app.isEnabled) "disable-user --user 0" else "enable"
                        vm.runAdbCommand("pm $act ${app.packageName}", "APPS") { vm.refreshApps() }
                    },
                )
                QuestButton(
                    label = "系统详情",
                    size = QuestButtonSize.Small,
                    leadingIcon = { tint -> Icon(Icons.Rounded.Info, null, tint = tint, modifier = Modifier.size(15.dp)) },
                    onClick = { vm.container.appService.openAppDetailsSettings(app.packageName) },
                )
                if (!app.isSystemApp) {
                    QuestButton(
                        label = "卸载",
                        size = QuestButtonSize.Small,
                        leadingIcon = { tint -> Icon(Icons.Rounded.Delete, null, tint = tint, modifier = Modifier.size(15.dp)) },
                        onClick = onRequestUninstall,
                    )
                }
            }
        }

        // 5. 显示信息与画质配置绑定
        AppDetailGroup(
            title = "显示与画质绑定",
            icon = Icons.Rounded.Speed,
            iconTint = Color(0xFFA78BFA),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                QuestTextField(
                    value = customName,
                    onValueChange = { customName = it },
                    label = "自定义显示名称",
                    placeholder = "留空使用默认名称",
                    modifier = Modifier.weight(1f),
                )
                QuestTextField(
                    value = group,
                    onValueChange = { group = it },
                    label = "所属分组 / 文件夹",
                    placeholder = "如：影音、工具",
                    modifier = Modifier.weight(1f),
                )
            }
            if (profiles.isNotEmpty()) {
                Spacer(Modifier.height(2.dp))
                Text("绑定启动画质配置", color = Color.White.copy(alpha = 0.72f), fontSize = 12.sp)
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    profiles.take(6).forEach { p ->
                        QuestButton(
                            label = p.name.take(10),
                            size = QuestButtonSize.Small,
                            selected = boundProfile == p.id,
                            onClick = { boundProfile = if (boundProfile == p.id) "" else p.id },
                        )
                    }
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
            ) {
                CleanActionBtn("保存设置") {
                    vm.updateAppCustomMeta(app.packageName, customName, group, boundProfile.ifBlank { null })
                    onSaved()
                }
            }
        }
    }
}

@Composable
private fun AppDetailGroup(
    title: String,
    icon: ImageVector,
    iconTint: Color,
    content: @Composable () -> Unit,
) {
    val shape = RoundedCornerShape(16.dp)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(Color.White.copy(alpha = 0.07f))
            .border(0.75.dp, Color.White.copy(alpha = 0.11f), shape)
            .padding(horizontal = 18.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(icon, contentDescription = null, tint = iconTint, modifier = Modifier.size(16.dp))
            Text(title, color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
        }
        content()
    }
}

@Composable
private fun AppMetricTile(label: String, value: String, modifier: Modifier = Modifier) {
    val shape = RoundedCornerShape(13.dp)
    Column(
        modifier = modifier
            .clip(shape)
            .background(Color.White.copy(alpha = 0.06f))
            .border(0.5.dp, Color.White.copy(alpha = 0.10f), shape)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(label, color = Color.White.copy(alpha = 0.56f), fontSize = 11.sp, maxLines = 1)
        Text(
            value,
            color = Color.White,
            fontSize = 13.5.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun AppTagPill(text: String, tint: Color = Color.White.copy(alpha = 0.78f)) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(6.dp))
            .background(tint.copy(alpha = 0.14f))
            .padding(horizontal = 7.dp, vertical = 2.dp),
    ) {
        Text(text, color = tint, fontSize = 10.5.sp, fontWeight = FontWeight.Medium)
    }
}

private fun formatBytesCompact(bytes: Long): String {
    if (bytes <= 0L) return "未知"
    val mb = bytes / (1024.0 * 1024.0)
    return if (mb >= 1024.0) String.format("%.1f GB", mb / 1024.0) else String.format("%.0f MB", mb)
}
