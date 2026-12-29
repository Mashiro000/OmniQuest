package com.omniquest.app.overview

import android.content.Context
import android.content.pm.PackageManager
import com.omniquest.app.OmniContainer
import com.omniquest.app.cleaner.CleanerUnifiedScanResult
import com.omniquest.app.cleaner.clearPackageCaches
import com.omniquest.app.ui.cleaner.CleanReportUi
import com.omniquest.app.ui.cleaner.CleanerUiItem
import com.omniquest.app.ui.cleaner.UnifiedJunkCategory.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

internal data class SmartCarePlan(
    val fileIds: Set<String> = emptySet(),
    val guardPackages: Set<String> = emptySet(),
    val deadProfiles: Set<String> = emptySet(),
    val cachePackages: Set<String> = emptySet(),
    val startupPackages: Set<String> = emptySet(),
    val enrollPackages: Set<String> = emptySet(),
    val tunePackages: Set<String> = emptySet()
)

internal data class SmartCareExecutionReport(val results: List<String>) {
    val summary get() = results.joinToString("；").ifEmpty { "未选择优化项目" }
}

internal class SmartCareExecutor(private val context: Context, private val container: OmniContainer) {
    companion object {
        private val safeCategories = setOf(APP_CACHE, QUEST_JUNK, SYSTEM_JUNK, TEMP_FILES, LOG_JUNK, THUMBNAIL_CACHE, EMPTY_ITEMS)
        private val reviewExtensions = setOf("mp4", "mkv", "mov", "webm", "jpg", "jpeg", "png", "apk", "xapk", "apks", "apkm", "obb")

        fun recommended(files: CleanerUnifiedScanResult): List<CleanerUiItem> = files.items.filter {
            it.safety.defaultSelected && !it.isSystemTrimAction && it.matchedRuleId != "shader_cache" &&
                it.category in safeCategories && !it.path.contains("shader", ignoreCase = true) &&
                it.path.substringAfterLast('.', "").lowercase() !in reviewExtensions &&
                it.sizeBytes < 50L * 1024 * 1024
        }

        // Only restore profiles removed by this operation. Preserve concurrent edits and additions.
        internal fun <T> removeProfiles(
            expected: Map<String, T>,
            update: ((Map<String, T>) -> Map<String, T>) -> Unit
        ): Int {
            if (expected.isEmpty()) return 0
            var removed = emptyMap<String, T>()
            try {
                update { current ->
                    removed = expected.filter { (pkg, value) -> current[pkg] == value }
                    current - removed.keys
                }
            } catch (failure: Exception) {
                if (removed.isNotEmpty()) {
                    try {
                        update { current -> removed + current }
                    } catch (rollback: Exception) {
                        failure.addSuppressed(rollback)
                    }
                }
                throw failure
            }
            return removed.size
        }

        internal fun guardSteps(
            plan: SmartCarePlan,
            disable: suspend (Set<String>) -> StartupBatch,
            enroll: suspend (Set<String>) -> com.omniquest.app.omniguard.GuardBatchSummary
        ): Map<String, suspend () -> String> {
            val actions = linkedMapOf<String, suspend () -> String>()
            if (plan.startupPackages.isNotEmpty()) actions["禁止自启"] = { disable(plan.startupPackages).summary }
            if (plan.enrollPackages.isNotEmpty()) actions["纳管与休眠"] = { enroll(plan.enrollPackages).careSummary() }
            return actions
        }

        suspend fun runSteps(
            steps: Map<String, suspend () -> String>,
            onProgress: (String) -> Unit = {},
            onStepStarted: (String) -> Unit = {},
            onStepCompleted: (String) -> Unit = {}
        ): SmartCareExecutionReport {
            val results = mutableListOf<String>()
            for ((label, action) in steps) {
                currentCoroutineContext().ensureActive()
                onStepStarted(label)
                onProgress("正在处理$label…")
                val result = try {
                    action()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    "未完成，${e.message ?: "请复核状态"}"
                }
                results += "$label · $result"
                onStepCompleted(label)
            }
            return SmartCareExecutionReport(results)
        }
    }

    suspend fun execute(
        plan: SmartCarePlan,
        onProgress: (String) -> Unit = {},
        onStepStarted: (String) -> Unit = {},
        onStepCompleted: (String) -> Unit = {}
    ): SmartCareExecutionReport {
        val cleaner = container.cleaner
        val snapshot = cleaner.state.value.scanResult
        val steps = linkedMapOf<String, suspend () -> String>()
        if (plan.fileIds.isNotEmpty()) steps["安全文件"] = {
            val targets = snapshot.items.filter {
                it.id in plan.fileIds && it.safety.canClean && !it.isSystemTrimAction &&
                    (snapshot.shizukuConnected || snapshot.itemMetadata[it.id]?.requiresShizuku != true)
            }
            check(targets.isNotEmpty() && cleaner.state.value.scanResult === snapshot) { "文件已变化，请重新体检" }
            val (enhancedTargets, normalTargets) = targets.partition { snapshot.itemMetadata[it.id]?.requiresShizuku == true }
            val useTrash = cleaner.state.value.settings.useRecycleBin
            suspend fun runBatch(batch: List<CleanerUiItem>, trash: Boolean): CleanReportUi {
                val report = suspendCancellableCoroutine<CleanReportUi> { cont ->
                    val started = cleaner.cleanSpecificItems(batch, trash) { cont.resume(it) }
                    if (started) cont.invokeOnCancellation { cleaner.cancelExecution() }
                    else cont.resumeWithException(IllegalStateException("清理忙或结果已失效"))
                }
                cleaner.state.first { !it.executing }
                return report
            }
            val reports = buildList {
                if (normalTargets.isNotEmpty()) add(runBatch(normalTargets, useTrash))
                if (enhancedTargets.isNotEmpty()) add(runBatch(enhancedTargets, false))
            }
            val deletedCount = reports.sumOf { it.deletedCount }
            val skippedCount = reports.sumOf { it.skippedCount }
            val failedCount = reports.sumOf { it.failedCount }
            val logicalBytes = reports.sumOf { it.logicalDeletedBytes }
            val anyTrash = reports.any { it.movedToTrash }
            val delta = reports.mapNotNull { it.volumeDelta }.takeIf { it.isNotEmpty() }?.sum()
            val failures = reports.mapNotNull { it.failedSummary }.distinct().joinToString("；")
            buildString {
                append("处理 $deletedCount 项，跳过 $skippedCount，失败 $failedCount")
                append("，逻辑清理 ${logicalBytes / 1048576} MB")
                if (anyTrash) append("（普通文件已移至回收站）")
                delta?.let { append("，可用空间变化 ${it / 1048576} MB") }
                if (failures.isNotBlank()) append("，$failures")
            }
        }
        steps.putAll(guardSteps(plan, StartupAuditScanner(context, container)::disableRecommended,
            container.omniGuard::enrollAndHibernate))
        if (plan.guardPackages.isNotEmpty()) steps["后台"] = {
            val guard = container.omniGuard
            val eligible = guard.safeThirdPartyApps().filter { it.isManaged && it.isRunning && !it.isProtected && !it.isSystemApp }
                .map { it.packageName }.intersect(plan.guardPackages)
            check(eligible.isNotEmpty()) { "无符合条件的后台应用" }
            guard.cleanBackgroundNow("overview", eligible).message
        }
        if (plan.cachePackages.isNotEmpty()) steps["内部缓存"] = {
            onProgress("正在核验受保护应用…")
            val safe = withTimeoutOrNull(15_000L) {
                container.omniGuard.safeThirdPartyApps().map { it.packageName }.toSet()
            } ?: error("核验受保护应用超时")
            val targets = AppHealthScanner.report(snapshot, null).cacheCandidates.filter { it.pkg in plan.cachePackages && it.pkg in safe }
            check(targets.isNotEmpty()) { "应用均受保护或状态已变化，未清理" }
            cleaner.runExclusive {
                val safeTargets = mutableListOf<com.omniquest.app.cleaner.PackageCache>()
                val outcomes = mutableListOf<String>()
                targets.forEachIndexed { index, target ->
                    currentCoroutineContext().ensureActive()
                    onProgress("正在核验内部缓存（${index + 1}/${targets.size}）· ${target.label}…")
                    val isSafe = withTimeoutOrNull(8_000L) {
                        container.omniGuard.safeNow(target.pkg)
                    } ?: false
                    if (!isSafe) outcomes += "${target.label} · 已保护或核验超时，跳过"
                    else safeTargets += target
                }
                if (safeTargets.isNotEmpty()) {
                    outcomes += clearPackageCaches(context, container.shizuku, safeTargets) { idx, total, label ->
                        onProgress("正在清理内部缓存（$idx/$total）· $label…")
                    }
                }
                "跳过 ${plan.cachePackages.size - targets.size} 项 · " + outcomes.joinToString("、")
            }
        }
        if (plan.deadProfiles.isNotEmpty()) steps["游戏配置"] = {
            val qgo = container.qgo
            val baseline = qgo.config.value
            val before = baseline.gameProfiles
            val absent = withContext(Dispatchers.IO) {
                val pm = context.packageManager
                val installed = pm.getInstalledApplications(PackageManager.MATCH_UNINSTALLED_PACKAGES).map { it.packageName }
                check(context.packageName in installed)
                plan.deadProfiles.filter { pkg ->
                    VrPerformanceAuditor.removable(pkg, context.packageName) &&
                        before[pkg]?.packageName == pkg && pkg !in installed && try {
                        pm.getApplicationInfo(pkg, PackageManager.MATCH_UNINSTALLED_PACKAGES)
                        false
                    } catch (_: PackageManager.NameNotFoundException) { true }
                }
            }
            val removed = removeProfiles(before.filterKeys { it in absent }) { transform ->
                qgo.updateConfig { current ->
                    // Skip games whose named plans changed during package verification.
                    val changed = absent.filter { pkg ->
                        current.gameProfiles.containsKey(pkg) && (current.savedPlans[pkg] != baseline.savedPlans[pkg] ||
                            current.activePlans[pkg] != baseline.activePlans[pkg])
                    }.toSet()
                    val remaining = transform(current.gameProfiles - changed) + current.gameProfiles.filterKeys { it in changed }
                    val gone = current.gameProfiles.keys - remaining.keys
                    val restored = remaining.keys - current.gameProfiles.keys
                    current.copy(gameProfiles = remaining,
                        savedPlans = baseline.savedPlans.filterKeys { it in restored } + (current.savedPlans - gone),
                        activePlans = baseline.activePlans.filterKeys { it in restored } + (current.activePlans - gone))
                }
            }
            "移除 $removed 项，跳过 ${plan.deadProfiles.size - removed} 项"
        }
        if (plan.tunePackages.isNotEmpty()) steps["推荐调校"] = {
            val qgo = container.qgo
            val eligible = withContext(Dispatchers.IO) {
                VrPerformanceAuditor.scan(context, qgo.config.value.gameProfiles.keys).recommendedGames
            }
            val applied = withContext(Dispatchers.IO) { qgo.applyRecommendations(plan.tunePackages.intersect(eligible)) }
            "已保存 ${applied.size} 款，下次启动时应用，跳过 ${plan.tunePackages.size - applied.size} 款"
        }
        return runSteps(steps, onProgress, onStepStarted, onStepCompleted)
    }
}
