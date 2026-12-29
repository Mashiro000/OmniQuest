package com.omniquest.app.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Policy
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Shield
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.omniquest.app.OmniQuestViewModel
import com.omniquest.app.nav.QuestNavState
import com.omniquest.app.nav.TopLevelCategory
import com.omniquest.app.ui.cleaner.AppSpecificCleanerView
import com.omniquest.app.ui.cleaner.CleanReportUi
import com.omniquest.app.ui.cleaner.CleanerAiAnalysisView
import com.omniquest.app.ui.cleaner.CleanerAiMode
import com.omniquest.app.ui.cleaner.CleanerExecutingView
import com.omniquest.app.ui.cleaner.CleanerFilterChip
import com.omniquest.app.ui.cleaner.CleanerHistoryHubView
import com.omniquest.app.ui.cleaner.CleanerHomeView
import com.omniquest.app.ui.cleaner.CleanerReportView
import com.omniquest.app.ui.cleaner.CleanerResultsView
import com.omniquest.app.ui.cleaner.CleanerRoute
import com.omniquest.app.ui.cleaner.CleanerRulesCenterView
import com.omniquest.app.ui.cleaner.CleanerScanningView
import com.omniquest.app.ui.cleaner.CleanerSettingsView
import com.omniquest.app.ui.cleaner.CleanerToolsGridView
import com.omniquest.app.ui.cleaner.CleanerUiItem
import com.omniquest.app.ui.cleaner.DuplicateFilesView
import com.omniquest.app.ui.cleaner.GameSpaceAnalysisView
import com.omniquest.app.ui.cleaner.LargeFilesView
import com.omniquest.app.ui.cleaner.MediaAnalysisView
import com.omniquest.app.ui.cleaner.SafetyLevel
import com.omniquest.app.ui.cleaner.SmartSpaceReclaimView
import com.omniquest.app.ui.cleaner.StorageAnalysisView
import com.omniquest.app.ui.cleaner.UnifiedJunkCategory
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * 垃圾清理（OmniCleaner）：
 * 极简首页 → 真实扫描进度 → 按风险分组的扫描结果（可进入左右分栏垃圾清理管理器）→ 统一清理 → 清理完成页。
 */
@Composable
fun OmniCleanerScreen(vm: OmniQuestViewModel) {
    val cleaner = vm.container.cleaner
    val state by cleaner.state.collectAsState()

    val cleanerScanDone = rememberModuleScanCompleted("cleaner_standalone")
    var route by remember {
        mutableStateOf(if (cleanerScanDone && state.hasScannedOnce) CleanerRoute.RESULTS else CleanerRoute.HOME)
    }

    LaunchedEffect(state.needsRescan) {
        if (state.needsRescan && !state.scanning && !state.executing) cleaner.startUnifiedScan(preserveSelection = true)
    }
    androidx.activity.compose.BackHandler(enabled = route != CleanerRoute.HOME && !state.executing) {
        if (state.scanning) cleaner.cancelScan()
        route = CleanerRoute.HOME
    }

    LaunchedEffect(state.lastNotice) { state.lastNotice?.let { vm.showNotice(it) } }
    LaunchedEffect(state.scanning, state.executing) {
        if (!state.scanning && route == CleanerRoute.SCANNING)
            route = if (state.hasScannedOnce) CleanerRoute.RESULTS else CleanerRoute.HOME
        if (!state.executing && route == CleanerRoute.CLEANING)
            route = if (state.lastReport != null) CleanerRoute.CLEAN_REPORT else CleanerRoute.RESULTS
        if (state.scanning && route != CleanerRoute.SCANNING) {
            route = CleanerRoute.SCANNING
        } else if (state.executing && route != CleanerRoute.CLEANING) {
            route = CleanerRoute.CLEANING
        }
    }

    AnimatedContent(
        targetState = route,
        transitionSpec = { fadeIn(tween(180)) togetherWith fadeOut(tween(140)) },
        label = "omni_cleaner_route"
    ) { current ->
        when (current) {
            CleanerRoute.HOME -> {
                val binder by vm.container.shizuku.status.collectAsState()
                CleanerHomeView(
                    status = (when {
                        binder.external && !binder.connected -> "外部 Shizuku 待授权 · 可普通扫描"
                        binder.external -> "外部 Shizuku 已授权"
                        binder.connected -> "内置 Shizuku 已连接 · 扫描时验证"
                        else -> "普通扫描 · 自动检测增强服务"
                    }) +
                        if (state.hasScannedOnce) " · 上次 " + java.text.DateFormat.getTimeInstance().format(java.util.Date(state.scanResult.scannedAtMs)) else "",
                    onTools = { QuestNavState.navigate(TopLevelCategory.Overview, "cleaner_tools") },
                    onStartScan = {
                        route = CleanerRoute.SCANNING
                        cleaner.startUnifiedScan {
                            SpatialScanSession.markCompleted("cleaner_standalone")
                            route = CleanerRoute.RESULTS
                        }
                    },
                )
            }

            CleanerRoute.SCANNING -> {
                CleanerScanningView(
                    stageText = state.scanProgress.stageText,
                    currentTarget = state.scanProgress.currentTarget,
                    scannedFiles = state.scanProgress.scannedFiles,
                    foundBytes = state.scanProgress.foundBytes,
                    onCancel = {
                        cleaner.cancelScan()
                        route = if (state.hasScannedOnce) CleanerRoute.RESULTS else CleanerRoute.HOME
                    },
                    phase = state.scanProgress.phase,
                    phaseDone = state.scanProgress.phaseDone,
                    phaseTotal = state.scanProgress.phaseTotal,
                    dirsVisited = state.scanProgress.dirsVisited,
                    recommendBytes = state.scanProgress.recommendBytes,
                    reviewBytes = state.scanProgress.reviewBytes,
                    protectedCount = state.scanProgress.protectedCount,
                    unreadableCount = state.scanProgress.unreadableCount,
                    overallProgress = state.scanProgress.overallProgress
                )
            }

            CleanerRoute.RESULTS -> Box(LocalScanMotion.current.fillMaxSize()) {
                val context = androidx.compose.ui.platform.LocalContext.current
                var cacheOpen by remember { mutableStateOf(false) }
                CleanerResultsView(
                    onPreview = cleaner::preview,
                    onAppCaches = { cacheOpen = true },
                    onFileAccess = {
                        val settings = android.content.Intent(android.provider.Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                            android.net.Uri.parse("package:${context.packageName}"))
                        runCatching { context.startActivity(settings) }.onFailure {
                            runCatching { context.startActivity(android.content.Intent(android.provider.Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)) }
                                .onFailure { vm.showNotice("设备未提供文件权限页面，请在系统设置中检查") }
                        }
                    },
                    onConnect = {
                        val controller = vm.container.shizuku
                        if (controller.status.value.external) controller.requestExternalAccess().onFailure {
                            vm.showNotice("请在外部 Shizuku 管理器中授权")
                        } else openToolWindow(context, "shizuku")
                    },
                    items = state.scanResult.items,
                    report = state.scanResult,
                    onRetry = { cleaner.startUnifiedScan() },
                    selectedIds = state.selectedIds,
                    useRecycleBinDefault = state.settings.useRecycleBin,
                    onToggleItem = { cleaner.toggleItem(it) },
                    onToggleItems = { ids, check -> cleaner.toggleItems(ids, check) },
                    onSelectRecommended = { cleaner.selectRecommended() },
                    onClearSelection = { cleaner.clearSelection() },
                    onAddIgnore = { item ->
                        cleaner.addIgnoreForItem(item)
                        vm.showNotice("已将「${item.name}」加入忽略名单")
                    },
                    onRescan = { route = CleanerRoute.HOME },
                    onConfirmExecute = { moveToTrash ->
                        cleaner.executeUnifiedClean(moveToTrash) {
                            route = CleanerRoute.CLEAN_REPORT
                        }
                    }
                )
                if (cacheOpen) com.omniquest.app.ui.cleaner.AppCacheDialog(
                    context, vm.container.shizuku, state.scanResult,
                    onRefresh = { cleaner.startUnifiedScan() }, onDismiss = { cacheOpen = false },
                    exclusive = cleaner::runExclusive
                )
            }

            CleanerRoute.CLEANING -> {
                CleanerExecutingView(selectedCount = state.selectedIds.size, onCancel = cleaner::cancelExecution)
            }

            else -> Box(LocalScanMotion.current.fillMaxSize()) {
                val report = state.lastReport ?: CleanReportUi(
                    freedBytes = 0L,
                    deletedCount = 0,
                    processedApps = 0,
                    completedCategories = emptyList(),
                    skippedCount = 0,
                    failedCount = 0,
                    failedSummary = null,
                    remainingFreeBytes = state.storageReport.freeBytes,
                    movedToTrash = false
                )
                CleanerReportView(
                    report = report,
                    onRescan = { cleaner.startUnifiedScan() },
                    onBackHome = { route = CleanerRoute.HOME }
                )
            }
        }
    }
}

/**
 * 清理工具（独立 3 列 CleanMyMac「我的工具」页面，全部接入真实引擎与持久化数据）。
 */
@Composable
fun OmniCleanerToolsScreen(vm: OmniQuestViewModel) {
    val cleaner = vm.container.cleaner
    val state by cleaner.state.collectAsState()
    val shizukuStatus by vm.container.shizuku.status.collectAsState()
    val shizukuConnected = shizukuStatus.connected

    var activeTool by remember { mutableStateOf<CleanerRoute?>(null) }
    var advancedTab by remember { mutableIntStateOf(0) } // 0=自动与策略, 1=在线规则库, 2=AI 智能判断, 3=忽略名单
    var awaitingEntryScan by remember { mutableStateOf(false) }
    var awaitingStorageRefresh by remember { mutableStateOf(false) }
    val toolScope = androidx.compose.runtime.rememberCoroutineScope()

    val storageTools = remember {
        setOf(
            CleanerRoute.DUPLICATE_FILES, CleanerRoute.APP_CLEANER,
            CleanerRoute.GAME_SPACE, CleanerRoute.LARGE_FILES,
            CleanerRoute.MEDIA_ANALYSIS, CleanerRoute.STORAGE_ANALYSIS
        )
    }
    val entryScanTools = remember {
        setOf(
            CleanerRoute.SIDELOAD, CleanerRoute.APP_CLEANER, CleanerRoute.INSTALLER_MANAGER,
            CleanerRoute.RESIDUE_MANAGER, CleanerRoute.GAME_SPACE, CleanerRoute.SMART_RECLAIM,
            CleanerRoute.STORAGE_ANALYSIS, CleanerRoute.DUPLICATE_FILES,
            CleanerRoute.LARGE_FILES, CleanerRoute.MEDIA_ANALYSIS
        )
    }
    val storageTool = activeTool in storageTools
    val scanTool = activeTool in entryScanTools
    val needFiles = awaitingEntryScan || (scanTool && !state.hasScannedOnce) || (activeTool != null && scanTool && state.needsRescan)

    fun openTool(tool: CleanerRoute) {
        activeTool = tool
        if (tool in entryScanTools) {
            awaitingEntryScan = true
            awaitingStorageRefresh = tool in storageTools
            cleaner.startUnifiedScan(preserveSelection = false) {
                awaitingEntryScan = false
                if (tool in storageTools) {
                    cleaner.refreshStorageAnalysis(duplicates = tool == CleanerRoute.DUPLICATE_FILES)
                }
            }
        } else {
            awaitingEntryScan = false
            awaitingStorageRefresh = false
        }
    }

    LaunchedEffect(activeTool, state.scanning) {
        if (awaitingEntryScan && !state.scanning && state.hasScannedOnce && !state.needsRescan) {
            awaitingEntryScan = false
            if (awaitingStorageRefresh && activeTool in storageTools) {
                cleaner.refreshStorageAnalysis(duplicates = activeTool == CleanerRoute.DUPLICATE_FILES)
            }
        }
    }
    LaunchedEffect(activeTool, state.analyzingStorage) {
        if (awaitingStorageRefresh && !awaitingEntryScan && !state.scanning && !state.analyzingStorage) {
            awaitingStorageRefresh = false
        }
    }
    LaunchedEffect(activeTool, state.volumeRevision, state.scanResult.scannedAtMs, shizukuConnected) {
        if (storageTool && !awaitingEntryScan && !state.scanning && !state.needsRescan && !awaitingStorageRefresh && state.hasScannedOnce) {
            cleaner.refreshStorageAnalysis(duplicates = activeTool == CleanerRoute.DUPLICATE_FILES)
        }
    }
    androidx.compose.runtime.DisposableEffect(activeTool) {
        onDispose { cleaner.stopStorageAnalysis() }
    }
    fun goBack() {
        awaitingEntryScan = false
        awaitingStorageRefresh = false
        if (state.scanning) cleaner.cancelScan()
        if (state.analyzingStorage) cleaner.stopStorageAnalysis()
        activeTool = null
    }
    fun cleanSplitBatch(chosen: List<CleanerUiItem>, label: String) {
        val snapshot = state.scanResult
        val (enhanced, normal) = chosen.partition { snapshot.itemMetadata[it.id]?.requiresShizuku == true }
        val useTrash = state.settings.useRecycleBin
        toolScope.launch {
            suspend fun runBatch(batch: List<CleanerUiItem>, trash: Boolean): CleanReportUi {
                val rep = kotlinx.coroutines.suspendCancellableCoroutine<CleanReportUi> { cont ->
                    val ok = cleaner.cleanSpecificItems(batch, trash) { cont.resumeWith(Result.success(it)) }
                    if (!ok) cont.resumeWith(Result.failure(IllegalStateException("清理忙或扫描已失效")))
                }
                cleaner.state.first { !it.executing }
                return rep
            }
            val reports = mutableListOf<CleanReportUi>()
            runCatching {
                if (normal.isNotEmpty()) reports += runBatch(normal, useTrash)
                if (enhanced.isNotEmpty()) reports += runBatch(enhanced, false)
            }.onFailure { e ->
                vm.showNotice(e.message ?: "清理未完成")
                return@launch
            }
            val del = reports.sumOf { it.deletedCount }
            val logical = reports.sumOf { it.logicalDeletedBytes }
            val trashNote = if (reports.any { it.movedToTrash }) "（普通文件已移至回收站）" else ""
            vm.showNotice("${label}已处理 $del 项 · 逻辑清理 ${formatCleanerBytes(logical)}$trashNote")
        }
    }
    androidx.activity.compose.BackHandler(enabled = activeTool != null) { goBack() }
    if (state.executing && activeTool != null) {
        CleanerExecutingView(selectedCount = state.selectedIds.size, onCancel = cleaner::cancelExecution)
        return
    }
    if (activeTool != null && (awaitingEntryScan || (needFiles && state.scanning))) {
        CleanerScanningView(state.scanProgress.stageText, state.scanProgress.currentTarget, state.scanProgress.scannedFiles,
            state.scanProgress.foundBytes, { cleaner.cancelScan(); goBack() },
            phase = state.scanProgress.phase,
            phaseDone = state.scanProgress.phaseDone,
            phaseTotal = state.scanProgress.phaseTotal,
            dirsVisited = state.scanProgress.dirsVisited,
            recommendBytes = state.scanProgress.recommendBytes,
            reviewBytes = state.scanProgress.reviewBytes,
            protectedCount = state.scanProgress.protectedCount,
            unreadableCount = state.scanProgress.unreadableCount,
            overallProgress = state.scanProgress.overallProgress)
        return
    }
    if (storageTool && (state.analyzingStorage || awaitingStorageRefresh)) {
        CleanerScanningView(
            if (activeTool == CleanerRoute.DUPLICATE_FILES) "正在扫描并比对重复文件…" else "正在汇总存储空间分布…",
            "基于已完成的文件快照进行聚合分析，不更改文件",
            state.scanResult.scannedFilesCount,
            state.scanResult.items.sumOf { it.sizeBytes },
            onCancel = { cleaner.stopStorageAnalysis(); goBack() },
            phase = com.omniquest.app.cleaner.CleanerScanPhase.FINISHING,
            overallProgress = 0.96f
        )
        return
    }
    if ((storageTool && state.storageIssue != null) || (needFiles && !state.scanning && state.lastNotice != null)) {
        Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
            Text(state.storageIssue ?: state.lastNotice.orEmpty(), color = Color.White)
            GlassPillButton("重试") {
                activeTool?.let { openTool(it) }
            }
            GlassPillButton("返回") { goBack() }
        }
        return
    }

    AnimatedContent(
        targetState = activeTool,
        transitionSpec = { fadeIn(tween(180)) togetherWith fadeOut(tween(140)) },
        label = "omni_cleaner_tools_route"
    ) { tool ->
        when (tool) {
            null -> CleanerToolsGridView(onOpenTool = ::openTool)

            CleanerRoute.APP_CLEANER -> AppSpecificCleanerView(
                profiles = state.storageReport.appProfiles,
                onCleanAppItems = { chosen -> cleanSplitBatch(chosen, "应用缓存") },
                onRescan = {
                    cleaner.startUnifiedScan()
                    vm.showNotice("正在重新扫描应用缓存与占用…")
                },
                onOpenAi = { pkg ->
                    cleaner.setAiMode(CleanerAiMode.SPECIFIC_APP,pkg)
                    advancedTab = 2
                    activeTool = CleanerRoute.SETTINGS
                },
                onNotice = { vm.showNotice(it) },
                onBack = { activeTool = null }
            )

            CleanerRoute.SIDELOAD,
            CleanerRoute.INSTALLER_MANAGER,
            CleanerRoute.RESIDUE_MANAGER -> {
                val targetCat = if (tool == CleanerRoute.INSTALLER_MANAGER) {
                    UnifiedJunkCategory.INSTALLER_JUNK
                } else {
                    UnifiedJunkCategory.UNINSTALL_RESIDUE
                }
                val filteredItems = remember(state.scanResult.items, tool) {
                    state.scanResult.items.filter { item ->
                        if (tool != CleanerRoute.SIDELOAD) item.category == targetCat
                        else item.path.startsWith("/data/local/tmp/") ||
                            item.path.contains("/Android/obb/") || item.path.contains("/ModData/") ||
                            item.path.substringAfterLast('.').lowercase() in setOf("apks", "xapk", "apkm")
                    }
                }
                var localSelected by remember(tool, state.scanResult.scannedAtMs) { mutableStateOf(emptySet<String>()) }
                CleanerResultsView(
                    resultsTitle = when (tool) {
                        CleanerRoute.SIDELOAD -> "侧载与 Mod 生态清理"
                        CleanerRoute.INSTALLER_MANAGER -> "安装包复核"
                        else -> "卸载残留复核"
                    },
                    onDuplicates = if (tool == CleanerRoute.SIDELOAD) {
                        { activeTool = CleanerRoute.DUPLICATE_FILES }
                    } else null,
                    scopeGaps = state.scanResult.inaccessibleAreas,
                    onPreview = cleaner::preview,
                    items = filteredItems,
                    selectedIds = localSelected,
                    useRecycleBinDefault = state.settings.useRecycleBin,
                    onToggleItem = { id ->
                        if (filteredItems.any { it.id == id && it.safety.canClean }) {
                            localSelected = if (id in localSelected) localSelected - id else localSelected + id
                        }
                    },
                    onToggleItems = { ids, check ->
                        val cleanable = filteredItems.filter { it.safety.canClean }.map { it.id }.toSet()
                        localSelected = if (check) localSelected + ids.filter { it in cleanable } else localSelected - ids.toSet()
                    },
                    onSelectRecommended = { localSelected = filteredItems.filter { it.safety.defaultSelected }.map { it.id }.toSet() },
                    onClearSelection = { localSelected = emptySet() },
                    onAddIgnore = { item ->
                        cleaner.addIgnoreForItem(item)
                        localSelected = localSelected - item.id
                        vm.showNotice("已将「${item.name}」加入忽略名单")
                    },
                    onRescan = { activeTool = null },
                    onConfirmExecute = { trash ->
                        val chosen = filteredItems.filter { it.id in localSelected && it.safety.canClean }
                        cleaner.cleanSpecificItems(chosen,trash) { rep ->
                            vm.showNotice("已处理 ${rep.deletedCount} 项 · 释放 ${formatCleanerBytes(rep.freedBytes)}")
                            localSelected = emptySet()
                        }
                    }
                )
            }

            CleanerRoute.STORAGE_ANALYSIS -> StorageAnalysisView(
                report = state.storageReport,
                cleanableBytes = state.scanResult.items.filter { it.safety == SafetyLevel.SAFE_GREEN }.sumOf { it.sizeBytes },
                analyzing = state.analyzingStorage,
                onRefresh = { cleaner.refreshStorageAnalysis() },
                onOpenUnifiedClean = { QuestNavState.navigate(TopLevelCategory.Overview, "cleaner") },
                onBack = { activeTool = null }
            )

            CleanerRoute.LARGE_FILES -> LargeFilesView(
                largeFiles = state.storageReport.largeFiles,
                onNotice = { vm.showNotice(it) },
                onBack = { activeTool = null }
            )

            CleanerRoute.DUPLICATE_FILES -> DuplicateFilesView(
                groups = state.storageReport.duplicateGroups,
                onDeleteCopies = { copies ->
                    val dupItems = copies.map { copy ->
                        CleanerUiItem(
                            id = copy.id,
                            category = UnifiedJunkCategory.TEMP_FILES,
                            appName = "重复文件",
                            packageName = "storage.duplicates",
                            name = copy.fileName,
                            path = copy.path,
                            sizeBytes = 0L,
                            fileCount = 1,
                            modifiedText = copy.modifiedText,
                            subTypeTag = "SHA-256 重复副本",
                            safety = SafetyLevel.REVIEW_YELLOW,
                            reason = "与同组保留原件内容完全一致（SHA-256 校验通过）",
                            impact = "删除多余副本，原件已保留"
                        )
                    }
                    cleaner.cleanSpecificItems(dupItems) { rep ->
                        vm.showNotice("已清理 ${rep.deletedCount} 个重复副本 · 释放 ${formatCleanerBytes(rep.freedBytes)}")
                    }
                },
                onNotice = { vm.showNotice(it) },
                onBack = { activeTool = null }
            )

            CleanerRoute.GAME_SPACE -> GameSpaceAnalysisView(
                games = state.storageReport.gameSpaces,
                onCleanGameCache = { targetPkg ->
                    val targets = state.scanResult.items.filter {
                        it.safety == SafetyLevel.SAFE_GREEN && it.category == UnifiedJunkCategory.APP_CACHE &&
                            state.storageReport.gameSpaces.any { game -> game.packageName == it.packageName } &&
                            (targetPkg == null || it.packageName == targetPkg)
                    }
                    if (targets.isEmpty()) {
                        vm.showNotice("当前没有可安全清理的游戏缓存")
                    } else {
                        cleanSplitBatch(targets, "游戏安全缓存")
                    }
                },
                onNotice = { vm.showNotice(it) },
                onBack = { activeTool = null }
            )

            CleanerRoute.MEDIA_ANALYSIS -> MediaAnalysisView(
                mediaItems = state.storageReport.questMedia,
                onNotice = { vm.showNotice(it) },
                onBack = { activeTool = null }
            )

            CleanerRoute.SMART_RECLAIM -> SmartSpaceReclaimView(
                currentFreeBytes = state.storageReport.freeBytes,
                items = state.scanResult.items,
                onApplyPlanToResults = { chosenIds ->
                    cleaner.applySmartPlanSelection(chosenIds)
                    vm.showNotice("已载入释放方案，正在前往垃圾清理")
                    QuestNavState.navigate(TopLevelCategory.Overview, "cleaner")
                },
                onOpenLargeFiles = { openTool(CleanerRoute.LARGE_FILES) },
                onBack = { activeTool = null }
            )

            CleanerRoute.RECYCLE_BIN -> CleanerHistoryHubView(
                history = state.history,
                ignoreEntries = state.ignoreEntries,
                trashEntries = state.trashEntries,
                trashRetentionIndex = state.settings.trashRetentionIndex,
                initialTab = 2,
                onChangeTrashRetention = { cleaner.updateSettings(state.settings.copy(trashRetentionIndex = it)) },
                onAddDirectory = cleaner::addIgnoreDirectory,
                onRemoveIgnore = { cleaner.removeIgnore(it) },
                onRestoreTrash = { id -> cleaner.restoreTrash(id) { vm.showNotice(it) } },
                onEmptyTrash = { cleaner.emptyTrash { vm.showNotice(it) } },
                onNotice = { vm.showNotice(it) },
                onBack = { activeTool = null }
            )

            CleanerRoute.HISTORY_HUB -> CleanerHistoryHubView(
                history = state.history,
                ignoreEntries = state.ignoreEntries,
                trashEntries = state.trashEntries,
                trashRetentionIndex = state.settings.trashRetentionIndex,
                initialTab = 0,
                onChangeTrashRetention = { cleaner.updateSettings(state.settings.copy(trashRetentionIndex = it)) },
                onAddDirectory = cleaner::addIgnoreDirectory,
                onRemoveIgnore = { cleaner.removeIgnore(it) },
                onRestoreTrash = { id -> cleaner.restoreTrash(id) { vm.showNotice(it) } },
                onEmptyTrash = { cleaner.emptyTrash { vm.showNotice(it) } },
                onNotice = { vm.showNotice(it) },
                onBack = { activeTool = null }
            )

            else -> {
                // 统一使用 CleanMyMac 无边框左右分栏 Master-Detail 展示「清理高级设置」（< 返回与标题同排置顶）
                val navItems = remember(state.rulePacks, state.ignoreEntries) {
                    listOf(
                        MasterDetailNavItem("auto", "自动与保留策略", Icons.Rounded.Settings),
                        MasterDetailNavItem("rules", "在线规则库", Icons.Rounded.Policy, "${state.rulePacks.size} 包"),
                        MasterDetailNavItem("ai", "AI 智能判断", Icons.Rounded.AutoAwesome),
                        MasterDetailNavItem("ignore", "忽略名单", Icons.Rounded.Shield, "${state.ignoreEntries.size} 项")
                    )
                }
                val selectedNavId = when (advancedTab) {
                    1 -> "rules"
                    2 -> "ai"
                    3 -> "ignore"
                    else -> "auto"
                }
                SpatialMasterDetailShell(
                    sectionTitle = "清理高级设置",
                    onBack = { activeTool = null },
                    navItems = navItems,
                    selectedId = selectedNavId,
                    onSelectNav = { id ->
                        advancedTab = when (id) {
                            "rules" -> 1
                            "ai" -> 2
                            "ignore" -> 3
                            else -> 0
                        }
                    }
                ) {
                    when (advancedTab) {
                        0 -> CleanerSettingsView(
                            settings = state.settings,
                            shizukuConnected = shizukuConnected,
                            embedded = true,
                            onUpdateSettings = { cleaner.updateSettings(it) },
                            onBack = { activeTool = null }
                        )
                        1 -> CleanerRulesCenterView(
                            packs = state.rulePacks,
                            manifestVersion = state.ruleManifestVersion,
                            initialRepoUrl = state.ruleRepoUrl,
                            embedded = true,
                            onRepoUrlChange = { cleaner.updateRepoUrl(it) },
                            autoCheckUpdates = state.settings.autoUpdateRulesEnabled,
                            onAutoCheck = { cleaner.updateSettings(state.settings.copy(autoUpdateRulesEnabled=it)) },
                            onCheckUpdates = { cleaner.checkRuleUpdates { vm.showNotice(it) } },
                            onTogglePack = { cleaner.toggleRulePack(it) },
                            onUpdatePack = { packId -> cleaner.updateRulePack(packId) { vm.showNotice(it) } },
                            onUpdateAll = { cleaner.updateRulePack(null) { vm.showNotice(it) } },
                            onDeletePack = { packId -> cleaner.deleteDownloadedRulePack(packId) { vm.showNotice(it) } },
                            onRestoreDefaults = { cleaner.restoreDefaultRules { vm.showNotice(it) } },
                            onRollback = { cleaner.rollbackRules { vm.showNotice(it) } },
                            onToggleRule = { _, ruleId -> cleaner.toggleSingleRule(ruleId) },
                            onNotice = { vm.showNotice(it) },
                            onBack = { activeTool = null }
                        )
                        2 -> CleanerAiAnalysisView(
                            selectedMode = state.aiMode,
                            target = state.aiTarget,
                            scopeItems = state.scanResult.items,
                            onTarget = { cleaner.setAiMode(state.aiMode,it) },
                            onSelectMode = { cleaner.setAiMode(it) },
                            entries = state.aiEntries,
                            analyzing = state.analyzingAi,
                            statusMessage = state.aiStatusMessage,
                            embedded = true,
                            previewPayloadProvider = { allowPkg, max -> cleaner.buildAiPreviewJson(allowPkg, max) },
                            onRunAnalysis = { allowPkg, useCache, max ->
                                cleaner.runAiAnalysis(allowPkg, useCache, max) { vm.showNotice(it) }
                            },
                            onToggleAdopt = { cleaner.toggleAdoptAiEntry(it) },
                            onNotice = { vm.showNotice(it) },
                            onBack = { activeTool = null }
                        )
                        else -> CleanerHistoryHubView(
                            history = state.history,
                            ignoreEntries = state.ignoreEntries,
                            trashEntries = state.trashEntries,
                            trashRetentionIndex = state.settings.trashRetentionIndex,
                            initialTab = 1,
                            embedded = true,
                            onChangeTrashRetention = { cleaner.updateSettings(state.settings.copy(trashRetentionIndex = it)) },
                            onAddDirectory = cleaner::addIgnoreDirectory,
                onRemoveIgnore = {
                                cleaner.removeIgnore(it)
                                vm.showNotice("已取消该项目的忽略保护")
                            },
                            onRestoreTrash = { id -> cleaner.restoreTrash(id) { vm.showNotice(it) } },
                            onEmptyTrash = { cleaner.emptyTrash { vm.showNotice(it) } },
                            onNotice = { vm.showNotice(it) },
                            onBack = { activeTool = null }
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun GlassPillButton(
    text: String,
    icon: ImageVector? = null,
    primary: Boolean = false,
    compact: Boolean = false,
    enabled: Boolean = true,
    onClick: () -> Unit
) {
    val bg = when {
        !enabled -> Color.White.copy(alpha = 0.08f)
        primary -> Color.White.copy(alpha = 0.92f)
        else -> Color.White.copy(alpha = 0.14f)
    }
    val fg = when {
        !enabled -> Color.White.copy(alpha = 0.42f)
        primary -> Color(0xFF0E1B33)
        else -> Color.White
    }
    Row(
        modifier = Modifier
            .clip(CircleShape)
            .background(bg)
            .border(1.dp, Color.White.copy(alpha = if (primary) 0.9f else 0.22f), CircleShape)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(
                horizontal = if (compact) 14.dp else 18.dp,
                vertical = if (compact) 7.dp else 10.dp
            ),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        if (icon != null) {
            Icon(icon, contentDescription = null, tint = fg, modifier = Modifier.size(16.dp))
        }
        Text(text, color = fg, fontSize = if (compact) 12.sp else 13.sp, fontWeight = FontWeight.SemiBold)
    }
}

internal fun formatCleanerBytes(bytes: Long): String = when {
    bytes >= 1024L * 1024L * 1024L -> "%.2f GB".format(bytes / (1024.0 * 1024.0 * 1024.0))
    bytes >= 1024L * 1024L -> "%.1f MB".format(bytes / (1024.0 * 1024.0))
    bytes >= 1024L -> "%.0f KB".format(bytes / 1024.0)
    else -> "$bytes B"
}
