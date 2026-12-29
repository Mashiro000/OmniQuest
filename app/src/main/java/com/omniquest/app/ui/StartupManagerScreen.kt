package com.omniquest.app.ui

import com.omniquest.app.R
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TextButton
import androidx.compose.material.icons.rounded.PowerSettingsNew
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Shield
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.omniquest.app.OmniQuestViewModel
import com.omniquest.app.appvolume.rememberAppIconBitmap
import com.omniquest.app.overview.StartupAuditScanner
import com.omniquest.app.overview.StartupAdvice
import com.omniquest.core.designsystem.XrSwitch
import com.omniquest.core.model.BootLaunchMode
import kotlinx.coroutines.launch

data class StartupAppItem(
    val packageName: String,
    val label: String,
    val bootAllowed: Boolean,
    val isProtected: Boolean,
    val protectReason: String = "",
    val advice: StartupAdvice = StartupAdvice.KEEP,
    val receiverMode: Boolean = false,
    val appEnabled: Boolean = true,
    val system: Boolean = false
)

private enum class StartupSubModule(val title: String) {
    BOOT_MODE("OmniQuest 开机启动"),
    THIRD_PARTY("第三方应用自启"),
    CORE_PROTECTED("系统与核心自启")
}

/**
 * 自启动管理（Startup Manager）：
 * - 一级模块化总览：顶部无边框快捷 Hero + 3 张大分类丝绒模块卡
 * - 二级详细页：OmniQuest 三态开机设置 / 第三方 AppOps 管控列表 / 系统与核心自启清单
 */
@Composable
fun StartupManagerScreen(vm: OmniQuestViewModel) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val settings by vm.settings.collectAsState()
    val shizukuStatus by vm.container.shizuku.status.collectAsState()
    val adb by vm.container.commandGateway.connectionState.collectAsState()
    val connected = shizukuStatus.connected || adb == com.omniquest.core.model.AdbConnectionState.CONNECTED
    val activeBootMode = settings.effectiveBootLaunchMode()

    var items by remember { mutableStateOf<List<StartupAppItem>>(emptyList()) }
    var verified by remember { mutableStateOf(false) }
    var loading by remember { mutableStateOf(false) }
    var activeModule by remember { mutableStateOf<StartupSubModule?>(null) }
    var searchQuery by remember { mutableStateOf("") }

    var enterSystem by remember { mutableStateOf(false) }
    var acknowledged by remember { mutableStateOf(false) }
    var writing by remember { mutableStateOf(false) }
    fun navigate(module: StartupSubModule) {
        if (module == StartupSubModule.CORE_PROTECTED && !acknowledged) enterSystem = true
        else activeModule = module
    }

    fun refreshList() = scope.launch {
            loading = true
            verified = false
            try {
                val audit = StartupAuditScanner(context, vm.container).scan(false)
                items = audit.items
                verified = audit.available
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Exception) {
                vm.showNotice("无法读取自启列表")
            } finally {
                loading = false
            }
        }

    fun toggleBootPermission(item: StartupAppItem, allow: Boolean) {
        if (writing || loading) return
        if (!connected) {
            vm.showNotice("控制第三方应用自启动需要 Shizuku 或本机 ADB")
            return
        }
        writing = true
        scope.launch {
            val ok = try {
                StartupAuditScanner(context, vm.container).setAllowed(item, allow, systemPage = acknowledged && activeModule == StartupSubModule.CORE_PROTECTED)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Exception) { false }
            writing = false
            if (ok) {
                items = items.map { if (it.packageName == item.packageName) it.copy(bootAllowed = allow) else it }
            } else {
                vm.showNotice("系统未允许或未能核实 ${item.label} 的更改，已重新读取状态")
                refreshList()
            }
        }
    }

    fun restoreAllDefaults() {
        if (!connected) {
            vm.showNotice("请先连接 Shizuku 或本机 ADB")
            return
        }
        scope.launch {
            writing = true
            val restored = try {
                StartupAuditScanner(context, vm.container).restoreDefaults(
                    items.filter { !it.system && !it.receiverMode && !it.bootAllowed && !it.isProtected }.map { it.packageName }.toSet()
                )
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Exception) { false }
            writing = false
            vm.showNotice(if (restored) "已恢复默认开机自启权限" else "部分自启权限无法核实，请复查")
            refreshList()
        }
    }

    if (enterSystem) {
        fun cancel() { enterSystem = false }
        AlertDialog(
            onDismissRequest = ::cancel,
            title = { Text("进入系统自启动管理？") },
            text = { Text("修改系统服务可能导致桌面、追踪或输入法在重启后无法使用。进入列表不会更改设置。") },
            dismissButton = { TextButton(onClick = ::cancel) { Text("取消") } },
            confirmButton = { TextButton(onClick = {
                cancel()
                acknowledged = true
                activeModule = StartupSubModule.CORE_PROTECTED
            }) { Text("了解风险，继续") } }
        )
    }

    LaunchedEffect(connected) {
        refreshList()
    }

    val manageableItems = remember(items) { items.filterNot { it.system } }
    val disableCount = items.count { !it.receiverMode && it.advice == StartupAdvice.DISABLE && it.bootAllowed && !it.isProtected }
    val protectedItems = remember(items) { items.filter { it.system } }
    val receiverOnly = manageableItems.any { it.receiverMode }
    val allowedCount = remember(manageableItems) { manageableItems.count { it.bootAllowed } }
    val blockedCount = remember(manageableItems) { manageableItems.count { !it.bootAllowed } }

    val cardBrush = Brush.verticalGradient(
        listOf(Color.White.copy(alpha = 0.13f), Color.White.copy(alpha = 0.06f))
    )

    var scanningStartup by remember { mutableStateOf(false) }
    val startupScanDone = rememberModuleScanCompleted("startup")
    val startupPhase = when {
        scanningStartup -> SpatialScanPhase.SCANNING
        startupScanDone -> SpatialScanPhase.RESULTS
        else -> SpatialScanPhase.IDLE
    }

    SpatialScanStageContainer(
        phase = startupPhase,
        title = "管控头显开机自启\n减少启动卡顿与电量损耗",
        subtitle = "查看并管理第三方应用与系统服务的开机自启动",
        accentPrimary = Color(0xFF34D399),
        accentSecondary = Color(0xFF2DD4BF),
        emblemStyle = EmblemStyle.STARTUP_POWER,
        features = listOf(
            ScanFeatureHighlight(Icons.Rounded.PowerSettingsNew, "开机模式", "配置 OmniQuest 启动方式"),
            ScanFeatureHighlight(Icons.Rounded.Apps, "第三方自启", "检查应用开机广播权限"),
            ScanFeatureHighlight(Icons.Rounded.Shield, "系统自启", "首次进入时确认")
        ),
        scanButtonLabel = "开始扫描",
        scanningTitle = "正在检索开机自启项...",
        scanningDetail = "正在读取已安装应用的 BOOT_COMPLETED 权限与保护名单",
        onStartScan = {
            if (!scanningStartup) {
                scope.launch {
                    scanningStartup = true
                    refreshList().join()
                    if (!scanningStartup) return@launch
                    SpatialScanSession.markCompleted("startup")
                    scanningStartup = false
                }
            }
        },
        onCancelScan = { scanningStartup = false },
        secondaryActionLabel = "直接进入",
        onSecondaryAction = { SpatialScanSession.markCompleted("startup") }
    ) {
    val detail = activeModule
    if (detail == null) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(bottom = 26.dp)
        ) {
            // 上半区 38%：左文右图（文案与三态开机模式切换在左，3D 电源图标悬浮在右）
            Box(
                modifier = Modifier
                    .weight(0.38f)
                    .fillMaxWidth(),
                contentAlignment = Alignment.Center
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(
                        modifier = Modifier.weight(0.66f),
                        horizontalAlignment = Alignment.Start,
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Text(
                            text = if (loading) "正在读取开机自启项…" else "第三方允许 $allowedCount 项 · 已限制 $blockedCount 项",
                            color = Color.White,
                            fontSize = 25.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = "系统自启 ${protectedItems.size} 项  ·  " +
                                if (connected) "已连接，可逐项调整" else "连接 Shizuku 或本机 ADB 后可调整",
                            color = Color.White.copy(alpha = 0.72f),
                            fontSize = 13.sp
                        )
                        Row(
                            modifier = Modifier
                                .clip(RoundedCornerShape(12.dp))
                                .background(Color.White.copy(alpha = 0.10f))
                                .padding(4.dp),
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            BootLaunchMode.entries.forEach { mode ->
                                val selected = mode == activeBootMode
                                Box(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(9.dp))
                                        .background(if (selected) Color.White.copy(alpha = 0.24f) else Color.Transparent)
                                        .clickable {
                                            vm.updateSettings {
                                                it.copy(
                                                    bootLaunchMode = mode.code,
                                                    bootAutoStart = mode != BootLaunchMode.OFF
                                                )
                                            }
                                            vm.showNotice("OmniQuest 开机模式已切换为「${mode.label}」")
                                        }
                                        .padding(horizontal = 18.dp, vertical = 8.dp)
                                ) {
                                    Text(
                                        text = mode.label,
                                        color = if (selected) Color.White else Color.White.copy(alpha = 0.68f),
                                        fontSize = 13.sp,
                                        fontWeight = if (selected) FontWeight.Medium else FontWeight.Normal
                                    )
                                }
                            }
                        }
                    }

                    Box(
                        modifier = Modifier.weight(0.34f),
                        contentAlignment = Alignment.Center
                    ) {
                        PageGlassIcon(R.id.ic_glass_startup, OrganicMeshPalettes.Startup, 168.dp)
                    }
                }
            }

            // 下半区 62%：撑满底部的 3 张大分类丝绒模块卡
            Row(
                modifier = Modifier
                    .weight(0.62f)
                    .fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                SpatialCategoryModuleCard(
                    title = StartupSubModule.BOOT_MODE.title,
                    subtitle = activeBootMode.description,
                    icon = Icons.Rounded.PowerSettingsNew,
                    badge = activeBootMode.label,
                    modifier = Modifier.weight(1f),
                    onClick = { activeModule = StartupSubModule.BOOT_MODE }
                )
                SpatialCategoryModuleCard(
                    title = StartupSubModule.THIRD_PARTY.title,
                    subtitle = if (receiverOnly && connected) "只管理开机广播，不限制其他唤醒。" else if (connected) "建议关闭 $disableCount 项。其余应用保留现有设置。" else "连接 Shizuku 或本机 ADB 后可操作。",
                    icon = Icons.Rounded.Apps,
                    badge = if (receiverOnly && connected) "逐项管理" else if (verified) "$disableCount 项建议关闭" else "只读",
                    modifier = Modifier.weight(1f),
                    onClick = { activeModule = StartupSubModule.THIRD_PARTY }
                )
                SpatialCategoryModuleCard(
                    title = StartupSubModule.CORE_PROTECTED.title,
                    subtitle = "默认保留系统设置，首次进入时提示风险。",
                    icon = Icons.Rounded.Shield,
                    badge = "${protectedItems.size} 项系统应用",
                    modifier = Modifier.weight(1f),
                    onClick = { navigate(StartupSubModule.CORE_PROTECTED) }
                )
            }
        }
    } else {
        val filteredManageable = remember(manageableItems, searchQuery) {
            val q = searchQuery.trim()
            if (q.isEmpty()) manageableItems
            else manageableItems.filter { it.label.contains(q, true) || it.packageName.contains(q, true) }
        }
        val filteredProtected = remember(protectedItems, searchQuery) {
            val q = searchQuery.trim()
            if (q.isEmpty()) protectedItems
            else protectedItems.filter { it.label.contains(q, true) || it.packageName.contains(q, true) || it.protectReason.contains(q, true) }
        }
        val navItems = remember(activeBootMode, manageableItems.size, protectedItems.size) {
            listOf(
                MasterDetailNavItem(
                    id = StartupSubModule.BOOT_MODE.name,
                    title = "开机启动模式",
                    icon = Icons.Rounded.PowerSettingsNew,
                    countText = activeBootMode.label
                ),
                MasterDetailNavItem(
                    id = StartupSubModule.THIRD_PARTY.name,
                    title = StartupSubModule.THIRD_PARTY.title,
                    icon = Icons.Rounded.Apps,
                    countText = "${manageableItems.size}"
                ),
                MasterDetailNavItem(
                    id = StartupSubModule.CORE_PROTECTED.name,
                    title = StartupSubModule.CORE_PROTECTED.title,
                    icon = Icons.Rounded.Shield,
                    countText = "${protectedItems.size}"
                )
            )
        }
        SpatialMasterDetailShell(
            sectionTitle = "自启动管理",
            backLabel = "返回",
            onBack = {
                searchQuery = ""
                acknowledged = false
                activeModule = null
            },
            topBarTrailing = {
                if (detail != StartupSubModule.BOOT_MODE) {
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
                            if (searchQuery.isEmpty()) {
                                Text("搜索应用…", color = Color.White.copy(alpha = 0.42f), fontSize = 12.sp)
                            }
                            BasicTextField(
                                value = searchQuery,
                                onValueChange = { searchQuery = it },
                                singleLine = true,
                                textStyle = TextStyle(color = Color.White, fontSize = 12.sp),
                                cursorBrush = SolidColor(Color.White),
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                        if (searchQuery.isNotEmpty()) {
                            Icon(
                                imageVector = Icons.Rounded.Close,
                                contentDescription = "清除",
                                tint = Color.White.copy(alpha = 0.56f),
                                modifier = Modifier
                                    .size(14.dp)
                                    .clickable { searchQuery = "" }
                            )
                        }
                    }
                    if (!connected && !loading) CleanActionBtn("Shizuku 授权") { openToolWindow(context, "shizuku") }
                    CleanActionBtn(if (loading) "刷新中" else "刷新", enabled = !loading && !writing) { refreshList() }
                }
            },
            navItems = navItems,
            selectedId = detail.name,
            onSelectNav = { id ->
                navigate(StartupSubModule.entries.firstOrNull { it.name == id } ?: detail)
            }
        ) {
            when (detail) {
                StartupSubModule.BOOT_MODE -> {
                    Column(
                        modifier = Modifier.fillMaxSize(),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Text("OmniQuest 开机启动模式", color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
                            Text(
                                text = "控制头显开机后 OmniQuest 的自动启动方式，修改立即生效。",
                                color = Color.White.copy(alpha = 0.62f),
                                fontSize = 12.sp
                            )
                        }
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            BootLaunchMode.entries.forEach { mode ->
                                val selected = mode == activeBootMode
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(11.dp))
                                        .background(if (selected) Color.White.copy(alpha = 0.13f) else Color.Transparent)
                                        .clickable {
                                            vm.updateSettings {
                                                it.copy(
                                                    bootLaunchMode = mode.code,
                                                    bootAutoStart = mode != BootLaunchMode.OFF
                                                )
                                            }
                                            vm.showNotice("OmniQuest 开机模式已切换为「${mode.label}」")
                                        }
                                        .padding(horizontal = 14.dp, vertical = 14.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Column(
                                        modifier = Modifier.weight(1f),
                                        verticalArrangement = Arrangement.spacedBy(4.dp)
                                    ) {
                                        Text(mode.label, color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                                        Text(mode.description, color = Color.White.copy(alpha = 0.60f), fontSize = 12.sp)
                                    }
                                    Box(
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(7.dp))
                                            .background(
                                                if (selected) Color(0xFF34D399).copy(alpha = 0.18f)
                                                else Color.White.copy(alpha = 0.08f)
                                            )
                                            .padding(horizontal = 10.dp, vertical = 4.dp)
                                    ) {
                                        Text(
                                            text = if (selected) "当前已选" else "切换",
                                            color = if (selected) Color(0xFF5EEAD4) else Color.White.copy(alpha = 0.72f),
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.Medium
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                StartupSubModule.THIRD_PARTY -> {
                    Column(
                        modifier = Modifier.fillMaxSize(),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Text("第三方应用自启", color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
                            Text(
                                text = "开关只控制开机广播，不限制其他方式唤醒应用。",
                                color = Color.White.copy(alpha = 0.62f),
                                fontSize = 12.sp
                            )
                        }
                        if (filteredManageable.isEmpty()) {
                            Box(modifier = Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                                Text(
                                    text = if (loading) "正在读取开机自启应用…" else "未找到匹配的第三方自启应用",
                                    color = Color.White.copy(alpha = 0.56f),
                                    fontSize = 13.sp
                                )
                            }
                        } else {
                            LazyColumn(
                                modifier = Modifier
                                    .weight(1f)
                                    .fillMaxWidth(),
                                verticalArrangement = Arrangement.spacedBy(2.dp)
                            ) {
                                items(filteredManageable, key = { it.packageName }) { item ->
                                    StartupAppRow(item = item, verified = connected && verified && !writing && !loading, onToggle = { toggleBootPermission(item, it) })
                                }
                            }
                        }

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 6.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "允许 $allowedCount 项 · 已限制 $blockedCount 项",
                                color = if (verified) Color.White.copy(alpha = 0.68f) else Color(0xFFFBBF24),
                                fontSize = 12.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            if (!receiverOnly) CleanActionBtn(
                                text = "全部恢复默认",
                                enabled = connected && verified && !writing && !loading && blockedCount > 0,
                                onClick = { restoreAllDefaults() }
                            )
                        }
                    }
                }

                StartupSubModule.CORE_PROTECTED -> {
                    Column(
                        modifier = Modifier.fillMaxSize(),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Text("系统与核心自启", color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
                            Text(
                                text = "系统应用仅逐项修改。关闭关键服务可能影响下次开机。",
                                color = Color.White.copy(alpha = 0.62f),
                                fontSize = 12.sp
                            )
                        }
                        if (filteredProtected.isEmpty()) {
                            Box(modifier = Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                                Text("没有匹配的系统应用", color = Color.White.copy(alpha = 0.56f), fontSize = 13.sp)
                            }
                        } else {
                            LazyColumn(
                                modifier = Modifier
                                    .weight(1f)
                                    .fillMaxWidth(),
                                verticalArrangement = Arrangement.spacedBy(2.dp)
                            ) {
                                items(filteredProtected, key = { it.packageName }) { item ->
                                    StartupAppRow(item = item, verified = connected && verified && !writing && !loading, onToggle = { toggleBootPermission(item, it) })
                                }
                            }
                        }
                    }
                }
            }
        }
    }
    }
}

@Composable
private fun StartupAppRow(item: StartupAppItem, verified: Boolean = false, onToggle: (Boolean) -> Unit) {
    val iconBitmap = rememberAppIconBitmap(item.packageName)
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .padding(horizontal = 8.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            if (iconBitmap != null) {
                Image(
                    bitmap = iconBitmap,
                    contentDescription = item.label,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .size(34.dp)
                        .clip(RoundedCornerShape(9.dp))
                )
            } else {
                Box(
                    modifier = Modifier
                        .size(34.dp)
                        .clip(RoundedCornerShape(9.dp))
                        .background(Color.White.copy(alpha = 0.10f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(Icons.Rounded.Apps, contentDescription = null, tint = Color.White.copy(alpha = 0.78f), modifier = Modifier.size(18.dp))
                }
            }

            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = item.label,
                    color = Color.White,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "${item.protectReason} · ${item.packageName}",
                    color = Color.White.copy(alpha = 0.48f),
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            val badgeText = when {
                !item.appEnabled -> "应用已停用"
                item.bootAllowed -> "允许自启"
                else -> "已禁止"
            }
            val badgeColor = when {
                !item.appEnabled -> Color(0xFFFBBF24)
                item.bootAllowed -> Color(0xFF34D399)
                else -> Color.White.copy(alpha = 0.56f)
            }
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(7.dp))
                    .background(badgeColor.copy(alpha = 0.14f))
                    .padding(horizontal = 8.dp, vertical = 3.dp)
            ) {
                Text(
                    text = badgeText,
                    color = badgeColor,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium
                )
            }

            XrSwitch(
                checked = item.bootAllowed,
                enabled = verified && item.appEnabled,
                onCheckedChange = onToggle
            )
        }
    }
}
