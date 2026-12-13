package com.omniquest.app.appvolume

import kotlinx.serialization.Serializable
import java.util.UUID

/** 混音台调节保存目标（全局交互规则：每次调节明确去向）。 */
@Serializable
enum class VolumeSaveTarget(val label: String, val hint: String) {
    SESSION_ONLY("仅本次", "临时手动调整，不修改长期配置"),
    APP_DEFAULT("保存为应用默认", "写入该应用的长期默认音量"),
    CURRENT_SCENE("存入当前场景", "写入当前激活的场景配置")
}

/** 设定值执行状态（混音台、详情、日志统一口径）。 */
@Serializable
enum class VolumeApplyStatus(val label: String) {
    APPLIED("已应用"),
    SENT("已发送"),
    ON_PLAYBACK("播放时应用"),
    WAITING_SERVICE("等待连接"),
    UNAVAILABLE("无法应用")
}

/** 音量生效来源（统一优先级：临时手动 > 场景/自动化 > 输出设备 > 应用默认 > 系统默认）。 */
@Serializable
enum class VolumeSourceType(val label: String) {
    TEMP_MANUAL("临时手动调整"),
    SCENE_OVERRIDE("当前场景覆盖"),
    AUTOMATION_OVERRIDE("自动化规则覆盖"),
    OUTPUT_DEVICE("输出设备配置"),
    APP_DEFAULT("应用默认音量"),
    SYSTEM_DEFAULT("系统默认 (100%)")
}

@Serializable
enum class MuteRestorePolicy(val label: String) {
    PRE_MUTE("恢复静音前音量"),
    APP_DEFAULT("恢复默认音量")
}

@Serializable
enum class MixerSortMode(val label: String) {
    RECENT_ACTIVE("最近发声"),
    NAME("应用名称"),
    PINNED_ORDER("固定顺序")
}

/** 音频输出设备信息。 */
@Serializable
data class AudioOutputDeviceInfo(
    val id: String,
    val name: String,
    val typeLabel: String,
    val isBluetooth: Boolean = false,
    val isWired: Boolean = false,
    val isActive: Boolean = false
)

/** 系统识别到的单个音频播放器（piid 级别）。 */
data class ActivePlayerInfo(
    val piid: Int,
    val uid: Int,
    val packageName: String,
    val playerType: String,
    val stateLabel: String,
    val isPlaying: Boolean,
    val hasControlProxy: Boolean
)

/** 单个应用的长期音量配置（2.2 & 2.3）。 */
@Serializable
data class AppAudioProfile(
    val packageName: String,
    val defaultVolume: Int = 100,
    val defaultMuted: Boolean = false,
    val pinned: Boolean = false,
    val pinOrder: Int = 0,
    val muteRestorePolicy: MuteRestorePolicy = MuteRestorePolicy.PRE_MUTE,
    val deviceVolumes: Map<String, Int> = emptyMap(),
    val preMuteVolume: Int = 100,
    val lastActiveMs: Long = 0L
)

/** 音量场景（3. 场景）。 */
@Serializable
data class VolumeScene(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val description: String = "",
    val systemMediaVolume: Int? = null,
    val appVolumes: Map<String, Int> = emptyMap(),
    val mutedApps: Set<String> = emptySet(),
    val isBuiltIn: Boolean = false
)

/** 临时场景状态（3.3 临时场景）。 */
@Serializable
data class TempSceneState(
    val sceneId: String,
    val expiresAtMs: Long? = null // null 表示直到手动结束
)

/** 自动化规则（4. 自动化）。 */
@Serializable
data class VolumeAutoRule(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val enabled: Boolean = true,
    val priority: Int = 50,
    val matchAll: Boolean = true,
    val foregroundPackages: List<String> = emptyList(),
    val playingPackages: List<String> = emptyList(),
    val deviceIds: List<String> = emptyList(),
    val timeEnabled: Boolean = false,
    val startHour: Int = 22,
    val endHour: Int = 7,
    val daysOfWeek: List<Int> = listOf(1, 2, 3, 4, 5, 6, 7),
    val actionSceneId: String? = null,
    val actionAppVolumes: Map<String, Int> = emptyMap(),
    val actionMuteApps: Set<String> = emptySet(),
    val actionResetApps: Set<String> = emptySet(),
    val restoreOnExit: Boolean = true,
    val delaySeconds: Int = 0,
    val cooldownSeconds: Int = 5,
    val lastTriggeredMs: Long = 0L
)

/** 变更记录（5.2 最近变更）。 */
@Serializable
data class VolumeChangeLog(
    val id: Long = System.nanoTime(),
    val timestampMs: Long = System.currentTimeMillis(),
    val packageName: String,
    val appLabel: String,
    val oldSummary: String,
    val newSummary: String,
    val reason: String,
    val sourceType: VolumeSourceType,
    val applyStatus: VolumeApplyStatus,
    val sceneId: String? = null,
    val ruleId: String? = null
)

/** 冲突条目（5.3 冲突检查）。 */
data class VolumeConflictItem(
    val id: String,
    val title: String,
    val detail: String,
    val ruleIds: List<String>,
    val winningRuleId: String
)

/** 自动化模拟预览结果（4.4 规则预览）。 */
data class VolumeSimulationResult(
    val triggeredRules: List<VolumeAutoRule>,
    val resultingSceneName: String?,
    val appFinalVolumes: Map<String, Pair<Int, String>> // pkg -> (volume, reason)
)

/** 备份导入预览（6.5）。 */
data class VolumeBackupPreview(
    val profilesCount: Int,
    val scenesCount: Int,
    val rulesCount: Int,
    val overwriteApps: List<String>,
    val uninstalledApps: List<String>,
    val rawJson: String
)

/** 计算后的单个应用实时生效状态。 */
data class EffectiveAppVolume(
    val packageName: String,
    val effectiveVolume: Int,
    val effectiveMuted: Boolean,
    val savedDefaultVolume: Int,
    val sourceType: VolumeSourceType,
    val sourceDetail: String,
    val applyStatus: VolumeApplyStatus,
    val players: List<ActivePlayerInfo>,
    val pinned: Boolean,
    val hasCustomConfig: Boolean
) {
    val isPlaying: Boolean get() = players.any { it.isPlaying }
    val displayVolume: Int get() = if (effectiveMuted) 0 else effectiveVolume
}

/** 持久化总配置。 */
@Serializable
data class AppVolumeConfig(
    val serviceEnabled: Boolean = true,
    val paused: Boolean = false,
    val pauseAutoResumeAtMs: Long? = null,
    val activeSceneId: String? = null,
    val tempScene: TempSceneState? = null,
    val saveTarget: VolumeSaveTarget = VolumeSaveTarget.APP_DEFAULT,
    val sortMode: MixerSortMode = MixerSortMode.RECENT_ACTIVE,
    val sliderStep: Int = 5,
    val applyOnReleaseOnly: Boolean = false,
    val reapplyOnReconnect: Boolean = true,
    val showSceneToast: Boolean = true,
    val compactDensity: Boolean = false,
    val showPercent: Boolean = true,
    val logRetentionHours: Int = 24,
    val maxPinnedInQuickPanel: Int = 6,
    val enableQuickPanelHint: Boolean = true,
    val overlayAutoHideSeconds: Int = 6,
    val channelBalance: Float = 0f,
    val eqPreset: String = "标准",
    val profiles: Map<String, AppAudioProfile> = emptyMap(),
    val scenes: List<VolumeScene> = defaultScenes(),
    val rules: List<VolumeAutoRule> = emptyList()
) {
    companion object {
        fun defaultScenes(): List<VolumeScene> = listOf(
            VolumeScene(
                id = "vol_scene_daily",
                name = "日常默认",
                description = "恢复常规音量平衡，不强制压低特定应用",
                systemMediaVolume = null,
                isBuiltIn = true
            ),
            VolumeScene(
                id = "vol_scene_night",
                name = "夜间低音",
                description = "夜间降低系统媒体音量至 35%，适合安静观影",
                systemMediaVolume = 35,
                isBuiltIn = true
            ),
            VolumeScene(
                id = "vol_scene_focus",
                name = "游戏专注",
                description = "保持游戏音量充沛，可在此压低背景音乐或社交软件",
                systemMediaVolume = 75,
                isBuiltIn = true
            )
        )
    }
}

/** 运行时服务诊断状态。 */
data class AppVolumeRuntimeState(
    val shizukuConnected: Boolean = false,
    val audioBinderReady: Boolean = false,
    val overlayGranted: Boolean = false,
    val notificationsGranted: Boolean = true,
    val activeOutputDevice: AudioOutputDeviceInfo = AudioOutputDeviceInfo("speaker", "本机扬声器", "本机扬声器", isActive = true),
    val systemMediaVolumePercent: Int = 50,
    val activeRuleIds: Set<String> = emptySet(),
    val lastDiagnosticMessage: String = "等待初始化"
)
