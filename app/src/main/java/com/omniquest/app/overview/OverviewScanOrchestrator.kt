package com.omniquest.app.overview

import android.content.Context
import android.os.SystemClock
import com.omniquest.app.OmniContainer
import com.omniquest.app.cleaner.CleanerUnifiedScanResult
import com.omniquest.app.ui.OptimizationModule
import com.omniquest.app.ui.formatCleanerBytes
import kotlinx.coroutines.*

internal data class StorageQuickReport(val largeBytes: Long, val mediaBytes: Long)
internal data class OverviewScanReport(
    val files: CleanerUnifiedScanResult,
    val unavailable: List<String>,
    val startup: StartupAuditReport?,
    val apps: AppHealthReport?,
    val vr: VrPerfAuditReport?,
    val filesAvailable: Boolean,
    val storage: StorageQuickReport
)

internal data class Sample<T>(val value: T?, val issue: String? = null)
internal suspend fun <T : Any> sample(
    label: String, timeoutMs: Long = 30_000, read: suspend () -> T
): Sample<T> = try {
    withTimeoutOrNull(timeoutMs) { Sample(read()) } ?: Sample(null, "$label 超时")
} catch (e: CancellationException) {
    throw e
} catch (_: Exception) {
    Sample(null, "$label 不可用")
}

internal suspend fun sampleFiles(
    files: suspend () -> CleanerUnifiedScanResult,
    cancelScan: () -> Unit,
    timeoutMs: Long = 30_000
): Sample<CleanerUnifiedScanResult> = try {
    withTimeoutOrNull(timeoutMs) { Sample(files()) } ?: run {
        cancelScan()
        Sample(null, "文件扫描超时，请重新体检")
    }
} catch (e: CancellationException) {
    cancelScan()
    throw e
} catch (_: Exception) {
    Sample(null, "文件扫描不可用，请重新体检")
}

internal class OverviewScanOrchestrator(private val context: Context, private val container: OmniContainer) {
    private suspend fun ensureVisualStepBeat(startedAtMs: Long, minDurationMs: Long = 280L) {
        val remain = minDurationMs - (SystemClock.elapsedRealtime() - startedAtMs)
        if (remain > 0L) delay(remain)
    }

    suspend fun scan(
        files: suspend () -> CleanerUnifiedScanResult,
        telemetry: suspend () -> List<String>,
        background: suspend () -> List<String>,
        onStage: (String) -> Unit,
        onModuleStarted: (OptimizationModule) -> Unit = {},
        onModuleCompleted: (OptimizationModule, String) -> Unit = { _, _ -> }
    ): OverviewScanReport = coroutineScope {
        // 严格按界面 2×3 六个选项卡片顺序逐项扫描：
        // 1. 垃圾清理 → 2. 应用缓存 → 3. 后台守护 → 4. 开机自启 → 5. VR 性能调校 → 6. 空间透镜

        // 1. 垃圾清理
        onModuleStarted(OptimizationModule.FILES)
        onStage("正在扫描垃圾清理与存储残留…")
        val filesStart = SystemClock.elapsedRealtime()
        val fileSample = sampleFiles(files, container.cleaner::cancelScan)
        val inventory = fileSample.value ?: CleanerUnifiedScanResult(
            inaccessibleAreas = listOfNotNull(fileSample.issue)
        )
        ensureVisualStepBeat(filesStart, 180L)
        val defaultSelectedBytes = inventory.items
            .filter { it.safety.defaultSelected && !it.isSystemTrimAction }
            .sumOf { it.sizeBytes }
        val filesLabel = when {
            fileSample.value == null -> "部分数据受限"
            defaultSelectedBytes > 0L -> "可清理 ${formatCleanerBytes(defaultSelectedBytes)}"
            inventory.items.any { it.safety.canClean } -> "${inventory.items.count { it.safety.canClean }} 项可选"
            inventory.inaccessibleAreas.isNotEmpty() -> "部分数据受限"
            else -> "状态良好"
        }
        onModuleCompleted(OptimizationModule.FILES, filesLabel)

        // 2. 应用缓存（内部/外部缓存统计 + 久未用应用）
        onModuleStarted(OptimizationModule.APPS)
        onStage("正在核对各应用缓存占用…")
        val appsStart = SystemClock.elapsedRealtime()
        val used = withContext(Dispatchers.IO) {
            sample("游戏使用情况") { AppHealthScanner.unusedGames(context) }
        }
        val appsReport = AppHealthScanner.report(inventory, used.value)
        ensureVisualStepBeat(appsStart, 180L)
        val extCacheBytes = inventory.coverage.cacheBytes
        val effectiveCacheBytes = appsReport.cacheBytes ?: extCacheBytes.takeIf { it > 0L }
        val appsLabel = effectiveCacheBytes?.let {
            if (it > 0L) "缓存 ${formatCleanerBytes(it)}" else "无缓存"
        } ?: if (fileSample.value != null) "无缓存" else "缓存统计受限"
        onModuleCompleted(OptimizationModule.APPS, appsLabel)

        // 3. 后台守护
        onModuleStarted(OptimizationModule.GUARD)
        onStage("正在检查后台运行内存与守护状态…")
        val guardStart = SystemClock.elapsedRealtime()
        val tasks = sample("后台采样", read = background)
        ensureVisualStepBeat(guardStart, 180L)
        val guardCount = container.omniGuard.apps.value.count { it.isRunning && !it.isProtected && !it.isSystemApp }
        val guardLabel = if (tasks.issue == null && tasks.value.orEmpty().isEmpty()) {
            "$guardCount 个后台任务"
        } else {
            "部分数据受限"
        }
        onModuleCompleted(OptimizationModule.GUARD, guardLabel)

        // 4. 开机自启
        onModuleStarted(OptimizationModule.STARTUP)
        onStage("正在审计第三方应用开机自启动项…")
        val startupStart = SystemClock.elapsedRealtime()
        val boot = sample("自启") { StartupAuditScanner(context, container).scan(refreshGuard = false) }
        ensureVisualStepBeat(startupStart, 180L)
        val bootReport = boot.value
        val startupLabel = when {
            boot.issue != null || bootReport == null -> "部分数据受限"
            !bootReport.available -> "自启只读"
            bootReport.recommended.isNotEmpty() -> "${bootReport.recommended.size} 项建议关闭"
            else -> "状态良好"
        }
        onModuleCompleted(OptimizationModule.STARTUP, startupLabel)

        // 5. VR 性能调校 + 设备状态
        onModuleStarted(OptimizationModule.GAME)
        onStage("正在检查 VR 性能调校与设备状态…")
        val gameStart = SystemClock.elapsedRealtime()
        val physical = sample("设备状态", read = telemetry)
        val games = withContext(Dispatchers.IO) {
            sample("VR 配置") {
                VrPerformanceAuditor.scan(context, container.qgo.config.value.gameProfiles.keys)
            }
        }
        ensureVisualStepBeat(gameStart, 180L)
        val vrVal = games.value
        val gameLabel = when {
            vrVal == null -> "状态不可用"
            vrVal.deadProfiles.isNotEmpty() -> "${vrVal.deadProfiles.size} 项失效配置"
            vrVal.recommendedGames.isNotEmpty() -> "${vrVal.recommendedGames.size} 款推荐调校"
            vrVal.untunedGames.isNotEmpty() -> "${vrVal.untunedGames.size} 款未调校"
            physical.issue != null || physical.value.orEmpty().isNotEmpty() -> "部分数据受限"
            else -> "设备状态正常"
        }
        onModuleCompleted(OptimizationModule.GAME, gameLabel)

        // 6. 空间透镜（大文件与媒体汇总）
        onModuleStarted(OptimizationModule.SPACE)
        onStage("正在汇总空间透镜大文件与媒体…")
        val spaceStart = SystemClock.elapsedRealtime()
        val storage = withContext(Dispatchers.Default) {
            val index = inventory.readOnlyIndex
            StorageQuickReport(
                index?.largeFiles.orEmpty().sumOf { it.sizeBytes },
                index?.questMedia.orEmpty().sumOf { it.sizeBytes }
            )
        }
        ensureVisualStepBeat(spaceStart, 160L)
        val spaceLabel = when {
            fileSample.value == null -> "状态不可用"
            storage.largeBytes > 0L -> "大文件 ${formatCleanerBytes(storage.largeBytes)}"
            inventory.inaccessibleAreas.isEmpty() -> "未发现大文件"
            else -> "部分数据受限"
        }
        onModuleCompleted(OptimizationModule.SPACE, spaceLabel)

        val gaps = buildList {
            addAll(inventory.inaccessibleAreas)
            addAll(physical.value.orEmpty())
            addAll(tasks.value.orEmpty())
            addAll(listOfNotNull(boot.issue, games.issue, used.issue, physical.issue, tasks.issue))
            if (boot.value?.available == false) add("自启只读：系统不支持查询或未连接 Shizuku")
            if (inventory.packageCaches?.authorized == false) add("内部缓存需要使用情况访问权限")
        }
        OverviewScanReport(
            inventory,
            gaps.distinct(),
            boot.value,
            appsReport,
            games.value,
            fileSample.value != null,
            storage
        )
    }
}
