package com.omniquest.app.overview

import com.omniquest.app.omniguard.GuardAppEntry
import com.omniquest.app.omniguard.GuardBatchSummary
import com.omniquest.app.omniguard.OmniGuardSafetyGuard

internal data class GuardRecommendations(
    val managed: List<GuardAppEntry>, val unmanaged: List<GuardAppEntry>, val safePackages: Set<String>
) {
    val running get() = managed + unmanaged.filter { it.isRunning }
    val highMemory get() = unmanaged.filter { it.isRunning && (it.rssKb ?: 0) > 30L * 1024 }

    companion object {
        fun from(apps: List<GuardAppEntry>, self: String, ready: Boolean): GuardRecommendations {
            val safe = apps.filter {
                ready && !it.isSystemApp && !it.isProtected && !it.isUserProtected && !it.isStaticVpn &&
                    !it.isFrozen && !it.packageName.startsWith("com.android.") &&
                    !OmniGuardSafetyGuard.isHardProtectedSystemPackage(it.packageName, self)
            }.sortedByDescending { it.rssKb ?: 0 }
            return GuardRecommendations(safe.filter { it.isManaged && it.isRunning }, safe.filterNot { it.isManaged },
                safe.mapTo(mutableSetOf()) { it.packageName })
        }
    }
}

internal fun GuardBatchSummary.careSummary(): String = buildString {
    if (dryRun) append("仅预览，未更改纳管或休眠状态")
    else append("已纳管 ${enrolledPackages.size} 项，已休眠 ${hibernatedPackages.size} 项")
    append("，跳过 $skippedCount 项，失败 $failedCount 项")
    if (pendingCount > 0) append("，未核验 $pendingCount 项")
    if (!dryRun && observationError == null && memBeforeKb > 0 && memAfterKb > 0) {
        append("，可用内存 ${memBeforeKb / 1024} → ${memAfterKb / 1024} MB（${if (deltaMb > 0) "+" else ""}$deltaMb MB）")
    }
    observationError?.let { append("，$it") }
}
