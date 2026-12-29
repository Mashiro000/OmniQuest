package com.omniquest.app.cleaner

import android.app.AppOpsManager
import android.app.usage.StorageStatsManager
import android.content.Context
import android.content.pm.ApplicationInfo
import android.os.Process
import android.os.storage.StorageManager
import com.omniquest.app.omniguard.OmniGuardSafetyGuard
import com.omniquest.app.shizuku.ShizukuController
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.*

internal fun diskCacheSnapshot(dump: String): Map<String, Long> {
    fun read(label: String): JsonArray? {
        val line = dump.lineSequence().map { it.trim() }.firstOrNull { it.startsWith("$label:") } ?: return null
        return runCatching { Json.parseToJsonElement(line.substringAfter(':')).jsonArray }.getOrNull()
    }
    val packages = read("Package Names") ?: return emptyMap()
    val sizes = read("Cache Sizes") ?: return emptyMap()
    if (packages.size != sizes.size) return emptyMap()
    val entries = mutableMapOf<String, Long>()
    val duplicates = mutableSetOf<String>()
    for (i in packages.indices) {
        val name = (packages[i] as? JsonPrimitive)?.contentOrNull ?: continue
        val bytes = (sizes[i] as? JsonPrimitive)?.longOrNull ?: continue
        if (bytes < 0) continue
        if (entries.put(name, bytes) != null) duplicates.add(name)
    }
    return entries - duplicates
}

internal fun supportsCacheOnly(help: String) =
    help.lineSequence().any { it.trimStart().startsWith("clear ") && "--cache-only" in it && "--user" in it }

internal fun internalEstimate(total: Long?, external: Long?): Long? =
    if (total == null || external == null) null else (total - external).coerceAtLeast(0L)

data class PackageCache(
    val pkg: String, val uid: Int, val label: String, val game: Boolean, val running: Boolean?,
    val systemBytes: Long?, val snapshot: Boolean, val eligible: Boolean,
    val external: List<ClassificationBucket>
)
data class PackageCaches(val rows: List<PackageCache>, val authorized: Boolean, val cacheOnly: Boolean)

private fun Context.canQueryStats() = runCatching {
    getSystemService(AppOpsManager::class.java)?.unsafeCheckOpNoThrow(
        AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), packageName
    ) == AppOpsManager.MODE_ALLOWED
}.getOrDefault(false)

private fun Context.freshBytes(pkg: String): Long? = runCatching {
    getSystemService(StorageStatsManager::class.java)?.queryStatsForPackage(
        StorageManager.UUID_DEFAULT, pkg, Process.myUserHandle()
    )?.cacheBytes?.takeIf { it >= 0 }
}.getOrNull()

// Never use the periodic diskstats dump as evidence that a global trim succeeded.
@Suppress("UNUSED_PARAMETER")
internal suspend fun systemCacheTotal(context: Context, shell: ShizukuController): Long? = withContext(Dispatchers.IO) {
    if (!context.canQueryStats()) return@withContext null
    val stats = context.getSystemService(StorageStatsManager::class.java) ?: return@withContext null
    val apps = runCatching { context.packageManager.getInstalledApplications(0) }.getOrNull().orEmpty()
    if (apps.isEmpty()) return@withContext null
    var total = 0L
    for (uid in apps.map { it.uid }.distinct()) {
        currentCoroutineContext().ensureActive()
        val count = runCatching { stats.queryStatsForUid(StorageManager.UUID_DEFAULT, uid).cacheBytes }
            .getOrNull()?.takeIf { it >= 0 } ?: return@withContext null
        total += count
    }
    total
}

private fun ApplicationInfo.isTarget(context: Context): Boolean =
    flags and (ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) == 0 &&
        OmniGuardSafetyGuard.isValidPackageName(packageName) &&
        !OmniGuardSafetyGuard.isHardProtectedSystemPackage(packageName, context.packageName) &&
        !CleanerSafetyEngine.isProtectedSystemPackage(packageName) &&
        context.packageManager.getPackagesForUid(uid)?.singleOrNull() == packageName

// A process may have an application-defined name, so test UID rather than package text.
internal fun activeCacheUids(output: String): Set<Int>? {
    val rows = output.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.iterator()
    if (!rows.hasNext() || rows.next().split(Regex("\\s+")) != listOf("UID", "NAME")) return null
    val uids = mutableSetOf<Int>()
    var system = false
    for (line in rows) {
        val parts = line.split(Regex("\\s+"), limit = 2)
        val uid = parts.first().toIntOrNull() ?: return null
        if (parts.size < 2) return null
        if (uid == 1000 && parts.last() == "system_server") system = true
        uids.add(uid)
    }
    return uids.takeIf { system }
}

private suspend fun processes(shell: ShizukuController): Set<Int>? {
    if (!shell.status.value.connected) return null
    return shell.runShell("ps -A -o UID,NAME").getOrNull()?.let(::activeCacheUids)
}

internal suspend fun appCacheStats(
    context: Context, shell: ShizukuController, result: CleanerUnifiedScanResult
): PackageCaches = withContext(Dispatchers.IO) {
    val pm = context.packageManager
    val grant = context.canQueryStats()
    val connected = shell.status.value.connected
    val help = if (connected) shell.runShell("pm help | grep -F -- --cache-only").getOrNull().orEmpty() else ""
    val running = processes(shell)
    val external = result.classificationAggregate.buckets.filter { it.standardExternalCache }.groupBy { it.ownerPackage }
    val apps = pm.getInstalledApplications(0)
    val fresh = apps.associate { app ->
        currentCoroutineContext().ensureActive()
        app.packageName to if (grant || app.uid == Process.myUid()) context.freshBytes(app.packageName) else null
    }
    val snapshot = if (connected && fresh.containsValue(null) && Process.myUserHandle().hashCode() == 0)
        diskCacheSnapshot(shell.runShell("dumpsys diskstats").getOrNull().orEmpty()) else emptyMap()
    val ignored = CleanerHistoryStore(context).checkedIgnoreEntries()
    val rows = apps.map { app ->
        val pkg = app.packageName
        val size = fresh[pkg]
        PackageCache(pkg, app.uid, runCatching { app.loadLabel(pm).toString() }.getOrDefault(pkg),
            app.category == ApplicationInfo.CATEGORY_GAME || app.flags and ApplicationInfo.FLAG_IS_GAME != 0,
            running?.contains(app.uid), size ?: snapshot[pkg], size == null && pkg in snapshot,
            runCatching { app.isTarget(context) && !cacheIgnored(pkg, ignored) }.getOrDefault(false), external[pkg].orEmpty())
    }.sortedByDescending { it.systemBytes ?: it.external.sumOf { bucket -> bucket.bytes } }
    PackageCaches(rows, grant, supportsCacheOnly(help))
}

private fun cacheIgnored(pkg: String, entries: List<com.omniquest.app.ui.cleaner.IgnoreEntryUi>): Boolean {
    val root = "/sdcard/Android/data/$pkg"
    return CleanerSafetyEngine.isIgnoredByUser(root, pkg, "internal_cache", entries) ||
        entries.any { it.scopeType in setOf("文件", "目录") &&
            CleanerSafetyEngine.canonicalizePath(it.targetPathOrId).startsWith("$root/") }
}

internal suspend fun clearPackageCache(
    context: Context,
    shell: ShizukuController,
    target: PackageCache,
    cacheOnlySupported: Boolean? = null,
    activeUids: Set<Int>? = null,
    ignoredEntries: List<com.omniquest.app.ui.cleaner.IgnoreEntryUi>? = null
): String =
    withContext(Dispatchers.IO) {
        val pkg = target.pkg
        val user = Process.myUserHandle().hashCode()
        val app = context.packageManager.getApplicationInfo(pkg, 0)
        check(user >= 0 && app.uid == target.uid && app.isTarget(context)) { "应用身份或保护状态发生变化，未执行" }
        val supported = cacheOnlySupported ?: run {
            check(shell.status.value.connected) { "Shizuku 未连接" }
            val help = withTimeoutOrNull(10_000L) {
                shell.runShell("pm help | grep -F -- --cache-only").getOrThrow()
            } ?: error("检查系统缓存清理能力超时")
            supportsCacheOnly(help)
        }
        check(shell.status.value.connected && supported) { "系统不支持仅清缓存" }
        val before = context.freshBytes(pkg)
        val runningUids = activeUids ?: withTimeoutOrNull(10_000L) { processes(shell) }
        check(runningUids?.contains(app.uid) == false) { "应用运行中或状态未知，未执行" }
        val ignored = ignoredEntries ?: CleanerHistoryStore(context).checkedIgnoreEntries()
        check(!cacheIgnored(pkg, ignored)) { "已忽略该应用或其文件" }
        val output = withTimeout(10_000L) {
            shell.runShell("pm clear --user $user --cache-only $pkg").getOrThrow()
        }
        if (output.trim() == "Success") "已清理" else "清理未完成"
    }

internal suspend fun clearPackageCaches(
    context: Context,
    shell: ShizukuController,
    targets: List<PackageCache>,
    onProgress: (index: Int, total: Int, label: String) -> Unit = { _, _, _ -> }
): List<String> {
    val distinctTargets = targets.distinctBy { it.pkg }
    if (distinctTargets.isEmpty()) return emptyList()
    if (!shell.status.value.connected) {
        return distinctTargets.map { "${it.label} · Shizuku 未连接" }
    }
    val cacheOnlySupported = withTimeoutOrNull(8_000L) {
        shell.runShell("pm help | grep -F -- --cache-only").getOrNull()?.let(::supportsCacheOnly)
    } ?: false
    if (!cacheOnlySupported) {
        return distinctTargets.map { "${it.label} · 系统不支持仅清缓存" }
    }
    val user = Process.myUserHandle().hashCode()
    val activeUids = withTimeoutOrNull(6_000L) { processes(shell) }.orEmpty()
    val ignoredEntries = runCatching { CleanerHistoryStore(context).checkedIgnoreEntries() }.getOrDefault(emptyList())

    val results = MutableList(distinctTargets.size) { "" }
    val eligible = mutableListOf<Pair<Int, PackageCache>>()
    distinctTargets.forEachIndexed { idx, target ->
        val app = runCatching { context.packageManager.getApplicationInfo(target.pkg, 0) }.getOrNull()
        when {
            app == null || app.uid != target.uid || !app.isTarget(context) ->
                results[idx] = "${target.label} · 已跳过（保护项）"
            activeUids.contains(app.uid) ->
                results[idx] = "${target.label} · 已跳过（运行中）"
            cacheIgnored(target.pkg, ignoredEntries) ->
                results[idx] = "${target.label} · 已忽略"
            else -> eligible += idx to target
        }
    }

    var doneCount = distinctTargets.size - eligible.size
    // Batch pm clear calls in chunks of 16 for dramatic speedup across 100+ apps (seconds vs ~30 minutes).
    for (chunk in eligible.chunked(16)) {
        currentCoroutineContext().ensureActive()
        val firstLabel = chunk.first().second.label
        onProgress((doneCount + 1).coerceAtMost(distinctTargets.size), distinctTargets.size, firstLabel)
        val cmd = buildString {
            chunk.forEachIndexed { localIdx, (_, target) ->
                appendLine("out=$(pm clear --user $user --cache-only ${target.pkg} 2>&1)")
                appendLine("if [ \"\$out\" = \"Success\" ]; then echo OK:$localIdx; else echo ERR:$localIdx; fi")
            }
            appendLine("echo __BATCH_DONE__")
        }
        val lines = withTimeoutOrNull(30_000L) {
            shell.runShell(cmd).getOrNull()?.lines()
        }.orEmpty()
        val okSet = lines.mapNotNull { line ->
            val trimmed = line.trim()
            if (trimmed.startsWith("OK:")) trimmed.removePrefix("OK:").toIntOrNull() else null
        }.toSet()
        chunk.forEachIndexed { localIdx, (globalIdx, target) ->
            results[globalIdx] = if (localIdx in okSet) {
                "${target.label} · 已清理"
            } else {
                "${target.label} · 清理未完成"
            }
        }
        doneCount += chunk.size
        onProgress(doneCount.coerceAtMost(distinctTargets.size), distinctTargets.size, chunk.last().second.label)
    }
    return results
}
