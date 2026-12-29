package com.omniquest.app.cleaner

import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import android.os.Environment
import com.omniquest.app.shizuku.ShizukuController
import com.omniquest.app.ui.cleaner.CleanerSettingsUi
import com.omniquest.app.ui.cleaner.CleanerUiItem
import com.omniquest.app.ui.cleaner.IgnoreEntryUi
import com.omniquest.app.ui.cleaner.SafetyLevel
import com.omniquest.app.ui.cleaner.UnifiedJunkCategory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.attribute.BasicFileAttributes
import java.util.UUID

/** v2 扫描阶段：UI 在 phaseTotal 未知时显示不确定进度，不再用阶段文字映射假百分比。 */
enum class CleanerScanPhase {
    PREPARING, PACKAGE_LIST, SHARED_STORAGE, APP_CACHE, SYSTEM_JUNK, FINISHING
}

data class CleanerScanProgress(
    val stageText: String = "正在初始化扫描引擎……",
    val currentTarget: String = "",
    val scannedFiles: Int = 0,
    val foundBytes: Long = 0L,
    val phase: CleanerScanPhase = CleanerScanPhase.PREPARING,
    val dirsVisited: Int = 0,
    val filesVisited: Int = 0,
    val filesClassified: Int = 0,
    val recommendBytes: Long = 0L,
    val reviewBytes: Long = 0L,
    val protectedCount: Int = 0,
    val unreadableCount: Int = 0,
    val currentPath: String = "",
    /** 阶段内已完成数；phaseTotal <= 0 表示总数未知。 */
    val phaseDone: Int = 0,
    val phaseTotal: Int = -1,
    /** 全局单调递增总进度（0f..1f），避免 UI 定时器假推演或回退。 */
    val overallProgress: Float = 0f
)

data class CleanerUnifiedScanResult(
    val items: List<CleanerUiItem> = emptyList(),
    val itemMetadata: Map<String, ScannedItemMeta> = emptyMap(),
    val shizukuConnected: Boolean = false,
    val inaccessibleAreas: List<String> = emptyList(),
    val dryRunHitsByRuleId: Map<String, Int> = emptyMap(),
    val scannedFilesCount: Int = 0,
    val coverage: ScanCoverage = ScanCoverage(),
    val scannedAtMs: Long = System.currentTimeMillis(),
    /** v2：所有判定的聚合（含 PROTECTED / NO_RULE / UNREADABLE），驱动结果解释与范围展示。 */
    val classificationAggregate: ClassificationAggregate = ClassificationAggregate(),
    val ruleFingerprint: String? = null,
    internal val packageCaches: PackageCaches? = null,
    internal val readOnlyIndex: VrFileIndex? = null
)

data class ScannedItemMeta(
    val canonicalPath: String,
    val lastModifiedMs: Long,
    val isDirectory: Boolean,
    val requiresShizuku: Boolean,
    val identity: String? = null,
    val retainedPath: String? = null,
    val digest: String? = null,
    val mode: Int = 0,
    val childDirectories: Set<String> = emptySet()
)

/**
 * v2 统一扫描引擎（单次遍历 → 逐文件 Classification → 聚合）。
 *
 * 与 v1 的关键差异：
 * - CoverageCounter.eligible() 不再承担 age filter，只是去重 / 统计；
 * - 任何被访问的文件都会产生 Classification（RECOMMEND / REVIEW / ANALYZE_ONLY / PROTECTED / ...）；
 * - 不再二次 readTree 盘点（资源清单由同一次遍历的聚合推导）；
 * - Shizuku 只发起一次 NUL 分隔的 find，路径含换行也能解析；
 * - 共享存储目录上下文（cache 祖先 / .thumbnails / 归属包名猜测）参与分类。
 */
internal class CleanerScanEngine(
    private val context: Context,
    /** 可空仅用于单元测试：sdcardOverride != null 时不会触碰 Shizuku。 */
    private val shizuku: ShizukuController?,
    private val ruleRepository: CleanerRuleRepository,
    private val activePaths: () -> Set<String>,
    private val completedTransfers: () -> Set<String>
) {
    private val logExtensions = setOf("log", "dmp", "tombstone", "trace")
    private val apkExtensions = setOf("apk", "apks", "apkm", "xapk")

    suspend fun scanAll(
        settings: CleanerSettingsUi,
        ignoreEntries: List<IgnoreEntryUi>,
        sdcardOverride: File? = null,
        onProgress: (CleanerScanProgress) -> Unit = {}
    ): CleanerUnifiedScanResult = withContext(Dispatchers.IO) {
        val nowMs = System.currentTimeMillis()
        val rawRoot = sdcardOverride ?: Environment.getExternalStorageDirectory()
        val sdcard = if (sdcardOverride != null) runCatching { rawRoot.canonicalFile }.getOrElse { rawRoot } else rawRoot
        val sdcardPath = CleanerSafetyEngine.canonicalizePath(sdcard.absolutePath, sdcard.absolutePath)
        val retentionHours = settings.cacheRetentionHours.takeIf { it in setOf(6, 24, 72, 168) } ?: 0
        val logRetentionDays = when (settings.logRetentionIndex) {
            0 -> 3
            2 -> 14
            else -> 7
        }
        val logMinAgeMs = logRetentionDays * 24L * 3600L * 1000L
        // A service being restored during cold start would otherwise trigger
        // a second traversal of shared storage in CleanerManager.
        val shizukuReady = if (sdcardOverride != null || shizuku == null) false else {
            shizuku.probeStorage() || ((shizuku.startOnLocalAdb.value || shizuku.restoreOnBoot.value ||
                shizuku.localAdbAutoStarting.value || shizuku.activating.value) &&
                withTimeoutOrNull(1800) { shizuku.status.first { it.connected } } != null &&
                shizuku.probeStorage())
        }
        val rules = ruleRepository.activeRules()

        var phase = CleanerScanPhase.PREPARING
        var phaseText = "正在准备扫描引擎……"
        var currentTarget = ""
        var phaseDone = 0
        var phaseTotal = -1

        val aggregator = ClassificationAggregator()
        val vrIndex = VrFileIndex()
        val items = ArrayList<CleanerUiItem>()
        val metaMap = HashMap<String, ScannedItemMeta>()
        val ruleHits = HashMap<String, Int>()
        val inaccessible = ArrayList<String>()
        val seenApkSignatures = HashMap<String, String>()

        var scannedFiles = 0
        var directoriesVisited = 0
        var recommendBytes = 0L
        var reviewBytes = 0L
        var protectedCount = 0
        var unreadableCount = 0
        var sharedBytes = 0L
        var androidFileCount = 0
        var hiddenFileCount = 0
        var lastEmit = 0L
        var visitTick = 0
        var maxOverallProgress = 0.02f
        var currentTopIndex = 0
        var totalTopEntries = 0
        var filesInCurrentTop = 0
        val seenAndroidPackages = HashSet<String>()

        var installedNames: Set<String>? = null
        var allKnownPackages: Set<String>? = null

        fun computeOverallProgress(): Float = when (phase) {
            CleanerScanPhase.PREPARING -> 0.03f
            CleanerScanPhase.PACKAGE_LIST -> if (installedNames != null) 0.11f else 0.07f
            CleanerScanPhase.SHARED_STORAGE -> {
                if (totalTopEntries > 0) {
                    val sub = (1f - 1f / (1f + filesInCurrentTop / 120f)).coerceIn(0f, 0.92f)
                    val ratio = ((currentTopIndex.toFloat() + sub) / totalTopEntries.toFloat()).coerceIn(0f, 1f)
                    0.12f + 0.40f * ratio
                } else {
                    val sub = (1f - 1f / (1f + scannedFiles / 300f)).coerceIn(0f, 0.92f)
                    0.12f + 0.40f * sub
                }
            }
            CleanerScanPhase.APP_CACHE -> {
                val expectedPkgs = (allKnownPackages?.size ?: installedNames?.size ?: 32).coerceAtLeast(8)
                val pkgFrac = (seenAndroidPackages.size.toFloat() / expectedPkgs.toFloat()).coerceIn(0f, 0.92f)
                val fileFrac = (1f - 1f / (1f + androidFileCount / 500f)).coerceIn(0f, 0.88f)
                0.52f + 0.41f * maxOf(pkgFrac, fileFrac)
            }
            CleanerScanPhase.SYSTEM_JUNK -> 0.94f
            CleanerScanPhase.FINISHING -> 0.97f
        }

        fun emit(force: Boolean = false, finished: Boolean = false) {
            if (!force && ++visitTick < 13) return
            val now = System.currentTimeMillis()
            if (!force && now - lastEmit < 65L) return
            visitTick = 0
            lastEmit = now
            val nextOverall = if (finished) {
                1.0f
            } else {
                maxOf(maxOverallProgress, computeOverallProgress()).coerceIn(0.02f, 0.99f)
            }
            maxOverallProgress = nextOverall
            onProgress(
                CleanerScanProgress(
                    stageText = phaseText,
                    currentTarget = currentTarget,
                    scannedFiles = scannedFiles,
                    foundBytes = recommendBytes + reviewBytes,
                    phase = phase,
                    dirsVisited = directoriesVisited,
                    filesVisited = scannedFiles,
                    filesClassified = scannedFiles,
                    recommendBytes = recommendBytes,
                    reviewBytes = reviewBytes,
                    protectedCount = protectedCount,
                    unreadableCount = unreadableCount,
                    currentPath = currentTarget,
                    phaseDone = phaseDone,
                    phaseTotal = phaseTotal,
                    overallProgress = nextOverall
                )
            )
        }

        emit(true)

        var appLabels = emptyMap<String, String>()
        var appVersions = emptyMap<String, Long>()
        var protectionPackages: Set<String>? = null
        var classifier: CleanerScanClassifier? = null
        var inventory: Set<String>? = null
        val active = activePaths().map { CleanerSafetyEngine.canonicalizePath(it, sdcardPath) }.toSet()
        fun classifyFile(fact: FileFact, rel: String, mode: Int = 0): Classification {
            if (rel.startsWith("Android/obb/") || rel.startsWith("ModData/") ||
                rel.startsWith(SIDELOAD_ROOT) || ('.' in rel.substringBefore('/') && '/' in rel)) {
                val candidate = enhancedCandidate(fact, sdcardPath, inventory, nowMs, mode)
                if (candidate != null && rules.any { it.enabled && it.id == candidate.ruleId } &&
                    active.none { fact.path == it || fact.path.startsWith("$it/") } &&
                    !CleanerSafetyEngine.isIgnoredByUser(fact.path, candidate.ownerPackage.orEmpty(),
                        candidate.ruleId, ignoreEntries, sdcardPath)) return candidate
                if (rel.startsWith("Android/obb/") || rel.startsWith("ModData/") || rel.startsWith(SIDELOAD_ROOT) ||
                    (rel.substringBefore('/').count { it == '.' } >= 2 && CorpseAttributionDb.owner(rel) != null))
                    return Classification(fact, CorpseAttributionDb.owner(rel), verdict = Verdict.PROTECTED,
                        reasonCode = ReasonCode.MANDATORY_PROTECTED, ageBucket = fact.ageBucket(nowMs))
            }
            val classification = classifier!!.classify(fact, rel)
            if (classification.category == UnifiedJunkCategory.UNINSTALL_RESIDUE &&
                classification.verdict.isActionable && sdcardOverride == null &&
                (inventory == null || fact.source != FactSource.SHIZUKU ||
                    CleanerSafetyEngine.isProtectedSystemPackage(classification.ownerPackage.orEmpty()))) {
                return classification.copy(verdict = Verdict.PROTECTED, reasonCode = ReasonCode.MANDATORY_PROTECTED)
            }
            return classification
        }

        fun relativeOf(node: File): String =
            node.absolutePath.removePrefix("$sdcardPath/").let { if (it == node.absolutePath) node.name else it }

        fun defaultImpact(c: Classification): String = when (c.kind) {
            FileKind.APP_CACHE -> "删除后应用可能需要重新下载或生成缓存"
            FileKind.LOG -> "保留近期日志用于排障，仅清理历史归档"
            FileKind.TEMP -> "清理过期临时文件，不影响已完成文件"
            FileKind.INSTALLER -> "删除后如需再次安装需重新获取安装包"
            FileKind.THUMBNAIL -> "只删除缩略图索引，不影响原始照片"
            FileKind.SYSTEM_JUNK -> "清理系统或应用生成的元数据文件"
            FileKind.EMPTY -> "仅整理目录结构，不虚报释放空间"
            else -> "请确认用途后再清理"
        }

        val installerAnalysisCache = HashMap<String, InstallerAnalysis>()
        fun resolveInstallerAnalysis(fact: FileFact): InstallerAnalysis {
            return installerAnalysisCache.getOrPut(fact.path) {
                val fileName = fact.path.substringAfterLast('/')
                val ext = if (fileName.contains('.')) fileName.substringAfterLast('.').lowercase() else ""
                inspectInstallerFile(
                    File(fact.path), ext, installedNames, appLabels, appVersions, seenApkSignatures
                )
            }
        }

        fun createItem(c: Classification): CleanerUiItem? {
            val fact = c.fact
            val rule = c.ruleId?.let { id -> rules.firstOrNull { it.id == id } }
            val fileName = fact.path.substringAfterLast('/')
            var name = fileName
            var appName = when {
                c.ownerPackage == context.packageName -> "OmniQuest"
                c.ownerPackage != null -> appLabels[c.ownerPackage] ?: c.ownerPackage
                else -> "共享存储"
            }
            var packageName = c.ownerPackage ?: "storage.shared"
            var subType = rule?.name ?: c.category.title
            var reason = rule?.description?.takeIf { it.isNotBlank() } ?: c.reasonCode.label
            var impact = rule?.impact?.takeIf { it.isNotBlank() } ?: defaultImpact(c)

            if (c.kind == FileKind.INSTALLER) {
                val analysis = resolveInstallerAnalysis(fact)
                appName = analysis.appLabel
                packageName = analysis.packageName
                subType = analysis.statusTag
                impact = analysis.impact
                reason = "安装包分析：${analysis.statusTag}（位于 ${File(fact.path).parentFile?.name.orEmpty()}）"
            } else if (c.kind == FileKind.EMPTY) {
                name = "$fileName（空目录）"
                appName = "共享存储"
                packageName = "storage.shared"
                subType = "空目录"
                reason = "名称类似缓存的空目录，超过 24 小时未修改"
                impact = "仅整理目录结构，不虚报释放空间"
            }

            if (c.verdict == Verdict.REVIEW && c.reasonCode in setOf(ReasonCode.WITHIN_RETENTION,
                    ReasonCode.APP_RUNNING, ReasonCode.LARGE_FILE, ReasonCode.HARDLINK)) {
                reason = c.reasonCode.label
            }
            val safety = if (c.verdict == Verdict.RECOMMEND) SafetyLevel.SAFE_GREEN else SafetyLevel.REVIEW_YELLOW
            return CleanerUiItem(
                id = UUID.randomUUID().toString(),
                category = c.category,
                appName = appName,
                packageName = packageName,
                name = name,
                path = fact.path,
                sizeBytes = fact.size,
                fileCount = 1,
                modifiedText = formatRelativeAge(fact.mtimeMs, nowMs),
                subTypeTag = subType,
                safety = safety,
                reason = reason,
                impact = impact,
                matchedRuleId = c.ruleId
            )
        }

        fun register(c: Classification, mode: Int = 0) {
            val upgraded = if (c.verdict == Verdict.REVIEW && c.kind == FileKind.INSTALLER &&
                c.fact.identity != null && c.reasonCode == ReasonCode.INSTALLER
            ) {
                val analysis = resolveInstallerAnalysis(c.fact)
                if (analysis.statusTag in setOf("已安装相同版本", "已安装更新版本")) {
                    c.copy(verdict = Verdict.RECOMMEND)
                } else c
            } else c
            val effective = if (upgraded.verdict.isActionable && upgraded.fact.identity == null) {
                upgraded.copy(verdict = Verdict.UNREADABLE, reasonCode = ReasonCode.UNREADABLE)
            } else upgraded
            aggregator.add(effective)
            scannedFiles++
            if (effective.fact.path.contains("/Android/")) {
                androidFileCount++
                val afterAndroid = effective.fact.path.substringAfter("/Android/", "")
                val subRoot = afterAndroid.substringBefore('/')
                if (subRoot in setOf("data", "media", "obb")) {
                    val pkg = afterAndroid.substringAfter('/', "").substringBefore('/')
                    if (pkg.isNotBlank()) seenAndroidPackages.add(pkg)
                }
            }
            if (effective.fact.hidden) hiddenFileCount++
            when (effective.verdict) {
                Verdict.RECOMMEND -> recommendBytes += effective.fact.size
                Verdict.REVIEW -> reviewBytes += effective.fact.size
                Verdict.PROTECTED -> protectedCount++
                Verdict.UNREADABLE -> unreadableCount++
                else -> Unit
            }
            if (effective.verdict.isActionable) {
                val item = createItem(effective) ?: return
                items += item
                metaMap[item.id] = ScannedItemMeta(
                    canonicalPath = effective.fact.path,
                    lastModifiedMs = effective.fact.mtimeMs,
                    isDirectory = effective.fact.isDir,
                    requiresShizuku = effective.fact.source == FactSource.SHIZUKU,
                    identity = effective.fact.identity, mode = mode
                )
                effective.ruleId?.let { ruleHits[it] = (ruleHits[it] ?: 0) + 1 }
            }
        }

        fun recordUnreadable(node: File, rel: String, directory: Boolean = false) {
            val fact = FileFact(node.path, "sdcard", 0L, 0L, null, 1, directory, false, false, FactSource.LOCAL_FS)
            register(
                Classification(
                    fact = fact,
                    kind = FileKind.UNKNOWN,
                    category = UnifiedJunkCategory.UNKNOWN_FILES,
                    verdict = Verdict.UNREADABLE,
                    reasonCode = ReasonCode.UNREADABLE,
                    ageBucket = AgeBucket.UNDER_10M
                )
            )
        }

        val emptyDirectories = hashSetOf<String>()
        fun recordEmptyDir(node: File, attrs: BasicFileAttributes, children: Array<File>) {
            val mtime = node.lastModified()
            val age = (nowMs - mtime).coerceAtLeast(0L)
            val rel = relativeOf(node)
            val hidden = node.name.startsWith(".") || rel.split('/').any { it.startsWith(".") }
            val fact = FileFact(node.path, "sdcard", 0L, mtime, attrs.fileKey()?.toString(), 1, true, false, hidden, FactSource.LOCAL_FS)
            val protectedDir = mtime <= 0 || rel.substringBefore('/') in protectionPackages.orEmpty() ||
                CleanerSafetyEngine.isIgnoredByUser(node.path, "storage.shared", null, ignoreEntries, sdcardPath) ||
                active.any { node.path == it || node.path.startsWith("$it/") || it.startsWith(node.path + "/") } ||
                CleanerSafetyEngine.isMandatoryProtectedPath(node.path, sdcardPath) ||
                CleanerSafetyEngine.isProtectedInstalledAppPath(node.path, protectionPackages, sdcardPath) ||
                CleanerSafetyEngine.isScopedSaveOrModPath(node.path, sdcardPath)
            val verdict = if (protectedDir || age < 86_400_000L) Verdict.PROTECTED else Verdict.REVIEW
            val reason = when {
                protectedDir -> ReasonCode.MANDATORY_PROTECTED
                age >= 24L * 3_600_000L -> ReasonCode.EMPTY_DIRECTORY
                else -> ReasonCode.WITHIN_RETENTION
            }
            register(
                Classification(
                    fact = fact,
                    kind = FileKind.EMPTY,
                    category = UnifiedJunkCategory.EMPTY_ITEMS,
                    verdict = verdict,
                    reasonCode = reason,
                    ageBucket = AgeBucket.of(age)
                )
            )
            if (verdict == Verdict.REVIEW && fact.identity != null) {
                emptyDirectories += node.path
                val id = items.last().id
                metaMap[id] = metaMap.getValue(id).copy(childDirectories = children.mapTo(hashSetOf()) { it.path })
            }
        }

        val ownExternal = if (sdcardOverride == null && !shizukuReady) context.externalCacheDir else null
        val privateRoot = if (sdcardOverride == null) context.cacheDir.canonicalFile else null
        val selfRule = rules.firstOrNull { it.enabled && it.id == "omniquest_self_cache" }
        var ownExternalVisited = false
        suspend fun visitLocal(node: File, depth: Int) {
            if (node == ownExternal) ownExternalVisited = true
            currentCoroutineContext().ensureActive()
            if (depth > 64) {
                recordUnreadable(node, relativeOf(node), node.isDirectory)
                return
            }
            val rel = relativeOf(node)
            val attrs = runCatching {
                Files.readAttributes(node.toPath(), BasicFileAttributes::class.java, LinkOption.NOFOLLOW_LINKS)
            }.getOrNull()
            if (attrs == null) {
                recordUnreadable(node, rel, node.isDirectory)
                return
            }
            if (attrs.isSymbolicLink) {
                val fact = FileFact(node.path, "sdcard", 0L, 0L, null, 1, false, true, node.name.startsWith("."), FactSource.LOCAL_FS)
                register(Classification(fact, kind = FileKind.UNKNOWN, verdict = Verdict.PROTECTED, reasonCode = ReasonCode.SYMLINK, ageBucket = AgeBucket.UNDER_10M))
                return
            }
            val canonicalOk = runCatching { node.canonicalFile == node }.getOrElse { false }
            if (!canonicalOk) {
                val fact = FileFact(node.path, "sdcard", 0L, 0L, null, 1, attrs.isDirectory, true, node.name.startsWith("."), FactSource.LOCAL_FS)
                register(Classification(fact, kind = FileKind.UNKNOWN, verdict = Verdict.PROTECTED, reasonCode = ReasonCode.SYMLINK, ageBucket = AgeBucket.UNDER_10M))
                return
            }
            if (attrs.isDirectory) {
                directoriesVisited++
                currentTarget = rel
                emit()
                val children = runCatching { node.listFiles() }.getOrNull()
                if (children == null) {
                    recordUnreadable(node, rel, true)
                    return
                }
                for (child in children) visitLocal(child, depth + 1)
                if (depth >= 2 && children.all { it.path in emptyDirectories } &&
                    node.path.startsWith("$sdcardPath/")) {
                    val lower = node.name.lowercase()
                    if (lower.contains("cache") || lower.contains("temp") || lower.contains("tmp")) {
                        recordEmptyDir(node, attrs, children)
                    }
                }
                return
            }
            if (!attrs.isRegularFile) {
                val fact = FileFact(node.path, "sdcard", 0L, node.lastModified(), null, 1, false, false, node.name.startsWith("."), FactSource.LOCAL_FS)
                register(Classification(fact, kind = FileKind.UNKNOWN, verdict = Verdict.PROTECTED, reasonCode = ReasonCode.MANDATORY_PROTECTED, ageBucket = AgeBucket.of(nowMs - fact.mtimeMs)))
                return
            }
            val hidden = node.name.startsWith(".") || rel.split('/').any { it.startsWith(".") }
            val nlink = runCatching {
                (Files.getAttribute(node.toPath(), "unix:nlink", LinkOption.NOFOLLOW_LINKS) as Number).toInt()
            }.getOrDefault(1)
            val fact = FileFact(
                path = node.path,
                volume = "sdcard",
                size = attrs.size(),
                mtimeMs = attrs.lastModifiedTime().toMillis(),
                identity = attrs.fileKey()?.toString(),
                nlink = nlink,
                isDir = false,
                isSymlink = false,
                hidden = hidden,
                source = FactSource.LOCAL_FS
            )
            if (privateRoot != null && node.path.startsWith(privateRoot.path + "/")) {
                val pkg = context.packageName
                val rule = selfRule?.id
                val age = nowMs - fact.mtimeMs
                val (verdict, reason) = when {
                    fact.mtimeMs <= 0 -> Verdict.UNREADABLE to ReasonCode.UNREADABLE
                    CleanerSafetyEngine.isMandatoryProtectedPath(node.path, privateRoot.path) ||
                        CleanerSafetyEngine.isScopedSaveOrModPath(node.path, privateRoot.path) ->
                        Verdict.PROTECTED to ReasonCode.MANDATORY_PROTECTED
                    CleanerSafetyEngine.isIgnoredByUser(node.path, pkg, rule, ignoreEntries, privateRoot.path) ->
                        Verdict.IGNORED_BY_USER to ReasonCode.USER_IGNORED
                    activePaths().any { node.path == it || node.path.startsWith("$it/") } ->
                        Verdict.PROTECTED to ReasonCode.ACTIVE_TASK
                    age < CleanerSafetyEngine.RECENT_WRITE_GUARD_MS -> Verdict.PROTECTED to ReasonCode.RECENT_WRITE_GUARD
                    rule == null || CleanerSafetyEngine.hasWeakSaveHint(node.path, privateRoot.path) ->
                        Verdict.ANALYZE_ONLY to ReasonCode.NO_SPECIFIC_RULE
                    age < retentionHours * 3_600_000L -> Verdict.REVIEW to ReasonCode.WITHIN_RETENTION
                    nlink > 1 -> Verdict.REVIEW to ReasonCode.HARDLINK
                    fact.size > 500L * 1024 * 1024 -> Verdict.REVIEW to ReasonCode.LARGE_FILE
                    else -> Verdict.RECOMMEND to ReasonCode.RECOMMENDED
                }
                register(Classification(fact.copy(volume = "app-cache"), pkg, OwnerConfidence.HIGH, FileKind.APP_CACHE,
                    UnifiedJunkCategory.QUEST_JUNK, rule, verdict, reason, AgeBucket.of(age)))
                return
            }
            if (!rel.startsWith("Android/")) {
                sharedBytes += fact.size
                vrIndex.add(fact.path, fact.size, fact.mtimeMs)
            }
            val c = classifyFile(fact, rel)
            register(c)
            filesInCurrentTop++
            currentTarget = rel
            emit()
        }

        // ---- 准备：可信安装清单 ----
        phase = CleanerScanPhase.PACKAGE_LIST
        phaseText = "正在读取已安装应用清单……"
        emit(true)
        // Only the external-cache breakdown depends on the file inventory.
        val cacheTask = if (shizuku != null && sdcardOverride == null) async {
            try {
                appCacheStats(context, shizuku, CleanerUnifiedScanResult())
            } catch (e: Exception) {
                currentCoroutineContext().ensureActive()
                null
            }
        } else null
        val installedMap = loadTrustedInstalledPackages()
        val session = shizuku?.takeIf { shizukuReady }
        val allUsers = session?.runShell("pm list packages -U --user all")?.getOrNull()?.let(::parsePackageList)
        val retained = session?.let { trustedPackages(it) }
        val fallbackKnown = when {
            sdcardOverride != null -> installedMap?.keys
            retained != null -> retained
            else -> loadTrustedInstalledPackages(PackageManager.MATCH_UNINSTALLED_PACKAGES or
                PackageManager.MATCH_DISABLED_COMPONENTS)?.keys
        }
        val installed = allUsers ?: installedMap?.keys
        // Never infer removal from an unavailable or partial retained-package inventory.
        installedNames = installed?.takeIf { fallbackKnown != null }
        appLabels = installedMap?.mapValues { it.value.first }.orEmpty()
        appVersions = installedMap?.mapValues { it.value.second }.orEmpty()
        if (installedNames == null) inaccessible += "无法核验已安装及保留数据的应用"
        allKnownPackages = installedNames?.plus(fallbackKnown.orEmpty())
        protectionPackages = allKnownPackages

        if (sdcardOverride == null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && !Environment.isExternalStorageManager()) {
            inaccessible += "未开启所有文件访问，仅检查应用可见的共享文件"
        }

        inventory = verifiedInventory(allUsers, retained)?.plus(installedMap.orEmpty().keys)
        if (session != null && inventory == null) inaccessible += "多用户或保留数据清单无法核验，已保护卸载残留"
        val completed = completedTransfers().map { CleanerSafetyEngine.canonicalizePath(it, sdcardPath) }.toSet()
        // 仅保护当前实际处于前台交互的第三方应用（排除桌面与 OmniQuest 自身），
        // 避免将所有后台挂起/缓存进程或未开启 Shizuku 时的全部已装应用误判为“运行中”而取消默认勾选。
        val runningPackages = if (sdcardOverride != null || session == null) emptySet() else {
            val resumedOutput = session.runShell(
                "dumpsys activity activities 2>/dev/null | grep -E 'topResumedActivity|mResumedActivity'"
            ).getOrNull().orEmpty()
            val pkgRegex = Regex("([A-Za-z][A-Za-z0-9_]*(?:\\.[A-Za-z0-9_]+)+)/")
            pkgRegex.findAll(resumedOutput)
                .map { it.groupValues[1] }
                .filterNot {
                    it == context.packageName ||
                        it == "com.oculus.vrshell" ||
                        it == "com.oculus.shellenv" ||
                        it == "com.oculus.systemux"
                }
                .toSet()
        }

        classifier = CleanerScanClassifier(
            nowMs = nowMs,
            sdcardPath = sdcardPath,
            rules = rules,
            installedPackages = installedNames,
            allKnownPackages = allKnownPackages,
            activePaths = active,
            ignoreEntries = ignoreEntries,
            completedTransfers = completed,
            retentionHours = retentionHours,
            logMinAgeMs = logMinAgeMs,
            selfPackage = context.packageName,
            runningPackages = runningPackages,
            lastUses = if (sdcardOverride == null) lastGameUses(context, nowMs) else emptyMap()
        )

        // ---- 共享存储 ----
        phase = CleanerScanPhase.SHARED_STORAGE
        phaseText = "正在检查共享存储……"
        phaseDone = 0
        phaseTotal = -1
        emit(true)
        val topEntries = runCatching { sdcard.listFiles() }.getOrNull()
        if (topEntries == null) inaccessible += "共享存储不可读取"
        if (topEntries != null) {
            val nonAndroid = topEntries.filterNot { it.name.equals("Android", ignoreCase = true) }
            totalTopEntries = nonAndroid.size
            phaseTotal = nonAndroid.size
            for ((index, top) in nonAndroid.withIndex()) {
                currentCoroutineContext().ensureActive()
                currentTopIndex = index
                filesInCurrentTop = 0
                phaseDone = index
                currentTarget = top.name
                visitLocal(top, 0)
                phaseDone = index + 1
                emit(true)
            }
            currentTopIndex = nonAndroid.size
            phaseDone = nonAndroid.size
            phaseTotal = -1
        }

        // ---- Android 目录 ----
        phase = CleanerScanPhase.APP_CACHE
        phaseText = "正在扫描应用缓存……"
        emit(true)
        val androidDir = File(sdcard, "Android")

        suspend fun scanWithShizuku() {
            val client = shizuku ?: return
            val ctx = currentCoroutineContext()
            val command = questStatCommand(sdcardPath)
            var finished = false
            directoriesVisited++ // Android
            var rawIndex = 0
            var malformed = 0

            fun recordUnparsed() {
                val fact = FileFact("shizuku://unparsed/${rawIndex++}", "sdcard", 0L, 0L, null, 1, false, false, false, FactSource.SHIZUKU)
                register(Classification(fact, verdict = Verdict.UNREADABLE, reasonCode = ReasonCode.UNREADABLE, ageBucket = AgeBucket.UNDER_10M))
                malformed++
            }

            fun processRecord(record: ShizukuStatRecord) {
                val rel = record.relative
                val abs = if (rel.startsWith(SIDELOAD_ROOT)) rel else "$sdcardPath/$rel"
                val hidden = rel.split('/').any { it.startsWith(".") }
                val fact = FileFact(
                    path = abs,
                    volume = "sdcard",
                    size = record.sizeBytes,
                    mtimeMs = record.mtimeMs,
                    identity = record.rawIdentity,
                    nlink = record.nlink,
                    isDir = false,
                    isSymlink = false,
                    hidden = hidden,
                    source = FactSource.SHIZUKU
                )
                register(classifyFile(fact, rel, record.mode), record.mode)
                currentTarget = rel
                phaseDone = scannedFiles
                emit()
            }

            try {
                client.streamProcess(command) { input, _ ->
                    parseShizukuStatStream(
                        reader = input.bufferedReader(Charsets.UTF_8),
                        onRecord = { rec -> processRecord(rec); ctx.ensureActive() },
                        onUnparsed = { recordUnparsed() },
                        onMarker = { marker ->
                            ctx.ensureActive()
                            if (marker == "D") directoriesVisited++ else finished = true
                        }
                    )
                }
            } catch (e: Exception) {
                ctx.ensureActive()
                android.util.Log.w("CleanerScan", "Android stream stopped after $androidFileCount entries: ${e.javaClass.simpleName} at ${e.stackTrace.firstOrNull()}")
                inaccessible += "部分 Android 目录无法读取（Shizuku 扫描中断）"
            }
            if (!finished && inaccessible.none { it.contains("Shizuku 扫描中断") }) inaccessible += "Android 目录读取不完整"
            if (malformed > 0) inaccessible += "$malformed 条 Android 文件记录无法解析，已计入不可读"

            var tmpFinished = false
            try {
                client.streamProcess(questStatCommand(sdcardPath, sideload = true)) { input, _ ->
                    parseShizukuStatStream(input.bufferedReader(), { rec ->
                        ctx.ensureActive()
                        if (rec.relative.startsWith(SIDELOAD_ROOT)) processRecord(rec)
                    }, { recordUnparsed() }, { if (it == "END") tmpFinished = true })
                }
            } catch (e: Exception) {
                ctx.ensureActive()
                tmpFinished = false
            }
            if (!tmpFinished) inaccessible += "/data/local/tmp 读取不完整"

        }

        if (sdcardOverride != null) {
            if (androidDir.exists()) visitLocal(androidDir, 0)
        } else if (shizukuReady) {
            scanWithShizuku()
            if (shizuku?.runShell("pm help | grep trim-caches")?.isSuccess == true) {
                val trimItem = CleanerUiItem(
                    id = "sys_trim_caches",
                    category = UnifiedJunkCategory.SYSTEM_JUNK,
                    appName = "Horizon OS 系统",
                    packageName = "android",
                    name = "系统级缓存回收（独立可选）",
                    path = "system://pm-trim-caches",
                    sizeBytes = 0L,
                    fileCount = 1,
                    modifiedText = "按需执行",
                    subTypeTag = "无法精确估算",
                    safety = SafetyLevel.REVIEW_YELLOW,
                    reason = "通过 Shizuku 安全回收低优先级系统缓存，仅在您勾选时执行",
                    impact = "由系统安全回收临时缓存，实际释放容量以执行后为准",
                    isSystemTrimAction = true
                )
                items += trimItem
                metaMap[trimItem.id] = ScannedItemMeta("system://pm-trim-caches", 0L, false, true, null)
            }
        } else {
            val canList = runCatching { androidDir.exists() && androidDir.listFiles()?.isNotEmpty() == true }.getOrDefault(false)
            if (canList) visitLocal(androidDir, 0)
            else inaccessible += "Android/data 与 Android/obb（未连接 Shizuku，受限区域未纳入扫描）"
        }

        // ---- OmniQuest 自身外部缓存（Shizuku 未覆盖时用本地 File API 补扫） ----
        if (sdcardOverride == null && !shizukuReady) {
            val extCache = context.externalCacheDir
            if (!ownExternalVisited && extCache != null && extCache.exists()) {
                visitLocal(extCache, 0)
            }
        }

        if (privateRoot != null) visitLocal(privateRoot, 0)

        // ---- 汇总 ----
        phase = CleanerScanPhase.FINISHING
        phaseText = "正在汇总扫描结果……"
        currentTarget = ""
        phaseTotal = -1
        emit(true)
        if (unreadableCount > 0) inaccessible += "${unreadableCount} 处读取或身份核验受限"
        val aggregate = aggregator.snapshot()
        val cacheBuckets = aggregate.buckets.filter { it.kind == FileKind.APP_CACHE }
        val recentShared = aggregate.buckets.filter { it.kind != FileKind.APP_CACHE && it.reasonCode == ReasonCode.RECENT_WRITE_GUARD }
        val recentBuckets = cacheBuckets.filter { it.reasonCode == ReasonCode.RECENT_WRITE_GUARD }
        val caches = if (shizuku != null && sdcardOverride == null) {
            cacheTask?.await()?.let { stats ->
                val external = aggregate.buckets.filter { it.standardExternalCache }.groupBy { it.ownerPackage }
                stats.copy(rows = stats.rows.map { it.copy(external = external[it.pkg].orEmpty()) }
                    .sortedByDescending { it.systemBytes ?: it.external.sumOf { bucket -> bucket.bytes } })
            }.also { stats ->
                if (stats == null) inaccessible += "内部缓存统计不可用"
                if (stats?.authorized == false) inaccessible += "缺少使用情况权限，无法实时核验内部缓存"
            }
        } else null
        val coverage = ScanCoverage(
            cacheFiles = cacheBuckets.sumOf { it.count },
            cacheBytes = cacheBuckets.sumOf { it.bytes },
            recentFiles = recentBuckets.sumOf { it.count },
            recentBytes = recentBuckets.sumOf { it.bytes },
            directories = directoriesVisited,
            unreadable = unreadableCount,
            protectedItems = aggregate.countOf(Verdict.PROTECTED),
            retentionHours = retentionHours,
            ignored = aggregate.countOf(Verdict.IGNORED_BY_USER),
            unmatched = aggregate.countOf(Verdict.NO_RULE),
            duplicates = 0,
            sharedBytes = sharedBytes,
            skippedDirectories = 0,
            recentSharedFiles = recentShared.sumOf { it.count },
            recentSharedBytes = recentShared.sumOf { it.bytes },
            inventory = StorageInventory(
                files = scannedFiles,
                directories = directoriesVisited,
                androidFiles = androidFileCount,
                hiddenFiles = hiddenFileCount,
                cacheHints = cacheBuckets.filter { it.reasonCode == ReasonCode.NO_SPECIFIC_RULE }.sumOf { it.count },
                cacheHintBytes = cacheBuckets.filter { it.reasonCode == ReasonCode.NO_SPECIFIC_RULE }.sumOf { it.bytes },
                partialRoots = inaccessible.take(4)
            ),
            aggregate = aggregate,
            totalFiles = aggregate.totalFiles,
            totalBytes = aggregate.totalBytes
        )
        currentTarget = ""
        emit(force = true, finished = true)

        CleanerUnifiedScanResult(
            items = items.sortedByDescending { it.sizeBytes },
            itemMetadata = metaMap,
            shizukuConnected = shizukuReady,
            inaccessibleAreas = inaccessible.toList(),
            dryRunHitsByRuleId = ruleHits,
            scannedFilesCount = scannedFiles,
            coverage = coverage,
            scannedAtMs = System.currentTimeMillis(),
            classificationAggregate = aggregate,
            ruleFingerprint = rules.fingerprint(),
            readOnlyIndex = vrIndex,
            packageCaches = caches
        )
    }

    private data class InstallerAnalysis(
        val appLabel: String,
        val packageName: String,
        val statusTag: String,
        val impact: String
    )

    private fun inspectInstallerFile(
        file: File,
        ext: String,
        installedNames: Set<String>?,
        appLabels: Map<String, String>,
        appVersions: Map<String, Long>,
        seenApkSignatures: MutableMap<String, String>
    ): InstallerAnalysis {
        if (ext != "apk") {
            val parsed = archivePackage(file)
            return InstallerAnalysis(
                appLabel = parsed?.first ?: file.nameWithoutExtension,
                packageName = parsed?.first ?: "archive.$ext",
                statusTag = parsed?.let { "${ext.uppercase()} · ${it.first} · ${it.second}" } ?: "${ext.uppercase()} · 未解析",
                impact = "删除后如需再次安装需重新获取多包归档"
            )
        }
        val pm = context.packageManager
        val archive = runCatching {
            @Suppress("DEPRECATION")
            pm.getPackageArchiveInfo(file.absolutePath, PackageManager.GET_SIGNING_CERTIFICATES)
        }.getOrNull() ?: return InstallerAnalysis(
            appLabel = file.nameWithoutExtension,
            packageName = "unknown.apk",
            statusTag = "无法识别的安装包",
            impact = "安装包可能已损坏或不完整，请复核后移除"
        )

        val pkg = archive.packageName
        val verCode = packageVersionCode(archive)
        val label = appLabels[pkg] ?: pkg
        val dupKey = "$pkg@$verCode"
        val isDup = seenApkSignatures.putIfAbsent(dupKey, file.absolutePath) != null
        val isBackupNamed = file.name.contains("backup", true) || file.name.contains("old", true)

        val installedSigners = if (installedNames?.contains(pkg) == true) runCatching {
            pm.getPackageInfo(pkg, PackageManager.GET_SIGNING_CERTIFICATES).signingInfo?.apkContentsSigners?.toSet()
        }.getOrNull() else null
        val tag = when {
            installedNames?.contains(pkg) == true && (installedSigners.isNullOrEmpty() ||
                archive.signingInfo?.apkContentsSigners?.toSet() != installedSigners) -> "签名不同或未知"
            isDup -> "同包同版本，待校验"
            installedNames == null -> "安装包 (v${archive.versionName ?: verCode})"
            pkg !in installedNames -> "未安装应用"
            else -> {
                val installedVer = appVersions[pkg] ?: 0L
                when {
                    verCode == installedVer -> "已安装相同版本"
                    verCode < installedVer -> if (isBackupNamed) "历史降级备份" else "已安装更新版本"
                    else -> "当前安装包版本更新"
                }
            }
        }
        val impact = when (tag) {
            "已安装相同版本", "重复安装包" -> "设备已安装同版本，删除安装包不影响已装应用"
            "历史降级备份", "已安装更新版本" -> "设备已安装更新版本，删除后无法离线降级回此版本"
            "当前安装包版本更新" -> "此安装包比已装版本更新，请确认是否用于升级"
            else -> "删除后如需安装需重新下载该安装包"
        }
        return InstallerAnalysis(label, pkg, tag, impact)
    }

    /** 加载可信已安装应用列表；失败或为空返回 null（触发 fail-closed 保护）。 */
    private fun loadTrustedInstalledPackages(flags: Int = 0): Map<String, Pair<String, Long>>? {
        return runCatching {
            val pm = context.packageManager
            val list = pm.getInstalledPackages(flags)
            if (list.none { it.packageName == context.packageName } || list.none { it.packageName == "android" }) return null
            list.associate { info ->
                val label = if (flags != 0) info.packageName else runCatching { info.applicationInfo?.loadLabel(pm)?.toString() }.getOrNull()
                    ?.takeIf { it.isNotBlank() } ?: info.packageName
                info.packageName to (label to packageVersionCode(info))
            }
        }.getOrNull()
    }

    private fun packageVersionCode(info: PackageInfo): Long =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) info.longVersionCode
        else @Suppress("DEPRECATION") info.versionCode.toLong()

    private fun formatRelativeAge(lastModifiedMs: Long, nowMs: Long): String {
        if (lastModifiedMs <= 0L) return "未知时间"
        val diffMin = ((nowMs - lastModifiedMs) / 60_000L).coerceAtLeast(0L)
        return when {
            diffMin < 60 -> "$diffMin 分钟前"
            diffMin < 24 * 60 -> "${diffMin / 60} 小时前"
            else -> "${diffMin / (24 * 60)} 天前"
        }
    }
}

internal fun cacheCategoryFor(pkg: String, orphan: Boolean, selfPackage: String): UnifiedJunkCategory = when {
    orphan -> UnifiedJunkCategory.UNINSTALL_RESIDUE
    pkg == selfPackage || pkg == "com.oculus.metacam" || pkg == "com.oculus.vrshell" -> UnifiedJunkCategory.QUEST_JUNK
    else -> UnifiedJunkCategory.APP_CACHE
}

internal fun cacheRuleIdFor(pkg: String, orphan: Boolean, selfPackage: String): String? = when {
    orphan -> "uninstall_orphan_dir"
    pkg == selfPackage -> "omniquest_self_cache"
    pkg == "com.oculus.browser" -> "quest_browser_cache"
    pkg == "com.oculus.metacam" || pkg == "com.oculus.vrshell" -> "quest_cast_temp"
    else -> null
}

/** 一条 `stat --printf '%d:%i:%h %s %Y %n'` 记录的可信解析结果。 */
internal data class ShizukuStatRecord(
    val rawIdentity: String,
    val sizeBytes: Long,
    val mtimeMs: Long,
    val nlink: Int,
    val relative: String,
    val mode: Int = 0
)

/** 解析单条记录；任何字段异常都返回 null（由调用方计入 UNREADABLE，不丢整批）。 */
internal fun parseShizukuStatRecord(record: String): ShizukuStatRecord? {
    val parts = record.split(' ', limit = 4)
    val idParts = parts.getOrNull(0)?.split(':')
    if (parts.size != 4 || idParts?.size != 3 || idParts.any { it.isEmpty() || it.any { ch -> !ch.isDigit() } }) {
        return null
    }
    val size = parts[1].toLongOrNull() ?: return null
    val seconds = parts[2].toLongOrNull() ?: return null
    val rel = parts[3]
    val nlink = idParts[2].toIntOrNull() ?: return null
    if (size < 0 || seconds !in 1..Long.MAX_VALUE / 1000L || nlink <= 0) return null
    if (!rel.startsWith("Android/data/") && !rel.startsWith("Android/media/") &&
        !rel.startsWith("Android/obb/") && !rel.startsWith(SIDELOAD_ROOT)) return null
    if (rel.removePrefix(SIDELOAD_ROOT).split('/').any { it.isEmpty() || it == "." || it == ".." }) return null
    return ShizukuStatRecord(parts[0], size, seconds * 1000L, nlink, rel)
}

/**
 * NUL 分隔的 Shizuku stat 字节流解析器：
 * - 文件名里的换行/空格不再破坏记录（只按 NUL 分帧）；
 * - 一条坏记录只把它自己计入 UNREADABLE，后续记录继续正常解析。
 */
internal fun parseShizukuStatStream(
    reader: java.io.Reader,
    onRecord: (ShizukuStatRecord) -> Unit,
    onUnparsed: (Int) -> Unit,
    onMarker: ((String) -> Unit)? = null
) {
    val buffer = CharArray(16 * 1024)
    val pending = StringBuilder()
    val batch = ArrayDeque<String>()
    fun emitFrame(frame: String) {
        if (batch.isNotEmpty()) {
            val row = batch.removeFirst()
            val mode = row.substringBefore(' ').toIntOrNull(16) ?: 0
            when (mode and 0xf000) {
                0x4000 -> onMarker?.invoke("D")
                0x8000 -> {
                    val parsed = parseShizukuStatRecord(row.substringAfter(' ') + " " + frame)
                    if (parsed != null) onRecord(parsed.copy(mode = mode)) else onUnparsed(frame.toByteArray().size)
                }
                else -> onUnparsed(frame.toByteArray().size)
            }
            return
        }
        if (frame.startsWith("B ")) {
            val count = frame.drop(2).substringBefore(' ').toInt()
            val rows = frame.drop(2).substringAfter(' ').lines()
            // Never assign metadata to the wrong path if a remote batch was truncated.
            require(count in 1..128 && rows.size == count)
            batch.addAll(rows)
            return
        }
        if (frame.isEmpty()) return
        if (onMarker != null && (frame == "D" || frame == "END")) {
            onMarker(frame)
            return
        }
        val parsed = parseShizukuStatRecord(frame)
        if (parsed != null) onRecord(parsed) else onUnparsed(frame.toByteArray(Charsets.UTF_8).size)
    }
    while (true) {
        val read = reader.read(buffer)
        if (read < 0) break
        for (i in 0 until read) {
            if (buffer[i] == 0.toChar()) {
                emitFrame(pending.toString())
                pending.setLength(0)
            } else {
                require(pending.length < 65536)
                pending.append(buffer[i])
            }
        }
    }
    if (batch.isNotEmpty()) onUnparsed(0)
    if (pending.isNotEmpty()) onUnparsed(pending.toString().toByteArray().size)
}
