package com.omniquest.app.cleaner

import com.omniquest.app.shizuku.ShizukuController
import com.omniquest.app.ui.cleaner.CleanerUiItem
import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.attribute.BasicFileAttributes

internal fun localIdentity(file: File): String? = runCatching {
    if (file.canonicalFile != file) return null
    val attributes = Files.readAttributes(file.toPath(), BasicFileAttributes::class.java, LinkOption.NOFOLLOW_LINKS)
    if (!attributes.isDirectory && !attributes.isRegularFile) return null
    attributes.fileKey()?.toString()
}.getOrNull()

internal fun cachePath(path: String, root: String): Boolean {
    if (!path.startsWith("$root/Android/data/") || path.any { it.isISOControl() }) return false
    val segments = path.removePrefix("$root/Android/data/").split('/')
    return segments.size >= 3 && segments.first().matches(Regex("[a-zA-Z0-9_]+(\\.[a-zA-Z0-9_]+)+")) &&
        segments[1] in setOf("cache","code_cache") && segments.none { it.isBlank() || it.startsWith('.') } &&
        CleanerSafetyEngine.canonicalizePath(path, root) == path
}

internal suspend fun trustedPackages(shell: ShizukuController): Set<String>? {
    return shell.runShell("pm list packages -u -U --user all").getOrNull()?.let(::parsePackageList)
}

/** 仅把 `*` 与 `**` 当通配符；所有其它字符都转义，不可能注入正则。 */
internal fun globToRegex(glob: String): Regex {
    val sb = StringBuilder("^")
    var i = 0
    while (i < glob.length) {
        val c = glob[i]
        when {
            c == '*' && i + 1 < glob.length && glob[i + 1] == '*' -> {
                if (i + 2 < glob.length && glob[i + 2] == '/') {
                    sb.append("(?:.*/)?")
                    i += 3
                } else {
                    sb.append(".*")
                    i += 2
                }
            }
            c == '*' -> { sb.append("[^/]*"); i++ }
            c == '?' -> { sb.append("[^/]"); i++ }
            else -> { sb.append(Regex.escape(c.toString())); i++ }
        }
    }
    sb.append('$')
    // 文件名允许含换行：`**` 展开后的 `.` 必须跨行匹配，否则特殊文件名会绕过规则。
    return Regex(sb.toString(), RegexOption.DOT_MATCHES_ALL)
}

/** pathGlob 支持用 `|` 分隔多个备选路径（例如 cache 与 code_cache 两条）。 */
private val compiledGlobs = LinkedHashMap<String, List<Regex>>(64, 0.75f, true)

internal fun globAlternativesMatch(glob: String, relative: String): Boolean {
    val patterns = synchronized(compiledGlobs) {
        compiledGlobs.getOrPut(glob) {
            if (compiledGlobs.size >= 256) compiledGlobs.remove(compiledGlobs.keys.first())
            glob.split('|').filter { it.isNotBlank() }.map(::globToRegex)
        }
    }
    return patterns.any { it.matches(relative) }
}

internal fun CleanerRuleDefinition.rootMatches(relative: String): Boolean {
    return when (root) {
        "APP_DATA_CACHE" -> relative.startsWith("Android/data/") && relative.split('/').getOrNull(3) in setOf("cache","code_cache")
        "APP_DATA" -> relative.startsWith("Android/data/")
        "ANDROID_DATA_OBB" -> relative.startsWith("Android/data/") || relative.startsWith("Android/obb/")
        "SHARED_DOWNLOAD" -> relative.startsWith("Download/")
        "SHARED_STORAGE", "SHARED" -> !relative.startsWith("Android/")
        "OMNILINK_IMPORTED_APPS" -> relative.startsWith("Download/OmniLink/ImportedApps/")
        else -> false
    }
}

/** v2 规则匹配：不要求调用方预先猜测 category；条件更具体的规则在排序时优先。 */
internal fun CleanerRuleDefinition.matchesFile(
    relative: String,
    name: String,
    packageName: String?,
    sizeBytes: Long,
    ageMs: Long,
    packages: Set<String>?,
    transferCompleted: Boolean = false,
    idle: Boolean = false,
    checkAge: Boolean = true
): Boolean {
    if (!enabled) return false
    if (!rootMatches(relative) || excludes.any { relative.contains(it, true) }) return false
    if (!requires.all {
        when (it) {
            "TRANSFER_COMPLETED" -> transferCompleted
            "NO_ACTIVE_REFERENCE" -> idle
            "TRUSTED_PACKAGE_LIST" -> packages != null
            "NOT_INSTALLED" -> packages != null && packageName != null && packageName !in packages
            "INSTALLED" -> packages != null && packageName != null && packageName in packages
            else -> false // No positive local evidence for this requirement.
        }
    }) return false
    return with(match) {
        if (pathGlob.isNotBlank() && !globAlternativesMatch(pathGlob, relative)) return false
        if (excludeGlobs.any { globAlternativesMatch(it, relative) }) return false
        if (maxSizeBytes > 0L && sizeBytes > maxSizeBytes) return false
        when (ownership.uppercase()) {
            "INSTALLED" -> if (packages == null || packageName == null || packageName !in packages) return false
            "UNINSTALLED" -> if (packages == null || packageName == null || packageName in packages) return false
            "ANY" -> Unit
            else -> return false
        }
        val ancestorDirs = if (underDirNames.isEmpty()) emptyList() else relative.split('/').dropLast(1)
        (underDirNames.isEmpty() || underDirNames.any { it in ancestorDirs }) &&
            (!checkAge || ageMs >= minAgeHours * 3600000L) && sizeBytes >= minSizeBytes &&
            (packageNames.isEmpty() || packageName in packageNames) &&
            (extensions.isEmpty() || extensions.any {
                if (it.isEmpty()) name.lastIndexOf('.') <= 0 else name.endsWith(".$it", true)
            }) &&
            (pathContains.isEmpty() || pathContains.any { relative.contains(it,true) }) &&
            (namePatterns.isEmpty() || namePatterns.any { pattern ->
                val parts = pattern.split('*')
                parts.size <= 2 && if (parts.size == 1) name == pattern
                else name.startsWith(parts.first()) && name.endsWith(parts.last())
            })
    }
}

/** 兼容 v1 调用方与测试：仍要求 category 与规则 category 相等。 */
internal fun CleanerRuleDefinition.matches(
    item: CleanerUiItem, relative: String, ageMs: Long, packages: Set<String>?, transferCompleted: Boolean = false, idle: Boolean = false
): Boolean {
    if (category != item.category.name) return false
    return matchesFile(relative, item.name, item.packageName, item.sizeBytes, ageMs, packages, transferCompleted, idle)
}

/** 规则具体程度：越具体（越明确）的条目优先命中。 */
internal fun CleanerRuleDefinition.specificity(): Int {
    var score = 0
    if (match.packageNames.isNotEmpty()) score += 8
    if (match.pathGlob.isNotBlank()) score += 4
    if (match.extensions.isNotEmpty()) score += 3
    if (match.underDirNames.isNotEmpty()) score += 3
    if (match.namePatterns.isNotEmpty()) score += 3
    if (match.pathContains.isNotEmpty()) score += 2
    if (match.excludeGlobs.isNotEmpty()) score += 1
    if (match.maxSizeBytes > 0) score += 1
    if (match.ownership == "INSTALLED" || match.ownership == "UNINSTALLED") score += 2
    if (requires.isNotEmpty()) score += 2
    // 更长的字面路径更具体：例如 unreal_saved_logs 的
    // …/UE4Game/*/*/Saved/Logs/** 应当优先于宽泛的 app_expired_logs（…/files/**）。
    score += match.pathGlob.count { it != '*' && it != '|' && it != '/' } / 8
    return score
}
