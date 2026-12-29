package com.omniquest.app.cleaner

import android.content.Context
import android.os.Environment
import android.os.StatFs
import com.omniquest.app.shizuku.ShizukuController
import com.omniquest.app.ui.cleaner.CleanHistoryUi
import com.omniquest.app.ui.cleaner.CleanReportUi
import com.omniquest.app.ui.cleaner.CleanerUiItem
import com.omniquest.app.ui.cleaner.IgnoreEntryUi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

/**
 * 统一安全清理执行器：
 * - 一次统一处理所有已选分类，绝不执行用户未勾选的操作（包括 pm trim-caches）
 * - 执行前逐项进行二次安全校验与文件变更校验
 * - 普通文件支持移入可选回收站（移入回收站绝不虚报已释放可用空间）
 * - 使用执行前后的实际 StatFs 可用空间差值校验清理结果，并自动写入清理历史
 */
internal class CleanerExecutionEngine(
    private val context: Context,
    private val shizuku: ShizukuController,
    private val historyStore: CleanerHistoryStore,
    private val activePaths: () -> Set<String>,
    private val analyzer: CleanerStorageAnalyzer
) {
    suspend fun executeCleanPlan(
        selectedItems: List<CleanerUiItem>,
        itemMetadata: Map<String, ScannedItemMeta>,
        ignoreEntries: List<IgnoreEntryUi>,
        moveToTrash: Boolean,
        trashRetentionDays: Int,
        sdcardOverride: File? = null,
        dryRun: Boolean = false,
        shouldStop: () -> Boolean = { false }
    ): CleanReportUi = withContext(Dispatchers.IO) {
        val sdcard = sdcardOverride ?: Environment.getExternalStorageDirectory()
        val sdcardPath = CleanerSafetyEngine.canonicalizePath(sdcard.absolutePath, sdcard.absolutePath)
        val nowMs = System.currentTimeMillis()

        val enhanced = selectedItems.any { itemMetadata[it.id]?.requiresShizuku == true && !it.isSystemTrimAction }
        val allUsers = if (enhanced && sdcardOverride == null) {
            shizuku.runShell("pm list packages -U --user all").getOrNull()?.let(::parsePackageList)
        } else null
        val installedPackages = allUsers ?: runCatching {
            context.packageManager.getInstalledPackages(0).map { it.packageName }.toSet().takeIf { it.isNotEmpty() }
        }.getOrNull()

        val freeBefore = readAvailableBytes(sdcard)

        var deletedBytes = 0L
        var movedToTrashBytes = 0L
        var movedToTrashCount = 0
        var deletedFilesCount = 0
        var skippedCount = 0
        var failedCount = 0
        val failureReasons = mutableListOf<String>()
        val completedCategories = LinkedHashSet<String>()
        val processedApps = LinkedHashSet<String>()

        val persistedIgnore = runCatching { historyStore.checkedIgnoreEntries() }
            .getOrElse { error("无法核验忽略名单，未执行清理") }
        val latestIgnore = persistedIgnore + ignoreEntries
        val runId = "hist_${UUID.randomUUID()}"
        val nowStr = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(Date())
        // 预演（dryRun）与执行共用同一套校验和路径，但预演不写历史、不删除、不移入回收站。
        if (!dryRun) {
            // A crash leaves a durable, explicitly unverified entry. Never replay a destructive plan.
            runCatching {
                historyStore.appendHistory(CleanHistoryUi(id = runId, timestamp = nowStr,
                    deletedCount = 0, deletedBytes = 0L, freeSpaceDeltaBytes = 0L,
                    categories = emptyList(), appsAffected = 0, skippedCount = 0, failedCount = 0,
                    failureReason = "清理未结算，可能中断。请复扫并检查回收站，不会自动重试。"))
            }.getOrElse { error("无法写入清理记录，未执行清理") }
        }
        val completed = mutableSetOf<String>()
        val seenPaths = mutableSetOf<String>()
        var cancelled = false
        var trimmed = false
        val shizukuBatch = mutableListOf<CleanerUiItem>()
        suspend fun flushShizukuDeletes() {
            if (shizukuBatch.isEmpty()) return
            for (chunk in shizukuBatch.chunked(24)) {
                val cmd = buildString {
                    chunk.forEachIndexed { idx, target ->
                        val quoted = "'" + target.path.replace("'", "'\"'\"'") + "'"
                        appendLine("rm -f -- $quoted 2>/dev/null && [ ! -e $quoted ] && echo $idx")
                    }
                    appendLine("echo DONE")
                }
                val out = shizuku.runShell(cmd).getOrNull()?.trim()?.lines().orEmpty()
                val okIndices = if (out.lastOrNull() == "DONE") {
                    out.dropLast(1).mapNotNull { it.toIntOrNull() }.toSet()
                } else emptySet()
                chunk.forEachIndexed { idx, target ->
                    if (idx in okIndices) {
                        deletedBytes += target.sizeBytes
                        completed += target.id
                        deletedFilesCount += target.fileCount
                        completedCategories += target.category.title
                        processedApps += target.packageName
                    } else {
                        failedCount++
                        failureReasons += "部分应用缓存删除失败"
                    }
                }
            }
            shizukuBatch.clear()
        }
        // A directory's own mtime changes as we remove children. Validate the original
        // tree before the first removal, then track only changes caused by this plan.
        val directoryTimes = mutableMapOf<String, Long>()
        val processedDirectories = hashSetOf<String>()
        for (item in selectedItems) {
            val meta = itemMetadata[item.id] ?: continue
            if (!meta.isDirectory || meta.requiresShizuku || meta.canonicalPath != item.path) continue
            val dir = File(item.path)
            if (meta.identity != null && localIdentity(dir) == meta.identity &&
                dir.lastModified() == meta.lastModifiedMs &&
                dir.listFiles()?.map { it.path }?.toSet() == meta.childDirectories)
                directoryTimes[item.path] = meta.lastModifiedMs
        }
        for (item in selectedItems.sortedWith(compareBy<CleanerUiItem> { it.isSystemTrimAction }
                .thenByDescending { if (itemMetadata[it.id]?.isDirectory == true) it.path.length else 0 })) {
            if (shouldStop()) {
                flushShizukuDeletes()
                skippedCount += selectedItems.size - completed.size - skippedCount - failedCount
                cancelled = true
                break
            }
            val meta = itemMetadata[item.id]
            if (!item.safety.canClean || meta == null || item.path != meta.canonicalPath || !seenPaths.add(item.path)) {
                skippedCount++
                failureReasons += "快照无效、重复或项目受保护"
                continue
            }
            currentCoroutineContext().ensureActive()

            // 1. 独立可选的系统缓存回收操作（系统参数为期望可用空间）
            if (item.isSystemTrimAction) {
                if (selectedItems.size == 1 && latestIgnore.none { it.targetPathOrId == item.path } && item.path == "system://pm-trim-caches" && sdcardOverride == null && shizuku.status.value.connected) {
                    val free = readAvailableBytes(sdcard)
                    val goal = (free + 1024L*1024*1024).coerceAtMost(sdcard.totalSpace)
                    val supported = shizuku.runShell("pm help").getOrNull()?.contains("trim-caches") == true
                    val before = if (dryRun || !supported) null else systemCacheTotal(context, shizuku)
                    val ok = supported && free > 0 && goal > free && !shouldStop() &&
                        historyStore.checkedIgnoreEntries() == persistedIgnore &&
                        (dryRun || shizuku.runShell("pm trim-caches $goal").isSuccess)
                    val after = if (ok && !dryRun) systemCacheTotal(context, shizuku) else null
                    if (ok && !dryRun && (before == null || after == null || before <= after)) {
                        failedCount++
                        failureReasons += "系统已接收回收指令，缓存减少量无法验证，请勿自动重试"
                    } else if (ok) {
                        completedCategories += item.category.title
                        processedApps += item.packageName
                        completed += item.id
                        trimmed = true
                    } else {
                        failedCount++
                        failureReasons += "系统缓存回收指令返回失败"
                    }
                } else {
                    skippedCount++
                    failureReasons += "系统回收需单独确认且增强权限可用"
                }
                continue
            }

            val requiresShizuku = meta.requiresShizuku
            val expectedMod = meta.lastModifiedMs
            val file = File(item.path)
            val directoryReady = !meta.isDirectory || (
                processedDirectories.containsAll(meta.childDirectories) &&
                (dryRun || file.listFiles().isNullOrEmpty()))
            val ignored = latestIgnore
            val active = activePaths().map { CleanerSafetyEngine.canonicalizePath(it, sdcardPath) }.toSet()
            if (CleanerSafetyEngine.isIgnoredByUser(item.path, item.packageName, item.matchedRuleId, ignored, sdcardPath) ||
                active.any { item.path == it || item.path.startsWith("$it/") } ||
                (!requiresShizuku && (!file.exists() || file.isDirectory != meta.isDirectory || !directoryReady))) {
                skippedCount++
                failureReasons += "目标不存在或已受保护"
                continue
            }
            if (meta.digest != null) {
                val keep = meta.retainedPath?.let { File(it) }
                if (keep == null || keep == file || !keep.isFile ||
                    !keep.path.startsWith("$sdcardPath/") || selectedItems.any { it.path == keep.path }) {
                    skippedCount++
                    failureReasons += "保留副本已变化，已跳过重复项"
                    continue
                }
            }

            // 2. 删除前核心红线校验（仅拦截个人媒体/存档/用户忽略/活跃任务/路径越界，不因缓存时间戳微变误拦）
            val targetRoot = if (!requiresShizuku && sdcardOverride == null && !meta.isDirectory &&
                item.matchedRuleId == "omniquest_self_cache" && item.packageName == context.packageName &&
                item.category == com.omniquest.app.ui.cleaner.UnifiedJunkCategory.QUEST_JUNK &&
                item.path.startsWith(context.cacheDir.canonicalPath + "/")) context.cacheDir.canonicalPath else sdcardPath
            val isThumbCache = item.category == com.omniquest.app.ui.cleaner.UnifiedJunkCategory.THUMBNAIL_CACHE &&
                CleanerSafetyEngine.isThumbnailCachePath(item.path, targetRoot)
            val isEnhancedSpecial = item.matchedRuleId in enhancedRules
            val violatesBoundary = when {
                isEnhancedSpecial -> false
                !isThumbCache && CleanerSafetyEngine.isMandatoryProtectedPath(item.path, targetRoot) -> true
                CleanerSafetyEngine.isScopedSaveOrModPath(item.path, targetRoot) -> true
                !requiresShizuku && !meta.isDirectory && runCatching {
                    val rootCanonical = File(targetRoot).canonicalFile
                    !file.canonicalFile.path.startsWith(rootCanonical.path + File.separator)
                }.getOrDefault(true) -> true
                else -> false
            }
            if (violatesBoundary) {
                skippedCount++
                failureReasons += "受系统或存档保护，已跳过"
                continue
            }

            fun allowedNow(): Boolean {
                if (shouldStop()) return false
                if (activePaths().any {
                    val path = CleanerSafetyEngine.canonicalizePath(it, sdcardPath)
                    item.path == path || item.path.startsWith("$path/")
                }) return false
                val currentIgnore = historyStore.checkedIgnoreEntries()
                if (CleanerSafetyEngine.isIgnoredByUser(
                        item.path, item.packageName, item.matchedRuleId, currentIgnore, sdcardPath)) return false
                return requiresShizuku || (file.exists() && file.isDirectory == meta.isDirectory &&
                    (!meta.isDirectory || dryRun || file.list().isNullOrEmpty()))
            }
            currentCoroutineContext().ensureActive()
            // 3. 执行删除或移入回收站
            if (requiresShizuku) {
                if (sdcardOverride != null || meta.isDirectory || !runCatching { allowedNow() }.getOrDefault(false)) {
                    failureReasons += "增强文件不可处理，已跳过"
                    skippedCount++
                    continue
                }
                if (dryRun) {
                    deletedBytes += item.sizeBytes
                    completed += item.id
                    deletedFilesCount += item.fileCount
                    completedCategories += item.category.title
                    processedApps += item.packageName
                } else {
                    shizukuBatch += item
                    if (shizukuBatch.size >= 24) flushShizukuDeletes()
                }
            } else {
                if (!runCatching { allowedNow() }.getOrDefault(false)) {
                    skippedCount++
                    failureReasons += "目标或保护条件已变化"
                    continue
                }
                val target = File(item.path)
                val actualSize = if (target.isFile) target.length() else 0L
                if (dryRun) {
                    if (meta.isDirectory && !moveToTrash) processedDirectories += item.path
                    when {
                        moveToTrash && !meta.isDirectory -> {
                            movedToTrashCount++
                            movedToTrashBytes += actualSize
                            completed += item.id
                            deletedFilesCount += item.fileCount
                            completedCategories += item.category.title
                            processedApps += item.packageName
                        }
                        moveToTrash -> {
                            skippedCount++
                            failureReasons += "空目录无法移入回收站，未删除"
                        }
                        else -> {
                            deletedBytes += if (item.category.noByteClaim) 0L else actualSize
                            completed += item.id
                            deletedFilesCount += item.fileCount
                            completedCategories += item.category.title
                            processedApps += item.packageName
                        }
                    }
                    continue
                }
                if (moveToTrash && !meta.isDirectory) {
                    // Zero-byte regular files are recoverable too; never judge trash eligibility by size.
                    val moved = historyStore.moveChecked(target, trashRetentionDays, ::allowedNow)
                    if (moved.isSuccess && java.nio.file.Files.notExists(target.toPath(), java.nio.file.LinkOption.NOFOLLOW_LINKS)) {
                        movedToTrashCount++
                        movedToTrashBytes += actualSize
                        completed += item.id
                        deletedFilesCount += item.fileCount
                        completedCategories += item.category.title
                        processedApps += item.packageName
                    } else {
                        failedCount++
                        failureReasons += "回收站写入或源文件复核失败"
                    }
                } else if (moveToTrash && meta.isDirectory) {
                    skippedCount++
                    failureReasons += "空目录无法移入回收站，未删除"
                } else {
                    val ok = target.delete()
                    if (ok && java.nio.file.Files.notExists(target.toPath(), java.nio.file.LinkOption.NOFOLLOW_LINKS)) {
                        if (meta.isDirectory) {
                            processedDirectories += item.path
                            target.parentFile?.let { parent ->
                                if (parent.path in directoryTimes) directoryTimes[parent.path] = parent.lastModified()
                            }
                        }
                        deletedBytes += if (item.category.noByteClaim) 0L else actualSize
                        completed += item.id
                        deletedFilesCount += item.fileCount
                        completedCategories += item.category.title
                        processedApps += item.packageName
                    } else {
                        failedCount++
                        failureReasons += "文件删除失败，请检查权限"
                    }
                }
            }
        }

        flushShizukuDeletes()
        val freeAfter = readAvailableBytes(sdcard)
        val realDelta = if (freeAfter > 0L && freeBefore > 0L) freeAfter - freeBefore else 0L
        val reportedFreed = if (!dryRun && freeBefore > 0 && (deletedBytes > 0 || trimmed)) realDelta.coerceAtLeast(0) else 0L

        val summaryNote = buildString {
            if (movedToTrashCount > 0 && !dryRun) {
                if (movedToTrashBytes > 0L) {
                    append("已将 ${formatBytesSimple(movedToTrashBytes)} 移入回收站（清空回收站后才会实际增加可用空间）。")
                } else {
                    append("已将 $movedToTrashCount 个零字节文件移入回收站（清空回收站后才会实际删除）。")
                }
            }
            if (failureReasons.isNotEmpty()) {
                if (isNotEmpty()) append(" ")
                append(failureReasons.distinct().take(3).joinToString("；"))
            }
        }.ifBlank { null }

        // 写入持久化清理历史
        val persisted = dryRun || runCatching { historyStore.appendHistory(
            CleanHistoryUi(
                id = runId,
                timestamp = nowStr,
                deletedCount = deletedFilesCount,
                deletedBytes = deletedBytes,
                freeSpaceDeltaBytes = realDelta,
                categories = completedCategories.toList(),
                appsAffected = processedApps.size,
                skippedCount = skippedCount,
                failedCount = failedCount,
                failureReason = if (cancelled) "用户停止，已保留未处理项" else failureReasons.firstOrNull()
            )
        ) }.isSuccess

        CleanReportUi(
            freedBytes = reportedFreed,
            logicalDeletedBytes = deletedBytes,
            trashBytes = movedToTrashBytes,
            volumeDelta = realDelta.takeIf { freeBefore > 0 && freeAfter > 0 },
            cancelled = cancelled,
            processedIds = completed,
            deletedCount = deletedFilesCount,
            processedApps = processedApps.size,
            completedCategories = completedCategories.toList(),
            skippedCount = skippedCount,
            failedCount = failedCount,
            failedSummary = if (persisted) summaryNote else listOfNotNull(summaryNote, "历史写入失败，请复扫核验").joinToString(" "),
            remainingFreeBytes = freeAfter,
            movedToTrash = moveToTrash && deletedBytes == 0L && movedToTrashCount > 0,
            dryRun = dryRun
        )
    }

    private fun readAvailableBytes(dir: File): Long = runCatching {
        StatFs(dir.absolutePath).availableBytes
    }.getOrDefault(0L)

    private fun formatBytesSimple(bytes: Long): String = when {
        bytes >= 1024L * 1024L * 1024L -> "%.2f GB".format(bytes / (1024.0 * 1024.0 * 1024.0))
        bytes >= 1024L * 1024L -> "%.1f MB".format(bytes / (1024.0 * 1024.0))
        bytes >= 1024L -> "%.0f KB".format(bytes / 1024.0)
        else -> "$bytes B"
    }
}


/**
 * 预演（dry-run）与真实执行共用的清理规划入口。
 * plan(selection, dryRun=true) 走与真实清理完全相同的归属/安全/变更校验，只跳过实际删除、
 * 回收站移动与历史写入；返回的报告里 processedIds 即“将会处理”的集合，与真实执行的 processedIds 对齐。
 */
internal class CleanupPlanner(private val execution: CleanerExecutionEngine) {
    suspend fun plan(
        selection: List<CleanerUiItem>,
        itemMetadata: Map<String, ScannedItemMeta>,
        ignoreEntries: List<IgnoreEntryUi>,
        moveToTrash: Boolean,
        trashRetentionDays: Int,
        sdcardOverride: File? = null,
        dryRun: Boolean = false,
        shouldStop: () -> Boolean = { false }
    ): CleanReportUi = execution.executeCleanPlan(
        selection, itemMetadata, ignoreEntries, moveToTrash, trashRetentionDays,
        sdcardOverride, dryRun, shouldStop
    )
}
