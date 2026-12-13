package com.omniquest.app.appvolume

import com.omniquest.core.designsystem.OmniVisionMenuDivider
import com.omniquest.core.designsystem.OmniVisionMenuRow
import com.omniquest.core.designsystem.SpatialDropdownMenu
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Undo
import androidx.compose.material.icons.automirrored.rounded.VolumeOff
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.AutoMode
import androidx.compose.material.icons.rounded.BugReport
import androidx.compose.material.icons.rounded.CheckBox
import androidx.compose.material.icons.rounded.CheckBoxOutlineBlank
import androidx.compose.material.icons.rounded.Checklist
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Headphones
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.PushPin
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Speaker
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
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
import com.omniquest.core.model.InstalledAppInfo
import dev.questui.QuestSegmentedControl
import dev.questui.QuestSlider
import dev.questui.QuestSliderSize
import dev.questui.QuestTextField
import dev.questui.QuestTextFieldShape
import kotlin.math.roundToInt

internal enum class AppVolumeNavTab(val id: String, val label: String, val icon: ImageVector, val group: String) {
    MIXER("mixer", "混音台", Icons.Rounded.GraphicEq, ""),
    APPS("apps", "应用", Icons.Rounded.Apps, ""),
    SCENES("scenes", "场景", Icons.Rounded.Layers, ""),
    AUTOMATION("automation", "自动化", Icons.Rounded.AutoMode, ""),
    DIAGNOSTICS("diagnostics", "测试与诊断", Icons.Rounded.BugReport, "工具与设置"),
    SETTINGS("settings", "设置", Icons.Rounded.Settings, "工具与设置")
}

@Composable
fun AppVolumeScreen(vm: OmniQuestViewModel) {
    val context = LocalContext.current
    val controller = vm.container.appVolume
    val config by controller.config.collectAsState()
    val runtime by controller.runtime.collectAsState()
    val effectiveMap by controller.effectiveVolumes.collectAsState()
    val outputDevices by controller.outputDevices.collectAsState()
    val conflicts by controller.conflicts.collectAsState()
    val installedApps by vm.apps.collectAsState()

    var currentTab by remember { mutableStateOf(AppVolumeNavTab.MIXER) }
    var detailPackage by remember { mutableStateOf<String?>(null) }
    var showQuickPanel by remember { mutableStateOf(false) }
    var batchMode by remember { mutableStateOf(false) }
    var banner by remember { mutableStateOf<String?>(null) }

    val appLabelMap = remember(installedApps) { installedApps.associate { it.packageName to it.label } }
    val playingCount = remember(effectiveMap) { effectiveMap.values.count { it.isPlaying } }

    LaunchedEffect(Unit) {
        if (installedApps.isEmpty()) vm.refreshApps()
        controller.refreshAllOnce()
    }

    val navEntries = remember(playingCount, conflicts.size) {
        AppVolumeNavTab.entries.map { tab ->
            VisionNavEntry(
                id = tab.id,
                label = tab.label,
                icon = tab.icon,
                count = when (tab) {
                    AppVolumeNavTab.MIXER -> playingCount.takeIf { it > 0 }?.toString()
                    AppVolumeNavTab.DIAGNOSTICS -> conflicts.size.takeIf { it > 0 }?.toString()
                    else -> null
                },
                group = tab.group
            )
        }
    }

    val pageTitle = when {
        detailPackage != null -> appLabelMap[detailPackage] ?: detailPackage!!
        else -> currentTab.label
    }

    Box(Modifier.fillMaxSize()) {
        VisionToolSplitPane(
            windowTitle = "应用音量",
            pageTitle = pageTitle,
            navEntries = navEntries,
            selectedId = currentTab.id,
            onSelectNav = { id ->
                detailPackage = null
                batchMode = false
                currentTab = AppVolumeNavTab.entries.firstOrNull { it.id == id } ?: AppVolumeNavTab.MIXER
            },
            showBackButton = detailPackage != null,
            onBack = { detailPackage = null },
            bannerMessage = banner,
            onDismissBanner = { banner = null },
            headerActions = {
                if (detailPackage == null && currentTab == AppVolumeNavTab.MIXER) {
                    VisionCircleGlassButton(contentDescription = "批量调节", onClick = { batchMode = !batchMode }) {
                        Icon(
                            Icons.Rounded.Checklist,
                            contentDescription = null,
                            tint = if (batchMode) VisionTokens.Blue else VisionTokens.TextPrimary,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    VisionCircleGlassButton(contentDescription = "独立音量弹窗", onClick = {
                        AppVolumePopupWindowActivity.toggle(context)
                    }) {
                        Icon(Icons.Rounded.Tune, contentDescription = null, tint = VisionTokens.TextPrimary, modifier = Modifier.size(20.dp))
                    }
                    VisionCircleGlassButton(contentDescription = "刷新", onClick = { controller.refreshAllOnce() }) {
                        Icon(Icons.Rounded.Refresh, contentDescription = null, tint = VisionTokens.TextPrimary, modifier = Modifier.size(20.dp))
                    }
                }
            },
            sidebarFooter = {
                VisionGlassActionButton(
                    label = if (config.paused) "恢复音量管理" else "暂停音量管理",
                    style = if (config.paused) VisionButtonStyle.Primary else VisionButtonStyle.Secondary,
                    icon = if (config.paused) Icons.Rounded.PlayArrow else Icons.Rounded.Pause,
                    modifier = Modifier.fillMaxWidth(),
                    onClick = {
                        val next = !config.paused
                        controller.setPaused(next)
                        banner = if (next) "已暂停独立音量管理" else "已恢复独立音量管理"
                    }
                )
            }
        ) {
            val openPkg = detailPackage
            if (openPkg != null) {
                AppVolumeDetailView(
                    packageName = openPkg,
                    appLabel = appLabelMap[openPkg] ?: openPkg,
                    config = config,
                    effective = effectiveMap[openPkg] ?: controller.resolveEffectiveVolume(openPkg),
                    outputDevices = outputDevices,
                    controller = controller,
                    onJumpScene = { detailPackage = null; currentTab = AppVolumeNavTab.SCENES },
                    onJumpAutomation = { detailPackage = null; currentTab = AppVolumeNavTab.AUTOMATION },
                    onNotice = { banner = it }
                )
            } else {
                when (currentTab) {
                    AppVolumeNavTab.MIXER -> MixerTab(
                        config = config,
                        runtime = runtime,
                        effectiveMap = effectiveMap,
                        appLabelMap = appLabelMap,
                        controller = controller,
                        batchMode = batchMode,
                        onExitBatch = { batchMode = false },
                        onOpenAppDetail = { detailPackage = it },
                        onNotice = { banner = it }
                    )

                    AppVolumeNavTab.APPS -> AppsVolumeTab(
                        installedApps = installedApps,
                        config = config,
                        effectiveMap = effectiveMap,
                        controller = controller,
                        onOpenAppDetail = { detailPackage = it }
                    )

                    AppVolumeNavTab.SCENES -> VolumeScenesTab(
                        vm = vm,
                        config = config,
                        installedApps = installedApps,
                        appLabelMap = appLabelMap,
                        controller = controller
                    )

                    AppVolumeNavTab.AUTOMATION -> VolumeAutomationTab(
                        vm = vm,
                        config = config,
                        runtime = runtime,
                        outputDevices = outputDevices,
                        installedApps = installedApps,
                        appLabelMap = appLabelMap,
                        controller = controller
                    )

                    AppVolumeNavTab.DIAGNOSTICS -> VolumeDiagnosticsTab(
                        vm = vm,
                        config = config,
                        runtime = runtime,
                        effectiveMap = effectiveMap,
                        appLabelMap = appLabelMap,
                        controller = controller,
                        onJumpScene = { currentTab = AppVolumeNavTab.SCENES },
                        onJumpAutomation = { currentTab = AppVolumeNavTab.AUTOMATION },
                        onJumpSettings = { currentTab = AppVolumeNavTab.SETTINGS }
                    )

                    AppVolumeNavTab.SETTINGS -> VolumeSettingsTab(
                        vm = vm,
                        config = config,
                        runtime = runtime,
                        installedApps = installedApps,
                        controller = controller
                    )
                }
            }
        }

        if (showQuickPanel) {
            QuickVolumePanelModal(
                config = config,
                runtime = runtime,
                effectiveMap = effectiveMap,
                appLabelMap = appLabelMap,
                controller = controller,
                onOpenDetail = { pkg -> showQuickPanel = false; detailPackage = pkg },
                onSwitchScene = { showQuickPanel = false; currentTab = AppVolumeNavTab.SCENES },
                onDismiss = { showQuickPanel = false }
            )
        }
    }
}

/**
 * 1. 混音台：极简 VisionOS 分组表风格（Hero 状态卡 + 系统与保存方式表 + 正在发声/固定应用表）
 */
@Composable
private fun MixerTab(
    config: AppVolumeConfig,
    runtime: AppVolumeRuntimeState,
    effectiveMap: Map<String, EffectiveAppVolume>,
    appLabelMap: Map<String, String>,
    controller: AppVolumeController,
    batchMode: Boolean,
    onExitBatch: () -> Unit,
    onOpenAppDetail: (String) -> Unit,
    onNotice: (String) -> Unit
) {
    val context = LocalContext.current
    val canUndo by controller.canUndoBatch.collectAsState()
    var selectedPkgs by remember(batchMode) { mutableStateOf(setOf<String>()) }

    val activeApps = remember(effectiveMap, appLabelMap) {
        effectiveMap.values
            .filter { it.isPlaying || it.players.isNotEmpty() }
            .sortedWith(compareByDescending<EffectiveAppVolume> { it.isPlaying }.thenBy { appLabelMap[it.packageName] ?: it.packageName })
    }
    val pinnedOnlyApps = remember(effectiveMap, config.profiles) {
        effectiveMap.values
            .filter { it.pinned && it.players.isEmpty() }
            .sortedBy { config.profiles[it.packageName]?.pinOrder ?: Int.MAX_VALUE }
    }

    val activeSceneName = config.scenes.firstOrNull {
        it.id == (config.tempScene?.sceneId ?: config.activeSceneId)
    }?.name ?: "默认"

    VisionContentList {
        // 顶部状态 Hero 卡片（对齐 ShizukuStatusCard）
        item(key = "mixer_hero") {
            val accent = when {
                config.paused -> VisionTokens.Amber
                runtime.audioBinderReady -> VisionTokens.Green
                runtime.shizukuConnected -> VisionTokens.Blue
                else -> VisionTokens.Amber
            }
            VisionHeroStatusCard(
                icon = if (runtime.activeOutputDevice.isBluetooth || runtime.activeOutputDevice.isWired) Icons.Rounded.Headphones else Icons.Rounded.Speaker,
                accent = accent,
                title = runtime.activeOutputDevice.name,
                badgeText = when {
                    config.paused -> "已暂停"
                    runtime.audioBinderReady -> "已接管"
                    runtime.shizukuConnected -> "观察模式"
                    else -> "未连接"
                },
                subtitle = "${runtime.activeOutputDevice.typeLabel} · 当前场景：$activeSceneName · 已识别 ${activeApps.size} 个发声应用",
                trailing = if (!runtime.shizukuConnected) {
                    {
                        VisionGlassActionButton(
                            label = "启动 Shizuku",
                            style = VisionButtonStyle.Primary,
                            onClick = { openToolWindow(context, "shizuku") }
                        )
                    }
                } else null
            )
        }

        // 批量调节操作栏（仅在点击右上角批量图标时出现，平时完全不占空间）
        if (batchMode || canUndo) {
            item(key = "batch_bar") {
                VisionGroup("批量调节") {
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        if (batchMode) {
                            Text("已选 ${selectedPkgs.size} 项", color = VisionTokens.TextSecondary, fontSize = 14.sp, modifier = Modifier.weight(1f))
                            VisionGlassActionButton("设为 50%", enabled = selectedPkgs.isNotEmpty(), onClick = {
                                controller.batchAdjustApps(selectedPkgs, volumePercent = 50)
                                onNotice("已将 ${selectedPkgs.size} 个应用设为 50%")
                                onExitBatch()
                            })
                            VisionGlassActionButton("静音", style = VisionButtonStyle.Destructive, enabled = selectedPkgs.isNotEmpty(), onClick = {
                                controller.batchAdjustApps(selectedPkgs, mute = true)
                                onNotice("已静音 ${selectedPkgs.size} 个应用")
                                onExitBatch()
                            })
                            VisionGlassActionButton("恢复默认", enabled = selectedPkgs.isNotEmpty(), onClick = {
                                controller.batchAdjustApps(selectedPkgs, resetDefault = true)
                                onNotice("已恢复 ${selectedPkgs.size} 个应用默认音量")
                                onExitBatch()
                            })
                        } else if (canUndo) {
                            Text("刚刚执行了批量调节", color = VisionTokens.TextSecondary, fontSize = 14.sp, modifier = Modifier.weight(1f))
                            VisionGlassActionButton("撤销上次批量操作", icon = Icons.AutoMirrored.Rounded.Undo, style = VisionButtonStyle.Primary, onClick = {
                                if (controller.undoLastBatch()) onNotice("已撤销上次批量调节")
                            })
                        }
                    }
                }
            }
        }

        // 分组 1：系统媒体音量与保存去向（合并在一个干净的 Inset Table 中）
        item(key = "mixer_system") {
            VisionGroup("系统音量") {
                VisionSliderTableRow(
                    title = "系统媒体音量",
                    subtitle = "独立于各应用的相对音量",
                    valueLabel = "${runtime.systemMediaVolumePercent}%",
                    value = runtime.systemMediaVolumePercent.toFloat(),
                    valueRange = 0f..100f,
                    showDivider = true,
                    onValueChange = { controller.setSystemMediaVolume(it.roundToInt()) }
                )
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    Column(Modifier.weight(0.9f)) {
                        Text("滑块保存至", color = VisionTokens.TextPrimary, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                        Text(config.saveTarget.hint, color = VisionTokens.TextSecondary, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    QuestSegmentedControl(
                        labels = VolumeSaveTarget.entries.map { it.label },
                        selected = VolumeSaveTarget.entries.indexOf(config.saveTarget),
                        onSelect = { controller.setSaveTarget(VolumeSaveTarget.entries[it]) },
                        modifier = Modifier.weight(1.3f)
                    )
                }
            }
        }

        // 分组 2：正在发声的应用（统一放在一个干净的 Inset Grouped Table 里）
        item(key = "mixer_active") {
            VisionGroup("正在发声") {
                if (activeApps.isEmpty()) {
                    VisionRow(
                        title = "暂无正在发声的应用",
                        subtitle = "播放视频、音乐或游戏后会自动出现在此处，可实时独立调节音量"
                    )
                } else {
                    activeApps.forEachIndexed { idx, item ->
                        val label = appLabelMap[item.packageName] ?: item.packageName
                        CleanMixerAppRow(
                            item = item,
                            appLabel = label,
                            sliderStep = config.sliderStep,
                            applyOnReleaseOnly = config.applyOnReleaseOnly,
                            showPercent = config.showPercent,
                            batchMode = batchMode,
                            selected = item.packageName in selectedPkgs,
                            showDivider = idx < activeApps.lastIndex,
                            onToggleSelect = {
                                selectedPkgs = if (item.packageName in selectedPkgs) selectedPkgs - item.packageName else selectedPkgs + item.packageName
                            },
                            onVolumeChange = { vol -> controller.setAppVolume(item.packageName, label, vol) },
                            onToggleMute = { controller.toggleAppMute(item.packageName, label) },
                            onOpenDetail = { onOpenAppDetail(item.packageName) }
                        )
                    }
                }
            }
        }

        // 分组 3：固定应用（未播放时也保留在混音台）
        if (pinnedOnlyApps.isNotEmpty()) {
            item(key = "mixer_pinned") {
                VisionGroup("已固定应用") {
                    pinnedOnlyApps.forEachIndexed { idx, item ->
                        val label = appLabelMap[item.packageName] ?: item.packageName
                        CleanMixerAppRow(
                            item = item,
                            appLabel = label,
                            sliderStep = config.sliderStep,
                            applyOnReleaseOnly = config.applyOnReleaseOnly,
                            showPercent = config.showPercent,
                            batchMode = batchMode,
                            selected = item.packageName in selectedPkgs,
                            showDivider = idx < pinnedOnlyApps.lastIndex,
                            onToggleSelect = {
                                selectedPkgs = if (item.packageName in selectedPkgs) selectedPkgs - item.packageName else selectedPkgs + item.packageName
                            },
                            onVolumeChange = { vol -> controller.setAppVolume(item.packageName, label, vol) },
                            onToggleMute = { controller.toggleAppMute(item.packageName, label) },
                            onOpenDetail = { onOpenAppDetail(item.packageName) }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun CleanMixerAppRow(
    item: EffectiveAppVolume,
    appLabel: String,
    sliderStep: Int,
    applyOnReleaseOnly: Boolean,
    showPercent: Boolean,
    batchMode: Boolean,
    selected: Boolean,
    showDivider: Boolean,
    onToggleSelect: () -> Unit,
    onVolumeChange: (Int) -> Unit,
    onToggleMute: () -> Unit,
    onOpenDetail: () -> Unit
) {
    var dragVol by remember(item.packageName, item.displayVolume) { mutableIntStateOf(item.displayVolume) }
    val statusColor = when (item.applyStatus) {
        VolumeApplyStatus.APPLIED, VolumeApplyStatus.SENT -> VisionTokens.Green
        VolumeApplyStatus.ON_PLAYBACK -> VisionTokens.Blue
        VolumeApplyStatus.WAITING_SERVICE -> VisionTokens.Amber
        VolumeApplyStatus.UNAVAILABLE -> VisionTokens.Red
    }
    val subLine = buildString {
        append(item.sourceDetail)
        if (item.players.size > 1) append(" · ${item.players.size} 个播放器")
    }

    Column(Modifier.fillMaxWidth()) {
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
                if (batchMode) {
                    Icon(
                        imageVector = if (selected) Icons.Rounded.CheckBox else Icons.Rounded.CheckBoxOutlineBlank,
                        contentDescription = null,
                        tint = if (selected) VisionTokens.Blue else VisionTokens.TextSecondary,
                        modifier = Modifier.size(22.dp).clickable(onClick = onToggleSelect)
                    )
                }
                AppMuteIconButton(
                    packageName = item.packageName,
                    appLabel = appLabel,
                    muted = item.effectiveMuted,
                    onClick = onToggleMute,
                    size = 42.dp
                )
                Column(Modifier.weight(1f).clickable(onClick = onOpenDetail), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(appLabel, color = if (item.effectiveMuted) VisionTokens.TextSecondary else VisionTokens.TextPrimary, fontSize = 16.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        VisionStatusBadge(item.applyStatus.label, statusColor)
                    }
                    Text(subLine, color = VisionTokens.TextSecondary, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                if (showPercent) {
                    Text(
                        text = if (item.effectiveMuted) "静音" else "${dragVol}%",
                        color = if (item.effectiveMuted) VisionTokens.Red else VisionTokens.TextPrimary,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
                Box(
                    Modifier
                        .size(36.dp)
                        .clip(CircleShape)
                        .clickable(onClick = onOpenDetail),
                    contentAlignment = Alignment.Center
                ) {
                    VisionChevronTrailing()
                }
            }

            QuestSlider(
                value = dragVol.toFloat(),
                onValueChange = { raw ->
                    val step = sliderStep.coerceIn(1, 20)
                    val snapped = ((raw / step).roundToInt() * step).coerceIn(0, 100)
                    dragVol = snapped
                    if (!applyOnReleaseOnly) onVolumeChange(snapped)
                },
                onValueChangeFinished = { if (applyOnReleaseOnly) onVolumeChange(dragVol) },
                valueRange = 0f..100f,
                size = QuestSliderSize.Regular,
                modifier = Modifier.fillMaxWidth()
            )
        }
        if (showDivider) {
            HorizontalDivider(modifier = Modifier.padding(horizontal = 20.dp), color = VisionTokens.Divider)
        }
    }
}

/**
 * 2.1 应用列表（对齐 Shizuku Apps 页面风格：顶部胶囊搜索 + 单行筛选 + 干净列表）
 */
@Composable
private fun AppsVolumeTab(
    installedApps: List<InstalledAppInfo>,
    config: AppVolumeConfig,
    effectiveMap: Map<String, EffectiveAppVolume>,
    controller: AppVolumeController,
    onOpenAppDetail: (String) -> Unit
) {
    var search by remember { mutableStateOf("") }
    var filterIdx by remember { mutableIntStateOf(0) }

    val filtered = remember(installedApps, search, filterIdx, effectiveMap, config.profiles) {
        val q = search.trim()
        installedApps.filter { app ->
            val eff = effectiveMap[app.packageName]
            val prof = config.profiles[app.packageName]
            val matchQ = q.isBlank() || app.label.contains(q, true) || app.packageName.contains(q, true)
            val matchF = when (filterIdx) {
                1 -> eff?.isPlaying == true
                2 -> prof != null
                3 -> eff?.effectiveMuted == true || prof?.defaultMuted == true
                4 -> prof?.pinned == true
                else -> true
            }
            matchQ && matchF
        }
    }

    VisionContentList {
        item(key = "apps_filter") {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                QuestTextField(
                    value = search,
                    onValueChange = { search = it },
                    label = "搜索应用",
                    placeholder = "按应用名称或包名筛选",
                    shape = QuestTextFieldShape.Pill,
                    modifier = Modifier.fillMaxWidth()
                )
                QuestSegmentedControl(
                    labels = listOf("全部", "发声中", "已配置", "已静音", "已固定"),
                    selected = filterIdx,
                    onSelect = { filterIdx = it },
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }

        item(key = "apps_list") {
            VisionGroup("已安装应用 (${filtered.size})") {
                if (filtered.isEmpty()) {
                    VisionRow(title = "没有匹配的应用", subtitle = "请调整搜索关键词或切换筛选分类")
                } else {
                    val visible = filtered.take(60)
                    visible.forEachIndexed { idx, app ->
                        val eff = effectiveMap[app.packageName] ?: controller.resolveEffectiveVolume(app.packageName)
                        Column(Modifier.fillMaxWidth()) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { onOpenAppDetail(app.packageName) }
                                    .padding(horizontal = 20.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                AppMuteIconButton(
                                    packageName = app.packageName,
                                    appLabel = app.label,
                                    muted = eff.effectiveMuted,
                                    onClick = { controller.toggleAppMute(app.packageName, app.label) },
                                    size = 38.dp
                                )
                                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text(
                                        text = app.label,
                                        color = if (eff.effectiveMuted) VisionTokens.TextSecondary else VisionTokens.TextPrimary,
                                        fontSize = 15.sp,
                                        fontWeight = FontWeight.Medium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = "${eff.applyStatus.label} · ${eff.sourceDetail}",
                                        color = VisionTokens.TextSecondary,
                                        fontSize = 12.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                    if (eff.pinned) {
                                        Icon(Icons.Rounded.PushPin, contentDescription = null, tint = VisionTokens.Blue, modifier = Modifier.size(16.dp))
                                    }
                                    VisionChevronTrailing(if (eff.effectiveMuted) "静音" else "${eff.effectiveVolume}%")
                                }
                            }
                            if (idx < visible.lastIndex) {
                                HorizontalDivider(modifier = Modifier.padding(horizontal = 20.dp), color = VisionTokens.Divider)
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * 2.2 应用音量详情 + 2.3 按输出设备音量 + 2.4 关联场景与规则
 */
@Composable
private fun AppVolumeDetailView(
    packageName: String,
    appLabel: String,
    config: AppVolumeConfig,
    effective: EffectiveAppVolume,
    outputDevices: List<AudioOutputDeviceInfo>,
    controller: AppVolumeController,
    onJumpScene: () -> Unit,
    onJumpAutomation: () -> Unit,
    onNotice: (String) -> Unit
) {
    val profile = config.profiles[packageName] ?: AppAudioProfile(packageName)

    VisionContentList {
        item(key = "detail_hero") {
            VisionHeroStatusCard(
                icon = Icons.Rounded.GraphicEq,
                accent = if (effective.isPlaying) VisionTokens.Green else VisionTokens.Blue,
                title = if (effective.effectiveMuted) "当前静音" else "当前生效 ${effective.effectiveVolume}%",
                badgeText = effective.applyStatus.label,
                subtitle = "来源：${effective.sourceType.label} (${effective.sourceDetail}) · 默认 ${profile.defaultVolume}%",
                trailing = {
                    VisionGlassActionButton("重置默认", style = VisionButtonStyle.Secondary, onClick = {
                        controller.resetAppVolume(packageName, appLabel)
                        onNotice("已恢复 $appLabel 默认音量")
                    })
                }
            )
        }

        item(key = "detail_prefs") {
            VisionGroup("长期配置") {
                VisionSliderTableRow(
                    title = "默认音量",
                    valueLabel = "${profile.defaultVolume}%",
                    value = profile.defaultVolume.toFloat(),
                    valueRange = 0f..100f,
                    showDivider = true,
                    onValueChange = { controller.setAppVolume(packageName, appLabel, it.roundToInt(), VolumeSaveTarget.APP_DEFAULT) }
                )
                VisionToggleRow(
                    title = "固定在混音台",
                    subtitle = "未播放时也保留在混音台，可提前预设音量",
                    checked = profile.pinned,
                    showDivider = true,
                    onCheckedChange = { controller.toggleAppPinned(packageName) }
                )
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    Text("取消静音时恢复", color = VisionTokens.TextPrimary, fontSize = 15.sp, modifier = Modifier.weight(0.8f))
                    QuestSegmentedControl(
                        labels = MuteRestorePolicy.entries.map { it.label },
                        selected = MuteRestorePolicy.entries.indexOf(profile.muteRestorePolicy),
                        onSelect = { idx -> controller.updateProfile(packageName) { it.copy(muteRestorePolicy = MuteRestorePolicy.entries[idx]) } },
                        modifier = Modifier.weight(1.2f)
                    )
                }
            }
        }

        item(key = "detail_devices") {
            val devicesToShow = outputDevices.ifEmpty {
                listOf(AudioOutputDeviceInfo("speaker", "本机扬声器", "本机扬声器", isActive = true))
            }
            VisionGroup("按输出设备独立音量") {
                devicesToShow.forEachIndexed { idx, dev ->
                    val savedVol = profile.deviceVolumes[dev.id]
                    if (savedVol != null) {
                        VisionSliderTableRow(
                            title = dev.name,
                            subtitle = dev.typeLabel,
                            valueLabel = "${savedVol}%",
                            value = savedVol.toFloat(),
                            valueRange = 0f..100f,
                            showDivider = idx < devicesToShow.lastIndex,
                            onValueChange = { controller.setAppDeviceVolume(packageName, dev.id, it.roundToInt()) }
                        )
                    } else {
                        VisionRow(
                            icon = Icons.Rounded.Headphones,
                            title = dev.name,
                            subtitle = "${dev.typeLabel} · 当前跟随默认音量 (${profile.defaultVolume}%)",
                            showDivider = idx < devicesToShow.lastIndex,
                            trailing = {
                                VisionGlassActionButton("单独设置", onClick = {
                                    controller.setAppDeviceVolume(packageName, dev.id, profile.defaultVolume)
                                })
                            }
                        )
                    }
                }
            }
        }

        item(key = "detail_players_and_links") {
            val linkedScenes = config.scenes.filter { packageName in it.appVolumes || packageName in it.mutedApps }
            val linkedRules = config.rules.filter { packageName in it.actionAppVolumes || packageName in it.actionMuteApps || packageName in it.foregroundPackages }
            VisionGroup("播放器与关联规则") {
                VisionRow(
                    title = "当前识别播放器",
                    subtitle = if (effective.players.isEmpty()) "应用当前未发声" else effective.players.joinToString(" / ") { "piid:${it.piid} ${it.playerType}(${it.stateLabel})" },
                    showDivider = true
                )
                VisionRow(
                    title = "关联场景",
                    subtitle = linkedScenes.joinToString("、") { it.name }.ifBlank { "无" },
                    showDivider = true,
                    onClick = onJumpScene,
                    trailing = { VisionChevronTrailing() }
                )
                VisionRow(
                    title = "关联自动化规则",
                    subtitle = linkedRules.joinToString("、") { it.name }.ifBlank { "无" },
                    onClick = onJumpAutomation,
                    trailing = { VisionChevronTrailing() }
                )
            }
        }
    }
}

/**
 * 1.4 快捷音量面板浮层（极简 VisionOS 风格）
 */
@Composable
private fun QuickVolumePanelModal(
    config: AppVolumeConfig,
    runtime: AppVolumeRuntimeState,
    effectiveMap: Map<String, EffectiveAppVolume>,
    appLabelMap: Map<String, String>,
    controller: AppVolumeController,
    onOpenDetail: (String) -> Unit,
    onSwitchScene: () -> Unit,
    onDismiss: () -> Unit
) {
    val items = effectiveMap.values
        .filter { it.isPlaying || it.pinned }
        .sortedByDescending { it.isPlaying }
        .take(config.maxPinnedInQuickPanel.coerceIn(3, 8))
    var sceneMenuOpen by remember { mutableStateOf(false) }
    val activeScene = config.scenes.firstOrNull { it.id == (config.tempScene?.sceneId ?: config.activeSceneId) }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.56f))
            .clickable(onClick = onDismiss)
            .padding(32.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(
            modifier = Modifier
                .widthIn(min = 440.dp, max = 540.dp)
                .clip(RoundedCornerShape(22.dp))
                .background(VisionTokens.PromptSurface)
                .clickable(enabled = false, onClick = {})
                .padding(22.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                Column {
                    Text("快捷音量面板", color = VisionTokens.TextPrimary, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
                    Text(runtime.activeOutputDevice.name, color = VisionTokens.TextSecondary, fontSize = 13.sp)
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Box {
                        dev.questui.QuestDropdownButton(
                            label = activeScene?.name ?: "切换场景",
                            size = dev.questui.QuestDropdownSize.Small,
                            onClick = { sceneMenuOpen = true }
                        )
                        SpatialDropdownMenu(sceneMenuOpen, { sceneMenuOpen = false }) {
                            config.scenes.forEach { scene ->
                                OmniVisionMenuRow(
                                    label = scene.name,
                                    checkmarkSlot = true,
                                    checked = scene.id == activeScene?.id,
                                    onClick = {
                                        sceneMenuOpen = false
                                        controller.activateScene(scene.id)
                                    }
                                )
                            }
                            if (config.scenes.isNotEmpty()) OmniVisionMenuDivider()
                            OmniVisionMenuRow(label = "管理场景", showChevron = true, onClick = {
                                sceneMenuOpen = false
                                onSwitchScene()
                            })
                        }
                    }
                    VisionCircleGlassButton("关闭", onClick = onDismiss) {
                        Icon(Icons.Rounded.Close, contentDescription = null, tint = VisionTokens.TextPrimary, modifier = Modifier.size(18.dp))
                    }
                }
            }
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                CompactVolumeOverlayRow(
                    packageName = null,
                    label = "系统媒体",
                    volumePercent = runtime.systemMediaVolumePercent,
                    muted = runtime.systemMediaVolumePercent <= 0,
                    isPlaying = false,
                    highlighted = false,
                    sliderStep = config.sliderStep,
                    fallbackIcon = Icons.Rounded.Speaker,
                    fallbackTint = VisionTokens.TextPrimary,
                    onVolumeChange = { controller.setSystemMediaVolume(it) },
                    onToggleMute = {
                        val cur = runtime.systemMediaVolumePercent
                        controller.setSystemMediaVolume(if (cur > 0) 0 else 50)
                    }
                )
                items.forEach { eff ->
                    val label = appLabelMap[eff.packageName] ?: eff.packageName
                    CompactVolumeOverlayRow(
                        packageName = eff.packageName,
                        label = label,
                        volumePercent = eff.effectiveVolume,
                        muted = eff.effectiveMuted,
                        isPlaying = eff.isPlaying,
                        highlighted = false,
                        sliderStep = config.sliderStep,
                        onVolumeChange = { controller.setAppVolume(eff.packageName, label, it) },
                        onToggleMute = { controller.toggleAppMute(eff.packageName, label) }
                    )
                }
            }
        }
    }
}
