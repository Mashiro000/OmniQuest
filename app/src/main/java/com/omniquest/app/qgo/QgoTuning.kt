package com.omniquest.app.qgo

import kotlin.math.roundToInt

internal fun QgoConfig.savePlan(profile: QgoGameProfile, rawName: String? = null): QgoConfig {
    val pkg = profile.packageName
    if (pkg == QgoConfig.PACKAGE_HOME) return copy(homeProfile = profile)
    val existing = gameProfiles[pkg]
    val previous = activePlans[pkg] ?: "默认"
    val name = rawName?.trim() ?: previous
    val plans = savedPlans[pkg].orEmpty().toMutableMap()
    if (existing != null) plans[previous] = existing
    if (name.isBlank() || name.length > 24 || (name !in plans && plans.size >= 4)) return this
    plans[name] = profile
    return copy(gameProfiles = gameProfiles + (pkg to profile),
        savedPlans = savedPlans + (pkg to plans), activePlans = activePlans + (pkg to name))
}

internal fun QgoConfig.selectPlan(pkg: String, name: String): QgoConfig {
    val plan = savedPlans[pkg]?.get(name)?.takeIf { it.packageName == pkg } ?: return this
    return savePlan(plan, name)
}

internal fun QgoConfig.removePlan(pkg: String, name: String): QgoConfig {
    val plans = savedPlans[pkg] ?: return this
    if (plans.size < 2 || name !in plans) return this
    val remaining = plans - name
    val next = if (activePlans[pkg] == name) selectPlan(pkg, remaining.keys.first()) else this
    return next.copy(savedPlans = next.savedPlans + (pkg to remaining))
}

internal enum class QgoAdvice(val message: String) {
    HOT("温度偏高，降低 10% 分辨率并启用高温降档保护"),
    SLOW("帧率不足，降低 10% 分辨率。也可手动提高一档 FFR 或 GPU"),
    HEADROOM("性能有余量，尝试提高 10% 分辨率或开启 CAS")
}

internal fun QgoSessionReport.advice(): QgoAdvice? {
    if (maxSocTempC >= 72f) return QgoAdvice.HOT
    val hz = targetHz?.takeIf { it > 0 } ?: return null
    if (sampleCount <= 0) return null
    if ((avgFps > 0 && avgFps < hz * 0.90f) ||
        (onePercentLowFps > 0 && onePercentLowFps < hz * 0.75f)) return QgoAdvice.SLOW
    if (avgFps >= hz * 0.98f && maxSocTempC > 0 && maxSocTempC <= 58f) return QgoAdvice.HEADROOM
    return null
}

internal fun QgoConfig.adoptAdvice(reportId: String): QgoConfig {
    val report = sessionReports.firstOrNull { it.id == reportId && !it.adopted } ?: return this
    val advice = report.advice() ?: return this
    val current = gameProfiles[report.packageName] ?: return this
    val scale = if (advice == QgoAdvice.HEADROOM) 1.1 else 0.9
    val revised = current.copy(
        tier = QgoTier.CUSTOM, source = "USER", updatedAtMs = System.currentTimeMillis(),
        customWidth = current.customWidth?.let { (it * scale).roundToInt().coerceIn(512, 4096) },
        customHeight = current.customHeight?.let { (it * scale).roundToInt().coerceIn(512, 4096) },
        resolutionPercent = (current.resolutionPercent * scale).roundToInt().coerceIn(50, 220)
    )
    return savePlan(revised).copy(thermalGuardEnabled = thermalGuardEnabled || advice == QgoAdvice.HOT,
        sessionReports = sessionReports.map { if (it.id == reportId) it.copy(adopted = true) else it })
}

internal fun verifiedProperties(expected: Map<String, String>, actual: Map<String, String>) =
    expected.isNotEmpty() && expected.all { (key, value) -> actual[key] == value }
