package com.omniquest.app.overview

import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import com.omniquest.app.omniguard.OmniGuardSafetyGuard
import com.omniquest.app.qgo.QgoPresetCatalog

internal data class VrPerfAuditReport(val deadProfiles: Set<String>, val untunedGames: Set<String>, val labels: Map<String, String> = emptyMap()) {
    val recommendedGames = untunedGames.filter { QgoPresetCatalog.recommendedTier(it, labels[it]) != null }.toSet()
}

internal object VrPerformanceAuditor {
    private val packageName = Regex("[A-Za-z][A-Za-z0-9_]*(?:[.][A-Za-z][A-Za-z0-9_]*)+")

    fun removable(pkg: String, self: String): Boolean =
        packageName.matches(pkg) && !OmniGuardSafetyGuard.isHardProtectedSystemPackage(pkg, self)

    fun compare(installed: Set<String>, games: Set<String>, profiles: Set<String>) =
        VrPerfAuditReport(profiles - installed, games.intersect(installed) - profiles)

    fun scan(context: Context, profiles: Set<String>): VrPerfAuditReport {
        val pm = context.packageManager
        val installed = pm.getInstalledApplications(0)
        val names = installed.mapTo(mutableSetOf()) { it.packageName }
        check(context.packageName in names)
        val vr = Intent(Intent.ACTION_MAIN).addCategory("com.oculus.intent.category.VR")
        val games = pm.queryIntentActivities(vr, 0).mapNotNullTo(mutableSetOf()) {
            it.activityInfo?.applicationInfo?.takeIf { app ->
                app.flags and ApplicationInfo.FLAG_SYSTEM == 0 && app.packageName != context.packageName
            }?.packageName
        }
        val labels = installed.filter { it.flags and ApplicationInfo.FLAG_SYSTEM == 0 &&
            (it.packageName in games || it.category == ApplicationInfo.CATEGORY_GAME ||
                QgoPresetCatalog.recommendedTier(it.packageName) != null)
        }.associate { it.packageName to it.loadLabel(pm).toString() }
        games += labels.keys.filter { QgoPresetCatalog.recommendedTier(it, labels[it]) != null }
        val audit = compare(names, games, profiles)
        return audit.copy(labels = labels, deadProfiles = audit.deadProfiles.filter { removable(it, context.packageName) }.toSet())
    }
}
