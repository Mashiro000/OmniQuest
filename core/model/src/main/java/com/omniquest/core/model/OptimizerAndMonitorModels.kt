package com.omniquest.core.model

import kotlinx.serialization.Serializable

@Serializable
enum class OptimizationPresetMode(val label: String, val description: String) {
    ORIGINAL("原始画质", "清除全部覆写，恢复系统与游戏默认渲染参数"),
    BATTERY("续航优先", "降低分辨率与 GPU 等级，锁 72Hz + 高级 FFR 延长续航"),
    BALANCED("均衡模式", "1.15x 清晰度、80/90Hz、动态 FFR，画质与流畅兼顾"),
    HD("高清模式", "1.35x 超采样、高 GPU 等级，显著提升文字与远景锐度"),
    PERFORMANCE("性能优先", "90/120Hz 高刷新率 + 高 CPU/GPU 等级，降低掉帧"),
    ULTRA("极致画质", "1.55x 超采样 + 最高 GPU 等级，适合 Quest 3 体验极限清晰度"),
    CUSTOM("自定义", "完全自由配置分辨率、刷新率、CPU/GPU 与注视点渲染")
}

@Serializable
enum class FfrLevel(val value: Int, val label: String) {
    OFF(0, "关闭"),
    LOW(1, "低"),
    MEDIUM(2, "中"),
    HIGH(3, "高"),
    HIGH_TOP(4, "极高")
}

@Serializable
data class OptimizationProfile(
    val id: String,
    val name: String,
    val packageName: String? = null, // null = global, "SYSTEM_HOME" = Horizon Home
    val targetDevice: QuestModel = QuestModel.QUEST_3,
    val appVersionFilter: String = "*",
    val presetMode: OptimizationPresetMode = OptimizationPresetMode.CUSTOM,
    val resolutionScale: Float = 1.0f, // 0.5x ~ 2.0x relative to native eye resolution
    val customWidth: Int? = null,
    val customHeight: Int? = null,
    val refreshRateHz: Int? = null, // null = default
    val cpuLevel: Int? = null, // 0..5, null = dynamic
    val gpuLevel: Int? = null, // 0..5, null = dynamic
    val ffrLevel: FfrLevel? = null,
    val dynamicFfr: Boolean? = null,
    val enableSharpening: Boolean = false,
    val enableSuperResolution: Boolean = false,
    val gpuBoost: Boolean = false,
    val source: String = "USER", // "OFFICIAL_PRESET", "USER", "COMMUNITY", "BENCHMARK"
    val rating: Float = 0f,
    val ratingCount: Int = 0,
    val notes: String = "",
    val updatedAtMs: Long = System.currentTimeMillis()
) {
    fun resolvedWidth(device: QuestModel): Int =
        customWidth ?: ((device.nativeEyeWidth * resolutionScale).toInt() / 16 * 16)

    fun resolvedHeight(device: QuestModel): Int =
        customHeight ?: ((device.nativeEyeHeight * resolutionScale).toInt() / 16 * 16)
}

@Serializable
data class ProfileApplyResult(
    val profileId: String,
    val success: Boolean,
    val appliedProps: Map<String, String> = emptyMap(),
    val verifiedProps: Map<String, String> = emptyMap(),
    val warnings: List<String> = emptyList(),
    val error: String? = null
)

@Serializable
data class TelemetrySample(
    val timestampMs: Long,
    val packageName: String,
    val fps: Float?,
    val frameTimeMs: Float?,
    val cpuUsage: Float?,
    val gpuUsage: Float?,
    val ramUsedMb: Int,
    val batteryPercent: Int,
    val batteryTempC: Float,
    val socTempC: Float,
    val refreshRateHz: Float
)

@Serializable
data class PerformanceOverlayConfig(
    val enabled: Boolean = false,
    val showFps: Boolean = true,
    val showCpu: Boolean = true,
    val showGpu: Boolean = true,
    val showMemory: Boolean = true,
    val showBattery: Boolean = true,
    val showTemp: Boolean = true,
    val showResolution: Boolean = false,
    val showNetwork: Boolean = false,
    val opacity: Float = 0.78f,
    val sampleIntervalMs: Long = 1000L,
    val position: String = "TOP_RIGHT"
)

@Serializable
data class UsageSummary(
    val periodLabel: String,
    val totalDurationMs: Long,
    val appUsageRanking: List<AppUsageEntry>
)

@Serializable
data class AppUsageEntry(
    val packageName: String,
    val label: String,
    val durationMs: Long,
    val launchCount: Int,
    val lastUsedMs: Long
)
