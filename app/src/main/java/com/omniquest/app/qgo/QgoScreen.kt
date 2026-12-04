package com.omniquest.app.qgo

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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Build
import androidx.compose.material.icons.rounded.CreateNewFolder
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Keyboard
import androidx.compose.material.icons.rounded.MonitorHeart
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material.icons.rounded.RocketLaunch
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.SportsEsports
import androidx.compose.material.icons.rounded.Star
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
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
import dev.questui.QuestSegmentedControl
import dev.questui.QuestTextField
import dev.questui.QuestTextFieldShape
import dev.questui.QuestToggle
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

internal enum class QgoNavTab(val id: String, val label: String, val icon: ImageVector, val group: String) {
    LIBRARY("library", "游戏库", Icons.Rounded.SportsEsports, ""),
    PROFILES("profiles", "配置库", Icons.Rounded.AutoAwesome, ""),
    RECORDING("recording", "录屏增强", Icons.Rounded.Videocam, ""),
    HUD("hud", "性能浮窗", Icons.Rounded.MonitorHeart, ""),
    TOOLS("tools", "工具与诊断", Icons.Rounded.Build, "工具与设置"),
    SETTINGS("settings", "设置", Icons.Rounded.Settings, "工具与设置")
}

@Composable
fun QgoScreen(vm: OmniQuestViewModel) {
    val controller = vm.container.qgo
    val config by controller.config.collectAsState()
    val runtime by controller.runtime.collectAsState()
    val apps by vm.apps.collectAsState()
    val questModel = vm.staticInfo.questModel
    val scope = rememberCoroutineScope()

    var currentTab by remember { mutableStateOf(QgoNavTab.LIBRARY) }
    var editingGamePkg by remember { mutableStateOf<String?>(null) }
    var banner by remember { mutableStateOf<String?>(null) }

    // 弹窗状态（遵循“该弹窗就弹窗，主界面保持极致简洁”）
    var showCreateFolderModal by remember { mutableStateOf(false) }
    var showResetConfirmModal by remember { mutableStateOf(false) }

    val appLabelMap = remember(apps) { apps.associate { it.packageName to it.label } }
    val optimizedCount = config.gameProfiles.size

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

    Box(Modifier.fillMaxSize()) {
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
            headerActions = {
                if (editingGamePkg == null && currentTab == QgoNavTab.LIBRARY) {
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
                    QgoNavTab.LIBRARY -> QgoLibraryTab(
                        apps = apps,
                        config = config,
                        runtime = runtime,
                        questModel = questModel,
                        controller = controller,
                        onOpenGameDetail = { editingGamePkg = it },
                        onNotice = { banner = it }
                    )

                    QgoNavTab.PROFILES -> QgoProfilesTab(
                        config = config,
                        questModel = questModel,
                        apps = apps,
                        controller = controller,
                        onEditHome = { editingGamePkg = QgoConfig.PACKAGE_HOME },
                        onNotice = { banner = it }
                    )

                    QgoNavTab.RECORDING -> QgoRecordingTab(
                        config = config,
                        controller = controller,
                        onNotice = { banner = it }
                    )

                    QgoNavTab.HUD -> QgoHudTab(
                        vm = vm,
                        controller = controller,
                        onNotice = { banner = it }
                    )

                    QgoNavTab.TOOLS -> QgoToolsDiagTab(
                        config = config,
                        runtime = runtime,
                        controller = controller,
                        onNotice = { banner = it }
                    )

                    QgoNavTab.SETTINGS -> QgoSettingsTab(
                        vm = vm,
                        config = config,
                        runtime = runtime,
                        controller = controller,
                        onNotice = { banner = it }
                    )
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
    onOpenGameDetail: (String) -> Unit,
    onNotice: (String) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var search by remember { mutableStateOf("") }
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

    VisionContentList {
        // Hero 状态卡
        item(key = "qgo_hero") {
            VisionHeroStatusCard(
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

        // 搜索 + 分类筛选
        item(key = "qgo_filter") {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                QuestTextField(
                    value = search,
                    onValueChange = { search = it },
                    label = "搜索游戏与应用",
                    placeholder = "按名称或包名搜索",
                    shape = QuestTextFieldShape.Pill,
                    modifier = Modifier.fillMaxWidth()
                )
                QuestSegmentedControl(
                    labels = listOf("全部", "VR / MR", "2D", "已优化", "收藏"),
                    selected = filterIdx,
                    onSelect = { filterIdx = it; activeFolderId = null },
                    modifier = Modifier.fillMaxWidth()
                )
            }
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

        // 游戏列表分组表（极简行：图标 + 名称/配置摘要 + 一键启动圆形按钮 + 箭头进详情）
        item(key = "qgo_apps") {
            val title = activeFolderId?.let { id -> config.folders.firstOrNull { it.id == id }?.name } ?: "已安装应用 (${filteredApps.size})"
            VisionGroup(title) {
                if (filteredApps.isEmpty()) {
                    VisionRow(title = "暂无匹配的应用", subtitle = "请更换筛选分类或清空搜索词")
                } else {
                    val visible = filteredApps.take(60)
                    visible.forEachIndexed { idx, app ->
                        val prof = config.gameProfiles[app.packageName]
                        val fav = app.packageName in config.favoritePackages
                        VisionRow(
                            icon = if (fav) Icons.Rounded.Star else Icons.Rounded.SportsEsports,
                            iconTint = if (fav) VisionTokens.Amber else if (prof != null) VisionTokens.Green else VisionTokens.Blue,
                            title = app.label,
                            subtitle = prof?.let { "${it.tier.badge} · ${it.compactSummary()}" } ?: "未配置（点击进入画质与联动设置）",
                            showDivider = idx < visible.lastIndex,
                            onClick = { onOpenGameDetail(app.packageName) },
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

    var draft by remember(packageName) { mutableStateOf(existing) }
    var showVolumeLinkModal by remember { mutableStateOf(false) }
    var showKeyMapperLinkModal by remember { mutableStateOf(false) }
    var showFolderAssignModal by remember { mutableStateOf(false) }

    val refreshOptions = listOf(null) + questModel.supportedRefreshRates
    val cpuOptions = listOf(null) + (0..questModel.maxCpuLevel).toList()
    val gpuOptions = listOf(null) + (0..questModel.maxGpuLevel).toList()
    val ffrOptions = listOf(null) + FfrLevel.entries

    Box(Modifier.fillMaxSize()) {
        VisionContentList {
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
                    trailing = {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            VisionGlassActionButton("保存", VisionButtonStyle.Secondary, onClick = {
                                controller.saveGameProfile(draft)
                                onNotice("已保存 $appLabel 的优化配置")
                            })
                            VisionGlassActionButton("保存并应用", VisionButtonStyle.Primary, onClick = {
                                controller.saveGameProfile(draft)
                                scope.launch {
                                    val res = controller.applyGameProfile(draft, appLabel, "详情页立即应用")
                                    onNotice(res.fold(
                                        onSuccess = { "已应用并回读验证 $appLabel (${draft.tier.badge})" },
                                        onFailure = { "应用失败：${it.message}" }
                                    ))
                                }
                            })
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

            // 4. 模块 8：OmniQuest 专属超融合联动（使用弹窗选择，保持页面极致清爽）
            if (packageName != QgoConfig.PACKAGE_HOME) {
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
                            title = "清除该游戏的自定义优化配置",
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
