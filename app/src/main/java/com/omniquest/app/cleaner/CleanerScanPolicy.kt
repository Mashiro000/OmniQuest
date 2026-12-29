package com.omniquest.app.cleaner

import com.omniquest.app.ui.cleaner.CleanerSettingsUi

/** Only changes affecting discovery or eligibility invalidate the file snapshot. */
internal fun CleanerSettingsUi.changesScan(other: CleanerSettingsUi) =
    logRetentionIndex != other.logRetentionIndex || cacheRetentionHours != other.cacheRetentionHours

internal fun CleanerUnifiedScanResult.initialSelection(
    previous: CleanerUnifiedScanResult?,
    selected: Set<String>
): Set<String> {
    val old = previous?.items?.filter { it.id in selected }?.associateBy { it.path }
    return items.filter { item ->
        val meta = itemMetadata[item.id] ?: return@filter false
        if (!item.safety.canClean || (meta.requiresShizuku && !shizukuConnected)) return@filter false
        if (previous == null) return@filter item.safety.defaultSelected && !item.isSystemTrimAction
        val original = old?.get(item.path) ?: return@filter false
        item.sizeBytes == original.sizeBytes && item.safety == original.safety &&
            item.matchedRuleId == original.matchedRuleId && item.category == original.category &&
            meta == previous.itemMetadata[original.id]
    }.mapTo(mutableSetOf()) { it.id }
}

internal fun CleanerUnifiedScanResult.withoutPaths(paths: Set<String>): CleanerUnifiedScanResult {
    if (paths.isEmpty()) return this
    val remaining = items.filterNot { it.path in paths }
    val ids = remaining.mapTo(hashSetOf()) { it.id }
    // Requery live package sizes after a cache mutation. The aggregate still describes
    // the original scan and must never be added to the system-reported cache totals.
    val touchesCache = paths.any { it == "system://pm-trim-caches" || "/Android/data/" in it }
    return copy(items = remaining, itemMetadata = itemMetadata.filterKeys { it in ids },
        packageCaches = packageCaches.takeUnless { touchesCache },
        readOnlyIndex = readOnlyIndex?.withoutPaths(paths))
}
