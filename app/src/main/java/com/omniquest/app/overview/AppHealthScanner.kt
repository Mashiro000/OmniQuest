package com.omniquest.app.overview

import android.app.usage.StorageStatsManager
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.pm.ApplicationInfo
import android.os.Process
import android.os.storage.StorageManager
import com.omniquest.app.cleaner.CleanerUnifiedScanResult
import com.omniquest.app.cleaner.PackageCache
import com.omniquest.app.ui.cleaner.UnifiedJunkCategory
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

internal data class AppHealthReport(
    val cacheBytes: Long?,
    val unusedPackages: Set<String>,
    val cacheCandidates: List<PackageCache>,
    val installerCount: Int,
    val residueBytes: Long,
    val usageAvailable: Boolean
)

internal object AppHealthScanner {
    fun report(files: CleanerUnifiedScanResult, unused: Set<String>?): AppHealthReport {
        val caches = files.packageCaches
        val rows = caches?.rows.orEmpty().filter { !it.snapshot && it.systemBytes != null }
        val candidates = rows.filter {
            caches?.cacheOnly == true && it.eligible && it.running == false && (it.systemBytes ?: 0) > 0
        }
        return AppHealthReport(
            rows.takeIf { caches?.authorized == true && it.isNotEmpty() }?.distinctBy { it.uid }?.sumOf { it.systemBytes ?: 0 },
            unused.orEmpty(), candidates,
            files.items.count { it.category == UnifiedJunkCategory.INSTALLER_JUNK },
            files.items.filter { it.category == UnifiedJunkCategory.UNINSTALL_RESIDUE }.sumOf { it.sizeBytes },
            unused != null
        )
    }

    suspend fun unusedGames(context: Context): Set<String> {
        val now = System.currentTimeMillis()
        val day = 86_400_000L
        val history = checkNotNull(context.getSystemService(UsageStatsManager::class.java))
            .queryAndAggregateUsageStats(now - 365 * day, now)
        check(history.isNotEmpty())
        val stats = checkNotNull(context.getSystemService(StorageStatsManager::class.java))
        val unused = mutableSetOf<String>()
        for (app in context.packageManager.getInstalledApplications(0)) {
            currentCoroutineContext().ensureActive()
            if (app.category != ApplicationInfo.CATEGORY_GAME && app.flags and ApplicationInfo.FLAG_IS_GAME == 0) continue
            val last = history[app.packageName]?.lastTimeUsed ?: continue
            if (last !in 1L..(now - 60 * day)) continue
            val size = try {
                stats.queryStatsForPackage(StorageManager.UUID_DEFAULT, app.packageName, Process.myUserHandle())
            } catch (_: android.content.pm.PackageManager.NameNotFoundException) { continue }
            if (size.appBytes + size.dataBytes >= 1024L * 1024 * 1024) unused += app.packageName
        }
        return unused
    }
}
