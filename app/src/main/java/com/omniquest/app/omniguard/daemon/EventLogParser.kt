package com.omniquest.app.omniguard.daemon

import com.omniquest.app.omniguard.OmniGuardSafetyGuard

/**
 * 解析 Quest 3 / Horizon OS (Android 14) `logcat -b events` 实时事件流。
 * 字段格式严格基于 Quest 3 真机实测样本：
 * - am_proc_start: [0,23761,10057,com.meta.rl.trust.service,service,{com.meta.rl.trust.service/androidx.work.impl.background.systemjob.SystemJobService}]
 * - am_proc_died: [0,15439,VirtualDesktop.Android,0,2]
 * - wm_set_resumed_activity: [0,VirtualDesktop.Android/md5...VrActivity,positionChildTaskAt]
 * - wm_resume_activity: [0,94983564,22763,com.oculus.panelapp.library/...]
 * - wm_task_removed: [22765,22764,0,removeChild, last child = ActivityRecord{1e1cb00 u0 VirtualDesktop.Android/... t-1 f}} in Task{...}]
 * - screen_toggled: 0
 * - power_screen_state: [0,3,0,0,197]
 */
sealed interface SystemEvent {
    data class ProcStart(
        val userId: Int,
        val pid: Int,
        val uid: Int,
        val processName: String,
        val packageName: String,
        val hostingType: String,
        val hostingComponent: String
    ) : SystemEvent {
        val isActivityLaunch: Boolean
            get() {
                val t = hostingType.lowercase()
                return t == "activity" || t.contains("top-activity") || t == "next-top-activity"
            }
    }

    data class ProcDied(
        val userId: Int,
        val pid: Int,
        val processName: String,
        val packageName: String
    ) : SystemEvent

    data class ResumedActivity(
        val userId: Int,
        val packageName: String,
        val component: String,
        val reason: String = ""
    ) : SystemEvent

    data class TaskRemoved(
        val taskId: Int,
        val userId: Int,
        val packageName: String
    ) : SystemEvent

    data class ActivityStopped(
        val userId: Int,
        val packageName: String,
        val component: String
    ) : SystemEvent

    data class ScreenState(val screenOn: Boolean) : SystemEvent
}

object EventLogParser {
    private val EVENT_LINE_REGEX = Regex("""^\s*\d{2}-\d{2}\s+\d{2}:\d{2}:\d{2}\.\d+\s+\d+\s+\d+\s+[A-Z]\s+([a-zA-Z0-9_]+):\s*(.+)$""")
    private val ACTIVITY_RECORD_PKG_REGEX = Regex("""ActivityRecord\{[^}]+\su\d+\s([a-zA-Z0-9._]+)/""")
    private val TASK_INTENT_PKG_REGEX = Regex("""\bI=([a-zA-Z0-9._]+)/""")
    private val TASK_AFFINITY_PKG_REGEX = Regex("""\bA=\d+:([a-zA-Z0-9._]+)""")
    private val RESUMED_ACTIVITY_DUMP_REGEX = Regex("""(?:topResumedActivity|mResumedActivity|ResumedActivity)[^\n]*ActivityRecord\{[^}]+\su\d+\s([a-zA-Z0-9._]+)/""")
    private val SERVICE_CONN_CLIENT_REGEX = Regex("""ConnectionRecord\{[^}]*\b([a-zA-Z][a-zA-Z0-9_]*(?:\.[a-zA-Z0-9_]+)+)\b""")
    private val SERVICE_CLIENT_PKG_REGEX = Regex("""(?:clientPackageName|callingPackage|pkg)=([a-zA-Z0-9._]+)""")

    fun parseLine(line: String): SystemEvent? {
        val m = EVENT_LINE_REGEX.find(line) ?: return null
        val tag = m.groupValues[1]
        val payload = m.groupValues[2].trim()
        return when (tag) {
            "am_proc_start" -> parseProcStart(payload)
            "am_proc_died", "am_kill" -> parseProcDied(payload)
            "wm_set_resumed_activity" -> parseSetResumedActivity(payload)
            "wm_resume_activity" -> parseResumeActivity(payload)
            "wm_stop_activity" -> parseStopActivity(payload)
            "wm_add_to_stopping" -> parseAddToStopping(payload)
            "wm_task_removed", "am_task_removed" -> parseTaskRemoved(payload)
            "screen_toggled" -> parseScreenToggled(payload)
            "power_screen_state" -> parsePowerScreenState(payload)
            else -> null
        }
    }

    private fun stripBrackets(payload: String): String =
        if (payload.startsWith("[") && payload.endsWith("]")) payload.substring(1, payload.length - 1) else payload

    private fun splitBracketFields(payload: String, maxFields: Int): List<String> {
        val inner = stripBrackets(payload)
        return inner.split(',', limit = maxFields).map { it.trim() }
    }

    private fun parseProcStart(payload: String): SystemEvent.ProcStart? {
        val parts = splitBracketFields(payload, 6)
        if (parts.size < 5) return null
        val userId = parts[0].toIntOrNull() ?: return null
        val pid = parts[1].toIntOrNull() ?: return null
        val uid = parts[2].toIntOrNull() ?: return null
        val procName = parts[3]
        val basePkg = procName.substringBefore(':')
        if (!OmniGuardSafetyGuard.isValidPackageName(basePkg)) return null
        val hostingType = parts[4]
        val rawComponent = parts.getOrNull(5).orEmpty().trim().removePrefix("{").removeSuffix("}")
        return SystemEvent.ProcStart(
            userId = userId,
            pid = pid,
            uid = uid,
            processName = procName,
            packageName = basePkg,
            hostingType = hostingType,
            hostingComponent = rawComponent
        )
    }

    private fun parseProcDied(payload: String): SystemEvent.ProcDied? {
        val parts = splitBracketFields(payload, 5)
        if (parts.size < 3) return null
        val userId = parts[0].toIntOrNull() ?: return null
        val pid = parts[1].toIntOrNull() ?: return null
        val procName = parts[2]
        val basePkg = procName.substringBefore(':')
        if (!OmniGuardSafetyGuard.isValidPackageName(basePkg)) return null
        return SystemEvent.ProcDied(userId = userId, pid = pid, processName = procName, packageName = basePkg)
    }

    private fun parseSetResumedActivity(payload: String): SystemEvent.ResumedActivity? {
        val parts = splitBracketFields(payload, 3)
        if (parts.size < 2) return null
        val userId = parts[0].toIntOrNull() ?: return null
        val component = parts[1]
        val pkg = component.substringBefore('/').trim()
        if (!OmniGuardSafetyGuard.isValidPackageName(pkg)) return null
        // 忽略 Quest 临时焦点占位 Activity，避免错误触发前一个应用离开前台
        if (component == "com.oculus.vrshell/.FocusPlaceholderActivity") return null
        return SystemEvent.ResumedActivity(
            userId = userId,
            packageName = pkg,
            component = component,
            reason = parts.getOrNull(2).orEmpty()
        )
    }

    private fun parseResumeActivity(payload: String): SystemEvent.ResumedActivity? {
        val parts = splitBracketFields(payload, 4)
        if (parts.size < 4) return null
        val userId = parts[0].toIntOrNull() ?: return null
        val component = parts[3]
        val pkg = component.substringBefore('/').trim()
        if (!OmniGuardSafetyGuard.isValidPackageName(pkg)) return null
        if (component == "com.oculus.vrshell/.FocusPlaceholderActivity") return null
        return SystemEvent.ResumedActivity(
            userId = userId,
            packageName = pkg,
            component = component,
            reason = "wm_resume_activity"
        )
    }

    private fun parseStopActivity(payload: String): SystemEvent.ActivityStopped? {
        // Real Quest 3 format: [0,226978075,com.omniquest.guardtest.target/.MainActivity]
        val parts = splitBracketFields(payload, 4)
        if (parts.size < 3) return null
        val userId = parts[0].toIntOrNull() ?: return null
        val component = parts[2]
        val pkg = component.substringBefore('/').trim()
        if (!OmniGuardSafetyGuard.isValidPackageName(pkg)) return null
        return SystemEvent.ActivityStopped(userId = userId, packageName = pkg, component = component)
    }

    private fun parseAddToStopping(payload: String): SystemEvent.ActivityStopped? {
        // Real Quest 3 format: [0,226978075,com.omniquest.guardtest.target/.MainActivity,makeInvisible]
        val parts = splitBracketFields(payload, 4)
        if (parts.size < 4) return null
        if (!parts[3].contains("makeInvisible", ignoreCase = true)) return null
        val userId = parts[0].toIntOrNull() ?: return null
        val component = parts[2]
        val pkg = component.substringBefore('/').trim()
        if (!OmniGuardSafetyGuard.isValidPackageName(pkg)) return null
        return SystemEvent.ActivityStopped(userId = userId, packageName = pkg, component = component)
    }

    private fun parseTaskRemoved(payload: String): SystemEvent.TaskRemoved? {
        val parts = splitBracketFields(payload, 4)
        if (parts.size < 4) return null
        val taskId = parts[0].toIntOrNull() ?: return null
        val userId = parts[2].toIntOrNull() ?: 0
        val tail = parts[3]
        val pkg = ACTIVITY_RECORD_PKG_REGEX.find(tail)?.groupValues?.get(1)
            ?: TASK_INTENT_PKG_REGEX.find(tail)?.groupValues?.get(1)
            ?: TASK_AFFINITY_PKG_REGEX.find(tail)?.groupValues?.get(1)
            ?: return null
        if (!OmniGuardSafetyGuard.isValidPackageName(pkg)) return null
        return SystemEvent.TaskRemoved(taskId = taskId, userId = userId, packageName = pkg)
    }

    private fun parseScreenToggled(payload: String): SystemEvent.ScreenState? {
        val value = payload.trim().toIntOrNull() ?: return null
        return SystemEvent.ScreenState(screenOn = value != 0)
    }

    private fun parsePowerScreenState(payload: String): SystemEvent.ScreenState? {
        val parts = splitBracketFields(payload, 5)
        val value = parts.firstOrNull()?.toIntOrNull() ?: return null
        return SystemEvent.ScreenState(screenOn = value != 0)
    }

    /**
     * 事件流不可用时的轻量轮询回退解析：
     * `dumpsys activity activities | grep -E "ResumedActivity|topResumedActivity"`
     */
    fun parseResumedActivityDump(output: String): String? {
        if (output.isBlank()) return null
        var topPkg: String? = null
        var fallbackPkg: String? = null
        for (line in output.lineSequence()) {
            val match = RESUMED_ACTIVITY_DUMP_REGEX.find(line) ?: continue
            val pkg = match.groupValues[1]
            if (!OmniGuardSafetyGuard.isValidPackageName(pkg)) continue
            if (line.contains("topResumedActivity", ignoreCase = true)) {
                topPkg = pkg
                break
            }
            if (fallbackPkg == null) fallbackPkg = pkg
        }
        return topPkg ?: fallbackPkg
    }

    /**
     * 从 `dumpsys activity services <targetPkg>` 解析外部绑定/拉起该服务的调用方包名。
     */
    fun parseServiceWakeupCaller(dumpsysOutput: String, targetPackage: String): String? {
        if (dumpsysOutput.isBlank()) return null
        for (line in dumpsysOutput.lineSequence()) {
            val trimmed = line.trim()
            if (trimmed.contains("ConnectionRecord{")) {
                // ConnectionRecord{... u0 com.target/.Svc:@...} 或所在块上面的 clientPackageName
                SERVICE_CLIENT_PKG_REGEX.find(trimmed)?.groupValues?.get(1)?.let { pkg ->
                    if (pkg != targetPackage && OmniGuardSafetyGuard.isValidPackageName(pkg)) return pkg
                }
            }
            if (trimmed.startsWith("clientPackageName=") || trimmed.startsWith("callingPackage=")) {
                val pkg = trimmed.substringAfter('=').trim().substringBefore(' ')
                if (pkg != targetPackage && OmniGuardSafetyGuard.isValidPackageName(pkg)) return pkg
            }
            // AppBindRecord{... com.target/.Svc:com.caller}
            if (trimmed.contains("AppBindRecord{")) {
                val afterColon = trimmed.substringAfter(':', "").substringBefore('}').trim().substringBefore(':')
                if (afterColon.isNotBlank() && afterColon != targetPackage &&
                    OmniGuardSafetyGuard.isValidPackageName(afterColon)
                ) {
                    return afterColon
                }
            }
            if (trimmed.contains("ProcessRecord{") && trimmed.contains("client=")) {
                val after = trimmed.substringAfter("client=").substringAfter(':')
                val pkg = after.substringBefore('/').substringBefore('}').substringBefore(':').trim()
                if (pkg.isNotBlank() && pkg != targetPackage && OmniGuardSafetyGuard.isValidPackageName(pkg)) {
                    return pkg
                }
            }
        }
        // Fallback: look for client package token in ConnectionRecord lines
        for (line in dumpsysOutput.lineSequence()) {
            if (!line.contains("ConnectionRecord{")) continue
            for (m in SERVICE_CONN_CLIENT_REGEX.findAll(line)) {
                val candidate = m.groupValues[1]
                if (candidate != targetPackage && OmniGuardSafetyGuard.isValidPackageName(candidate)) {
                    return candidate
                }
            }
        }
        return null
    }
}

/**
 * 同一应用被频繁拉起时的滑动窗口指数退避器：
 * 1 分钟内拉起超过 10 次 -> 进入退避保护，只保持 AppOps/待机分组限制并发出告警，避免死循环耗电。
 */
internal class WakeupBackoffTracker(
    private val windowMs: Long = 60_000L,
    private val maxWakeupsInWindow: Int = 10,
    private val baseBackoffMs: Long = 60_000L,
    private val maxBackoffMs: Long = 10 * 60_000L
) {
    private data class Record(
        val timestamps: ArrayDeque<Long> = ArrayDeque(),
        var backoffUntilMs: Long = 0L,
        var backoffLevel: Int = 0,
        var lastAlertMs: Long = 0L
    )

    data class Decision(
        val shouldSuppress: Boolean,
        val inBackoff: Boolean,
        val shouldEmitAlert: Boolean,
        val recentCount: Int
    )

    private val records = HashMap<String, Record>()

    @Synchronized
    fun recordWakeup(pkg: String, nowMs: Long): Decision {
        val rec = records.getOrPut(pkg) { Record() }
        while (rec.timestamps.isNotEmpty() && nowMs - rec.timestamps.first() > windowMs) {
            rec.timestamps.removeFirst()
        }
        rec.timestamps.addLast(nowMs)
        val count = rec.timestamps.size

        if (nowMs < rec.backoffUntilMs) {
            val emit = nowMs - rec.lastAlertMs >= windowMs
            if (emit) rec.lastAlertMs = nowMs
            return Decision(shouldSuppress = false, inBackoff = true, shouldEmitAlert = emit, recentCount = count)
        }

        if (count > maxWakeupsInWindow) {
            rec.backoffLevel = (rec.backoffLevel + 1).coerceAtMost(4)
            val backoffDuration = (baseBackoffMs shl (rec.backoffLevel - 1)).coerceAtMost(maxBackoffMs)
            rec.backoffUntilMs = nowMs + backoffDuration
            rec.lastAlertMs = nowMs
            return Decision(shouldSuppress = false, inBackoff = true, shouldEmitAlert = true, recentCount = count)
        }

        return Decision(shouldSuppress = true, inBackoff = false, shouldEmitAlert = false, recentCount = count)
    }

    @Synchronized
    fun clear(pkg: String) {
        records.remove(pkg)
    }

    @Synchronized
    fun activeBackoffPackages(nowMs: Long): Set<String> =
        records.filterValues { nowMs < it.backoffUntilMs }.keys.toSet()
}
