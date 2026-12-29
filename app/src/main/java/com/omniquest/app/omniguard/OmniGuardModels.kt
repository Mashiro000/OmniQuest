package com.omniquest.app.omniguard

enum class GuardPolicyLevel(val code: String, val label: String, val shortLabel: String) {
    STANDBY("STANDBY", "L1 轻度待机", "待机"),
    RESTRICT_BG("RESTRICT_BG", "L2 禁止后台", "禁后台"),
    HIBERNATE("HIBERNATE", "L3 休眠强停", "休眠"),
    FREEZE("FREEZE", "L4 应用冻结", "冻结");

    companion object {
        fun fromCode(code: String?): GuardPolicyLevel =
            entries.firstOrNull { it.code == code } ?: HIBERNATE
    }
}

enum class GuardAppSourceFilter(val label: String) {
    THIRD_PARTY("第三方"),
    SYSTEM("系统"),
    ALL("全部")
}

enum class GuardAppStateFilter(val label: String) {
    ALL("全部状态"),
    CONFIGURABLE("可管理"),
    RUNNING("运行中"),
    MANAGED("已守护"),
    FROZEN("已冻结"),
    PROTECTED("已保护")
}

enum class GuardSortMode(val label: String) {
    RSS_DESC("按内存"),
    NAME_ASC("按名称"),
    STATE("按状态")
}

enum class GuardRuntimeState(val label: String) {
    FROZEN("已冻结"),
    RUNNING("运行中"),
    STANDBY("待机中"),
    HIBERNATED("已休眠"),
    UNKNOWN("未知")
}

enum class GuardProtectionReason(val label: String, val isHardLock: Boolean) {
    NONE("", false),
    SYSTEM_CORE("系统核心", true),
    SHARED_UID("共享进程", true),
    SELF_APP("OmniQuest 自身", true),
    ACTIVE_IME("当前输入法", true),
    ACTIVE_A11Y("已启用无障碍", true),
    VPN_STATIC("自动保护(VPN)", true),
    VPN_ACTIVE("活跃 VPN 连接", true),
    VISIBLE_WINDOW("可见空间面板", true),
    PLAYING_AUDIO("音频播放中", true),
    ACTIVE_CAST_RECORD("投屏/录屏中", true),
    LAUNCH_TARGET("即将启动", true),
    USER_PROTECTED("用户允许后台", false)
}

enum class GuardActionOutcome(val label: String) {
    VERIFIED("已核验"),
    COMMAND_OK("命令已执行"),
    DRY_RUN("仅预览"),
    SKIPPED("已跳过"),
    FAILED("失败")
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

data class DynamicProtectionSnapshot(
    val visiblePackages: Set<String> = emptySet(),
    val activeVpnPackages: Set<String> = emptySet(),
    val playingAudioPackages: Set<String> = emptySet(),
    val activeCastOrRecordPackages: Set<String> = emptySet(),
    val probeSucceeded: Boolean = false,
    val sampledAtMs: Long = 0L,
    /** Human-readable reason when one or more protection probes failed. */
    val probeError: String? = null
)

data class GuardAppEntry(
    val packageName: String,
    val label: String,
    val isSystemApp: Boolean,
    val isFrozen: Boolean = false,
    val rssKb: Long? = null,
    val isRunning: Boolean = false,
    val isIdle: Boolean? = null,
    val isManaged: Boolean = false,
    val policyLevel: GuardPolicyLevel = GuardPolicyLevel.HIBERNATE,
    val protectionReason: GuardProtectionReason = GuardProtectionReason.NONE,
    val isUserProtected: Boolean = false,
    val isStaticVpn: Boolean = false,
    val lastBackgroundElapsedMs: Long? = null,
    val isGame: Boolean = false,
    val sharedUid: Boolean = false,
    val rarelyUsed: Boolean = false
) {
    val canConfigure: Boolean
        get() = when (protectionReason) {
            GuardProtectionReason.SELF_APP, GuardProtectionReason.SYSTEM_CORE,
            GuardProtectionReason.SHARED_UID -> false
            else -> true
        }

    val suggestion: String get() = when {
        isProtected -> "已受保护 · ${protectionReason.label}"
        isSystemApp -> if (isManaged) "系统应用 · 已手动加入" else "系统应用 · 默认不守护"
        isFrozen -> "已冻结"
        !isGame && rarelyUsed -> "建议冻结"
        isRunning -> "建议休眠"
        else -> "无需处理"
    }

    val runtimeState: GuardRuntimeState
        get() = when {
            isFrozen -> GuardRuntimeState.FROZEN
            isRunning && isIdle == true -> GuardRuntimeState.STANDBY
            isRunning -> GuardRuntimeState.RUNNING
            isIdle == true -> GuardRuntimeState.STANDBY
            rssKb != null -> GuardRuntimeState.HIBERNATED
            else -> GuardRuntimeState.UNKNOWN
        }

    val isProtected: Boolean
        get() = protectionReason != GuardProtectionReason.NONE
}

data class GuardAppLiveDetail(
    val packageName: String,
    val pssKb: Long? = null,
    val serviceCount: Int? = null,
    val holdsWakeLock: Boolean? = null,
    val standbyBucket: String? = null,
    val bootMode: String? = null,
    val backgroundMode: String? = null,
    val isIdle: Boolean? = null,
    val bgRestricted: Boolean? = null,
    val isFrozen: Boolean = false,
    val sampledAtMs: Long = System.currentTimeMillis()
)

data class HibernateBatchPreview(
    val willProcess: List<GuardAppEntry>,
    val willSkip: List<Pair<GuardAppEntry, GuardProtectionReason>>,
    val totalRssKb: Long,
    val sampledAtMs: Long = System.currentTimeMillis()
)

data class GuardActionLogItem(
    val id: Long,
    val timestampMs: Long,
    val packageName: String,
    val appLabel: String,
    val trigger: String,
    val action: String,
    val outcome: GuardActionOutcome,
    val detail: String = "",
    val memBeforeKb: Long? = null,
    val memAfterKb: Long? = null
)

data class GuardBatchSummary(
    val trigger: String,
    val processedCount: Int,
    val verifiedCount: Int,
    val skippedCount: Int,
    val failedCount: Int,
    val dryRun: Boolean,
    val memBeforeKb: Long,
    val memAfterKb: Long,
    val timestampMs: Long,
    /** Set when the batch was aborted before acting or post-action refresh failed. */
    val observationError: String? = null,
    /** True only when all safety/process observations needed before acting were available. */
    val observationsComplete: Boolean = true,
    val enrolledPackages: Set<String> = emptySet(),
    val hibernatedPackages: Set<String> = emptySet()
) {
    val pendingCount: Int get() = (processedCount - verifiedCount - failedCount).coerceAtLeast(0)
    val deltaMb: Long get() = if (memBeforeKb > 0L && memAfterKb > 0L) (memAfterKb - memBeforeKb) / 1024L else 0L
}

data class OmniGuardConfig(
    val autoEnabled: Boolean = false,
    val dryRunOnly: Boolean = true,
    val autoEnrollNewApps: Boolean = true,
    val closeWindowHibernateEnabled: Boolean = true,
    val closeWindowDelaySeconds: Int = 4,
    val killAllOnHibernate: Boolean = false,
    val autoStandbyMinutes: Int = 10,
    val autoHibernateEnabled: Boolean = false,
    val autoHibernateMinutes: Int = 30,
    val screenOffHibernateEnabled: Boolean = true,
    val screenOffDelayMinutes: Int = 2,
    val lowMemGuardEnabled: Boolean = false,
    val lowMemThresholdMb: Int = 1800,
    val lowMemCooldownMinutes: Int = 5,
    val defaultPolicyLevel: GuardPolicyLevel = GuardPolicyLevel.HIBERNATE,
    val systemOptIns: Set<String> = emptySet(),
    val managedPackages: Set<String> = emptySet(),
    val perAppPolicy: Map<String, GuardPolicyLevel> = emptyMap(),
    val userProtectedPackages: Set<String> = emptySet(),
    val ignoredStaticVpnPackages: Set<String> = emptySet(),
    val restrictedBgTrackedPackages: Set<String> = emptySet(),
    val frozenPackages: Set<String> = emptySet(),
    val standbyPackages: Set<String> = emptySet(),
    val pendingRefreeze: Set<String> = emptySet(),
    val originalModes: Map<String, Map<String, String>> = emptyMap(),
    val gamingSweep: Boolean = false
)

enum class GuardPreset(val label: String, val description: String) {
    PREVIEW("安全预览", "只记录守护计划，不改变应用状态。"),
    BALANCED("均衡黑域", "自动纳管新装第三方应用。关窗 5 秒后待机，退后台 10 分钟后限制后台，息屏 2 分钟后深度休眠。"),
    GAMING("游戏省电极客", "启动大型 VR 游戏时休眠可处理的 2D 后台，息屏 1 分钟后深度休眠，低于 2000 MB 时保护前台游戏。");

    fun applyTo(config: OmniGuardConfig) = config.copy(
        autoEnabled = true, dryRunOnly = this == PREVIEW, autoEnrollNewApps = this != PREVIEW,
        closeWindowHibernateEnabled = true, closeWindowDelaySeconds = 5, autoStandbyMinutes = 10,
        autoHibernateEnabled = false, screenOffHibernateEnabled = true,
        screenOffDelayMinutes = if (this == GAMING) 1 else 2,
        gamingSweep = this == GAMING, lowMemGuardEnabled = this == GAMING, lowMemThresholdMb = 2000,
        defaultPolicyLevel = GuardPolicyLevel.HIBERNATE, killAllOnHibernate = false
    )
}

internal fun OmniGuardConfig.allowsSystemAction(pkg: String, action: String): Boolean {
    if (pkg !in systemOptIns || pkg !in managedPackages || pkg in userProtectedPackages) return false
    return when (perAppPolicy[pkg]) {
        GuardPolicyLevel.STANDBY -> action == "standby"
        GuardPolicyLevel.RESTRICT_BG -> action == "standby" || action == "restrict_bg"
        GuardPolicyLevel.HIBERNATE -> action in setOf("standby", "restrict_bg", "hibernate")
        else -> false
    }
}

internal fun GuardAppSourceFilter.requiresWarning(confirmed: Boolean): Boolean =
    this != GuardAppSourceFilter.THIRD_PARTY && !confirmed
