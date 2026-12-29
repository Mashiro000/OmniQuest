package com.omniquest.app.accessibility

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ReceiptLong
import androidx.compose.material.icons.rounded.AccessibilityNew
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.FilterAltOff
import androidx.compose.material.icons.rounded.HealthAndSafety
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.LockOpen
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.PushPin
import androidx.compose.material.icons.rounded.RadioButtonUnchecked
import androidx.compose.material.icons.rounded.ReceiptLong
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.StarBorder
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.omniquest.core.designsystem.OmniVisionMenuDivider
import com.omniquest.core.designsystem.OmniVisionMenuRow
import com.omniquest.core.designsystem.OmniVisionMenuSurface
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.hazeSource
import kotlinx.coroutines.delay
import com.omniquest.app.OmniQuestViewModel
import com.omniquest.app.appvolume.rememberAppIconBitmap
import com.omniquest.app.ui.CleanActionBtn
import com.omniquest.app.ui.MasterDetailNavItem
import com.omniquest.app.ui.SpatialMasterDetailShell
import com.omniquest.app.ui.VisionButtonStyle
import com.omniquest.app.ui.VisionChevronTrailing
import com.omniquest.app.ui.VisionCircleGlassButton
import com.omniquest.app.ui.VisionContentList
import com.omniquest.app.ui.VisionGlassActionButton
import com.omniquest.app.ui.VisionGroup
import com.omniquest.app.ui.VisionHeroStatusCard
import com.omniquest.app.ui.VisionNavEntry
import com.omniquest.app.ui.VisionRow
import com.omniquest.app.ui.VisionStatusBadge
import com.omniquest.app.ui.VisionToggleRow
import com.omniquest.app.ui.VisionTokens
import com.omniquest.app.ui.openToolWindow
import com.omniquest.core.model.InstalledAppInfo
import dev.questui.QuestSegmentedControl
import dev.questui.QuestTextField
import dev.questui.QuestTextFieldShape
import dev.questui.QuestToggle
import kotlinx.coroutines.launch

internal enum class A11yNavTab(
    val id: String,
    val label: String,
    val icon: ImageVector,
    val group: String
) {
    SERVICES("services", "服务管理", Icons.Rounded.AccessibilityNew, ""),
    KEEP_ALIVE("keepalive", "保活与恢复", Icons.Rounded.Shield, ""),
    LOCAL_DISABLE("local_disable", "局部关闭", Icons.Rounded.FilterAltOff, ""),
    LOGS("logs", "运行日志", Icons.AutoMirrored.Rounded.ReceiptLong, "工具与设置"),
    SETTINGS("settings", "权限与设置", Icons.Rounded.Settings, "工具与设置")
}

@Composable
fun AccessibilityManagerScreen(vm: OmniQuestViewModel, embedded: Boolean = false) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val controller = vm.container.accessibilityManager

    val config by controller.config.collectAsState()
    val services by controller.services.collectAsState()
    val perms by controller.permissions.collectAsState()
    val logs by controller.logs.collectAsState()
    val foregroundPkg by controller.foregroundPackage.collectAsState()
    val isCheckingCrash by controller.isCheckingCrash.collectAsState()
    val installedApps by vm.apps.collectAsState()

    var currentTab by remember { mutableStateOf(A11yNavTab.SERVICES) }
    var detailServiceId by remember { mutableStateOf<String?>(null) }
    var localDisableEditServiceId by remember { mutableStateOf<String?>(null) }
    var serviceQuery by remember { mutableStateOf("") }
    var banner by remember { mutableStateOf<String?>(null) }
    val a11yPrefs = remember(context) {
        context.getSharedPreferences(AccessibilityStore.PREFS_NAME, android.content.Context.MODE_PRIVATE)
    }
    var showGestureBarWarning by remember {
        mutableStateOf(!a11yPrefs.getBoolean(AccessibilityStore.KEY_GESTURE_BAR_WARNING_ACK, false))
    }
    val a11yHazeState = remember { HazeState() }

    LaunchedEffect(Unit) {
        controller.refreshAll()
        if (installedApps.isEmpty()) vm.refreshApps()
    }

    val enabledCount = remember(services) { services.count { it.isEnabled } }
    val lockedCount = remember(services) { services.count { it.isLocked } }
    val crashedCount = remember(services) { services.count { it.isCrashed } }

    val navEntries = remember(enabledCount, lockedCount, config.localDisableServices.size, logs.size) {
        A11yNavTab.entries.map { tab ->
            VisionNavEntry(
                id = tab.id,
                label = tab.label,
                icon = tab.icon,
                count = when (tab) {
                    A11yNavTab.SERVICES -> enabledCount.takeIf { it > 0 }?.toString()
                    A11yNavTab.KEEP_ALIVE -> lockedCount.takeIf { it > 0 }?.toString()
                    A11yNavTab.LOCAL_DISABLE -> config.localDisableServices.size.takeIf { it > 0 }?.toString()
                    A11yNavTab.LOGS -> logs.size.takeIf { it > 0 }?.toString()
                    A11yNavTab.SETTINGS -> null
                },
                group = tab.group
            )
        }
    }

    val detailService = remember(detailServiceId, services) {
        detailServiceId?.let { id -> services.firstOrNull { ComponentIdHelper.matches(it.componentId, id) } }
    }
    val localEditService = remember(localDisableEditServiceId, services) {
        localDisableEditServiceId?.let { id -> services.firstOrNull { ComponentIdHelper.matches(it.componentId, id) } }
    }

    val pageTitle = when {
        detailService != null -> detailService.appLabel
        localEditService != null -> "局部关闭 · ${localEditService.appLabel}"
        else -> currentTab.label
    }

    val hasSubPage = detailService != null || localEditService != null

    Box(Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxSize().hazeSource(a11yHazeState)) {
            SpatialMasterDetailShell(
                sectionTitle = if (hasSubPage) pageTitle else "无障碍管理",
                backLabel = if (hasSubPage) "返回" else if (embedded) "返回" else "关闭",
                onBack = {
                    if (localDisableEditServiceId != null) {
                        localDisableEditServiceId = null
                    } else if (detailServiceId != null) {
                        detailServiceId = null
                    } else if (embedded) {
                        com.omniquest.app.nav.QuestNavState.navigate(
                            com.omniquest.app.nav.TopLevelCategory.Overview,
                            "device",
                        )
                    }
                },
                navItems = navEntries.map { entry ->
                    MasterDetailNavItem(
                        id = entry.id,
                        title = entry.label,
                        icon = entry.icon,
                        countText = entry.count.orEmpty(),
                    )
                },
                selectedId = currentTab.id,
                onSelectNav = { id ->
                    detailServiceId = null
                    localDisableEditServiceId = null
                    currentTab = A11yNavTab.entries.firstOrNull { it.id == id } ?: A11yNavTab.SERVICES
                },
                topBarTrailing = {
                    if (!hasSubPage) {
                        when (currentTab) {
                            A11yNavTab.SERVICES, A11yNavTab.KEEP_ALIVE -> {
                                CleanActionBtn(
                                    if (config.oneKeyPaused) "恢复全部" else "一键暂停",
                                ) {
                                    scope.launch {
                                        val res = controller.toggleOneKeyPause()
                                        banner = res.getOrElse { it.message ?: "操作失败" }
                                    }
                                }
                                CleanActionBtn(
                                    if (crashedCount > 0) "修复崩溃($crashedCount)" else "检测崩溃",
                                    enabled = !isCheckingCrash,
                                ) {
                                    scope.launch {
                                        val res = controller.checkAndRepairCrashedServices("手动检测", forceRepairAll = false)
                                        banner = res.getOrElse { it.message ?: "检测失败" }
                                    }
                                }
                                CleanActionBtn("刷新") {
                                    scope.launch {
                                        controller.refreshAll()
                                        banner = "已刷新无障碍服务状态"
                                    }
                                }
                            }

                            A11yNavTab.LOGS -> {
                                CleanActionBtn("清空日志", enabled = logs.isNotEmpty()) {
                                    controller.clearLogs()
                                    banner = "已清空无障碍运行日志"
                                }
                            }

                            else -> Unit
                        }
                    }
                },
            ) {
                Column(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    banner?.let { msg ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(Color.White.copy(alpha = 0.12f))
                                .clickable { banner = null }
                                .padding(horizontal = 14.dp, vertical = 9.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = msg,
                                color = Color.White,
                                fontSize = 12.5.sp,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            Text("知道了", color = Color(0xFF60A5FA), fontSize = 12.sp, fontWeight = FontWeight.Medium)
                        }
                    }
                    Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
        when {
            localEditService != null -> LocalDisableAppPickerSubPage(
                service = localEditService,
                installedApps = installedApps,
                onSavePackages = { pkgs ->
                    controller.setLocalDisableAppsForService(localEditService.componentId, pkgs)
                    banner = "已更新「${localEditService.appLabel}」的局部关闭名单（${pkgs.size} 个应用）"
                    localDisableEditServiceId = null
                }
            )

            detailService != null -> ServiceDetailSubPage(
                service = detailService,
                perms = perms,
                controller = controller,
                onOpenLocalDisablePicker = { localDisableEditServiceId = detailService.componentId },
                onNotice = { banner = it }
            )

            else -> when (currentTab) {
                A11yNavTab.SERVICES -> ServicesTab(
                    services = services,
                    config = config,
                    perms = perms,
                    query = serviceQuery,
                    controller = controller,
                    onOpenDetail = { detailServiceId = it },
                    onJumpSettings = { currentTab = A11yNavTab.SETTINGS },
                    onNotice = { banner = it }
                )

                A11yNavTab.KEEP_ALIVE -> KeepAliveAndRecoveryTab(
                    services = services,
                    config = config,
                    perms = perms,
                    isCheckingCrash = isCheckingCrash,
                    controller = controller,
                    onOpenDetail = { detailServiceId = it },
                    onNotice = { banner = it }
                )

                A11yNavTab.LOCAL_DISABLE -> LocalDisableTab(
                    services = services,
                    config = config,
                    foregroundPkg = foregroundPkg,
                    perms = perms,
                    controller = controller,
                    onEditServiceApps = { localDisableEditServiceId = it },
                    onNotice = { banner = it }
                )

                A11yNavTab.LOGS -> AccessibilityLogsTab(
                    logs = logs,
                    controller = controller,
                    onNotice = { banner = it }
                )

                A11yNavTab.SETTINGS -> AccessibilitySettingsTab(
                    config = config,
                    perms = perms,
                    controller = controller,
                    onNotice = { banner = it }
                )
            }
        }
                    }
                }
            }
        }
        if (showGestureBarWarning) {
            GestureBarRiskWarningDialog(
                hazeState = a11yHazeState,
                onConfirm = {
                    a11yPrefs.edit().putBoolean(AccessibilityStore.KEY_GESTURE_BAR_WARNING_ACK, true).apply()
                    showGestureBarWarning = false
                }
            )
        }
    }
}

@Composable
private fun ServicesTab(
    services: List<AccessibilityServiceEntry>,
    config: AccessibilityManagerConfig,
    perms: AccessibilityPermissionSnapshot,
    query: String,
    controller: AccessibilityManagerController,
    onOpenDetail: (String) -> Unit,
    onJumpSettings: () -> Unit,
    onNotice: (String) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var filterIndex by remember { mutableIntStateOf(0) }
    val filterLabels = remember { listOf("全部", "已开启", "已锁定", "收藏") }

    val enabledCount = remember(services) { services.count { it.isEnabled } }
    val lockedCount = remember(services) { services.count { it.isLocked } }
    val crashedCount = remember(services) { services.count { it.isCrashed } }

    val filtered = remember(services, query, filterIndex, config.userAppsOnly) {
        val q = query.trim().lowercase()
        services.filter { item ->
            if (config.userAppsOnly && item.isSystemApp && !item.isLocked && !item.isEnabled) return@filter false
            val matchesFilter = when (filterIndex) {
                1 -> item.isEnabled
                2 -> item.isLocked
                3 -> item.isFavorite
                else -> true
            }
            if (!matchesFilter) return@filter false
            if (q.isEmpty()) true
            else item.appLabel.lowercase().contains(q) ||
                item.serviceLabel.lowercase().contains(q) ||
                item.packageName.lowercase().contains(q)
        }
    }

    Column(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        // 简洁状态头（匹配 SpatialMasterDetailShell 风格，不再使用旧插件 VisionHeroStatusCard）
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(Color.White.copy(alpha = 0.07f))
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = "已开启 $enabledCount 项 · 加锁保活 $lockedCount 项" +
                        if (crashedCount > 0) " · 崩溃 $crashedCount" else "",
                    color = Color.White,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    text = when {
                        config.oneKeyPaused -> "已暂停 ${config.oneKeySnapshot.size} 个无障碍服务"
                        perms.canControlServices -> "共 ${services.size} 个服务 · ${perms.shellBackendLabel}"
                        else -> "需要 WRITE_SECURE_SETTINGS 权限或连接内置 Shizuku"
                    },
                    color = Color.White.copy(alpha = 0.60f),
                    fontSize = 12.sp,
                )
            }
            when {
                config.oneKeyPaused -> CleanActionBtn("恢复全部") {
                    scope.launch { onNotice(controller.toggleOneKeyPause().getOrElse { it.message ?: "恢复失败" }) }
                }
                !perms.hasWriteSecureSettings && perms.shellConnected -> CleanActionBtn("一键授权") {
                    scope.launch { onNotice(controller.grantPermissionsViaShell().getOrElse { it.message ?: "授权失败" }) }
                }
                !perms.canControlServices -> CleanActionBtn("启动 Shizuku") {
                    openToolWindow(context, "shizuku")
                }
            }
        }

        // 筛选标签栏
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                filterLabels.forEachIndexed { idx, label ->
                    val selected = filterIndex == idx
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(if (selected) Color.White.copy(alpha = 0.22f) else Color.White.copy(alpha = 0.08f))
                            .clickable { filterIndex = idx }
                            .padding(horizontal = 12.dp, vertical = 5.dp),
                    ) {
                        Text(
                            text = label,
                            color = if (selected) Color.White else Color.White.copy(alpha = 0.72f),
                            fontSize = 12.sp,
                            fontWeight = if (selected) FontWeight.Medium else FontWeight.Normal,
                        )
                    }
                }
            }
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .background(if (config.userAppsOnly) Color(0xFF0A84FF).copy(alpha = 0.30f) else Color.White.copy(alpha = 0.08f))
                    .clickable { controller.updateSettings { it.copy(userAppsOnly = !it.userAppsOnly) } }
                    .padding(horizontal = 11.dp, vertical = 5.dp),
            ) {
                Text(
                    text = if (config.userAppsOnly) "仅用户应用" else "含系统应用",
                    color = Color.White,
                    fontSize = 12.sp,
                )
            }
        }

        // 服务列表（统一紧凑深色半透明玻璃行）
        if (filtered.isEmpty()) {
            Box(
                modifier = Modifier.weight(1f).fillMaxWidth(),
                contentAlignment = Alignment.Center,
            ) {
                Text("当前分类下暂无无障碍服务", color = Color.White.copy(alpha = 0.56f), fontSize = 13.sp)
            }
        } else {
            androidx.compose.foundation.lazy.LazyColumn(
                modifier = Modifier.weight(1f).fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                items(filtered.size, key = { idx -> filtered[idx].componentId }) { idx ->
                    val entry = filtered[idx]
                    val iconBitmap = rememberAppIconBitmap(entry.packageName)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(Color.White.copy(alpha = 0.06f))
                            .clickable { onOpenDetail(entry.componentId) }
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(38.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(Color.White.copy(alpha = 0.12f)),
                            contentAlignment = Alignment.Center,
                        ) {
                            if (iconBitmap != null) {
                                Image(
                                    bitmap = iconBitmap,
                                    contentDescription = entry.appLabel,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.fillMaxSize(),
                                )
                            } else {
                                Icon(Icons.Rounded.AccessibilityNew, contentDescription = null, tint = Color.White.copy(alpha = 0.72f), modifier = Modifier.size(18.dp))
                            }
                        }
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text(
                                    text = entry.appLabel,
                                    color = Color.White,
                                    fontSize = 13.5.sp,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                if (entry.isLocked) {
                                    Box(
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(5.dp))
                                            .background(Color(0xFF0A84FF).copy(alpha = 0.22f))
                                            .padding(horizontal = 5.dp, vertical = 1.dp),
                                    ) {
                                        Text("保活", color = Color(0xFF60A5FA), fontSize = 10.sp)
                                    }
                                }
                                if (entry.isCrashed) {
                                    Box(
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(5.dp))
                                            .background(Color(0xFFFF453A).copy(alpha = 0.22f))
                                            .padding(horizontal = 5.dp, vertical = 1.dp),
                                    ) {
                                        Text("崩溃", color = Color(0xFFFF8A80), fontSize = 10.sp)
                                    }
                                }
                            }
                            Text(
                                text = if (entry.serviceLabel != entry.appLabel) "${entry.serviceLabel} · ${entry.packageName}" else entry.packageName,
                                color = Color.White.copy(alpha = 0.55f),
                                fontSize = 11.5.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Box(
                            modifier = Modifier
                                .size(34.dp)
                                .clip(RoundedCornerShape(9.dp))
                                .background(if (entry.isLocked) Color(0xFF0A84FF).copy(alpha = 0.24f) else Color.White.copy(alpha = 0.08f))
                                .clickable {
                                    scope.launch {
                                        val res = controller.setServiceLocked(entry.componentId, !entry.isLocked)
                                        onNotice(res.getOrElse { it.message ?: "锁定失败" })
                                    }
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = if (entry.isLocked) Icons.Rounded.Lock else Icons.Rounded.LockOpen,
                                contentDescription = if (entry.isLocked) "取消保活锁定" else "加锁保活",
                                tint = if (entry.isLocked) Color(0xFF60A5FA) else Color.White.copy(alpha = 0.60f),
                                modifier = Modifier.size(16.dp),
                            )
                        }
                        QuestToggle(
                            checked = entry.isEnabled,
                            onCheckedChange = { next ->
                                scope.launch {
                                    val res = controller.setServiceEnabled(entry.componentId, next)
                                    res.onFailure {
                                        onNotice(it.message ?: "切换失败，请先授权")
                                        if (!perms.canControlServices) onJumpSettings()
                                    }
                                }
                            },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun AccessibilityServiceRow(
    entry: AccessibilityServiceEntry,
    compact: Boolean,
    showDivider: Boolean,
    onClick: () -> Unit,
    onToggleEnabled: (Boolean) -> Unit,
    onToggleLock: () -> Unit
) {
    val iconBitmap = rememberAppIconBitmap(entry.packageName)
    val subtitleText = buildString {
        if (entry.serviceLabel != entry.appLabel) {
            append(entry.serviceLabel)
            append(" · ")
        }
        append(entry.packageName)
    }

    VisionRow(
        title = entry.appLabel,
        subtitle = if (compact) null else subtitleText,
        showDivider = showDivider,
        onClick = onClick,
        leading = {
            Box(
                modifier = Modifier
                    .size(if (compact) 36.dp else 44.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(Color.White.copy(alpha = 0.10f))
                    .alpha(if (entry.isFrozen) 0.45f else 1f),
                contentAlignment = Alignment.Center
            ) {
                if (iconBitmap != null) {
                    Image(
                        bitmap = iconBitmap,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                } else {
                    Icon(
                        Icons.Rounded.AccessibilityNew,
                        contentDescription = null,
                        tint = VisionTokens.Blue,
                        modifier = Modifier.size(22.dp)
                    )
                }
            }
        },
        trailing = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (entry.isCrashed) {
                    VisionStatusBadge("已崩溃", VisionTokens.Red)
                } else if (entry.isFrozen) {
                    VisionStatusBadge("已冻结", VisionTokens.Amber)
                } else if (entry.isPinned) {
                    VisionStatusBadge("置顶", VisionTokens.Blue)
                }
                if (entry.inLocalDisable && entry.localDisableApps.isNotEmpty()) {
                    VisionStatusBadge("局部关闭", VisionTokens.Purple)
                }

                // 加锁保活按钮（48dp 热区）
                val lockInteractions = remember { MutableInteractionSource() }
                Box(
                    modifier = Modifier
                        .size(48.dp)
                        .clip(CircleShape)
                        .background(
                            if (entry.isLocked) VisionTokens.Green.copy(alpha = 0.20f)
                            else Color.White.copy(alpha = 0.08f)
                        )
                        .clickable(
                            interactionSource = lockInteractions,
                            indication = null,
                            role = Role.Button,
                            onClick = onToggleLock
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = if (entry.isLocked) Icons.Rounded.Lock else Icons.Rounded.LockOpen,
                        contentDescription = if (entry.isLocked) "取消加锁保活" else "加锁保活",
                        tint = if (entry.isLocked) VisionTokens.Green else VisionTokens.TextSecondary,
                        modifier = Modifier.size(20.dp)
                    )
                }

                QuestToggle(
                    checked = entry.isEnabled,
                    enabled = !entry.isFrozen,
                    onCheckedChange = onToggleEnabled
                )
            }
        }
    )
}

@Composable
private fun ServiceDetailSubPage(
    service: AccessibilityServiceEntry,
    perms: AccessibilityPermissionSnapshot,
    controller: AccessibilityManagerController,
    onOpenLocalDisablePicker: () -> Unit,
    onNotice: (String) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val iconBitmap = rememberAppIconBitmap(service.packageName)

    VisionContentList {
        item(key = "detail_hero") {
            VisionHeroStatusCard(
                icon = Icons.Rounded.AccessibilityNew,
                accent = when {
                    service.isCrashed -> VisionTokens.Red
                    service.isFrozen -> VisionTokens.Amber
                    service.isEnabled -> VisionTokens.Green
                    else -> VisionTokens.Blue
                },
                title = service.serviceLabel,
                badgeText = when {
                    service.isCrashed -> "服务崩溃"
                    service.isFrozen -> "应用已冻结"
                    service.isEnabled && service.isLocked -> "运行且保活"
                    service.isEnabled -> "运行中"
                    else -> "已关闭"
                },
                subtitle = service.shortComponentId,
                leading = {
                    Box(
                        modifier = Modifier
                            .size(52.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .background(Color.White.copy(alpha = 0.12f)),
                        contentAlignment = Alignment.Center
                    ) {
                        if (iconBitmap != null) {
                            Image(
                                bitmap = iconBitmap,
                                contentDescription = null,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize()
                            )
                        } else {
                            Icon(
                                Icons.Rounded.AccessibilityNew,
                                contentDescription = null,
                                tint = VisionTokens.Blue,
                                modifier = Modifier.size(26.dp)
                            )
                        }
                    }
                },
                trailing = {
                    QuestToggle(
                        checked = service.isEnabled,
                        enabled = !service.isFrozen,
                        onCheckedChange = { next ->
                            scope.launch {
                                onNotice(controller.setServiceEnabled(service.componentId, next).getOrElse { it.message ?: "切换失败" })
                            }
                        }
                    )
                }
            )
        }

        item(key = "detail_controls") {
            VisionGroup(title = "快捷控制") {
                VisionToggleRow(
                    title = "加锁持续保活",
                    subtitle = "被系统或后台清理关闭时自动重新拉起；应用冻结期间自动保留锁",
                    checked = service.isLocked,
                    onCheckedChange = { locked ->
                        scope.launch {
                            onNotice(controller.setServiceLocked(service.componentId, locked).getOrElse { it.message ?: "操作失败" })
                        }
                    },
                    showDivider = true
                )
                VisionToggleRow(
                    title = "置顶显示",
                    subtitle = "将此服务固定在服务列表最上方",
                    checked = service.isPinned,
                    onCheckedChange = { controller.togglePinned(service.componentId) },
                    showDivider = true
                )
                VisionToggleRow(
                    title = "加入收藏",
                    subtitle = "在顶部「收藏」筛选页快速找到该服务",
                    checked = service.isFavorite,
                    onCheckedChange = { controller.toggleFavorite(service.componentId) },
                    showDivider = true
                )
                VisionToggleRow(
                    title = "免强杀保护",
                    subtitle = "崩溃恢复时仅使用关开重建连接，不强杀该应用进程",
                    checked = service.forceStopExcluded,
                    onCheckedChange = { controller.toggleForceStopExcluded(service.componentId) },
                    showDivider = true
                )
                VisionRow(
                    title = "局部关闭应用名单",
                    subtitle = if (service.localDisableApps.isEmpty()) "未配置：在指定应用/游戏前台时临时关闭此服务"
                    else "已配置 ${service.localDisableApps.size} 个应用",
                    icon = Icons.Rounded.FilterAltOff,
                    iconTint = VisionTokens.Purple,
                    onClick = onOpenLocalDisablePicker,
                    trailing = { VisionChevronTrailing() }
                )
            }
        }

        item(key = "detail_repair_actions") {
            VisionGroup(title = "恢复与诊断操作") {
                VisionRow(
                    title = "关开重建服务连接",
                    subtitle = "先关闭再重新开启此无障碍服务，解决假死或事件无响应",
                    icon = Icons.Rounded.RestartAlt,
                    iconTint = VisionTokens.Blue,
                    showDivider = true,
                    onClick = {
                        scope.launch {
                            onNotice(controller.restartServiceNow(service.componentId, useForceStop = false).getOrElse { it.message ?: "重建失败" })
                        }
                    },
                    trailing = { VisionChevronTrailing() }
                )
                VisionRow(
                    title = "强杀进程并重启服务",
                    subtitle = if (perms.canForceStop) "执行 am force-stop 后重新拉起，应对顽固崩溃" else "需要连接内置 Shizuku 或本地 ADB",
                    icon = Icons.Rounded.WarningAmber,
                    iconTint = VisionTokens.Amber,
                    showDivider = true,
                    onClick = {
                        scope.launch {
                            onNotice(controller.restartServiceNow(service.componentId, useForceStop = true).getOrElse { it.message ?: "强杀重启失败" })
                        }
                    },
                    trailing = { VisionChevronTrailing() }
                )
                VisionRow(
                    title = "打开系统应用详情",
                    subtitle = service.packageName,
                    icon = Icons.Rounded.Settings,
                    iconTint = VisionTokens.TextSecondary,
                    onClick = {
                        runCatching {
                            context.startActivity(
                                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${service.packageName}"))
                                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            )
                        }.onFailure { onNotice("无法打开系统应用详情页") }
                    },
                    trailing = { VisionChevronTrailing() }
                )
            }
        }

        if (service.description.isNotBlank()) {
            item(key = "detail_desc") {
                VisionGroup(title = "服务说明") {
                    Text(
                        text = service.description,
                        color = VisionTokens.TextSecondary,
                        fontSize = 14.sp,
                        lineHeight = 22.sp,
                        modifier = Modifier.padding(horizontal = 20.dp, vertical = 16.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun LocalDisableTab(
    services: List<AccessibilityServiceEntry>,
    config: AccessibilityManagerConfig,
    foregroundPkg: String,
    perms: AccessibilityPermissionSnapshot,
    controller: AccessibilityManagerController,
    onEditServiceApps: (String) -> Unit,
    onNotice: (String) -> Unit
) {
    val managedServices = remember(services) {
        services.filter { !it.isSelfService && !it.isFrozen }
    }

    VisionContentList {
        item(key = "local_disable_hero") {
            VisionHeroStatusCard(
                icon = Icons.Rounded.FilterAltOff,
                accent = if (config.localDisableGlobalEnabled) VisionTokens.Purple else VisionTokens.TextSecondary,
                title = if (config.localDisableGlobalEnabled) "局部关闭已启用" else "局部关闭未开启",
                badgeText = "${config.localDisableServices.size} 项服务",
                subtitle = buildString {
                    append("在指定应用或 VR 游戏处于前台时暂时关闭选定无障碍服务，离开后自动恢复。")
                    if (foregroundPkg.isNotBlank()) {
                        append(" 当前前台：$foregroundPkg")
                    }
                },
                trailing = {
                    QuestToggle(
                        checked = config.localDisableGlobalEnabled,
                        onCheckedChange = { enabled ->
                            controller.updateSettings { it.copy(localDisableGlobalEnabled = enabled) }
                            onNotice(if (enabled) "已开启局部关闭" else "已关闭局部关闭")
                        }
                    )
                }
            )
        }

        if (!perms.keyMapperServiceActive) {
            item(key = "local_disable_hint") {
                VisionGroup(title = "前台识别提示") {
                    VisionRow(
                        title = "建议开启 OmniKey 无障碍服务以获得毫秒级前台感知",
                        subtitle = "未开启时将回退到 OmniQuest 守护进程轮询，切换延迟约为 2 秒",
                        icon = Icons.Rounded.AccessibilityNew,
                        iconTint = VisionTokens.Amber
                    )
                }
            }
        }

        item(key = "local_disable_services") {
            VisionGroup(title = "选择参与局部关闭的服务") {
                if (managedServices.isEmpty()) {
                    VisionRow(title = "暂无可配置的第三方无障碍服务")
                } else {
                    managedServices.forEachIndexed { idx, svc ->
                        val count = svc.localDisableApps.size
                        VisionRow(
                            title = svc.appLabel,
                            subtitle = if (count > 0) "${svc.serviceLabel} · 已配置 $count 个触发应用"
                            else "${svc.serviceLabel} · 点击配置触发应用名单",
                            showDivider = idx < managedServices.lastIndex,
                            onClick = { onEditServiceApps(svc.componentId) },
                            trailing = {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                                ) {
                                    VisionChevronTrailing(if (count > 0) "${count}个应用" else "配置")
                                    QuestToggle(
                                        checked = svc.inLocalDisable,
                                        onCheckedChange = { checked ->
                                            controller.setLocalDisableService(svc.componentId, checked)
                                        }
                                    )
                                }
                            }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun LocalDisableAppPickerSubPage(
    service: AccessibilityServiceEntry,
    installedApps: List<InstalledAppInfo>,
    onSavePackages: (Set<String>) -> Unit
) {
    var query by remember { mutableStateOf("") }
    var selected by remember(service.componentId) { mutableStateOf(service.localDisableApps) }

    val filteredApps = remember(installedApps, query, selected) {
        val q = query.trim().lowercase()
        installedApps
            .filter {
                q.isEmpty() || it.label.lowercase().contains(q) || it.packageName.lowercase().contains(q)
            }
            .sortedWith(
                compareByDescending<InstalledAppInfo> { it.packageName in selected }
                    .thenBy { it.label.lowercase() }
            )
    }

    VisionContentList {
        item(key = "picker_top") {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                QuestTextField(
                    value = query,
                    onValueChange = { query = it },
                    label = "",
                    placeholder = "搜索要临时关闭无障碍的应用或游戏…",
                    shape = QuestTextFieldShape.Pill,
                    modifier = Modifier.weight(1f)
                )
                VisionGlassActionButton(
                    label = "保存（${selected.size}）",
                    style = VisionButtonStyle.Primary,
                    onClick = { onSavePackages(selected) }
                )
            }
        }

        item(key = "picker_list") {
            VisionGroup(title = "已安装应用（${filteredApps.size}）") {
                if (filteredApps.isEmpty()) {
                    VisionRow(title = "没有匹配的应用")
                } else {
                    filteredApps.take(120).forEachIndexed { idx, app ->
                        val isChecked = app.packageName in selected
                        val iconBitmap = rememberAppIconBitmap(app.packageName)
                        VisionRow(
                            title = app.label,
                            subtitle = app.packageName,
                            showDivider = idx < filteredApps.take(120).lastIndex,
                            onClick = {
                                selected = if (isChecked) selected - app.packageName else selected + app.packageName
                            },
                            leading = {
                                Box(
                                    modifier = Modifier
                                        .size(38.dp)
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(Color.White.copy(alpha = 0.10f)),
                                    contentAlignment = Alignment.Center
                                ) {
                                    if (iconBitmap != null) {
                                        Image(
                                            bitmap = iconBitmap,
                                            contentDescription = null,
                                            contentScale = ContentScale.Crop,
                                            modifier = Modifier.fillMaxSize()
                                        )
                                    } else {
                                        Icon(
                                            Icons.Rounded.Star,
                                            contentDescription = null,
                                            tint = VisionTokens.TextSecondary,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                }
                            },
                            trailing = {
                                Icon(
                                    imageVector = if (isChecked) Icons.Rounded.CheckCircle else Icons.Rounded.RadioButtonUnchecked,
                                    contentDescription = null,
                                    tint = if (isChecked) VisionTokens.Green else VisionTokens.TextTertiary,
                                    modifier = Modifier.size(24.dp)
                                )
                            }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun GestureBarRiskWarningDialog(
    hazeState: HazeState,
    onConfirm: () -> Unit
) {
    var secondsLeft by remember { mutableIntStateOf(5) }
    LaunchedEffect(Unit) {
        while (secondsLeft > 0) {
            delay(1000L)
            secondsLeft--
        }
    }
    val textPrimary = Color.White.copy(alpha = 0.96f)
    val textSecondary = Color.White.copy(alpha = 0.72f)

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.08f))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = {}
            )
            .padding(24.dp),
        contentAlignment = Alignment.Center
    ) {
        val tokens = com.omniquest.core.designsystem.LocalSpatialTokens.current
        OmniVisionMenuSurface(
            hazeState = hazeState,
            cornerRadius = 26.dp,
            drawOwnBackdrop = false,
            modifier = Modifier
                .width(396.dp)
                .background(tokens.panelBaseColor.copy(alpha = 1f), RoundedCornerShape(26.dp))
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.WarningAmber,
                    contentDescription = null,
                    tint = VisionTokens.Amber,
                    modifier = Modifier.size(22.dp)
                )
                Text(
                    text = "无障碍权限风险提示",
                    color = textPrimary,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }
            Text(
                text = "部分需要「控制屏幕 / 过滤输入事件」权限的无障碍服务开启或锁定保活后，可能会导致 Quest 窗口底部的「小白条」无法操作或消失。\n\n如遇异常，可在左下角点击「一键暂停全部」或关闭对应服务恢复。",
                color = textSecondary,
                fontSize = 13.5.sp,
                lineHeight = 20.sp,
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 4.dp)
            )
            Spacer(Modifier.height(6.dp))
            OmniVisionMenuDivider()
            OmniVisionMenuRow(
                label = if (secondsLeft > 0) "我已知晓（${secondsLeft}s）" else "我已知晓",
                leadingIcon = Icons.Rounded.CheckCircle,
                enabled = secondsLeft == 0,
                onClick = onConfirm
            )
        }
    }
}
