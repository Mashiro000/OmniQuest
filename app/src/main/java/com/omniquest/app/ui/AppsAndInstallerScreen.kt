package com.omniquest.app.ui

import android.graphics.drawable.Drawable
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.InstallMobile
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.PowerSettingsNew
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.SportsEsports
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.StarBorder
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import coil.compose.AsyncImage
import com.omniquest.app.OmniQuestViewModel
import com.omniquest.core.designsystem.GlassEmptyState
import com.omniquest.core.designsystem.LinearProgressIndicator
import com.omniquest.core.designsystem.LocalSpatialTokens
import com.omniquest.core.designsystem.OutlinedTextField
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
import dev.questui.QuestButton
import dev.questui.QuestButtonSize
import dev.questui.QuestPrompt
import dev.questui.QuestPromptAction
import dev.questui.QuestPromptRole
import dev.questui.QuestSegmentedControl
import dev.questui.QuestSeparator
import dev.questui.QuestTextField
import dev.questui.QuestTextFieldShape
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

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

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AppManagerContent(
    vm: OmniQuestViewModel,
    embeddedMasterDetail: Boolean = false,
    onBack: (() -> Unit)? = null
) {
    val context = LocalContext.current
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
    var mainTab by remember { mutableIntStateOf(0) } // 0:全部 1:VR·MR 2:2D 3:收藏 4:系统
    var sourceFilter by remember { mutableIntStateOf(0) } // 0:全部来源 1:官方 2:第三方 3:未知 4:高频
    var sortMode by remember { mutableIntStateOf(0) } // 0:名称 1:大小 2:高频
    var selectedApp by remember { mutableStateOf<InstalledAppInfo?>(null) }
    var permissionApp by remember { mutableStateOf<InstalledAppInfo?>(null) }
    var confirmUninstall by remember { mutableStateOf<InstalledAppInfo?>(null) }

    val userApps = remember(apps) { apps.filter { !it.isSystemApp } }
    val vrCount = remember(userApps) { userApps.count { it.displayType == AppDisplayType.VR } }
    val mrCount = remember(userApps) { userApps.count { it.displayType == AppDisplayType.MR } }
    val flat2dCount = remember(userApps) { userApps.count { it.displayType == AppDisplayType.FLAT_2D } }
    val systemCount = remember(apps) { apps.count { it.isSystemApp } }
    val optimizedCount = remember(userApps) { userApps.count { it.boundProfileId != null } }
    val favCount = remember(userApps) { userApps.count { it.isFavorite } }

    val filtered = remember(apps, query, mainTab, sourceFilter, sortMode) {
        apps.filter { app ->
            val matchMain = when (mainTab) {
                0 -> !app.isSystemApp
                1 -> !app.isSystemApp && (app.displayType == AppDisplayType.VR || app.displayType == AppDisplayType.MR)
                2 -> !app.isSystemApp && app.displayType == AppDisplayType.FLAT_2D
                3 -> !app.isSystemApp && app.isFavorite
                else -> app.isSystemApp
            }
            val matchSource = when (sourceFilter) {
                1 -> app.originCategory == AppOriginCategory.OFFICIAL
                2 -> app.originCategory == AppOriginCategory.THIRD_PARTY
                3 -> app.originCategory == AppOriginCategory.UNKNOWN_SOURCE
                4 -> app.launchCount >= 3
                else -> true
            }
            val matchQuery = query.isBlank() ||
                app.effectiveLabel.contains(query, true) ||
                app.packageName.contains(query, true)
            matchMain && matchSource && matchQuery
        }.let { list ->
            when (sortMode) {
                1 -> list.sortedByDescending { it.apkSizeBytes }
                2 -> list.sortedWith(compareByDescending<InstalledAppInfo> { it.launchCount }.thenByDescending { it.totalUsageMs })
                else -> list.sortedBy { it.effectiveLabel.lowercase() }
            }
        }
    }

    if (embeddedMasterDetail) {
        val navItems = remember(userApps.size, vrCount, mrCount, flat2dCount, favCount, systemCount) {
            listOf(
                MasterDetailNavItem("0", "全部应用", Icons.Rounded.Apps, "${userApps.size}"),
                MasterDetailNavItem("1", "VR · MR", Icons.Rounded.SportsEsports, "${vrCount + mrCount}"),
                MasterDetailNavItem("2", "2D 应用", Icons.Rounded.Layers, "$flat2dCount"),
                MasterDetailNavItem("3", "我的收藏", Icons.Rounded.Star, if (favCount > 0) "$favCount" else ""),
                MasterDetailNavItem("4", "系统组件", Icons.Rounded.Memory, "$systemCount"),
                MasterDetailNavItem("5", "自启动管理", Icons.Rounded.PowerSettingsNew, "")
            )
        }
        val tabMeta = when (mainTab) {
            1 -> "VR · MR 应用" to "原生头显游戏与混合现实应用，支持画质联动与一键启动。"
            2 -> "2D 应用" to "侧载工具与日常 2D 空间应用，支持权限管理与提取 APK。"
            3 -> "我的收藏" to "已标星置顶的常用应用列表。"
            4 -> "系统组件" to "Horizon OS 内置组件与系统服务，操作前请谨慎确认。"
            else -> "全部应用" to "共 ${userApps.size} 个用户应用 · VR $vrCount · MR $mrCount · 已优化 $optimizedCount"
        }
        val sourceLabels = listOf("全部来源", "官方", "第三方", "未知", "高频")

        SpatialMasterDetailShell(
            sectionTitle = when {
                selectedApp != null -> selectedApp!!.effectiveLabel
                mainTab == 5 -> "自启动管理"
                else -> "应用管理"
            },
            backLabel = if (selectedApp != null) "返回列表" else "返回",
            onBack = {
                if (selectedApp != null) selectedApp = null
                else onBack?.invoke()
            },
            topBarTrailing = {
                if (mainTab == 5) {
                    // Self-contained header controls inside AppManagerStartupPane
                } else if (selectedApp == null) {
                    Row(
                        modifier = Modifier
                            .width(176.dp)
                            .clip(RoundedCornerShape(9.dp))
                            .background(Color.White.copy(alpha = 0.09f))
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Search,
                            contentDescription = null,
                            tint = Color.White.copy(alpha = 0.54f),
                            modifier = Modifier.size(14.dp)
                        )
                        Box(modifier = Modifier.weight(1f)) {
                            if (query.isEmpty()) {
                                Text("搜索应用或包名…", color = Color.White.copy(alpha = 0.42f), fontSize = 12.sp)
                            }
                            BasicTextField(
                                value = query,
                                onValueChange = { query = it },
                                singleLine = true,
                                textStyle = TextStyle(color = Color.White, fontSize = 12.sp),
                                cursorBrush = SolidColor(Color.White),
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                        if (query.isNotEmpty()) {
                            Icon(
                                imageVector = Icons.Rounded.Close,
                                contentDescription = "清除",
                                tint = Color.White.copy(alpha = 0.56f),
                                modifier = Modifier
                                    .size(14.dp)
                                    .clickable { query = "" }
                            )
                        }
                    }
                    CleanActionBtn("安装应用") { openToolWindow(context, "installerx") }
                    CleanActionBtn("全局权限") { openToolWindow(context, "appops") }
                    CleanActionBtn(if (loading) "刷新中" else "刷新", enabled = !loading) { vm.refreshApps() }
                } else {
                    CleanActionBtn("权限控制") { permissionApp = selectedApp }
                }
            },
            navItems = navItems,
            selectedId = mainTab.toString(),
            onSelectNav = { id ->
                selectedApp = null
                mainTab = id.toIntOrNull() ?: 0
            }
        ) {
            val detail = selectedApp
            if (mainTab == 5) {
                AppManagerStartupPane(vm = vm)
            } else if (detail != null) {
                AppDetailRightPane(
                    app = detail,
                    vm = vm,
                    profiles = profiles,
                    modifiedPermCount = modifiedCountByPkg[detail.packageName] ?: 0,
                    guardedRuleCount = guardedCountByPkg[detail.packageName] ?: 0,
                    onOpenPermissions = { permissionApp = detail },
                    onRequestUninstall = {
                        selectedApp = null
                        confirmUninstall = detail
                    },
                    onSaved = { vm.showNotice("已保存「${detail.effectiveLabel}」设置") },
                )
            } else {
            Column(
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(tabMeta.first, color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
                        Text(
                            text = tabMeta.second,
                            color = Color.White.copy(alpha = 0.62f),
                            fontSize = 12.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    val sortLabels = listOf("按名称", "按大小", "按高频")
                    Text(
                        text = "排序：${sortLabels[sortMode]}",
                        color = Color.White.copy(alpha = 0.72f),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(Color.White.copy(alpha = 0.08f))
                            .clickable { sortMode = (sortMode + 1) % sortLabels.size }
                            .padding(horizontal = 10.dp, vertical = 5.dp)
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    sourceLabels.forEachIndexed { idx, label ->
                        val selected = sourceFilter == idx
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .background(if (selected) Color.White.copy(alpha = 0.22f) else Color.White.copy(alpha = 0.08f))
                                .clickable { sourceFilter = idx }
                                .padding(horizontal = 11.dp, vertical = 5.dp)
                        ) {
                            Text(
                                text = label,
                                color = if (selected) Color.White else Color.White.copy(alpha = 0.70f),
                                fontSize = 12.sp,
                                fontWeight = if (selected) FontWeight.Medium else FontWeight.Normal
                            )
                        }
                    }
                }

                when {
                    loading -> Box(modifier = Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                        Text("正在扫描已安装应用…", color = Color.White.copy(alpha = 0.60f), fontSize = 13.sp)
                    }

                    filtered.isEmpty() -> Box(modifier = Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                        Text("未找到匹配的应用，请切换分类或清空搜索词", color = Color.White.copy(alpha = 0.56f), fontSize = 13.sp)
                    }

                    else -> LazyColumn(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        items(filtered.size, key = { idx -> filtered[idx].packageName }) { index ->
                            val app = filtered[index]
                            SpatialCompactAppRow(
                                app = app,
                                showDivider = index < filtered.lastIndex,
                                onClick = { selectedApp = app },
                                onLaunch = { vm.launchApp(app) }
                            )
                        }
                    }
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "当前显示 ${filtered.size} 项 · 已优化 $optimizedCount 项 · 收藏 $favCount 项",
                        color = Color.White.copy(alpha = 0.66f),
                        fontSize = 12.sp
                    )
                    Text(
                        text = "点击应用可查看详情、自启动、权限、备份或卸载",
                        color = Color.White.copy(alpha = 0.46f),
                        fontSize = 11.sp
                    )
                }
            }
            }
        }
    } else {
        VisionContentList {
            item(key = "apps_hero") {
                VisionHeroStatusCard(
                    icon = Icons.Rounded.Apps,
                    accent = VisionTokens.Blue,
                    title = "已安装 ${userApps.size} 个应用",
                    badgeText = if (loading) "扫描中" else "共 ${apps.size}",
                    subtitle = "VR $vrCount · MR $mrCount · 已优化 $optimizedCount · 收藏 $favCount",
                    trailing = {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            VisionGlassActionButton(
                                label = "安装应用",
                                style = VisionButtonStyle.Secondary,
                                icon = Icons.Rounded.InstallMobile,
                                onClick = { openToolWindow(context, "installerx") }
                            )
                            VisionGlassActionButton(
                                label = "全局权限",
                                style = VisionButtonStyle.Secondary,
                                icon = Icons.Rounded.Security,
                                onClick = { openToolWindow(context, "appops") }
                            )
                            VisionCircleGlassButton(contentDescription = "刷新应用列表", onClick = { vm.refreshApps() }) {
                                Icon(Icons.Rounded.Refresh, contentDescription = null, tint = VisionTokens.TextPrimary, modifier = Modifier.size(19.dp))
                            }
                        }
                    }
                )
            }

            item(key = "apps_controls") {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    QuestTextField(
                        value = query,
                        onValueChange = { query = it },
                        label = "搜索应用",
                        placeholder = "搜索应用名称或包名…",
                        shape = QuestTextFieldShape.Pill,
                        modifier = Modifier.fillMaxWidth()
                    )
                    QuestSegmentedControl(
                        labels = listOf("全部", "VR·MR", "2D", "收藏", "系统"),
                        selected = mainTab,
                        onSelect = { mainTab = it },
                        modifier = Modifier.fillMaxWidth()
                    )
                    QuestSegmentedControl(
                        labels = listOf("全部来源", "官方", "第三方", "未知", "高频"),
                        selected = sourceFilter,
                        onSelect = { sourceFilter = it },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }

            when {
                loading -> item(key = "apps_loading") {
                    VisionGroup {
                        VisionRow(
                            title = "正在扫描已安装应用…",
                            subtitle = "读取 Manifest 显示类型与权限元数据",
                            icon = Icons.Rounded.Apps,
                            iconTint = VisionTokens.Blue
                        )
                    }
                }

                filtered.isEmpty() -> item(key = "apps_empty") {
                    VisionGroup {
                        VisionRow(
                            title = "未找到匹配应用",
                            subtitle = "尝试调整搜索关键词或切换顶部分类筛选",
                            icon = Icons.Rounded.Apps,
                            iconTint = VisionTokens.TextSecondary
                        )
                    }
                }

                else -> item(key = "apps_list") {
                    VisionGroup(title = "应用列表 (${filtered.size})") {
                        filtered.forEachIndexed { index, app ->
                            VisionAppRow(
                                app = app,
                                showDivider = index < filtered.lastIndex,
                                onClick = { selectedApp = app },
                                onLaunch = { vm.launchApp(app) }
                            )
                        }
                    }
                }
            }
        }
    }

    if (!embeddedMasterDetail) {
    selectedApp?.let { app ->
        var customName by remember(app.packageName) { mutableStateOf(app.customLabel.orEmpty()) }
        var group by remember(app.packageName) { mutableStateOf(app.groupName) }
        var boundProfile by remember(app.packageName) { mutableStateOf(app.boundProfileId.orEmpty()) }
        val modCount = modifiedCountByPkg[app.packageName] ?: 0
        val guardCount = guardedCountByPkg[app.packageName] ?: 0

        Dialog(onDismissRequest = { selectedApp = null }) {
            QuestPrompt(
                title = app.effectiveLabel,
                message = buildString {
                    append("${app.packageName} · v${app.versionName} (${app.versionCode})")
                    append("\n来源：${app.originCategory.label} · 权限：${app.grantedPermissions.size}/${app.requestedPermissions.size}")
                    if (modCount > 0) append(" · 权限已改 $modCount")
                    if (guardCount > 0) append(" · 已守护 $guardCount")
                    if (app.totalUsageMs > 0) append(" · 累计 ${app.totalUsageMs / 60000} 分钟")
                    if (app.launchCount > 0) append(" · 启动 ${app.launchCount} 次")
                },
                containerColor = VisionTokens.PromptSurface,
                modifier = Modifier.widthIn(min = 440.dp, max = 580.dp)
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    QuestTextField(
                        value = customName,
                        onValueChange = { customName = it },
                        label = "自定义显示名称",
                        placeholder = "自定义显示名称",
                        modifier = Modifier.fillMaxWidth()
                    )
                    QuestTextField(
                        value = group,
                        onValueChange = { group = it },
                        label = "所属分组/文件夹",
                        placeholder = "所属分组/文件夹",
                        modifier = Modifier.fillMaxWidth()
                    )
                    if (profiles.isNotEmpty()) {
                        Text("绑定启动画质配置", color = VisionTokens.TextSecondary, fontSize = 13.sp)
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            profiles.take(4).forEach { p ->
                                QuestButton(
                                    label = p.name.take(8),
                                    size = QuestButtonSize.Small,
                                    selected = boundProfile == p.id,
                                    onClick = { boundProfile = if (boundProfile == p.id) "" else p.id }
                                )
                            }
                        }
                    }
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        QuestButton(
                            label = if (app.isFavorite) "取消收藏" else "收藏",
                            size = QuestButtonSize.Small,
                            selected = app.isFavorite,
                            leadingIcon = { tint ->
                                Icon(
                                    if (app.isFavorite) Icons.Rounded.Star else Icons.Rounded.StarBorder,
                                    null, tint = tint, modifier = Modifier.size(15.dp)
                                )
                            },
                            onClick = { vm.toggleAppFavorite(app) }
                        )
                        QuestButton(
                            label = if (app.inDock) "移出 Dock" else "固定 Dock",
                            size = QuestButtonSize.Small,
                            selected = app.inDock,
                            onClick = { vm.toggleAppDock(app) }
                        )
                        QuestButton(
                            label = "权限控制",
                            size = QuestButtonSize.Small,
                            leadingIcon = { tint -> Icon(Icons.Rounded.Security, null, tint = tint, modifier = Modifier.size(15.dp)) },
                            onClick = { selectedApp = null; permissionApp = app }
                        )
                        QuestButton(
                            label = "画质优化",
                            size = QuestButtonSize.Small,
                            leadingIcon = { tint -> Icon(Icons.Rounded.Speed, null, tint = tint, modifier = Modifier.size(15.dp)) },
                            onClick = {
                                selectedApp = null
                                com.omniquest.app.nav.QuestNavState.navigate(com.omniquest.app.nav.TopLevelCategory.Overview, "qgo_hub")
                            }
                        )
                        QuestButton(
                            label = "独立音量",
                            size = QuestButtonSize.Small,
                            leadingIcon = { tint -> Icon(Icons.AutoMirrored.Rounded.VolumeUp, null, tint = tint, modifier = Modifier.size(15.dp)) },
                            onClick = { selectedApp = null; openToolWindow(context, "appvolume") }
                        )
                        QuestButton(
                            label = "强行停止",
                            size = QuestButtonSize.Small,
                            leadingIcon = { tint -> Icon(Icons.Rounded.Stop, null, tint = tint, modifier = Modifier.size(15.dp)) },
                            onClick = { vm.forceStopApp(app.packageName) }
                        )
                        if (!app.isSystemApp) {
                            QuestButton(
                                label = "卸载",
                                size = QuestButtonSize.Small,
                                leadingIcon = { tint -> Icon(Icons.Rounded.Delete, null, tint = tint, modifier = Modifier.size(15.dp)) },
                                onClick = { selectedApp = null; confirmUninstall = app }
                            )
                        }
                        QuestButton("提取 APK", size = QuestButtonSize.Small, onClick = { vm.extractApk(app) })
                        QuestButton("备份应用", size = QuestButtonSize.Small, onClick = { vm.backupApp(app) })
                        QuestButton("清除数据", size = QuestButtonSize.Small, onClick = {
                            vm.runAdbCommand("pm clear ${app.packageName}", "APPS") { vm.showNotice("清数据结果: $it") }
                        })
                        QuestButton(if (app.isEnabled) "停用应用" else "启用应用", size = QuestButtonSize.Small, onClick = {
                            val act = if (app.isEnabled) "disable-user --user 0" else "enable"
                            vm.runAdbCommand("pm $act ${app.packageName}", "APPS") { vm.refreshApps() }
                        })
                        QuestButton("系统详情", size = QuestButtonSize.Small, onClick = { vm.container.appService.openAppDetailsSettings(app.packageName) })
                    }
                }
                QuestSeparator()
                Column(modifier = Modifier.fillMaxWidth()) {
                    QuestPromptAction(
                        label = "保存",
                        role = QuestPromptRole.PRIMARY,
                        onClick = {
                            vm.updateAppCustomMeta(app.packageName, customName, group, boundProfile.ifBlank { null })
                            selectedApp = null
                        }
                    )
                    QuestPromptAction(
                        label = "关闭",
                        role = QuestPromptRole.SECONDARY,
                        onClick = { selectedApp = null }
                    )
                }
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
        Dialog(onDismissRequest = { confirmUninstall = null }) {
            QuestPrompt(
                title = "确认卸载 ${app.effectiveLabel}？",
                message = "包名：${app.packageName}\n卸载后应用数据将被清除，如需保留请先在应用详情中点击「备份应用」。",
                containerColor = VisionTokens.PromptSurface,
                modifier = Modifier.widthIn(min = 340.dp, max = 440.dp)
            ) {
                QuestSeparator()
                Column(Modifier.fillMaxWidth()) {
                    QuestPromptAction(
                        label = "卸载",
                        role = QuestPromptRole.DESTRUCTIVE,
                        onClick = {
                            vm.uninstallApp(app.packageName)
                            confirmUninstall = null
                        }
                    )
                    QuestPromptAction(
                        label = "取消",
                        role = QuestPromptRole.SECONDARY,
                        onClick = { confirmUninstall = null }
                    )
                }
            }
        }
    }
}

@Composable
private fun SpatialCompactAppRow(
    app: InstalledAppInfo,
    showDivider: Boolean,
    onClick: () -> Unit,
    onLaunch: () -> Unit
) {
    val context = LocalContext.current
    val icon by produceState<Drawable?>(null, app.packageName, app.updatedTimeMs) {
        value = withContext(Dispatchers.IO) {
            runCatching { context.packageManager.getApplicationIcon(app.packageName) }.getOrNull()
        }
    }
    val metaText = remember(app) {
        buildString {
            append(app.displayType.label)
            if (app.originCategory != AppOriginCategory.OFFICIAL) {
                append(" · ")
                append(app.originCategory.label)
            }
            if (app.inDock) append(" · Dock")
            if (app.isFavorite) append(" · 已收藏")
            if (!app.isEnabled) append(" · 已停用")
        }
    }

    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .clickable(onClick = onClick)
                .padding(horizontal = 8.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .clip(RoundedCornerShape(9.dp))
                    .background(Color.White.copy(alpha = 0.09f)),
                contentAlignment = Alignment.Center
            ) {
                if (icon != null) {
                    AsyncImage(
                        model = icon,
                        contentDescription = null,
                        modifier = Modifier
                            .size(34.dp)
                            .clip(RoundedCornerShape(8.dp))
                    )
                } else {
                    Icon(
                        imageVector = Icons.Rounded.Apps,
                        contentDescription = null,
                        tint = Color.White.copy(alpha = 0.78f),
                        modifier = Modifier.size(18.dp)
                    )
                }
            }

            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = app.effectiveLabel,
                    color = Color.White,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = metaText,
                    color = Color.White.copy(alpha = 0.52f),
                    fontSize = 11.5.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            if (app.boundProfileId != null) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(7.dp))
                        .background(Color(0xFF34D399).copy(alpha = 0.16f))
                        .padding(horizontal = 7.dp, vertical = 3.dp)
                ) {
                    Text("已优化", color = Color(0xFF34D399), fontSize = 11.sp, fontWeight = FontWeight.Medium)
                }
            }

            Text(
                text = formatSize(app.apkSizeBytes),
                color = Color.White.copy(alpha = 0.74f),
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium
            )

            Box(
                modifier = Modifier
                    .size(30.dp)
                    .clip(CircleShape)
                    .background(Color.White.copy(alpha = 0.12f))
                    .clickable(onClick = onLaunch),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Rounded.PlayArrow,
                    contentDescription = "启动 ${app.effectiveLabel}",
                    tint = Color.White,
                    modifier = Modifier.size(17.dp)
                )
            }

            Icon(
                imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                contentDescription = null,
                tint = Color.White.copy(alpha = 0.42f),
                modifier = Modifier.size(16.dp)
            )
        }
    }
}

@Composable
private fun VisionAppRow(
    app: InstalledAppInfo,
    showDivider: Boolean,
    onClick: () -> Unit,
    onLaunch: () -> Unit
) {
    val context = LocalContext.current
    val icon by produceState<Drawable?>(null, app.packageName, app.updatedTimeMs) {
        value = withContext(Dispatchers.IO) {
            runCatching { context.packageManager.getApplicationIcon(app.packageName) }.getOrNull()
        }
    }
    val interactions = remember { MutableInteractionSource() }
    val hovered by interactions.collectIsHoveredAsState()
    val focused by interactions.collectIsFocusedAsState()
    val bg by animateColorAsState(
        if (hovered || focused) Color.White.copy(alpha = 0.06f) else Color.Transparent,
        label = "VisionAppRowBg"
    )
    val summary = remember(app) {
        buildString {
            append(app.displayType.label)
            append(" · ")
            append(formatSize(app.apkSizeBytes))
            if (app.boundProfileId != null) append(" · 已优化")
            if (app.inDock) append(" · Dock")
            if (app.isFavorite) append(" · ★")
            if (!app.isEnabled) append(" · 已停用")
        }
    }

    Column(
        Modifier
            .fillMaxWidth()
            .background(bg)
            .clickable(interactionSource = interactions, indication = null, onClick = onClick)
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .heightIn(min = 64.dp)
                .padding(horizontal = 20.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Box(
                Modifier
                    .size(40.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(Color.White.copy(alpha = 0.08f)),
                contentAlignment = Alignment.Center
            ) {
                if (icon != null) {
                    AsyncImage(
                        model = icon,
                        contentDescription = null,
                        modifier = Modifier.size(38.dp).clip(RoundedCornerShape(9.dp))
                    )
                } else {
                    Icon(Icons.Rounded.Apps, contentDescription = null, tint = VisionTokens.Blue, modifier = Modifier.size(20.dp))
                }
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    app.effectiveLabel,
                    color = VisionTokens.TextPrimary,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    summary,
                    color = VisionTokens.TextSecondary,
                    fontSize = 13.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                VisionCircleGlassButton(contentDescription = "启动 ${app.effectiveLabel}", onClick = onLaunch) {
                    Icon(Icons.Rounded.PlayArrow, contentDescription = null, tint = VisionTokens.TextPrimary, modifier = Modifier.size(18.dp))
                }
                VisionChevronTrailing()
            }
        }
        if (showDivider) {
            HorizontalDivider(
                modifier = Modifier.padding(start = 74.dp, end = 20.dp),
                color = VisionTokens.Divider
            )
        }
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
