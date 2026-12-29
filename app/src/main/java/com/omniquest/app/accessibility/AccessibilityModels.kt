package com.omniquest.app.accessibility

import android.content.ComponentName

/**
 * 单个无障碍服务条目（含运行时启用/锁定/崩溃/冻结状态）。
 */
data class AccessibilityServiceEntry(
    val componentId: String,
    val shortComponentId: String,
    val packageName: String,
    val serviceClassName: String,
    val appLabel: String,
    val serviceLabel: String,
    val description: String,
    val isSystemApp: Boolean,
    val isEnabled: Boolean,
    val isLocked: Boolean,
    val isPinned: Boolean,
    val isFavorite: Boolean,
    val isFrozen: Boolean,
    val isCrashed: Boolean,
    val isSelfService: Boolean,
    val inLocalDisable: Boolean,
    val localDisableApps: Set<String> = emptySet(),
    val usesGestures: Boolean = false,
    val forceStopExcluded: Boolean = false
)

/**
 * 权限与运行环境快照。
 */
data class AccessibilityPermissionSnapshot(
    val hasWriteSecureSettings: Boolean = false,
    val hasDumpPermission: Boolean = false,
    val shellConnected: Boolean = false,
    val shellBackendLabel: String = "未连接",
    val accessibilityMasterEnabled: Boolean = true,
    val keyMapperServiceActive: Boolean = false,
    val daemonRunning: Boolean = false
) {
    val canControlServices: Boolean get() = hasWriteSecureSettings || shellConnected
    val canDetectCrashes: Boolean get() = hasDumpPermission || shellConnected
    val canForceStop: Boolean get() = shellConnected
}

/**
 * 持久化配置项（1:1 映射 AccessibilityManager 核心能力）。
 */
data class AccessibilityManagerConfig(
    val lockedServices: Set<String> = emptySet(),
    val pinnedServices: Set<String> = emptySet(),
    val favoriteServices: Set<String> = emptySet(),
    val userAppsOnly: Boolean = false,
    val compactList: Boolean = false,
    val bootAutoStart: Boolean = true,
    val showToast: Boolean = true,
    val delayKeepAlive: Boolean = false,
    val manualCloseKeepAlive: Boolean = false,
    val crashCheckEnabled: Boolean = false,
    val unlockCrashCheck: Boolean = false,
    val periodicCheckEnabled: Boolean = false,
    val periodicIntervalMinutes: Int = 10,
    val periodicWakeIdle: Boolean = true,
    val ignoreSystemCrashTrigger: Boolean = true,
    val forceStopOnFix: Boolean = false,
    val forceStopExcludedServices: Set<String> = emptySet(),
    val localDisableGlobalEnabled: Boolean = false,
    val localDisableServices: Set<String> = emptySet(),
    val localDisableAppRules: Map<String, Set<String>> = emptyMap(),
    val notifyTitle: String = "OmniQuest 无障碍守护",
    val notifyText: String = "正在守护已锁定的无障碍服务",
    val windowCompatibility: Boolean = false,
    val gestureSnapshot: Set<String> = emptySet(),
    val oneKeyPaused: Boolean = false,
    val oneKeySnapshot: List<String> = emptyList()
)

enum class AccessibilityLogLevel {
    INFO,
    SUCCESS,
    WARN,
    ERROR
}

data class AccessibilityLogItem(
    val id: Long,
    val timestampMs: Long,
    val timeText: String,
    val dateLabel: String,
    val category: String,
    val message: String,
    val level: AccessibilityLogLevel
)

/**
 * 规范化 ComponentName 字符串，兼容 `pkg/.Cls` 与 `pkg/pkg.Cls` 两种写法。
 */
internal object ComponentIdHelper {
    fun normalize(raw: String?): String {
        if (raw.isNullOrBlank()) return ""
        val trimmed = raw.trim()
        val cn = ComponentName.unflattenFromString(trimmed)
        return cn?.flattenToString() ?: trimmed
    }

    fun shorten(raw: String?): String {
        val norm = normalize(raw)
        if (norm.isBlank()) return ""
        val cn = ComponentName.unflattenFromString(norm) ?: return norm
        return cn.flattenToShortString()
    }

    fun packageOf(raw: String?): String {
        if (raw.isNullOrBlank()) return ""
        val cn = ComponentName.unflattenFromString(raw.trim())
        if (cn != null) return cn.packageName
        val idx = raw.indexOf('/')
        return if (idx > 0) raw.substring(0, idx).trim() else raw.trim()
    }

    fun matches(a: String?, b: String?): Boolean {
        if (a.isNullOrBlank() || b.isNullOrBlank()) return false
        val cnA = ComponentName.unflattenFromString(a.trim())
        val cnB = ComponentName.unflattenFromString(b.trim())
        if (cnA != null && cnB != null) return cnA == cnB
        return a.trim() == b.trim()
    }

    fun parseColonList(raw: String?): LinkedHashSet<String> {
        val out = LinkedHashSet<String>()
        if (raw.isNullOrBlank()) return out
        raw.split(':').forEach { token ->
            val norm = normalize(token)
            if (norm.isNotBlank() && norm.contains('/')) {
                out.add(norm)
            }
        }
        return out
    }

    fun joinColonList(items: Collection<String>): String =
        items.mapNotNull { normalize(it).takeIf(String::isNotBlank) }
            .distinct()
            .joinToString(":")
}
