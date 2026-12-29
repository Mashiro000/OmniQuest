package com.omniquest.app.cleaner

import com.omniquest.app.ui.cleaner.UnifiedJunkCategory

internal const val SIDELOAD_ROOT = "/data/local/tmp/"
internal val enhancedRules = setOf("orphan_obb", "orphan_mod", "orphan_shared", "sideload_tmp")
private val safeTemporaryName = Regex("[A-Za-z0-9_-][A-Za-z0-9._ -]*[.](apk|apks|xapk|tmp|log)", RegexOption.IGNORE_CASE)

internal fun sideloadAllowed(path: String, mode: Int, age: Long): Boolean {
    if (!path.startsWith(SIDELOAD_ROOT) || mode and 0xf000 != 0x8000 || mode and 0x49 != 0 ||
        age < 86_400_000L) return false
    val name = path.removePrefix(SIDELOAD_ROOT)
    return safeTemporaryName.matches(name) && listOf("shizuku","rish","omniquest","adb","busybox")
        .none { name.contains(it, true) }
}

internal fun verifiedInventory(installed: Set<String>?, retained: Set<String>?): Set<String>? =
    retained?.takeIf { installed != null && installed.isNotEmpty() && it.containsAll(installed) }

internal fun orphanRule(relative: String, owner: String, inventory: Set<String>?): String? {
    if (inventory.isNullOrEmpty() || inventory.any { it.equals(owner, true) } ||
        CleanerSafetyEngine.isProtectedSystemPackage(owner) || CorpseAttributionDb.owner(relative) != owner ||
        relative.any { it.isISOControl() }) return null
    val sub = when {
        relative.startsWith("Android/obb/$owner/") -> relative.removePrefix("Android/obb/$owner/")
        relative.startsWith("ModData/$owner/") -> relative.removePrefix("ModData/$owner/")
        relative.startsWith("$owner/") -> relative.removePrefix("$owner/")
        else -> return null
    }
    if (CleanerSafetyEngine.looksLikeSaveOrModPath(sub) ||
        CleanerSafetyEngine.hasWeakSaveHint("/sdcard/$sub")) return null
    val ext = sub.substringAfterLast('.', "").lowercase()
    return when {
        relative.startsWith("Android/obb/") -> if (ext == "obb") "orphan_obb" else null
        sub.substringBefore('/') !in setOf("cache","logs","temp","tmp") || '/' !in sub -> null
        ext !in setOf("tmp","log","cache","trace","dmp") -> null
        relative.startsWith("ModData/") -> "orphan_mod"
        else -> "orphan_shared"
    }
}

internal fun enhancedCandidate(
    fact: FileFact, root: String, inventory: Set<String>?, now: Long, mode: Int
): Classification? {
    val age = now - fact.mtimeMs
    if (fact.isDir || fact.isSymlink || fact.nlink != 1 || fact.mtimeMs <= 0 || age < 86_400_000L) return null
    if (sideloadAllowed(fact.path, mode, age))
        return Classification(fact, "storage.shared", OwnerConfidence.NONE, FileKind.SYSTEM_JUNK,
            UnifiedJunkCategory.SYSTEM_JUNK, "sideload_tmp", Verdict.REVIEW, ReasonCode.SYSTEM_JUNK, AgeBucket.of(age))
    if (!fact.path.startsWith("$root/")) return null
    val relative = fact.path.removePrefix("$root/")
    val pkg = CorpseAttributionDb.owner(relative) ?: return null
    val rule = orphanRule(relative, pkg, inventory) ?: return null
    return Classification(fact, pkg, OwnerConfidence.HIGH, FileKind.RESIDUE,
        UnifiedJunkCategory.UNINSTALL_RESIDUE, rule, Verdict.REVIEW, ReasonCode.UNINSTALLED_OWNER, AgeBucket.of(age))
}

internal fun shaderVerdict(lastUsed: Long?, now: Long, orphan: Boolean): Verdict =
    if (orphan || (lastUsed != null && lastUsed > 0 && now - lastUsed > 30L * 86_400_000L))
        Verdict.REVIEW else Verdict.ANALYZE_ONLY
