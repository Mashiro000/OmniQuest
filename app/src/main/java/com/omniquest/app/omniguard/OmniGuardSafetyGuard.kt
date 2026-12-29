package com.omniquest.app.omniguard

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.provider.Settings

/**
 * OmniGuard 6 重安全护栏与系统状态解析器：
 * 1. 硬保护系统核心（Meta Horizon OS / Android SystemUI / Qualcomm / OmniQuest 自身）
 * 2. 系统绑定角色（当前输入法、已启用无障碍服务）
 * 3. 静态自动识别代理（声明 android.net.VpnService 的应用）
 * 4. 动态干活免杀（活跃 VPN、当前所有可见 2D 空间面板、正在播放音频、投屏/录屏）
 * 5. 即将启动目标保护
 * 6. 用户手动保护白名单
 */
object OmniGuardSafetyGuard {
    private val PACKAGE_REGEX = Regex("^[a-zA-Z0-9._]+$")

    private val HARD_PROTECTED_EXACT = setOf(
        "android",
        "com.android.systemui",
        "com.android.settings",
        "com.android.shell",
        "com.android.providers.media",
        "com.android.providers.media.module",
        "com.android.providers.downloads",
        "com.android.providers.settings",
        "com.android.bluetooth",
        "com.android.networkstack",
        "com.android.permissioncontroller",
        "com.mashiro.omniquest",
        "com.mashiro.omniquest.debug",
        "com.mashiro.omniquest.omnispace"
    )

    private val HARD_PROTECTED_PREFIXES = listOf(
        "com.oculus.",
        "com.meta.",
        "com.facebook.spatial",
        "com.facebook.orca.vr",
        "com.qualcomm.",
        "com.qti.",
        "com.android."
    )

    private val ACTIVITY_RECORD_PKG_REGEX = Regex("""ActivityRecord\{[^}]+\su\d+\s([a-zA-Z0-9._]+)/""")
    private val OWNER_UID_REGEX = Regex("""OwnerUid:\s*(\d+)""")
    private val ADMIN_UIDS_REGEX = Regex("""AdminUids:\s*\[([0-9,\s]+)]""")
    private val MEDIA_PKG_REGEX = Regex("""package=([a-zA-Z0-9._]+)""")
    private val TOTAL_PSS_REGEX = Regex("""TOTAL\s+PSS:\s*(\d+)""")
    private val TOTAL_ROW_REGEX = Regex("""^\s*TOTAL\s+(\d+)\s+""")

    fun isValidPackageName(pkg: String): Boolean =
        pkg.length in 3..160 && PACKAGE_REGEX.matches(pkg)

    fun isHardProtectedSystemPackage(pkg: String, selfPackage: String): Boolean {
        if (pkg == selfPackage) return true
        if (pkg in HARD_PROTECTED_EXACT) return true
        return HARD_PROTECTED_PREFIXES.any { pkg.startsWith(it) }
    }

    // Scope exceptions to background management. Cleaner and startup auditing keep their own safeguards.
    fun guardCore(pkg: String, self: String): Boolean =
        pkg == self || pkg in HARD_PROTECTED_EXACT ||
            pkg == "com.oculus.accountscenter" || pkg == "com.oculus.vrprivacycheckup" ||
            pkg.startsWith("com.meta.shell.") || pkg.startsWith("com.meta.environment.") ||
            pkg.startsWith("com.facebook.spatial") || pkg.startsWith("com.android.") ||
            pkg.startsWith("com.qualcomm.") || pkg.startsWith("com.qti.") ||
            pkg == "com.oculus.vrshell" || pkg == "com.oculus.systemux" ||
            pkg == "com.oculus.vrruntimeservice" || pkg == "com.oculus.guardian" ||
            pkg == "com.oculus.horizon" || pkg.startsWith("horizonos.")

    fun supportsGuard(pkg: String, self: String, system: Boolean): Boolean =
        pkg != self && (system || !guardCore(pkg, self))

    fun detectStaticVpnPackages(context: Context): Set<String> = runCatching {
        val intent = Intent("android.net.VpnService")
        val resolved = context.packageManager.queryIntentServices(intent, PackageManager.MATCH_ALL or PackageManager.MATCH_DISABLED_COMPONENTS)
        resolved.mapNotNull { it.serviceInfo?.packageName }.filter { isValidPackageName(it) }.toSet()
    }.getOrDefault(emptySet())

    fun detectActiveImePackages(context: Context): Set<String> = runCatching {
        val result = mutableSetOf<String>()
        val defaultIme = Settings.Secure.getString(context.contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD)
        defaultIme?.let { ComponentName.unflattenFromString(it)?.packageName }?.let { result += it }
        val enabledImes = Settings.Secure.getString(context.contentResolver, Settings.Secure.ENABLED_INPUT_METHODS)
        enabledImes?.split(':')?.forEach { entry ->
            val comp = entry.substringBefore(';')
            ComponentName.unflattenFromString(comp)?.packageName?.let { result += it }
        }
        result.filter { isValidPackageName(it) }.toSet()
    }.getOrDefault(emptySet())

    fun detectEnabledA11yPackages(context: Context): Set<String> = runCatching {
        val raw = Settings.Secure.getString(context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
            .orEmpty()
        raw.split(':')
            .mapNotNull { ComponentName.unflattenFromString(it.trim())?.packageName }
            .filter { isValidPackageName(it) }
            .toSet()
    }.getOrDefault(emptySet())

    fun evaluateProtection(
        packageName: String,
        selfPackage: String,
        activeImePackages: Set<String>,
        enabledA11yPackages: Set<String>,
        staticVpnPackages: Set<String>,
        ignoredStaticVpnPackages: Set<String>,
        userProtectedPackages: Set<String>,
        dynamic: DynamicProtectionSnapshot,
        foregroundPackage: String = "",
        launchTargetPackage: String? = null,
        systemPackage: Boolean = false
    ): GuardProtectionReason {
        if (packageName == selfPackage) return GuardProtectionReason.SELF_APP
        if (!supportsGuard(packageName, selfPackage, systemPackage)) return GuardProtectionReason.SYSTEM_CORE
        if (packageName == launchTargetPackage) return GuardProtectionReason.LAUNCH_TARGET
        if (packageName in dynamic.activeVpnPackages) return GuardProtectionReason.VPN_ACTIVE
        if (packageName in dynamic.visiblePackages || (foregroundPackage.isNotBlank() && packageName == foregroundPackage)) {
            return GuardProtectionReason.VISIBLE_WINDOW
        }
        if (packageName in dynamic.playingAudioPackages) return GuardProtectionReason.PLAYING_AUDIO
        if (packageName in dynamic.activeCastOrRecordPackages) return GuardProtectionReason.ACTIVE_CAST_RECORD
        if (packageName in activeImePackages) return GuardProtectionReason.ACTIVE_IME
        if (packageName in enabledA11yPackages) return GuardProtectionReason.ACTIVE_A11Y
        if (packageName in userProtectedPackages) return GuardProtectionReason.USER_PROTECTED
        if (packageName in staticVpnPackages) {
            return GuardProtectionReason.VPN_STATIC
        }
        return GuardProtectionReason.NONE
    }

    /**
     * 解析 `dumpsys window visible-apps` 中的所有可见窗口包名（覆盖 Quest 3 多开空间 2D 面板）。
     */
    fun parseVisibleAppsOutput(output: String): Set<String> {
        if (output.isBlank()) return emptySet()
        return ACTIVITY_RECORD_PKG_REGEX.findAll(output)
            .map { it.groupValues[1] }
            .filter { isValidPackageName(it) }
            .toSet()
    }

    /**
     * 解析 `dumpsys connectivity` 中当前处于活跃状态的 VPN NetworkAgentInfo 的 OwnerUid/AdminUids。
     */
    fun parseActiveVpnUids(output: String): Set<Int> {
        if (output.isBlank()) return emptySet()
        val uids = mutableSetOf<Int>()
        output.lineSequence().forEach { line ->
            val hasVpnTransport = line.contains("Transports: VPN") ||
                (line.contains("NetworkAgentInfo") && line.contains("VPN") && !line.contains("NOT_VPN"))
            if (hasVpnTransport) {
                OWNER_UID_REGEX.find(line)?.groupValues?.get(1)?.toIntOrNull()?.let { uid ->
                    if (uid >= 10000) uids += uid
                }
                ADMIN_UIDS_REGEX.find(line)?.groupValues?.get(1)?.split(',')?.forEach { token ->
                    token.trim().toIntOrNull()?.let { uid ->
                        if (uid >= 10000) uids += uid
                    }
                }
            }
        }
        return uids
    }

    /**
     * 解析 `dumpsys media_session` 中当前处于 PLAYING(3) 状态的媒体包名。
     */
    fun parsePlayingMediaPackages(output: String): Set<String> {
        if (output.isBlank()) return emptySet()
        val playing = mutableSetOf<String>()
        var currentPkg: String? = null
        output.lineSequence().forEach { line ->
            val pkgMatch = MEDIA_PKG_REGEX.find(line)
            if (pkgMatch != null) {
                currentPkg = pkgMatch.groupValues[1]
            }
            if ((line.contains("state=PLAYING") || line.contains("state=3,") || line.contains("state=BUFFERING")) && currentPkg != null) {
                val pkg = currentPkg!!
                if (isValidPackageName(pkg)) playing += pkg
            }
        }
        return playing
    }

    /**
     * 解析 `ps -A -o PID,RSS,NAME`，按主包名聚合（包含 `:service` / `:MSF` 等子进程）RSS（单位 kB）。
     */
    fun parseProcessRssKb(output: String): Map<String, Long> {
        if (output.isBlank()) return emptyMap()
        val totals = LinkedHashMap<String, Long>()
        output.lineSequence().forEach { rawLine ->
            val line = rawLine.trim()
            if (line.isEmpty() || line.startsWith("PID")) return@forEach
            val parts = line.split(Regex("\\s+"), limit = 3)
            if (parts.size < 3) return@forEach
            val rssKb = parts[1].toLongOrNull() ?: return@forEach
            val procName = parts[2].trim()
            val basePkg = procName.substringBefore(':')
            if ('.' in basePkg && isValidPackageName(basePkg)) {
                totals[basePkg] = (totals[basePkg] ?: 0L) + rssKb
            }
        }
        return totals
    }

    /**
     * 解析 `/proc/meminfo` 原文（单位 kB）。
     */
    fun parseProcMemInfo(text: String, nowMs: Long = System.currentTimeMillis()): MemorySnapshot {
        var total = 0L
        var available = 0L
        var free = 0L
        text.lineSequence().forEach { line ->
            when {
                line.startsWith("MemTotal:") -> total = extractKb(line)
                line.startsWith("MemAvailable:") -> available = extractKb(line)
                line.startsWith("MemFree:") -> free = extractKb(line)
            }
        }
        if (available == 0L) available = free
        val low = total > 0L && available < 1_500_000L
        return MemorySnapshot(
            totalKb = total,
            availableKb = available,
            freeKb = free,
            lowMemory = low,
            sampledAtMs = nowMs
        )
    }

    /**
     * 解析 `dumpsys meminfo <pkg>` 输出中的精确 TOTAL PSS（单位 kB）。
     */
    fun parseTotalPssKb(output: String): Long? {
        if (output.isBlank()) return null
        TOTAL_PSS_REGEX.find(output)?.groupValues?.get(1)?.toLongOrNull()?.let { return it }
        output.lineSequence().forEach { line ->
            TOTAL_ROW_REGEX.find(line)?.groupValues?.get(1)?.toLongOrNull()?.let { return it }
        }
        return null
    }

    private fun extractKb(line: String): Long =
        line.substringAfter(':').trim().substringBefore(' ').toLongOrNull() ?: 0L
}

internal fun projectionOwners(raw: String): Set<String>? {
    if (raw.isBlank() || raw.contains("Permission Denial", true) || raw.contains("Can't find service")) return null
    val names = Regex("""\b[a-zA-Z][\w]*(?:\.[\w]+)+\b""").findAll(raw)
        .map { it.value }.filter { OmniGuardSafetyGuard.isValidPackageName(it) }.toSet()
    return names.takeIf { it.isNotEmpty() || raw.contains("null", true) || raw.contains("none", true) }
}

internal fun playingAudioUids(raw: String): Set<Int>? {
    if (raw.isBlank() || raw.contains("Permission Denial", true) || raw.contains("Can't find service")) return null
    val uids = mutableSetOf<Int>()
    val uid = Regex("""\b(?:u/pid|uid)[:= ]+(\d+)""", RegexOption.IGNORE_CASE)
    for (line in raw.lineSequence()) {
        if (!line.contains("state:started", true) && !line.contains("state=started", true)) continue
        val number = uid.find(line)?.groupValues?.get(1)?.toIntOrNull() ?: return null
        if (number >= 10000) uids += number
    }
    return uids
}
