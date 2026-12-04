package com.omniquest.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Icon
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.InstallMobile
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.StarBorder
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.AlertDialog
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
import androidx.compose.ui.unit.dp
import com.omniquest.app.OmniQuestViewModel
import com.omniquest.core.designsystem.DangerousConfirmDialog
import com.omniquest.core.designsystem.GlassEmptyState
import com.omniquest.core.designsystem.GlassLoadingState
import com.omniquest.core.designsystem.LocalSpatialTokens
import com.omniquest.core.designsystem.SpatialActionButton
import com.omniquest.core.designsystem.SpatialGlassSurface
import com.omniquest.core.designsystem.SpatialSectionHeader
import com.omniquest.core.designsystem.SpatialSegmentedPill
import com.omniquest.core.designsystem.SpatialToggleRow
import com.omniquest.core.designsystem.StatusChip
import com.omniquest.core.model.AppDisplayType
import com.omniquest.core.model.AppOriginCategory
import com.omniquest.core.model.InstallTaskStatus
import com.omniquest.core.model.InstalledAppInfo

@Composable
fun AppsAndInstallerScreen(vm: OmniQuestViewModel) {
    val tokens = LocalSpatialTokens.current
    var subTab by remember { mutableIntStateOf(0) } // 0: 应用管理, 1: 安装管理, 2: 空间启动器

    Column(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            SpatialSegmentedPill(
                options = listOf("应用管理", "安装管理 (APK/XAPK)", "空间应用启动器"),
                selectedIndex = subTab,
                onSelect = { subTab = it }
            )
            SpatialActionButton("刷新列表", icon = Icons.Rounded.Refresh, compact = true, onClick = { vm.refreshApps() })
        }

        when (subTab) {
            0 -> AppManagerContent(vm)
            1 -> InstallerContent(vm)
            else -> SpatialLauncherContent(vm)
        }
    }
}

@Composable
internal fun AppManagerContent(vm: OmniQuestViewModel) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val tokens = LocalSpatialTokens.current
    val apps by vm.apps.collectAsState()
    val loading by vm.appsLoading.collectAsState()
    val profiles by vm.profiles.collectAsState()

    val appOpsApp = remember(context) { context.applicationContext as? dev.izumi.appopsnext.AppOpsNextApplication }
    val changeRecords by (appOpsApp?.appOpChangeLog?.records?.collectAsState(initial = emptyList())
        ?: remember { mutableStateOf(emptyList()) })
    val guardRules by (appOpsApp?.guardRepository?.rules?.collectAsState(initial = emptyList())
        ?: remember { mutableStateOf(emptyList()) })
    val modifiedCountByPkg = remember(changeRecords) { changeRecords.groupingBy { it.packageName }.eachCount() }
    val guardedCountByPkg = remember(guardRules) { guardRules.groupingBy { it.packageName }.eachCount() }

    var query by remember { mutableStateOf("") }
    var originFilter by remember { mutableIntStateOf(0) } // 0:全部(非系统) 1:官方 2:第三方 3:未知 4:系统
    var typeFilter by remember { mutableIntStateOf(0) } // 0:全部 1:VR 2:MR 3:2D
    var selectedApp by remember { mutableStateOf<InstalledAppInfo?>(null) }
    var permissionApp by remember { mutableStateOf<InstalledAppInfo?>(null) }
    var confirmUninstall by remember { mutableStateOf<InstalledAppInfo?>(null) }

    val filtered = remember(apps, query, originFilter, typeFilter) {
        apps.filter { app ->
            val matchOrigin = when (originFilter) {
                0 -> !app.isSystemApp
                1 -> app.originCategory == AppOriginCategory.OFFICIAL
                2 -> app.originCategory == AppOriginCategory.THIRD_PARTY
                3 -> app.originCategory == AppOriginCategory.UNKNOWN_SOURCE
                else -> app.isSystemApp
            }
            val matchType = when (typeFilter) {
                1 -> app.displayType == AppDisplayType.VR
                2 -> app.displayType == AppDisplayType.MR
                3 -> app.displayType == AppDisplayType.FLAT_2D
                else -> true
            }
            val matchQuery = query.isBlank() ||
                app.effectiveLabel.contains(query, true) ||
                app.packageName.contains(query, true)
            matchOrigin && matchType && matchQuery
        }
    }

    Column(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                placeholder = { Text("搜索应用名称或包名…") },
                singleLine = true,
                modifier = Modifier.weight(1f)
            )
            SpatialSegmentedPill(
                options = listOf("用户", "官方", "第三方", "未知", "系统"),
                selectedIndex = originFilter,
                onSelect = { originFilter = it }
            )
            SpatialSegmentedPill(
                options = listOf("全类型", "VR", "MR", "2D"),
                selectedIndex = typeFilter,
                onSelect = { typeFilter = it }
            )
            SpatialActionButton(
                text = "全局权限",
                icon = Icons.Rounded.Security,
                compact = true,
                onClick = { openToolWindow(context, "appops") }
            )
        }

        if (loading) {
            GlassLoadingState("正在扫描已安装应用与 Manifest 元数据…")
        } else if (filtered.isEmpty()) {
            GlassEmptyState("未找到匹配应用", "尝试调整搜索关键词或切换分类筛选", Icons.Rounded.Apps)
        } else {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(bottom = 20.dp)) {
                items(filtered, key = { it.packageName }) { app ->
                    SpatialGlassSurface(
                        cornerRadius = 18.dp,
                        padding = PaddingValues(14.dp),
                        onClick = { selectedApp = app }
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Text(app.effectiveLabel, style = MaterialTheme.typography.titleMedium, color = tokens.textPrimary)
                                    StatusChip(app.displayType.label, tokens.textSecondary)
                                    StatusChip(app.originCategory.label, tokens.textSecondary)
                                    if (app.boundProfileId != null) {
                                        StatusChip("已绑定画质", tokens.textSecondary)
                                    }
                                    val modCount = modifiedCountByPkg[app.packageName] ?: 0
                                    if (modCount > 0) {
                                        StatusChip("权限已改 $modCount", tokens.accentCyan)
                                    }
                                    val guardCount = guardedCountByPkg[app.packageName] ?: 0
                                    if (guardCount > 0) {
                                        StatusChip("已守护 $guardCount", tokens.accentPurple)
                                    }
                                    if (!app.isEnabled) {
                                        StatusChip("已停用", tokens.accentRed)
                                    }
                                }
                                Spacer(Modifier.height(4.dp))
                                Text(
                                    "${app.packageName} · v${app.versionName} · ${formatSize(app.apkSizeBytes)}" +
                                        if (app.totalUsageMs > 0) " · 累计 ${app.totalUsageMs / 60000} 分钟" else "",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = tokens.textTertiary
                                )
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                SpatialActionButton(
                                    text = if (app.isFavorite) "已收藏" else "收藏",
                                    icon = if (app.isFavorite) Icons.Rounded.Star else Icons.Rounded.StarBorder,
                                    compact = true,
                                    onClick = { vm.toggleAppFavorite(app) }
                                )
                                SpatialActionButton(
                                    text = "权限",
                                    icon = Icons.Rounded.Security,
                                    compact = true,
                                    onClick = { permissionApp = app }
                                )
                                SpatialActionButton("启动", icon = Icons.Rounded.PlayArrow, compact = true, onClick = { vm.launchApp(app) })
                                SpatialActionButton("强停", icon = Icons.Rounded.Stop, compact = true, onClick = { vm.forceStopApp(app.packageName) })
                                if (!app.isSystemApp) {
                                    SpatialActionButton("卸载", icon = Icons.Rounded.Delete, compact = true, onClick = { confirmUninstall = app })
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    selectedApp?.let { app ->
        var customName by remember(app.packageName) { mutableStateOf(app.customLabel.orEmpty()) }
        var group by remember(app.packageName) { mutableStateOf(app.groupName) }
        var boundProfile by remember(app.packageName) { mutableStateOf(app.boundProfileId.orEmpty()) }

        androidx.compose.ui.window.Dialog(onDismissRequest = { selectedApp = null }) {
            dev.questui.QuestPrompt(
                title = "${app.effectiveLabel} 详情与高级操作",
                message = "包名：${app.packageName} · 版本：${app.versionName} (${app.versionCode}) · 已授予权限：${app.grantedPermissions.size}/${app.requestedPermissions.size}",
                containerColor = tokens.panelBaseColor,
                modifier = Modifier.widthIn(min = 420.dp, max = 560.dp)
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    dev.questui.QuestTextField(
                        value = customName,
                        onValueChange = { customName = it },
                        label = "自定义显示名称",
                        placeholder = "自定义显示名称",
                        modifier = Modifier.fillMaxWidth()
                    )
                    dev.questui.QuestTextField(
                        value = group,
                        onValueChange = { group = it },
                        label = "所属分组/文件夹",
                        placeholder = "所属分组/文件夹",
                        modifier = Modifier.fillMaxWidth()
                    )
                    Text("绑定启动画质配置：", style = MaterialTheme.typography.labelMedium, color = tokens.textPrimary)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        profiles.take(4).forEach { p ->
                            dev.questui.QuestButton(
                                label = p.name.take(8),
                                size = dev.questui.QuestButtonSize.Small,
                                selected = boundProfile == p.id,
                                onClick = { boundProfile = if (boundProfile == p.id) "" else p.id }
                            )
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        dev.questui.QuestButton(
                            label = "权限控制",
                            size = dev.questui.QuestButtonSize.Small,
                            leadingIcon = { tint -> Icon(Icons.Rounded.Security, null, tint = tint, modifier = Modifier.size(15.dp)) },
                            onClick = { selectedApp = null; permissionApp = app }
                        )
                        dev.questui.QuestButton("提取 APK", size = dev.questui.QuestButtonSize.Small, onClick = { vm.extractApk(app) })
                        dev.questui.QuestButton("备份应用", size = dev.questui.QuestButtonSize.Small, onClick = { vm.backupApp(app) })
                        dev.questui.QuestButton(if (app.inDock) "移出 Dock" else "固定 Dock", size = dev.questui.QuestButtonSize.Small, onClick = { vm.toggleAppDock(app) })
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        dev.questui.QuestButton("清除数据", size = dev.questui.QuestButtonSize.Small, onClick = {
                            vm.runAdbCommand("pm clear ${app.packageName}", "APPS") { vm.showNotice("清数据结果: $it") }
                        })
                        dev.questui.QuestButton(if (app.isEnabled) "停用应用" else "启用应用", size = dev.questui.QuestButtonSize.Small, onClick = {
                            val act = if (app.isEnabled) "disable-user --user 0" else "enable"
                            vm.runAdbCommand("pm $act ${app.packageName}", "APPS") { vm.refreshApps() }
                        })
                        dev.questui.QuestButton("系统详情", size = dev.questui.QuestButtonSize.Small, onClick = { vm.container.appService.openAppDetailsSettings(app.packageName) })
                    }
                }
                dev.questui.QuestSeparator()
                Column(modifier = Modifier.fillMaxWidth()) {
                    dev.questui.QuestPromptAction(
                        label = "保存",
                        role = dev.questui.QuestPromptRole.PRIMARY,
                        onClick = {
                            vm.updateAppCustomMeta(app.packageName, customName, group, boundProfile.ifBlank { null })
                            selectedApp = null
                        }
                    )
                    dev.questui.QuestPromptAction(
                        label = "关闭",
                        role = dev.questui.QuestPromptRole.SECONDARY,
                        onClick = { selectedApp = null }
                    )
                }
            }
        }
    }

    permissionApp?.let { app ->
        AppOpsQuickControlDialog(
            app = app,
            vm = vm,
            onDismiss = { permissionApp = null }
        )
    }

    confirmUninstall?.let { app ->
        DangerousConfirmDialog(
            title = "确认卸载 ${app.effectiveLabel}？",
            message = "包名：${app.packageName}\n卸载后应用数据将被清除，如需保留请先在“备份与恢复”中备份。",
            confirmLabel = "卸载",
            onConfirm = {
                vm.uninstallApp(app.packageName)
                confirmUninstall = null
            },
            onDismiss = { confirmUninstall = null }
        )
    }
}

@Composable
internal fun InstallerContent(vm: OmniQuestViewModel) {
    val tokens = LocalSpatialTokens.current
    val queue by vm.installQueue.collectAsState()
    var localPath by remember { mutableStateOf("/sdcard/Download/") }
    var urlInput by remember { mutableStateOf("") }
    var allowDowngrade by remember { mutableStateOf(false) }
    var deleteAfter by remember { mutableStateOf(false) }

    LazyColumn(verticalArrangement = Arrangement.spacedBy(12.dp), contentPadding = PaddingValues(bottom = 24.dp)) {
        item {
            SpatialGlassSurface(padding = PaddingValues(18.dp)) {
                SpatialSectionHeader("本地安装包安装", "支持 APK / APKS / XAPK / ZIP / RAR / 7Z 及 OBB 自动部署")
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = localPath,
                        onValueChange = { localPath = it },
                        label = { Text("本地安装包绝对路径") },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    SpatialActionButton(
                        text = "开始安装",
                        icon = Icons.Rounded.InstallMobile,
                        
                        onClick = { vm.installPackage(localPath.trim(), allowDowngrade, deleteAfter) }
                    )
                }
                Spacer(Modifier.height(8.dp))
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                    SpatialToggleRow("允许符合条件的版本降级 (pm -d)", checked = allowDowngrade, onCheckedChange = { allowDowngrade = it }, modifier = Modifier.weight(1f))
                    SpatialToggleRow("安装完成后自动删除安装包", checked = deleteAfter, onCheckedChange = { deleteAfter = it }, modifier = Modifier.weight(1f))
                }
            }
        }

        item {
            SpatialGlassSurface(padding = PaddingValues(18.dp)) {
                SpatialSectionHeader("通过 URL 下载并自动安装", "支持直链 APK/XAPK/压缩包，下载后自动校验解压安装")
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = urlInput,
                        onValueChange = { urlInput = it },
                        label = { Text("输入合法资源直链 URL (https://...)") },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    SpatialActionButton(
                        text = "下载并安装",
                        icon = Icons.Rounded.Download,
                        accent = tokens.accentGreen,
                        onClick = {
                            if (urlInput.startsWith("http")) {
                                vm.enqueueDownload(urlInput.trim(), autoExtract = true, autoInstall = true)
                                urlInput = ""
                            }
                        }
                    )
                }
            }
        }

        item { SpatialSectionHeader("安装任务队列与诊断日志", "自动检测签名冲突、版本冲突、ABI 与完整性") }

        if (queue.isEmpty()) {
            item {
                GlassEmptyState("当前没有安装任务", "可在上方输入路径，或在「文件管理器」中直接点击 APK/XAPK 发起安装", Icons.Rounded.InstallMobile)
            }
        } else {
            items(queue, key = { it.id }) { task ->
                SpatialGlassSurface(cornerRadius = 18.dp, padding = PaddingValues(14.dp)) {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("${task.fileName} (${task.format.name})", style = MaterialTheme.typography.titleSmall, color = tokens.textPrimary)
                            Text(task.message, style = MaterialTheme.typography.bodySmall, color = tokens.textSecondary)
                            task.errorDiagnosis?.let { diag ->
                                Spacer(Modifier.height(4.dp))
                                Text(diag, style = MaterialTheme.typography.bodySmall, color = tokens.accentRed)
                            }
                        }
                        StatusChip(
                            label = task.status.name,
                            color = when (task.status) {
                                InstallTaskStatus.SUCCEEDED -> tokens.accentGreen
                                InstallTaskStatus.FAILED -> tokens.accentRed
                                else -> tokens.accentBlue
                            }
                        )
                    }
                    if (task.status !in setOf(InstallTaskStatus.SUCCEEDED, InstallTaskStatus.FAILED, InstallTaskStatus.CANCELLED)) {
                        Spacer(Modifier.height(8.dp))
                        LinearProgressIndicator(progress = { task.progress }, modifier = Modifier.fillMaxWidth())
                    }
                }
            }
        }
    }
}

@Composable
internal fun SpatialLauncherContent(vm: OmniQuestViewModel) {
    val tokens = LocalSpatialTokens.current
    val apps by vm.apps.collectAsState()
    val userApps = remember(apps) { apps.filter { !it.isSystemApp && !it.isHidden } }
    val dockApps = remember(userApps) { userApps.filter { it.inDock || it.isFavorite }.take(6) }

    Column(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        SpatialSectionHeader(
            title = "空间应用启动器",
            subtitle = "点击应用自动联动已绑定的画质优化配置（独立空间启动器，不替换 Horizon OS 系统桌面）"
        )
        LazyVerticalGrid(
            columns = GridCells.Adaptive(minSize = 185.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.weight(1f)
        ) {
            items(userApps, key = { it.packageName }) { app ->
                SpatialGlassSurface(
                    cornerRadius = 22.dp,
                    padding = PaddingValues(14.dp),
                    onClick = { vm.launchApp(app) }
                ) {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        StatusChip(app.displayType.label, tokens.textSecondary)
                        if (app.boundProfileId != null) StatusChip("已优化", tokens.accentGreen)
                    }
                    Spacer(Modifier.height(14.dp))
                    Text(app.effectiveLabel, style = MaterialTheme.typography.titleMedium, color = tokens.textPrimary, maxLines = 1)
                    Text(app.groupName.ifBlank { app.originCategory.label }, style = MaterialTheme.typography.bodySmall, color = tokens.textTertiary, maxLines = 1)
                }
            }
        }

        // Spatial Dock
        if (dockApps.isNotEmpty()) {
            SpatialGlassSurface(elevated = true, cornerRadius = 999.dp, padding = PaddingValues(horizontal = 16.dp, vertical = 10.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Dock", style = MaterialTheme.typography.labelSmall, color = tokens.textTertiary)
                    dockApps.forEach { app ->
                        SpatialActionButton(app.effectiveLabel.take(10), compact = true, onClick = { vm.launchApp(app) })
                    }
                }
            }
        }
    }
}
