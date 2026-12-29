package com.omniquest.app.qgo

import com.omniquest.app.ui.OrganicMeshPalettes
import com.omniquest.app.ui.PageGlassIcon
import com.omniquest.app.R
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Build
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CreateNewFolder
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.GridView
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Keyboard
import androidx.compose.material.icons.rounded.MonitorHeart
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material.icons.rounded.RocketLaunch
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.SportsEsports
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.StarOutline
import androidx.compose.material.icons.automirrored.rounded.ViewList
import androidx.compose.material.icons.rounded.Videocam
import androidx.compose.material3.Icon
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
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.omniquest.app.OmniQuestViewModel
import com.omniquest.app.ui.VisionButtonStyle
import com.omniquest.app.ui.VisionChevronTrailing
import com.omniquest.app.ui.VisionCircleGlassButton
import com.omniquest.app.ui.VisionContentList
import com.omniquest.app.ui.VisionGlassActionButton
import com.omniquest.app.ui.VisionGroup
import com.omniquest.app.ui.VisionHeroStatusCard
import com.omniquest.app.ui.VisionNavEntry
import com.omniquest.app.ui.VisionRow
import com.omniquest.app.ui.VisionSliderTableRow
import com.omniquest.app.ui.VisionStatusBadge
import com.omniquest.app.ui.VisionToggleRow
import com.omniquest.app.ui.VisionTokens
import com.omniquest.app.ui.VisionToolSplitPane
import com.omniquest.app.ui.openToolWindow
import com.omniquest.core.model.AppDisplayType
import com.omniquest.core.model.FfrLevel
import com.omniquest.core.model.InstalledAppInfo
import com.omniquest.core.model.QuestModel
import dev.questui.QuestPrompt
import dev.questui.QuestPromptAction
import dev.questui.QuestPromptRole
import dev.questui.QuestSearchField
import dev.questui.QuestSectionHeader
import dev.questui.QuestSegmentedControl
import dev.questui.QuestSymbolButton
import dev.questui.QuestSymbolButtonSize
import dev.questui.QuestTextField
import dev.questui.QuestTextFieldShape
import dev.questui.QuestToggle
import dev.questui.visionSpecularBorder
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

internal enum class QgoNavTab(val id: String, val label: String, val icon: ImageVector, val group: String) {
    LIBRARY("library", "游戏库与调校", Icons.Rounded.SportsEsports, ""),
    PROFILES("profiles", "Horizon 主界面", Icons.Rounded.AutoAwesome, ""),
    RECORDING("recording", "视频录制增强", Icons.Rounded.Videocam, ""),
    HUD("hud", "帧率复盘与建议", Icons.Rounded.MonitorHeart, ""),
    TOOLS("tools", "工具与诊断", Icons.Rounded.Build, "工具与设置"),
    SETTINGS("settings", "系统与联动设置", Icons.Rounded.Settings, "工具与设置")
}

@Composable
fun QgoScreen(vm: OmniQuestViewModel, embedded: Boolean = false) {
    val controller = vm.container.qgo
    val config by controller.config.collectAsState()
    val runtime by controller.runtime.collectAsState()
    val apps by vm.apps.collectAsState()
    val questModel = vm.staticInfo.questModel
    val scope = rememberCoroutineScope()

    var currentTab by remember { mutableStateOf(QgoNavTab.LIBRARY) }
    var embeddedDetailTab by remember { mutableStateOf<QgoNavTab?>(QgoNavTab.LIBRARY) }
    var libraryGridMode by remember { mutableStateOf(true) }
    var librarySearch by remember { mutableStateOf("") }
    var editingGamePkg by remember { mutableStateOf<String?>(null) }
    var banner by remember { mutableStateOf<String?>(null) }

    // 弹窗状态（遵循“该弹窗就弹窗，主界面保持极致简洁”）
    var showCreateFolderModal by remember { mutableStateOf(false) }
    var showResetConfirmModal by remember { mutableStateOf(false) }

    val appLabelMap = remember(apps) { apps.associate { it.packageName to it.label } }
    val optimizedCount = config.gameProfiles.keys.count { it in appLabelMap }
    val pending = remember(apps, config.gameProfiles) {
        apps.filter { !it.isSystemApp && it.isEnabled && it.packageName !in config.gameProfiles &&
            QgoPresetCatalog.recommendedTier(it.packageName, it.label) != null }.map { it.packageName }
    }
    val recommend: @Composable () -> Unit = {
        if (pending.isNotEmpty()) {
            com.omniquest.app.ui.CleanActionBtn("发现 ${pending.size} 款游戏有推荐方案 · 批量套用") {
                scope.launch {
                    val saved = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                        controller.applyRecommendations(pending)
                    }
                    banner = "已保存 ${saved.size} 款游戏的推荐方案，下次通过调校启动时应用"
                }
            }
        }
    }

    LaunchedEffect(Unit) {
        if (apps.isEmpty()) vm.refreshApps()
        scope.launch { controller.refreshLiveOculusProps() }
    }

    val navEntries = remember(optimizedCount) {
        QgoNavTab.entries.map { tab ->
            VisionNavEntry(
                id = tab.id,
                label = tab.label,
                icon = tab.icon,
                count = if (tab == QgoNavTab.LIBRARY && optimizedCount > 0) optimizedCount.toString() else null,
                group = tab.group
            )
        }
    }

    val pageTitle = when {
        editingGamePkg == QgoConfig.PACKAGE_HOME -> "Horizon Home 优化"
        editingGamePkg != null -> appLabelMap[editingGamePkg] ?: editingGamePkg!!
        else -> currentTab.label
    }

    val qgoBody: @Composable () -> Unit = {
        val editPkg = editingGamePkg
        if (editPkg != null) {
            QgoGameDetailScreen(
                vm = vm,
                packageName = editPkg,
                appLabel = if (editPkg == QgoConfig.PACKAGE_HOME) "Horizon Home" else (appLabelMap[editPkg] ?: editPkg),
                questModel = questModel,
                config = config,
                controller = controller,
                onBack = { editingGamePkg = null },
                onNotice = { banner = it }
            )
        } else {
            when (currentTab) {
                QgoNavTab.LIBRARY -> Column(Modifier.fillMaxSize()) {
                    recommend()
                    QgoLibraryTab(
                        apps = apps,
                        config = config,
                        runtime = runtime,
                        questModel = questModel,
                        controller = controller,
                        search = librarySearch,
                        gridMode = libraryGridMode,
                        embedded = embedded,
                        onToggleGridMode = { libraryGridMode = !libraryGridMode },
                        onOpenGameDetail = { editingGamePkg = it },
                        onNotice = { banner = it }
                    )
                }
                QgoNavTab.PROFILES -> if (embedded) {
                    QgoEmbeddedProfilesPane(
                        config = config,
                        questModel = questModel,
                        apps = apps,
                        controller = controller,
                        onEditHome = { editingGamePkg = QgoConfig.PACKAGE_HOME },
                        onNotice = { banner = it }
                    )
                } else {
                    QgoProfilesTab(
                        config = config,
                        questModel = questModel,
                        apps = apps,
                        controller = controller,
                        onEditHome = { editingGamePkg = QgoConfig.PACKAGE_HOME },
                        onNotice = { banner = it }
                    )
                }

                QgoNavTab.RECORDING -> if (embedded) {
                    QgoEmbeddedRecordingPane(
                        config = config,
                        controller = controller,
                        onNotice = { banner = it }
                    )
                } else {
                    QgoRecordingTab(
                        config = config,
                        controller = controller,
                        onNotice = { banner = it }
                    )
                }

                QgoNavTab.HUD -> if (embedded) {
                    QgoEmbeddedHudPane(
                        vm = vm,
                        controller = controller,
                        onNotice = { banner = it }
                    )
                } else {
                    QgoHudTab(
                        vm = vm,
                        controller = controller,
                        onNotice = { banner = it }
                    )
                }

                QgoNavTab.TOOLS -> if (embedded) {
                    QgoEmbeddedToolsDiagPane(
                        config = config,
                        runtime = runtime,
                        controller = controller,
                        onNotice = { banner = it }
                    )
                } else {
                    QgoToolsDiagTab(
                        config = config,
                        runtime = runtime,
                        controller = controller,
                        onNotice = { banner = it }
                    )
                }

                QgoNavTab.SETTINGS -> if (embedded) {
                    QgoEmbeddedSettingsPane(
                        vm = vm,
                        config = config,
                        runtime = runtime,
                        controller = controller,
                        onNotice = { banner = it }
                    )
                } else {
                    QgoSettingsTab(
                        vm = vm,
                        config = config,
                        runtime = runtime,
                        controller = controller,
                        onNotice = { banner = it }
                    )
                }
            }
        }
    }

    Box(Modifier.fillMaxSize()) {
        if (embedded) {
            var scanningQgo by remember { mutableStateOf(false) }
            val qgoScanDone = com.omniquest.app.ui.rememberModuleScanCompleted("qgo")
            val qgoPhase = when {
                scanningQgo -> com.omniquest.app.ui.SpatialScanPhase.SCANNING
                qgoScanDone -> com.omniquest.app.ui.SpatialScanPhase.RESULTS
                else -> com.omniquest.app.ui.SpatialScanPhase.IDLE
            }

            com.omniquest.app.ui.SpatialScanStageContainer(
                phase = qgoPhase,
                title = "释放头显图形性能\n按游戏定制分辨率与刷新率",
                subtitle = "检测已安装 VR 游戏库、Oculus 系统属性与自动适配配置",
                accentPrimary = Color(0xFFF59E0B),
                accentSecondary = Color(0xFFFB7185),
                emblemStyle = com.omniquest.app.ui.EmblemStyle.GAME_TUNING,
                features = listOf(
                    com.omniquest.app.ui.ScanFeatureHighlight(Icons.Rounded.SportsEsports, "游戏库", "单款游戏超采样与刷新率配置"),
                    com.omniquest.app.ui.ScanFeatureHighlight(Icons.Rounded.AutoAwesome, "全局预设", "高清、流畅、续航与主空间画质"),
                    com.omniquest.app.ui.ScanFeatureHighlight(Icons.Rounded.MonitorHeart, "性能浮窗", "实时帧率、功耗与单局复盘")
                ),
                scanButtonLabel = "开始扫描",
                scanningTitle = "正在检测游戏与图形属性...",
                scanningDetail = "正在读取 VR 游戏库、debug.oculus.* 实时参数与配置库",
                onStartScan = {
                    if (!scanningQgo) {
                        scope.launch {
                            scanningQgo = true
                            vm.refreshApps()
                            controller.refreshLiveOculusProps()
                            kotlinx.coroutines.delay(550L)
                            com.omniquest.app.ui.SpatialScanSession.markCompleted("qgo")
                            scanningQgo = false
                        }
                    }
                },
                onCancelScan = { scanningQgo = false },
                secondaryActionLabel = "直接进入",
                onSecondaryAction = { com.omniquest.app.ui.SpatialScanSession.markCompleted("qgo") }
            ) {
            val activeDetail = embeddedDetailTab
            val activeEditPkg = editingGamePkg
            if (activeDetail == null && activeEditPkg == null) {
                val telemetry by vm.telemetry.collectAsState()
                val refreshHz = telemetry.currentRefreshRateHz.roundToInt().coerceAtLeast(60)
                val vrGamesCount = remember(apps) { apps.count { !it.isSystemApp } }
                val tunedRatio = if (vrGamesCount > 0) (optimizedCount.toFloat() / vrGamesCount.toFloat()).coerceIn(0.08f, 0.92f) else 0.12f

                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(bottom = 26.dp)
                ) {
                    // 上半区 34%：左文右图（硬件性能摘要与快捷操作在左，3D 火箭图标悬浮在右）
                    Box(
                        modifier = Modifier
                            .weight(0.34f)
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
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Text(
                                    text = "${questModel.displayName} · $refreshHz Hz",
                                    color = Color.White,
                                    fontSize = 25.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Box(
                                    modifier = Modifier
                                        .clip(CircleShape)
                                        .background(Color.White.copy(alpha = 0.14f))
                                        .padding(horizontal = 10.dp, vertical = 4.dp)
                                ) {
                                    Text(
                                        text = if (config.autoDetectEnabled) "自动适配开启" else "手动模式",
                                        color = Color.White.copy(alpha = 0.90f),
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Medium
                                    )
                                }
                            }
                            Text(
                                text = "已配置 $optimizedCount 款游戏 / 应用库共 $vrGamesCount 款  ·  支持 ${questModel.supportedRefreshRates.min()}–${questModel.supportedRefreshRates.max()} Hz  ·  CPU/GPU L${questModel.maxCpuLevel}",
                                color = Color.White.copy(alpha = 0.72f),
                                fontSize = 13.sp
                            )
                            recommend()
                            banner?.let { msg ->
                                Text(msg, color = Color(0xFFFDE68A), fontSize = 12.sp, maxLines = 1)
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                Box(
                                    modifier = Modifier
                                        .clip(CircleShape)
                                        .background(Color.White.copy(alpha = 0.92f))
                                        .clickable {
                                            currentTab = QgoNavTab.LIBRARY
                                            embeddedDetailTab = QgoNavTab.LIBRARY
                                        }
                                        .padding(horizontal = 24.dp, vertical = 10.dp)
                                ) {
                                    Text("进入游戏库", color = Color(0xFF10131C), fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                                }
                                Box(
                                    modifier = Modifier
                                        .clip(CircleShape)
                                        .background(Color.White.copy(alpha = 0.14f))
                                        .clickable { showResetConfirmModal = true }
                                        .padding(horizontal = 18.dp, vertical = 10.dp)
                                ) {
                                    Text("恢复默认", color = Color.White.copy(alpha = 0.90f), fontSize = 13.sp, fontWeight = FontWeight.Medium)
                                }
                            }
                        }

                        Box(
                            modifier = Modifier.weight(0.34f),
                            contentAlignment = Alignment.Center
                        ) {
                            PageGlassIcon(R.id.ic_glass_game_tuning, OrganicMeshPalettes.GameTuning, 168.dp)
                        }
                    }
                    }

                    // 下半区 66%：撑满底部的 3×2 大分类丝绒模块网格
                    Column(
                        modifier = Modifier
                            .weight(0.66f)
                            .fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(16.dp)
                    ) {
                        Row(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(16.dp)
                        ) {
                            com.omniquest.app.ui.SpatialCategoryModuleCard(
                                title = "游戏库",
                                subtitle = "为每款 VR 游戏单独配置超采样分辨率、刷新率、CPU/GPU 与 FFR 档位。",
                                icon = QgoNavTab.LIBRARY.icon,
                                badge = "$optimizedCount 款已调校",
                                modifier = Modifier.weight(1f),
                                onClick = {
                                    currentTab = QgoNavTab.LIBRARY
                                    embeddedDetailTab = QgoNavTab.LIBRARY
                                }
                            )
                            com.omniquest.app.ui.SpatialCategoryModuleCard(
                                title = "配置库",
                                subtitle = "一键套用高清、流畅、省电预设或调校 Horizon Home 主空间画质。",
                                icon = QgoNavTab.PROFILES.icon,
                                badge = "全局预设",
                                modifier = Modifier.weight(1f),
                                onClick = {
                                    currentTab = QgoNavTab.PROFILES
                                    embeddedDetailTab = QgoNavTab.PROFILES
                                }
                            )
                            com.omniquest.app.ui.SpatialCategoryModuleCard(
                                title = "性能浮窗 HUD",
                                subtitle = "实时悬浮监控游戏帧率、帧耗时、CPU/GPU 负载与温控状态。",
                                icon = QgoNavTab.HUD.icon,
                                badge = "实时监控",
                                modifier = Modifier.weight(1f),
                                onClick = {
                                    currentTab = QgoNavTab.HUD
                                    embeddedDetailTab = QgoNavTab.HUD
                                }
                            )
                        }
                        Row(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(16.dp)
                        ) {
                            com.omniquest.app.ui.SpatialCategoryModuleCard(
                                title = "录屏增强",
                                subtitle = "自定义 Quest 系统录屏分辨率、帧率、码率与双眼录制参数。",
                                icon = QgoNavTab.RECORDING.icon,
                                badge = "画质参数",
                                modifier = Modifier.weight(1f),
                                onClick = {
                                    currentTab = QgoNavTab.RECORDING
                                    embeddedDetailTab = QgoNavTab.RECORDING
                                }
                            )
                            com.omniquest.app.ui.SpatialCategoryModuleCard(
                                title = "工具与诊断",
                                subtitle = "检测实时 Oculus 系统属性、ADB/Shizuku 通道与生效状态。",
                                icon = QgoNavTab.TOOLS.icon,
                                badge = "实时属性",
                                modifier = Modifier.weight(1f),
                                onClick = {
                                    currentTab = QgoNavTab.TOOLS
                                    embeddedDetailTab = QgoNavTab.TOOLS
                                }
                            )
                            com.omniquest.app.ui.SpatialCategoryModuleCard(
                                title = "调校设置",
                                subtitle = "管理自动应用配置、启动前清后台联动与全局还原选项。",
                                icon = QgoNavTab.SETTINGS.icon,
                                badge = "偏好配置",
                                modifier = Modifier.weight(1f),
                                onClick = {
                                    currentTab = QgoNavTab.SETTINGS
                                    embeddedDetailTab = QgoNavTab.SETTINGS
                                }
                            )
                        }
                    }
                }
            } else {
                val selectedTab = activeDetail ?: currentTab
                val qgoMasterNav = remember(optimizedCount) {
                    QgoNavTab.entries.map { tab ->
                        com.omniquest.app.ui.MasterDetailNavItem(
                            id = tab.id,
                            title = tab.label,
                            icon = tab.icon,
                            countText = if (tab == QgoNavTab.LIBRARY && optimizedCount > 0) "$optimizedCount" else ""
                        )
                    }
                }
                com.omniquest.app.ui.SpatialMasterDetailShell(
                    sectionTitle = "游戏调校",
                    backLabel = if (activeEditPkg != null) "返回列表" else "返回",
                    onBack = {
                        if (editingGamePkg != null) editingGamePkg = null
                        else embeddedDetailTab = null
                    },
                    topBarTrailing = {
                        if (activeEditPkg == null && selectedTab == QgoNavTab.LIBRARY) {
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
                                    if (librarySearch.isEmpty()) {
                                        Text("搜索游戏…", color = Color.White.copy(alpha = 0.42f), fontSize = 12.sp)
                                    }
                                    BasicTextField(
                                        value = librarySearch,
                                        onValueChange = { librarySearch = it },
                                        singleLine = true,
                                        textStyle = TextStyle(color = Color.White, fontSize = 12.sp),
                                        cursorBrush = SolidColor(Color.White),
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                }
                                if (librarySearch.isNotEmpty()) {
                                    Icon(
                                        imageVector = Icons.Rounded.Close,
                                        contentDescription = "清除",
                                        tint = Color.White.copy(alpha = 0.56f),
                                        modifier = Modifier
                                            .size(14.dp)
                                            .clickable { librarySearch = "" }
                                    )
                                }
                            }
                            com.omniquest.app.ui.CleanActionBtn(if (libraryGridMode) "列表视图" else "宫格视图") {
                                libraryGridMode = !libraryGridMode
                            }
                            com.omniquest.app.ui.CleanActionBtn("刷新") {
                                scope.launch { controller.refreshLiveOculusProps() }
                            }
                        }
                    },
                    navItems = qgoMasterNav,
                    selectedId = selectedTab.id,
                    onSelectNav = { id ->
                        val next = QgoNavTab.entries.firstOrNull { it.id == id } ?: selectedTab
                        editingGamePkg = null
                        currentTab = next
                        embeddedDetailTab = next
                    }
                ) {
                    Column(
                        modifier = Modifier.fillMaxSize(),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        QgoDetectionStatus(runtime)
                        if (activeEditPkg != null) {
                            Text(
                                text = pageTitle,
                                color = Color.White,
                                fontSize = 20.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        } else if (selectedTab != QgoNavTab.LIBRARY) {
                            val tabDesc = when (selectedTab) {
                                QgoNavTab.PROFILES -> "管理全局预设、Horizon Home 画质与热门游戏推荐配置。"
                                QgoNavTab.RECORDING -> "自定义系统录屏分辨率、帧率、码率与双眼录制参数。"
                                QgoNavTab.HUD -> "配置游戏内悬浮性能监控浮窗及显示指标。"
                                QgoNavTab.TOOLS -> "实时读取 Oculus 系统属性、通道状态与诊断工具。"
                                QgoNavTab.SETTINGS -> "管理自动识别、启动前清后台联动与全局复位。"
                                else -> ""
                            }
                            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(selectedTab.label, color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
                                if (tabDesc.isNotBlank()) {
                                    Text(tabDesc, color = Color.White.copy(alpha = 0.62f), fontSize = 12.sp)
                                }
                            }
                        }
                        banner?.let { msg ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(Color.White.copy(alpha = 0.10f))
                                    .padding(horizontal = 14.dp, vertical = 8.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(msg, color = Color.White, fontSize = 13.sp, modifier = Modifier.weight(1f))
                                Text("关闭", color = VisionTokens.Blue, fontSize = 12.sp, modifier = Modifier.clickable { banner = null })
                            }
                        }
                        Box(Modifier.weight(1f).fillMaxWidth()) {
                            qgoBody()
                        }
                    }
                }
            }
            }
        } else {
            VisionToolSplitPane(
                windowTitle = "OmniBoost",
                pageTitle = pageTitle,
                navEntries = navEntries,
                selectedId = currentTab.id,
                onSelectNav = { id ->
                    editingGamePkg = null
                    currentTab = QgoNavTab.entries.firstOrNull { it.id == id } ?: QgoNavTab.LIBRARY
                },
                showBackButton = editingGamePkg != null,
                onBack = { editingGamePkg = null },
                bannerMessage = banner,
                onDismissBanner = { banner = null },
                headerLeading = {
                    if (editingGamePkg == null && currentTab == QgoNavTab.LIBRARY) {
                        QuestSearchField(
                            value = librarySearch,
                            onValueChange = { librarySearch = it },
                            label = "搜索游戏与应用",
                            placeholder = "搜索游戏与应用",
                            shape = QuestTextFieldShape.Pill,
                            clearContentDescription = "清除",
                            modifier = Modifier.width(248.dp)
                        )
                    }
                },
                headerActions = {
                    if (editingGamePkg == null && currentTab == QgoNavTab.LIBRARY) {
                        VisionCircleGlassButton(
                            contentDescription = if (libraryGridMode) "切换列表视图" else "切换宫格视图",
                            onClick = { libraryGridMode = !libraryGridMode }
                        ) {
                            Icon(
                                if (libraryGridMode) Icons.AutoMirrored.Rounded.ViewList else Icons.Rounded.GridView,
                                contentDescription = null,
                                tint = VisionTokens.TextPrimary,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                        VisionCircleGlassButton(contentDescription = "新建文件夹", onClick = { showCreateFolderModal = true }) {
                            Icon(Icons.Rounded.CreateNewFolder, contentDescription = null, tint = VisionTokens.TextPrimary, modifier = Modifier.size(20.dp))
                        }
                        VisionCircleGlassButton(contentDescription = "复位全部覆写", onClick = { showResetConfirmModal = true }) {
                            Icon(Icons.Rounded.RestartAlt, contentDescription = null, tint = VisionTokens.TextPrimary, modifier = Modifier.size(20.dp))
                        }
                        VisionCircleGlassButton(contentDescription = "刷新", onClick = { scope.launch { controller.refreshLiveOculusProps() } }) {
                            Icon(Icons.Rounded.Refresh, contentDescription = null, tint = VisionTokens.TextPrimary, modifier = Modifier.size(20.dp))
                        }
                    }
                },
                sidebarFooter = {
                    VisionGlassActionButton(
                        label = if (config.autoDetectEnabled) "Auto-Detect 开启中" else "开启 Auto-Detect",
                        style = if (config.autoDetectEnabled) VisionButtonStyle.Secondary else VisionButtonStyle.Primary,
                        icon = Icons.Rounded.RocketLaunch,
                        modifier = Modifier.fillMaxWidth(),
                        onClick = {
                            val next = !config.autoDetectEnabled
                            controller.updateConfig { it.copy(autoDetectEnabled = next) }
                            banner = if (next) "已开启 Auto-Detect：从主界面启动游戏将自动应用配置" else "已暂停 Auto-Detect"
                        }
                    )
                }
            ) {
                Column(Modifier.fillMaxSize()) {
                    QgoDetectionStatus(runtime)
                    Box(Modifier.weight(1f)) { qgoBody() }
                }
            }
        }

        // 弹窗 1：新建文件夹（严格使用 dev.questui.QuestPrompt）
        if (showCreateFolderModal) {
            QgoTextInputModal(
                title = "新建游戏文件夹",
                message = "创建自定义分组，方便按类型整理 VR 游戏与应用",
                placeholder = "例如：音游 / 射击 / 观影",
                confirmLabel = "创建",
                onConfirm = { name ->
                    controller.createFolder(name)
                    banner = "已创建文件夹「$name」"
                    showCreateFolderModal = false
                },
                onDismiss = { showCreateFolderModal = false }
            )
        }

        // 弹窗 2：确认一键恢复系统默认
        if (showResetConfirmModal) {
            QgoConfirmModal(
                title = "恢复系统默认画质",
                message = "将清空当前生效的所有 debug.oculus.* 画质与刷新率覆写（不会删除已保存的游戏配置）。",
                confirmLabel = "确认复位",
                destructive = true,
                onConfirm = {
                    showResetConfirmModal = false
                    scope.launch {
                        val res = controller.resetOptimizationProps()
                        banner = if (res.isSuccess) "已恢复系统默认画质参数" else "复位失败：${res.exceptionOrNull()?.message}"
                    }
                },
                onDismiss = { showResetConfirmModal = false }
            )
        }
    }
}

/**
 * 1. 游戏库主页（极简 VisionOS 风格：Hero 状态卡 + 胶囊搜索 + 分类分段 + 单一列表）
 */
@Composable
private fun QgoLibraryTab(
    apps: List<InstalledAppInfo>,
    config: QgoConfig,
    runtime: QgoRuntimeState,
    questModel: QuestModel,
    controller: QgoController,
    search: String,
    gridMode: Boolean,
    embedded: Boolean = false,
    onToggleGridMode: () -> Unit = {},
    onOpenGameDetail: (String) -> Unit,
    onNotice: (String) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var filterIdx by remember { mutableIntStateOf(0) } // 0=全部, 1=VR/MR, 2=2D, 3=已优化, 4=收藏
    var activeFolderId by remember { mutableStateOf<String?>(null) }

    val filteredApps = remember(apps, search, filterIdx, activeFolderId, config) {
        val q = search.trim()
        val folderPkgs = activeFolderId?.let { id -> config.folders.firstOrNull { it.id == id }?.packageNames?.toSet() }
        apps.filter { app ->
            !app.isSystemApp &&
                app.packageName !in config.hiddenPackages &&
                (folderPkgs == null || app.packageName in folderPkgs) &&
                (q.isBlank() || app.label.contains(q, true) || app.packageName.contains(q, true)) &&
                when (filterIdx) {
                    1 -> app.displayType == AppDisplayType.VR || app.displayType == AppDisplayType.MR
                    2 -> app.displayType == AppDisplayType.FLAT_2D
                    3 -> app.packageName in config.gameProfiles
                    4 -> app.packageName in config.favoritePackages
                    else -> true
                }
        }.sortedWith(
            compareByDescending<InstalledAppInfo> { it.packageName in config.favoritePackages }
                .thenByDescending { it.packageName in config.gameProfiles }
                .thenBy { it.label }
        )
    }

    if (embedded) {
        val visible = remember(filteredApps) { filteredApps }
        val filterLabels = listOf("全部", "VR / MR", "2D", "已优化", "收藏")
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
                    Text(
                        text = activeFolderId?.let { id -> config.folders.firstOrNull { it.id == id }?.name } ?: "游戏库",
                        color = Color.White,
                        fontSize = 20.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = "原生 ${questModel.nativeEyeWidth}×${questModel.nativeEyeHeight} · " +
                            (if (runtime.privilegedReady) "通道就绪" else "需连接 Shizuku") +
                            " · Auto-Detect ${if (config.autoDetectEnabled) "开启" else "关闭"}",
                        color = Color.White.copy(alpha = 0.62f),
                        fontSize = 12.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                if (!runtime.privilegedReady) {
                    com.omniquest.app.ui.CleanActionBtn("连接 Shizuku", primary = true) {
                        openToolWindow(context, "shizuku")
                    }
                }
            }

            // 轻量筛选胶囊行（支持横向滚动以展示全部自定义文件夹）
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                filterLabels.forEachIndexed { idx, label ->
                    val selected = filterIdx == idx && activeFolderId == null
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(if (selected) Color.White.copy(alpha = 0.22f) else Color.White.copy(alpha = 0.08f))
                            .clickable { filterIdx = idx; activeFolderId = null }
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
                if (config.folders.isNotEmpty()) {
                    config.folders.forEach { folder ->
                        val selected = activeFolderId == folder.id
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .background(if (selected) Color(0xFF38BDF8).copy(alpha = 0.24f) else Color.White.copy(alpha = 0.06f))
                                .clickable { activeFolderId = if (selected) null else folder.id }
                                .padding(horizontal = 10.dp, vertical = 5.dp)
                        ) {
                            Text(
                                text = folder.name,
                                color = if (selected) Color(0xFFBAE6FD) else Color.White.copy(alpha = 0.66f),
                                fontSize = 12.sp,
                                maxLines = 1
                            )
                        }
                    }
                }
            }

            if (visible.isEmpty()) {
                Box(modifier = Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    Text("没有匹配的游戏或应用", color = Color.White.copy(alpha = 0.56f), fontSize = 13.sp)
                }
            } else if (gridMode) {
                BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
                    val cols = if (maxWidth >= 560.dp) 3 else 2
                    val rows = visible.chunked(cols)
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        items(rows.size, key = { idx -> "emb_grid_${rows[idx].first().packageName}" }) { rowIdx ->
                            val rowApps = rows[rowIdx]
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                rowApps.forEach { app ->
                                    val prof = config.gameProfiles[app.packageName]
                                    val fav = app.packageName in config.favoritePackages
                                    QgoAppGridCard(
                                        app = app,
                                        profile = prof,
                                        isFavorite = fav,
                                        softSurface = true,
                                        onClick = { onOpenGameDetail(app.packageName) },
                                        onToggleFavorite = { controller.toggleFavorite(app.packageName) },
                                        onQuickLaunch = {
                                            scope.launch {
                                                val r = controller.launchGameWithProfile(app.packageName, app.label)
                                                onNotice(r.getOrElse { it.message ?: "启动失败" })
                                            }
                                        },
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                                repeat(cols - rowApps.size) { Spacer(Modifier.weight(1f)) }
                            }
                        }
                    }
                }
            } else {
                LazyColumn(
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    items(visible, key = { it.packageName }) { app ->
                        val prof = config.gameProfiles[app.packageName]
                        Column(modifier = Modifier.fillMaxWidth()) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .clickable { onOpenGameDetail(app.packageName) }
                                    .padding(horizontal = 8.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                QgoAppIconBadge(
                                    packageName = app.packageName,
                                    label = app.label,
                                    size = 36.dp,
                                    cornerRadius = 9.dp
                                )
                                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text(
                                        text = app.label,
                                        color = Color.White,
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.Medium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = prof?.compactSummary() ?: "未配置 · 点击进入画质与联动设置",
                                        color = Color.White.copy(alpha = 0.54f),
                                        fontSize = 11.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                if (prof != null) {
                                    Box(
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(7.dp))
                                            .background(Color(0xFF34D399).copy(alpha = 0.16f))
                                            .padding(horizontal = 8.dp, vertical = 3.dp)
                                    ) {
                                        Text(prof.tier.badge, color = Color(0xFF34D399), fontSize = 11.sp, fontWeight = FontWeight.Medium)
                                    }
                                }
                                Box(
                                    modifier = Modifier
                                        .size(30.dp)
                                        .clip(CircleShape)
                                        .background(Color.White.copy(alpha = 0.12f))
                                        .clickable {
                                            scope.launch {
                                                val r = controller.launchGameWithProfile(app.packageName, app.label)
                                                onNotice(r.getOrElse { it.message ?: "启动失败" })
                                            }
                                        },
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(Icons.Rounded.PlayArrow, contentDescription = "启动并优化", tint = Color.White, modifier = Modifier.size(17.dp))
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
                    text = "显示 ${visible.size} 款 · 已调校 ${config.gameProfiles.size} 款 · 当前状态：${runtime.activeAppliedBadge}",
                    color = Color.White.copy(alpha = 0.66f),
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                com.omniquest.app.ui.CleanActionBtn(
                    text = if (config.autoDetectEnabled) "关闭自动适配" else "开启自动适配",
                    primary = !config.autoDetectEnabled
                ) {
                    val next = !config.autoDetectEnabled
                    controller.updateConfig { it.copy(autoDetectEnabled = next) }
                    onNotice(if (next) "已开启 Auto-Detect：启动游戏将自动应用配置" else "已暂停 Auto-Detect")
                }
            }
        }
        return
    }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val gridColumns = when {
            maxWidth >= 680.dp -> 3
            maxWidth >= 420.dp -> 2
            else -> 1
        }
        val sectionTitle = activeFolderId?.let { id -> config.folders.firstOrNull { it.id == id }?.name } ?: "已安装应用 (${filteredApps.size})"
        val visible = remember(filteredApps) { filteredApps }

        VisionContentList {
            // Hero 状态卡
            item(key = "qgo_hero") {
                VisionHeroStatusCard(
                    leading = { PageGlassIcon(R.id.ic_glass_game_tuning, OrganicMeshPalettes.GameTuning, 100.dp) },
                    icon = Icons.Rounded.RocketLaunch,
                    accent = if (runtime.privilegedReady) VisionTokens.Green else VisionTokens.Amber,
                    title = if (runtime.privilegedReady) "${questModel.displayName} 智擎引擎就绪" else "等待连接内置 Shizuku",
                    badgeText = runtime.activeAppliedBadge,
                    badgeColor = if (runtime.activeAppliedPackage != null) VisionTokens.Green else VisionTokens.Blue,
                    subtitle = buildString {
                        append("原生单眼 ${questModel.nativeEyeWidth}×${questModel.nativeEyeHeight}")
                        append(" · Auto-Detect ")
                        append(if (config.autoDetectEnabled && runtime.accessibilityAutoDetectReady) "毫秒级监听中" else if (config.autoDetectEnabled) "后台守护中" else "已关闭")
                    },
                    trailing = if (!runtime.privilegedReady) {
                        {
                            VisionGlassActionButton("启动 Shizuku", VisionButtonStyle.Primary, onClick = { openToolWindow(context, "shizuku") })
                        }
                    } else null
                )
            }

            // 分类筛选
            item(key = "qgo_filter") {
                QuestSegmentedControl(
                    labels = listOf("全部", "VR / MR", "2D", "已优化", "收藏"),
                    selected = filterIdx,
                    onSelect = { filterIdx = it; activeFolderId = null },
                    modifier = Modifier.fillMaxWidth()
                )
            }

            // 自定义文件夹行（精简展示，点选过滤）
            if (config.folders.isNotEmpty()) {
                item(key = "qgo_folders") {
                    VisionGroup("自定义文件夹") {
                        config.folders.forEachIndexed { idx, folder ->
                            val selected = activeFolderId == folder.id
                            VisionRow(
                                icon = Icons.Rounded.Folder,
                                iconTint = if (selected) VisionTokens.Green else VisionTokens.Blue,
                                title = folder.name,
                                subtitle = "${folder.packageNames.size} 个应用${if (selected) " · 当前筛选中" else ""}",
                                showDivider = idx < config.folders.lastIndex,
                                onClick = { activeFolderId = if (selected) null else folder.id },
                                trailing = { VisionChevronTrailing(if (selected) "显示全部" else null) }
                            )
                        }
                    }
                }
            }

            if (gridMode) {
                item(key = "qgo_grid_header") {
                    QuestSectionHeader(
                        title = sectionTitle,
                        modifier = Modifier.padding(start = 12.dp, end = 8.dp)
                    )
                }
                if (visible.isEmpty()) {
                    item(key = "qgo_grid_empty") {
                        VisionGroup {
                            VisionRow(title = "暂无匹配的应用", subtitle = "请更换筛选分类或清空搜索词")
                        }
                    }
                } else {
                    val rows = visible.chunked(gridColumns)
                    items(rows.size, key = { idx -> "qgo_grid_row_${rows[idx].first().packageName}" }) { rowIdx ->
                        val rowApps = rows[rowIdx]
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(14.dp)
                        ) {
                            rowApps.forEach { app ->
                                val prof = config.gameProfiles[app.packageName]
                                val fav = app.packageName in config.favoritePackages
                                QgoAppGridCard(
                                    app = app,
                                    profile = prof,
                                    isFavorite = fav,
                                    onClick = { onOpenGameDetail(app.packageName) },
                                    onToggleFavorite = { controller.toggleFavorite(app.packageName) },
                                    onQuickLaunch = {
                                        scope.launch {
                                            val r = controller.launchGameWithProfile(app.packageName, app.label)
                                            onNotice(r.getOrElse { it.message ?: "启动失败" })
                                        }
                                    },
                                    modifier = Modifier.weight(1f)
                                )
                            }
                            repeat(gridColumns - rowApps.size) {
                                Spacer(Modifier.weight(1f))
                            }
                        }
                    }
                }
            } else {
                // 游戏列表分组表（应用真实图标 + 名称/配置摘要 + 一键启动圆形按钮 + 箭头进详情）
                item(key = "qgo_apps") {
                    VisionGroup(sectionTitle) {
                        if (visible.isEmpty()) {
                            VisionRow(title = "暂无匹配的应用", subtitle = "请更换筛选分类或清空搜索词")
                        } else {
                            visible.forEachIndexed { idx, app ->
                                val prof = config.gameProfiles[app.packageName]
                                VisionRow(
                                    title = app.label,
                                    subtitle = prof?.let { "${it.tier.badge} · ${it.compactSummary()}" } ?: "未配置（点击进入画质与联动设置）",
                                    showDivider = idx < visible.lastIndex,
                                    onClick = { onOpenGameDetail(app.packageName) },
                                    leading = {
                                        QgoAppIconBadge(
                                            packageName = app.packageName,
                                            label = app.label,
                                            size = 38.dp,
                                            cornerRadius = 10.dp
                                        )
                                    },
                                    trailing = {
                                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                            if (prof != null) {
                                                VisionStatusBadge(prof.tier.badge, VisionTokens.Green)
                                            }
                                            VisionCircleGlassButton(contentDescription = "启动并优化", onClick = {
                                                scope.launch {
                                                    val r = controller.launchGameWithProfile(app.packageName, app.label)
                                                    onNotice(r.getOrElse { it.message ?: "启动失败" })
                                                }
                                            }) {
                                                Icon(Icons.Rounded.PlayArrow, contentDescription = null, tint = VisionTokens.TextPrimary, modifier = Modifier.size(20.dp))
                                            }
                                            VisionChevronTrailing()
                                        }
                                    }
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun QgoAppGridCard(
    app: InstalledAppInfo,
    profile: QgoGameProfile?,
    isFavorite: Boolean,
    softSurface: Boolean = false,
    onClick: () -> Unit,
    onToggleFavorite: () -> Unit,
    onQuickLaunch: () -> Unit,
    modifier: Modifier = Modifier
) {
    val interactions = remember { MutableInteractionSource() }
    val hovered by interactions.collectIsHoveredAsState()
    val focused by interactions.collectIsFocusedAsState()
    val cardBg by animateColorAsState(
        when {
            softSurface && (hovered || focused) -> Color.White.copy(alpha = 0.14f)
            softSurface -> Color.White.copy(alpha = 0.08f)
            hovered || focused -> Color.White.copy(alpha = 0.08f)
            else -> VisionTokens.TableSurface
        },
        label = "QgoCardBg"
    )
    val shape = RoundedCornerShape(if (softSurface) 16.dp else 20.dp)

    Column(
        modifier = modifier
            .clip(shape)
            .background(cardBg)
            .then(if (softSurface) Modifier else Modifier.visionSpecularBorder(20.dp, interactions))
            .clickable(
                interactionSource = interactions,
                indication = null,
                role = Role.Button,
                onClick = onClick
            )
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(16f / 9.5f)
        ) {
            QgoAppCardCover(
                packageName = app.packageName,
                label = app.label,
                modifier = Modifier.fillMaxSize()
            )
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(
                                Color.Black.copy(alpha = 0.20f),
                                Color.Transparent,
                                Color.Black.copy(alpha = 0.55f)
                            )
                        )
                    )
            )
            // 左上角：优化档位或应用类型角标
            Box(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(10.dp)
            ) {
                if (profile != null) {
                    VisionStatusBadge(profile.tier.badge, VisionTokens.Green)
                } else {
                    val typeLabel = when (app.displayType) {
                        AppDisplayType.VR -> "VR"
                        AppDisplayType.MR -> "MR"
                        AppDisplayType.FLAT_2D -> "2D"
                    }
                    Text(
                        text = typeLabel,
                        color = VisionTokens.TextPrimary,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(Color.Black.copy(alpha = 0.48f))
                            .padding(horizontal = 9.dp, vertical = 4.dp)
                    )
                }
            }
            // 右上角：收藏按钮
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(8.dp)
            ) {
                QuestSymbolButton(
                    onClick = onToggleFavorite,
                    size = QuestSymbolButtonSize.Small,
                    showBackground = true,
                    contentDescription = if (isFavorite) "取消收藏" else "收藏"
                ) { tint ->
                    Icon(
                        imageVector = if (isFavorite) Icons.Rounded.Star else Icons.Rounded.StarOutline,
                        contentDescription = null,
                        tint = if (isFavorite) VisionTokens.Amber else tint,
                        modifier = Modifier.size(16.dp)
                    )
                }
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            QgoAppIconBadge(
                packageName = app.packageName,
                label = app.label,
                size = 36.dp,
                cornerRadius = 9.dp
            )
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Text(
                    text = app.label,
                    color = VisionTokens.TextPrimary,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = profile?.compactSummary() ?: "未配置 · 点击调优",
                    color = VisionTokens.TextSecondary,
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            QuestSymbolButton(
                onClick = onQuickLaunch,
                size = QuestSymbolButtonSize.Small,
                showBackground = true,
                contentDescription = "快速启动 ${app.label}"
            ) { tint ->
                Icon(
                    imageVector = Icons.Rounded.PlayArrow,
                    contentDescription = null,
                    tint = tint,
                    modifier = Modifier.size(18.dp)
                )
            }
        }
    }
}

/**
 * 单款游戏优化详情页（画质参数 + 性能档位 + OmniQuest 音量/按键/HUD 超融合联动）
 */
@Composable
private fun QgoGameDetailScreen(
    vm: OmniQuestViewModel,
    packageName: String,
    appLabel: String,
    questModel: QuestModel,
    config: QgoConfig,
    controller: QgoController,
    onBack: () -> Unit,
    onNotice: (String) -> Unit
) {
    val scope = rememberCoroutineScope()
    val volumeScenes by vm.container.appVolume.config.collectAsState()
    val keyMapperCfg by vm.container.keyMapper.config.collectAsState()

    val existing = if (packageName == QgoConfig.PACKAGE_HOME) config.homeProfile
    else config.gameProfiles[packageName] ?: QgoGameProfile(packageName = packageName, tier = QgoTier.ORIGINAL)

    var draft by remember(packageName, config.activePlans[packageName]) { mutableStateOf(existing) }
    var showPlanName by remember(packageName) { mutableStateOf(false) }
    var deletePlan by remember(packageName) { mutableStateOf<String?>(null) }
    val installed by vm.apps.collectAsState()
    val app = installed.firstOrNull { it.packageName == packageName }
    val context = LocalContext.current
    val largeGame by androidx.compose.runtime.produceState(false, app) {
        if (app != null && app.displayType != AppDisplayType.FLAT_2D) {
            val size = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                runCatching {
                    val stats = context.getSystemService(android.app.usage.StorageStatsManager::class.java)
                        ?.queryStatsForPackage(android.os.storage.StorageManager.UUID_DEFAULT, packageName,
                            android.os.Process.myUserHandle())
                    stats?.let { it.appBytes + it.dataBytes }
                }.getOrNull() ?: app.apkSizeBytes
            }
            value = size > 2L * 1024 * 1024 * 1024
        }
    }
    var showVolumeLinkModal by remember { mutableStateOf(false) }
    var showKeyMapperLinkModal by remember { mutableStateOf(false) }
    var showFolderAssignModal by remember { mutableStateOf(false) }

    val refreshOptions = listOf(null) + questModel.supportedRefreshRates
    val cpuOptions = listOf(null) + (0..questModel.maxCpuLevel).toList()
    val gpuOptions = listOf(null) + (0..questModel.maxGpuLevel).toList()
    val ffrOptions = listOf(null) + FfrLevel.entries

    Box(Modifier.fillMaxSize()) {
        VisionContentList {
            if (packageName != QgoConfig.PACKAGE_HOME) item("plans") {
                val plans = config.savedPlans[packageName].orEmpty()
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("启动方案", color = Color.White)
                    plans.keys.forEach { name ->
                        com.omniquest.app.ui.CleanActionBtn(name, primary = config.activePlans[packageName] == name) {
                            controller.updateConfig { it.selectPlan(packageName, name) }
                            draft = plans.getValue(name)
                            onNotice("已切换到 $name，下次启动应用")
                        }
                    }
                    if (plans.size < 4) com.omniquest.app.ui.CleanActionBtn("另存为…") { showPlanName = true }
                    if (plans.size > 1) com.omniquest.app.ui.CleanActionBtn("删除当前方案") {
                        deletePlan = config.activePlans[packageName]
                    }
                }
            }
            // 顶部实时像素预览 Hero 卡
            item(key = "gd_hero") {
                val w = draft.resolvedWidth(questModel)
                val h = draft.resolvedHeight(questModel)
                VisionHeroStatusCard(
                    icon = if (packageName == QgoConfig.PACKAGE_HOME) Icons.Rounded.Home else Icons.Rounded.SportsEsports,
                    accent = VisionTokens.Blue,
                    title = "${draft.resolutionPercent}% ($w × $h)",
                    badgeText = draft.tier.badge,
                    subtitle = draft.compactSummary(),
                    leading = if (packageName != QgoConfig.PACKAGE_HOME) {
                        {
                            QgoAppIconBadge(
                                packageName = packageName,
                                label = appLabel,
                                size = 48.dp,
                                cornerRadius = 12.dp
                            )
                        }
                    } else null,
                    trailing = {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            VisionGlassActionButton("保存", VisionButtonStyle.Secondary, onClick = {
                                controller.saveGameProfile(draft)
                                onNotice("已保存 $appLabel 的优化配置")
                            })
                            VisionGlassActionButton(
                                label = if (packageName == QgoConfig.PACKAGE_HOME) "保存并应用" else "应用",
                                style = if (packageName == QgoConfig.PACKAGE_HOME) VisionButtonStyle.Primary else VisionButtonStyle.Secondary,
                                onClick = {
                                    controller.saveGameProfile(draft)
                                    scope.launch {
                                        val res = controller.applyGameProfile(draft, appLabel, "详情页立即应用")
                                        onNotice(res.fold(
                                            onSuccess = { "已写入 $appLabel 属性（${draft.tier.badge}），冷启动 VR 应用后在 VrApi 生效" },
                                            onFailure = { "应用失败：${it.message}" }
                                        ))
                                    }
                                }
                            )
                            if (packageName != QgoConfig.PACKAGE_HOME) {
                                VisionGlassActionButton(
                                    label = "快速启动",
                                    style = VisionButtonStyle.Primary,
                                    icon = Icons.Rounded.PlayArrow,
                                    onClick = {
                                        controller.saveGameProfile(draft)
                                        scope.launch {
                                            val res = controller.launchGameWithProfile(packageName, appLabel)
                                            onNotice(res.getOrElse { "启动失败：${it.message}" })
                                        }
                                    }
                                )
                            }
                        }
                    }
                )
            }

            // 1. 快速档位选择
            item(key = "gd_tier") {
                VisionGroup("快速画质与性能档位") {
                    val tiers = listOf(QgoTier.ORIGINAL, QgoTier.BATTERY, QgoTier.BALANCED, QgoTier.HD, QgoTier.HD_PLUS, QgoTier.PERFORMANCE)
                    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp)) {
                        QuestSegmentedControl(
                            labels = tiers.map { it.badge },
                            selected = tiers.indexOf(draft.tier).coerceAtLeast(0),
                            onSelect = { idx ->
                                val t = tiers[idx]
                                val base = QgoPresetCatalog.buildTierProfile(packageName, t, questModel)
                                draft = base.copy(
                                    cleanOnLaunch = draft.cleanOnLaunch,
                                    capture = draft.capture,
                                    autoShowHud = draft.autoShowHud,
                                    linkedVolumeSceneId = draft.linkedVolumeSceneId,
                                    linkedAppVolumePercent = draft.linkedAppVolumePercent,
                                    linkedKeyMapperSceneId = draft.linkedKeyMapperSceneId
                                )
                            },
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
            }

            // 2. 分辨率与刷新率
            item(key = "gd_display") {
                VisionGroup("分辨率与刷新率") {
                    VisionSliderTableRow(
                        title = "渲染分辨率比例",
                        subtitle = "单眼目标像素 ${draft.resolvedWidth(questModel)} × ${draft.resolvedHeight(questModel)}",
                        valueLabel = "${draft.resolutionPercent}%",
                        value = draft.resolutionPercent.toFloat(),
                        valueRange = 50f..220f,
                        steps = 33,
                        showDivider = true,
                        onValueChange = { v ->
                            val pct = ((v / 5f).roundToInt() * 5).coerceIn(50, 220)
                            draft = draft.copy(tier = QgoTier.CUSTOM, resolutionPercent = pct)
                        }
                    )
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(16.dp)
                    ) {
                        Text("目标刷新率", color = VisionTokens.TextPrimary, fontSize = 15.sp, modifier = Modifier.weight(0.55f))
                        QuestSegmentedControl(
                            labels = refreshOptions.map { it?.let { hz -> "${hz}Hz" } ?: "默认" },
                            selected = refreshOptions.indexOf(draft.refreshRateHz).coerceAtLeast(0),
                            onSelect = { idx -> draft = draft.copy(tier = QgoTier.CUSTOM, refreshRateHz = refreshOptions[idx]) },
                            modifier = Modifier.weight(1.45f)
                        )
                    }
                }
            }

            // 3. CPU / GPU / FFR
            item(key = "gd_perf") {
                VisionGroup("处理器与注视点渲染 (FFR)") {
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Text("CPU 等级", color = VisionTokens.TextPrimary, fontSize = 15.sp, modifier = Modifier.weight(0.45f))
                        QuestSegmentedControl(
                            labels = cpuOptions.map { it?.toString() ?: "动态" },
                            selected = cpuOptions.indexOf(draft.cpuLevel).coerceAtLeast(0),
                            onSelect = { idx -> draft = draft.copy(tier = QgoTier.CUSTOM, cpuLevel = cpuOptions[idx]) },
                            modifier = Modifier.weight(1.55f)
                        )
                    }
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Text("GPU 等级", color = VisionTokens.TextPrimary, fontSize = 15.sp, modifier = Modifier.weight(0.45f))
                        QuestSegmentedControl(
                            labels = gpuOptions.map { it?.toString() ?: "动态" },
                            selected = gpuOptions.indexOf(draft.gpuLevel).coerceAtLeast(0),
                            onSelect = { idx -> draft = draft.copy(tier = QgoTier.CUSTOM, gpuLevel = gpuOptions[idx]) },
                            modifier = Modifier.weight(1.55f)
                        )
                    }
                    VisionToggleRow(
                        title = "AdrenoBoost 图形加速",
                        subtitle = "提升 GPU 瞬时升频响应，减少复杂场景掉帧",
                        checked = draft.adrenoBoost,
                        showDivider = true,
                        onCheckedChange = { draft = draft.copy(tier = QgoTier.CUSTOM, adrenoBoost = it) }
                    )
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Text("固定注视点", color = VisionTokens.TextPrimary, fontSize = 15.sp, modifier = Modifier.weight(0.45f))
                        QuestSegmentedControl(
                            labels = ffrOptions.map { it?.label ?: "默认" },
                            selected = ffrOptions.indexOf(draft.ffrLevel).coerceAtLeast(0),
                            onSelect = { idx -> draft = draft.copy(tier = QgoTier.CUSTOM, ffrLevel = ffrOptions[idx]) },
                            modifier = Modifier.weight(1.55f)
                        )
                    }
                    VisionToggleRow(
                        title = "动态注视点渲染 (Dynamic FFR)",
                        subtitle = "根据 GPU 负载自动调节边缘降采样强度",
                        checked = draft.dynamicFfr == true,
                        onCheckedChange = { draft = draft.copy(tier = QgoTier.CUSTOM, dynamicFfr = it) }
                    )
                }
            }

            // 3.5 超分与画面稳定（Quest 3 专属增强）
            item(key = "gd_stability") {
                val sharpenModes = QgoSharpeningMode.entries
                VisionGroup("超分与画面稳定") {
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 20.dp, vertical = 14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(
                            Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Text("超分与锐化", color = VisionTokens.TextPrimary, fontSize = 15.sp, modifier = Modifier.weight(0.45f))
                            QuestSegmentedControl(
                                labels = sharpenModes.map { it.badge },
                                selected = sharpenModes.indexOf(draft.sharpeningMode).coerceAtLeast(0),
                                onSelect = { idx -> draft = draft.copy(tier = QgoTier.CUSTOM, sharpeningMode = sharpenModes[idx]) },
                                modifier = Modifier.weight(1.55f)
                            )
                        }
                        Text(
                            text = "${draft.sharpeningMode.description}（通过 debug.oculus.layerFilter 实时通知 Horizon OS 合成器）",
                            color = VisionTokens.TextSecondary,
                            fontSize = 12.sp,
                            lineHeight = 16.sp
                        )
                    }
                    androidx.compose.material3.HorizontalDivider(
                        modifier = Modifier.padding(horizontal = 20.dp),
                        color = VisionTokens.Divider
                    )
                    VisionToggleRow(
                        title = "锁定动态分辨率 100% (禁用 DRS 降画质)",
                        subtitle = "写入 debug.oculus.dynResScaler=1.0，防止游戏动态下调渲染分辨率导致画面发糊",
                        checked = draft.disableDrs,
                        showDivider = true,
                        onCheckedChange = { draft = draft.copy(tier = QgoTier.CUSTOM, disableDrs = it) }
                    )
                    VisionToggleRow(
                        title = "强制关闭 AppSW 补帧",
                        subtitle = "写入 debug.oculus.forceSpaceWarp=0 与 adaptiveSpaceWarp=0，消除 36/45fps 果冻感与拖影",
                        checked = draft.disableAppSw,
                        onCheckedChange = { draft = draft.copy(tier = QgoTier.CUSTOM, disableAppSw = it) }
                    )
                }
            }

            // 4. 模块 8：OmniQuest 专属超融合联动（使用弹窗选择，保持页面极致清爽）
            if (packageName != QgoConfig.PACKAGE_HOME) {
                item("game_links") {
                    QgoLaunchSettings(draft, largeGame) { draft = it }
                }
                item(key = "gd_fusion") {
                    val linkedVolName = volumeScenes.scenes.firstOrNull { it.id == draft.linkedVolumeSceneId }?.name ?: "不联动"
                    val linkedKmName = keyMapperCfg.scenes.firstOrNull { it.id == draft.linkedKeyMapperSceneId }?.name ?: "不联动"
                    val assignedFolders = config.folders.filter { packageName in it.packageNames }.joinToString("、") { it.name }.ifBlank { "未归类" }
                    VisionGroup("OmniQuest 协同联动") {
                        VisionToggleRow(
                            title = "启动游戏时自动显示性能浮窗 HUD",
                            subtitle = "退出返回主界面后自动隐藏",
                            checked = draft.autoShowHud,
                            showDivider = true,
                            onCheckedChange = { draft = draft.copy(autoShowHud = it) }
                        )
                        VisionRow(
                            icon = Icons.Rounded.GraphicEq,
                            iconTint = VisionTokens.Green,
                            title = "联动应用音量场景",
                            subtitle = "启动时自动切换：$linkedVolName",
                            showDivider = true,
                            onClick = { showVolumeLinkModal = true },
                            trailing = { VisionChevronTrailing(linkedVolName) }
                        )
                        VisionRow(
                            icon = Icons.Rounded.Keyboard,
                            iconTint = VisionTokens.Purple,
                            title = "联动按键映射场景",
                            subtitle = "启动时自动激活：$linkedKmName",
                            showDivider = true,
                            onClick = { showKeyMapperLinkModal = true },
                            trailing = { VisionChevronTrailing(linkedKmName) }
                        )
                        VisionRow(
                            icon = Icons.Rounded.Folder,
                            iconTint = VisionTokens.Blue,
                            title = "所属文件夹与收藏",
                            subtitle = assignedFolders,
                            onClick = { showFolderAssignModal = true },
                            trailing = { VisionChevronTrailing() }
                        )
                    }
                }

                item(key = "gd_danger") {
                    VisionGroup("管理") {
                        VisionRow(
                            title = if (packageName in config.favoritePackages) "取消收藏" else "收藏置顶",
                            showDivider = true,
                            onClick = {
                                controller.toggleFavorite(packageName)
                                onNotice("已更新收藏状态")
                            },
                            trailing = { VisionChevronTrailing() }
                        )
                        VisionRow(
                            title = "清除该游戏的所有启动方案",
                            subtitle = "恢复为未配置状态，启动时不再覆写参数",
                            onClick = {
                                controller.removeGameProfile(packageName)
                                onNotice("已清除 $appLabel 的优化配置")
                                onBack()
                            },
                            trailing = { VisionStatusBadge("清除", VisionTokens.Red) }
                        )
                    }
                }
            }
        }

        deletePlan?.let { name ->
            QgoConfirmModal("删除启动方案", "删除「$name」并切换到另一套已保存方案？", "删除", destructive = true,
                onConfirm = {
                    controller.updateConfig { it.removePlan(packageName, name) }
                    deletePlan = null
                },
                onDismiss = { deletePlan = null })
        }
        if (showPlanName) QgoTextInputModal("另存为启动方案", "每款游戏最多四套，名称不超过 24 字", "方案名称",
            onConfirm = { name ->
                val used = config.savedPlans[packageName].orEmpty()
                if (name.length > 24 || name in used || (name == "默认" && packageName in config.gameProfiles)) {
                    onNotice("名称已使用或过长")
                } else {
                    controller.updateConfig { it.savePlan(draft, name) }
                    onNotice("已保存并激活 $name")
                }
                showPlanName = false
            }, onDismiss = { showPlanName = false })

        // 弹窗：选择联动音量场景
        if (showVolumeLinkModal) {
            QgoPickerModal(
                title = "联动应用音量场景",
                message = "启动 $appLabel 时自动切换到选中的音量场景",
                options = listOf(null to "不联动") + volumeScenes.scenes.map { it.id to it.name },
                selectedId = draft.linkedVolumeSceneId,
                onSelect = { id ->
                    draft = draft.copy(linkedVolumeSceneId = id)
                    showVolumeLinkModal = false
                },
                onDismiss = { showVolumeLinkModal = false }
            )
        }

        // 弹窗：选择联动按键映射场景
        if (showKeyMapperLinkModal) {
            QgoPickerModal(
                title = "联动按键映射场景",
                message = "启动 $appLabel 时自动激活选中的按键映射场景",
                options = listOf(null to "不联动") + keyMapperCfg.scenes.map { it.id to it.name },
                selectedId = draft.linkedKeyMapperSceneId,
                onSelect = { id ->
                    draft = draft.copy(linkedKeyMapperSceneId = id)
                    showKeyMapperLinkModal = false
                },
                onDismiss = { showKeyMapperLinkModal = false }
            )
        }

        // 弹窗：加入自定义文件夹
        if (showFolderAssignModal) {
            QgoPickerModal(
                title = "归类到文件夹",
                message = "点击文件夹即可将 $appLabel 加入或移出该分组",
                options = config.folders.map { it.id to "${it.name}${if (packageName in it.packageNames) " ✓" else ""}" },
                selectedId = null,
                onSelect = { fId ->
                    if (fId != null) controller.togglePackageInFolder(fId, packageName)
                },
                onDismiss = { showFolderAssignModal = false }
            )
        }
    }
}

// region Reusable QuestPrompt Modals (严格使用 dev.questui.QuestPrompt)

@Composable
internal fun QgoConfirmModal(
    title: String,
    message: String,
    confirmLabel: String,
    destructive: Boolean = false,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit
) {
    com.omniquest.app.phonecast.OmniLinkPromptDialog(
        title = title,
        message = message,
        onDismissRequest = onDismiss,
        actions = listOf(
            com.omniquest.app.phonecast.OmniLinkAction(
                label = confirmLabel,
                primary = !destructive,
                destructive = destructive,
                onClick = onConfirm
            ),
            com.omniquest.app.phonecast.OmniLinkAction(label = "取消", onClick = onDismiss)
        )
    )
}

@Composable
internal fun QgoTextInputModal(
    title: String,
    message: String,
    placeholder: String,
    initialValue: String = "",
    confirmLabel: String = "确定",
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit
) {
    var text by remember(initialValue) { mutableStateOf(initialValue) }
    com.omniquest.app.phonecast.OmniLinkPromptDialog(
        title = title,
        message = message,
        onDismissRequest = onDismiss,
        content = {
            QuestTextField(
                value = text,
                onValueChange = { text = it },
                label = placeholder,
                placeholder = placeholder,
                shape = QuestTextFieldShape.Rounded,
                modifier = Modifier.fillMaxWidth()
            )
        },
        actions = listOf(
            com.omniquest.app.phonecast.OmniLinkAction(
                label = confirmLabel,
                primary = true,
                enabled = text.isNotBlank(),
                onClick = { onConfirm(text.trim()) }
            ),
            com.omniquest.app.phonecast.OmniLinkAction(label = "取消", onClick = onDismiss)
        )
    )
}

@Composable
internal fun QgoPickerModal(
    title: String,
    message: String,
    options: List<Pair<String?, String>>,
    selectedId: String?,
    onSelect: (String?) -> Unit,
    onDismiss: () -> Unit
) {
    com.omniquest.app.phonecast.OmniLinkPromptDialog(
        title = title,
        message = message,
        onDismissRequest = onDismiss,
        actions = options.map { (id, label) ->
            com.omniquest.app.phonecast.OmniLinkAction(
                label = if (id == selectedId && id != null) "✓ $label" else label,
                primary = id == selectedId,
                onClick = { onSelect(id) }
            )
        } + com.omniquest.app.phonecast.OmniLinkAction(label = "关闭", onClick = onDismiss)
    )
}

// endregion

@Composable
private fun QgoDetectionStatus(runtime: QgoRuntimeState) {
    val context = LocalContext.current
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(runtime.detectionChannel, color = Color(0xFFBAE6FD), fontSize = 13.sp)
        Text(if (runtime.privilegedReady) runtime.verification else "只读 · 无法写入调校参数",
            modifier = Modifier.weight(1f), color = Color.White.copy(alpha = .78f),
            fontSize = 13.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
        if (!runtime.privilegedReady) com.omniquest.app.ui.CleanActionBtn("连接 Shizuku") {
            openToolWindow(context, "shizuku")
        }
    }
}
