package com.omniquest.app.cleaner

import com.omniquest.app.ui.cleaner.IgnoreEntryUi
import com.omniquest.app.ui.cleaner.UnifiedJunkCategory

internal fun kindForCategory(category: UnifiedJunkCategory): FileKind = when (category) {
    UnifiedJunkCategory.APP_CACHE -> FileKind.APP_CACHE
    UnifiedJunkCategory.SYSTEM_JUNK -> FileKind.SYSTEM_JUNK
    UnifiedJunkCategory.TEMP_FILES -> FileKind.TEMP
    UnifiedJunkCategory.LOG_JUNK -> FileKind.LOG
    UnifiedJunkCategory.TRANSFER_RESIDUE -> FileKind.INSTALLER
    UnifiedJunkCategory.QUEST_JUNK -> FileKind.APP_CACHE
    UnifiedJunkCategory.EMPTY_ITEMS -> FileKind.EMPTY
    UnifiedJunkCategory.UNINSTALL_RESIDUE -> FileKind.RESIDUE
    UnifiedJunkCategory.INSTALLER_JUNK -> FileKind.INSTALLER
    UnifiedJunkCategory.THUMBNAIL_CACHE -> FileKind.THUMBNAIL
    UnifiedJunkCategory.UNKNOWN_FILES -> FileKind.UNKNOWN
}

internal fun categoryForKind(kind: FileKind): UnifiedJunkCategory = when (kind) {
    FileKind.APP_CACHE -> UnifiedJunkCategory.APP_CACHE
    FileKind.THUMBNAIL -> UnifiedJunkCategory.THUMBNAIL_CACHE
    FileKind.LOG -> UnifiedJunkCategory.LOG_JUNK
    FileKind.TEMP -> UnifiedJunkCategory.TEMP_FILES
    FileKind.INSTALLER -> UnifiedJunkCategory.INSTALLER_JUNK
    FileKind.RESIDUE -> UnifiedJunkCategory.UNINSTALL_RESIDUE
    FileKind.USER_MEDIA -> UnifiedJunkCategory.UNKNOWN_FILES
    FileKind.APP_DATA -> UnifiedJunkCategory.UNKNOWN_FILES
    FileKind.SYSTEM_JUNK -> UnifiedJunkCategory.SYSTEM_JUNK
    FileKind.EMPTY -> UnifiedJunkCategory.EMPTY_ITEMS
    FileKind.UNKNOWN -> UnifiedJunkCategory.UNKNOWN_FILES
}

private val thumbnailPath = Regex("^(DCIM|Pictures|Movies)/\\.thumbnails/.+")
private val packageRoot = Regex("[a-zA-Z][A-Za-z0-9_]*(\\.[A-Za-z0-9_]+){2,}")
internal fun isThumbnailRelative(relative: String): Boolean =
    thumbnailPath.matches(relative)

/**
 * 统一判定器。每个被访问到的文件都必须返回一个 Classification；
 * 判定顺序：事实 → 归属 → 规则 → 硬保护/写入保护 → 聚合。
 */
internal class CleanerScanClassifier(
    private val nowMs: Long,
    private val sdcardPath: String,
    private val rules: List<CleanerRuleDefinition>,
    private val installedPackages: Set<String>?,
    private val allKnownPackages: Set<String>?,
    private val activePaths: Set<String>,
    private val ignoreEntries: List<IgnoreEntryUi>,
    private val completedTransfers: Set<String>,
    private val retentionHours: Int,
    private val logMinAgeMs: Long,
    private val selfPackage: String,
    private val runningPackages: Set<String> = emptySet(),
    private val lastUses: Map<String, Long> = emptyMap()
) {
    // A single-pattern glob must contain every literal path component. Skip
    // expensive regular expressions for unrelated engine and framework paths.
    private val ruleHints = rules.filter { it.enabled }.map { rule ->
        val glob = rule.match.pathGlob
        val segment = if ('|' in glob) null else glob.split('/').dropLast(1)
            .lastOrNull { it.isNotEmpty() && '*' !in it && '?' !in it }
        rule to segment
    }
    private val logExtensions = setOf("log", "dmp", "tombstone", "trace")
    private val tempExtensions = setOf("tmp", "temp")
    private val apkExtensions = setOf("apk", "apks", "apkm", "xapk")
    private val incompleteSuffixes = setOf("part", "partial", "download", "crdownload", "bak", "old")
    private val dbSuffixes = setOf("db", "db-wal", "db-shm", "db-journal", "sqlite", "sqlite3", "sqlite-wal", "sqlite-shm", "sqlite-journal")
    private val cacheDirNames = setOf("cache", "caches", "code_cache", ".cache", "image_cache", "webviewcache", "shadercache", "thumbnails")
    private val logDirNames = setOf("logs", "log", "crash", "crashes", "tombstones")
    private val systemJunkNames = setOf(".DS_Store", "Thumbs.db", "desktop.ini")

    fun classify(fact: FileFact, relative: String): Classification {
        val name = fact.path.substringAfterLast('/')
        // 隐藏文件名（.thumbdata* / .nomedia 等）没有“扩展名”，避免把点后的名字误当扩展。
        val ext = if (name.lastIndexOf('.') > 0) name.substringAfterLast('.').lowercase() else ""
        val segments = relative.split('/')
        val isAndroid = segments.firstOrNull() == "Android"
        val isData = relative.startsWith("Android/data/")
        val isMedia = relative.startsWith("Android/media/")
        val isObb = relative.startsWith("Android/obb/")
        val pkgFromPath = if (isData || isMedia || isObb) segments.getOrNull(2)?.takeIf { it.isNotBlank() } else null
        val sharedGuess = if (isAndroid) null else sharedOwnerGuess(segments)
        val owner = pkgFromPath ?: sharedGuess
        val ownerConfidence = when {
            pkgFromPath != null -> OwnerConfidence.HIGH
            sharedGuess != null -> OwnerConfidence.MEDIUM
            else -> OwnerConfidence.NONE
        }
        val ageMs = (nowMs - fact.mtimeMs).coerceAtLeast(0L)
        val ageBucket = AgeBucket.of(ageMs)
        val protectionPackages = allKnownPackages ?: installedPackages
        val orphan = pkgFromPath != null && installedPackages != null &&
            pkgFromPath !in installedPackages && protectionPackages?.contains(pkgFromPath) != true

        fun c(
            verdict: Verdict,
            reason: ReasonCode,
            kind: FileKind,
            category: UnifiedJunkCategory = categoryForKind(kind),
            ruleId: String? = null
        ) = Classification(fact, owner, ownerConfidence, kind, category, ruleId, verdict, reason, ageBucket)

        if (fact.mtimeMs <= 0L) return c(Verdict.UNREADABLE, ReasonCode.UNREADABLE, FileKind.UNKNOWN)
        if (fact.isSymlink) return c(Verdict.PROTECTED, ReasonCode.SYMLINK, FileKind.UNKNOWN)
        if (!fact.path.startsWith("$sdcardPath/") || fact.path == sdcardPath) {
            return c(Verdict.PROTECTED, ReasonCode.MANDATORY_PROTECTED, FileKind.UNKNOWN)
        }

        // 后缀优先给出更具体的原因；这些后缀都属于硬保护。
        if (ext in incompleteSuffixes) {
            return c(Verdict.PROTECTED, ReasonCode.POSSIBLE_BACKUP_OR_INCOMPLETE_DOWNLOAD, inferKind(relative, name, ext))
        }
        if (ext in dbSuffixes) {
            return c(Verdict.PROTECTED, ReasonCode.DB_FILE, inferKind(relative, name, ext))
        }

        val idle = activePaths.none { fact.path == it || fact.path.startsWith("$it/") }
        val transferCompleted = fact.path in completedTransfers
        val candidates = ruleHints.mapNotNull { (rule, segment) ->
            if (segment != null && segment !in segments) return@mapNotNull null
            if (rule.matchesFile(
                relative, name, owner, fact.size, ageMs, installedPackages,
                transferCompleted, idle, checkAge = false
            )) rule else null
        }
        val best = candidates.maxWithOrNull(
            compareBy<CleanerRuleDefinition> { it.specificity() }
                .thenBy { -riskRank(it.risk) }
                .thenBy { it.id }
        )
        val thumbBaseName = name.substringBeforeLast('.')
        val thumbNameOk = name.startsWith(".thumbdata") || (thumbBaseName.isNotEmpty() && thumbBaseName.all { it.isDigit() })
        val thumbException = best?.id == "thumb_media_store" && isThumbnailRelative(relative) && thumbNameOk

        if (!thumbException && CleanerSafetyEngine.isMandatoryProtectedPath(fact.path, sdcardPath)) {
            return c(Verdict.PROTECTED, ReasonCode.MANDATORY_PROTECTED, inferKind(relative, name, ext))
        }
        if (CleanerSafetyEngine.isScopedSaveOrModPath(fact.path, sdcardPath)) {
            return c(Verdict.PROTECTED, ReasonCode.SAVE_OR_MOD, inferKind(relative, name, ext))
        }
        // 已安装应用的数据默认受保护；但 v2 的专项规则（日志 / WebView / 着色器 →
        // app_expired_logs、unreal_saved_logs、unity_analytics、webview_cache、shader_cache）
        // 正是为了识别这些文件。只有「命中一条规则」的文件才能进入后续判定，其余仍然
        // 一律 PROTECTED。上面的强制保护（媒体目录、存档、数据库、未完成下载）永远更优先。
        val installedAppDataProtected =
            CleanerSafetyEngine.isProtectedInstalledAppPath(fact.path, protectionPackages, sdcardPath) ||
                (isMedia && protectionPackages?.contains(pkgFromPath ?: "") == true)
        if (installedAppDataProtected && best == null) {
            return c(Verdict.PROTECTED, ReasonCode.MANDATORY_PROTECTED, FileKind.APP_DATA)
        }
        if (CleanerSafetyEngine.isIgnoredByUser(fact.path, owner ?: "", best?.id, ignoreEntries, sdcardPath)) {
            return c(Verdict.IGNORED_BY_USER, ReasonCode.USER_IGNORED, inferKind(relative, name, ext), ruleId = best?.id)
        }
        if (activePaths.any { fact.path == it || fact.path.startsWith("$it/") }) {
            return c(Verdict.PROTECTED, ReasonCode.ACTIVE_TASK, inferKind(relative, name, ext), ruleId = best?.id)
        }
        if (CleanerSafetyEngine.isRecentlyModified(fact.mtimeMs, nowMs)) {
            return c(Verdict.PROTECTED, ReasonCode.RECENT_WRITE_GUARD, inferKind(relative, name, ext), ruleId = best?.id)
        }

        if (isData && segments.dropLast(1).any { it.lowercase() in setOf("shadercache", "unityshadercache", "vulkan_pipeline_cache") } &&
            best != null && best.category == "APP_CACHE" && installedPackages != null &&
            CleanerSafetyEngine.allowsAppFile(relative, pkgFromPath.orEmpty(), best.id, UnifiedJunkCategory.APP_CACHE)) {
            return c(shaderVerdict(lastUses[owner], nowMs, orphan), ReasonCode.SHADER_CACHE,
                FileKind.APP_CACHE, if (orphan) UnifiedJunkCategory.UNINSTALL_RESIDUE else UnifiedJunkCategory.APP_CACHE, best.id)
        }
        // 已卸载应用的 Android/data、media、obb 残留（归属来自可信清单对比）。
        if (orphan) {
            return when {
                isObb -> c(Verdict.ANALYZE_ONLY, ReasonCode.OBB_PROTECTED, FileKind.APP_DATA, UnifiedJunkCategory.UNINSTALL_RESIDUE)
                isMedia -> c(Verdict.ANALYZE_ONLY, ReasonCode.RESIDUE_OTHER, FileKind.APP_DATA, UnifiedJunkCategory.UNINSTALL_RESIDUE)
                isData && (segments.getOrNull(3) == "cache" || segments.getOrNull(3) == "code_cache") ->
                    c(Verdict.REVIEW, ReasonCode.RESIDUE_CACHE, FileKind.RESIDUE, UnifiedJunkCategory.UNINSTALL_RESIDUE, "uninstall_orphan_dir")
                else -> c(Verdict.ANALYZE_ONLY, ReasonCode.RESIDUE_OTHER, FileKind.APP_DATA, UnifiedJunkCategory.UNINSTALL_RESIDUE)
            }
        }

        if (best != null) {
            val category = runCatching { UnifiedJunkCategory.valueOf(best.category.uppercase()) }
                .getOrElse { UnifiedJunkCategory.UNKNOWN_FILES }
            if (installedAppDataProtected && !CleanerSafetyEngine.allowsAppFile(relative, pkgFromPath.orEmpty(), best.id, category)) {
                return c(Verdict.PROTECTED, ReasonCode.MANDATORY_PROTECTED, FileKind.APP_DATA)
            }
            val kind = kindForCategory(category)
            val risk = best.risk.uppercase()
            var verdict: Verdict
            var reason: ReasonCode
            when (risk) {
                "SAFE", "LOW", "GREEN" -> {
                    verdict = if (best.defaultSelected) Verdict.RECOMMEND else Verdict.REVIEW
                    reason = reasonForRule(best.id)
                }
                "REVIEW", "MEDIUM", "YELLOW" -> { verdict = Verdict.REVIEW; reason = reasonForRule(best.id) }
                else -> { verdict = Verdict.ANALYZE_ONLY; reason = reasonForRule(best.id) }
            }
            // 日志保留期（3/7/14 天）与规则自带的 minAgeHours 取更严格者；缓存保留时间
            // 是用户「额外要求的最低年龄」，只作用于 APP_CACHE（默认 0 = 跟随系统建议）。
            val minimumAgeMs = maxOf(
                best.match.minAgeHours * 3_600_000L,
                if (kind == FileKind.LOG) logMinAgeMs else 0L
            )
            if (ageMs < minimumAgeMs) {
                verdict = Verdict.REVIEW
                reason = ReasonCode.WITHIN_RETENTION
            } else if (verdict == Verdict.RECOMMEND && !best.verified) {
                verdict = Verdict.REVIEW
            } else if (verdict == Verdict.RECOMMEND) {
                when {
                    kind == FileKind.APP_CACHE && retentionHours > 0 && ageMs < retentionHours * 3_600_000L -> {
                        verdict = Verdict.REVIEW; reason = ReasonCode.WITHIN_RETENTION
                    }
                    kind == FileKind.APP_CACHE && owner != null && owner in runningPackages -> {
                        verdict = Verdict.REVIEW; reason = ReasonCode.APP_RUNNING
                    }
                    fact.size > 500L * 1024L * 1024L -> {
                        verdict = Verdict.REVIEW; reason = ReasonCode.LARGE_FILE
                    }
                    fact.nlink > 1 -> {
                        verdict = Verdict.REVIEW; reason = ReasonCode.HARDLINK
                    }
                }
            }
            if (verdict != Verdict.ANALYZE_ONLY && CleanerSafetyEngine.hasWeakSaveHint(fact.path, sdcardPath)) {
                verdict = Verdict.ANALYZE_ONLY
            }
            return c(verdict, reason, kind, category, best.id)
        }

        val kind = inferKind(relative, name, ext)
        return when {
            isObb -> c(Verdict.ANALYZE_ONLY, ReasonCode.OBB_PROTECTED, FileKind.APP_DATA)
            kind == FileKind.APP_CACHE -> c(Verdict.ANALYZE_ONLY, ReasonCode.NO_SPECIFIC_RULE, FileKind.APP_CACHE)
            kind in setOf(FileKind.THUMBNAIL, FileKind.LOG, FileKind.TEMP, FileKind.INSTALLER, FileKind.SYSTEM_JUNK) ->
                c(Verdict.ANALYZE_ONLY, ReasonCode.NO_SPECIFIC_RULE, kind)
            kind == FileKind.USER_MEDIA -> c(Verdict.PROTECTED, ReasonCode.MANDATORY_PROTECTED, kind)
            kind == FileKind.APP_DATA -> c(Verdict.ANALYZE_ONLY, ReasonCode.UNKNOWN_OWNER, kind)
            else -> c(Verdict.NO_RULE, ReasonCode.NO_SPECIFIC_RULE, kind)
        }
    }

    private fun riskRank(risk: String): Int = when (risk.uppercase()) {
        "SAFE", "LOW", "GREEN" -> 3
        "REVIEW", "MEDIUM", "YELLOW" -> 2
        "ANALYZE", "ORANGE" -> 1
        else -> 0
    }

    private fun reasonForRule(id: String): ReasonCode = when (id) {
        "thumb_media_store" -> ReasonCode.THUMBNAIL
        "shader_cache" -> ReasonCode.SHADER_CACHE
        "installer_archive_scan" -> ReasonCode.INSTALLER
        "sys_os_junk", "sys_lost_dir", "sys_trash_dirs", "media_trashed" -> ReasonCode.SYSTEM_JUNK
        "uninstall_orphan_dir" -> ReasonCode.RESIDUE_CACHE
        else -> ReasonCode.RECOMMENDED
    }

    private fun sharedOwnerGuess(segments: List<String>): String? {
        val first = segments.firstOrNull().orEmpty()
        if (first.equals("Android", true)) return null
        return first.takeIf { it.matches(packageRoot) }
    }

    private fun inferKind(relative: String, name: String, ext: String): FileKind {
        if (isThumbnailRelative(relative)) return FileKind.THUMBNAIL
        if (relative.startsWith("Android/data/")) {
            val rest = relative.removePrefix("Android/data/").split('/')
            if (rest.size >= 2 && rest[1] in setOf("cache", "code_cache")) return FileKind.APP_CACHE
            return FileKind.APP_DATA
        }
        if (relative.startsWith("Android/")) return FileKind.APP_DATA
        val dirs = relative.split('/').dropLast(1).map { it.lowercase() }
        if (ext in logExtensions || dirs.any { it in logDirNames }) return FileKind.LOG
        if (ext in tempExtensions) return FileKind.TEMP
        if (ext in apkExtensions) return FileKind.INSTALLER
        if (name in systemJunkNames || name.startsWith("._") || relative.startsWith("LOST.DIR/") ||
            dirs.any { it.startsWith(".trash") } || name.startsWith(".trashed-")) return FileKind.SYSTEM_JUNK
        if (dirs.any { it in cacheDirNames || it.contains("cache") }) return FileKind.APP_CACHE
        if (dirs.firstOrNull() in setOf("dcim", "pictures", "movies", "music", "documents")) return FileKind.USER_MEDIA
        return FileKind.UNKNOWN
    }
}
