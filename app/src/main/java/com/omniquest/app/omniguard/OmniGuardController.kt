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

    private fun handlePackageAdded(pkg: String) {
        val cfg = _config.value
        if (!cfg.autoEnrollNewApps) return
        if (OmniGuardSafetyGuard.isHardProtectedSystemPackage(pkg, context.packageName)) return
        if (pkg in cfg.userProtectedPackages) return
        val staticVpns = OmniGuardSafetyGuard.detectStaticVpnPackages(context)
        if (pkg in staticVpns && pkg !in cfg.ignoredStaticVpnPackages) {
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
        val isSystem = (appInfo.flags and ApplicationInfo.FLAG_SYSTEM) != 0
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
    }

    private fun handleScreenOff() {
        screenOffJob?.cancel()
        val cfg = _config.value
        if (!cfg.autoEnabled || !cfg.screenOffHibernateEnabled) return
        val delayMs = cfg.screenOffDelayMinutes.coerceIn(1, 30) * 60_000L
        screenOffJob = scope.launch(Dispatchers.IO) {
            delay(delayMs)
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
            while (isActive) {
                delay(15_000L)
                val mem = executor.readMemorySnapshot()
                _memory.value = mem

                val cfg = _config.value
                if (!cfg.autoEnabled) {
                    lowMemStreakSeconds = 0
                    continue
                }
                if (!executor.isPrivilegedConnected) continue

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
                    val res = if (policy == GuardPolicyLevel.RESTRICT_BG) {
                        trackRestrictedBg(pkg)
                        executor.applyRestrictBackground(pkg)
                    } else {
                        executor.applyStandby(pkg)
                    }
                    if (res.outcome != GuardActionOutcome.FAILED) standbyAppliedInSession.add(pkg)
                    store.appendLog(pkg, label, "定时压制", "退后台待机", res.outcome, res.detail)
                }
            }

            for (pkg in dueHibernate) {
                if (!executor.isPrivilegedConnected) break
                val reason = OmniGuardSafetyGuard.evaluateProtection(
                    packageName = pkg,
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
                    val res = executor.applyHibernate(pkg, alsoRestrictBg = false)
                    val after = executor.readMemorySnapshot().availableKb
                    if (res.outcome != GuardActionOutcome.FAILED) hibernateAppliedInSession.add(pkg)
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
        if (cfg.managedPackages.isEmpty() || !executor.isPrivilegedConnected) return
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

        val candidates = cfg.managedPackages
            .filter { (rssMap[it] ?: 0L) > 0L }
            .sortedByDescending { rssMap[it] ?: 0L }
            .take(maxTargets)

        for (pkg in candidates) {
            if (!executor.isPrivilegedConnected) break
            val reason = OmniGuardSafetyGuard.evaluateProtection(
                packageName = pkg,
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
                val res = when {
                    forceHibernateEligible && policy == GuardPolicyLevel.HIBERNATE -> executor.applyHibernate(pkg)
                    policy == GuardPolicyLevel.RESTRICT_BG -> {
                        trackRestrictedBg(pkg)
                        executor.applyRestrictBackground(pkg)
                    }
                    else -> executor.applyStandby(pkg)
                }
                val after = executor.readMemorySnapshot().availableKb
                store.appendLog(pkg, label, trigger, if (forceHibernateEligible && policy == GuardPolicyLevel.HIBERNATE) "休眠强停" else "待机限制", res.outcome, res.detail, before, after)
            }
        }
        refreshAllInternal()
    }

    fun refreshAll() {
        scope.launch(Dispatchers.IO) { refreshAllInternal() }
    }

    private suspend fun refreshAllInternal() {
        _isRefreshing.value = true
        try {
            val mem = executor.readMemorySnapshot()
            _memory.value = mem

            val dynamic = executor.probeDynamicProtections()
            _dynamicSnapshot.value = dynamic

            val rssMap = if (executor.isPrivilegedConnected) {
                executor.sampleProcessRssKb().getOrNull()
            } else null

            val pm = context.packageManager
            val cfg = _config.value
            val activeImes = OmniGuardSafetyGuard.detectActiveImePackages(context)
            val enabledA11y = OmniGuardSafetyGuard.detectEnabledA11yPackages(context)
            val staticVpns = OmniGuardSafetyGuard.detectStaticVpnPackages(context)

            val installed = runCatching { pm.getInstalledApplications(PackageManager.MATCH_UNINSTALLED_PACKAGES) }
                .getOrDefault(emptyList())
                .filter { (it.flags and ApplicationInfo.FLAG_INSTALLED) != 0 }

            val entries = installed.map { info ->
                val pkg = info.packageName
                val isSystem = (info.flags and ApplicationInfo.FLAG_SYSTEM) != 0
                val label = runCatching { pm.getApplicationLabel(info).toString() }.getOrDefault(pkg)
                val rss = rssMap?.let { it[pkg] ?: 0L }
                val running = (rss ?: 0L) > 0L
                val reason = OmniGuardSafetyGuard.evaluateProtection(
                    packageName = pkg,
                    selfPackage = context.packageName,
                    activeImePackages = activeImes,
                    enabledA11yPackages = enabledA11y,
                    staticVpnPackages = staticVpns,
                    ignoredStaticVpnPackages = cfg.ignoredStaticVpnPackages,
                    userProtectedPackages = cfg.userProtectedPackages,
                    dynamic = dynamic,
                    foregroundPackage = _foregroundPackage.value
                )
                GuardAppEntry(
                    packageName = pkg,
                    label = label,
                    isSystemApp = isSystem,
                    rssKb = rss,
                    isRunning = running,
                    isIdle = null,
                    isManaged = pkg in cfg.managedPackages && !reason.isHardLock,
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
        } finally {
            _isRefreshing.value = false
        }
    }

    fun updateConfig(transform: (OmniGuardConfig) -> OmniGuardConfig) {
        val updated = transform(_config.value)
        _config.value = updated
        store.saveConfig(updated)
    }

    fun toggleManaged(packageName: String) {
        updateConfig { cfg ->
            val nextManaged = if (packageName in cfg.managedPackages) {
                cfg.managedPackages - packageName
            } else {
                cfg.managedPackages + packageName
            }
            cfg.copy(
                managedPackages = nextManaged,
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
            if (_apps.value.isEmpty()) refreshAllInternal()
            val candidates = _apps.value
                .filter { !it.isSystemApp && !it.isProtected }
                .map { it.packageName }
                .toSet()
            updateConfig { it.copy(managedPackages = it.managedPackages + candidates) }
            store.appendLog(
                packageName = "*",
                appLabel = "批量纳管",
                trigger = "用户操作",
                action = "一键纳管全部第三方应用",
                outcome = GuardActionOutcome.VERIFIED,
                detail = "已纳入 ${candidates.size} 个非保护第三方应用"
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
                    val res = when (actionType) {
                        "standby" -> executor.applyStandby(packageName)
                        "unstandby" -> executor.clearStandby(packageName)
                        "restrict_bg" -> {
                            trackRestrictedBg(packageName)
                            executor.applyRestrictBackground(packageName)
                        }
                        "restore_bg" -> {
                            untrackRestrictedBg(packageName)
                            executor.clearRestrictBackground(packageName)
                        }
                        "hibernate" -> executor.applyHibernate(packageName, alsoRestrictBg = false)
                        else -> ShellActionResult(GuardActionOutcome.FAILED, "未知操作")
                    }
                    val after = executor.readMemorySnapshot().availableKb
                    store.appendLog(packageName, label, "手动操作", actionLabel(actionType), res.outcome, res.detail, before, after)
                    refreshAllInternal()
                    onComplete?.invoke("${actionLabel(actionType)}：${res.outcome.label}（${res.detail}）")
                } finally {
                    _isBusy.value = false
                }
            }
        }
    }

    /**
     * 一键休眠已纳管的全部运行中后台应用（也可作为启动游戏/应用前清理入口）。
     */
    fun hibernateAllManagedNow(
        launchTargetPackage: String? = null,
        trigger: String = "一键休眠",
        onComplete: ((GuardBatchSummary) -> Unit)? = null
    ) {
        scope.launch(Dispatchers.IO) {
            batchMutex.withLock {
                _isBusy.value = true
                try {
                    val memBefore = executor.readMemorySnapshot().availableKb
                    val cfg = _config.value
                    val dynamic = executor.probeDynamicProtections()
                    _dynamicSnapshot.value = dynamic

                    val rssMap = executor.sampleProcessRssKb().getOrDefault(emptyMap())
                    val activeImes = OmniGuardSafetyGuard.detectActiveImePackages(context)
                    val enabledA11y = OmniGuardSafetyGuard.detectEnabledA11yPackages(context)
                    val staticVpns = OmniGuardSafetyGuard.detectStaticVpnPackages(context)

                    val targets = cfg.managedPackages
                        .filter { (rssMap[it] ?: 0L) > 0L }
                        .sortedByDescending { rssMap[it] ?: 0L }

                    var processed = 0
                    var verified = 0
                    var skipped = 0
                    var failed = 0

                    for (pkg in targets) {
                        if (!executor.isPrivilegedConnected) {
                            failed++
                            store.appendLog(pkg, resolveLabel(pkg), trigger, "中止剩余批次", GuardActionOutcome.FAILED, "特权通道断开")
                            break
                        }
                        val reason = OmniGuardSafetyGuard.evaluateProtection(
                            packageName = pkg,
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
                        val policy = cfg.perAppPolicy[pkg] ?: cfg.defaultPolicyLevel
                        val res = when (policy) {
                            GuardPolicyLevel.STANDBY -> executor.applyStandby(pkg)
                            GuardPolicyLevel.RESTRICT_BG -> {
                                trackRestrictedBg(pkg)
                                executor.applyRestrictBackground(pkg)
                            }
                            GuardPolicyLevel.HIBERNATE -> executor.applyHibernate(pkg, alsoRestrictBg = false)
                        }
                        processed++
                        when (res.outcome) {
                            GuardActionOutcome.VERIFIED -> verified++
                            GuardActionOutcome.FAILED -> failed++
                            else -> Unit
                        }
                        store.appendLog(pkg, resolveLabel(pkg), trigger, policy.label, res.outcome, res.detail)
                    }

                    val memAfter = executor.readMemorySnapshot().availableKb
                    val summary = GuardBatchSummary(
                        trigger = trigger,
                        processedCount = processed,
                        verifiedCount = verified,
                        skippedCount = skipped,
                        failedCount = failed,
                        dryRun = false,
                        memBeforeKb = memBefore,
                        memAfterKb = memAfter,
                        timestampMs = System.currentTimeMillis()
                    )
                    _lastBatchSummary.value = summary
                    refreshAllInternal()
                    onComplete?.invoke(summary)
                } finally {
                    _isBusy.value = false
                }
            }
        }
    }

    /**
     * 一键还原所有通过本工具设置的待机与 AppOps 后台限制。
     */
    fun restoreAllRestrictions(onComplete: ((String) -> Unit)? = null) {
        scope.launch(Dispatchers.IO) {
            batchMutex.withLock {
                _isBusy.value = true
                try {
                    val cfg = _config.value
                    val targets = (cfg.managedPackages + cfg.restrictedBgTrackedPackages).sorted()
                    var okCount = 0
                    var failCount = 0
                    for (pkg in targets) {
                        if (!executor.isPrivilegedConnected) {
                            failCount++
                            break
                        }
                        val res = executor.clearRestrictBackground(pkg)
                        if (res.outcome != GuardActionOutcome.FAILED) okCount++ else failCount++
                    }
                    updateConfig { it.copy(restrictedBgTrackedPackages = emptySet()) }
                    store.appendLog(
                        packageName = "*",
                        appLabel = "全部应用",
                        trigger = "紧急还原",
                        action = "解除全部待机与后台限制",
                        outcome = if (failCount == 0) GuardActionOutcome.VERIFIED else GuardActionOutcome.COMMAND_OK,
                        detail = "成功 $okCount 项，失败 $failCount 项"
                    )
                    refreshAllInternal()
                    onComplete?.invoke("已还原 $okCount 个应用的后台与待机状态")
                } finally {
                    _isBusy.value = false
                }
            }
        }
    }

    fun openApp(packageName: String) {
        runCatching {
            val intent = context.packageManager.getLaunchIntentForPackage(packageName)
                ?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (intent != null) context.startActivity(intent)
        }
    }

    fun clearLogs() = store.clearLogs()

    private fun trackRestrictedBg(pkg: String) {
        updateConfig { it.copy(restrictedBgTrackedPackages = it.restrictedBgTrackedPackages + pkg) }
    }

    private fun untrackRestrictedBg(pkg: String) {
        updateConfig { it.copy(restrictedBgTrackedPackages = it.restrictedBgTrackedPackages - pkg) }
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
        else -> actionType
    }
}
