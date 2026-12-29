package com.omniquest.app.ui

import androidx.compose.foundation.background
import androidx.compose.ui.platform.LocalContext
import com.omniquest.app.ui.OptimizationModule.*
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.CleaningServices
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.PowerSettingsNew
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.SportsEsports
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.omniquest.app.OmniQuestViewModel
import com.omniquest.app.overview.*
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.ui.text.style.TextOverflow
import com.omniquest.app.nav.QuestNavState
import com.omniquest.app.nav.TopLevelCategory
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.Job
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

private object SmartOverviewSessionCache {
    var report: OverviewScanReport? = null
    var hasCurrentScan: Boolean = false
    var scanIssues: List<String> = emptyList()
    var lastOptimizeMessage: String? = null
    var performanceResult: String? = null
    var backgroundResult: String? = null
    var cleanedModules: Set<OptimizationModule> = emptySet()
}

private fun stepLabelToModule(label: String): OptimizationModule? = when (label) {
    "安全文件", "垃圾清理" -> FILES
    "内部缓存", "应用缓存" -> APPS
    "纳管与休眠", "后台", "后台内存" -> GUARD
    "禁止自启", "开机自启" -> STARTUP
    "游戏配置", "推荐调校", "失效游戏配置", "推荐游戏调校" -> GAME
    else -> null
}

/**
 * 智能优化的扫描与结果共用模块布局。
 */
@Composable
fun SmartOverviewScreen(vm: OmniQuestViewModel) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    var single by remember { mutableStateOf<OptimizationModule?>(null) }
    var cacheOpen by remember { mutableStateOf(false) }
    var detail by remember { mutableStateOf<ModuleResult?>(null) }
    var showPlan by remember { mutableStateOf(false) }
    var detailSelection by remember { mutableStateOf<SmartCarePlan?>(null) }
    var report by remember { mutableStateOf<OverviewScanReport?>(SmartOverviewSessionCache.report) }
    var outcome by remember { mutableStateOf<SmartCareOutcomeState?>(null) }
    var permissions by remember { mutableStateOf(false) }
    var progress by remember { mutableStateOf<String?>(null) }
    var plannedSteps by remember { mutableStateOf<List<String>>(emptyList()) }
    var cleaningModule by remember { mutableStateOf<OptimizationModule?>(null) }
    var cleanedModules by remember { mutableStateOf<Set<OptimizationModule>>(SmartOverviewSessionCache.cleanedModules) }
    RegisterSpatialSubPageActive(detail != null || showPlan)

    val t by vm.telemetry.collectAsState()
    val guardMem by vm.container.omniGuard.memory.collectAsState()
    val guardApps by vm.container.omniGuard.apps.collectAsState()
    val guardConfig by vm.container.omniGuard.config.collectAsState()
    val guardBusy by vm.container.omniGuard.isBusy.collectAsState()
    val qgoConfig by vm.container.qgo.config.collectAsState()

    var optimizing by remember { mutableStateOf(false) }
    var lastOptimizeMessage by remember { mutableStateOf<String?>(SmartOverviewSessionCache.lastOptimizeMessage) }
    var scanning by remember { mutableStateOf(false) }
    var hasCurrentScan by remember { mutableStateOf(SmartOverviewSessionCache.hasCurrentScan) }
    var scanIssues by remember { mutableStateOf<List<String>>(SmartOverviewSessionCache.scanIssues) }
    var performanceResult by remember { mutableStateOf<String?>(SmartOverviewSessionCache.performanceResult) }
    var backgroundResult by remember { mutableStateOf<String?>(SmartOverviewSessionCache.backgroundResult) }
    var liveScanState by remember { mutableStateOf(OptimizationLiveScanState()) }
    var scanJob by remember { mutableStateOf<Job?>(null) }
    val guardIssue by vm.container.omniGuard.refreshIssue.collectAsState()

    androidx.compose.runtime.LaunchedEffect(report, hasCurrentScan, scanIssues, lastOptimizeMessage, performanceResult, backgroundResult, cleanedModules) {
        SmartOverviewSessionCache.report = report
        SmartOverviewSessionCache.hasCurrentScan = hasCurrentScan
        SmartOverviewSessionCache.scanIssues = scanIssues
        SmartOverviewSessionCache.lastOptimizeMessage = lastOptimizeMessage
        SmartOverviewSessionCache.performanceResult = performanceResult
        SmartOverviewSessionCache.backgroundResult = backgroundResult
        SmartOverviewSessionCache.cleanedModules = cleanedModules
    }

    val preferences = remember { context.getSharedPreferences("smartCare", 0) }
    val due = System.currentTimeMillis() - preferences.getLong("last", 0) >= 7 * 86400000L

    fun startOverviewScan() {
        if (scanning || optimizing || scanJob?.isActive == true) return
        detail = null
        hasCurrentScan = false
        scanIssues = emptyList()
        lastOptimizeMessage = null
        cleanedModules = emptySet()
        cleaningModule = null
        SpatialScanSession.reset("overview")
        scanJob = scope.launch {
            performanceResult = null
            backgroundResult = null
            liveScanState = OptimizationLiveScanState(activeModule = FILES)
            scanning = true
            try {
                val result = OverviewScanOrchestrator(context, vm.container).scan(
                    files = { vm.container.cleaner.scanForOverview() },
                    telemetry = {
                        try {
                            // 体检必须绕过 750ms 展示缓存；温度不可用时不把电池温度当作 SoC 温度。
                            val snapshot = vm.container.refreshTelemetryOnce(forceFresh = true)
                            buildList {
                                if (snapshot.storageTotalBytes <= 0L) add("存储容量未知")
                                if (!snapshot.socTempAvailable || !(snapshot.socTempC > 0f)) add("SoC 温度不可用")
                            }
                            .also { issues -> performanceResult = if (issues.isEmpty()) "设备状态已读取" else "部分数据受限" }
                        } finally {
                            if (performanceResult == null) performanceResult = "状态不可用"
                        }
                    },
                    background = {
                        try {
                            val guard = vm.container.omniGuard
                            guard.refreshAndAwait()
                            buildList {
                                val memory = guard.memory.value
                                if (memory.totalKb <= 0L || memory.availableKb <= 0L) add("内存读数不可用")
                                val dynamic = guard.dynamicSnapshot.value
                                if (!dynamic.probeSucceeded) {
                                    add("后台状态受限：${dynamic.probeError ?: "无法确认保护状态"}")
                                }
                                guard.refreshIssue.value?.let { add("后台状态不完整：$it") }
                            }
                            .also { issues ->
                                val count = guard.apps.value.count { it.isRunning && !it.isProtected && !it.isSystemApp }
                                backgroundResult = if (issues.isEmpty()) "$count 个后台任务" else "部分数据受限"
                            }
                        } finally {
                            if (backgroundResult == null) backgroundResult = "状态不可用"
                        }
                    },
                    onStage = { stage ->
                        liveScanState = liveScanState.copy(stageDetail = stage)
                    },
                    onModuleStarted = { module ->
                        liveScanState = liveScanState.copy(activeModule = module)
                    },
                    onModuleCompleted = { module, summaryText ->
                        liveScanState = liveScanState.copy(
                            activeModule = if (liveScanState.activeModule == module) null else liveScanState.activeModule,
                            completedResults = liveScanState.completedResults + (module to summaryText)
                        )
                    }
                )
                report = result
                preferences.edit().putLong("last", System.currentTimeMillis()).apply()
                scanIssues = result.unavailable
                val summary = if (!result.filesAvailable) "文件扫描未完成" else "检查 ${result.files.scannedFilesCount} 个文件 · 近期保留 ${result.files.coverage.recentFiles} 个缓存"
                lastOptimizeMessage = if (result.unavailable.isEmpty()) summary
                    else "$summary · 未验证：${result.unavailable.joinToString("；")}"
                hasCurrentScan = true
                SpatialScanSession.markCompleted("overview")
            } catch (e: CancellationException) {
                SpatialScanSession.reset("overview")
                hasCurrentScan = false
                scanIssues = emptyList()
                lastOptimizeMessage = "体检已取消，未生成新结果"
                throw e
            } catch (e: Exception) {
                SpatialScanSession.reset("overview")
                hasCurrentScan = false
                scanIssues = emptyList()
                lastOptimizeMessage = "体检未完成：${e.message ?: "请检查权限后重试"}"
                vm.showNotice(e.message ?: "体检失败")
            } finally {
                scanning = false
            }
        }
    }

    val phase = when {
        scanning -> SpatialScanPhase.SCANNING
        hasCurrentScan -> SpatialScanPhase.RESULTS
        else -> SpatialScanPhase.IDLE
    }

    val refreshHz = t.currentRefreshRateHz.takeIf { it.isFinite() && it > 0 }?.let { "${it.roundToInt()} Hz" } ?: "刷新率未知"
    val temperature = t.socTempC.takeIf { t.socTempAvailable && it.isFinite() && it > 0f }?.let { "${it.roundToInt()}°C" } ?: "温度未知"
    val readiness = when {
        t.thermalStatusCode >= 3 || (t.socTempAvailable && t.socTempC >= 70f) -> "温度偏高，建议稍后游戏"
        guardMem.lowMemory -> "内存紧张"
        guardMem.totalKb <= 0 || !t.socTempAvailable || !(t.socTempC > 0f) -> "备战数据受限"
        else -> "$temperature · 可用 ${guardMem.availableMb} MB"
    }

    val gatewayState by vm.container.commandGateway.connectionState.collectAsState()
    val cleanerState by vm.container.cleaner.state.collectAsState()
    val inventory = report?.files ?: cleanerState.scanResult
    val validFiles = report?.filesAvailable == true && inventory === cleanerState.scanResult && !cleanerState.needsRescan
    // Collecting the gateway state triggers recomposition; availability still comes from the executor itself.
    val guardAvailable = gatewayState.let { vm.container.omniGuard.isPrivilegedConnected }
    val guardReady = guardAvailable && guardIssue == null && backgroundResult?.endsWith("个后台任务") == true
    val suggestions = remember(guardApps, guardReady) {
        GuardRecommendations.from(guardApps, context.packageName, guardReady)
    }
    val safeCachePackages = suggestions.safePackages
    val startupAudit = report?.startup?.takeIf { it.available && guardReady }

    // 六选项默认安全勾选集合：不点开详情时按推荐项自动选中；点开详情修改勾选后实时保持同步
    var selectedGuardPkgs by remember { mutableStateOf<Set<String>>(emptySet()) }
    var selectedEnrollPkgs by remember { mutableStateOf<Set<String>>(emptySet()) }
    var selectedStartupPkgs by remember { mutableStateOf<Set<String>>(emptySet()) }
    var selectedDeadProfiles by remember { mutableStateOf<Set<String>>(emptySet()) }
    var selectedCachePkgs by remember { mutableStateOf<Set<String>>(emptySet()) }

    LaunchedEffect(report, guardReady, suggestions) {
        val curReport = report ?: return@LaunchedEffect
        selectedGuardPkgs = if (guardReady) suggestions.managed.map { it.packageName }.toSet() else emptySet()
        selectedEnrollPkgs = if (guardReady) suggestions.unmanaged.map { it.packageName }.toSet() else emptySet()
        selectedStartupPkgs = if (guardReady && curReport.startup?.available == true) {
            curReport.startup.recommended.map { it.packageName }.toSet()
        } else emptySet()
        selectedDeadProfiles = curReport.vr?.deadProfiles.orEmpty()
        selectedCachePkgs = curReport.apps?.cacheCandidates.orEmpty()
            .filter { it.pkg in safeCachePackages }
            .map { it.pkg }
            .toSet()
    }

    fun openModule(module: OptimizationModule) {
        QuestNavState.navigate(TopLevelCategory.Overview, module.route)
    }

    fun finishAction(result: SmartCareOutcomeState) {
        progress = null
        plannedSteps = emptyList()
        cleaningModule = null
        optimizing = false
        detail = null
        outcome = null
        val summaryText = result.fallbackMessage.ifBlank {
            result.rows.joinToString("；") { "${it.category} · ${it.detail}" }
        }.ifBlank { "已完成清理优化" }
        lastOptimizeMessage = summaryText
        vm.showNotice(summaryText)
        // 就地同步最新快照与后台状态，不再强制触发 0%→100% 二次全盘重扫
        val latestFiles = vm.container.cleaner.state.value.scanResult
        report = report?.copy(
            files = latestFiles,
            apps = AppHealthScanner.report(latestFiles, report?.apps?.unusedPackages)
        )
        scope.launch {
            runCatching { vm.container.omniGuard.refreshAndAwait() }
            val updatedStartup = runCatching { StartupAuditScanner(context, vm.container).scan(refreshGuard = false) }.getOrNull()
            val updatedVr = runCatching {
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    VrPerformanceAuditor.scan(context, vm.container.qgo.config.value.gameProfiles.keys)
                }
            }.getOrNull()
            report = report?.let { cur ->
                cur.copy(
                    startup = updatedStartup ?: cur.startup,
                    vr = updatedVr ?: cur.vr
                )
            }
        }
    }

    fun runAction(steps: List<String> = emptyList(), action: suspend () -> SmartCareOutcomeState) {
        if (optimizing || scanning) return
        optimizing = true
        plannedSteps = steps
        cleaningModule = steps.firstOrNull()?.let(::stepLabelToModule)
        progress = steps.firstOrNull()?.let { "正在处理$it…" } ?: "正在自动清理优化…"
        scope.launch {
            try {
                finishAction(action())
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                finishAction(SmartCareOutcomeState.fromResults(emptyList(), "操作未完成 · ${e.message ?: "请重新检查"}"))
            } finally {
                optimizing = false
                progress = null
                plannedSteps = emptyList()
                cleaningModule = null
            }
        }
    }

    fun buildActivePlan(module: OptimizationModule? = null, explicitPlan: SmartCarePlan? = null): SmartCarePlan {
        if (explicitPlan != null) return explicitPlan
        val activeFileIds = if (validFiles && (module == null || module == FILES)) {
            val userSelected = inventory.items.filter {
                it.id in cleanerState.selectedIds && it.safety.canClean && !it.isSystemTrimAction &&
                    (inventory.shizukuConnected || inventory.itemMetadata[it.id]?.requiresShizuku != true)
            }.map { it.id }.toSet()
            if (userSelected.isNotEmpty()) userSelected
            else SmartCareExecutor.recommended(inventory).map { it.id }.toSet()
        } else emptySet()

        val activeCaches = if (validFiles && (module == null || module == APPS)) {
            selectedCachePkgs.intersect(safeCachePackages)
        } else emptySet()

        val activeGuards = if (guardReady && (module == null || module == GUARD)) selectedGuardPkgs else emptySet()
        val activeEnroll = if (guardReady && (module == null || module == GUARD)) selectedEnrollPkgs else emptySet()
        val activeStartup = if (guardReady && (module == null || module == STARTUP)) selectedStartupPkgs else emptySet()
        val activeDead = if (module == null || module == GAME) selectedDeadProfiles else emptySet()
        val activeTune = if (module == GAME) report?.vr?.recommendedGames.orEmpty() else emptySet()

        return SmartCarePlan(
            fileIds = activeFileIds,
            guardPackages = activeGuards,
            startupPackages = activeStartup,
            enrollPackages = activeEnroll,
            tunePackages = activeTune,
            deadProfiles = activeDead,
            cachePackages = activeCaches
        )
    }

    fun triggerOneTapOptimize(module: OptimizationModule? = null, selected: SmartCarePlan? = null) {
        single = module
        if (optimizing || guardBusy || scanning) return
        if (!hasCurrentScan || ((module == null || module == FILES) && !validFiles && report?.filesAvailable != true)) {
            startOverviewScan()
            return
        }
        val plan = buildActivePlan(module, selected)
        val expectedSteps = buildList {
            if (plan.fileIds.isNotEmpty()) add("垃圾清理")
            if (plan.cachePackages.isNotEmpty()) add("应用缓存")
            if (plan.enrollPackages.isNotEmpty()) add("纳管与休眠")
            if (plan.guardPackages.isNotEmpty()) add("后台内存")
            if (plan.startupPackages.isNotEmpty()) add("开机自启")
            if (plan.deadProfiles.isNotEmpty()) add("失效游戏配置")
            if (plan.tunePackages.isNotEmpty()) add("推荐游戏调校")
        }
        if (expectedSteps.isEmpty()) {
            vm.showNotice("当前没有待执行的清理或优化项，设备状态良好")
            return
        }
        showPlan = false
        val remainingByModule = mutableMapOf<OptimizationModule, Int>()
        expectedSteps.mapNotNull(::stepLabelToModule).forEach { mod ->
            remainingByModule[mod] = (remainingByModule[mod] ?: 0) + 1
        }
        runAction(steps = expectedSteps) {
            val execReport = SmartCareExecutor(context, vm.container).execute(
                plan = plan,
                onProgress = { progress = it },
                onStepStarted = { label ->
                    stepLabelToModule(label)?.let { cleaningModule = it }
                },
                onStepCompleted = { label ->
                    stepLabelToModule(label)?.let { mod ->
                        val left = (remainingByModule[mod] ?: 1) - 1
                        remainingByModule[mod] = left
                        if (left <= 0) {
                            cleanedModules = cleanedModules + mod
                            if (cleaningModule == mod) cleaningModule = null
                        }
                    }
                }
            )
            SmartCareOutcomeState.fromResults(execReport.results, execReport.summary)
        }
    }

    fun stopOverviewScan() {
        if (!scanning) return
        scanJob?.cancel()
        vm.container.cleaner.cancelScan()
        scanning = false
        hasCurrentScan = false
        scanIssues = emptyList()
        SpatialScanSession.reset("overview")
        lastOptimizeMessage = "体检已取消，未生成新结果"
    }

    val activeDetail = detail
    when {
        showPlan -> {
            val files = inventory
            val manual = single == FILES && activeDetail != null
            val targets = remember(single, files, manual, validFiles) {
                when {
                    !validFiles -> emptyList()
                    manual -> files.items.filter { it.id in cleanerState.selectedIds && it.safety.canClean }
                    single == null || single == FILES -> SmartCareExecutor.recommended(files)
                    else -> emptyList()
                }
            }
            val includeGuard = single == null || single == GUARD
            val subset = detailSelection
            val guards = remember(includeGuard, subset) {
                suggestions.managed.filter { includeGuard && (subset == null || it.packageName in subset.guardPackages) }
                    .associate { it.packageName to it.label }
            }
            val unmanaged = remember(includeGuard, subset) {
                suggestions.unmanaged.filter { includeGuard && (subset == null || it.packageName in subset.enrollPackages) }
            }
            val startups = remember(includeGuard, subset) {
                startupAudit?.recommended.orEmpty().filter { includeGuard && (subset == null || it.packageName in subset.startupPackages) }
            }
            var enroll by remember { mutableStateOf(unmanaged.map { it.packageName }.toSet()) }
            var disable by remember { mutableStateOf(startups.map { it.packageName }.toSet()) }
            val tuneCandidates = report?.vr?.recommendedGames.orEmpty().filter { single == GAME }.toSet()
            var tune by remember { mutableStateOf(tuneCandidates.isNotEmpty()) }
            val dead = report?.vr?.deadProfiles.orEmpty().filter { single == null || single == GAME }
            val caches = report?.apps?.cacheCandidates.orEmpty().filter { single == null && validFiles && it.pkg in safeCachePackages }
            var clean by remember { mutableStateOf(targets.isNotEmpty()) }
            var selectedGuards by remember(guards) { mutableStateOf(guards.keys.toSet()) }
            var review by remember { mutableStateOf(false) }
            var maintain by remember { mutableStateOf(dead.isNotEmpty()) }
            var clearCache by remember { mutableStateOf(caches.isNotEmpty()) }
            val ready = (clean && targets.isNotEmpty()) || (tune && tuneCandidates.isNotEmpty()) ||
                (guardReady && (selectedGuards.isNotEmpty() || enroll.isNotEmpty() || disable.isNotEmpty())) ||
                (maintain && dead.isNotEmpty()) || (clearCache && caches.isNotEmpty())

            val selectedCategoryCount = listOf(
                clean && targets.isNotEmpty(),
                guardReady && (selectedGuards.isNotEmpty() || enroll.isNotEmpty() || disable.isNotEmpty()),
                clearCache && caches.isNotEmpty(),
                (tune && tuneCandidates.isNotEmpty()) || (maintain && dead.isNotEmpty())
            ).count { it }
            val totalCleanBytes = if (clean) targets.sumOf { it.sizeBytes } else 0L
            val planSubtitle = when {
                manual -> "请复核已选中的 ${targets.size} 项文件，确认后按清理策略执行。"
                selectedCategoryCount > 0 -> buildString {
                    append("已选 $selectedCategoryCount 类优化任务")
                    if (totalCleanBytes > 0L) append(" · 预计清理 ${formatCleanerBytes(totalCleanBytes)}")
                }
                else -> "勾选下方模块即可一键执行智能优化。"
            }
            val footerSummary = when {
                !ready -> "当前未选中可执行项目"
                manual -> "将处理 ${targets.size} 项文件 · ${formatCleanerBytes(targets.sumOf { it.sizeBytes })}"
                else -> buildString {
                    append("即将执行 $selectedCategoryCount 类优化")
                    if (totalCleanBytes > 0L) append(" · 清理 ${formatCleanerBytes(totalCleanBytes)}")
                }
            }

            SmartCarePlanStage(
                title = if (manual) "复核所选文件" else "确认智能优化方案",
                subtitle = planSubtitle,
                summaryFooter = footerSummary,
                primaryLabel = if (manual) "确认清理" else "立即优化",
                primaryEnabled = ready && !cleanerState.executing,
                onDismiss = { showPlan = false },
                headerTrailing = {
                    if (!manual) {
                        CleanActionBtn(if (review) "收起待复核说明" else "需手动复核项") { review = !review }
                    }
                },
                onConfirm = {
                    showPlan = false
                    val ids = targets.map { it.id }.toSet()
                    if (manual) {
                        runAction(steps = listOf("安全文件")) {
                            cleaningModule = FILES
                            val (enhancedTargets, normalTargets) = targets.partition { files.itemMetadata[it.id]?.requiresShizuku == true }
                            val trash = cleanerState.settings.useRecycleBin
                            suspend fun runBatch(batch: List<com.omniquest.app.ui.cleaner.CleanerUiItem>, useTrash: Boolean): com.omniquest.app.ui.cleaner.CleanReportUi {
                                val rep = kotlinx.coroutines.suspendCancellableCoroutine<com.omniquest.app.ui.cleaner.CleanReportUi> { cont ->
                                    val started = vm.container.cleaner.cleanSpecificItems(batch, useTrash) { cont.resumeWith(Result.success(it)) }
                                    if (started) cont.invokeOnCancellation { vm.container.cleaner.cancelExecution() }
                                    else cont.resumeWith(Result.failure(IllegalStateException("清理忙或扫描失效，请稍后重试")))
                                }
                                vm.container.cleaner.state.first { !it.executing }
                                return rep
                            }
                            val reports = buildList {
                                if (normalTargets.isNotEmpty()) add(runBatch(normalTargets, trash))
                                if (enhancedTargets.isNotEmpty()) add(runBatch(enhancedTargets, false))
                            }
                            val del = reports.sumOf { it.deletedCount }
                            val skip = reports.sumOf { it.skippedCount }
                            val fail = reports.sumOf { it.failedCount }
                            val logical = reports.sumOf { it.logicalDeletedBytes }
                            val trashNote = if (reports.any { it.movedToTrash }) "（普通文件已移至回收站）" else ""
                            val msg = "安全文件 · 处理 $del 项 · 跳过 $skip · 失败 $fail · 逻辑清理 ${formatCleanerBytes(logical)}$trashNote"
                            cleanedModules = cleanedModules + FILES
                            SmartCareOutcomeState.fromResults(listOf(msg), msg)
                        }
                    } else {
                        val plan = SmartCarePlan(
                            fileIds = if (clean) ids else emptySet(),
                            guardPackages = if (guardReady) selectedGuards else emptySet(),
                            startupPackages = if (guardReady) disable else emptySet(),
                            enrollPackages = if (guardReady) enroll else emptySet(),
                            tunePackages = if (tune) tuneCandidates else emptySet(),
                            deadProfiles = if (maintain) dead.toSet() else emptySet(),
                            cachePackages = if (clearCache) caches.map { it.pkg }.toSet() else emptySet()
                        )
                        val expectedSteps = buildList {
                            if (plan.fileIds.isNotEmpty()) add("安全文件")
                            if (plan.startupPackages.isNotEmpty()) add("禁止自启")
                            if (plan.enrollPackages.isNotEmpty()) add("纳管与休眠")
                            if (plan.guardPackages.isNotEmpty()) add("后台")
                            if (plan.cachePackages.isNotEmpty()) add("内部缓存")
                            if (plan.deadProfiles.isNotEmpty()) add("游戏配置")
                            if (plan.tunePackages.isNotEmpty()) add("推荐调校")
                        }
                        val remainingByModule = mutableMapOf<OptimizationModule, Int>()
                        expectedSteps.mapNotNull(::stepLabelToModule).forEach { mod ->
                            remainingByModule[mod] = (remainingByModule[mod] ?: 0) + 1
                        }
                        runAction(steps = expectedSteps) {
                            val execReport = SmartCareExecutor(context, vm.container).execute(
                                plan = plan,
                                onProgress = { progress = it },
                                onStepStarted = { label -> stepLabelToModule(label)?.let { cleaningModule = it } },
                                onStepCompleted = { label ->
                                    stepLabelToModule(label)?.let { mod ->
                                        val left = (remainingByModule[mod] ?: 1) - 1
                                        remainingByModule[mod] = left
                                        if (left <= 0) {
                                            cleanedModules = cleanedModules + mod
                                            if (cleaningModule == mod) cleaningModule = null
                                        }
                                    }
                                }
                            )
                            SmartCareOutcomeState.fromResults(execReport.results, execReport.summary)
                        }
                    }
                }
            ) {
                if (targets.isNotEmpty()) {
                    val enhancedCount = targets.count { files.itemMetadata[it.id]?.requiresShizuku == true }
                    SmartCareSectionCard(
                        title = "安全文件清理",
                        subtitle = if (manual) "已选中的待清理文件列表" else "安全可清理的缓存、日志与临时残留",
                        badge = "${targets.size} 项 · ${formatCleanerBytes(targets.sumOf { it.sizeBytes })}",
                        icon = Icons.Rounded.CleaningServices,
                        palette = OrganicMeshPalettes.Cleaner,
                        checked = clean,
                        onCheckedChange = { clean = it }
                    ) {
                        if (enhancedCount > 0) {
                            SmartCareNoticeStrip("含 $enhancedCount 项应用缓存/增强文件（不支持回收站，确认后将永久删除）")
                        }
                        if (manual) {
                            SmartCareNoticeStrip(
                                if (cleanerState.settings.useRecycleBin) "普通文件按回收站设置处理，增强文件永久删除"
                                else "当前未启用回收站，确认后将永久删除且无法撤销"
                            )
                            LazyColumn(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(max = 210.dp)
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(Color.White.copy(alpha = 0.045f))
                                    .border(1.dp, Color.White.copy(alpha = 0.08f), RoundedCornerShape(12.dp))
                                    .padding(10.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                items(targets.size) { index ->
                                    val item = targets[index]
                                    Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
                                        Text(
                                            text = item.path,
                                            color = Color.White.copy(alpha = 0.90f),
                                            fontSize = 12.5.sp,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = "${formatCleanerBytes(item.sizeBytes)} · ${item.impact}",
                                            color = Color.White.copy(alpha = 0.58f),
                                            fontSize = 11.5.sp,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    if (index < targets.lastIndex) {
                                        Spacer(Modifier.height(4.dp))
                                        Box(Modifier.fillMaxWidth().height(1.dp).background(Color.White.copy(alpha = 0.06f)))
                                    }
                                }
                            }
                        }
                    }
                }

                if (includeGuard && (!guardReady || startups.isNotEmpty() || unmanaged.isNotEmpty() || guards.isNotEmpty() || single == GUARD)) {
                    val guardSelectedCount = (if (guardReady) disable.size + enroll.size + selectedGuards.size else 0)
                    SmartCareSectionCard(
                        title = "后台守护与自启管控",
                        subtitle = if (single == GUARD) "当前备战状态：$readiness" else "释放后台常驻内存并拦截非必要自启动",
                        badge = if (guardReady) "$guardSelectedCount 项已选" else "权限受限",
                        icon = Icons.Rounded.Shield,
                        palette = OrganicMeshPalettes.BackgroundGuard
                    ) {
                        if (!guardReady) {
                            SmartCareNoticeStrip("后台保护状态未核实，当前为只读模式。")
                            CleanActionBtn("检查权限", primary = true) { showPlan = false; permissions = true }
                        } else {
                            if (guardConfig.dryRunOnly) {
                                SmartCareNoticeStrip("守护处于预览模式，纳管与休眠仅模拟；自启变更会实际执行。")
                            }
                            if (startups.isNotEmpty()) {
                                SmartCareExpandableGroup(
                                    title = "禁止非必要应用开机自启",
                                    subtitle = "减少开机常驻与后台唤醒",
                                    badge = "${disable.size} / ${startups.size}",
                                    accent = OrganicMeshPalettes.BackgroundGuard.keyLight,
                                    options = startups.associate { it.packageName to "${it.label} · ${it.protectReason}" },
                                    selected = disable,
                                    onSelectionChange = { disable = it }
                                )
                            }
                            if (unmanaged.isNotEmpty()) {
                                val mb = unmanaged.filter { it.packageName in enroll && it.isRunning }.sumOf { it.rssKb ?: 0L } / 1024
                                SmartCareExpandableGroup(
                                    title = "纳管应用并休眠后台",
                                    subtitle = "预计释放约 $mb MB（按 RSS 估算）",
                                    badge = "${enroll.size} / ${unmanaged.size}",
                                    accent = OrganicMeshPalettes.BackgroundGuard.keyLight,
                                    options = unmanaged.associate {
                                        it.packageName to "${it.label} · ${if (it.isRunning) "RSS ${(it.rssKb ?: 0L) / 1024} MB" else "仅纳管"}"
                                    },
                                    selected = enroll,
                                    onSelectionChange = { enroll = it }
                                )
                            }
                            if (guards.isNotEmpty()) {
                                val rss = guardApps.filter { it.packageName in selectedGuards }.sumOf { it.rssKb ?: 0L }
                                val memory = if (rss > 0) "驻留 ${rss / 1024} MB · 可能中断后台任务" else "可能中断正在运行的后台任务"
                                SmartCareExpandableGroup(
                                    title = "休眠受管后台应用",
                                    subtitle = memory,
                                    badge = "${selectedGuards.size} / ${guards.size}",
                                    accent = OrganicMeshPalettes.BackgroundGuard.keyLight,
                                    options = guards,
                                    selected = selectedGuards,
                                    onSelectionChange = { selectedGuards = it }
                                )
                            }
                        }
                    }
                }

                if (caches.isNotEmpty()) {
                    SmartCareSectionCard(
                        title = "应用内部缓存清理",
                        subtitle = "清理未运行应用的系统统计缓存",
                        badge = "${caches.size} 款 · ${formatCleanerBytes(caches.sumOf { it.systemBytes ?: 0L })}",
                        icon = Icons.Rounded.Apps,
                        palette = OrganicMeshPalettes.Startup,
                        checked = clearCache,
                        onCheckedChange = { clearCache = it }
                    ) {
                        SmartCareNoticeStrip("可能包含外部缓存且无法撤销，部分应用资源后续可能需要重新下载。")
                    }
                }

                if (tuneCandidates.isNotEmpty() || dead.isNotEmpty()) {
                    SmartCareSectionCard(
                        title = "VR 性能调校与配置维护",
                        subtitle = "维护游戏画质调校方案并清理已卸载游戏的失效配置",
                        badge = "${(if (tune) tuneCandidates.size else 0) + (if (maintain) dead.size else 0)} 项",
                        icon = Icons.Rounded.SportsEsports,
                        palette = OrganicMeshPalettes.GameTuning
                    ) {
                        if (tuneCandidates.isNotEmpty()) {
                            CareOption("为 ${tuneCandidates.size} 款游戏保存推荐调校方案", tune) { tune = it }
                        }
                        if (dead.isNotEmpty()) {
                            CareOption("移除 ${dead.size} 项失效游戏配置（${dead.joinToString("、")}）", maintain) { maintain = it }
                        }
                    }
                }

                if (!ready && targets.isEmpty() && caches.isEmpty() && tuneCandidates.isEmpty() && dead.isEmpty() &&
                    (!guardReady || (startups.isEmpty() && unmanaged.isEmpty() && guards.isEmpty()))
                ) {
                    SmartCareNoticeStrip(
                        text = "当前扫描结果未发现可一键执行的优化项，设备状态良好。",
                        accent = Color(0xFF34D399),
                        icon = Icons.Rounded.Info
                    )
                }

                if (!manual && review) {
                    val count = files.items.count { it.safety.canClean && !it.safety.defaultSelected }
                    SmartCareNoticeStrip(
                        text = "待复核文件 $count 项 · 个人媒体 ${formatCleanerBytes(report?.storage?.mediaBytes ?: 0L)} · 其他自启项请在后台详情中手动复核",
                        accent = Color(0xFF38BDF8),
                        icon = Icons.Rounded.Info
                    )
                }
            }
        }
        activeDetail != null -> {
            val freeStorageText = if (t.storageTotalBytes > 0) {
                formatCleanerBytes((t.storageTotalBytes - t.storageUsedBytes).coerceAtLeast(0))
            } else "容量未知"
            SmartOverviewDetailView(
                module = activeDetail.module,
                report = report,
                onNotice = { vm.showNotice(it) },
                storageView = { back ->
                    val manager = vm.container.cleaner
                    androidx.compose.runtime.DisposableEffect(manager) {
                        manager.refreshStorageAnalysis()
                        onDispose { manager.stopStorageAnalysis() }
                    }
                    com.omniquest.app.ui.cleaner.StorageAnalysisView(
                        cleanerState.storageReport,
                        SmartCareExecutor.recommended(inventory).sumOf { it.sizeBytes },
                        cleanerState.analyzingStorage, { manager.refreshStorageAnalysis() }, { openModule(FILES) }, back,
                        embedded = true
                    )
                },
                onPlan = { triggerOneTapOptimize(it) },
                onCaches = { cacheOpen = true },
                onStartup = { item ->
                    runAction(steps = listOf("禁止自启")) {
                        val ok = StartupAuditScanner(context, vm.container).setAllowed(item, !item.bootAllowed)
                        val msg = if (ok) "自启管控 · ${item.label} 已更新自启权限" else "自启管控 · 自启变更未确认，请检查授权"
                        if (ok) cleanedModules = cleanedModules + STARTUP
                        SmartCareOutcomeState.fromResults(listOf(msg), msg)
                    }
                },
                onTune = { packages ->
                    runAction(steps = listOf("推荐调校")) {
                        val execReport = SmartCareExecutor(context, vm.container).execute(
                            plan = SmartCarePlan(tunePackages = packages),
                            onProgress = { progress = it },
                            onStepStarted = { cleaningModule = GAME },
                            onStepCompleted = { cleanedModules = cleanedModules + GAME }
                        )
                        SmartCareOutcomeState.fromResults(execReport.results, execReport.summary)
                    }
                },
                recommendations = suggestions,
                guardReady = guardReady,
                onAuthorize = { permissions = true },
                onGuardPlan = { triggerOneTapOptimize(activeDetail.module, it) },
                selectedStartupPackages = selectedStartupPkgs,
                onUpdateStartupPackages = { selectedStartupPkgs = it },
                selectedGuardPackages = selectedGuardPkgs,
                onUpdateGuardPackages = { selectedGuardPkgs = it },
                selectedEnrollPackages = selectedEnrollPkgs,
                onUpdateEnrollPackages = { selectedEnrollPkgs = it },
                scanResult = inventory,
                selectedIds = cleanerState.selectedIds,
                guardApps = guardApps,
                guardMem = guardMem,
                qgoConfig = qgoConfig,
                refreshHz = refreshHz,
                temperature = temperature,
                freeStorageText = freeStorageText,
                onToggleItem = vm.container.cleaner::toggleItem,
                onToggleItems = vm.container.cleaner::toggleItems,
                onOpenModule = { mod ->
                    detail = null
                    openModule(mod)
                },
                onBack = { detail = null }
            )
        }
        else -> SpatialScanStageContainer(
        phase = phase,
        title = "定期清理加速\n保障 Quest 流畅性能",
        subtitle = "一键体检存储缓存、后台内存占用与头显运行状态。",
        accentPrimary = Color(0xFF38BDF8),
        accentSecondary = Color(0xFFF472B6),
        emblemStyle = EmblemStyle.PRISM_ORBIT,
        features = listOf(
            ScanFeatureHighlight(Icons.Rounded.CleaningServices, "空间清理", "清理缓存与残留") {
                QuestNavState.navigate(TopLevelCategory.Overview, "cleaner")
            },
            ScanFeatureHighlight(Icons.Rounded.Shield, "后台守护", "保护前台与释放内存") {
                QuestNavState.navigate(TopLevelCategory.Overview, "omniguard_hub")
            },
            ScanFeatureHighlight(Icons.Rounded.PowerSettingsNew, "自启动", "管控开机启动项") {
                QuestNavState.select("startup")
            },
            ScanFeatureHighlight(Icons.Rounded.Memory, "设备状态", "查看硬件与遥测") {
                QuestNavState.navigate(TopLevelCategory.Overview, "status")
            }
        ),
        scanButtonLabel = "开始扫描",
        statusHint = when {
            scanning -> "正在体检"
            hasCurrentScan && scanIssues.isNotEmpty() -> "体检完成 · ${scanIssues.size} 项未验证"
            hasCurrentScan -> "体检完成"
            else -> if (due) "建议每周体检 · 本周待检查" else "本周已体检"
        },
        scanningTitle = "正在扫描设备…",
        scanningDetail = cleanerState.scanProgress.stageText,
        onStartScan = { startOverviewScan() },
        onCancelScan = ::stopOverviewScan,
        scanningContent = {
            OptimizationScanPanel(cleanerState.scanProgress, liveScanState, ::stopOverviewScan)
        },
        secondaryActionLabel = "设备状态",
        onSecondaryAction = { QuestNavState.navigate(TopLevelCategory.Overview, "status") }
    ) {
        val files = inventory
        val selectedCleanItems = remember(files, cleanerState.selectedIds, validFiles) {
            if (!validFiles) emptyList()
            else {
                val chosen = files.items.filter {
                    it.id in cleanerState.selectedIds && it.safety.canClean && !it.isSystemTrimAction &&
                        (files.shizukuConnected || files.itemMetadata[it.id]?.requiresShizuku != true)
                }
                chosen.ifEmpty { SmartCareExecutor.recommended(files) }
            }
        }
        val selectedCleanBytes = remember(selectedCleanItems) { selectedCleanItems.sumOf { it.sizeBytes } }
        val apps = report?.apps
        val vr = report?.vr
        val startupReport = report?.startup
        val storage = report?.storage?.takeIf { validFiles }
        val busy = optimizing || guardBusy || scanning || cleanerState.executing || cleanerState.scanning
        val amount = formatCleanerBytes(selectedCleanBytes)
        val shaders = files.items.filter { it.matchedRuleId in setOf("shader_cache", "vulkan_pipeline", "shader_files") && it.safety.canClean }
        val extCacheBytes = files.coverage.cacheBytes
        val effectiveCacheBytes = apps?.cacheBytes ?: extCacheBytes.takeIf { it > 0L }
        val activeGuardCount = if (guardReady) (selectedGuardPkgs.size + selectedEnrollPkgs.size) else 0
        val activeStartupCount = if (guardReady && startupReport?.available == true) selectedStartupPkgs.size else 0
        val activeGameCount = selectedDeadProfiles.size + vr?.recommendedGames.orEmpty().size
        val activeCacheCount = selectedCachePkgs.intersect(safeCachePackages).size

        val cards = listOf(
            ModuleResult(
                module = FILES,
                value = when {
                    !validFiles -> "需要重新扫描"
                    selectedCleanBytes > 0 -> "可清理 $amount"
                    selectedCleanItems.isNotEmpty() -> "${selectedCleanItems.size} 项可清理"
                    files.items.any { it.safety.canClean } -> "${files.items.count { it.safety.canClean }} 项可选"
                    else -> "状态良好"
                },
                note = if (selectedCleanItems.isNotEmpty()) "默认已选 ${selectedCleanItems.size} 项 · 点击查看详情" else "查看清理项目",
                actionableCount = selectedCleanItems.size
            ),
            ModuleResult(
                module = APPS,
                value = effectiveCacheBytes?.let { if (it > 0) "缓存 ${formatCleanerBytes(it)}" else "无缓存" } ?: "缓存统计受限",
                note = apps?.takeIf { it.usageAvailable }?.let { "${it.unusedPackages.size} 款久未用 · 点击查看详情" } ?: "按应用查看缓存明细",
                actionableCount = activeCacheCount
            ),
            ModuleResult(
                module = GUARD,
                value = if (guardReady) "${suggestions.running.size} 个后台可释放" else "部分数据受限",
                note = if (guardReady) "已选 $activeGuardCount 项后台优化 · 点击查看详情" else "请核验特权保护状态",
                actionableCount = activeGuardCount
            ),
            ModuleResult(
                module = STARTUP,
                value = when {
                    startupReport == null -> "部分数据受限"
                    !startupReport.available || !guardReady -> "自启只读"
                    activeStartupCount > 0 -> "$activeStartupCount 项自启待关闭"
                    startupReport.recommended.isNotEmpty() -> "${startupReport.recommended.size} 项建议关闭"
                    else -> "状态良好"
                },
                note = if (startupReport != null) "共 ${startupReport.items.count { !it.system }} 款第三方自启 · 点击查看详情" else "检查开机启动项",
                actionableCount = activeStartupCount
            ),
            ModuleResult(
                module = GAME,
                value = when {
                    vr == null -> "状态不可用"
                    vr.deadProfiles.isNotEmpty() -> "${vr.deadProfiles.size} 项失效配置"
                    vr.recommendedGames.isNotEmpty() -> "${vr.recommendedGames.size} 款推荐调校"
                    vr.untunedGames.isNotEmpty() -> "${vr.untunedGames.size} 款未调校"
                    shaders.isNotEmpty() -> "${shaders.size} 项着色器"
                    else -> "$refreshHz · $temperature"
                },
                note = "$readiness · 点击查看详情",
                actionableCount = activeGameCount
            ),
            ModuleResult(
                module = SPACE,
                value = storage?.let {
                    if (it.largeBytes > 0) "大文件 ${formatCleanerBytes(it.largeBytes)}"
                    else if (files.inaccessibleAreas.isEmpty()) "未发现大文件" else "部分数据受限"
                } ?: "状态不可用",
                note = storage?.let { "录屏与媒体 ${formatCleanerBytes(it.mediaBytes)} · 点击查看详情" } ?: "查看空间占用分布",
                actionableCount = 0
            )
        )
        val defaultPlan = buildActivePlan()
        val hasAnyAction = defaultPlan.fileIds.isNotEmpty() ||
            defaultPlan.cachePackages.isNotEmpty() ||
            defaultPlan.guardPackages.isNotEmpty() ||
            defaultPlan.enrollPackages.isNotEmpty() ||
            defaultPlan.startupPackages.isNotEmpty() ||
            defaultPlan.deadProfiles.isNotEmpty()
        val primaryOptimizeLabel = when {
            !hasAnyAction -> "状态良好"
            selectedCleanBytes > 0L -> "立即清理（${formatCleanerBytes(selectedCleanBytes)}）"
            else -> "立即清理"
        }

        OptimizationScanPanel(
            cleanerState.scanProgress,
            liveScanState,
            stop = {
                hasCurrentScan = false
                scanIssues = emptyList()
                lastOptimizeMessage = null
                cleanedModules = emptySet()
                cleaningModule = null
                SpatialScanSession.reset("overview")
            },
            summary = OptimizationSummary(
                cards = cards.associateBy { it.module },
                detail = lastOptimizeMessage.orEmpty(),
                partial = scanIssues.isNotEmpty() || files.inaccessibleAreas.isNotEmpty(),
                busy = busy,
                optimizing = optimizing,
                cleaningModule = cleaningModule,
                cleanedModules = cleanedModules,
                cleaningStatus = progress,
                hasSelectedActions = hasAnyAction,
                selectedSummaryLabel = primaryOptimizeLabel,
                rescan = ::startOverviewScan,
                optimize = { triggerOneTapOptimize() },
                open = ::openModule,
                permissions = { permissions = true },
                showDetails = { detail = it },
                clean = { module ->
                    when (module) {
                        APPS -> if (activeCacheCount > 0) triggerOneTapOptimize(APPS) else cacheOpen = true
                        SPACE -> detail = cards.first { it.module == SPACE }
                        else -> triggerOneTapOptimize(module)
                    }
                }
            )
        )
    }
    }
    if (permissions) {
        fun settings(action: String, app: Boolean = false) {
            val intent = android.content.Intent(action)
            if (app) intent.data = android.net.Uri.parse("package:${context.packageName}")
            runCatching { context.startActivity(intent) }.onFailure { vm.showNotice("当前系统未提供该设置入口") }
        }
        SmartCarePermissionsOverlay(
            issues = scanIssues,
            needsAllFiles = android.os.Build.VERSION.SDK_INT >= 30 && !android.os.Environment.isExternalStorageManager(),
            onUsageAccess = { settings(android.provider.Settings.ACTION_USAGE_ACCESS_SETTINGS) },
            onAllFiles = { settings(android.provider.Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, true) },
            onShizuku = {
                val controller = vm.container.shizuku
                if (controller.status.value.external) controller.requestExternalAccess().onFailure {
                    vm.showNotice("请在外部 Shizuku 管理器中授权")
                } else openToolWindow(context, "shizuku")
            },
            onRescan = { permissions = false; startOverviewScan() },
            onDismiss = { permissions = false }
        )
    }
    if (cacheOpen) com.omniquest.app.ui.cleaner.AppCacheDialog(
        context, vm.container.shizuku, inventory,
        onRefresh = ::startOverviewScan, onDismiss = { cacheOpen = false },
        allowedPackages = safeCachePackages,
        safeNow = { pkg -> vm.container.omniGuard.safeNow(pkg) },
        exclusive = vm.container.cleaner::runExclusive
    )
}

@Composable
internal fun CareOption(label: String, checked: Boolean, accent: Boolean = false, change: (Boolean) -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(if (checked) Color.White.copy(alpha = 0.06f) else Color.Transparent)
            .clickable { change(!checked) }
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        CareCheckCircle(
            checked = checked,
            accent = if (accent) Color(0xFFFBBF24) else Color(0xFF38BDF8),
            onToggle = change
        )
        Text(
            text = label,
            color = if (accent) Color(0xFFFDE68A) else Color.White.copy(alpha = if (checked) 0.94f else 0.72f),
            fontSize = 13.sp,
            lineHeight = 18.sp
        )
    }
}

@Composable
internal fun GlowingModuleIcon(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    tint: Color,
    sizeDp: Int = 42
) {
    Box(
        modifier = Modifier
            .size(sizeDp.dp)
            .clip(CircleShape)
            .background(
                Brush.radialGradient(
                    listOf(tint.copy(alpha = 0.55f), tint.copy(alpha = 0.16f))
                )
            ),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = Color.White,
            modifier = Modifier.size((sizeDp * 0.52f).dp)
        )
    }
}

@Composable
internal fun CleanActionBtn(
    text: String,
    primary: Boolean = false,
    enabled: Boolean = true,
    onClick: () -> Unit
) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(
                when {
                    !enabled -> Color.White.copy(alpha = 0.08f)
                    primary -> Color.White.copy(alpha = 0.94f)
                    else -> Color.White.copy(alpha = 0.16f)
                }
            )
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 7.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = text,
            color = when {
                !enabled -> Color.White.copy(alpha = 0.42f)
                primary -> Color(0xFF10204A)
                else -> Color.White
            },
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold
        )
    }
}
