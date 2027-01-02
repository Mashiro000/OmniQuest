package com.omniquest.app.omniguard

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

/**
 * 后台管理 · OmniGuard 仅保留两种核心模式（对齐黑域 Brevent）：
 * - STANDBY：离开前台立即 make-uid-idle + set-inactive
 * - FORCE_STOP：离开前台 N 秒后 force-stop，后台被拉起时 1 秒内再次强停
 */
enum class GuardMode(val code: String, val label: String, val shortLabel: String) {
    STANDBY("STANDBY", "待机", "待机"),
    FORCE_STOP("FORCE_STOP", "强停", "强停");

    companion object {
        fun fromCode(code: String?): GuardMode = when (code?.uppercase()) {
            "STANDBY" -> STANDBY
            "FORCE_STOP", "HIBERNATE", "RESTRICT_BG" -> FORCE_STOP
            else -> FORCE_STOP
        }
    }
}

/** 每个加入黑域名单的应用配置与例外开关。 */
data class GuardEntry(
    val mode: GuardMode = GuardMode.FORCE_STOP,
    val allowSync: Boolean = false,
    val keepWhilePlaying: Boolean = true,
    val escalateMinutes: Int = 30
)

/** 加入名单前记录的原始系统状态，用于移出名单或一键还原时精确恢复。 */
data class OriginalAppState(
    val runInBackground: String? = null,
    val runAnyInBackground: String? = null,
    val standbyBucket: String? = null
)

/** 精简后的后台管理配置（无默认 dry-run、无预设杂项、无 session 标记）。 */
data class OmniGuardConfig(
    val enabled: Boolean = false,
    val onboardingCompleted: Boolean = false,
    val entries: Map<String, GuardEntry> = emptyMap(),
    val leaveDelaySeconds: Int = 5,
    val screenOffMinutes: Int = 2,
    val lowMemAutoEnabled: Boolean = false,
    val lowMemThresholdMb: Int = 1800,
    val originalModes: Map<String, OriginalAppState> = emptyMap(),
    val userOverrides: Set<String> = emptySet(),
    /** 独立「应用冻结」工具追踪的包名，与后台管理模式完全解耦。 */
    val frozenPackages: Set<String> = emptySet(),
    val pendingRefreeze: Set<String> = emptySet()
) {
    val managedPackages: Set<String> get() = entries.keys
}

enum class ProtectionTier {
    NONE,
    HARD,
    SOFT,
    DYNAMIC
}

enum class GuardProtectionReason(val label: String, val tier: ProtectionTier) {
    NONE("", ProtectionTier.NONE),

    // 硬保护：绝不允许加入黑域名单
    SELF_APP("OmniQuest 自身", ProtectionTier.HARD),
    SYSTEM_CORE("系统核心", ProtectionTier.HARD),
    SYSTEM_UID("系统 UID (<10000)", ProtectionTier.HARD),
    PERSISTENT_APP("系统常驻应用", ProtectionTier.HARD),
    DEFAULT_IME("当前默认输入法", ProtectionTier.HARD),

    // 软保护：默认不推荐，用户确认警告后可加入名单
    VPN_SERVICE("VPN / 代理服务", ProtectionTier.SOFT),
    NON_DEFAULT_IME("已启用输入法（非默认）", ProtectionTier.SOFT),
    ENABLED_A11Y("已启用无障碍服务", ProtectionTier.SOFT),
    SYSTEM_APP("系统应用", ProtectionTier.SOFT),
    SHARED_UID("共享 UID 应用", ProtectionTier.SOFT),

    // 动态保护：只跳过本次强停，持久限制照常保留
    FOREGROUND("当前前台", ProtectionTier.DYNAMIC),
    VISIBLE_PANEL("可见空间面板", ProtectionTier.DYNAMIC),
    LAUNCH_TARGET("即将启动", ProtectionTier.DYNAMIC),
    ACTIVE_CAST_RECORD("投屏/录屏中", ProtectionTier.DYNAMIC),
    PLAYING_AUDIO("音频播放中", ProtectionTier.DYNAMIC),
    ACTIVE_VPN("活跃 VPN 连接", ProtectionTier.DYNAMIC);

    val isHardLock: Boolean get() = tier == ProtectionTier.HARD
    val isSoftWarning: Boolean get() = tier == ProtectionTier.SOFT
    val isDynamic: Boolean get() = tier == ProtectionTier.DYNAMIC
}

/** 四态核验语义：被拉起不算失败，持久限制绝不因进程复活而回滚。 */
enum class GuardOutcome(val label: String) {
    RESTRICTED("限制已写入"),
    STOPPED("已停止"),
    RESTARTED_BY("停止后被拉起"),
    SKIPPED("动态保护跳过"),
    FAILED("失败");

    val isSuccessOrSuppressed: Boolean
        get() = this == RESTRICTED || this == STOPPED || this == RESTARTED_BY
}

enum class GuardRuntimeState(val label: String) {
    FOREGROUND("前台"),
    BACKGROUND_RUNNING("后台运行"),
    STANDBY("待机"),
    STOPPED("已停止"),
    FROZEN("已冻结"),
    UNKNOWN("未知")
}

enum class GuardAppSection(val label: String) {
    ENROLLED("黑域名单"),
    UNMANAGED("未管理"),
    PROTECTED("受保护")
}

enum class GuardSortMode(val label: String) {
    RSS_DESC("按内存"),
    WAKEUP_DESC("按拉起"),
    NAME_ASC("按名称")
}

data class MemorySnapshot(
    val totalKb: Long = 0L,
    val availableKb: Long = 0L,
    val freeKb: Long = 0L,
    val lowMemory: Boolean = false,
    val sampledAtMs: Long = 0L
) {
    val totalMb: Long get() = totalKb / 1024L
    val availableMb: Long get() = availableKb / 1024L
    val usedMb: Long get() = ((totalKb - availableKb).coerceAtLeast(0L)) / 1024L
    val usedRatio: Float
        get() = if (totalKb > 0L) ((totalKb - availableKb).toFloat() / totalKb.toFloat()).coerceIn(0f, 1f) else 0f
}

/** 单个保护维度的独立探针结果：任一维度失败仅影响该维度，禁止一票否决整轮。 */
data class ProbeResult(
    val known: Boolean = false,
    val packages: Set<String> = emptySet(),
    val error: String? = null,
    val sampledAtMs: Long = 0L
)

data class DynamicProtectionSnapshot(
    val visible: ProbeResult = ProbeResult(),
    val activeVpn: ProbeResult = ProbeResult(),
    val playingAudio: ProbeResult = ProbeResult(),
    val activeCastOrRecord: ProbeResult = ProbeResult(),
    val sampledAtMs: Long = 0L
) {
    val visiblePackages: Set<String> get() = visible.packages
    val activeVpnPackages: Set<String> get() = activeVpn.packages
    val playingAudioPackages: Set<String> get() = playingAudio.packages
    val activeCastOrRecordPackages: Set<String> get() = activeCastOrRecord.packages

    /** 兼容旧调用方的诊断摘要；仅在探针真正出错时非空（可见窗口为空是合法沉浸态）。 */
    val probeError: String?
        get() = listOfNotNull(visible.error, activeVpn.error, playingAudio.error, activeCastOrRecord.error)
            .takeIf { it.isNotEmpty() }
            ?.joinToString("；")

    val anyProbeKnown: Boolean
        get() = visible.known || activeVpn.known || playingAudio.known || activeCastOrRecord.known
}

data class GuardAppEntry(
    val packageName: String,
    val label: String,
    val isSystemApp: Boolean,
    val uid: Int = 10000,
    val isPersistent: Boolean = false,
    val sharedUid: Boolean = false,
    val sharedUidPackages: List<String> = emptyList(),
    val isFrozen: Boolean = false,
    val rssKb: Long? = null,
    val isRunning: Boolean = false,
    val isIdle: Boolean? = null,
    val isForegroundOrVisible: Boolean = false,
    val isManaged: Boolean = false,
    val entry: GuardEntry? = null,
    val protectionReason: GuardProtectionReason = GuardProtectionReason.NONE,
    val softProtectionReasons: List<GuardProtectionReason> = emptyList(),
    val hasUserOverride: Boolean = false,
    val wakeupCount: Int = 0,
    val lastWakeupCaller: String? = null,
    val inBackoff: Boolean = false,
    val isGame: Boolean = false,
    val rarelyUsed: Boolean = false
) {
    val mode: GuardMode get() = entry?.mode ?: GuardMode.FORCE_STOP
    val isHardProtected: Boolean get() = protectionReason.tier == ProtectionTier.HARD
    val isSoftProtected: Boolean get() = softProtectionReasons.isNotEmpty()
    val isDynamicProtected: Boolean get() = protectionReason.tier == ProtectionTier.DYNAMIC
    val isProtected: Boolean get() = protectionReason != GuardProtectionReason.NONE
    val isStaticVpn: Boolean get() = GuardProtectionReason.VPN_SERVICE in softProtectionReasons
    val canEnroll: Boolean get() = !isHardProtected
    val needsSoftOverrideConfirmation: Boolean get() = isSoftProtected && !hasUserOverride

    val section: GuardAppSection
        get() = when {
            isHardProtected -> GuardAppSection.PROTECTED
            isManaged -> GuardAppSection.ENROLLED
            else -> GuardAppSection.UNMANAGED
        }

    val runtimeState: GuardRuntimeState
        get() = when {
            isFrozen -> GuardRuntimeState.FROZEN
            isForegroundOrVisible -> GuardRuntimeState.FOREGROUND
            isRunning && isIdle == true -> GuardRuntimeState.STANDBY
            isRunning -> GuardRuntimeState.BACKGROUND_RUNNING
            isIdle == true -> GuardRuntimeState.STANDBY
            rssKb != null -> GuardRuntimeState.STOPPED
            else -> GuardRuntimeState.UNKNOWN
        }

    val statusText: String
        get() = buildString {
            append(runtimeState.label)
            if (isRunning && rssKb != null && rssKb > 0L) {
                append(" · ${rssKb / 1024} MB")
            }
            if (wakeupCount > 0) {
                append(" · 被拉起 ×$wakeupCount")
            }
        }
}

data class GuardAppLiveDetail(
    val packageName: String,
    val pssKb: Long? = null,
    val serviceCount: Int? = null,
    val holdsWakeLock: Boolean? = null,
    val standbyBucket: String? = null,
    val runInBackgroundMode: String? = null,
    val runAnyInBackgroundMode: String? = null,
    val isIdle: Boolean? = null,
    val isFrozen: Boolean = false,
    val sampledAtMs: Long = System.currentTimeMillis()
)

enum class EngineRunState(val label: String) {
    RUNNING("运行中"),
    STARTING("启动中"),
    STOPPED("未运行")
}

data class EngineState(
    val runState: EngineRunState = EngineRunState.STOPPED,
    val modeLabel: String = "",
    val stopReason: String? = null,
    val daemonPid: Int? = null,
    val eventStreamActive: Boolean = false,
    val screenOff: Boolean = false,
    val foregroundPackage: String = "",
    val visiblePackages: Set<String> = emptySet(),
    val blockedWakeupsLastHour: Int = 0,
    val managedCount: Int = 0,
    val backoffPackages: Set<String> = emptySet(),
    val updatedAtMs: Long = 0L
) {
    val isRunning: Boolean get() = runState == EngineRunState.RUNNING
}

data class GuardEvent(
    val id: Long,
    val timestampMs: Long,
    val packageName: String,
    val appLabel: String = "",
    val trigger: String,
    val action: String,
    val outcome: GuardOutcome,
    val detail: String = "",
    val callerPackage: String? = null,
    val hostingType: String? = null,
    val hostingComponent: String? = null,
    val memBeforeKb: Long? = null,
    val memAfterKb: Long? = null
)

data class GuardActionResult(
    val packageName: String,
    val outcome: GuardOutcome,
    val detail: String,
    val restartedBy: String? = null
)

data class GuardBatchSummary(
    val trigger: String,
    val processedCount: Int,
    val verifiedCount: Int,
    val skippedCount: Int,
    val failedCount: Int,
    val dryRun: Boolean = false,
    val memBeforeKb: Long,
    val memAfterKb: Long,
    val timestampMs: Long,
    val observationError: String? = null,
    val observationsComplete: Boolean = true,
    val enrolledPackages: Set<String> = emptySet(),
    val hibernatedPackages: Set<String> = emptySet(),
    val restartedCount: Int = 0
) {
    val pendingCount: Int get() = (processedCount - verifiedCount - failedCount - restartedCount).coerceAtLeast(0)
    val deltaMb: Long get() = if (memBeforeKb > 0L && memAfterKb > 0L) (memAfterKb - memBeforeKb) / 1024L else 0L
}

/**
 * 统一后台管理引擎接口：
 * SmartCare、总览、OmniBoost（游戏启动前清理）、按键映射（一键清理）全部通过此单一入口调度。
 */
interface BackgroundPolicyEngine {
    val state: StateFlow<EngineState>
    val events: Flow<GuardEvent>

    suspend fun enroll(
        pkg: String,
        mode: GuardMode = GuardMode.FORCE_STOP,
        options: GuardEntry = GuardEntry(mode = mode),
        confirmSoftOverride: Boolean = false
    ): GuardActionResult

    suspend fun unenroll(pkg: String): GuardActionResult

    suspend fun enforceNow(
        pkgs: Set<String>,
        reason: String,
        launchTargetPackage: String? = null
    ): GuardBatchSummary

    suspend fun restoreAll(): GuardBatchSummary
}
