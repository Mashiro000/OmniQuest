package com.omniquest.app.cleaner

import com.omniquest.app.ui.cleaner.IgnoreEntryUi
import com.omniquest.app.ui.cleaner.SafetyLevel
import com.omniquest.app.ui.cleaner.UnifiedJunkCategory
import java.io.File

/**
 * 统一路径规范化与四级安全引擎。
 *
 * 强制安全优先级：
 * 内置强制保护 > 用户忽略名单 > 当前文件及活跃任务状态 > 本地可信规则 > 在线规则 > AI 分析建议
 * 任何在线规则与 AI 判断都不能越过内置强制保护和用户忽略名单。
 */
object CleanerSafetyEngine {

    private val MANDATORY_PROTECTED_TOP_DIRS = setOf(
        "dcim", "pictures", "movies", "music", "documents",
        "oculus", "recordings", "alarms", "ringtones", "notifications",
        "podcasts", "audiobooks", "books", "backup", "backups", "saves"
    )

    private val personalMedia = Regex(
        "/(Oculus|Recordings|Screenshots|ScreenRecordings|VideoShots|Screen Recordings)/.*[.](mp4|mkv|mov|webm|avi|jpg|jpeg|png|webp|heic|gif)$",
        setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
    )

    private val SAVE_OR_MOD_DIR_KEYWORDS = setOf(
        "save", "saves", "savedata", "savegame", "profile", "profiles",
        "backup", "backups", "customlevels", "customsongs", "mods", "moddata",
        "userdata", "world", "worlds", "config", "configs"
    )

    /** v2 强保护存档目录（只在 Android/data/<pkg>/files/… 或共享存储顶层应用目录内生效）。 */
    private val STRONG_SAVE_DIR_NAMES = setOf(
        "saves", "savegames", "savedata", "moddata", "mods",
        "customlevels", "customsongs", "backup", "backups"
    )

    /** v2 弱提示目录：只把推荐降级为仅分析，不再整树当红灯或跳过。 */
    private val WEAK_SAVE_DIR_NAMES = setOf(
        "config", "configs", "profile", "profiles", "world", "worlds", "userdata"
    )

    private val THUMBNAIL_DIR_REGEX = Regex("^(DCIM|Pictures|Movies)/\\.thumbnails/.+")

    private val protectedSuffixes = setOf(
        "part", "partial", "download", "crdownload", "bak", "old", "sav", "obb",
        "cfg", "ini", "db", "db-wal", "db-shm", "db-journal", "sqlite", "sqlite3",
        "sqlite-wal", "sqlite-shm", "sqlite-journal"
    )

    private val SYSTEM_CRITICAL_PREFIXES = setOf(
        "/system", "/vendor", "/product", "/apex", "/proc", "/sys", "/dev", "/data/system"
    )

    const val RECENT_WRITE_GUARD_MS = 10L * 60L * 1000L
    const val DEFAULT_TEMP_MIN_AGE_MS = 60L * 60L * 1000L
    const val LARGE_FILE_DEFAULT_BYTES = 100L * 1024L * 1024L

    /** 规范化路径，消除 `/storage/emulated/0` 与 `/sdcard` 重复、尾部斜杠及 `..` 越界。 */
    fun canonicalizePath(rawPath: String, sdcardRoot: String = "/sdcard"): String {
        val cleaned = rawPath.replace('\\', '/').trim()
        val rootNorm = sdcardRoot.replace('\\', '/').trimEnd('/')
        val unified = when {
            cleaned == "/storage/emulated/0" -> rootNorm
            cleaned.startsWith("/storage/emulated/0/") ->
                "$rootNorm/${cleaned.removePrefix("/storage/emulated/0/")}"
            cleaned == "/sdcard" -> rootNorm
            cleaned.startsWith("/sdcard/") ->
                "$rootNorm/${cleaned.removePrefix("/sdcard/")}"
            else -> cleaned
        }
        return runCatching {
            // 仅做词法规范，不强依赖真实磁盘存在，避免测试/Shizuku 路径解析失败
            val parts = unified.split('/')
            val stack = ArrayDeque<String>()
            for (p in parts) {
                when {
                    p.isEmpty() || p == "." -> Unit
                    p == ".." -> if (stack.isNotEmpty()) stack.removeLast()
                    else -> stack.addLast(p)
                }
            }
            "/" + stack.joinToString("/")
        }.getOrDefault(unified.trimEnd('/').ifEmpty { "/" })
    }

    /** 是否属于系统关键根目录或顶层个人媒体/存档目录。 */
    fun isMandatoryProtectedPath(
        path: String,
        sdcardRoot: String = "/sdcard"
    ): Boolean {
        val norm = canonicalizePath(path, sdcardRoot)
        val root = canonicalizePath(sdcardRoot, sdcardRoot)
        if (norm == "/" || norm == root) return true
        if (SYSTEM_CRITICAL_PREFIXES.any { norm == it || norm.startsWith("$it/") }) return true
        if (!norm.startsWith("$root/")) return true

        val rel = norm.removePrefix("$root/")
        val top = rel.substringBefore('/').lowercase()
        if (top in MANDATORY_PROTECTED_TOP_DIRS || personalMedia.containsMatchIn(norm)) return true

        // 保护 .nomedia 占位文件
        val fileName = norm.substringAfterLast('/').lowercase()
        if (fileName == ".nomedia" || fileName.substringAfterLast('.', "") in protectedSuffixes) return true

        return false
    }

    /**
     * 已安装应用的私有数据保护：
     * - Android/obb/<installedPkg> 一律红灯保护
     * - Android/data/<installedPkg> 下除明确 cache/code_cache 以外一律红灯保护
     */
    fun isProtectedInstalledAppPath(
        path: String,
        installedPackages: Set<String>?,
        sdcardRoot: String = "/sdcard"
    ): Boolean {
        val norm = canonicalizePath(path, sdcardRoot)
        val root = canonicalizePath(sdcardRoot, sdcardRoot)
        if (!norm.startsWith("$root/")) return false
        val rel = norm.removePrefix("$root/")

        if (rel.startsWith("Android/obb/", ignoreCase = true)) {
            // 如果应用列表不可信（null），保守全部保护
            if (installedPackages == null) return true
            val pkg = rel.substring(12).substringBefore('/')
            return pkg.isBlank() || pkg in installedPackages
        }
        if (rel.startsWith("Android/data/", ignoreCase = true)) {
            if (installedPackages == null) return true
            val after = rel.substring(13)
            val pkg = after.substringBefore('/')
            if (pkg.isBlank()) return true
            if (pkg !in installedPackages) return false
            val sub = after.substringAfter('/', "").lowercase()
            val safeCache = sub == "cache" || sub.startsWith("cache/") ||
                sub == "code_cache" || sub.startsWith("code_cache/")
            return !safeCache
        }
        return false
    }

    /**
     * v2：存档/Mod 强保护只在 `Android/data/<pkg>/files/…` 与共享存储顶层应用目录
     * （例如 `/sdcard/MyGame/saves/...`）内生效，不会再因为路径里出现 config 等词而整树保护。
     */
    fun isScopedSaveOrModPath(path: String, sdcardRoot: String = "/sdcard"): Boolean {
        val norm = canonicalizePath(path, sdcardRoot)
        val root = canonicalizePath(sdcardRoot, sdcardRoot)
        if (!norm.startsWith("$root/")) return false
        val segments = norm.removePrefix("$root/").split('/')
        if (segments.firstOrNull() == "Android") {
            if (segments.size < 5 || segments[1] != "data" || segments[3] != "files") return false
            return segments.drop(4).any { it.lowercase() in STRONG_SAVE_DIR_NAMES }
        }
        // 共享存储：仅顶层应用目录及其子目录中的强特征目录名生效。
        return segments.dropLast(1).any { it.lowercase() in STRONG_SAVE_DIR_NAMES }
    }

    fun hasWeakSaveHint(path: String, sdcardRoot: String = "/sdcard"): Boolean {
        val norm = canonicalizePath(path, sdcardRoot)
        val root = canonicalizePath(sdcardRoot, sdcardRoot)
        if (!norm.startsWith("$root/")) return false
        return norm.removePrefix("$root/").split('/').dropLast(1)
            .any { it.lowercase() in WEAK_SAVE_DIR_NAMES }
    }

    fun isThumbnailCachePath(path: String, sdcardRoot: String = "/sdcard"): Boolean {
        val norm = canonicalizePath(path, sdcardRoot)
        val root = canonicalizePath(sdcardRoot, sdcardRoot)
        return norm.startsWith("$root/") && THUMBNAIL_DIR_REGEX.matches(norm.removePrefix("$root/"))
    }

    // Immutable path limits for installed app data. A downloaded rule cannot expand these.
    internal fun allowsAppFile(relative: String, pkg: String, ruleId: String?, category: UnifiedJunkCategory): Boolean {
        val prefix = "Android/data/$pkg/"
        if (pkg.isBlank() || '/' in pkg || !relative.startsWith(prefix)) return false
        val sub = relative.removePrefix(prefix)
        if (sub.split('/').any { it.isBlank() || it == "." || it == ".." }) return false
        if (looksLikeSaveOrModPath(sub)) return false
        val signature = v3AppRules[ruleId]
        if (signature != null) return category.name == signature.category &&
            signature.matchesFile(relative, relative.substringAfterLast('/'), pkg, 0, 0, setOf(pkg), checkAge = false)
        if (sub.startsWith("cache/") || sub.startsWith("code_cache/")) return true
        val parts = sub.split('/').dropLast(1)
        return when (ruleId) {
            "app_expired_logs" -> category == UnifiedJunkCategory.LOG_JUNK && sub.startsWith("files/") &&
                sub.substringAfterLast('.', "").lowercase() in setOf("log", "trace", "dmp", "tombstone")
            "unreal_saved_logs" -> category == UnifiedJunkCategory.LOG_JUNK &&
                Regex("files/(UE4Game|UnrealGame)/[^/]+/[^/]+/Saved/(Logs|Crashes)/.+").matches(sub)
            "unity_analytics" -> category == UnifiedJunkCategory.LOG_JUNK &&
                Regex("files/Unity/[^/]+/Analytics/.+").matches(sub)
            "webview_cache" -> category == UnifiedJunkCategory.APP_CACHE &&
                parts.dropWhile { !it.equals("webview", true) }.drop(1).any { it in setOf("Cache","GPUCache","Code Cache") }
            "shader_cache" -> category == UnifiedJunkCategory.APP_CACHE &&
                parts.any { it in setOf("shadercache", "ShaderCache", "UnityShaderCache", "vulkan_pipeline_cache") }
            "qz_app_ad_and_media_cache" -> category == UnifiedJunkCategory.APP_CACHE &&
                sub.startsWith("files/") &&
                parts.drop(1).firstOrNull() in setOf(
                    "glide", "coil", "fresco", "image_cache", "http_cache", "exoplayer",
                    "UnityAdsCache", "adcache", "pangle", "applovin", "vungle"
                )
            "qz_app_chromium_cache" -> category == UnifiedJunkCategory.APP_CACHE &&
                sub.startsWith("files/") &&
                parts.dropWhile { !it.equals("app_webview", true) }.drop(1)
                    .any { it in setOf("Cache", "GPUCache", "Code Cache") }
            "qz_app_crash_diagnostics" -> category == UnifiedJunkCategory.LOG_JUNK &&
                sub.startsWith("files/") &&
                parts.none { it.equals("UE4Game", true) || it.equals("UnrealGame", true) } &&
                parts.any { it in setOf("Crashlytics", "Bugly", "Sentry") } &&
                sub.substringAfterLast('.', "").lowercase() in setOf("log", "dmp", "trace", "txt")
            else -> false
        }
    }

    /** 兼容旧调用：仍把强特征目录当作存档提示，但不再把 config/profile/world 当作坚决保护。 */
    fun looksLikeSaveOrModPath(path: String): Boolean {
        val segments = path.replace('\\', '/').lowercase().split('/')
        return segments.any { it in STRONG_SAVE_DIR_NAMES }
    }

    /** 判断是否属于系统核心包名（不可判定为卸载残留）。 */
    fun isProtectedSystemPackage(packageName: String): Boolean {
        val lower = packageName.lowercase()
        return lower.startsWith("com.oculus.") ||
            lower.startsWith("com.meta.") ||
            lower.startsWith("com.facebook.oculus") ||
            lower.startsWith("com.android.") ||
            lower == "android"
    }

    /** 是否在最近 10 分钟内被修改（防误删正在下载/传输/安装/使用的文件）。 */
    fun isRecentlyModified(lastModifiedMs: Long, nowMs: Long): Boolean =
        lastModifiedMs > 0L && (nowMs - lastModifiedMs) < RECENT_WRITE_GUARD_MS

    /** 判断文件或目录是否命中用户忽略名单。 */
    fun isIgnoredByUser(
        path: String,
        packageName: String,
        ruleId: String?,
        ignoreEntries: List<IgnoreEntryUi>,
        sdcardRoot: String = "/sdcard"
    ): Boolean {
        val normPath = canonicalizePath(path, sdcardRoot)
        return ignoreEntries.any { entry ->
            if (entry.isBuiltInMandatory && ruleId == "orphan_obb" && entry.targetPathOrId == "/sdcard/Android/obb") return@any false
            if (entry.isBuiltInMandatory && ruleId == "thumb_media_store" &&
                isThumbnailCachePath(normPath, sdcardRoot)) return@any false
            when (entry.scopeType) {
                "应用" -> packageName.isNotBlank() && packageName.equals(entry.targetPathOrId, ignoreCase = true)
                "规则" -> !ruleId.isNullOrBlank() && ruleId.equals(entry.targetPathOrId, ignoreCase = true)
                "目录" -> {
                    val target = canonicalizePath(entry.targetPathOrId, sdcardRoot)
                    normPath == target || normPath.startsWith("$target/")
                }
                "文件" -> canonicalizePath(entry.targetPathOrId, sdcardRoot) == normPath
                else -> false
            }
        }
    }

    /**
     * 综合四级安全判定（强制优先级不可被任何规则或 AI 突破）。
     */
    fun evaluateSafety(
        path: String,
        packageName: String,
        category: UnifiedJunkCategory,
        proposedLevel: SafetyLevel,
        lastModifiedMs: Long,
        nowMs: Long,
        installedPackages: Set<String>?,
        ignoreEntries: List<IgnoreEntryUi>,
        activeTaskPaths: Set<String> = emptySet(),
        matchedRuleId: String? = null,
        isSystemTrimAction: Boolean = false,
        sdcardRoot: String = "/sdcard"
    ): SafetyLevel {
        if (isSystemTrimAction) {
            return if (ignoreEntries.any { it.scopeType=="文件" && it.targetPathOrId==path }) SafetyLevel.PROTECTED_RED
            else SafetyLevel.REVIEW_YELLOW
        }

        val norm = canonicalizePath(path, sdcardRoot)
        val thumbnailException = category == UnifiedJunkCategory.THUMBNAIL_CACHE &&
            matchedRuleId == "thumb_media_store" && isThumbnailCachePath(norm, sdcardRoot) &&
            Regex("(?:[0-9]+[.](?:jpg|png)|[.]thumbdata[^/]*)", RegexOption.IGNORE_CASE).matches(norm.substringAfterLast('/')) &&
            norm.substringAfterLast('.', "").lowercase() !in protectedSuffixes
        // 1. 内置强制保护
        if (!thumbnailException && isMandatoryProtectedPath(norm, sdcardRoot)) return SafetyLevel.PROTECTED_RED
        val relative = norm.removePrefix("$sdcardRoot/")
        if (relative.startsWith("Android/obb/", true) || relative.startsWith("Android/media/", true))
            return SafetyLevel.PROTECTED_RED
        if (relative.startsWith("Android/data/", true)) {
            val orphan = category == UnifiedJunkCategory.UNINSTALL_RESIDUE
            val shaderResidue = orphan && matchedRuleId == "shader_cache" &&
                allowsAppFile(relative, packageName, matchedRuleId, UnifiedJunkCategory.APP_CACHE)
            if (installedPackages == null || (!shaderResidue && !allowsAppFile(relative, packageName, matchedRuleId, category)))
                return SafetyLevel.PROTECTED_RED
            if (orphan == (packageName in installedPackages)) return SafetyLevel.PROTECTED_RED
            if (orphan && ((!shaderResidue && !cachePath(norm, sdcardRoot)) || isProtectedSystemPackage(packageName)))
                return SafetyLevel.PROTECTED_RED
        }
        if (isScopedSaveOrModPath(norm, sdcardRoot)) {
            return SafetyLevel.PROTECTED_RED
        }

        // 2. 用户忽略名单
        if (isIgnoredByUser(norm, packageName, matchedRuleId, ignoreEntries.filterNot { it.isBuiltInMandatory && proposedLevel == SafetyLevel.ANALYZE_ORANGE && category == UnifiedJunkCategory.UNINSTALL_RESIDUE }, sdcardRoot)) {
            return SafetyLevel.PROTECTED_RED
        }

        // 3. 当前活跃任务及近期写入状态
        if (activeTaskPaths.any { norm == it || norm.startsWith("$it/") } || isRecentlyModified(lastModifiedMs, nowMs)) {
            return SafetyLevel.PROTECTED_RED
        }

        if (hasWeakSaveHint(norm, sdcardRoot)) return SafetyLevel.ANALYZE_ORANGE
        if (category == UnifiedJunkCategory.UNKNOWN_FILES) return SafetyLevel.ANALYZE_ORANGE
        if (category in setOf(UnifiedJunkCategory.TEMP_FILES, UnifiedJunkCategory.LOG_JUNK,
                UnifiedJunkCategory.TRANSFER_RESIDUE, UnifiedJunkCategory.EMPTY_ITEMS) &&
            proposedLevel == SafetyLevel.SAFE_GREEN) return SafetyLevel.REVIEW_YELLOW
        // 4. 卸载残留、历史安装包、未知文件最高只能是 REVIEW_YELLOW，绝不默认绿灯勾选
        if (category.needsManualConfirm && proposedLevel == SafetyLevel.SAFE_GREEN) {
            return SafetyLevel.REVIEW_YELLOW
        }

        return proposedLevel
    }

    /** 执行删除前的最终二次校验（阻止任何动态路径越界、软链逃逸或并发修改）。 */
    fun verifyBeforeDelete(
        path: String,
        packageName: String,
        category: UnifiedJunkCategory,
        expectedLastModifiedMs: Long,
        nowMs: Long,
        installedPackages: Set<String>?,
        ignoreEntries: List<IgnoreEntryUi>,
        activeTaskPaths: Set<String>,
        sdcardRoot: String = "/sdcard",
        checkLocalFile: Boolean = true,
        matchedRuleId: String? = null
    ): Result<Unit> {
        val norm = canonicalizePath(path, sdcardRoot)
        if (path != norm || path.any { it.isISOControl() } || expectedLastModifiedMs <= 0L)
            return Result.failure(SecurityException("缺少可信文件快照"))
        val level = evaluateSafety(
            path = norm,
            packageName = packageName,
            category = category,
            proposedLevel = category.defaultSafety,
            lastModifiedMs = expectedLastModifiedMs,
            nowMs = nowMs,
            installedPackages = installedPackages,
            ignoreEntries = ignoreEntries,
            activeTaskPaths = activeTaskPaths,
            matchedRuleId = matchedRuleId,
            sdcardRoot = sdcardRoot
        )
        if (!level.canClean) {
            return Result.failure(SecurityException("安全边界拦截（${level.shortLabel}）：禁止删除 $norm"))
        }
        if (checkLocalFile) {
            val file = File(norm)
            if (!file.exists() || file.canonicalFile != File(File(sdcardRoot).canonicalFile, file.relativeTo(File(sdcardRoot)).path)) {
                return Result.failure(IllegalStateException("目标文件已不存在：$norm"))
            }
            val currentMod = file.lastModified()
            if (isRecentlyModified(currentMod, nowMs)) {
                return Result.failure(SecurityException("文件正在被写入或最近修改过，已安全跳过：$norm"))
            }
            if (currentMod != expectedLastModifiedMs) {
                return Result.failure(IllegalStateException("文件在扫描后发生变化，已安全跳过：$norm"))
            }
        }
        return Result.success(Unit)
    }

    /** 内置强制保护清单（供忽略名单界面只读展示）。 */
    fun builtInMandatoryProtections(): List<IgnoreEntryUi> = listOf(
        IgnoreEntryUi("builtin_oculus", "目录", "Oculus 截图与录屏目录", "/sdcard/Oculus", true, "内置强制保护"),
        IgnoreEntryUi("builtin_dcim", "目录", "相册与照片目录 (DCIM / Pictures)", "/sdcard/DCIM", true, "内置强制保护"),
        IgnoreEntryUi("builtin_movies", "目录", "个人影音与文档目录", "/sdcard/Movies", true, "内置强制保护"),
        IgnoreEntryUi("builtin_obb", "目录", "已安装游戏 OBB 与存档数据", "/sdcard/Android/obb", true, "内置强制保护")
    )
}
