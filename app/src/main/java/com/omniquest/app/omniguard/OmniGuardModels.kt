package com.omniquest.app.omniguard

enum class GuardPolicyLevel(val code: String, val label: String, val shortLabel: String) {
    STANDBY("STANDBY", "L1 轻度待机", "待机"),
    RESTRICT_BG("RESTRICT_BG", "L2 禁止后台", "禁后台"),
    HIBERNATE("HIBERNATE", "L3 休眠强停", "休眠");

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
    RUNNING("运行中"),
    MANAGED("已纳管"),
    PROTECTED("已保护")
}

enum class GuardSortMode(val label: String) {
    RSS_DESC("按内存"),
    NAME_ASC("按名称"),
    STATE("按状态")
}

enum class GuardRuntimeState(val label: String) {
    RUNNING("运行中"),
    STANDBY("待机中"),
    HIBERNATED("已休眠"),
    UNKNOWN("未知")
}

enum class GuardProtectionReason(val label: String, val isHardLock: Boolean) {
    NONE("", false),
    SYSTEM_CORE("系统核心", true),
    SELF_APP("OmniQuest 自身", true),
    ACTIVE_IME("当前输入法", true),
    ACTIVE_A11Y("已启用无障碍", true),
    VPN_STATIC("自动保护(VPN)", false),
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
    val sampledAtMs: Long = 0L
)

data class GuardAppEntry(
    val packageName: String,
    val label: String,
    val isSystemApp: Boolean,
    val rssKb: Long? = null,
    val isRunning: Boolean = false,
    val isIdle: Boolean? = null,
    val isManaged: Boolean = false,
    val policyLevel: GuardPolicyLevel = GuardPolicyLevel.HIBERNATE,
    val protectionReason: GuardProtectionReason = GuardProtectionReason.NONE,
    val isUserProtected: Boolean = false,
    val isStaticVpn: Boolean = false,
    val lastBackgroundElapsedMs: Long? = null
) {
    val runtimeState: GuardRuntimeState
        get() = when {
            isRunning && isIdle == true -> GuardRuntimeState.STANDBY
            isRunning -> GuardRuntimeState.RUNNING
            isIdle == true -> GuardRuntimeState.STANDBY
            rssKb != null -> GuardRuntimeState.HIBERNATED
            else -> GuardRuntimeState.UNKNOWN
        }

    val isProtected: Boolean
        get() = protectionReason != GuardProtectionReason.NONE
}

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
    val timestampMs: Long
) {
    val deltaMb: Long get() = (memAfterKb - memBeforeKb) / 1024L
}

data class OmniGuardConfig(
    val autoEnabled: Boolean = false,
    val dryRunOnly: Boolean = true,
    val autoEnrollNewApps: Boolean = true,
    val autoStandbyMinutes: Int = 10,
    val autoHibernateEnabled: Boolean = false,
    val autoHibernateMinutes: Int = 30,
    val screenOffHibernateEnabled: Boolean = true,
    val screenOffDelayMinutes: Int = 2,
    val lowMemGuardEnabled: Boolean = false,
    val lowMemThresholdMb: Int = 1800,
    val lowMemCooldownMinutes: Int = 5,
    val defaultPolicyLevel: GuardPolicyLevel = GuardPolicyLevel.HIBERNATE,
    val managedPackages: Set<String> = emptySet(),
    val perAppPolicy: Map<String, GuardPolicyLevel> = emptyMap(),
    val userProtectedPackages: Set<String> = emptySet(),
    val ignoredStaticVpnPackages: Set<String> = emptySet(),
    val restrictedBgTrackedPackages: Set<String> = emptySet()
)
