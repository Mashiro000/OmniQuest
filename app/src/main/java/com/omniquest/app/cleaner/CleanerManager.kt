package com.omniquest.app.cleaner

import android.content.Context
import com.omniquest.app.shizuku.ShizukuController
import com.omniquest.app.ui.cleaner.AiAnalysisEntry
import com.omniquest.app.ui.cleaner.AiDecision
import com.omniquest.app.ui.cleaner.CleanHistoryUi
import com.omniquest.app.ui.cleaner.CleanReportUi
import com.omniquest.app.ui.cleaner.CleanerAiMode
import com.omniquest.app.ui.cleaner.CleanerSettingsUi
import com.omniquest.app.ui.cleaner.CleanerUiItem
import com.omniquest.app.ui.cleaner.IgnoreEntryUi
import com.omniquest.app.ui.cleaner.RulePackUi
import com.omniquest.app.ui.cleaner.SafetyLevel
import com.omniquest.app.ui.cleaner.TrashEntryUi
import com.omniquest.core.database.SettingsRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.ensureActive
import okhttp3.OkHttpClient

data class CleanerUiState(
    val scanning: Boolean = false,
    val needsRescan: Boolean = false,
    val storageIssue: String? = null,
    val volumeRevision: Long = 0,
    val executing: Boolean = false,
    val clearingAppCache: Boolean = false,
    val analyzingStorage: Boolean = false,
    val analyzingAi: Boolean = false,
    val hasScannedOnce: Boolean = false,
    val scanProgress: CleanerScanProgress = CleanerScanProgress(),
    val scanResult: CleanerUnifiedScanResult = CleanerUnifiedScanResult(),
    val selectedIds: Set<String> = emptySet(),
    val lastReport: CleanReportUi? = null,
    val storageReport: StorageOverviewReport = StorageOverviewReport(),
    val aiTarget: String = "",
    val aiMode: CleanerAiMode = CleanerAiMode.MANUAL,
    val aiEntries: List<AiAnalysisEntry> = emptyList(),
    val aiStatusMessage: String? = null,
    val rulePacks: List<RulePackUi> = emptyList(),
    val ruleManifestVersion: String = "v2026.12.16-builtin",
    val ruleRepoUrl: String = CleanerRuleRepository.DEFAULT_MANIFEST_URL,
    val history: List<CleanHistoryUi> = emptyList(),
    val ignoreEntries: List<IgnoreEntryUi> = emptyList(),
    val trashEntries: List<TrashEntryUi> = emptyList(),
    val settings: CleanerSettingsUi = CleanerSettingsUi(),
    val lastNotice: String? = null
)

/**
 * 空间清理模块统一管理器：
 * 统筹扫描引擎、规则库、安全引擎、AI 只读客户端、执行器、存储分析器与持久化存储。
 * 所有页面共用同一份扫描结果与选择状态，避免重复扫描或切换分类丢选择。
 */
internal class CleanerManager(
    private val context: Context,
    private val scope: CoroutineScope,
    private val shizuku: ShizukuController,
    httpClient: OkHttpClient,
    settingsRepository: SettingsRepository,
    completedTransfers: () -> Set<String> = { emptySet() },
    activePaths: () -> Set<String> = { emptySet() }
) {
    val ruleRepository = CleanerRuleRepository(context, httpClient)
    val historyStore = CleanerHistoryStore(context)
    val aiEngine = CleanerAiEngine(httpClient, settingsRepository)
    private val scanEngine = CleanerScanEngine(context, shizuku, ruleRepository, activePaths, completedTransfers)
    private val storageAnalyzer = CleanerStorageAnalyzer(context, shizuku)

    private val executionEngine = CleanerExecutionEngine(context, shizuku, historyStore, activePaths, storageAnalyzer)
    private var remoteManifestCache: CleanerRuleManifest? = null
    @Volatile private var scanJob: Deferred<CleanerUnifiedScanResult?>? = null
    private var storageJob: Job? = null
    @Volatile private var storageGeneration = 0L
    private var aiJob: Job? = null
    private val policyVersion = java.util.concurrent.atomic.AtomicLong()
    private val permissionVersion = java.util.concurrent.atomic.AtomicLong()
    private val scanGeneration = java.util.concurrent.atomic.AtomicLong()
    private var sharedAccess = hasSharedAccess()

    private fun hasSharedAccess() = android.os.Build.VERSION.SDK_INT < 30 ||
        android.os.Environment.isExternalStorageManager()

    @Synchronized
    fun onStorageResume() {
        val current = hasSharedAccess()
        if (sharedAccess == current) return
        sharedAccess = current
        permissionVersion.incrementAndGet()
        invalidateSnapshot()
    }

    private fun invalidateSnapshot() {
        policyVersion.incrementAndGet()
        _state.update { st ->
            st.copy(needsRescan = st.hasScannedOnce || st.scanning, selectedIds = emptySet(),
                volumeRevision = st.volumeRevision + 1)
        }
    }

    private val _state = MutableStateFlow(
        CleanerUiState(
            rulePacks = ruleRepository.loadRulePacksUi(),
            ruleManifestVersion = ruleRepository.getManifestVersion(),
            ruleRepoUrl = ruleRepository.getRepoUrl(),
            history = historyStore.loadHistory(),
            ignoreEntries = historyStore.loadIgnoreEntries(),
            trashEntries = historyStore.loadTrashEntries(),
            aiMode = if (historyStore.loadSettings().autoAiAnalyzeEnabled) CleanerAiMode.AUTO_AFTER_SCAN else CleanerAiMode.MANUAL,
            settings = historyStore.loadSettings()
        )
    )
    val state: StateFlow<CleanerUiState> = _state.asStateFlow()

    init {
        runCatching { CleanerMaintenanceJob.configure(context, state.value.settings) }
        // 监听 Shizuku 重连恢复：若用户已经扫描过且之前未连接 Shizuku，则自动补充扫描
        scope.launch {
            var wasConnected = shizuku.status.value.connected
            shizuku.status.collect { st ->
                if (wasConnected != st.connected) permissionVersion.incrementAndGet()
                if (wasConnected && !st.connected) {
                    _state.update { current ->
                        val snapshot = current.scanResult
                        if (!snapshot.shizukuConnected) current else current.copy(
                            volumeRevision = current.volumeRevision + 1,
                            scanResult = snapshot.copy(shizukuConnected = false,
                                inaccessibleAreas = snapshot.inaccessibleAreas + "增强连接已断开，显示上次结果"),
                            selectedIds = current.selectedIds.filterTo(mutableSetOf()) {
                                snapshot.itemMetadata[it]?.requiresShizuku == false
                            })
                    }
                }
                if (!wasConnected && st.connected && _state.value.hasScannedOnce && !_state.value.scanning) {
                    _state.update { current ->
                        if (current.scanResult.shizukuConnected) current
                        else current.copy(lastNotice = "增强服务已就绪，点击「重新扫描」可深度扫描应用缓存")
                    }
                }
                wasConnected = st.connected
            }
        }
    }

    suspend fun scanForOverview(): CleanerUnifiedScanResult {
        val task = startUnifiedScan() ?: error("正在执行清理，请稍后再试")
        return task.await() ?: error(state.value.lastNotice ?: "扫描未完成，请重试")
    }

    @Synchronized
    private fun invalidateStorageAnalysisLocked() {
        storageGeneration++
        storageJob?.cancel()
        storageJob = null
        if (_state.value.analyzingStorage) _state.update { it.copy(analyzingStorage = false) }
    }

    @Synchronized
    fun startUnifiedScan(
        preserveSelection: Boolean = false,
        onComplete: (() -> Unit)? = null
    ): Deferred<CleanerUnifiedScanResult?>? {
        while (true) {
            val current = state.value
            if (current.executing || current.clearingAppCache) return null
            if (current.scanning) {
                val running = scanJob
                if (running != null && running.isActive) return running
                // A cancelled/completed task must never be handed back as a running scan.
                if (_state.compareAndSet(current, current.copy(scanning = false))) continue
                continue
            }
            if (_state.compareAndSet(current,current.copy(scanning=true, lastNotice=null))) break
        }
        val generation = scanGeneration.incrementAndGet()
        invalidateStorageAnalysisLocked()
        val before = state.value
        val rulesAtStart = policyVersion.get()
        val accessAtStart = permissionVersion.get()
        val connectedAtStart = shizuku.status.value.connected
        aiJob?.cancel()
        _state.update { it.copy(analyzingAi = false) }
        val task = scope.async<CleanerUnifiedScanResult?>(start = kotlinx.coroutines.CoroutineStart.LAZY) {
            _state.update {
                it.copy(
                    scanning = true,
                    scanProgress = CleanerScanProgress(
                        stageText = "正在准备扫描引擎……",
                        currentTarget = "检查存储与增强服务状态",
                        scannedFiles = 0,
                        foundBytes = 0L,
                        overallProgress = 0.02f
                    )
                )
            }
            try {
                // 在正式进入 0%→100% 扫描前一次性完成 Shizuku 恢复握手，避免扫到 99% 又从 0% 重扫第二遍
                if (!shizuku.status.value.connected &&
                    (shizuku.startOnLocalAdb.value || shizuku.restoreOnBoot.value ||
                        shizuku.localAdbAutoStarting.value || shizuku.activating.value)
                ) {
                    kotlinx.coroutines.withTimeoutOrNull(1800L) {
                        shizuku.status.first { it.connected }
                    }
                }
                val rulesAfterWait = policyVersion.get()
                val cur = _state.value
                val first = scanEngine.scanAll(
                    settings = cur.settings,
                    ignoreEntries = cur.ignoreEntries,
                    onProgress = { prog ->
                        _state.update { it.copy(scanProgress = prog) }
                    }
                )
                val enhancedReadyAfterScan = !first.shizukuConnected && shizuku.status.value.connected
                val res = when {
                    first.shizukuConnected && !shizuku.status.value.connected ->
                        first.copy(shizukuConnected = false, inaccessibleAreas = first.inaccessibleAreas + "扫描期间增强连接断开")
                    else -> first
                }
                kotlinx.coroutines.currentCoroutineContext().ensureActive()
                val defaultSel = res.initialSelection(before.scanResult.takeIf { preserveSelection }, before.selectedIds)
                val packs = ruleRepository.loadRulePacksUi(res.dryRunHitsByRuleId, remoteManifestCache)
                val rulesChanged = rulesAfterWait != policyVersion.get()
                if (scanGeneration.get() != generation) throw CancellationException("扫描已被新任务取代")
                invalidateStorageAnalysisLocked()
                _state.update {
                    if (scanGeneration.get() != generation) it else it.copy(
                        scanning = false,
                        hasScannedOnce = true,
                        scanResult = res,
                        aiEntries = emptyList(),
                        lastNotice = if (enhancedReadyAfterScan) "增强服务已连接，可点击「重新扫描」纳入更多应用缓存" else null,
                        selectedIds = if (rulesChanged) emptySet() else defaultSel,
                        needsRescan = rulesChanged,
                        rulePacks = packs
                    )
                }

                // 若用户开启扫描后自动 AI 分析，则异步对疑难/未知项目分析
                if (_state.value.aiMode == CleanerAiMode.AUTO_AFTER_SCAN || _state.value.settings.autoAiAnalyzeEnabled) {
                    runAiAnalysis(allowRealPackageName = false, useCache = true, maxItems = 20)
                }

                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                    if (scanJob?.isActive == true && state.value.scanResult.scannedAtMs == res.scannedAtMs) onComplete?.invoke()
                }
                res
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update {
                    if (!it.scanning || it.scanResult !== before.scanResult) it
                    else it.copy(scanning = false, lastNotice = "扫描失败，请检查权限后重试")
                }
                null
            }
        }
        scanJob = task
        task.invokeOnCompletion { cause ->
            synchronized(this) {
                if (scanJob === task && state.value.scanning) {
                    _state.update { it.copy(scanning = false, lastNotice =
                        if (cause is CancellationException) "扫描已取消，未更新结果" else "扫描未完成，请重试") }
                }
            }
        }
        task.start()
        return task
    }

    @Synchronized
    fun cancelScan() {
        scanGeneration.incrementAndGet()
        scanJob?.cancel()
        if (_state.value.scanning) {
            _state.update { it.copy(scanning = false, lastNotice = "扫描已取消，未更新结果") }
        }
    }

    fun toggleItem(id: String) {
        _state.update { st ->
            if (st.executing || st.scanning || st.needsRescan || st.scanResult.items.none { it.id == id && it.safety.canClean } ||
                (!st.scanResult.shizukuConnected && st.scanResult.itemMetadata[id]?.requiresShizuku == true)) return@update st
            val system = st.scanResult.items.firstOrNull { it.isSystemTrimAction }?.id
            val next = when {
                id in st.selectedIds -> st.selectedIds - id
                id == system -> setOf(id)
                else -> (st.selectedIds - setOfNotNull(system)) + id
            }
            st.copy(selectedIds = next)
        }
    }

    fun toggleItems(ids: List<String>, checked: Boolean) {
        _state.update { st ->
            if (st.executing || st.scanning || st.needsRescan) return@update st
            val system = st.scanResult.items.firstOrNull { it.isSystemTrimAction && st.scanResult.shizukuConnected }?.id
            val allowed = st.scanResult.items.filter { it.safety.canClean && !it.isSystemTrimAction && (st.scanResult.shizukuConnected || st.scanResult.itemMetadata[it.id]?.requiresShizuku == false) }.map { it.id }.toSet()
            val next = when {
                !checked -> st.selectedIds - ids.toSet()
                system != null && ids == listOf(system) -> setOf(system)
                else -> (st.selectedIds - setOfNotNull(system)) + ids.intersect(allowed)
            }
            st.copy(selectedIds = next)
        }
    }

    fun selectRecommended() {
        _state.update { st ->
            if (st.executing || st.scanning || st.needsRescan) return@update st
            val rec = st.scanResult.initialSelection(null, emptySet())
            st.copy(selectedIds = rec)
        }
    }

    fun clearSelection() {
        _state.update { it.copy(selectedIds = emptySet()) }
    }

    fun applySmartPlanSelection(ids: Set<String>) {
        _state.update { st ->
            if (st.scanning || st.executing || st.needsRescan) return@update st
            val permitted = st.scanResult.items.filter {
                it.id in ids && it.safety.canClean && !it.isSystemTrimAction &&
                    (st.scanResult.shizukuConnected || st.scanResult.itemMetadata[it.id]?.requiresShizuku == false)
            }
            st.copy(selectedIds=permitted.map { it.id }.toSet())
        }
    }

    suspend fun runExclusive(action: suspend () -> String): String {
        val st = state.value
        check(!st.scanning && !st.executing && !st.clearingAppCache && !st.needsRescan &&
            _state.compareAndSet(st, st.copy(clearingAppCache = true))) { "扫描或清理中，请稍后重试" }
        return try {
            action()
        } finally {
            _state.update { it.copy(clearingAppCache = false) }
        }
    }

    private val planner = CleanupPlanner(executionEngine)

    private fun validatePolicy(st: CleanerUiState) {
        val current = state.value
        check(!current.needsRescan && current.scanResult === st.scanResult &&
            current.ignoreEntries == st.ignoreEntries && historyStore.checkedIgnoreEntries() == st.ignoreEntries &&
            ruleRepository.activeRules().fingerprint() == st.scanResult.ruleFingerprint) {
            "规则、忽略名单或扫描结果已变化，请重新扫描"
        }
    }

    suspend fun preview(ids: Set<String>, trash: Boolean): CleanReportUi =
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            val st = state.value
            check(!st.scanning && !st.executing && !st.clearingAppCache)
            validatePolicy(st)
            val chosen = st.scanResult.items.filter { it.id in ids && it.safety.canClean }
            check(chosen.isNotEmpty() && chosen.size == ids.size) { "选择已失效，请重新扫描" }
            check(chosen.size == 1 || chosen.none { it.isSystemTrimAction }) { "全局缓存回收需单独选择" }
            planner.plan(chosen, st.scanResult.itemMetadata, st.ignoreEntries, trash,
                listOf(7,14,30)[st.settings.trashRetentionIndex], dryRun = true).also { validatePolicy(st) }
        }

    fun executeUnifiedClean(moveToTrash: Boolean, onDone: (CleanReportUi) -> Unit) {
        execute(_state.value.selectedIds, moveToTrash, onDone)
    }

    fun cleanSpecificItems(items: List<CleanerUiItem>, trash: Boolean = _state.value.settings.useRecycleBin, onDone: (CleanReportUi) -> Unit): Boolean {
        return execute(items.map { it.id }.toSet(), trash, onDone)
    }

    private val stopRequested = java.util.concurrent.atomic.AtomicBoolean()
    fun cancelExecution() { stopRequested.set(true) }

    private fun execute(ids: Set<String>, trash: Boolean, onDone: (CleanReportUi) -> Unit): Boolean {
        val st = _state.value
        if (st.executing || st.scanning) return false
        if (st.needsRescan) {
            startUnifiedScan(preserveSelection = true)
            return false
        }
        while (true) {
            val current = state.value
            if (current.executing || current.clearingAppCache || current.scanning || current.needsRescan || current.scanResult !== st.scanResult) return false
            if (_state.compareAndSet(current,current.copy(executing=true))) break
        }
        stopRequested.set(false)
        scope.launch {
            try {
                val meta = st.scanResult.itemMetadata.toMutableMap()
                val chosen = st.scanResult.items.filter { it.id in ids && it.safety.canClean }.toMutableList()
                validatePolicy(st)
                // Only accept IDs from the last storage snapshot. Never use UI-supplied paths.
                for (group in st.storageReport.duplicateGroups) {
                    val keep = group.copies.firstOrNull { it.id !in ids } ?: continue
                    for (copy in group.copies.filter { it.id in ids }) {
                        val hash = group.id.removePrefix("dup_")
                        meta[copy.id] = ScannedItemMeta(copy.path,copy.modifiedMs,false,false,
                            copy.identity,keep.path,hash)
                        chosen += CleanerUiItem(copy.id,com.omniquest.app.ui.cleaner.UnifiedJunkCategory.TEMP_FILES,
                            "重复文件","storage.duplicates",copy.fileName,copy.path,group.singleSizeBytes,
                            modifiedText=copy.modifiedText,subTypeTag="重复文件",safety=SafetyLevel.REVIEW_YELLOW,
                            reason="SHA-256",impact="保留其他副本")
                    }
                }
                check(chosen.size <= 1 || chosen.none { it.isSystemTrimAction }) { "系统回收需要单独确认" }
                check(chosen.size == ids.size && ids.isNotEmpty()) { "选择已失效或未保留副本，请重新检查" }
                val days = listOf(7, 14, 30)[st.settings.trashRetentionIndex]
                val report = if (stopRequested.get()) {
                    CleanReportUi(0, 0, 0, emptyList(), ids.size, 0,
                        "已取消清理", st.storageReport.freeBytes,
                        movedToTrash = false, cancelled = true)
                } else {
                    planner.plan(chosen, meta, st.ignoreEntries, trash, days, shouldStop = stopRequested::get)
                }
                val paths = report.processedIds.mapNotNull { meta[it]?.canonicalPath }.toSet()
                val history = historyStore.loadHistory()
                val entries = historyStore.loadTrashEntries()
                _state.update { current ->
                    val remaining = current.scanResult.withoutPaths(paths)
                    current.copy(lastReport=report, history=history, trashEntries=entries,
                        scanResult=remaining, volumeRevision=current.volumeRevision + 1,
                        selectedIds=current.selectedIds.intersect(remaining.items.map { it.id }.toSet()))
                }

                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) { onDone(report) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val report = CleanReportUi(0,0,0,emptyList(),0,ids.size,e.message,st.storageReport.freeBytes,movedToTrash=false)
                _state.update { it.copy(lastReport=report,lastNotice=e.message) }
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) { onDone(report) }
            } finally {
                _state.update { it.copy(executing=false) }
            }
        }
        return true
    }

    @Synchronized
    fun stopStorageAnalysis() {
        storageGeneration++
        storageJob?.cancel()
        _state.update { it.copy(analyzingStorage = false) }
    }

    @Synchronized
    fun refreshStorageAnalysis(duplicates: Boolean = false) {
        val generation = ++storageGeneration
        storageJob?.cancel()
        val snapshot = _state.value.scanResult
        storageJob = scope.launch {
            _state.update { it.copy(analyzingStorage = true, storageIssue = null) }
            runCatching {
                storageAnalyzer.analyzeAll(snapshot.items, includeDuplicates=duplicates)
            }.onSuccess { report ->
                if (generation != storageGeneration || _state.value.scanResult.scannedAtMs != snapshot.scannedAtMs) return@launch
                _state.update { it.copy(analyzingStorage = false, storageReport = report) }
            }.onFailure {
                if (generation != storageGeneration || it is CancellationException ||
                    _state.value.scanResult.scannedAtMs != snapshot.scannedAtMs) return@launch
                _state.update { it.copy(analyzingStorage = false, storageIssue = "存储分析未完成，请重试") }
            }
        }
    }

    // ---- AI 智能分析 ----

    fun setAiMode(mode: CleanerAiMode, target: String = "") {
        if (mode == CleanerAiMode.DISABLED) aiJob?.cancel()
        updateSettings(_state.value.settings.copy(autoAiAnalyzeEnabled = mode == CleanerAiMode.AUTO_AFTER_SCAN))
        _state.update { it.copy(aiMode = mode, aiTarget = target, analyzingAi = false, aiEntries = emptyList()) }
    }

    fun buildAiPreviewJson(allowRealPackageName: Boolean, maxItems: Int): String {
        val candidates = selectAiCandidates()
        val (payload, _) = aiEngine.buildSanitizedPayload(candidates, allowRealPackageName, maxItems)
        return payload.toString(2)
    }

    fun runAiAnalysis(
        allowRealPackageName: Boolean = false,
        useCache: Boolean = true,
        maxItems: Int = 20,
        onResultNotice: ((String) -> Unit)? = null
    ) {
        if (_state.value.analyzingAi) return
        val initial = _state.value
        val candidates = selectAiCandidates()
        if (candidates.isEmpty()) {
            onResultNotice?.invoke("当前没有待分析的扫描候选项，请先执行一次垃圾扫描")
            return
        }
        aiJob?.cancel()
        aiJob = scope.launch {
            _state.update { it.copy(analyzingAi = true, aiStatusMessage = "正在通过只读 AI 客户端分析 ${candidates.size.coerceAtMost(maxItems)} 个候选项…") }
            val result = aiEngine.analyzeCandidates(
                candidates = candidates,
                allowRealPackageName = allowRealPackageName,
                useCache = useCache,
                maxItems = maxItems
            )
            if (_state.value.scanResult.scannedAtMs != initial.scanResult.scannedAtMs ||
                _state.value.aiMode != initial.aiMode || _state.value.aiTarget != initial.aiTarget) {
                _state.update { it.copy(analyzingAi=false) }
                return@launch
            }
            result.onSuccess { entries ->
                _state.update { st ->
                    // 将 AI 决策同步回扫描结果项（AI 可降级推荐项，但绝不能突破安全红线）
                    val byId = entries.associateBy { it.candidateId }
                    val updatedItems = st.scanResult.items.map { item ->
                        val hit = byId[item.id] ?: return@map item
                        val downgradedSafety = if (hit.decision != AiDecision.CLEAN) {
                            if (item.safety == SafetyLevel.SAFE_GREEN) SafetyLevel.REVIEW_YELLOW else item.safety
                        } else item.safety
                        item.copy(
                            safety = downgradedSafety,
                            aiDecision = hit.decision,
                            aiConfidence = hit.confidence,
                            aiReason = hit.reason
                        )
                    }
                    // 若 AI 将原本勾选的绿灯项降级为 KEEP/REVIEW，自动取消默认勾选
                    val downgradedIds = updatedItems.filter { it.id in byId && it.aiDecision != AiDecision.CLEAN }.map { it.id }.toSet()
                    st.copy(
                        analyzingAi = false,
                        aiEntries = entries,
                        aiStatusMessage = "AI 已完成 ${entries.size} 项分析",
                        scanResult = st.scanResult.copy(items = updatedItems),
                        selectedIds = st.selectedIds - downgradedIds
                    )
                }
                onResultNotice?.invoke("AI 已完成 ${entries.size} 项结构化分析")
            }.onFailure { err ->
                val msg = err.message ?: "AI 服务暂不可用，基础清理不受影响"
                _state.update { it.copy(analyzingAi = false, aiStatusMessage = msg) }
                onResultNotice?.invoke(msg)
            }
        }
    }

    fun toggleAdoptAiEntry(candidateId: String) {
        _state.update { st ->
            val entry = st.aiEntries.firstOrNull { it.candidateId == candidateId } ?: return@update st
            val item = st.scanResult.items.firstOrNull { it.id == candidateId } ?: return@update st
            if (entry.adopted || st.executing) return@update st
            val select = entry.decision == AiDecision.CLEAN && item.safety.canClean && entry.riskLabel != "高风险"
            st.copy(
                selectedIds = if (select) st.selectedIds + item.id else st.selectedIds - item.id,
                aiEntries = st.aiEntries.map {
                    if (it.candidateId == candidateId) it.copy(adopted = !it.adopted) else it
                }
            )
        }
    }

    private fun selectAiCandidates(): List<CleanerUiItem> {
        val all = _state.value.scanResult.items.filter { !it.isSystemTrimAction }
        return when (_state.value.aiMode) {
            CleanerAiMode.DISABLED -> emptyList()
            CleanerAiMode.SPECIFIC_APP -> all.filter { it.packageName == _state.value.aiTarget }
            CleanerAiMode.SPECIFIC_CATEGORY -> all.filter { it.category.id == _state.value.aiTarget }
            CleanerAiMode.UNKNOWN_ONLY -> all.filter { it.category.name == "UNKNOWN_FILES" }
            else -> all.sortedByDescending { if (it.category.needsManualConfirm) 1 else 0 }
        }
    }

    // ---- 在线规则中心 ----

    fun updateRepoUrl(url: String) {
        remoteManifestCache = null
        ruleRepository.setRepoUrl(url)
        _state.update { it.copy(ruleRepoUrl = ruleRepository.getRepoUrl()) }
    }

    fun checkRuleUpdates(onNotice: (String) -> Unit) {
        scope.launch {
            val res = ruleRepository.checkOnlineManifest()
            res.onSuccess { manifest ->
                remoteManifestCache = manifest
                val packsUi = ruleRepository.loadRulePacksUi(_state.value.scanResult.dryRunHitsByRuleId, manifest)
                val count = packsUi.count { it.hasUpdate }
                _state.update { it.copy(rulePacks = packsUi) }
                onNotice(if (count > 0) "发现 $count 个在线规则包可更新（清单 ${manifest.version}）" else "当前所有规则包已是最新版本")
            }.onFailure { err ->
                onNotice("在线检查失败（已安全保持离线本地规则）：${err.message}")
            }
        }
    }

    fun updateRulePack(packId: String?, onNotice: (String) -> Unit) {
        scope.launch {
            val manifest = remoteManifestCache ?: ruleRepository.checkOnlineManifest().getOrElse { err ->
                onNotice("获取在线规则清单失败：${err.message}")
                return@launch
            }
            remoteManifestCache = manifest
            ruleRepository.downloadAndApplyPacks(manifest, packId).onSuccess { updatedCount ->
                invalidateSnapshot()
                _state.update {
                    it.copy(
                        ruleManifestVersion = ruleRepository.getManifestVersion(),
                        rulePacks = ruleRepository.loadRulePacksUi(it.scanResult.dryRunHitsByRuleId, manifest)
                    )
                }
                onNotice("已通过校验并原子更新 $updatedCount 个规则包")
            }.onFailure { err ->
                onNotice("规则更新失败（已保留旧版本）：${err.message}")
            }
        }
    }

    fun toggleRulePack(packId: String) {
        ruleRepository.togglePack(packId)
        invalidateSnapshot()
        _state.update {
            it.copy(rulePacks = ruleRepository.loadRulePacksUi(it.scanResult.dryRunHitsByRuleId, remoteManifestCache))
        }
    }

    fun toggleSingleRule(ruleId: String) {
        ruleRepository.toggleRule(ruleId)
        invalidateSnapshot()
        _state.update {
            it.copy(rulePacks = ruleRepository.loadRulePacksUi(it.scanResult.dryRunHitsByRuleId, remoteManifestCache))
        }
    }

    fun deleteDownloadedRulePack(packId: String, onNotice: (String) -> Unit) {
        val ok = ruleRepository.deleteDownloadedPack(packId)
        invalidateSnapshot()
        _state.update {
            it.copy(rulePacks = ruleRepository.loadRulePacksUi(it.scanResult.dryRunHitsByRuleId, remoteManifestCache))
        }
        onNotice(if (ok) "已删除该规则包的本地下载缓存，回退至内置版本" else "该规则包为内置基础规则，无需删除")
    }

    fun restoreDefaultRules(onNotice: (String) -> Unit) {
        ruleRepository.restoreDefaults()
        invalidateSnapshot()
        _state.update {
            it.copy(
                ruleManifestVersion = ruleRepository.getManifestVersion(),
                rulePacks = ruleRepository.loadRulePacksUi(it.scanResult.dryRunHitsByRuleId, remoteManifestCache)
            )
        }
        onNotice("已恢复为 APK 内置默认规则")
    }

    fun rollbackRules(onNotice: (String) -> Unit) {
        val ok = ruleRepository.rollbackToBackup()
        invalidateSnapshot()
        _state.update {
            it.copy(rulePacks = ruleRepository.loadRulePacksUi(it.scanResult.dryRunHitsByRuleId, remoteManifestCache))
        }
        onNotice(if (ok) "已回退至上一个可信规则版本快照" else "暂无可回退的历史规则快照")
    }

    // ---- 忽略名单、回收站与设置 ----

    fun addIgnoreForItem(item: CleanerUiItem) {
        val nextIgnore = historyStore.addIgnore("文件", item.name, item.path)
        _state.update { st ->
            st.copy(
                ignoreEntries = nextIgnore,
                selectedIds = st.selectedIds - item.id,
                scanResult = st.scanResult.withoutPaths(setOf(item.path))
            )
        }
    }

    fun addIgnoreDirectory(raw: String): Boolean {
        val root = android.os.Environment.getExternalStorageDirectory().path
        val path = CleanerSafetyEngine.canonicalizePath(raw.trim(),root)
        if (!path.startsWith("$root/") || !java.io.File(path).isDirectory) return false
        val next = historyStore.addIgnore("目录", java.io.File(path).name, path)
        if (next.none { it.targetPathOrId == path }) return false
        _state.update { st ->
            val excluded = st.scanResult.items.filter { it.path == path || it.path.startsWith("$path/") }
            st.copy(ignoreEntries=next, scanResult=st.scanResult.withoutPaths(excluded.map { it.path }.toSet()),
                selectedIds=st.selectedIds - excluded.map { it.id }.toSet())
        }
        return true
    }

    fun removeIgnore(id: String) {
        val next = historyStore.removeIgnore(id)
        _state.update { it.copy(ignoreEntries = next) }
        invalidateSnapshot()
    }

    fun restoreTrash(id: String, onNotice: (String) -> Unit) {
        scope.launch {
            historyStore.restoreFromTrash(id).onSuccess { name ->
                _state.update { it.copy(trashEntries = historyStore.loadTrashEntries(), volumeRevision = it.volumeRevision + 1) }
                onNotice("已将「$name」恢复至原路径")
            }.onFailure { err ->
                onNotice("恢复失败：${err.message}")
            }
        }
    }

    fun emptyTrash(onNotice: (String) -> Unit) {
        scope.launch {
            val freed = runCatching { historyStore.emptyTrash() }.getOrElse { onNotice("回收站清空失败"); return@launch }
            _state.update { it.copy(trashEntries = historyStore.loadTrashEntries(), volumeRevision = it.volumeRevision + 1) }
            onNotice("剩余 ${_state.value.trashEntries.size} 项，可用空间增加 ${com.omniquest.app.ui.formatCleanerBytes(freed)}")
        }
    }

    suspend fun maintenance(settings: CleanerSettingsUi): Long {
        if (state.value.scanning || state.value.executing) return 0L
        val ignored = historyStore.loadIgnoreEntries()
        val result = scanEngine.scanAll(settings,ignored)
        val recommended = result.items.filter { it.safety.defaultSelected && !it.isSystemTrimAction }
        val own = recommended.filter { it.packageName == context.packageName &&
            it.category == com.omniquest.app.ui.cleaner.UnifiedJunkCategory.QUEST_JUNK &&
            it.path.startsWith((context.externalCacheDir?.path ?: return@filter false)+"/") }
        val before = state.value
        if (!before.settings.autoSafeCacheMaintenance || own.isEmpty() || before.hasScannedOnce ||
            before.scanning || before.executing || before.clearingAppCache || !_state.compareAndSet(before,before.copy(executing=true)))
            return recommended.sumOf { it.sizeBytes }
        try {
            if (ruleRepository.activeRules().fingerprint() != result.ruleFingerprint ||
                historyStore.checkedIgnoreEntries() != ignored) return 0L
            val preview = planner.plan(own,result.itemMetadata,ignored,false,14,dryRun = true)
            if (preview.processedIds.size != own.size) return 0L
            val report = planner.plan(own,result.itemMetadata,ignored,false,14)
            val history = historyStore.loadHistory()
            _state.update { it.copy(history=history) }
            return recommended.filterNot { it.id in report.processedIds }.sumOf { it.sizeBytes }
        } finally { _state.update { it.copy(executing=false) } }
    }

    fun updateSettings(next: CleanerSettingsUi) {
        runCatching { CleanerMaintenanceJob.configure(context,next) }
        historyStore.saveSettings(next)
        if (next.changesScan(state.value.settings)) invalidateSnapshot()
        _state.update { it.copy(settings = next,aiMode = when {
            next.autoAiAnalyzeEnabled -> CleanerAiMode.AUTO_AFTER_SCAN
            it.aiMode == CleanerAiMode.AUTO_AFTER_SCAN -> CleanerAiMode.MANUAL
            else -> it.aiMode
        }) }
    }
}

internal fun shouldRetryEnhancedScan(
    initiallyConnected: Boolean,
    scannedWithAccess: Boolean,
    stillConnected: Boolean,
    accessChanges: Long,
    partial: Boolean
): Boolean = scannedWithAccess && stillConnected && partial &&
    accessChanges > (if (initiallyConnected) 0L else 1L)
