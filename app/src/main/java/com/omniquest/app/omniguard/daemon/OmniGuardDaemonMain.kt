package com.omniquest.app.omniguard.daemon

import android.os.Process
import android.os.SystemClock
import com.omniquest.app.omniguard.*
import org.json.JSONArray
import org.json.JSONObject
import java.io.*
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.channels.FileChannel
import java.nio.channels.FileLock
import java.nio.charset.StandardCharsets
import java.security.SecureRandom
import java.util.concurrent.*
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * 独立常驻于 Shell UID (2000) 或 Root (0) 的黑域式后台守护进程：
 * - 完全独立于 OmniQuest App 进程；杀掉 OmniQuest App 后引擎继续在 shell UID 中工作
 * - 订阅 `logcat -b events` 实时监听进程启动、进程死亡、任务移除、前台切换与亮灭屏
 * - 事件流不可用时自动降级为 2.5s 轻量 `dumpsys activity activities` 轮询
 * - 通过 127.0.0.1 本地认证 Socket（token 仅 0600 落盘）向 App 下发实时状态与唤醒链事件
 */
private const val PROTOCOL_VERSION = 1
private const val MAX_EVENTS = 500
private const val VISIBLE_REFRESH_INTERVAL_MS = 30_000L
private const val HEAVY_PROBE_CACHE_TTL_MS = 10_000L
private const val UID_MAP_CACHE_TTL_MS = 300_000L
private const val FALLBACK_POLL_INTERVAL_MS = 2_500L

object OmniGuardDaemonMain {
    @Volatile
    private var fileLock: FileLock? = null

    @JvmStatic
    fun main(args: Array<String>) {
        val uid = Process.myUid()
        if (uid != 2000 && uid != 0) {
            System.err.println("OmniGuardDaemon requires shell (2000) or root (0) uid, got $uid")
            System.exit(1)
        }
        val managerPkg = System.getProperty("omniquest.manager.package")
            ?.takeIf { it == "com.mashiro.omniquest" || it == "com.mashiro.omniquest.debug" }
            ?: "com.mashiro.omniquest.debug"
        val userId = System.getProperty("omniquest.guard.user")?.toIntOrNull()?.takeIf { it >= 0 } ?: 0

        runCatching {
            val clazz = Class.forName("android.ddm.DdmHandleAppName")
            val method = clazz.getMethod("setAppName", String::class.java, Int::class.javaPrimitiveType)
            method.invoke(null, "omniquest_guard", 0)
        }

        val stateDir = stateDirectoryFor(managerPkg)
        if (!stateDir.isDirectory && !stateDir.mkdirs()) {
            System.err.println("Cannot create state directory: ${stateDir.absolutePath}")
            System.exit(2)
        }
        runCatching { android.system.Os.chmod(stateDir.absolutePath, 0b111_000_000) } // 0700

        val lockFile = File(stateDir, "daemon.lock")
        val pidFile = File(stateDir, "daemon.pid")
        if (!acquireSingletonLock(lockFile, pidFile)) {
            System.err.println("Another OmniGuardDaemon instance already holds the lock")
            System.exit(0)
        }

        val engine = ShellGuardDaemonEngine(managerPkg, userId, stateDir)
        engine.startBlocking()
    }

    fun stateDirectoryFor(managerPkg: String): File =
        File("/data/local/tmp/omniquest_guard_$managerPkg")

    private fun acquireSingletonLock(lockFile: File, pidFile: File): Boolean {
        val channel: FileChannel = RandomAccessFile(lockFile, "rw").channel
        var lock = channel.tryLock()
        if (lock == null) {
            // Terminate previous instance cleanly so upgrades / restarts replace old daemon
            runCatching {
                val oldPid = pidFile.takeIf { it.isFile }?.readText()?.trim()?.toIntOrNull()
                if (oldPid != null && oldPid > 1 && oldPid != Process.myPid()) {
                    Process.killProcess(oldPid)
                }
            }
            repeat(20) {
                if (lock != null) return@repeat
                Thread.sleep(100)
                lock = channel.tryLock()
            }
        }
        if (lock == null) {
            channel.close()
            return false
        }
        fileLock = lock
        runCatching { pidFile.writeText(Process.myPid().toString()) }
        return true
    }
}

private class ShellGuardDaemonEngine(
    private val managerPkg: String,
    private val userId: Int,
    private val stateDir: File
) {
    private val running = AtomicBoolean(true)
    private val eventIdGen = AtomicLong(System.currentTimeMillis() * 1000L)
    private val scheduler = Executors.newScheduledThreadPool(3) { r ->
        Thread(r, "omniguard-sched").apply { isDaemon = true }
    }
    private val clientPool = Executors.newCachedThreadPool { r ->
        Thread(r, "omniguard-ipc").apply { isDaemon = true }
    }

    private val configFile = File(stateDir, "config.json")
    private val eventsFile = File(stateDir, "events.jsonl")
    private val endpointFile = File(stateDir, "endpoint.json")

    private val token = generateToken()
    private val startedAtMs = System.currentTimeMillis()

    @Volatile private var config: OmniGuardConfig = loadPersistedConfig()
    @Volatile private var eventStreamActive = false
    @Volatile private var screenOff = false
    @Volatile private var foregroundPackage = ""
    @Volatile private var visiblePackages: Set<String> = emptySet()
    @Volatile private var visibleKnown = false
    @Volatile private var lastLowMemSweepElapsed = 0L

    private val pendingLeaveStop = ConcurrentHashMap<String, ScheduledFuture<*>>()
    private val pendingEscalate = ConcurrentHashMap<String, ScheduledFuture<*>>()
    @Volatile private var pendingScreenOffTask: ScheduledFuture<*>? = null

    private val wakeupTimestampsLastHour = ConcurrentHashMap<String, ArrayDeque<Long>>()
    private val wakeupLastCaller = ConcurrentHashMap<String, String>()
    private val backoffTracker = WakeupBackoffTracker()
    private val eventsRing = ArrayDeque<GuardEvent>()
    private val subscribers = CopyOnWriteArrayList<PrintWriter>()

    // On-demand 10s-cached dynamic probes (audio, vpn, projection)
    @Volatile private var cachedAudioProbe: ProbeResult = ProbeResult()
    @Volatile private var cachedVpnProbe: ProbeResult = ProbeResult()
    @Volatile private var cachedProjectionProbe: ProbeResult = ProbeResult()
    @Volatile private var uidToPackages: Map<Int, List<String>> = emptyMap()
    @Volatile private var uidMapLoadedAtMs: Long = 0L

    private val configLock = Any()
    private val actionLock = Any()

    @Volatile private var logcatProcess: java.lang.Process? = null
    @Volatile private var serverSocket: ServerSocket? = null

    fun startBlocking() {
        loadPersistedEvents()

        // Bind loopback IPC server & publish endpoint.json FIRST so clients connect within ~200ms
        val server = ServerSocket(0, 16, InetAddress.getByName("127.0.0.1"))
        serverSocket = server
        writeEndpointFile(server.localPort)

        // Start logcat -b events listener thread immediately (with automatic fallback polling if logcat unavailable)
        val eventThread = Thread({ runEventLoop() }, "omniguard-events").apply { isDaemon = true }
        eventThread.start()

        // Initialize foreground/visible/screen state & recover persistent restrictions asynchronously
        scheduler.execute {
            runCatching {
                refreshVisiblePackages()
                if (foregroundPackage.isBlank()) {
                    foregroundPackage = queryResumedActivityFallback().orEmpty()
                }
                screenOff = queryInitialScreenOff()
                if (config.enabled && config.entries.isNotEmpty()) {
                    reapplyAllPersistentRestrictions()
                }
                broadcastState()
            }
        }

        // Low-frequency (30s) visible panels check + optional low-memory trigger
        scheduler.scheduleWithFixedDelay({
            runCatching {
                refreshVisiblePackages()
                maybeRunLowMemorySweep()
            }
        }, 30_000L, 30_000L, TimeUnit.MILLISECONDS)

        while (running.get() && !server.isClosed) {
            try {
                val sock = server.accept()
                clientPool.execute { handleClient(sock) }
            } catch (_: IOException) {
                if (!running.get()) break
            }
        }
        cleanup()
    }

    private fun cleanup() {
        runCatching { logcatProcess?.destroy() }
        runCatching { serverSocket?.close() }
        runCatching { endpointFile.delete() }
        scheduler.shutdownNow()
        clientPool.shutdownNow()
    }

    // region Event Loop (logcat -b events + fallback polling)

    private fun runEventLoop() {
        var consecutiveFailures = 0
        while (running.get()) {
            try {
                val proc = ProcessBuilder("logcat", "-b", "events", "-T", "1")
                    .redirectErrorStream(true)
                    .start()
                logcatProcess = proc
                eventStreamActive = true
                consecutiveFailures = 0
                broadcastState()

                BufferedReader(InputStreamReader(proc.inputStream, StandardCharsets.UTF_8)).use { reader ->
                    while (running.get()) {
                        val line = reader.readLine() ?: break
                        val event = EventLogParser.parseLine(line) ?: continue
                        handleSystemEvent(event)
                    }
                }
                proc.waitFor(2, TimeUnit.SECONDS)
            } catch (_: Throwable) {
                // Fall through to fallback polling
            } finally {
                eventStreamActive = false
                logcatProcess = null
                broadcastState()
            }

            if (!running.get()) break
            consecutiveFailures++
            // Fallback: 2.5s lightweight polling for ~30s before retrying logcat -b events
            val retryPolls = (12 * consecutiveFailures.coerceAtMost(3))
            runFallbackPolling(retryPolls)
        }
    }

    private fun runFallbackPolling(iterations: Int) {
        var lastRunningManaged = emptySet<String>()
        repeat(iterations) {
            if (!running.get()) return
            runCatching {
                val fg = queryResumedActivityFallback()
                if (!fg.isNullOrBlank() && fg != foregroundPackage) {
                    handleForegroundTransition(fg)
                }
                val cfg = config
                if (cfg.enabled && cfg.entries.isNotEmpty()) {
                    val ps = runShellSync("ps -A -o PID,RSS,NAME", 3_000L).getOrNull().orEmpty()
                    val rss = OmniGuardSafetyGuard.parseProcessRssKb(ps)
                    val nowRunningManaged = cfg.entries.keys.filter { (rss[it] ?: 0L) > 0L }.toSet()
                    val newlyStarted = nowRunningManaged - lastRunningManaged
                    lastRunningManaged = nowRunningManaged
                    for (pkg in newlyStarted) {
                        if (pkg != foregroundPackage && pkg !in visiblePackages) {
                            handleBackgroundWakeup(pkg, hostingType = "process", hostingComponent = pkg, callerHint = null)
                        }
                    }
                }
            }
            try {
                Thread.sleep(2_500L)
            } catch (_: InterruptedException) {
                return
            }
        }
    }

    private fun handleSystemEvent(event: SystemEvent) {
        when (event) {
            is SystemEvent.ResumedActivity -> {
                if (event.userId == userId || event.userId == 0) {
                    handleForegroundTransition(event.packageName)
                }
            }
            is SystemEvent.TaskRemoved -> {
                if (event.userId == userId || event.userId == 0) {
                    handleTaskRemoved(event.packageName)
                }
            }
            is SystemEvent.ActivityStopped -> {
                if (event.userId == userId || event.userId == 0) {
                    handleActivityStopped(event.packageName)
                }
            }
            is SystemEvent.ProcStart -> {
                if (event.userId == userId || event.userId == 0) {
                    handleProcStart(event)
                }
            }
            is SystemEvent.ProcDied -> {
                // Track process death if needed; no rollback ever
            }
            is SystemEvent.ScreenState -> {
                handleScreenStateChanged(event.screenOn)
            }
        }
    }

    private fun handleForegroundTransition(nextPkg: String) {
        val prev = foregroundPackage
        if (prev == nextPkg) return
        foregroundPackage = nextPkg

        // Returning to foreground cancels pending timers and resets backoff
        pendingLeaveStop.remove(nextPkg)?.cancel(false)
        pendingEscalate.remove(nextPkg)?.cancel(false)
        backoffTracker.clear(nextPkg)

        val cfg = config
        if (cfg.enabled && prev.isNotBlank() && prev in cfg.entries) {
            // Check visible panels before treating as background
            scheduler.execute {
                refreshVisiblePackages()
                if (prev != foregroundPackage && prev !in visiblePackages) {
                    onManagedPackageLeftForeground(prev, cfg.entries[prev] ?: return@execute, cfg)
                }
            }
        }
        broadcastState()
    }

    private fun handleActivityStopped(pkg: String) {
        val cfg = config
        if (!cfg.enabled) return
        val entry = cfg.entries[pkg] ?: return
        if (pendingLeaveStop.containsKey(pkg)) return
        // Quest 3 multi-panel: an activity becoming invisible / stopped triggers leave-foreground
        // even when HomeActivity was already resumed alongside it.
        scheduler.schedule({
            refreshVisiblePackages()
            val latest = config
            val latestEntry = latest.entries[pkg] ?: return@schedule
            if (!latest.enabled) return@schedule
            if (pkg in visiblePackages) return@schedule
            if (foregroundPackage == pkg) {
                foregroundPackage = queryResumedActivityFallback().orEmpty()
                if (foregroundPackage == pkg) return@schedule
            }
            onManagedPackageLeftForeground(pkg, latestEntry, latest)
        }, 300L, TimeUnit.MILLISECONDS)
    }

    private fun handleTaskRemoved(pkg: String) {
        val cfg = config
        if (!cfg.enabled) return
        val entry = cfg.entries[pkg] ?: return
        pendingLeaveStop.remove(pkg)?.cancel(false)
        scheduler.schedule({
            refreshVisiblePackages()
            if (pkg == foregroundPackage || pkg in visiblePackages) return@schedule
            when (entry.mode) {
                GuardMode.FORCE_STOP -> enforceSingle(pkg, entry, trigger = "任务移除", wantForceStop = true)
                GuardMode.STANDBY -> enforceSingle(pkg, entry, trigger = "任务移除", wantForceStop = false)
            }
        }, 500L, TimeUnit.MILLISECONDS)
    }

    private fun onManagedPackageLeftForeground(pkg: String, entry: GuardEntry, cfg: OmniGuardConfig) {
        if (!cfg.enabled || pkg !in config.entries) return
        when (entry.mode) {
            GuardMode.STANDBY -> {
                // 待机模式：离开前台立即 make-uid-idle + set-inactive
                enforceSingle(pkg, entry, trigger = "离开前台", wantForceStop = false)
                // 可选超时升级：待机满 M 分钟自动强停
                if (entry.escalateMinutes > 0) {
                    pendingEscalate.remove(pkg)?.cancel(false)
                    pendingEscalate[pkg] = scheduler.schedule({
                        pendingEscalate.remove(pkg)
                        val latest = config
                        val latestEntry = latest.entries[pkg] ?: return@schedule
                        if (!latest.enabled) return@schedule
                        refreshVisiblePackages()
                        if (pkg == foregroundPackage || pkg in visiblePackages) return@schedule
                        enforceSingle(pkg, latestEntry, trigger = "待机超时升级 (${latestEntry.escalateMinutes}m)", wantForceStop = true)
                    }, entry.escalateMinutes.coerceIn(1, 360) * 60_000L, TimeUnit.MILLISECONDS)
                }
            }
            GuardMode.FORCE_STOP -> {
                // 强停模式：离开前台 N 秒后 force-stop
                pendingLeaveStop.remove(pkg)?.cancel(false)
                val delayMs = cfg.leaveDelaySeconds.coerceIn(1, 60) * 1_000L
                pendingLeaveStop[pkg] = scheduler.schedule({
                    pendingLeaveStop.remove(pkg)
                    val latest = config
                    val latestEntry = latest.entries[pkg] ?: return@schedule
                    if (!latest.enabled) return@schedule
                    refreshVisiblePackages()
                    if (pkg == foregroundPackage || pkg in visiblePackages) return@schedule
                    enforceSingle(pkg, latestEntry, trigger = "离开前台 (${latest.leaveDelaySeconds}s)", wantForceStop = true)
                }, delayMs, TimeUnit.MILLISECONDS)
            }
        }
    }

    private fun handleProcStart(event: SystemEvent.ProcStart) {
        val cfg = config
        if (!cfg.enabled) return
        val pkg = event.packageName
        if (pkg !in cfg.entries) return

        // Activity launch means the user is opening the app — cancel suppression timers!
        if (event.isActivityLaunch) {
            pendingLeaveStop.remove(pkg)?.cancel(false)
            pendingEscalate.remove(pkg)?.cancel(false)
            backoffTracker.clear(pkg)
            return
        }

        if (pkg == foregroundPackage || pkg in visiblePackages) return

        scheduler.execute {
            handleBackgroundWakeup(
                pkg = pkg,
                hostingType = event.hostingType,
                hostingComponent = event.hostingComponent,
                callerHint = null
            )
        }
    }

    private fun handleBackgroundWakeup(
        pkg: String,
        hostingType: String,
        hostingComponent: String,
        callerHint: String?
    ) {
        val cfg = config
        if (!cfg.enabled) return
        val entry = cfg.entries[pkg] ?: return
        if (pkg == foregroundPackage || pkg in visiblePackages) return

        val nowMs = System.currentTimeMillis()
        recordHourlyWakeup(pkg, nowMs)

        val caller = callerHint ?: resolveWakeupCaller(pkg, hostingType, hostingComponent)
        if (!caller.isNullOrBlank()) {
            wakeupLastCaller[pkg] = caller
        }

        val backoff = backoffTracker.recordWakeup(pkg, nowMs)
        if (!backoff.shouldSuppress) {
            if (backoff.shouldEmitAlert) {
                emitEvent(
                    GuardEvent(
                        id = eventIdGen.incrementAndGet(),
                        timestampMs = nowMs,
                        packageName = pkg,
                        trigger = "后台拉起拦截",
                        action = "退避告警",
                        outcome = GuardOutcome.RESTARTED_BY,
                        detail = "1 分钟内被拉起 ${backoff.recentCount} 次，已暂停重复强停并继续保持后台限制",
                        callerPackage = caller,
                        hostingType = hostingType,
                        hostingComponent = hostingComponent
                    )
                )
                broadcastState()
            }
            return
        }

        // 强停模式在 1 秒内立即再次强停；待机模式执行 make-uid-idle + set-inactive
        val wantForceStop = entry.mode == GuardMode.FORCE_STOP
        enforceSingle(
            pkg = pkg,
            entry = entry,
            trigger = "后台拉起拦截",
            wantForceStop = wantForceStop,
            callerPackage = caller,
            hostingType = hostingType,
            hostingComponent = hostingComponent
        )
    }

    private fun handleScreenStateChanged(isOn: Boolean) {
        screenOff = !isOn
        pendingScreenOffTask?.cancel(false)
        pendingScreenOffTask = null
        broadcastState()

        if (!isOn) {
            val cfg = config
            if (cfg.enabled && cfg.screenOffMinutes > 0 && cfg.entries.isNotEmpty()) {
                val delayMs = cfg.screenOffMinutes.coerceIn(1, 60) * 60_000L
                pendingScreenOffTask = scheduler.schedule({
                    if (!screenOff) return@schedule
                    val latest = config
                    if (!latest.enabled || latest.entries.isEmpty()) return@schedule
                    enforceBatchInternal(
                        pkgs = latest.entries.keys,
                        reason = "息屏/摘头显 (${latest.screenOffMinutes}m) 批量强停",
                        launchTargetPackage = null,
                        forceAllToStop = true
                    )
                }, delayMs, TimeUnit.MILLISECONDS)
            }
        }
    }

    private fun maybeRunLowMemorySweep() {
        val cfg = config
        if (!cfg.enabled || !cfg.lowMemAutoEnabled || cfg.entries.isEmpty()) return
        val nowElapsed = SystemClock.elapsedRealtime()
        if (nowElapsed - lastLowMemSweepElapsed < 5 * 60_000L) return
        val mem = readMemorySnapshot()
        if (mem.totalKb <= 0L || mem.availableMb >= cfg.lowMemThresholdMb) return
        lastLowMemSweepElapsed = nowElapsed
        val ps = runShellSync("ps -A -o PID,RSS,NAME", 3_000L).getOrNull().orEmpty()
        val rss = OmniGuardSafetyGuard.parseProcessRssKb(ps)
        val targets = cfg.entries.keys
            .filter { (rss[it] ?: 0L) > 0L && it != foregroundPackage && it !in visiblePackages }
            .sortedByDescending { rss[it] ?: 0L }
            .take(5)
            .toSet()
        if (targets.isNotEmpty()) {
            enforceBatchInternal(targets, "低内存保护 (<${cfg.lowMemThresholdMb}MB)", null, forceAllToStop = true)
        }
    }

    // endregion

    // region Enforcement & Persistent Restrictions (Shell UID direct execution)

    private fun reapplyAllPersistentRestrictions() {
        val cfg = config
        for ((pkg, entry) in cfg.entries) {
            if (!running.get()) break
            applyPersistentRestrictionSync(pkg, entry)
        }
    }

    private fun applyPersistentRestrictionSync(pkg: String, entry: GuardEntry): GuardActionResult {
        val existingOrig = config.originalModes[pkg]
        val (res, recorded) = applyPersistentRestrictionBatchedShell(pkg, entry, existingOrig)
        if (recorded != null) {
            synchronized(configLock) {
                if (pkg !in config.originalModes) {
                    config = config.copy(originalModes = config.originalModes + (pkg to recorded))
                    persistConfig(config)
                }
            }
        }
        return res
    }

    /**
     * 单次 `sh -c` 合并完成「读取原值 + 写入 AppOps/待机分组 + 回读核验」，
     * 避免每个应用 fork 9 个子进程，把单包耗时从 ~700ms 降至 ~60ms。
     */
    private fun applyPersistentRestrictionBatchedShell(
        pkg: String,
        entry: GuardEntry,
        existingOrig: OriginalAppState?
    ): Pair<GuardActionResult, OriginalAppState?> {
        if (!OmniGuardSafetyGuard.isValidPackageName(pkg)) {
            return GuardActionResult(pkg, GuardOutcome.FAILED, "无效包名") to null
        }
        val t = "--user $userId $pkg"
        val origAny = GuardCommands.sanitizeAppOpMode(existingOrig?.runAnyInBackground)
        val origBucket = GuardCommands.sanitizeBucket(existingOrig?.standbyBucket)
        val script = buildString {
            if (existingOrig == null) {
                append("echo '@@ORIG_BG'; cmd appops get $t RUN_IN_BACKGROUND 2>/dev/null; ")
                append("echo '@@ORIG_ANY'; cmd appops get $t RUN_ANY_IN_BACKGROUND 2>/dev/null; ")
                append("echo '@@ORIG_BKT'; am get-standby-bucket $t 2>/dev/null; ")
            }
            append("cmd appops set $t RUN_IN_BACKGROUND ignore; ")
            if (entry.allowSync) {
                if (existingOrig != null) {
                    append("cmd appops set $t RUN_ANY_IN_BACKGROUND $origAny; ")
                    append("am set-standby-bucket $t $origBucket; ")
                }
            } else {
                append("cmd appops set $t RUN_ANY_IN_BACKGROUND ignore; ")
                append("am set-standby-bucket $t restricted; ")
            }
            append("echo '@@AFTER_BG'; cmd appops get $t RUN_IN_BACKGROUND 2>/dev/null; ")
            append("echo '@@AFTER_ANY'; cmd appops get $t RUN_ANY_IN_BACKGROUND 2>/dev/null; ")
            append("echo '@@AFTER_BKT'; am get-standby-bucket $t 2>/dev/null")
        }
        val out = runShellSync(script, 6_000L).getOrNull()
            ?: return GuardActionResult(pkg, GuardOutcome.FAILED, "批量写入后台限制执行失败") to null

        fun section(marker: String): String {
            val start = out.indexOf(marker)
            if (start < 0) return ""
            val bodyStart = start + marker.length
            val next = out.indexOf("@@", bodyStart)
            return (if (next < 0) out.substring(bodyStart) else out.substring(bodyStart, next)).trim()
        }

        val recorded = if (existingOrig == null) {
            val bg = appOpMode(section("@@ORIG_BG"), "RUN_IN_BACKGROUND")
            val any = appOpMode(section("@@ORIG_ANY"), "RUN_ANY_IN_BACKGROUND")
            val bkt = standbyName(section("@@ORIG_BKT"))
            OriginalAppState(bg, any, bkt).takeIf { bg != null || any != null || bkt != null }
        } else null

        val afterBg = appOpMode(section("@@AFTER_BG"), "RUN_IN_BACKGROUND")
        val afterAny = appOpMode(section("@@AFTER_ANY"), "RUN_ANY_IN_BACKGROUND")
        val afterBkt = standbyName(section("@@AFTER_BKT"))

        val bgOk = afterBg == "ignore"
        val result = if (entry.allowSync) {
            if (bgOk) GuardActionResult(pkg, GuardOutcome.RESTRICTED, "已限制 RUN_IN_BACKGROUND（保留同步/推送）")
            else GuardActionResult(pkg, GuardOutcome.FAILED, "写入 RUN_IN_BACKGROUND=ignore 未通过回读")
        } else {
            val anyOk = afterAny == "ignore"
            val bktOk = afterBkt == "restricted"
            when {
                bgOk && anyOk && bktOk -> GuardActionResult(
                    pkg,
                    GuardOutcome.RESTRICTED,
                    "已写入后台限制（AppOps ignore + restricted 分组）"
                )
                !bgOk -> GuardActionResult(pkg, GuardOutcome.FAILED, "写入 RUN_IN_BACKGROUND=ignore 未通过回读")
                !anyOk -> GuardActionResult(pkg, GuardOutcome.FAILED, "写入 RUN_ANY_IN_BACKGROUND=ignore 未通过回读")
                else -> GuardActionResult(pkg, GuardOutcome.FAILED, "写入 restricted 待机分组未通过回读")
            }
        }
        return result to recorded
    }

    private fun restoreSingleSync(pkg: String): GuardActionResult {
        synchronized(actionLock) {
            val original = config.originalModes[pkg]
            return kotlinx.coroutines.runBlocking {
                GuardCommands(pkg, userId) { cmd -> runShellSync(cmd, 4_000L) }.restoreOriginal(original)
            }
        }
    }

    private fun enforceSingle(
        pkg: String,
        entry: GuardEntry,
        trigger: String,
        wantForceStop: Boolean,
        launchTargetPackage: String? = null,
        callerPackage: String? = null,
        hostingType: String? = null,
        hostingComponent: String? = null
    ): GuardActionResult {
        synchronized(actionLock) {
            val memBefore = readMemorySnapshot().availableKb
            val snapshot = probeDynamicOnDemand(needHeavy = wantForceStop)
            val decision = OmniGuardSafetyGuard.evaluateDynamicDecision(
                packageName = pkg,
                entry = entry,
                dynamic = snapshot,
                foregroundPackage = foregroundPackage,
                launchTargetPackage = launchTargetPackage,
                isStaticVpnApp = false
            )

            val result: GuardActionResult
            val actionLabel: String
            when {
                wantForceStop && decision.allowForceStop -> {
                    actionLabel = "强停"
                    result = kotlinx.coroutines.runBlocking {
                        GuardCommands(pkg, userId) { cmd -> runShellSync(cmd, 4_000L) }.applyForceStop {
                            isProcessAlive(pkg)
                        }
                    }
                }
                decision.allowStandby -> {
                    actionLabel = if (wantForceStop) "降级待机" else "待机"
                    val standbyRes = kotlinx.coroutines.runBlocking {
                        GuardCommands(pkg, userId) { cmd -> runShellSync(cmd, 4_000L) }.applyStandby()
                    }
                    result = if (wantForceStop && decision.detail.isNotBlank()) {
                        standbyRes.copy(detail = "${decision.detail}；${standbyRes.detail}")
                    } else standbyRes
                }
                else -> {
                    actionLabel = "动态保护跳过"
                    result = GuardActionResult(pkg, GuardOutcome.SKIPPED, decision.detail.ifBlank { decision.reason.label })
                }
            }

            val memAfter = readMemorySnapshot().availableKb
            emitEvent(
                GuardEvent(
                    id = eventIdGen.incrementAndGet(),
                    timestampMs = System.currentTimeMillis(),
                    packageName = pkg,
                    trigger = trigger,
                    action = actionLabel,
                    outcome = result.outcome,
                    detail = result.detail,
                    callerPackage = callerPackage,
                    hostingType = hostingType,
                    hostingComponent = hostingComponent,
                    memBeforeKb = memBefore.takeIf { it > 0L },
                    memAfterKb = memAfter.takeIf { it > 0L }
                )
            )
            broadcastState()
            return result
        }
    }

    private fun enforceBatchInternal(
        pkgs: Set<String>,
        reason: String,
        launchTargetPackage: String?,
        forceAllToStop: Boolean = false
    ): GuardBatchSummary {
        val memBefore = readMemorySnapshot().availableKb
        refreshVisiblePackages()
        val cfg = config
        var processed = 0
        var verified = 0
        var skipped = 0
        var failed = 0
        var restarted = 0
        val stoppedPkgs = mutableSetOf<String>()

        for (pkg in pkgs) {
            if (!OmniGuardSafetyGuard.isValidPackageName(pkg)) continue
            if (OmniGuardSafetyGuard.isHardProtectedCorePackage(pkg, managerPkg)) {
                skipped++
                continue
            }
            val entry = cfg.entries[pkg] ?: GuardEntry(mode = GuardMode.FORCE_STOP)
            val wantStop = forceAllToStop || entry.mode == GuardMode.FORCE_STOP
            val res = enforceSingle(
                pkg = pkg,
                entry = entry,
                trigger = reason,
                wantForceStop = wantStop,
                launchTargetPackage = launchTargetPackage
            )
            when (res.outcome) {
                GuardOutcome.SKIPPED -> skipped++
                GuardOutcome.STOPPED, GuardOutcome.RESTRICTED -> {
                    processed++
                    verified++
                    stoppedPkgs += pkg
                }
                GuardOutcome.RESTARTED_BY -> {
                    processed++
                    restarted++
                    stoppedPkgs += pkg
                }
                GuardOutcome.FAILED -> {
                    processed++
                    failed++
                }
            }
        }
        val memAfter = readMemorySnapshot().availableKb
        return GuardBatchSummary(
            trigger = reason,
            processedCount = processed,
            verifiedCount = verified,
            skippedCount = skipped,
            failedCount = failed,
            restartedCount = restarted,
            dryRun = false,
            memBeforeKb = memBefore,
            memAfterKb = memAfter,
            timestampMs = System.currentTimeMillis(),
            hibernatedPackages = stoppedPkgs
        )
    }

    // endregion

    // region Independent On-Demand Probes (10s TTL cache, never veto whole cycle)

    private fun refreshVisiblePackages() {
        val out = runShellSync("dumpsys window visible-apps", 3_000L).getOrNull()
        val res = OmniGuardSafetyGuard.parseVisibleAppsProbe(out)
        visibleKnown = res.known
        if (res.known) visiblePackages = res.packages
    }

    private fun probeDynamicOnDemand(needHeavy: Boolean): DynamicProtectionSnapshot {
        val now = System.currentTimeMillis()
        val visProbe = ProbeResult(known = visibleKnown, packages = visiblePackages, sampledAtMs = now)
        if (!needHeavy) {
            return DynamicProtectionSnapshot(
                visible = visProbe,
                activeVpn = cachedVpnProbe,
                playingAudio = cachedAudioProbe,
                activeCastOrRecord = cachedProjectionProbe,
                sampledAtMs = now
            )
        }

        if (now - cachedAudioProbe.sampledAtMs > HEAVY_PROBE_CACHE_TTL_MS) {
            cachedAudioProbe = probeAudioIndependent(now)
        }
        if (now - cachedVpnProbe.sampledAtMs > HEAVY_PROBE_CACHE_TTL_MS) {
            cachedVpnProbe = probeVpnIndependent(now)
        }
        if (now - cachedProjectionProbe.sampledAtMs > HEAVY_PROBE_CACHE_TTL_MS) {
            cachedProjectionProbe = probeProjectionIndependent(now)
        }
        return DynamicProtectionSnapshot(
            visible = visProbe,
            activeVpn = cachedVpnProbe,
            playingAudio = cachedAudioProbe,
            activeCastOrRecord = cachedProjectionProbe,
            sampledAtMs = now
        )
    }

    private fun probeAudioIndependent(now: Long): ProbeResult {
        val mediaOut = runShellSync("dumpsys media_session", 3_000L).getOrNull()
        val mediaPkgs = mediaOut?.let { OmniGuardSafetyGuard.parsePlayingMediaPackages(it) }.orEmpty()
        val audioOut = runShellSync("dumpsys audio", 3_000L).getOrNull()
        val parsed = OmniGuardSafetyGuard.parsePlayingAudioUids(audioOut)
        if (!parsed.known) {
            return ProbeResult(known = false, packages = mediaPkgs, error = parsed.error ?: "音频状态未知", sampledAtMs = now)
        }
        val uidPkgs = resolveUidsToPackages(parsed.uids)
        return ProbeResult(known = true, packages = mediaPkgs + uidPkgs, sampledAtMs = now)
    }

    private fun probeVpnIndependent(now: Long): ProbeResult {
        val out = runShellSync("dumpsys connectivity", 3_000L).getOrNull()
        if (out.isNullOrBlank() || out.contains("Permission Denial", true)) {
            return ProbeResult(known = false, error = "VPN 状态未知", sampledAtMs = now)
        }
        val uids = OmniGuardSafetyGuard.parseActiveVpnUids(out)
        val pkgs = resolveUidsToPackages(uids)
        return ProbeResult(known = true, packages = pkgs, sampledAtMs = now)
    }

    private fun probeProjectionIndependent(now: Long): ProbeResult {
        val out = runShellSync("dumpsys media_projection", 3_000L).getOrNull()
        val owners = OmniGuardSafetyGuard.parseProjectionOwners(out)
            ?: return ProbeResult(known = false, error = "投屏状态未知", sampledAtMs = now)
        return ProbeResult(known = true, packages = owners, sampledAtMs = now)
    }

    private fun resolveUidsToPackages(uids: Set<Int>): Set<String> {
        if (uids.isEmpty()) return emptySet()
        val now = System.currentTimeMillis()
        if (uidToPackages.isEmpty() || now - uidMapLoadedAtMs > UID_MAP_CACHE_TTL_MS || uids.any { it !in uidToPackages }) {
            val out = runShellSync("pm list packages -U --user $userId", 4_000L).getOrNull().orEmpty()
            val map = HashMap<Int, MutableList<String>>()
            for (line in out.lineSequence()) {
                // package:com.foo.bar uid:10123
                if (!line.startsWith("package:")) continue
                val pkg = line.substringAfter("package:").substringBefore(' ').trim()
                val uid = line.substringAfter("uid:", "").trim().substringBefore(' ').toIntOrNull() ?: continue
                if (OmniGuardSafetyGuard.isValidPackageName(pkg)) {
                    map.getOrPut(uid) { mutableListOf() }.add(pkg)
                }
            }
            if (map.isNotEmpty()) {
                uidToPackages = map
                uidMapLoadedAtMs = now
            }
        }
        return uids.flatMap { uidToPackages[it].orEmpty() }.toSet()
    }

    private fun resolveWakeupCaller(pkg: String, hostingType: String, hostingComponent: String): String? {
        // Check if component itself belongs to a different package
        val compPkg = hostingComponent.substringBefore('/').trim()
        if (compPkg.isNotBlank() && compPkg != pkg && OmniGuardSafetyGuard.isValidPackageName(compPkg)) {
            return compPkg
        }
        // For service / bound wakeup, quickly inspect `dumpsys activity services <pkg>` to find binding client
        if (hostingType.contains("service", ignoreCase = true) || hostingType.contains("provider", ignoreCase = true)) {
            val dump = runShellSync("dumpsys activity services $pkg", 2_000L).getOrNull().orEmpty()
            EventLogParser.parseServiceWakeupCaller(dump, pkg)?.let { return it }
        }
        return null
    }

    private fun queryResumedActivityFallback(): String? {
        val out = runShellSync("dumpsys activity activities", 3_000L).getOrNull().orEmpty()
        return EventLogParser.parseResumedActivityDump(out)
    }

    private fun queryInitialScreenOff(): Boolean {
        val out = runShellSync("dumpsys power", 2_500L).getOrNull().orEmpty()
        return out.contains("mWakefulness=Asleep") || out.contains("mWakefulness=Dozing")
    }

    private fun isProcessAlive(pkg: String): Boolean {
        val ps = runShellSync("ps -A -o PID,RSS,NAME", 2_500L).getOrNull().orEmpty()
        if (!ps.contains("system_server")) return false
        return pkg in OmniGuardSafetyGuard.parseProcessRssKb(ps)
    }

    private fun readMemorySnapshot(): MemorySnapshot {
        val text = runCatching { File("/proc/meminfo").readText() }.getOrDefault("")
        return OmniGuardSafetyGuard.parseProcMemInfo(text)
    }

    private fun runShellSync(command: String, timeoutMs: Long): Result<String> {
        return try {
            val proc = ProcessBuilder("sh", "-c", command).redirectErrorStream(true).start()
            val future = clientPool.submit<String> {
                proc.inputStream.bufferedReader(StandardCharsets.UTF_8).use { it.readText() }
            }
            val finished = proc.waitFor(timeoutMs, TimeUnit.MILLISECONDS)
            if (!finished) {
                proc.destroyForcibly()
                future.cancel(true)
                return Result.failure(IllegalStateException("timeout: $command"))
            }
            val text = runCatching { future.get(1, TimeUnit.SECONDS) }.getOrDefault("")
            if (proc.exitValue() == 0) Result.success(text)
            else Result.failure(IllegalStateException(text.ifBlank { "exit=${proc.exitValue()}" }))
        } catch (e: Throwable) {
            Result.failure(e)
        }
    }

    // endregion

    // region IPC Server (Authenticated 127.0.0.1 NDJSON)

    private fun handleClient(socket: Socket) {
        try {
            socket.soTimeout = 15_000
            val reader = BufferedReader(InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8))
            val writer = PrintWriter(BufferedWriter(OutputStreamWriter(socket.getOutputStream(), StandardCharsets.UTF_8)), true)

            val firstLine = reader.readLine() ?: return
            val authObj = runCatching { JSONObject(firstLine) }.getOrNull()
            if (authObj == null || authObj.optString("token") != token) {
                writer.println(JSONObject().put("ok", false).put("error", "unauthorized").toString())
                return
            }

            val cmd = authObj.optString("cmd")
            if (cmd == "subscribe") {
                socket.soTimeout = 0
                writer.println(JSONObject().put("type", "state").put("state", encodeStateJson()).toString())
                subscribers.add(writer)
                try {
                    while (running.get() && !socket.isClosed) {
                        val ping = reader.readLine() ?: break
                        if (ping.contains("ping")) {
                            writer.println(JSONObject().put("type", "pong").toString())
                        }
                    }
                } finally {
                    subscribers.remove(writer)
                }
                return
            }

            val reply = dispatchCommand(cmd, authObj)
            writer.println(reply.toString())
        } catch (_: Throwable) {
        } finally {
            runCatching { socket.close() }
        }
    }

    private fun dispatchCommand(cmd: String, req: JSONObject): JSONObject {
        return when (cmd) {
            "ping", "get_state" -> JSONObject()
                .put("ok", true)
                .put("state", encodeStateJson())
                .put("wakeups", encodeWakeupSummaryJson())

            "get_events" -> {
                val limit = req.optInt("limit", 200).coerceIn(1, MAX_EVENTS)
                val arr = JSONArray()
                synchronized(eventsRing) {
                    eventsRing.take(limit).forEach { arr.put(encodeEventJson(it)) }
                }
                JSONObject().put("ok", true).put("events", arr)
            }

            "push_config" -> {
                val incoming = decodeConfigJson(req.getJSONObject("config"))
                val previous: OmniGuardConfig
                synchronized(configLock) {
                    previous = config
                    // Preserve daemon-recorded originalModes if client didn't have them yet
                    val mergedOriginals = config.originalModes + incoming.originalModes
                    config = incoming.copy(originalModes = mergedOriginals)
                    persistConfig(config)
                }
                // Apply persistent restrictions for newly added or modified entries when enabled
                if (config.enabled) {
                    for ((pkg, entry) in config.entries) {
                        if (previous.entries[pkg] != entry || !previous.enabled) {
                            scheduler.execute { applyPersistentRestrictionSync(pkg, entry) }
                        }
                    }
                }
                // Cancel timers for removed entries
                for (removed in previous.entries.keys - config.entries.keys) {
                    pendingLeaveStop.remove(removed)?.cancel(false)
                    pendingEscalate.remove(removed)?.cancel(false)
                    backoffTracker.clear(removed)
                }
                broadcastState()
                JSONObject().put("ok", true).put("state", encodeStateJson())
            }

            "enroll_batch" -> {
                val pkgsArr = req.optJSONArray("pkgs") ?: JSONArray()
                val entry = decodeEntryJson(req.optJSONObject("entry"))
                val validPkgs = buildList {
                    for (i in 0 until pkgsArr.length()) {
                        val p = pkgsArr.optString(i)
                        if (OmniGuardSafetyGuard.isValidPackageName(p) &&
                            !OmniGuardSafetyGuard.isHardProtectedCorePackage(p, managerPkg)
                        ) add(p)
                    }
                }
                val batchPool = Executors.newFixedThreadPool(4)
                val outcomes = try {
                    val futures = validPkgs.map { pkg ->
                        batchPool.submit<Triple<String, GuardActionResult, OriginalAppState?>> {
                            val (res, rec) = applyPersistentRestrictionBatchedShell(pkg, entry, config.originalModes[pkg])
                            Triple(pkg, res, rec)
                        }
                    }
                    futures.mapNotNull { runCatching { it.get(15, TimeUnit.SECONDS) }.getOrNull() }
                } finally {
                    batchPool.shutdownNow()
                }
                val enrolledMap = linkedMapOf<String, GuardEntry>()
                val newOriginals = linkedMapOf<String, OriginalAppState>()
                val resultsObj = JSONObject()
                val origReplyObj = JSONObject()
                val nowMs = System.currentTimeMillis()
                for ((pkg, res, rec) in outcomes) {
                    resultsObj.put(pkg, JSONObject().put("outcome", res.outcome.name).put("detail", res.detail))
                    if (res.outcome.isSuccessOrSuppressed) {
                        enrolledMap[pkg] = entry
                        if (rec != null && pkg !in config.originalModes) {
                            newOriginals[pkg] = rec
                            origReplyObj.put(pkg, encodeOriginalJson(rec))
                        }
                    }
                }
                if (enrolledMap.isNotEmpty()) {
                    synchronized(configLock) {
                        config = config.copy(
                            entries = config.entries + enrolledMap,
                            originalModes = config.originalModes + newOriginals
                        )
                        persistConfig(config)
                    }
                    emitEvent(
                        GuardEvent(
                            id = eventIdGen.incrementAndGet(),
                            timestampMs = nowMs,
                            packageName = if (enrolledMap.size == 1) enrolledMap.keys.first() else "*",
                            trigger = "批量加入黑域名单",
                            action = "写入持久限制 (${entry.mode.label}) ×${enrolledMap.size}",
                            outcome = GuardOutcome.RESTRICTED,
                            detail = "一次性完成 ${enrolledMap.size} 个应用后台限制写入与回读"
                        )
                    )
                    broadcastState()
                }
                JSONObject()
                    .put("ok", true)
                    .put("enrolled", JSONArray(enrolledMap.keys.sorted()))
                    .put("results", resultsObj)
                    .put("originals", origReplyObj)
                    .put("state", encodeStateJson())
            }

            "enroll" -> {
                val pkg = req.optString("pkg")
                val entry = decodeEntryJson(req.optJSONObject("entry"))
                if (!OmniGuardSafetyGuard.isValidPackageName(pkg) ||
                    OmniGuardSafetyGuard.isHardProtectedCorePackage(pkg, managerPkg)
                ) {
                    return JSONObject().put("ok", false).put("outcome", GuardOutcome.FAILED.name)
                        .put("detail", "目标受硬保护，不可加入黑域名单")
                }
                val res = applyPersistentRestrictionSync(pkg, entry)
                if (res.outcome.isSuccessOrSuppressed) {
                    synchronized(configLock) {
                        config = config.copy(entries = config.entries + (pkg to entry))
                        persistConfig(config)
                    }
                    emitEvent(
                        GuardEvent(
                            id = eventIdGen.incrementAndGet(),
                            timestampMs = System.currentTimeMillis(),
                            packageName = pkg,
                            trigger = "加入黑域名单",
                            action = "写入持久限制 (${entry.mode.label})",
                            outcome = res.outcome,
                            detail = res.detail
                        )
                    )
                    broadcastState()
                }
                JSONObject()
                    .put("ok", res.outcome.isSuccessOrSuppressed)
                    .put("outcome", res.outcome.name)
                    .put("detail", res.detail)
                    .put("original", config.originalModes[pkg]?.let(::encodeOriginalJson))
            }

            "unenroll" -> {
                val pkg = req.optString("pkg")
                pendingLeaveStop.remove(pkg)?.cancel(false)
                pendingEscalate.remove(pkg)?.cancel(false)
                backoffTracker.clear(pkg)
                val res = restoreSingleSync(pkg)
                synchronized(configLock) {
                    config = config.copy(
                        entries = config.entries - pkg,
                        originalModes = if (res.outcome != GuardOutcome.FAILED) config.originalModes - pkg else config.originalModes
                    )
                    persistConfig(config)
                }
                emitEvent(
                    GuardEvent(
                        id = eventIdGen.incrementAndGet(),
                        timestampMs = System.currentTimeMillis(),
                        packageName = pkg,
                        trigger = "移出黑域名单",
                        action = "还原原始限制",
                        outcome = res.outcome,
                        detail = res.detail
                    )
                )
                broadcastState()
                JSONObject()
                    .put("ok", res.outcome != GuardOutcome.FAILED)
                    .put("outcome", res.outcome.name)
                    .put("detail", res.detail)
            }

            "enforce_now" -> {
                val pkgsArr = req.optJSONArray("pkgs")
                val pkgs = buildSet {
                    if (pkgsArr != null) {
                        for (i in 0 until pkgsArr.length()) {
                            val p = pkgsArr.optString(i)
                            if (OmniGuardSafetyGuard.isValidPackageName(p)) add(p)
                        }
                    }
                }
                val reason = req.optString("reason", "手动压制")
                val launchTarget = req.optString("launchTarget").takeIf { it.isNotBlank() }
                val forceStop = req.optBoolean("forceStop", true)
                val summary = enforceBatchInternal(pkgs, reason, launchTarget, forceAllToStop = forceStop)
                JSONObject().put("ok", true).put("summary", encodeBatchSummaryJson(summary))
            }

            "restore_all" -> {
                val memBefore = readMemorySnapshot().availableKb
                pendingLeaveStop.values.forEach { it.cancel(false) }
                pendingLeaveStop.clear()
                pendingEscalate.values.forEach { it.cancel(false) }
                pendingEscalate.clear()
                pendingScreenOffTask?.cancel(false)
                pendingScreenOffTask = null

                val targets = (config.entries.keys + config.originalModes.keys).toSet()
                var verified = 0
                var failed = 0
                val remainingOriginals = config.originalModes.toMutableMap()
                for (pkg in targets) {
                    val res = restoreSingleSync(pkg)
                    if (res.outcome != GuardOutcome.FAILED) {
                        verified++
                        remainingOriginals.remove(pkg)
                    } else {
                        failed++
                    }
                    emitEvent(
                        GuardEvent(
                            id = eventIdGen.incrementAndGet(),
                            timestampMs = System.currentTimeMillis(),
                            packageName = pkg,
                            trigger = "一键还原",
                            action = "恢复后台权限与分组",
                            outcome = res.outcome,
                            detail = res.detail
                        )
                    )
                }
                synchronized(configLock) {
                    config = config.copy(enabled = false, originalModes = remainingOriginals)
                    persistConfig(config)
                }
                broadcastState()
                val memAfter = readMemorySnapshot().availableKb
                val summary = GuardBatchSummary(
                    trigger = "一键还原",
                    processedCount = targets.size,
                    verifiedCount = verified,
                    skippedCount = 0,
                    failedCount = failed,
                    memBeforeKb = memBefore,
                    memAfterKb = memAfter,
                    timestampMs = System.currentTimeMillis()
                )
                JSONObject().put("ok", failed == 0).put("summary", encodeBatchSummaryJson(summary))
            }

            "clear_events" -> {
                synchronized(eventsRing) { eventsRing.clear() }
                runCatching { eventsFile.delete() }
                JSONObject().put("ok", true)
            }

            "shutdown" -> {
                running.set(false)
                scheduler.schedule({ cleanup(); System.exit(0) }, 100L, TimeUnit.MILLISECONDS)
                JSONObject().put("ok", true)
            }

            else -> JSONObject().put("ok", false).put("error", "unknown cmd: $cmd")
        }
    }

    // endregion

    // region Persistence & Serialization

    private fun recordHourlyWakeup(pkg: String, nowMs: Long) {
        val q = wakeupTimestampsLastHour.getOrPut(pkg) { ArrayDeque() }
        synchronized(q) {
            while (q.isNotEmpty() && nowMs - q.first() > 3_600_000L) q.removeFirst()
            q.addLast(nowMs)
        }
    }

    private fun totalWakeupsLastHour(nowMs: Long = System.currentTimeMillis()): Int {
        var total = 0
        for (q in wakeupTimestampsLastHour.values) {
            synchronized(q) {
                while (q.isNotEmpty() && nowMs - q.first() > 3_600_000L) q.removeFirst()
                total += q.size
            }
        }
        return total
    }

    private fun encodeWakeupSummaryJson(): JSONObject {
        val nowMs = System.currentTimeMillis()
        val obj = JSONObject()
        for ((pkg, q) in wakeupTimestampsLastHour) {
            val count = synchronized(q) {
                while (q.isNotEmpty() && nowMs - q.first() > 3_600_000L) q.removeFirst()
                q.size
            }
            if (count > 0) {
                obj.put(
                    pkg,
                    JSONObject()
                        .put("count", count)
                        .put("caller", wakeupLastCaller[pkg].orEmpty())
                )
            }
        }
        return obj
    }

    private fun emitEvent(event: GuardEvent) {
        synchronized(eventsRing) {
            eventsRing.addFirst(event)
            while (eventsRing.size > MAX_EVENTS) eventsRing.removeLast()
        }
        appendEventToDisk(event)
        val payload = JSONObject().put("type", "event").put("event", encodeEventJson(event)).toString()
        for (sub in subscribers) {
            runCatching { sub.println(payload) }.onFailure { subscribers.remove(sub) }
        }
    }

    private fun broadcastState() {
        val payload = JSONObject()
            .put("type", "state")
            .put("state", encodeStateJson())
            .put("wakeups", encodeWakeupSummaryJson())
            .toString()
        for (sub in subscribers) {
            runCatching { sub.println(payload) }.onFailure { subscribers.remove(sub) }
        }
    }

    private fun encodeStateJson(): JSONObject {
        val nowMs = System.currentTimeMillis()
        val backoff = backoffTracker.activeBackoffPackages(nowMs)
        return JSONObject().apply {
            put("runState", EngineRunState.RUNNING.name)
            put("modeLabel", if (eventStreamActive) "Shell 常驻 · 事件流 (PID ${Process.myPid()})" else "Shell 常驻 · 轮询回退 (PID ${Process.myPid()})")
            put("daemonPid", Process.myPid())
            put("eventStreamActive", eventStreamActive)
            put("screenOff", screenOff)
            put("foregroundPackage", foregroundPackage)
            put("visiblePackages", JSONArray(visiblePackages.sorted()))
            put("blockedWakeupsLastHour", totalWakeupsLastHour(nowMs))
            put("managedCount", config.entries.size)
            put("backoffPackages", JSONArray(backoff.sorted()))
            put("updatedAtMs", nowMs)
        }
    }

    private fun writeEndpointFile(port: Int) {
        val obj = JSONObject().apply {
            put("pid", Process.myPid())
            put("port", port)
            put("token", token)
            put("version", PROTOCOL_VERSION)
            put("startedAtMs", startedAtMs)
        }
        val tmp = File(stateDir, "endpoint.json.tmp")
        tmp.writeText(obj.toString())
        runCatching { android.system.Os.chmod(tmp.absolutePath, 0b110_000_000) } // 0600
        tmp.renameTo(endpointFile)
    }

    private fun loadPersistedConfig(): OmniGuardConfig {
        if (!configFile.isFile) return OmniGuardConfig()
        return runCatching { decodeConfigJson(JSONObject(configFile.readText())) }.getOrDefault(OmniGuardConfig())
    }

    private fun persistConfig(cfg: OmniGuardConfig) {
        runCatching {
            val tmp = File(stateDir, "config.json.tmp")
            tmp.writeText(encodeConfigJson(cfg).toString())
            tmp.renameTo(configFile)
        }
    }

    private fun loadPersistedEvents() {
        if (!eventsFile.isFile) return
        runCatching {
            val lines = eventsFile.readLines().takeLast(MAX_EVENTS)
            synchronized(eventsRing) {
                lines.asReversed().forEach { line ->
                    runCatching { decodeEventJson(JSONObject(line)) }.getOrNull()?.let { eventsRing.addLast(it) }
                }
            }
        }
    }

    private fun appendEventToDisk(event: GuardEvent) {
        runCatching {
            FileWriter(eventsFile, true).use { fw ->
                fw.append(encodeEventJson(event).toString()).append('\n')
            }
            if (eventsFile.length() > 512 * 1024L) {
                val tail = eventsFile.readLines().takeLast(MAX_EVENTS)
                eventsFile.writeText(tail.joinToString("\n") + "\n")
            }
        }
    }

    private fun generateToken(): String {
        val bytes = ByteArray(24)
        SecureRandom().nextBytes(bytes)
        return bytes.joinToString("") { "%02x".format(it) }
    }
}

internal fun encodeEntryJson(entry: GuardEntry): JSONObject = JSONObject().apply {
    put("mode", entry.mode.code)
    put("allowSync", entry.allowSync)
    put("keepWhilePlaying", entry.keepWhilePlaying)
    put("escalateMinutes", entry.escalateMinutes)
}

internal fun decodeEntryJson(obj: JSONObject?): GuardEntry {
    if (obj == null) return GuardEntry()
    return GuardEntry(
        mode = GuardMode.fromCode(obj.optString("mode")),
        allowSync = obj.optBoolean("allowSync", false),
        keepWhilePlaying = obj.optBoolean("keepWhilePlaying", true),
        escalateMinutes = obj.optInt("escalateMinutes", 30).coerceIn(0, 360)
    )
}

internal fun encodeOriginalJson(orig: OriginalAppState): JSONObject = JSONObject().apply {
    orig.runInBackground?.let { put("runInBackground", it) }
    orig.runAnyInBackground?.let { put("runAnyInBackground", it) }
    orig.standbyBucket?.let { put("standbyBucket", it) }
}

internal fun decodeOriginalJson(obj: JSONObject?): OriginalAppState {
    if (obj == null) return OriginalAppState()
    return OriginalAppState(
        runInBackground = obj.optString("runInBackground").takeIf { it.isNotBlank() },
        runAnyInBackground = obj.optString("runAnyInBackground").takeIf { it.isNotBlank() },
        standbyBucket = obj.optString("standbyBucket").takeIf { it.isNotBlank() }
    )
}

internal fun encodeConfigJson(config: OmniGuardConfig): JSONObject = JSONObject().apply {
    put("schemaVersion", 2)
    put("enabled", config.enabled)
    put("onboardingCompleted", config.onboardingCompleted)
    put("leaveDelaySeconds", config.leaveDelaySeconds)
    put("screenOffMinutes", config.screenOffMinutes)
    put("lowMemAutoEnabled", config.lowMemAutoEnabled)
    put("lowMemThresholdMb", config.lowMemThresholdMb)
    put("entries", JSONObject().apply {
        config.entries.forEach { (pkg, entry) -> put(pkg, encodeEntryJson(entry)) }
    })
    put("originalModes", JSONObject().apply {
        config.originalModes.forEach { (pkg, orig) -> put(pkg, encodeOriginalJson(orig)) }
    })
    put("userOverrides", JSONArray(config.userOverrides.sorted()))
    put("frozenPackages", JSONArray(config.frozenPackages.sorted()))
    put("pendingRefreeze", JSONArray(config.pendingRefreeze.sorted()))
}

internal fun decodeConfigJson(o: JSONObject): OmniGuardConfig {
    val entriesObj = o.optJSONObject("entries")
    val entries = buildMap {
        if (entriesObj != null) {
            val keys = entriesObj.keys()
            while (keys.hasNext()) {
                val pkg = keys.next()
                put(pkg, decodeEntryJson(entriesObj.optJSONObject(pkg)))
            }
        }
    }
    val origObj = o.optJSONObject("originalModes")
    val originals = buildMap {
        if (origObj != null) {
            val keys = origObj.keys()
            while (keys.hasNext()) {
                val pkg = keys.next()
                put(pkg, decodeOriginalJson(origObj.optJSONObject(pkg)))
            }
        }
    }
    return OmniGuardConfig(
        enabled = o.optBoolean("enabled", false),
        onboardingCompleted = o.optBoolean("onboardingCompleted", false),
        entries = entries,
        leaveDelaySeconds = o.optInt("leaveDelaySeconds", 5).coerceIn(1, 60),
        screenOffMinutes = o.optInt("screenOffMinutes", 2).coerceIn(0, 60),
        lowMemAutoEnabled = o.optBoolean("lowMemAutoEnabled", false),
        lowMemThresholdMb = o.optInt("lowMemThresholdMb", 1800).coerceIn(600, 4096),
        originalModes = originals,
        userOverrides = o.optJSONArray("userOverrides").toStringSet(),
        frozenPackages = o.optJSONArray("frozenPackages").toStringSet(),
        pendingRefreeze = o.optJSONArray("pendingRefreeze").toStringSet()
    )
}

internal fun encodeEventJson(e: GuardEvent): JSONObject = JSONObject().apply {
    put("id", e.id)
    put("timestampMs", e.timestampMs)
    put("packageName", e.packageName)
    put("appLabel", e.appLabel)
    put("trigger", e.trigger)
    put("action", e.action)
    put("outcome", e.outcome.name)
    put("detail", e.detail)
    e.callerPackage?.let { put("callerPackage", it) }
    e.hostingType?.let { put("hostingType", it) }
    e.hostingComponent?.let { put("hostingComponent", it) }
    e.memBeforeKb?.let { put("memBeforeKb", it) }
    e.memAfterKb?.let { put("memAfterKb", it) }
}

internal fun decodeEventJson(o: JSONObject): GuardEvent = GuardEvent(
    id = o.optLong("id", 0L),
    timestampMs = o.optLong("timestampMs", 0L),
    packageName = o.optString("packageName"),
    appLabel = o.optString("appLabel"),
    trigger = o.optString("trigger"),
    action = o.optString("action"),
    outcome = GuardOutcome.entries.firstOrNull { it.name == o.optString("outcome") } ?: GuardOutcome.STOPPED,
    detail = o.optString("detail"),
    callerPackage = o.optString("callerPackage").takeIf { it.isNotBlank() },
    hostingType = o.optString("hostingType").takeIf { it.isNotBlank() },
    hostingComponent = o.optString("hostingComponent").takeIf { it.isNotBlank() },
    memBeforeKb = if (o.has("memBeforeKb")) o.optLong("memBeforeKb") else null,
    memAfterKb = if (o.has("memAfterKb")) o.optLong("memAfterKb") else null
)

internal fun encodeBatchSummaryJson(s: GuardBatchSummary): JSONObject = JSONObject().apply {
    put("trigger", s.trigger)
    put("processedCount", s.processedCount)
    put("verifiedCount", s.verifiedCount)
    put("skippedCount", s.skippedCount)
    put("failedCount", s.failedCount)
    put("restartedCount", s.restartedCount)
    put("memBeforeKb", s.memBeforeKb)
    put("memAfterKb", s.memAfterKb)
    put("timestampMs", s.timestampMs)
    s.observationError?.let { put("observationError", it) }
    put("observationsComplete", s.observationsComplete)
    put("enrolledPackages", JSONArray(s.enrolledPackages.sorted()))
    put("hibernatedPackages", JSONArray(s.hibernatedPackages.sorted()))
}

internal fun decodeBatchSummaryJson(o: JSONObject): GuardBatchSummary = GuardBatchSummary(
    trigger = o.optString("trigger"),
    processedCount = o.optInt("processedCount"),
    verifiedCount = o.optInt("verifiedCount"),
    skippedCount = o.optInt("skippedCount"),
    failedCount = o.optInt("failedCount"),
    restartedCount = o.optInt("restartedCount"),
    dryRun = false,
    memBeforeKb = o.optLong("memBeforeKb"),
    memAfterKb = o.optLong("memAfterKb"),
    timestampMs = o.optLong("timestampMs"),
    observationError = o.optString("observationError").takeIf { it.isNotBlank() },
    observationsComplete = o.optBoolean("observationsComplete", true),
    enrolledPackages = o.optJSONArray("enrolledPackages").toStringSet(),
    hibernatedPackages = o.optJSONArray("hibernatedPackages").toStringSet()
)

private fun JSONArray?.toStringSet(): Set<String> {
    if (this == null) return emptySet()
    return buildSet {
        for (i in 0 until length()) {
            val s = optString(i).trim()
            if (s.isNotEmpty()) add(s)
        }
    }
}
