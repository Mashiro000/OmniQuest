package com.omniquest.app.omniguard

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.Build
import android.os.SystemClock
import com.omniquest.app.shizuku.ShizukuController
import com.omniquest.core.adb.QuestCommandGateway
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap

/**
 * OmniGuard · 智域守护核心控制器（融合 黑域 Brevent + 绿色守护 Greenify 机制）：
 * - 黑域式自适应：新装第三方应用自动纳管、卸载自动移除；退后台后按单调时钟自动待机与可选强停
 * - 绿色守护式息屏休眠：头显摘下息屏延迟后自动批量休眠后台，亮屏即取消
 * - 6 重安全护栏：系统核心/输入法/无障碍/静态&动态 VPN/多窗口可见面板/音频播放/投屏/用户保护
 * - 支持仅预览（Dry-Run）模式、一键休眠、一键还原所有待机与 AppOps 限制
 */
internal class OmniGuardController(
    private val context: Context,
    private val scope: CoroutineScope,
    private val shizuku: ShizukuController,
    private val commandGateway: QuestCommandGateway
) {
    private val store = OmniGuardStore(context)
    private val executor = OmniGuardShellExecutor(context, shizuku, commandGateway)
    private val batchMutex = Mutex()
    private val refreshMutex = Mutex()

    private val _config = MutableStateFlow(store.loadConfig())
    val config: StateFlow<OmniGuardConfig> = _config.asStateFlow()

    private val _apps = MutableStateFlow<List<GuardAppEntry>>(emptyList())
    val apps: StateFlow<List<GuardAppEntry>> = _apps.asStateFlow()

    private val _memory = MutableStateFlow(executor.readMemorySnapshot())
    val memory: StateFlow<MemorySnapshot> = _memory.asStateFlow()

    private val _dynamicSnapshot = MutableStateFlow(DynamicProtectionSnapshot())
    val dynamicSnapshot: StateFlow<DynamicProtectionSnapshot> = _dynamicSnapshot.asStateFlow()

    private val _isRefreshing = MutableStateFlow(false)
    val isRefreshing: StateFlow<Boolean> = _isRefreshing.asStateFlow()

    private val _refreshIssue = MutableStateFlow<String?>(null)
    /** Why the latest guard snapshot is incomplete; null means every required sample succeeded. */
    val refreshIssue: StateFlow<String?> = _refreshIssue.asStateFlow()

    private val _isBusy = MutableStateFlow(false)
    val isBusy: StateFlow<Boolean> = _isBusy.asStateFlow()

    private val _lastBatchSummary = MutableStateFlow<GuardBatchSummary?>(null)
    val lastBatchSummary: StateFlow<GuardBatchSummary?> = _lastBatchSummary.asStateFlow()

    private val _foregroundPackage = MutableStateFlow("")
    val foregroundPackage: StateFlow<String> = _foregroundPackage.asStateFlow()

    val logs: StateFlow<List<GuardActionLogItem>> = store.logs

    val isPrivilegedConnected: Boolean
        get() = executor.isPrivilegedConnected

    // 单调时钟记录每个包退到后台的时间点（elapsedRealtime）
    private val backgroundSinceElapsed = ConcurrentHashMap<String, Long>()
    private val standbyAppliedInSession = ConcurrentHashMap.newKeySet<String>()
    private val hibernateAppliedInSession = ConcurrentHashMap.newKeySet<String>()
    private val pendingCloseWindowJobs = ConcurrentHashMap<String, Job>()
    @Volatile
    private var lastVisiblePackages: Set<String> = emptySet()

    private var screenOffJob: Job? = null
    private var autoLoopJob: Job? = null
    private var lowMemStreakSeconds = 0
    private var lastLowMemTriggerElapsed = 0L

    private val systemReceiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context?, intent: Intent?) {
            val action = intent?.action ?: return
            when (action) {
                Intent.ACTION_PACKAGE_ADDED -> {
                    val replacing = intent.getBooleanExtra(Intent.EXTRA_REPLACING, false)
                    val pkg = intent.data?.schemeSpecificPart?.trim().orEmpty()
                    if (!replacing && OmniGuardSafetyGuard.isValidPackageName(pkg)) {
                        scope.launch(Dispatchers.IO) { handlePackageAdded(pkg) }
                    }
                }
                Intent.ACTION_PACKAGE_REMOVED -> {
                    val replacing = intent.getBooleanExtra(Intent.EXTRA_REPLACING, false)
                    val pkg = intent.data?.schemeSpecificPart?.trim().orEmpty()
                    if (!replacing && OmniGuardSafetyGuard.isValidPackageName(pkg)) {
                        scope.launch(Dispatchers.IO) { handlePackageRemoved(pkg) }
                    }
                }
                Intent.ACTION_SCREEN_OFF -> handleScreenOff()
                Intent.ACTION_SCREEN_ON -> handleScreenOn()
            }
        }
    }

    init {
        registerReceivers()
        startAutoLoop()
    }

    private fun registerReceivers() {
        runCatching {
            val pkgFilter = IntentFilter().apply {
                addAction(Intent.ACTION_PACKAGE_ADDED)
                addAction(Intent.ACTION_PACKAGE_REMOVED)
                addDataScheme("package")
            }
            val screenFilter = IntentFilter().apply {
                addAction(Intent.ACTION_SCREEN_OFF)
                addAction(Intent.ACTION_SCREEN_ON)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                context.registerReceiver(systemReceiver, pkgFilter, Context.RECEIVER_EXPORTED)
                context.registerReceiver(systemReceiver, screenFilter, Context.RECEIVER_EXPORTED)
            } else {
                @Suppress("DEPRECATION")
                context.registerReceiver(systemReceiver, pkgFilter)
                @Suppress("DEPRECATION")
                context.registerReceiver(systemReceiver, screenFilter)
            }
        }
    }

    fun applyPreset(preset: GuardPreset) {
        updateConfig { preset.applyTo(it) }
        standbyAppliedInSession.clear()
        hibernateAppliedInSession.clear()
        refreshAll()
    }

    suspend fun safeThirdPartyApps(): List<GuardAppEntry> {
        refreshAndAwait()
        check(_refreshIssue.value == null && _dynamicSnapshot.value.probeSucceeded) {
            _refreshIssue.value ?: "无法核验动态保护状态"
        }
        return _apps.value.filter { !it.isSystemApp && !it.isProtected && !it.isFrozen &&
            !it.isStaticVpn && it.packageName !in _config.value.userProtectedPackages &&
            it.packageName != _foregroundPackage.value }
    }

    private val ApplicationInfo.systemPackage: Boolean
        get() = flags and (ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0

    private fun eligibleInfo(pkg: String): ApplicationInfo? = runCatching {
        val pm = context.packageManager
        val pi = pm.getPackageInfo(pkg, PackageManager.GET_SERVICES or PackageManager.MATCH_DISABLED_COMPONENTS)
        if (pi.services.orEmpty().any { it.permission == "android.permission.BIND_VPN_SERVICE" }) return null
        pi.applicationInfo?.takeIf { info ->
            OmniGuardSafetyGuard.supportsGuard(pkg, context.packageName, info.systemPackage) &&
                (info.systemPackage || (info.uid % 100000 >= 10000 && info.flags and ApplicationInfo.FLAG_PERSISTENT == 0 &&
                    pm.getPackagesForUid(info.uid)?.singleOrNull() == pkg))
        }
    }.getOrNull()

    internal suspend fun safeNow(pkg: String, target: String? = null): Boolean =
        safeForAction(pkg, target, null)

    private suspend fun safeForAction(pkg: String, target: String?, action: String?): Boolean {
        if (!OmniGuardSafetyGuard.isValidPackageName(pkg)) return false
        val info = eligibleInfo(pkg) ?: return false
        if (info.systemPackage && (action == null || !_config.value.allowsSystemAction(pkg, action))) return false
        if (info.systemPackage && action != "standby" &&
            context.packageManager.getPackagesForUid(info.uid)?.singleOrNull() != pkg) return false
        if (!info.enabled || info.flags and ApplicationInfo.FLAG_SUSPENDED != 0) return false
        val dynamic = executor.probeDynamicProtections()
        _dynamicSnapshot.value = dynamic
        return dynamic.probeSucceeded && OmniGuardSafetyGuard.evaluateProtection(
            pkg, context.packageName, OmniGuardSafetyGuard.detectActiveImePackages(context),
            OmniGuardSafetyGuard.detectEnabledA11yPackages(context), OmniGuardSafetyGuard.detectStaticVpnPackages(context),
            emptySet(), _config.value.userProtectedPackages, dynamic, _foregroundPackage.value, target, systemPackage = info.systemPackage
        ) == GuardProtectionReason.NONE
    }

    private suspend fun act(pkg: String, action: String, target: String? = null, automatic: Boolean = false): ShellActionResult {
        val restoring = action in setOf("unstandby", "restore_bg", "unfreeze")
        if (!restoring && _config.value.dryRunOnly) return ShellActionResult(GuardActionOutcome.DRY_RUN, "仅预览，未更改应用状态")
        if (action == "unfreeze" && pkg !in _config.value.frozenPackages)
            return ShellActionResult(GuardActionOutcome.SKIPPED, "仅解冻由后台守护冻结的应用")
        val info = eligibleInfo(pkg) ?: return ShellActionResult(GuardActionOutcome.SKIPPED, "目标受保护或无法核实")
        if (info.systemPackage && !restoring && !_config.value.allowsSystemAction(pkg, action))
            return ShellActionResult(GuardActionOutcome.SKIPPED, "系统应用仅允许手动选择的策略")
        if (info.systemPackage && restoring && when (action) {
                "unstandby" -> pkg !in _config.value.standbyPackages
                "restore_bg" -> pkg !in _config.value.restrictedBgTrackedPackages
                else -> true
            }) return ShellActionResult(GuardActionOutcome.SKIPPED, "没有可恢复的系统应用记录")
        var tracked = false
        if (action == "freeze" && eligibleInfo(pkg)?.let(::isGame) != false)
            return ShellActionResult(GuardActionOutcome.SKIPPED, "仅允许冻结第三方 2D 应用")
        val result = executor.perform(pkg, action, info.systemPackage, _config.value.originalModes[pkg].orEmpty(), { modes ->
            updateConfig {
                if (pkg in it.originalModes || pkg in it.restrictedBgTrackedPackages) it
                else it.copy(originalModes = it.originalModes + (pkg to modes))
            }
            trackRestrictedBg(pkg)
        }) {
            val safe = if (restoring) eligibleInfo(pkg) != null else safeForAction(pkg, target, action) &&
                (!info.systemPackage || _config.value.allowsSystemAction(pkg, action)) &&
                !_config.value.dryRunOnly && (!automatic || _config.value.autoEnabled)
            if (safe && !tracked && action == "freeze" && executor.status(pkg)?.frozen != false)
                return@perform false
            if (safe && !tracked) {
                // Keep recovery information even if a later verification fails or the caller is cancelled.
                when (action) {
                    "standby" -> updateConfig { it.copy(standbyPackages = it.standbyPackages + pkg) }
                    "freeze" -> updateConfig { it.copy(frozenPackages = it.frozenPackages + pkg) }
                }
                tracked = true
            }
            safe
        }
        if (result.outcome == GuardActionOutcome.VERIFIED) {
            updateConfig {
                when (action) {
                    "unfreeze" -> it.copy(frozenPackages = it.frozenPackages - pkg, pendingRefreeze = it.pendingRefreeze - pkg)
                    "freeze" -> it.copy(pendingRefreeze = it.pendingRefreeze - pkg)
                    "restore_bg" -> it.copy(restrictedBgTrackedPackages = it.restrictedBgTrackedPackages - pkg,
                        originalModes = it.originalModes - pkg,
                        standbyPackages = it.standbyPackages - pkg)
                    "unstandby" -> it.copy(standbyPackages = it.standbyPackages - pkg)
                    else -> it
                }
            }
        }
        return result
    }

    private fun policyAction(level: GuardPolicyLevel) = when (level) {
        GuardPolicyLevel.STANDBY -> "standby"
        GuardPolicyLevel.RESTRICT_BG -> "restrict_bg"
        GuardPolicyLevel.HIBERNATE -> "hibernate"
        GuardPolicyLevel.FREEZE -> "freeze"
    }

    private fun isGame(info: ApplicationInfo): Boolean =
        info.category == ApplicationInfo.CATEGORY_GAME || info.flags and ApplicationInfo.FLAG_IS_GAME != 0 ||
            runCatching {
                context.packageManager.queryIntentActivities(Intent(Intent.ACTION_MAIN)
                    .addCategory("com.oculus.intent.category.VR").setPackage(info.packageName), 0).isNotEmpty()
            }.getOrDefault(false)

    private fun largeGame(pkg: String): Boolean {
        val info = eligibleInfo(pkg) ?: return false
        if (!isGame(info)) return false
        val bytes = runCatching {
            context.getSystemService(android.app.usage.StorageStatsManager::class.java)
                ?.queryStatsForPackage(android.os.storage.StorageManager.UUID_DEFAULT, pkg, android.os.Process.myUserHandle())
                ?.let { it.appBytes + it.dataBytes }
        }.getOrNull() ?: java.io.File(info.sourceDir).length()
        return bytes > 2L * 1024 * 1024 * 1024
    }

    private val thawedAt = ConcurrentHashMap<String, Long>()

    private suspend fun refreezePending(screenOff: Boolean = false) {
        val cfg = _config.value
        if (cfg.pendingRefreeze.isEmpty() || cfg.dryRunOnly || !executor.isPrivilegedConnected) return
        for (pkg in cfg.pendingRefreeze) {
            val elapsed = SystemClock.elapsedRealtime() - (thawedAt[pkg] ?: 0L)
            if (!screenOff && elapsed < 15_000L) continue
            batchMutex.withLock {
                if (pkg !in _config.value.pendingRefreeze || pkg == _foregroundPackage.value) return@withLock
                val result = act(pkg, "freeze")
                if (result.outcome == GuardActionOutcome.VERIFIED) thawedAt.remove(pkg)
                if (result.outcome != GuardActionOutcome.SKIPPED)
                    store.appendLog(pkg, resolveLabel(pkg), "临时解冻结束", "重新冻结", result.outcome, result.detail)
            }
        }
    }

    private suspend fun handlePackageAdded(pkg: String) {
        val cfg = _config.value
        if (!cfg.autoEnabled || cfg.dryRunOnly || !cfg.autoEnrollNewApps || !safeNow(pkg)) return
        if (OmniGuardSafetyGuard.guardCore(pkg, context.packageName)) return
        if (pkg in cfg.userProtectedPackages) return
        val staticVpns = OmniGuardSafetyGuard.detectStaticVpnPackages(context)
        if (pkg in staticVpns) {
            store.appendLog(
                packageName = pkg,
                appLabel = resolveLabel(pkg),
                trigger = "新装自适应",
                action = "自动识别代理(VPN)",
                outcome = GuardActionOutcome.SKIPPED,
                detail = "检测到 VpnService 声明，已自动保护"
            )
            refreshAll()
            return
        }
        val appInfo = runCatching { context.packageManager.getApplicationInfo(pkg, 0) }.getOrNull() ?: return
        val isSystem = appInfo.systemPackage
        if (isSystem) return

        updateConfig { it.copy(managedPackages = it.managedPackages + pkg) }
        store.appendLog(
            packageName = pkg,
            appLabel = resolveLabel(pkg),
            trigger = "新装自适应",
            action = "自动加入智域守护",
            outcome = GuardActionOutcome.VERIFIED,
            detail = "默认策略：${cfg.defaultPolicyLevel.label}"
        )
        refreshAll()
    }

    private fun handlePackageRemoved(pkg: String) {
        backgroundSinceElapsed.remove(pkg)
        standbyAppliedInSession.remove(pkg)
        hibernateAppliedInSession.remove(pkg)
        updateConfig {
            it.copy(
                managedPackages = it.managedPackages - pkg,
                perAppPolicy = it.perAppPolicy - pkg,
                userProtectedPackages = it.userProtectedPackages - pkg,
                ignoredStaticVpnPackages = it.ignoredStaticVpnPackages - pkg,
                originalModes = it.originalModes - pkg,
                frozenPackages = it.frozenPackages - pkg,
                pendingRefreeze = it.pendingRefreeze - pkg,
                standbyPackages = it.standbyPackages - pkg,
                restrictedBgTrackedPackages = it.restrictedBgTrackedPackages - pkg
            )
        }
    }

    fun onForegroundPackageChanged(packageName: String) {
        val next = packageName.trim()
        if (next.isBlank()) return
        val prev = _foregroundPackage.value
        if (prev == next) return
        val nowElapsed = SystemClock.elapsedRealtime()

        // 切回前台的应用立即取消后台计时与本轮待机/休眠标记
        backgroundSinceElapsed.remove(next)
        standbyAppliedInSession.remove(next)
        hibernateAppliedInSession.remove(next)

        // 上一个应用开始计算退后台时长
        if (prev.isNotBlank() && prev != context.packageName && OmniGuardSafetyGuard.isValidPackageName(prev)) {
            backgroundSinceElapsed[prev] = nowElapsed
        }
        _foregroundPackage.value = next
        if (_config.value.gamingSweep && _config.value.autoEnabled) scope.launch(Dispatchers.IO) {
            if (largeGame(next) && _foregroundPackage.value == next && _config.value.gamingSweep)
                hibernateForLaunch(next)
        }
    }

    private fun handleScreenOff() {
        screenOffJob?.cancel()
        val cfg = _config.value
        if (cfg.pendingRefreeze.isNotEmpty()) scope.launch(Dispatchers.IO) { refreezePending(screenOff = true) }
        if (!cfg.autoEnabled || !cfg.screenOffHibernateEnabled) return
        val delayMs = cfg.screenOffDelayMinutes.coerceIn(1, 30) * 60_000L
        screenOffJob = scope.launch(Dispatchers.IO) {
            delay(delayMs)
            if (!_config.value.autoEnabled || !_config.value.screenOffHibernateEnabled) return@launch
            runAutoSweep(trigger = "息屏自动休眠", forceHibernateEligible = true)
        }
    }

    private fun handleScreenOn() {
        screenOffJob?.cancel()
        screenOffJob = null
    }

    private fun startAutoLoop() {
        autoLoopJob?.cancel()
        autoLoopJob = scope.launch(Dispatchers.IO) {
            var loopTick = 0
            while (isActive) {
                val currentCfg = _config.value
                val stepMs = if (currentCfg.autoEnabled && currentCfg.closeWindowHibernateEnabled) 5_000L else 15_000L
                delay(stepMs)
                loopTick++
                refreezePending()
                val mem = executor.readMemorySnapshot()
                _memory.value = mem

                val cfg = _config.value
                if (!cfg.autoEnabled) {
                    lowMemStreakSeconds = 0
                    lastVisiblePackages = emptySet()
                    pendingCloseWindowJobs.values.forEach { it.cancel() }
                    pendingCloseWindowJobs.clear()
                    continue
                }
                if (!executor.isPrivilegedConnected) continue

                // 0. 关窗即休眠（等价手机划掉卡片即关后台）
                if (cfg.closeWindowHibernateEnabled) {
                    evaluateClosedWindows(cfg)
                }

                // 以下每 ~15 秒执行一次
                val runPeriodic = stepMs >= 15_000L || loopTick % 3 == 0
                if (!runPeriodic) continue

                // 1. 退后台定时待机 / 休眠
                evaluateBackgroundTimers(cfg)

                // 2. 低内存压力保护（独立开关，防抖 + 冷却）
                if (cfg.lowMemGuardEnabled && mem.totalKb > 0L) {
                    if (mem.availableMb < cfg.lowMemThresholdMb) {
                        lowMemStreakSeconds += 15
                    } else {
                        lowMemStreakSeconds = 0
                    }
                    val nowElapsed = SystemClock.elapsedRealtime()
                    val cooldownMs = cfg.lowMemCooldownMinutes * 60_000L
                    if (lowMemStreakSeconds >= 15 && nowElapsed - lastLowMemTriggerElapsed >= cooldownMs) {
                        lastLowMemTriggerElapsed = nowElapsed
                        lowMemStreakSeconds = 0
                        runLowMemoryPressureSweep(cfg)
                    }
                } else {
                    lowMemStreakSeconds = 0
                }
            }
        }
    }

    private suspend fun evaluateClosedWindows(cfg: OmniGuardConfig) {
        if (cfg.managedPackages.isEmpty()) return
        val dynamic = executor.probeDynamicProtections()
        _dynamicSnapshot.value = dynamic
        if (!dynamic.probeSucceeded) return

        val nowVisible = dynamic.visiblePackages
        // 重新打开/回到可见的窗口立刻取消待休眠任务
        nowVisible.forEach { pkg ->
            pendingCloseWindowJobs.remove(pkg)?.cancel()
        }

        val closedPackages = lastVisiblePackages - nowVisible
        nowVisible.forEach { backgroundSinceElapsed.remove(it) }
        closedPackages.forEach { backgroundSinceElapsed.putIfAbsent(it, SystemClock.elapsedRealtime()) }
        lastVisiblePackages = nowVisible

        val delayMs = cfg.closeWindowDelaySeconds.coerceIn(2, 30) * 1_000L
        for (pkg in closedPackages) {
            if (pkg !in cfg.managedPackages) continue
            if (pendingCloseWindowJobs.containsKey(pkg)) continue
            pendingCloseWindowJobs[pkg] = scope.launch(Dispatchers.IO) {
                try {
                    delay(delayMs)
                    val latestCfg = _config.value
                    if (!latestCfg.autoEnabled || !latestCfg.closeWindowHibernateEnabled) return@launch
                    if (pkg !in latestCfg.managedPackages || !executor.isPrivilegedConnected) return@launch

                    batchMutex.withLock {
                        val verifyDynamic = executor.probeDynamicProtections()
                        _dynamicSnapshot.value = verifyDynamic
                        if (!verifyDynamic.probeSucceeded) return@withLock

                        val reason = OmniGuardSafetyGuard.evaluateProtection(
                            packageName = pkg,
                            systemPackage = pkg in latestCfg.systemOptIns,
                            selfPackage = context.packageName,
                            activeImePackages = OmniGuardSafetyGuard.detectActiveImePackages(context),
                            enabledA11yPackages = OmniGuardSafetyGuard.detectEnabledA11yPackages(context),
                            staticVpnPackages = OmniGuardSafetyGuard.detectStaticVpnPackages(context),
                            ignoredStaticVpnPackages = latestCfg.ignoredStaticVpnPackages,
                            userProtectedPackages = latestCfg.userProtectedPackages,
                            dynamic = verifyDynamic,
                            foregroundPackage = _foregroundPackage.value
                        )
                        if (reason != GuardProtectionReason.NONE) return@withLock

                        val label = resolveLabel(pkg)
                        val policy = if (latestCfg.perAppPolicy[pkg] == GuardPolicyLevel.FREEZE)
                            GuardPolicyLevel.FREEZE else GuardPolicyLevel.STANDBY
                        run {
                            val before = executor.readMemorySnapshot().availableKb
                            val res = act(pkg, policyAction(policy), automatic = true)
                            val after = executor.readMemorySnapshot().availableKb
                            store.appendLog(pkg, label, "关窗即休眠", policy.label, res.outcome, res.detail, before, after)
                        }
                    }
                } finally {
                    pendingCloseWindowJobs.remove(pkg)
                }
            }
        }
    }

    private suspend fun evaluateBackgroundTimers(cfg: OmniGuardConfig) {
        if (cfg.managedPackages.isEmpty() || backgroundSinceElapsed.isEmpty()) return
        val nowElapsed = SystemClock.elapsedRealtime()
        val standbyMs = cfg.autoStandbyMinutes * 60_000L
        val hibernateMs = cfg.autoHibernateMinutes * 60_000L

        val dueStandby = mutableListOf<String>()
        val dueHibernate = mutableListOf<String>()

        backgroundSinceElapsed.forEach { (pkg, since) ->
            if (pkg !in cfg.managedPackages) return@forEach
            val bgDuration = nowElapsed - since
            val policy = cfg.perAppPolicy[pkg] ?: cfg.defaultPolicyLevel
            if (cfg.autoHibernateEnabled && policy == GuardPolicyLevel.HIBERNATE && bgDuration >= hibernateMs && pkg !in hibernateAppliedInSession) {
                dueHibernate += pkg
            } else if (bgDuration >= standbyMs && pkg !in standbyAppliedInSession && pkg !in hibernateAppliedInSession) {
                dueStandby += pkg
            }
        }
        if (dueStandby.isEmpty() && dueHibernate.isEmpty()) return

        batchMutex.withLock {
            val dynamic = executor.probeDynamicProtections()
            _dynamicSnapshot.value = dynamic
            if (!dynamic.probeSucceeded) {
                store.appendLog(
                    packageName = "*",
                    appLabel = "自动调度",
                    trigger = "定时压制",
                    action = "跳过本轮",
                    outcome = GuardActionOutcome.SKIPPED,
                    detail = "可见窗口状态未知，按保守策略跳过"
                )
                return
            }

            val activeImes = OmniGuardSafetyGuard.detectActiveImePackages(context)
            val enabledA11y = OmniGuardSafetyGuard.detectEnabledA11yPackages(context)
            val staticVpns = OmniGuardSafetyGuard.detectStaticVpnPackages(context)

            for (pkg in dueStandby) {
                if (!executor.isPrivilegedConnected) break
                val reason = OmniGuardSafetyGuard.evaluateProtection(
                    packageName = pkg,
                    systemPackage = pkg in cfg.systemOptIns,
                    selfPackage = context.packageName,
                    activeImePackages = activeImes,
                    enabledA11yPackages = enabledA11y,
                    staticVpnPackages = staticVpns,
                    ignoredStaticVpnPackages = cfg.ignoredStaticVpnPackages,
                    userProtectedPackages = cfg.userProtectedPackages,
                    dynamic = dynamic,
                    foregroundPackage = _foregroundPackage.value
                )
                if (reason != GuardProtectionReason.NONE) {
                    if (reason == GuardProtectionReason.VISIBLE_WINDOW) backgroundSinceElapsed.remove(pkg)
                    continue
                }
                val policy = cfg.perAppPolicy[pkg] ?: cfg.defaultPolicyLevel
                val label = resolveLabel(pkg)
                if (cfg.dryRunOnly) {
                    standbyAppliedInSession.add(pkg)
                    store.appendLog(pkg, label, "定时压制", "计划待机 (${policy.shortLabel})", GuardActionOutcome.DRY_RUN, "仅预览未实际执行")
                } else {
                    val res = act(pkg, when (policy) {
                        GuardPolicyLevel.STANDBY -> "standby"
                        GuardPolicyLevel.FREEZE -> "freeze"
                        else -> "restrict_bg"
                    }, automatic = true)
                    if (res.outcome == GuardActionOutcome.VERIFIED) standbyAppliedInSession.add(pkg)
                    store.appendLog(pkg, label, "定时压制", "退后台待机", res.outcome, res.detail)
                }
            }

            for (pkg in dueHibernate) {
                if (!executor.isPrivilegedConnected) break
                val reason = OmniGuardSafetyGuard.evaluateProtection(
                    packageName = pkg,
                    systemPackage = pkg in cfg.systemOptIns,
                    selfPackage = context.packageName,
                    activeImePackages = activeImes,
                    enabledA11yPackages = enabledA11y,
                    staticVpnPackages = staticVpns,
                    ignoredStaticVpnPackages = cfg.ignoredStaticVpnPackages,
                    userProtectedPackages = cfg.userProtectedPackages,
                    dynamic = dynamic,
                    foregroundPackage = _foregroundPackage.value
                )
                if (reason != GuardProtectionReason.NONE) {
                    if (reason == GuardProtectionReason.VISIBLE_WINDOW) backgroundSinceElapsed.remove(pkg)
                    continue
                }
                val label = resolveLabel(pkg)
                if (cfg.dryRunOnly) {
                    hibernateAppliedInSession.add(pkg)
                    store.appendLog(pkg, label, "定时休眠", "计划休眠强停", GuardActionOutcome.DRY_RUN, "仅预览未实际执行")
                } else {
                    val before = executor.readMemorySnapshot().availableKb
                    val res = act(pkg, "hibernate", automatic = true)
                    val after = executor.readMemorySnapshot().availableKb
                    if (res.outcome == GuardActionOutcome.VERIFIED) hibernateAppliedInSession.add(pkg)
                    store.appendLog(pkg, label, "定时休眠", "休眠强停", res.outcome, res.detail, before, after)
                }
            }
        }
    }

    private suspend fun runLowMemoryPressureSweep(cfg: OmniGuardConfig) {
        runAutoSweep(trigger = "低内存保护", forceHibernateEligible = true, maxTargets = 3)
    }

    private suspend fun runAutoSweep(
        trigger: String,
        forceHibernateEligible: Boolean,
        maxTargets: Int = Int.MAX_VALUE
    ) = batchMutex.withLock {
        val cfg = _config.value
        if (!cfg.autoEnabled || !executor.isPrivilegedConnected) return
        val dynamic = executor.probeDynamicProtections()
        _dynamicSnapshot.value = dynamic
        if (!dynamic.probeSucceeded) {
            store.appendLog("*", "自动调度", trigger, "中止本轮", GuardActionOutcome.SKIPPED, "无法确认可见窗口，跳过")
            return
        }
        val rssMap = executor.sampleProcessRssKb().getOrDefault(emptyMap())
        val activeImes = OmniGuardSafetyGuard.detectActiveImePackages(context)
        val enabledA11y = OmniGuardSafetyGuard.detectEnabledA11yPackages(context)
        val staticVpns = OmniGuardSafetyGuard.detectStaticVpnPackages(context)

        val pool = if (cfg.gamingSweep && trigger == "低内存保护") rssMap.keys.filter {
            val info = eligibleInfo(it)
            info != null && !info.systemPackage && !isGame(info)
        } else cfg.managedPackages
        val candidates = pool
            .filter { (rssMap[it] ?: 0L) > 0L && it !in dynamic.visiblePackages && it !in cfg.userProtectedPackages }
            .sortedByDescending { rssMap[it] ?: 0L }
            .take(maxTargets)

        for (pkg in candidates) {
            if (!executor.isPrivilegedConnected) break
            val reason = OmniGuardSafetyGuard.evaluateProtection(
                packageName = pkg,
                systemPackage = pkg in cfg.systemOptIns,
                selfPackage = context.packageName,
                activeImePackages = activeImes,
                enabledA11yPackages = enabledA11y,
                staticVpnPackages = staticVpns,
                ignoredStaticVpnPackages = cfg.ignoredStaticVpnPackages,
                userProtectedPackages = cfg.userProtectedPackages,
                dynamic = dynamic,
                foregroundPackage = _foregroundPackage.value
            )
            if (reason != GuardProtectionReason.NONE) continue
            val policy = cfg.perAppPolicy[pkg] ?: cfg.defaultPolicyLevel
            val label = resolveLabel(pkg)
            if (cfg.dryRunOnly) {
                store.appendLog(pkg, label, trigger, "计划休眠 (${(rssMap[pkg] ?: 0L) / 1024} MB)", GuardActionOutcome.DRY_RUN, "仅预览未实际执行")
            } else {
                val before = executor.readMemorySnapshot().availableKb
                val action = if (forceHibernateEligible) policyAction(policy) else "standby"
                val res = act(pkg, action, automatic = true)
                val after = executor.readMemorySnapshot().availableKb
                store.appendLog(pkg, label, trigger, actionLabel(action), res.outcome, res.detail, before, after)
            }
        }
        refreshAllInternal()
    }

    suspend fun refreshAndAwait() = withContext(Dispatchers.IO) { refreshAllInternal() }

    fun refreshAll() {
        scope.launch(Dispatchers.IO) { refreshAllInternal() }
    }

    /**
     * 仅在界面打开时由 UI 周期调用：
     * - 毫秒级刷新 /proc/meminfo 内存水位
     * - 轻量刷新运行中进程 RSS 与动态护盾，不重复全量扫 PackageManager
     */
    fun refreshMemoryNow() {
        val snapshot = executor.readMemorySnapshot()
        if (snapshot.totalKb > 0L && snapshot.availableKb > 0L) {
            _memory.value = snapshot
        } else {
            _refreshIssue.value = "无法读取内存信息"
        }
    }

    suspend fun refreshRuntimeLive() {
        if (_isBusy.value || _isRefreshing.value) return
        refreshAllInternal()
    }

    private suspend fun refreshAllInternal() = refreshMutex.withLock {
        _isRefreshing.value = true
        val issues = mutableListOf<String>()
        try {
            val mem = executor.readMemorySnapshot()
            if (mem.totalKb > 0L && mem.availableKb > 0L) {
                _memory.value = mem
            } else {
                issues += "无法读取内存信息"
            }

            val dynamic = executor.probeDynamicProtections()
            _dynamicSnapshot.value = dynamic
            if (!dynamic.probeSucceeded) {
                issues += dynamic.probeError ?: "无法确认动态保护状态"
            }

            val rssMap: Map<String, Long>? = if (executor.isPrivilegedConnected) {
                executor.sampleProcessRssKb().getOrNull().also {
                    if (it == null) issues += "无法读取进程列表"
                }
            } else {
                issues += "特权通道未连接，无法读取后台进程"
                null
            }

            val pm = context.packageManager
            val cfg = _config.value
            val installedResult = runCatching {
                pm.getInstalledApplications(PackageManager.MATCH_UNINSTALLED_PACKAGES)
            }
            val installed = installedResult.getOrNull()?.filter {
                (it.flags and ApplicationInfo.FLAG_INSTALLED) != 0
            }
            if (installed.isNullOrEmpty()) issues += "无法读取已安装应用列表"

            // Keep package metadata available in read-only mode. A missing RSS is unknown, never zero.
            if (!installed.isNullOrEmpty()) {
                val activeImes = OmniGuardSafetyGuard.detectActiveImePackages(context)
                val enabledA11y = OmniGuardSafetyGuard.detectEnabledA11yPackages(context)
                val staticVpns = OmniGuardSafetyGuard.detectStaticVpnPackages(context)
                val now = System.currentTimeMillis()
                val lastUsage = runCatching {
                    context.getSystemService(android.app.usage.UsageStatsManager::class.java)
                        ?.queryAndAggregateUsageStats(now - 180L * 86400000, now)
                }.getOrNull()
                val entries = installed.map { info ->
                    val pkg = info.packageName
                    val isSystem = (info.flags and (ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP)) != 0
                    val label = runCatching { pm.getApplicationLabel(info).toString() }.getOrDefault(pkg)
                    val rss = rssMap?.let { it[pkg] ?: 0L }
                    val sharedUid = pm.getPackagesForUid(info.uid)?.singleOrNull() != pkg
                    val permanent = when {
                        pkg == context.packageName -> GuardProtectionReason.SELF_APP
                        isSystem -> null
                        OmniGuardSafetyGuard.guardCore(pkg, context.packageName) ||
                            info.uid % 100000 < 10000 || info.flags and ApplicationInfo.FLAG_PERSISTENT != 0 ->
                            GuardProtectionReason.SYSTEM_CORE
                        sharedUid -> GuardProtectionReason.SHARED_UID
                        else -> null
                    }
                    val reason = permanent ?: OmniGuardSafetyGuard.evaluateProtection(
                        packageName = pkg,
                        systemPackage = isSystem,
                        selfPackage = context.packageName,
                        activeImePackages = activeImes,
                        enabledA11yPackages = enabledA11y,
                        staticVpnPackages = staticVpns,
                        ignoredStaticVpnPackages = cfg.ignoredStaticVpnPackages,
                        userProtectedPackages = cfg.userProtectedPackages,
                        dynamic = dynamic,
                        foregroundPackage = _foregroundPackage.value
                    )
                    // Already running at enrollment or restart may have no foreground transition.
                    if (cfg.autoEnabled && pkg in cfg.managedPackages && dynamic.probeSucceeded &&
                        reason == GuardProtectionReason.NONE && (rss ?: 0L) > 0L) {
                        backgroundSinceElapsed.putIfAbsent(pkg, SystemClock.elapsedRealtime())
                    }
                    GuardAppEntry(
                        packageName = pkg,
                        label = label,
                        isSystemApp = isSystem,
                        sharedUid = sharedUid,
                        isFrozen = !info.enabled || info.flags and ApplicationInfo.FLAG_SUSPENDED != 0,
                        isGame = !isSystem && isGame(info),
                        rarelyUsed = lastUsage?.get(pkg)?.lastTimeUsed?.let { it > 0 && now - it > 60L * 86400000 } == true,
                        rssKb = rss,
                        isRunning = (rss ?: 0L) > 0L,
                        isIdle = null,
                        isManaged = permanent == null && pkg in cfg.managedPackages && (!isSystem || pkg in cfg.systemOptIns),
                        policyLevel = cfg.perAppPolicy[pkg] ?: cfg.defaultPolicyLevel,
                        protectionReason = reason,
                        isUserProtected = pkg in cfg.userProtectedPackages,
                        isStaticVpn = pkg in staticVpns,
                        lastBackgroundElapsedMs = backgroundSinceElapsed[pkg]
                    )
                }.sortedWith(
                    compareByDescending<GuardAppEntry> { it.rssKb ?: -1L }
                        .thenBy { it.label.lowercase() }
                )
                _apps.value = entries
            }
            _refreshIssue.value = issues.distinct().takeIf { it.isNotEmpty() }?.joinToString("；")
        } finally {
            _isRefreshing.value = false
        }
    }

    @Synchronized
    fun updateConfig(transform: (OmniGuardConfig) -> OmniGuardConfig) {
        val next = transform(_config.value)
        val updated = next.copy(systemOptIns = next.systemOptIns.intersect(next.managedPackages),
            ignoredStaticVpnPackages = emptySet(), killAllOnHibernate = false)
        if (updated == _config.value) return
        val changed = (updated.managedPackages - _config.value.managedPackages) +
            (_config.value.managedPackages - updated.managedPackages)
        for (pkg in changed) {
            backgroundSinceElapsed.remove(pkg)
            standbyAppliedInSession.remove(pkg)
            hibernateAppliedInSession.remove(pkg)
            pendingCloseWindowJobs.remove(pkg)?.cancel()
        }
        _config.value = updated
        store.saveConfig(updated)
    }

    fun toggleManaged(packageName: String) {
        val app = _apps.value.firstOrNull { it.packageName == packageName } ?: return
        if (!app.canConfigure && !app.isManaged) return
        updateConfig { cfg ->
            val nextManaged = if (app.isManaged) {
                cfg.managedPackages - packageName
            } else {
                cfg.managedPackages + packageName
            }
            cfg.copy(
                managedPackages = nextManaged,
                systemOptIns = if (app.isSystemApp && !app.isManaged) cfg.systemOptIns + packageName else cfg.systemOptIns,
                perAppPolicy = if (app.isSystemApp) cfg.perAppPolicy + (packageName to GuardPolicyLevel.STANDBY) else cfg.perAppPolicy,
                userProtectedPackages = if (packageName in nextManaged) cfg.userProtectedPackages - packageName else cfg.userProtectedPackages
            )
        }
        refreshAll()
    }

    fun toggleUserProtected(packageName: String) {
        updateConfig { cfg ->
            val adding = packageName !in cfg.userProtectedPackages
            cfg.copy(
                userProtectedPackages = if (adding) cfg.userProtectedPackages + packageName else cfg.userProtectedPackages - packageName,
                managedPackages = if (adding) cfg.managedPackages - packageName else cfg.managedPackages
            )
        }
        refreshAll()
    }

    fun setAppPolicy(packageName: String, level: GuardPolicyLevel) {
        val app = _apps.value.firstOrNull { it.packageName == packageName } ?: return
        if (app.isSystemApp && app.sharedUid && level != GuardPolicyLevel.STANDBY) return
        if (!app.canConfigure || app.isSystemApp && (packageName !in _config.value.systemOptIns || level == GuardPolicyLevel.FREEZE)) return
        updateConfig { cfg ->
            cfg.copy(
                managedPackages = cfg.managedPackages + packageName,
                perAppPolicy = cfg.perAppPolicy + (packageName to level),
                userProtectedPackages = cfg.userProtectedPackages - packageName
            )
        }
        refreshAll()
    }

    fun enrollAllThirdPartyApps() {
        scope.launch(Dispatchers.IO) {
            refreshAllInternal()
            if (_refreshIssue.value != null || !_dynamicSnapshot.value.probeSucceeded) {
                store.appendLog("*", "批量添加", "用户操作", "全部第三方加入守护", GuardActionOutcome.SKIPPED,
                    _refreshIssue.value ?: "无法核验安全状态")
                return@launch
            }
            val candidates = _apps.value.filter { !it.isSystemApp && !it.isProtected && !it.isFrozen &&
                !it.isManaged && eligibleInfo(it.packageName) != null }.map { it.packageName }.toSet()
            updateConfig { it.copy(managedPackages = it.managedPackages + candidates) }
            store.appendLog(
                packageName = "*",
                appLabel = "批量添加",
                trigger = "用户操作",
                action = "全部第三方加入守护",
                outcome = GuardActionOutcome.VERIFIED,
                detail = "已将 ${candidates.size} 个非保护第三方应用加入守护"
            )
            refreshAllInternal()
        }
    }

    fun executeSingleAction(
        packageName: String,
        actionType: String,
        onComplete: ((String) -> Unit)? = null
    ) {
        scope.launch(Dispatchers.IO) {
            batchMutex.withLock {
                _isBusy.value = true
                try {
                    val label = resolveLabel(packageName)
                    val before = executor.readMemorySnapshot().availableKb
                    val res = act(packageName, actionType)
                    val after = executor.readMemorySnapshot().availableKb
                    store.appendLog(packageName, label, "手动操作", actionLabel(actionType), res.outcome, res.detail, before, after)
                    refreshAllInternal()
                    val msg = "${actionLabel(actionType)}：${res.outcome.label}（${res.detail}）"
                    if (onComplete != null) {
                        withContext(Dispatchers.Main) { onComplete(msg) }
                    }
                } finally {
                    _isBusy.value = false
                }
            }
        }
    }

    /**
     * 按需查询单个应用的精确 PSS、待机状态（Idle）和 AppOps 后台权限。
     */
    suspend fun inspectAppDetail(packageName: String): GuardAppLiveDetail = withContext(Dispatchers.IO) {
        val detail = executor.inspectAppDetail(packageName)
        _apps.value = _apps.value.map {
            if (it.packageName == packageName) {
                it.copy(isIdle = detail.isIdle, isFrozen = detail.isFrozen)
            } else it
        }
        detail
    }

    /**
     * 生成「一键休眠」预览一览：明确列出将处理的应用与被 6 重护栏跳过的应用及原因。
     */
    suspend fun buildHibernatePreview(launchTargetPackage: String? = null): HibernateBatchPreview = withContext(Dispatchers.IO) {
        val cfg = _config.value
        val dynamic = executor.probeDynamicProtections()
        _dynamicSnapshot.value = dynamic
        val rssMap = executor.sampleProcessRssKb().getOrDefault(emptyMap())
        val activeImes = OmniGuardSafetyGuard.detectActiveImePackages(context)
        val enabledA11y = OmniGuardSafetyGuard.detectEnabledA11yPackages(context)
        val staticVpns = OmniGuardSafetyGuard.detectStaticVpnPackages(context)

        val willProcess = mutableListOf<GuardAppEntry>()
        val willSkip = mutableListOf<Pair<GuardAppEntry, GuardProtectionReason>>()

        val appMap = _apps.value.associateBy { it.packageName }
        val runningManaged = cfg.managedPackages
            .filter { (rssMap[it] ?: 0L) > 0L }
            .sortedByDescending { rssMap[it] ?: 0L }

        for (pkg in runningManaged) {
            val rss = rssMap[pkg] ?: 0L
            val base = appMap[pkg]?.copy(rssKb = rss, isRunning = true) ?: GuardAppEntry(
                packageName = pkg,
                label = resolveLabel(pkg),
                isSystemApp = false,
                rssKb = rss,
                isRunning = true,
                isManaged = true,
                policyLevel = cfg.perAppPolicy[pkg] ?: cfg.defaultPolicyLevel
            )
            val reason = OmniGuardSafetyGuard.evaluateProtection(
                packageName = pkg,
                systemPackage = pkg in cfg.systemOptIns,
                selfPackage = context.packageName,
                activeImePackages = activeImes,
                enabledA11yPackages = enabledA11y,
                staticVpnPackages = staticVpns,
                ignoredStaticVpnPackages = cfg.ignoredStaticVpnPackages,
                userProtectedPackages = cfg.userProtectedPackages,
                dynamic = dynamic,
                foregroundPackage = _foregroundPackage.value,
                launchTargetPackage = launchTargetPackage
            )
            val info = eligibleInfo(pkg)
            if (dynamic.probeSucceeded && reason == GuardProtectionReason.NONE && info != null &&
                (!info.systemPackage || cfg.allowsSystemAction(pkg, policyAction(base.policyLevel)))) {
                willProcess += base
            } else {
                willSkip += (base to reason)
            }
        }

        // 同时列出当前运行但因处于保护状态（可见/VPN/输入法等）而跳过的第三方大户
        val runningProtected = _apps.value
            .filter { !it.isSystemApp && (rssMap[it.packageName] ?: 0L) > 0L && it.packageName !in runningManaged }
            .sortedByDescending { rssMap[it.packageName] ?: 0L }
            .take(5)
        for (entry in runningProtected) {
            val reason = OmniGuardSafetyGuard.evaluateProtection(
                packageName = entry.packageName,
                selfPackage = context.packageName,
                activeImePackages = activeImes,
                enabledA11yPackages = enabledA11y,
                staticVpnPackages = staticVpns,
                ignoredStaticVpnPackages = cfg.ignoredStaticVpnPackages,
                userProtectedPackages = cfg.userProtectedPackages,
                dynamic = dynamic,
                foregroundPackage = _foregroundPackage.value,
                launchTargetPackage = launchTargetPackage
            )
            if (reason != GuardProtectionReason.NONE) {
                willSkip += (entry.copy(rssKb = rssMap[entry.packageName] ?: entry.rssKb) to reason)
            }
        }

        HibernateBatchPreview(
            willProcess = willProcess,
            willSkip = willSkip,
            totalRssKb = willProcess.sumOf { it.rssKb ?: 0L }
        )
    }

    /**
     * 供 OmniBoost 启动游戏前调用的同步休眠清理入口（保护目标游戏，仅处理非保护第三方 2D 后台）。
     */
    suspend fun hibernateForLaunch(targetPackage: String?): GuardBatchSummary = withContext(Dispatchers.IO) {
        hibernateAllManagedInternal(
            launchTargetPackage = targetPackage,
            trigger = "OmniBoost 启动前清理",
            includeKillAll = false,
            fallbackToRunningThirdParty = true
        )
    }

    /**
     * 一键休眠已守护的全部运行中后台应用（可选叠加 `am kill-all` 深度回收系统缓存空进程）。
     */
    fun hibernateAllManagedNow(
        launchTargetPackage: String? = null,
        trigger: String = "一键休眠",
        includeKillAll: Boolean = _config.value.killAllOnHibernate,
        onComplete: ((GuardBatchSummary) -> Unit)? = null
    ) {
        scope.launch(Dispatchers.IO) {
            val summary = hibernateAllManagedInternal(launchTargetPackage, trigger, includeKillAll)
            if (onComplete != null) {
                withContext(Dispatchers.Main) { onComplete(summary) }
            }
        }
    }

    data class CleanBackgroundResult(
        val cleanedCount: Int = 0,
        val skippedCount: Int = 0,
        val failedCount: Int = 0,
        val memBeforeMb: Long = 0L,
        val memAfterMb: Long = 0L,
        val missingPrivilege: Boolean = false,
        val message: String = "",
        val pendingCount: Int = 0,
        val observationError: String? = null,
        val executed: Boolean = false
    )

    /**
     * 统一「一键清理后台」入口（供主界面、智能总览及按键映射共用）。
     * 严格遵守动态保护快照（前台应用、可见窗口、OmniQuest 自身、输入法、无障碍、VPN、音频、投屏及白名单）。
     * 不再执行全局 am kill-all；日志区分“命令已执行/已核验”。
     */
    suspend fun enrollAndHibernate(approved: Set<String>): GuardBatchSummary = withContext(Dispatchers.IO) {
        batchMutex.withLock {
            _isBusy.value = true
            try {
                val before = executor.readMemorySnapshot().availableKb
                val preview = _config.value.dryRunOnly
                val candidates = safeThirdPartyApps().filter { !it.isManaged && it.packageName in approved }
                val enrolled = mutableSetOf<String>()
                val hibernated = mutableSetOf<String>()
                var failed = 0
                if (!preview) for (app in candidates) {
                    val pkg = app.packageName
                    if (_config.value.dryRunOnly || pkg in _config.value.managedPackages || !safeNow(pkg)) continue
                    val rss = executor.sampleProcessRssKb().getOrNull()
                    if (rss == null) { failed++; continue }
                    var added = false
                    try {
                        updateConfig {
                            if (pkg in it.userProtectedPackages || pkg in it.managedPackages || it.dryRunOnly) it
                            else {
                                added = true
                                it.copy(managedPackages = it.managedPackages + pkg)
                            }
                        }
                        if (!added) continue
                        val running = (rss[pkg] ?: 0L) > 0L
                        val result = if (running) act(pkg, "hibernate")
                            else ShellActionResult(GuardActionOutcome.VERIFIED, "未运行，仅加入守护")
                        if (result.outcome == GuardActionOutcome.VERIFIED) {
                            enrolled += pkg
                            if (running) hibernated += pkg
                        } else if (result.outcome == GuardActionOutcome.FAILED) failed++
                        store.appendLog(pkg, app.label, "智能优化", "加入守护", result.outcome, result.detail)
                    } finally {
                        if (added && pkg !in enrolled) updateConfig { it.copy(managedPackages = it.managedPackages - pkg) }
                    }
                }
                refreshAllInternal()
                val after = executor.readMemorySnapshot().availableKb
                val issue = _refreshIssue.value ?: if (before <= 0 || after <= 0) "可用内存未核验" else null
                GuardBatchSummary("智能优化", enrolled.size + failed, enrolled.size,
                    approved.size - enrolled.size - failed, failed, preview, before, after, System.currentTimeMillis(),
                    issue, issue == null, enrolled, hibernated).also { _lastBatchSummary.value = it }
            } finally {
                _isBusy.value = false
            }
        }
    }

    suspend fun cleanBackgroundNow(source: String = "manual", approved: Set<String> = emptySet()): CleanBackgroundResult = withContext(Dispatchers.IO) {
        if (!executor.isPrivilegedConnected) {
            return@withContext CleanBackgroundResult(
                missingPrivilege = true,
                message = "请先连接 Shizuku 或已授权的本地 ADB",
                observationError = "特权通道未连接",
                executed = false
            )
        }
        val strict = source in setOf("guard", "overview")
        if (strict && approved.isEmpty()) {
            return@withContext CleanBackgroundResult(
                message = "未选择任何已授权的受管应用，未执行后台策略",
                observationError = "没有已授权候选应用",
                executed = false
            )
        }
        val summary = hibernateAllManagedInternal(
            launchTargetPackage = null,
            trigger = when (source) {
                "keymapper" -> "按键映射一键清理"
                "overview" -> "智能总览一键清理"
                else -> "一键清理后台"
            },
            includeKillAll = false,
            fallbackToRunningThirdParty = !strict,
            approved = if (strict) approved else null
        )
        val memValid = summary.memBeforeKb > 0L && summary.memAfterKb > 0L
        val issue = summary.observationError
        val msg = when {
            summary.dryRun -> "仅预览，未更改应用状态"
            summary.processedCount == 0 && summary.failedCount == 0 && issue != null -> "未执行：$issue"
            summary.processedCount == 0 && summary.failedCount == 0 -> buildString {
                append("没有满足条件的后台应用")
                append(if (memValid) " · 可用内存 ${summary.memBeforeKb / 1024L} MB" else " · 内存读数不可用")
            }
            else -> buildString {
                append("已核验 ${summary.verifiedCount} · 未核验 ${summary.pendingCount} · 失败 ${summary.failedCount} · 保护跳过 ${summary.skippedCount}")
                if (memValid) {
                    append(" · 可用内存 ${summary.memBeforeKb / 1024L}→${summary.memAfterKb / 1024L} MB")
                } else {
                    append(" · 优化后内存读数不可用")
                }
                issue?.takeIf { it.isNotBlank() }?.let { append(" · 复核异常：$it") }
            }
        }
        CleanBackgroundResult(
            cleanedCount = summary.verifiedCount,
            skippedCount = summary.skippedCount,
            failedCount = summary.failedCount,
            memBeforeMb = if (summary.memBeforeKb > 0L) summary.memBeforeKb / 1024L else 0L,
            memAfterMb = if (summary.memAfterKb > 0L) summary.memAfterKb / 1024L else 0L,
            missingPrivilege = false,
            message = msg,
            pendingCount = summary.pendingCount,
            observationError = issue,
            executed = summary.processedCount > 0
        )
    }

    private suspend fun hibernateAllManagedInternal(
        launchTargetPackage: String?,
        trigger: String,
        includeKillAll: Boolean,
        fallbackToRunningThirdParty: Boolean = false,
        approved: Set<String>? = null
    ): GuardBatchSummary = batchMutex.withLock {
        _isBusy.value = true
        try {
            val memBeforeSnapshot = executor.readMemorySnapshot()
            if (memBeforeSnapshot.totalKb > 0L && memBeforeSnapshot.availableKb > 0L) {
                _memory.value = memBeforeSnapshot
            }
            val cfg = _config.value
            val dynamic = executor.probeDynamicProtections()
            _dynamicSnapshot.value = dynamic
            val rssResult: Result<Map<String, Long>> = if (executor.isPrivilegedConnected) {
                executor.sampleProcessRssKb()
            } else {
                Result.failure(IllegalStateException("特权通道未连接"))
            }
            val rssMap = rssResult.getOrNull()
            val preIssues = buildList {
                if (!executor.isPrivilegedConnected) add("特权通道未连接")
                if (!dynamic.probeSucceeded) add(dynamic.probeError ?: "无法确认前台与后台保护状态")
                if (memBeforeSnapshot.totalKb <= 0L || memBeforeSnapshot.availableKb <= 0L) add("无法读取优化前内存信息")
                if (rssMap == null) add("无法读取进程列表")
            }
            if (preIssues.isNotEmpty()) {
                val aborted = GuardBatchSummary(
                    trigger = trigger,
                    processedCount = 0,
                    verifiedCount = 0,
                    skippedCount = 0,
                    failedCount = 0,
                    dryRun = false,
                    memBeforeKb = memBeforeSnapshot.availableKb.coerceAtLeast(0L),
                    memAfterKb = 0L,
                    timestampMs = System.currentTimeMillis(),
                    observationError = preIssues.distinct().joinToString("；"),
                    observationsComplete = false
                )
                _lastBatchSummary.value = aborted
                return@withLock aborted
            }

            val memBefore = memBeforeSnapshot.availableKb
            val activeImes = OmniGuardSafetyGuard.detectActiveImePackages(context)
            val enabledA11y = OmniGuardSafetyGuard.detectEnabledA11yPackages(context)
            val staticVpns = OmniGuardSafetyGuard.detectStaticVpnPackages(context)

            if (approved != null && approved.isNotEmpty() && approved.none { it in cfg.managedPackages }) {
                val aborted = GuardBatchSummary(
                    trigger = trigger,
                    processedCount = 0,
                    verifiedCount = 0,
                    skippedCount = 0,
                    failedCount = 0,
                    dryRun = false,
                    memBeforeKb = memBefore,
                    memAfterKb = 0L,
                    timestampMs = System.currentTimeMillis(),
                    observationError = "所选应用已不在受管列表中，请重新体检",
                    observationsComplete = false
                )
                _lastBatchSummary.value = aborted
                return@withLock aborted
            }

            val candidatePackages: Set<String> = if (launchTargetPackage == null && (cfg.managedPackages.isNotEmpty() || !fallbackToRunningThirdParty)) {
                cfg.managedPackages
            } else {
                val lookupPm = context.packageManager
                (rssMap ?: emptyMap()).keys.filter { pkg ->
                    val appInfo = runCatching { lookupPm.getApplicationInfo(pkg, 0) }.getOrNull() ?: return@filter false
                    (appInfo.flags and ApplicationInfo.FLAG_SYSTEM) == 0 &&
                        (appInfo.flags and ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) == 0
                }.toSet()
            }

            val pm = context.packageManager
            var packageLookupFailed = false
            val targets = candidatePackages
                .filter { approved == null || it in approved }
                .filter { pkg ->
                    val info = runCatching { pm.getApplicationInfo(pkg, 0) }.getOrNull()
                    if (info == null) {
                        packageLookupFailed = true
                        false
                    } else {
                        (!info.systemPackage || pkg in cfg.systemOptIns) &&
                            (launchTargetPackage == null || !isGame(info))
                    }
                }
                .filter { ((rssMap ?: emptyMap())[it] ?: 0L) > 0L }
                .sortedByDescending { (rssMap ?: emptyMap())[it] ?: 0L }

            if (packageLookupFailed) {
                val aborted = GuardBatchSummary(
                    trigger = trigger,
                    processedCount = 0,
                    verifiedCount = 0,
                    skippedCount = 0,
                    failedCount = 0,
                    dryRun = false,
                    memBeforeKb = memBefore,
                    memAfterKb = 0L,
                    timestampMs = System.currentTimeMillis(),
                    observationError = "无法读取候选应用信息，未执行后台策略",
                    observationsComplete = false
                )
                _lastBatchSummary.value = aborted
                return@withLock aborted
            }

            var processed = 0
            var verified = 0
            var skipped = (approved.orEmpty() - targets.toSet()).size
            var failed = 0
            val postIssues = mutableListOf<String>()

            for (pkg in targets) {
                if (!executor.isPrivilegedConnected) {
                    failed++
                    postIssues += "特权通道中途断开，剩余应用未处理"
                    store.appendLog(pkg, resolveLabel(pkg), trigger, "中止剩余批次", GuardActionOutcome.FAILED, "特权通道断开")
                    break
                }
                val reason = OmniGuardSafetyGuard.evaluateProtection(
                    packageName = pkg,
                    systemPackage = pkg in cfg.systemOptIns,
                    selfPackage = context.packageName,
                    activeImePackages = activeImes,
                    enabledA11yPackages = enabledA11y,
                    staticVpnPackages = staticVpns,
                    ignoredStaticVpnPackages = cfg.ignoredStaticVpnPackages,
                    userProtectedPackages = cfg.userProtectedPackages,
                    dynamic = dynamic,
                    foregroundPackage = _foregroundPackage.value,
                    launchTargetPackage = launchTargetPackage
                )
                if (reason != GuardProtectionReason.NONE) {
                    skipped++
                    store.appendLog(pkg, resolveLabel(pkg), trigger, "跳过保护应用", GuardActionOutcome.SKIPPED, reason.label)
                    continue
                }
                val policy = if (launchTargetPackage != null) GuardPolicyLevel.HIBERNATE
                    else cfg.perAppPolicy[pkg] ?: cfg.defaultPolicyLevel
                val res = if (cfg.dryRunOnly) ShellActionResult(GuardActionOutcome.DRY_RUN, "仅预览")
                    else act(pkg, policyAction(policy), launchTargetPackage)
                if (res.outcome == GuardActionOutcome.SKIPPED || res.outcome == GuardActionOutcome.DRY_RUN) {
                    skipped++
                    store.appendLog(pkg, resolveLabel(pkg), trigger, policy.label, res.outcome, res.detail)
                    continue
                }
                processed++
                when (res.outcome) {
                    GuardActionOutcome.VERIFIED -> verified++
                    GuardActionOutcome.FAILED -> failed++
                    else -> Unit // COMMAND_OK is pending, not verified.
                }
                store.appendLog(pkg, resolveLabel(pkg), trigger, policy.label, res.outcome, res.detail)
            }

            // Global am kill-all is never sent; the parameter remains for source compatibility.
            if (includeKillAll && executor.isPrivilegedConnected) {
                postIssues += "全局 am kill-all 已禁用，未执行"
            }

            val memAfterSnapshot = executor.readMemorySnapshot()
            if (memAfterSnapshot.totalKb > 0L && memAfterSnapshot.availableKb > 0L) {
                _memory.value = memAfterSnapshot
            } else {
                postIssues += "无法读取优化后内存信息"
            }
            val initial = GuardBatchSummary(
                trigger = trigger,
                processedCount = processed,
                verifiedCount = verified,
                skippedCount = skipped,
                failedCount = failed,
                dryRun = cfg.dryRunOnly,
                memBeforeKb = memBefore,
                memAfterKb = if (memAfterSnapshot.totalKb > 0L) memAfterSnapshot.availableKb else 0L,
                timestampMs = System.currentTimeMillis(),
                observationError = postIssues.distinct().takeIf { it.isNotEmpty() }?.joinToString("；"),
                observationsComplete = postIssues.isEmpty()
            )
            _lastBatchSummary.value = initial
            refreshAllInternal()
            val refreshProblem = _refreshIssue.value
            val summary = if (initial.observationError == null && refreshProblem != null) {
                initial.copy(observationError = "优化后状态复核失败：$refreshProblem", observationsComplete = false)
            } else {
                initial
            }
            _lastBatchSummary.value = summary
            summary
        } finally {
            _isBusy.value = false
        }
    }

    /**
     * 一键还原所有通过本工具设置的待机与 AppOps 后台限制。
     */
    fun restoreAllRestrictions(onComplete: ((String) -> Unit)? = null) {
        scope.launch(Dispatchers.IO) {
            val message = batchMutex.withLock {
                _isBusy.value = true
                try {
                    updateConfig { it.copy(autoEnabled = false, pendingRefreeze = emptySet()) }
                    screenOffJob?.cancel()
                    val cfg = _config.value
                    val targets = cfg.frozenPackages + cfg.standbyPackages + cfg.restrictedBgTrackedPackages
                    var restored = 0
                    for (pkg in targets) {
                        val actions = buildList {
                            if (pkg in cfg.frozenPackages) add("unfreeze")
                            if (pkg in cfg.restrictedBgTrackedPackages) add("restore_bg")
                            else if (pkg in cfg.standbyPackages) add("unstandby")
                        }
                        val results = actions.map { act(pkg, it) }
                        val ok = results.all { it.outcome == GuardActionOutcome.VERIFIED }
                        if (ok) restored++
                        store.appendLog(pkg, resolveLabel(pkg), "一键还原", "解除限制",
                            if (ok) GuardActionOutcome.VERIFIED else GuardActionOutcome.FAILED,
                            results.joinToString(" · ") { it.detail })
                    }
                    refreshAllInternal()
                    "已核验还原 $restored 个应用，${targets.size - restored} 个未恢复，自动守护已暂停"
                } finally {
                    _isBusy.value = false
                }
            }
            withContext(Dispatchers.Main) { onComplete?.invoke(message) }
        }
    }

    fun openApp(packageName: String) = thawAndLaunch(packageName)

    fun thawAndLaunch(packageName: String, onComplete: ((String) -> Unit)? = null) {
        scope.launch(Dispatchers.IO) {
            val message = batchMutex.withLock {
                val info = runCatching { context.packageManager.getApplicationInfo(packageName,
                    PackageManager.MATCH_DISABLED_COMPONENTS) }.getOrNull() ?: return@withLock "无法核验目标应用"
                val frozen = !info.enabled || info.flags and ApplicationInfo.FLAG_SUSPENDED != 0
                if (frozen) {
                    if (_config.value.dryRunOnly) return@withLock "仅预览，未解冻启动"
                    val result = act(packageName, "unfreeze")
                    store.appendLog(packageName, resolveLabel(packageName), "临时解冻", "解冻", result.outcome, result.detail)
                    if (result.outcome != GuardActionOutcome.VERIFIED) return@withLock result.detail
                    thawedAt[packageName] = SystemClock.elapsedRealtime()
                    updateConfig { it.copy(pendingRefreeze = it.pendingRefreeze + packageName) }
                }
                val opened = withContext(Dispatchers.Main) {
                    runCatching {
                        val intent = checkNotNull(context.packageManager.getLaunchIntentForPackage(packageName))
                        context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    }.isSuccess
                }
                if (!opened && frozen) act(packageName, "freeze")
                refreshAllInternal()
                if (opened) "已请求启动" else "启动失败，请检查冻结状态"
            }
            withContext(Dispatchers.Main) { onComplete?.invoke(message) }
        }
    }

    fun clearLogs() = store.clearLogs()

    private fun trackRestrictedBg(pkg: String) {
        updateConfig { it.copy(restrictedBgTrackedPackages = it.restrictedBgTrackedPackages + pkg) }
    }

    private fun resolveLabel(pkg: String): String =
        _apps.value.firstOrNull { it.packageName == pkg }?.label
            ?: runCatching {
                val info = context.packageManager.getApplicationInfo(pkg, 0)
                context.packageManager.getApplicationLabel(info).toString()
            }.getOrDefault(pkg)

    private fun actionLabel(actionType: String): String = when (actionType) {
        "standby" -> "进入待机"
        "unstandby" -> "解除待机"
        "restrict_bg" -> "禁止后台 (AppOps)"
        "restore_bg" -> "恢复后台权限"
        "hibernate" -> "休眠强停"
        "freeze" -> "冰箱冻结"
        "unfreeze" -> "解冻启用"
        else -> actionType
    }
}
