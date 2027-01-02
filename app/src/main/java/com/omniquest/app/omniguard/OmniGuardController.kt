package com.omniquest.app.omniguard

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.Build
import android.os.SystemClock
import com.omniquest.app.omniguard.daemon.OmniGuardDaemonClient
import com.omniquest.app.omniguard.daemon.WakeupStat
import com.omniquest.app.shizuku.ShizukuController
import com.omniquest.core.adb.QuestCommandGateway
import com.omniquest.core.model.AdbConnectionState
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.ConcurrentHashMap

/**
 * 后台管理 · OmniGuard 统一控制器（实现 BackgroundPolicyEngine）：
 * - App 进程仅负责 UI 状态聚合、配置下发与独立冻结工具；核心监听与自动压制运行在独立 shell UID 守护进程（omniquest_guard）中
 * - 名单制：仅管理用户加入「黑域名单」的应用，名单外绝不碰
 * - 开机/特权通道重连后自动恢复守护进程与持久限制，并在 EngineState 中诚实展示未运行原因
 */
internal class OmniGuardController(
    private val context: Context,
    private val scope: CoroutineScope,
    private val shizuku: ShizukuController,
    private val commandGateway: QuestCommandGateway
) : BackgroundPolicyEngine {

    private val store = OmniGuardStore(context)
    private val executor = OmniGuardShellExecutor(context, shizuku, commandGateway)
    private val opMutex = Mutex()
    private val refreshMutex = Mutex()

    private val _config = MutableStateFlow(store.loadConfig())
    val config: StateFlow<OmniGuardConfig> = _config.asStateFlow()

    private val _state = MutableStateFlow(
        EngineState(
            runState = EngineRunState.STOPPED,
            stopReason = initialStopReason(),
            managedCount = _config.value.entries.size
        )
    )
    override val state: StateFlow<EngineState> = _state.asStateFlow()

    private val _liveEvents = MutableSharedFlow<GuardEvent>(extraBufferCapacity = 64)
    override val events: Flow<GuardEvent> = _liveEvents.asSharedFlow()

    val eventLog: StateFlow<List<GuardEvent>> = store.events

    private val _apps = MutableStateFlow<List<GuardAppEntry>>(emptyList())
    val apps: StateFlow<List<GuardAppEntry>> = _apps.asStateFlow()

    private val _memory = MutableStateFlow(executor.readMemorySnapshot())
    val memory: StateFlow<MemorySnapshot> = _memory.asStateFlow()

    private val _dynamicSnapshot = MutableStateFlow(DynamicProtectionSnapshot())
    val dynamicSnapshot: StateFlow<DynamicProtectionSnapshot> = _dynamicSnapshot.asStateFlow()

    private val _isRefreshing = MutableStateFlow(false)
    val isRefreshing: StateFlow<Boolean> = _isRefreshing.asStateFlow()

    private val _refreshIssue = MutableStateFlow<String?>(null)
    val refreshIssue: StateFlow<String?> = _refreshIssue.asStateFlow()

    private val _isBusy = MutableStateFlow(false)
    val isBusy: StateFlow<Boolean> = _isBusy.asStateFlow()

    private val _lastBatchSummary = MutableStateFlow<GuardBatchSummary?>(null)
    val lastBatchSummary: StateFlow<GuardBatchSummary?> = _lastBatchSummary.asStateFlow()

    private val _foregroundPackage = MutableStateFlow("")
    val foregroundPackage: StateFlow<String> = _foregroundPackage.asStateFlow()

    private val wakeupStats = ConcurrentHashMap<String, WakeupStat>()
    private val thawedAt = ConcurrentHashMap<String, Long>()

    val isPrivilegedConnected: Boolean
        get() = executor.isPrivilegedConnected

    private val daemonClient = OmniGuardDaemonClient(
        context = context,
        runShell = { cmd, timeout -> executor.runShell(cmd, timeout) },
        isPrivilegedConnected = { executor.isPrivilegedConnected },
        onStateUpdate = { engineState, wakeups ->
            wakeupStats.clear()
            wakeupStats.putAll(wakeups)
            if (engineState.foregroundPackage.isNotBlank()) {
                _foregroundPackage.value = engineState.foregroundPackage
            }
            _state.value = engineState.copy(managedCount = _config.value.entries.size)
            _dynamicSnapshot.value = _dynamicSnapshot.value.copy(
                visible = ProbeResult(known = true, packages = engineState.visiblePackages, sampledAtMs = engineState.updatedAtMs)
            )
        },
        onLiveEvent = { event ->
            val labeled = if (event.appLabel.isBlank()) event.copy(appLabel = resolveLabel(event.packageName)) else event
            store.appendEvent(labeled)
            _liveEvents.tryEmit(labeled)
        }
    )

    private val packageReceiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context?, intent: Intent?) {
            if (intent?.action != Intent.ACTION_PACKAGE_REMOVED) return
            val replacing = intent.getBooleanExtra(Intent.EXTRA_REPLACING, false)
            val pkg = intent.data?.schemeSpecificPart?.trim().orEmpty()
            if (!replacing && OmniGuardSafetyGuard.isValidPackageName(pkg)) {
                scope.launch(Dispatchers.IO) { handlePackageRemoved(pkg) }
            }
        }
    }

    init {
        registerPackageReceiver()
        observePrivilegeAndReconnect()
    }

    private fun initialStopReason(): String = when {
        !executor.isPrivilegedConnected -> "特权通道未连接（请先授权 Shizuku 或本地 ADB）"
        !_config.value.enabled -> "后台管理未开启"
        else -> "等待连接 Shell 常驻引擎"
    }

    private fun registerPackageReceiver() {
        runCatching {
            val filter = IntentFilter(Intent.ACTION_PACKAGE_REMOVED).apply { addDataScheme("package") }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                context.registerReceiver(packageReceiver, filter, Context.RECEIVER_EXPORTED)
            } else {
                @Suppress("DEPRECATION")
                context.registerReceiver(packageReceiver, filter)
            }
        }
    }

    private fun observePrivilegeAndReconnect() {
        scope.launch(Dispatchers.IO) {
            combine(shizuku.status, commandGateway.connectionState) { s, a ->
                s.connected || a == AdbConnectionState.CONNECTED
            }.distinctUntilChanged().collect { connected ->
                if (connected) {
                    syncOrRestoreDaemon(startIfEnabled = _config.value.enabled)
                } else {
                    daemonClient.disconnectSubscriber()
                    _state.value = _state.value.copy(
                        runState = EngineRunState.STOPPED,
                        stopReason = "特权通道已断开（Shizuku / 本地 ADB 未连接）",
                        daemonPid = null,
                        eventStreamActive = false
                    )
                }
            }
        }
    }

    private suspend fun syncOrRestoreDaemon(startIfEnabled: Boolean) {
        if (!executor.isPrivilegedConnected) {
            _state.value = _state.value.copy(
                runState = EngineRunState.STOPPED,
                stopReason = "特权通道未连接（请先授权 Shizuku 或本地 ADB）",
                daemonPid = null
            )
            return
        }
        val cfg = _config.value
        val res = daemonClient.ensureConnectedAndRunning(
            scope = scope,
            startIfMissing = startIfEnabled,
            configToPush = cfg.takeIf { it.enabled || it.entries.isNotEmpty() }
        )
        if (res.isSuccess) {
            daemonClient.fetchEvents(200).getOrNull()?.let { list ->
                store.mergeDaemonEvents(list, ::resolveLabel)
            }
            refreshAllInternal()
        } else {
            _state.value = _state.value.copy(
                runState = EngineRunState.STOPPED,
                stopReason = if (!cfg.enabled) "后台管理未开启" else (res.exceptionOrNull()?.message ?: "守护进程未运行"),
                daemonPid = null,
                eventStreamActive = false
            )
        }
    }

    // region BackgroundPolicyEngine unified API

    override suspend fun enroll(
        pkg: String,
        mode: GuardMode,
        options: GuardEntry,
        confirmSoftOverride: Boolean
    ): GuardActionResult = withContext(Dispatchers.IO) {
        opMutex.withLock {
            val normalizedEntry = options.copy(mode = mode)
            val protection = inspectEnrollmentProtection(pkg)
            if (!protection.canEnroll) {
                return@withLock GuardActionResult(
                    pkg,
                    GuardOutcome.FAILED,
                    "不可加入黑域名单：${protection.hardReason?.label ?: "系统核心"}"
                )
            }
            val needsOverride = protection.softReasons.isNotEmpty() &&
                pkg !in _config.value.userOverrides &&
                !confirmSoftOverride
            if (needsOverride) {
                return@withLock GuardActionResult(
                    pkg,
                    GuardOutcome.SKIPPED,
                    "该应用属于软保护（${protection.softReasons.joinToString("、") { it.label }}），需要用户确认后才可加入"
                )
            }

            if (confirmSoftOverride && protection.softReasons.isNotEmpty()) {
                updateConfig { it.copy(userOverrides = it.userOverrides + pkg) }
            }

            if (!executor.isPrivilegedConnected) {
                return@withLock GuardActionResult(pkg, GuardOutcome.FAILED, "特权通道未连接，无法写入限制")
            }

            // Ensure daemon if enabled; prefer executing inside shell daemon so config + state stay unified
            val daemonRes = if (_state.value.isRunning) {
                daemonClient.enroll(pkg, normalizedEntry)
            } else {
                Result.failure(IllegalStateException("daemon not running"))
            }

            val result: GuardActionResult
            if (daemonRes.isSuccess) {
                val (actionRes, orig) = daemonRes.getOrThrow()
                result = actionRes
                if (actionRes.outcome.isSuccessOrSuppressed) {
                    updateConfig(pushToDaemon = false) { cfg ->
                        cfg.copy(
                            entries = cfg.entries + (pkg to normalizedEntry),
                            originalModes = if (orig != null && pkg !in cfg.originalModes) {
                                cfg.originalModes + (pkg to orig)
                            } else cfg.originalModes
                        )
                    }
                }
            } else {
                // Direct fallback via Shizuku/ADB shell when daemon is stopped
                var recordedOriginal: OriginalAppState? = null
                result = executor.withCommands(pkg) { commands ->
                    commands.applyPersistentRestrictions(
                        entry = normalizedEntry,
                        recordedOriginal = _config.value.originalModes[pkg],
                        onRecordOriginal = { recordedOriginal = it }
                    )
                }
                if (result.outcome.isSuccessOrSuppressed) {
                    updateConfig(pushToDaemon = true) { cfg ->
                        cfg.copy(
                            entries = cfg.entries + (pkg to normalizedEntry),
                            originalModes = if (recordedOriginal != null && pkg !in cfg.originalModes) {
                                cfg.originalModes + (pkg to recordedOriginal!!)
                            } else cfg.originalModes
                        )
                    }
                }
                recordLocalEvent(
                    packageName = pkg,
                    trigger = "加入黑域名单",
                    action = "写入持久限制 (${normalizedEntry.mode.label})",
                    outcome = result.outcome,
                    detail = result.detail
                )
            }

            patchAppsInPlace(setOf(pkg))
            result
        }
    }

    override suspend fun unenroll(pkg: String): GuardActionResult = withContext(Dispatchers.IO) {
        opMutex.withLock {
            if (!executor.isPrivilegedConnected) {
                updateConfig(pushToDaemon = false) { it.copy(entries = it.entries - pkg) }
                patchAppsInPlace(setOf(pkg))
                return@withLock GuardActionResult(pkg, GuardOutcome.FAILED, "特权通道未连接，仅从名单移除，请连接后一键还原限制")
            }

            val daemonRes = if (_state.value.isRunning) daemonClient.unenroll(pkg) else Result.failure(IllegalStateException())
            val result = if (daemonRes.isSuccess) {
                daemonRes.getOrThrow()
            } else {
                val r = executor.withCommands(pkg) { it.restoreOriginal(_config.value.originalModes[pkg]) }
                recordLocalEvent(pkg, "移出黑域名单", "还原原始限制", r.outcome, r.detail)
                r
            }

            updateConfig(pushToDaemon = !daemonRes.isSuccess) { cfg ->
                cfg.copy(
                    entries = cfg.entries - pkg,
                    originalModes = if (result.outcome != GuardOutcome.FAILED) cfg.originalModes - pkg else cfg.originalModes
                )
            }
            patchAppsInPlace(setOf(pkg))
            result
        }
    }

    override suspend fun enforceNow(
        pkgs: Set<String>,
        reason: String,
        launchTargetPackage: String?
    ): GuardBatchSummary = withContext(Dispatchers.IO) {
        opMutex.withLock {
            _isBusy.value = true
            try {
                val memBefore = executor.readMemorySnapshot()
                if (!executor.isPrivilegedConnected) {
                    return@withLock GuardBatchSummary(
                        trigger = reason,
                        processedCount = 0,
                        verifiedCount = 0,
                        skippedCount = pkgs.size,
                        failedCount = 0,
                        memBeforeKb = memBefore.availableKb,
                        memAfterKb = 0L,
                        timestampMs = System.currentTimeMillis(),
                        observationError = "特权通道未连接",
                        observationsComplete = false
                    ).also { _lastBatchSummary.value = it }
                }

                // 名单制：仅处理在黑域名单中的应用（除非显式指定了且通过硬保护校验的候选集）
                val validTargets = pkgs.filter { pkg ->
                    OmniGuardSafetyGuard.isValidPackageName(pkg) &&
                        inspectEnrollmentProtection(pkg).canEnroll
                }.toSet()

                val summary = if (_state.value.isRunning) {
                    daemonClient.enforceNow(validTargets, reason, launchTargetPackage, forceStop = true).getOrElse {
                        enforceDirectFallback(validTargets, reason, launchTargetPackage, memBefore.availableKb)
                    }
                } else {
                    enforceDirectFallback(validTargets, reason, launchTargetPackage, memBefore.availableKb)
                }

                _lastBatchSummary.value = summary
                refreshAllInternal()
                summary
            } finally {
                _isBusy.value = false
            }
        }
    }

    override suspend fun restoreAll(): GuardBatchSummary = withContext(Dispatchers.IO) {
        opMutex.withLock {
            _isBusy.value = true
            try {
                val memBefore = executor.readMemorySnapshot().availableKb
                if (!executor.isPrivilegedConnected) {
                    updateConfig(pushToDaemon = false) { it.copy(enabled = false) }
                    return@withLock GuardBatchSummary(
                        trigger = "一键还原",
                        processedCount = 0,
                        verifiedCount = 0,
                        skippedCount = 0,
                        failedCount = 0,
                        memBeforeKb = memBefore,
                        memAfterKb = 0L,
                        timestampMs = System.currentTimeMillis(),
                        observationError = "特权通道未连接，无法回写系统限制",
                        observationsComplete = false
                    ).also { _lastBatchSummary.value = it }
                }

                val summary = if (_state.value.isRunning) {
                    daemonClient.restoreAll().getOrElse { restoreAllDirectFallback(memBefore) }
                } else {
                    restoreAllDirectFallback(memBefore)
                }

                // Also unfreeze any apps frozen by the independent freeze tool
                val frozenToRestore = _config.value.frozenPackages.toList()
                for (pkg in frozenToRestore) {
                    val res = executor.executeFreeze(pkg, freeze = false)
                    if (res.outcome != GuardOutcome.FAILED) {
                        updateConfig(pushToDaemon = false) {
                            it.copy(frozenPackages = it.frozenPackages - pkg, pendingRefreeze = it.pendingRefreeze - pkg)
                        }
                    }
                    recordLocalEvent(pkg, "一键还原", "解除冻结", res.outcome, res.detail)
                }

                updateConfig(pushToDaemon = true) { cfg ->
                    cfg.copy(
                        enabled = false,
                        originalModes = if (summary.failedCount == 0) emptyMap() else cfg.originalModes
                    )
                }
                _lastBatchSummary.value = summary
                refreshAllInternal()
                summary
            } finally {
                _isBusy.value = false
            }
        }
    }

    // endregion

    // region Public Operations for UI & Callers

    suspend fun startEngine(): Result<EngineState> = withContext(Dispatchers.IO) {
        if (!executor.isPrivilegedConnected) {
            val err = "特权通道未连接（请先授权 Shizuku 或本地 ADB）"
            _state.value = _state.value.copy(runState = EngineRunState.STOPPED, stopReason = err)
            return@withContext Result.failure(IllegalStateException(err))
        }
        _state.value = _state.value.copy(runState = EngineRunState.STARTING, stopReason = null)
        updateConfig(pushToDaemon = false) { it.copy(enabled = true, onboardingCompleted = true) }
        val res = daemonClient.ensureConnectedAndRunning(
            scope = scope,
            startIfMissing = true,
            configToPush = _config.value
        )
        if (res.isFailure) {
            _state.value = _state.value.copy(
                runState = EngineRunState.STOPPED,
                stopReason = res.exceptionOrNull()?.message ?: "启动失败"
            )
        } else {
            daemonClient.fetchEvents(200).getOrNull()?.let { store.mergeDaemonEvents(it, ::resolveLabel) }
        }
        res
    }

    suspend fun stopEngine() = withContext(Dispatchers.IO) {
        updateConfig(pushToDaemon = true) { it.copy(enabled = false) }
        daemonClient.stopDaemon()
        _state.value = _state.value.copy(
            runState = EngineRunState.STOPPED,
            stopReason = "已手动停止后台管理引擎",
            daemonPid = null,
            eventStreamActive = false
        )
    }

    /** 批量一次性加入名单：保护检测只查一次，daemon 内 4 线程并发单 shell 写入，UI 一次性原子更新。 */
    suspend fun enrollBatch(
        pkgs: Set<String>,
        mode: GuardMode = GuardMode.FORCE_STOP,
        options: GuardEntry = GuardEntry(mode = mode),
        confirmSoftOverride: Boolean = false
    ): Set<String> = withContext(Dispatchers.IO) {
        if (pkgs.isEmpty() || !executor.isPrivilegedConnected) return@withContext emptySet()
        opMutex.withLock {
            _isBusy.value = true
            try {
                val entry = options.copy(mode = mode)
                val defaultIme = OmniGuardSafetyGuard.detectDefaultImePackage(context)
                val nonDefaultImes = OmniGuardSafetyGuard.detectNonDefaultEnabledImePackages(context, defaultIme)
                val enabledA11y = OmniGuardSafetyGuard.detectEnabledA11yPackages(context)
                val staticVpns = OmniGuardSafetyGuard.detectStaticVpnPackages(context)
                val pm = context.packageManager
                val overrides = _config.value.userOverrides

                val eligible = pkgs.filter { pkg ->
                    val info = runCatching {
                        pm.getApplicationInfo(pkg, PackageManager.MATCH_DISABLED_COMPONENTS)
                    }.getOrNull() ?: return@filter false
                    val isSystem = (info.flags and (ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP)) != 0
                    val isPersistent = (info.flags and ApplicationInfo.FLAG_PERSISTENT) != 0
                    val sharedUid = runCatching { pm.getPackagesForUid(info.uid)?.size ?: 1 }.getOrDefault(1) > 1
                    val prot = OmniGuardSafetyGuard.evaluateEnrollmentProtection(
                        packageName = pkg,
                        selfPackage = context.packageName,
                        uid = info.uid,
                        isPersistent = isPersistent,
                        isSystemApp = isSystem,
                        sharedUid = sharedUid,
                        defaultImePackage = defaultIme,
                        nonDefaultEnabledImes = nonDefaultImes,
                        enabledA11yPackages = enabledA11y,
                        staticVpnPackages = staticVpns
                    )
                    prot.canEnroll && (prot.softReasons.isEmpty() || pkg in overrides || confirmSoftOverride)
                }.toSet()

                if (eligible.isEmpty()) return@withLock emptySet()

                val daemonBatch = if (_state.value.isRunning) {
                    daemonClient.enrollBatch(eligible, entry)
                } else {
                    Result.failure(IllegalStateException("daemon not running"))
                }

                val enrolled: Set<String>
                val newOriginals: Map<String, OriginalAppState>
                if (daemonBatch.isSuccess) {
                    val pair = daemonBatch.getOrThrow()
                    enrolled = pair.first
                    newOriginals = pair.second
                } else {
                    // Fallback when daemon is not running: run concurrently on IO dispatcher
                    val origMap = ConcurrentHashMap<String, OriginalAppState>()
                    val okSet = ConcurrentHashMap.newKeySet<String>()
                    coroutineScope {
                        eligible.map { pkg ->
                            async(Dispatchers.IO) {
                                var rec: OriginalAppState? = null
                                val r = executor.withCommands(pkg) { cmds ->
                                    cmds.applyPersistentRestrictions(entry, _config.value.originalModes[pkg]) { rec = it }
                                }
                                if (r.outcome.isSuccessOrSuppressed) {
                                    okSet += pkg
                                    rec?.let { origMap[pkg] = it }
                                }
                            }
                        }.awaitAll()
                    }
                    enrolled = okSet.toSet()
                    newOriginals = origMap.toMap()
                }

                if (enrolled.isNotEmpty()) {
                    updateConfig(pushToDaemon = daemonBatch.isFailure) { cfg ->
                        cfg.copy(
                            entries = cfg.entries + enrolled.associateWith { entry },
                            originalModes = cfg.originalModes + newOriginals.filterKeys { it !in cfg.originalModes },
                            userOverrides = if (confirmSoftOverride) cfg.userOverrides + enrolled else cfg.userOverrides
                        )
                    }
                    patchAppsInPlace(enrolled)
                }
                enrolled
            } finally {
                _isBusy.value = false
            }
        }
    }

    /** 立即就地同步受影响包名的列表状态，避免每次增删都全量重扫 150+ 已安装应用导致卡顿与逐条跳动。 */
    private fun patchAppsInPlace(affected: Set<String>) {
        val cfg = _config.value
        val current = _apps.value
        if (current.isEmpty()) return
        _apps.value = current.map { app ->
            if (app.packageName !in affected) app
            else {
                val e = cfg.entries[app.packageName]
                app.copy(
                    isManaged = !app.isHardProtected && e != null,
                    entry = e,
                    hasUserOverride = app.packageName in cfg.userOverrides
                )
            }
        }.sortedWith(
            compareByDescending<GuardAppEntry> { it.isManaged }
                .thenByDescending { it.wakeupCount }
                .thenByDescending { it.rssKb ?: -1L }
                .thenBy { it.label.lowercase() }
        )
    }

    suspend fun completeOnboarding(selectedPackages: Set<String>, defaultMode: GuardMode): GuardBatchSummary =
        withContext(Dispatchers.IO) {
            val memBefore = executor.readMemorySnapshot().availableKb
            updateConfig(pushToDaemon = false) { it.copy(onboardingCompleted = true, enabled = true) }
            if (executor.isPrivilegedConnected) {
                startEngine()
            }
            val enrolled = enrollBatch(selectedPackages, defaultMode, GuardEntry(mode = defaultMode))
            val failed = (selectedPackages.size - enrolled.size).coerceAtLeast(0)
            val memAfter = executor.readMemorySnapshot().availableKb
            GuardBatchSummary(
                trigger = "首次启用向导",
                processedCount = enrolled.size + failed,
                verifiedCount = enrolled.size,
                skippedCount = 0,
                failedCount = failed,
                memBeforeKb = memBefore,
                memAfterKb = memAfter,
                timestampMs = System.currentTimeMillis(),
                enrolledPackages = enrolled
            ).also { _lastBatchSummary.value = it }
        }

    suspend fun updateEntry(pkg: String, transform: (GuardEntry) -> GuardEntry): GuardActionResult {
        val current = _config.value.entries[pkg] ?: GuardEntry()
        val updated = transform(current)
        return enroll(pkg, updated.mode, updated, confirmSoftOverride = pkg in _config.value.userOverrides)
    }

    @Synchronized
    fun updateConfig(pushToDaemon: Boolean = true, transform: (OmniGuardConfig) -> OmniGuardConfig) {
        val next = transform(_config.value)
        if (next == _config.value) return
        _config.value = next
        store.saveConfig(next)
        _state.value = _state.value.copy(
            managedCount = next.entries.size,
            stopReason = if (_state.value.isRunning) null else if (!next.enabled) "后台管理未开启" else _state.value.stopReason
        )
        if (pushToDaemon && _state.value.isRunning) {
            scope.launch(Dispatchers.IO) { daemonClient.pushConfig(next) }
        }
    }

    /** 供 OmniBoost 启动大型 VR 游戏前调用：只清理名单内后台，并严格保护即将启动的目标游戏。 */
    suspend fun enforceForLaunch(targetPackage: String?): GuardBatchSummary {
        val targets = _config.value.entries.keys
            .filter { it != targetPackage }
            .toSet()
        return enforceNow(targets, reason = "游戏启动前清理", launchTargetPackage = targetPackage)
    }

    /** 供按键映射 / SmartCare / 总览调用：一键清理当前名单内的后台应用。 */
    suspend fun cleanManagedNow(source: String = "manual", subset: Set<String>? = null): GuardBatchSummary {
        val managed = _config.value.entries.keys
        val targets = if (subset != null) managed.intersect(subset) else managed
        val reason = when (source) {
            "keymapper" -> "按键映射一键清理"
            "overview" -> "智能总览一键清理"
            else -> "手动一键清理"
        }
        return enforceNow(targets, reason = reason)
    }

    /** 供 SmartCare 批量纳管并清理推荐应用。 */
    suspend fun enrollAndEnforce(approved: Set<String>, mode: GuardMode = GuardMode.FORCE_STOP): GuardBatchSummary =
        withContext(Dispatchers.IO) {
            val memBefore = executor.readMemorySnapshot().availableKb
            val enrolled = enrollBatch(approved, mode, GuardEntry(mode = mode))
            val failed = (approved.size - enrolled.size).coerceAtLeast(0)
            val enforced = if (enrolled.isNotEmpty()) {
                enforceNow(enrolled, reason = "智能优化纳管并清理")
            } else null
            val memAfter = executor.readMemorySnapshot().availableKb
            GuardBatchSummary(
                trigger = "智能优化",
                processedCount = enrolled.size + failed,
                verifiedCount = enforced?.verifiedCount ?: enrolled.size,
                skippedCount = enforced?.skippedCount ?: 0,
                failedCount = failed + (enforced?.failedCount ?: 0),
                restartedCount = enforced?.restartedCount ?: 0,
                memBeforeKb = memBefore,
                memAfterKb = memAfter,
                timestampMs = System.currentTimeMillis(),
                enrolledPackages = enrolled,
                hibernatedPackages = enforced?.hibernatedPackages.orEmpty()
            ).also { _lastBatchSummary.value = it }
        }

    /** 独立「应用冻结」工具操作（与待机/强停解耦）。 */
    suspend fun setAppFrozen(pkg: String, freeze: Boolean): GuardActionResult = withContext(Dispatchers.IO) {
        opMutex.withLock {
            val prot = inspectEnrollmentProtection(pkg)
            if (freeze && !prot.canEnroll) {
                return@withLock GuardActionResult(pkg, GuardOutcome.FAILED, "硬保护应用不可冻结")
            }
            val res = executor.executeFreeze(pkg, freeze)
            if (res.outcome != GuardOutcome.FAILED) {
                updateConfig(pushToDaemon = false) { cfg ->
                    if (freeze) cfg.copy(frozenPackages = cfg.frozenPackages + pkg, pendingRefreeze = cfg.pendingRefreeze - pkg)
                    else cfg.copy(frozenPackages = cfg.frozenPackages - pkg, pendingRefreeze = cfg.pendingRefreeze - pkg)
                }
            }
            recordLocalEvent(pkg, "应用冻结工具", if (freeze) "冻结应用" else "解冻应用", res.outcome, res.detail)
            refreshAllInternal()
            res
        }
    }

    suspend fun thawAndLaunch(pkg: String): String = withContext(Dispatchers.IO) {
        val status = executor.freezeStatus(pkg) ?: return@withContext "无法读取应用状态"
        if (status.frozen) {
            val res = setAppFrozen(pkg, freeze = false)
            if (res.outcome == GuardOutcome.FAILED) return@withContext res.detail
            thawedAt[pkg] = SystemClock.elapsedRealtime()
            updateConfig(pushToDaemon = false) { it.copy(pendingRefreeze = it.pendingRefreeze + pkg) }
        }
        val opened = withContext(Dispatchers.Main) {
            runCatching {
                val intent = checkNotNull(context.packageManager.getLaunchIntentForPackage(pkg))
                context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }.isSuccess
        }
        if (opened) "已启动应用" else "启动失败"
    }

    suspend fun safeNow(pkg: String): Boolean = withContext(Dispatchers.IO) {
        val prot = inspectEnrollmentProtection(pkg)
        if (!prot.canEnroll) return@withContext false
        val dynamic = executor.probeDynamicProtections(includeHeavy = true)
        val decision = OmniGuardSafetyGuard.evaluateDynamicDecision(
            packageName = pkg,
            entry = _config.value.entries[pkg] ?: GuardEntry(),
            dynamic = dynamic,
            foregroundPackage = _foregroundPackage.value,
            isStaticVpnApp = GuardProtectionReason.VPN_SERVICE in prot.softReasons
        )
        decision.allowForceStop
    }

    suspend fun safeThirdPartyApps(): List<GuardAppEntry> {
        refreshAndAwait()
        return _apps.value.filter {
            !it.isSystemApp && !it.isHardProtected && !it.isSoftProtected &&
                !it.isDynamicProtected && !it.isFrozen
        }
    }

    suspend fun inspectAppDetail(packageName: String): GuardAppLiveDetail = withContext(Dispatchers.IO) {
        val detail = executor.inspectAppDetail(packageName)
        _apps.value = _apps.value.map {
            if (it.packageName == packageName) it.copy(isIdle = detail.isIdle, isFrozen = detail.isFrozen) else it
        }
        detail
    }

    fun onForegroundPackageChanged(packageName: String) {
        val next = packageName.trim()
        if (next.isNotBlank() && next != _foregroundPackage.value) {
            _foregroundPackage.value = next
        }
    }

    fun refreshMemoryNow() {
        val mem = executor.readMemorySnapshot()
        if (mem.totalKb > 0L) _memory.value = mem
    }

    fun refreshAll() {
        scope.launch(Dispatchers.IO) { refreshAllInternal() }
    }

    suspend fun refreshAndAwait() = withContext(Dispatchers.IO) { refreshAllInternal() }

    suspend fun refreshRuntimeLive() {
        if (_isBusy.value || _isRefreshing.value) return
        refreshAllInternal()
    }

    fun clearLogs() {
        store.clearEvents()
        scope.launch(Dispatchers.IO) { daemonClient.clearEvents() }
    }

    // endregion

    // region Internal Helpers

    private suspend fun enforceDirectFallback(
        pkgs: Set<String>,
        reason: String,
        launchTargetPackage: String?,
        memBeforeKb: Long
    ): GuardBatchSummary {
        val dynamic = executor.probeDynamicProtections(includeHeavy = true, forceRefresh = true)
        _dynamicSnapshot.value = dynamic
        val cfg = _config.value
        val staticVpns = OmniGuardSafetyGuard.detectStaticVpnPackages(context)

        var processed = 0
        var verified = 0
        var skipped = 0
        var failed = 0
        var restarted = 0
        val stopped = mutableSetOf<String>()

        for (pkg in pkgs) {
            val entry = cfg.entries[pkg] ?: GuardEntry(mode = GuardMode.FORCE_STOP)
            val decision = OmniGuardSafetyGuard.evaluateDynamicDecision(
                packageName = pkg,
                entry = entry,
                dynamic = dynamic,
                foregroundPackage = _foregroundPackage.value,
                launchTargetPackage = launchTargetPackage,
                isStaticVpnApp = pkg in staticVpns
            )
            val res = when {
                decision.allowForceStop && entry.mode == GuardMode.FORCE_STOP ->
                    executor.withCommands(pkg) { it.applyForceStop() }
                decision.allowStandby ->
                    executor.withCommands(pkg) { it.applyStandby() }
                else ->
                    GuardActionResult(pkg, GuardOutcome.SKIPPED, decision.detail.ifBlank { decision.reason.label })
            }
            when (res.outcome) {
                GuardOutcome.SKIPPED -> skipped++
                GuardOutcome.STOPPED, GuardOutcome.RESTRICTED -> {
                    processed++; verified++; stopped += pkg
                }
                GuardOutcome.RESTARTED_BY -> {
                    processed++; restarted++; stopped += pkg
                }
                GuardOutcome.FAILED -> {
                    processed++; failed++
                }
            }
            recordLocalEvent(pkg, reason, entry.mode.label, res.outcome, res.detail)
        }
        val memAfter = executor.readMemorySnapshot().availableKb
        return GuardBatchSummary(
            trigger = reason,
            processedCount = processed,
            verifiedCount = verified,
            skippedCount = skipped,
            failedCount = failed,
            restartedCount = restarted,
            memBeforeKb = memBeforeKb,
            memAfterKb = memAfter,
            timestampMs = System.currentTimeMillis(),
            hibernatedPackages = stopped
        )
    }

    private suspend fun restoreAllDirectFallback(memBeforeKb: Long): GuardBatchSummary {
        val cfg = _config.value
        val targets = (cfg.entries.keys + cfg.originalModes.keys).toSet()
        var verified = 0
        var failed = 0
        for (pkg in targets) {
            val res = executor.withCommands(pkg) { it.restoreOriginal(cfg.originalModes[pkg]) }
            if (res.outcome != GuardOutcome.FAILED) verified++ else failed++
            recordLocalEvent(pkg, "一键还原", "恢复后台权限与分组", res.outcome, res.detail)
        }
        val memAfter = executor.readMemorySnapshot().availableKb
        return GuardBatchSummary(
            trigger = "一键还原",
            processedCount = targets.size,
            verifiedCount = verified,
            skippedCount = 0,
            failedCount = failed,
            memBeforeKb = memBeforeKb,
            memAfterKb = memAfter,
            timestampMs = System.currentTimeMillis()
        )
    }

    private suspend fun refreshAllInternal() = refreshMutex.withLock {
        _isRefreshing.value = true
        val issues = mutableListOf<String>()
        try {
            val mem = executor.readMemorySnapshot()
            if (mem.totalKb > 0L) _memory.value = mem else issues += "无法读取内存信息"

            if (executor.isPrivilegedConnected && !_state.value.isRunning) {
                // Opportunistically attach if daemon is already alive (e.g. survived app restart)
                val attach = daemonClient.ensureConnectedAndRunning(
                    scope = scope,
                    startIfMissing = false,
                    configToPush = null
                )
                if (attach.isSuccess) {
                    daemonClient.fetchEvents(200).getOrNull()?.let { store.mergeDaemonEvents(it, ::resolveLabel) }
                }
            }

            // Lightweight visible probe only (heavy audio/vpn/projection are called on-demand before force-stop)
            val dynamic = executor.probeDynamicProtections(includeHeavy = false)
            _dynamicSnapshot.value = dynamic

            val rssMap = if (executor.isPrivilegedConnected) {
                executor.sampleProcessRssKb().getOrNull().also {
                    if (it == null) issues += "无法读取进程列表"
                }
            } else {
                issues += "特权通道未连接"
                null
            }

            val pm = context.packageManager
            val installed = runCatching {
                pm.getInstalledApplications(PackageManager.MATCH_UNINSTALLED_PACKAGES)
            }.getOrNull()?.filter { (it.flags and ApplicationInfo.FLAG_INSTALLED) != 0 }.orEmpty()

            if (installed.isEmpty()) {
                issues += "无法读取已安装应用列表"
            } else {
                val cfg = _config.value
                val defaultIme = OmniGuardSafetyGuard.detectDefaultImePackage(context)
                val nonDefaultImes = OmniGuardSafetyGuard.detectNonDefaultEnabledImePackages(context, defaultIme)
                val enabledA11y = OmniGuardSafetyGuard.detectEnabledA11yPackages(context)
                val staticVpns = OmniGuardSafetyGuard.detectStaticVpnPackages(context)
                val fg = _foregroundPackage.value
                val visible = _state.value.visiblePackages + dynamic.visiblePackages
                val backoff = _state.value.backoffPackages

                val entries = installed.map { info ->
                    val pkg = info.packageName
                    val isSystem = (info.flags and (ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP)) != 0
                    val isPersistent = (info.flags and ApplicationInfo.FLAG_PERSISTENT) != 0
                    val uidPkgs = runCatching { pm.getPackagesForUid(info.uid)?.toList().orEmpty() }.getOrDefault(listOf(pkg))
                    val sharedUid = uidPkgs.size > 1
                    val label = runCatching { pm.getApplicationLabel(info).toString() }.getOrDefault(pkg)
                    val rss = rssMap?.let { it[pkg] ?: 0L }
                    val isFrozen = !info.enabled || (info.flags and ApplicationInfo.FLAG_SUSPENDED) != 0

                    val enrollment = OmniGuardSafetyGuard.evaluateEnrollmentProtection(
                        packageName = pkg,
                        selfPackage = context.packageName,
                        uid = info.uid,
                        isPersistent = isPersistent,
                        isSystemApp = isSystem,
                        sharedUid = sharedUid,
                        defaultImePackage = defaultIme,
                        nonDefaultEnabledImes = nonDefaultImes,
                        enabledA11yPackages = enabledA11y,
                        staticVpnPackages = staticVpns
                    )
                    val isFgOrVisible = (fg.isNotBlank() && pkg == fg) || pkg in visible
                    val dynamicReason = when {
                        fg.isNotBlank() && pkg == fg -> GuardProtectionReason.FOREGROUND
                        pkg in visible -> GuardProtectionReason.VISIBLE_PANEL
                        pkg in dynamic.activeVpnPackages -> GuardProtectionReason.ACTIVE_VPN
                        pkg in dynamic.activeCastOrRecordPackages -> GuardProtectionReason.ACTIVE_CAST_RECORD
                        pkg in dynamic.playingAudioPackages -> GuardProtectionReason.PLAYING_AUDIO
                        else -> GuardProtectionReason.NONE
                    }
                    val primaryReason = when {
                        enrollment.hardReason != null -> enrollment.hardReason
                        dynamicReason != GuardProtectionReason.NONE -> dynamicReason
                        enrollment.softReasons.isNotEmpty() && pkg !in cfg.userOverrides -> enrollment.softReasons.first()
                        else -> GuardProtectionReason.NONE
                    }
                    val wStat = wakeupStats[pkg]
                    val guardEntry = cfg.entries[pkg]

                    GuardAppEntry(
                        packageName = pkg,
                        label = label,
                        isSystemApp = isSystem,
                        uid = info.uid,
                        isPersistent = isPersistent,
                        sharedUid = sharedUid,
                        sharedUidPackages = uidPkgs.filter { it != pkg },
                        isFrozen = isFrozen,
                        rssKb = rss,
                        isRunning = (rss ?: 0L) > 0L,
                        isIdle = null,
                        isForegroundOrVisible = isFgOrVisible,
                        isManaged = enrollment.canEnroll && guardEntry != null,
                        entry = guardEntry,
                        protectionReason = primaryReason,
                        softProtectionReasons = enrollment.softReasons,
                        hasUserOverride = pkg in cfg.userOverrides,
                        wakeupCount = wStat?.count ?: 0,
                        lastWakeupCaller = wStat?.caller,
                        inBackoff = pkg in backoff,
                        isGame = !isSystem && isGame(info)
                    )
                }.sortedWith(
                    compareByDescending<GuardAppEntry> { it.isManaged }
                        .thenByDescending { it.wakeupCount }
                        .thenByDescending { it.rssKb ?: -1L }
                        .thenBy { it.label.lowercase() }
                )
                _apps.value = entries
            }
            _refreshIssue.value = issues.distinct().takeIf { it.isNotEmpty() }?.joinToString("；")
        } finally {
            _isRefreshing.value = false
        }
    }

    private fun inspectEnrollmentProtection(pkg: String): OmniGuardSafetyGuard.EnrollmentProtection {
        val pm = context.packageManager
        val info = runCatching {
            pm.getApplicationInfo(pkg, PackageManager.MATCH_DISABLED_COMPONENTS)
        }.getOrNull()
        val isSystem = info != null &&
            (info.flags and (ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP)) != 0
        val isPersistent = info != null && (info.flags and ApplicationInfo.FLAG_PERSISTENT) != 0
        val uid = info?.uid ?: 10000
        val sharedUid = info != null && runCatching { pm.getPackagesForUid(uid)?.size ?: 1 }.getOrDefault(1) > 1
        val defaultIme = OmniGuardSafetyGuard.detectDefaultImePackage(context)
        return OmniGuardSafetyGuard.evaluateEnrollmentProtection(
            packageName = pkg,
            selfPackage = context.packageName,
            uid = uid,
            isPersistent = isPersistent,
            isSystemApp = isSystem,
            sharedUid = sharedUid,
            defaultImePackage = defaultIme,
            nonDefaultEnabledImes = OmniGuardSafetyGuard.detectNonDefaultEnabledImePackages(context, defaultIme),
            enabledA11yPackages = OmniGuardSafetyGuard.detectEnabledA11yPackages(context),
            staticVpnPackages = OmniGuardSafetyGuard.detectStaticVpnPackages(context)
        )
    }

    private fun isGame(info: ApplicationInfo): Boolean =
        info.category == ApplicationInfo.CATEGORY_GAME ||
            (info.flags and ApplicationInfo.FLAG_IS_GAME) != 0 ||
            runCatching {
                context.packageManager.queryIntentActivities(
                    Intent(Intent.ACTION_MAIN).addCategory("com.oculus.intent.category.VR").setPackage(info.packageName),
                    0
                ).isNotEmpty()
            }.getOrDefault(false)

    private fun handlePackageRemoved(pkg: String) {
        wakeupStats.remove(pkg)
        updateConfig(pushToDaemon = true) { cfg ->
            cfg.copy(
                entries = cfg.entries - pkg,
                originalModes = cfg.originalModes - pkg,
                userOverrides = cfg.userOverrides - pkg,
                frozenPackages = cfg.frozenPackages - pkg,
                pendingRefreeze = cfg.pendingRefreeze - pkg
            )
        }
    }

    private fun recordLocalEvent(
        packageName: String,
        trigger: String,
        action: String,
        outcome: GuardOutcome,
        detail: String
    ) {
        val ev = GuardEvent(
            id = 0L,
            timestampMs = System.currentTimeMillis(),
            packageName = packageName,
            appLabel = resolveLabel(packageName),
            trigger = trigger,
            action = action,
            outcome = outcome,
            detail = detail
        )
        store.appendEvent(ev)
        _liveEvents.tryEmit(ev)
    }

    private fun resolveLabel(pkg: String): String =
        _apps.value.firstOrNull { it.packageName == pkg }?.label
            ?: runCatching {
                val info = context.packageManager.getApplicationInfo(pkg, 0)
                context.packageManager.getApplicationLabel(info).toString()
            }.getOrDefault(pkg)
}
