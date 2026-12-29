package com.omniquest.app.qgo

import com.omniquest.core.model.FfrLevel
import com.omniquest.core.model.QuestModel
import kotlinx.serialization.Serializable
import java.util.UUID

/** QGO 标准预设档位。 */
@Serializable
enum class QgoTier(val label: String, val badge: String, val description: String) {
    ORIGINAL("原始默认", "默认", "清除所有画质覆写，恢复游戏与系统原厂渲染参数"),
    BATTERY("续航优先", "续航", "适度降低分辨率与 GPU 档位，锁 72Hz + 高级 FFR 延长续航"),
    BALANCED("均衡模式", "均衡", "115% 清晰度 + 80/90Hz + 动态 FFR，画质与流畅兼顾"),
    HD("高清模式", "HD", "130% 超采样 + 高 GPU 档位，显著提升画面与文字锐度"),
    HD_PLUS("极致高清", "HD+", "150% 超采样 + 极高 GPU 档位，Quest 3 极致清晰体验"),
    PERFORMANCE("性能优先", "性能", "优先 90/120Hz 高刷新率与解锁 CPU/GPU，大幅减少掉帧"),
    CUSTOM("自定义", "自定义", "完全自由调节分辨率、刷新率、CPU/GPU、FFR 与联动项")
}

/** 录屏眼别模式。 */
@Serializable
enum class QgoCaptureEye(val label: String, val propValue: Int) {
    LEFT("左眼 (默认)", 0),
    RIGHT("右眼", 1),
    BOTH_3D_SBS("双眼 3D SBS", 2)
}

/** 合成器超采样与锐化滤波模式（Horizon OS `debug.oculus.layerFilter`）。 */
@Serializable
enum class QgoSharpeningMode(
    val label: String,
    val badge: String,
    val propValue: String,
    val description: String
) {
    DEFAULT("系统默认", "默认", "", "跟随系统与游戏默认合成器滤波设置"),
    OFF("关闭", "关闭滤波", "0", "清除合成器超采样与锐化滤波（layerFilter=0），保持原始输出"),
    CAS("AMD CAS", "CAS", "4", "AMD FidelityFX CAS 锐化（layerFilter=4），轻量化提升边缘清晰度"),
    SUPER_RES("Super Sampling", "超采样", "2", "合成器高质量超采样滤波（layerFilter=2），显著提升画面锐度与抗锯齿")
}

/** 单款游戏（或 Horizon Home）的完整 QGO 优化配置 + OmniQuest 超融合联动。 */
@Serializable
data class QgoGameProfile(
    val packageName: String,
    val tier: QgoTier = QgoTier.CUSTOM,
    val resolutionPercent: Int = 100, // 50..250%
    val customWidth: Int? = null,
    val customHeight: Int? = null,
    val refreshRateHz: Int? = null, // null = 默认
    val cpuLevel: Int? = null, // null = 动态, 0..5
    val gpuLevel: Int? = null, // null = 动态, 0..5
    val adrenoBoost: Boolean = false,
    val ffrLevel: FfrLevel? = null, // null = 默认
    val dynamicFfr: Boolean? = null,
    val sharpeningMode: QgoSharpeningMode = QgoSharpeningMode.DEFAULT,
    val disableDrs: Boolean = false,
    val disableAppSw: Boolean = false,
    val autoShowHud: Boolean = false,
    // OmniQuest 超融合联动（模块 8）
    val linkedVolumeSceneId: String? = null,
    val linkedAppVolumePercent: Int? = null,
    val linkedKeyMapperSceneId: String? = null,
    val notes: String = "",
    val source: String = "USER", // USER / BUILTIN / CLOUD
    val updatedAtMs: Long = System.currentTimeMillis(),
    val cleanOnLaunch: Boolean? = null,
    val capture: QgoCaptureSettings? = null
) {
    fun resolvedWidth(model: QuestModel): Int =
        customWidth ?: (((model.nativeEyeWidth * (resolutionPercent / 100f)).toInt() / 16) * 16).coerceIn(512, 4096)

    fun resolvedHeight(model: QuestModel): Int =
        customHeight ?: (((model.nativeEyeHeight * (resolutionPercent / 100f)).toInt() / 16) * 16).coerceIn(512, 4096)

    fun compactSummary(): String {
        val parts = mutableListOf<String>()
        if (resolutionPercent != 100) parts += "${resolutionPercent}%"
        refreshRateHz?.let { parts += "${it}Hz" }
        cpuLevel?.let { parts += "CPU $it" }
        gpuLevel?.let { parts += "GPU $it" }
        ffrLevel?.let { parts += "FFR ${it.label}" }
        if (sharpeningMode != QgoSharpeningMode.DEFAULT) parts += sharpeningMode.badge
        if (disableDrs) parts += "禁DRS"
        if (disableAppSw) parts += "禁AppSW"
        if (linkedVolumeSceneId != null || linkedAppVolumePercent != null) parts += "联动音量"
        if (linkedKeyMapperSceneId != null) parts += "联动按键"
        return if (parts.isEmpty()) "原始默认参数" else parts.joinToString(" · ")
    }
}

/** 自定义游戏库文件夹。 */
@Serializable
data class QgoFolder(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val packageNames: List<String> = emptyList()
)

/** 高级视频录制参数（模块 5）。 */
@Serializable
data class QgoCaptureSettings(
    val presetName: String = "系统默认",
    val width: Int = 1920,
    val height: Int = 1080,
    val bitrateMbps: Int = 15,
    val fullRateCapture: Boolean = true,
    val eyeMode: QgoCaptureEye = QgoCaptureEye.LEFT,
    val activeOverride: Boolean = false
)

/** Private DNS 去广告模式（模块 7）。 */
@Serializable
enum class QgoDnsMode(val label: String, val settingMode: String, val defaultHost: String) {
    SYSTEM("系统默认 (关闭)", "off", ""),
    ADGUARD("AdGuard 去广告", "hostname", "dns.adguard-dns.com"),
    CLOUDFLARE("Cloudflare 1.1.1.1", "hostname", "one.one.one.one"),
    CUSTOM("自定义 DoT 主机", "hostname", "")
}

/** 预设配置库条目（本地内置 + 远程云端 JSON 同步）。 */
@Serializable
data class QgoCatalogEntry(
    val packageName: String,
    val gameTitle: String,
    val targetDevice: String = "QUEST_3",
    val tiers: Map<QgoTier, QgoGameProfile> = emptyMap(),
    val author: String = "OmniQuest 内置",
    val notes: String = ""
)

/** 参数应用与回读诊断日志。 */
@Serializable
data class QgoApplyLog(
    val id: Long = System.nanoTime(),
    val timestampMs: Long = System.currentTimeMillis(),
    val packageName: String,
    val appLabel: String,
    val profileBadge: String,
    val reason: String,
    val appliedProps: Map<String, String> = emptyMap(),
    val verifiedProps: Map<String, String> = emptyMap(),
    val warnings: List<String> = emptyList(),
    val success: Boolean = true
)

/** 单局游戏帧率与功耗复盘报告（Scene 风格免 Root 复盘）。 */
@Serializable
data class QgoSessionReport(
    val id: String = UUID.randomUUID().toString(),
    val packageName: String,
    val appLabel: String,
    val profileBadge: String,
    val startTimeMs: Long,
    val endTimeMs: Long,
    val sampleCount: Int,
    val avgFps: Float,
    val onePercentLowFps: Float,
    val minFps: Float,
    val maxSocTempC: Float,
    val avgPowerWatts: Float,
    val startBatteryPercent: Int,
    val endBatteryPercent: Int,
    val targetHz: Int? = null,
    val adopted: Boolean = false
) {
    val durationSeconds: Long get() = ((endTimeMs - startTimeMs) / 1000L).coerceAtLeast(1L)
}

/** 内存清理执行结果。 */
data class RamCleanResult(
    val freedMb: Int,
    val availAfterMb: Int,
    val killedHint: String
)

/** OmniBoost 持久化总配置。 */
@Serializable
data class QgoConfig(
    val autoDetectEnabled: Boolean = true,
    val autoRestoreHome: Boolean = true,
    val showApplyToast: Boolean = true,
    val autoCleanRamOnLaunch: Boolean = false,
    val thermalGuardEnabled: Boolean = true,
    val thermalThresholdC: Int = 58,
    val lowBatteryGuardEnabled: Boolean = true,
    val lowBatteryThresholdPercent: Int = 20,
    val autoRecordSession: Boolean = true,
    val cloudRepoUrl: String = "",
    val folders: List<QgoFolder> = defaultFolders(),
    val favoritePackages: Set<String> = emptySet(),
    val hiddenPackages: Set<String> = emptySet(),
    val gameProfiles: Map<String, QgoGameProfile> = emptyMap(),
    val savedPlans: Map<String, Map<String, QgoGameProfile>> = emptyMap(),
    val activePlans: Map<String, String> = emptyMap(),
    val homeProfile: QgoGameProfile = QgoGameProfile(
        packageName = PACKAGE_HOME,
        tier = QgoTier.ORIGINAL,
        resolutionPercent = 100
    ),
    val captureSettings: QgoCaptureSettings = QgoCaptureSettings(),
    val proximitySensorDisabled: Boolean = false,
    val screenOffTimeoutMs: Long = 180_000L,
    val dnsMode: QgoDnsMode = QgoDnsMode.SYSTEM,
    val customDnsHost: String = "",
    val cloudCatalog: List<QgoCatalogEntry> = emptyList(),
    val sessionReports: List<QgoSessionReport> = emptyList()
) {
    companion object {
        const val PACKAGE_HOME = "SYSTEM_HOME"

        fun defaultFolders(): List<QgoFolder> = listOf(
            QgoFolder(id = "folder_action", name = "动作与音游"),
            QgoFolder(id = "folder_media", name = "观影与串流"),
            QgoFolder(id = "folder_tools", name = "常用工具")
        )
    }
}

/** 运行时状态。 */
data class QgoRuntimeState(
    val detectionChannel: String = "等待前台事件",
    val verification: String = "尚未回读",
    val privilegedReady: Boolean = false,
    val accessibilityAutoDetectReady: Boolean = false,
    val currentForegroundPackage: String = "",
    val activeAppliedPackage: String? = null,
    val activeAppliedBadge: String = "未覆写",
    val isRecordingSession: Boolean = false,
    val recordingSessionLabel: String = "",
    val liveOculusProps: Map<String, String> = emptyMap(),
    val lastSyncMessage: String? = null
)
