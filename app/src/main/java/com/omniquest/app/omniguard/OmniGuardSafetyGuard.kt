package com.omniquest.app.omniguard

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.provider.Settings

/**
 * 后台管理 · OmniGuard 统一保护分级与系统状态解析器（单一真源）：
 *
 * 1. 硬保护（HARD，绝不可加入黑域名单）：
 *    - OmniQuest 自身
 *    - android / com.android.systemui / com.android.shell / 基础网络与设置框架
 *    - Meta 运行时与外壳（vrshell / systemux / vrruntimeservice / guardian / horizon / com.meta.shell.* / horizonos.*）
 *    - uid < 10000 的系统进程
 *    - FLAG_PERSISTENT 常驻应用
 *    - 当前默认输入法（仅默认输入法，不含其他已启用输入法）
 *
 * 2. 软保护（SOFT，默认不推荐，用户确认警告后可加入名单，允许待机与强停两种模式）：
 *    - 声明 VpnService 的应用
 *    - 非默认但已启用的输入法
 *    - 已启用的无障碍服务
 *    - 系统应用
 *    - 共享 UID 应用（提示连带影响的同 UID 包名）
 *
 * 3. 动态保护（DYNAMIC，仅跳过本次强停，持久 AppOps/待机分组限制照常保留）：
 *    - 当前前台、可见 2D 空间面板、即将启动的目标、活跃投屏/录屏、活跃 VPN、正在播放音频（受 keepWhilePlaying 控制）
 *    - 各探针完全独立：单一探针失败只影响该维度，绝不导致整轮作废；可见窗口为空在沉浸 VR 游戏中是完全合法状态。
 */
object OmniGuardSafetyGuard {
    private val PACKAGE_REGEX = Regex("^[a-zA-Z0-9._]+$")

    /** 唯一硬保护精确包名清单。 */
    val HARD_PROTECTED_EXACT: Set<String> = setOf(
        "android",
        "com.android.systemui",
        "com.android.shell",
        "com.android.settings",
        "com.android.permissioncontroller",
        "com.android.networkstack",
        "com.android.bluetooth",
        "com.android.providers.settings",
        "com.android.providers.media",
        "com.android.providers.media.module",
        "com.android.providers.downloads",
        "com.oculus.vrshell",
        "com.oculus.systemux",
        "com.oculus.vrruntimeservice",
        "com.oculus.guardian",
        "com.oculus.horizon",
        "com.oculus.accountscenter",
        "com.oculus.vrprivacycheckup",
        "com.mashiro.omniquest",
        "com.mashiro.omniquest.debug",
        "com.mashiro.omniquest.omnispace"
    )

    /** 唯一硬保护前缀清单。 */
    val HARD_PROTECTED_PREFIXES: List<String> = listOf(
        "com.meta.shell.",
        "com.meta.environment.",
        "horizonos.",
        "com.facebook.spatial",
        "com.qualcomm.",
        "com.qti."
    )

    private val ACTIVITY_RECORD_PKG_REGEX = Regex("""ActivityRecord\{[^}]+\su\d+\s([a-zA-Z0-9._]+)/""")
    private val OWNER_UID_REGEX = Regex("""OwnerUid:\s*(\d+)""")
    private val ADMIN_UIDS_REGEX = Regex("""AdminUids:\s*\[([0-9,\s]+)]""")
    private val MEDIA_PKG_REGEX = Regex("""package=([a-zA-Z0-9._]+)""")
    private val TOTAL_PSS_REGEX = Regex("""TOTAL\s+PSS:\s*(\d+)""")
    private val TOTAL_ROW_REGEX = Regex("""^\s*TOTAL\s+(\d+)\s+""")
    private val AUDIO_UID_REGEX = Regex("""\b(?:u/pid|uid)[:= ]+(\d+)""", RegexOption.IGNORE_CASE)

    fun isValidPackageName(pkg: String): Boolean =
        pkg.length in 3..160 && PACKAGE_REGEX.matches(pkg)

    /**
     * 单一硬保护核心判定：供后台管理、自启审计、缓存清理、VR 性能审计统一调用。
     */
    fun isHardProtectedCorePackage(pkg: String, selfPackage: String): Boolean {
        if (pkg == selfPackage) return true
        if (pkg in HARD_PROTECTED_EXACT) return true
        return HARD_PROTECTED_PREFIXES.any { pkg.startsWith(it) }
    }

    /** 兼容既有外部调用方，严格委托给唯一的硬保护清单。 */
    fun isHardProtectedSystemPackage(pkg: String, selfPackage: String): Boolean =
        isHardProtectedCorePackage(pkg, selfPackage)

    /** 仅识别当前默认输入法（硬保护）。 */
    fun detectDefaultImePackage(context: Context): String? = runCatching {
        val raw = Settings.Secure.getString(context.contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD)
        raw?.let { ComponentName.unflattenFromString(it)?.packageName }?.takeIf { isValidPackageName(it) }
    }.getOrNull()

    /** 识别非默认但已启用的输入法（软保护）。 */
    fun detectNonDefaultEnabledImePackages(context: Context, defaultIme: String? = detectDefaultImePackage(context)): Set<String> =
        runCatching {
            val enabledImes = Settings.Secure.getString(context.contentResolver, Settings.Secure.ENABLED_INPUT_METHODS)
            enabledImes?.split(':')?.mapNotNull { entry ->
                val comp = entry.substringBefore(';')
                ComponentName.unflattenFromString(comp)?.packageName
            }?.filter { isValidPackageName(it) && it != defaultIme }?.toSet().orEmpty()
        }.getOrDefault(emptySet())

    /** 供外部审计器读取当前活跃/默认输入法集合。 */
    fun detectActiveImePackages(context: Context): Set<String> =
        setOfNotNull(detectDefaultImePackage(context))

    fun detectStaticVpnPackages(context: Context): Set<String> = runCatching {
        val pm = context.packageManager
        val intent = Intent("android.net.VpnService")
        val resolved = pm.queryIntentServices(intent, PackageManager.MATCH_ALL or PackageManager.MATCH_DISABLED_COMPONENTS)
        resolved.mapNotNull { it.serviceInfo?.packageName }.filter { isValidPackageName(it) }.toSet()
    }.getOrDefault(emptySet())

    fun detectEnabledA11yPackages(context: Context): Set<String> = runCatching {
        val raw = Settings.Secure.getString(context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
            .orEmpty()
        raw.split(':')
            .mapNotNull { ComponentName.unflattenFromString(it.trim())?.packageName }
            .filter { isValidPackageName(it) }
            .toSet()
    }.getOrDefault(emptySet())

    data class EnrollmentProtection(
        val hardReason: GuardProtectionReason? = null,
        val softReasons: List<GuardProtectionReason> = emptyList()
    ) {
        val canEnroll: Boolean get() = hardReason == null
        val primaryReason: GuardProtectionReason
            get() = hardReason ?: softReasons.firstOrNull() ?: GuardProtectionReason.NONE
    }

    /**
     * 静态准入分级：决定应用属于「不可加入（硬保护）」「需确认警告（软保护）」还是「可直接加入」。
     */
    fun evaluateEnrollmentProtection(
        packageName: String,
        selfPackage: String,
        uid: Int = 10000,
        isPersistent: Boolean = false,
        isSystemApp: Boolean = false,
        sharedUid: Boolean = false,
        defaultImePackage: String? = null,
        nonDefaultEnabledImes: Set<String> = emptySet(),
        enabledA11yPackages: Set<String> = emptySet(),
        staticVpnPackages: Set<String> = emptySet()
    ): EnrollmentProtection {
        if (!isValidPackageName(packageName)) {
            return EnrollmentProtection(hardReason = GuardProtectionReason.SYSTEM_CORE)
        }
        val hard = when {
            packageName == selfPackage -> GuardProtectionReason.SELF_APP
            isHardProtectedCorePackage(packageName, selfPackage) -> GuardProtectionReason.SYSTEM_CORE
            uid % 100000 < 10000 -> GuardProtectionReason.SYSTEM_UID
            isPersistent -> GuardProtectionReason.PERSISTENT_APP
            defaultImePackage != null && packageName == defaultImePackage -> GuardProtectionReason.DEFAULT_IME
            else -> null
        }
        if (hard != null) return EnrollmentProtection(hardReason = hard)

        val soft = buildList {
            if (packageName in staticVpnPackages) add(GuardProtectionReason.VPN_SERVICE)
            if (packageName in nonDefaultEnabledImes) add(GuardProtectionReason.NON_DEFAULT_IME)
            if (packageName in enabledA11yPackages) add(GuardProtectionReason.ENABLED_A11Y)
            if (isSystemApp) add(GuardProtectionReason.SYSTEM_APP)
            if (sharedUid) add(GuardProtectionReason.SHARED_UID)
        }
        return EnrollmentProtection(hardReason = null, softReasons = soft)
    }

    data class DynamicDecision(
        val allowForceStop: Boolean,
        val allowStandby: Boolean,
        val reason: GuardProtectionReason = GuardProtectionReason.NONE,
        val detail: String = ""
    )

    /**
     * 动态执行裁决（每个探针维度独立生效，绝不整轮作废）：
     * - 前台 / 可见面板 / 即将启动 / 活跃投屏 / 活跃 VPN：跳过强停与待机（保留持久 AppOps/分组限制）
     * - 音频播放中（或音频探针未知）且应用开启了 keepWhilePlaying：跳过本次强停，仍允许待机
     * - 投屏探针未知：保守跳过强停，仍允许待机
     * - VPN 探针未知：仅对声明 VPN 服务的包跳过强停，不影响普通应用
     * - 可见窗口探针返回空集（known=true）：完全合法（沉浸 VR 游戏 / 桌面）
     */
    fun evaluateDynamicDecision(
        packageName: String,
        entry: GuardEntry,
        dynamic: DynamicProtectionSnapshot,
        foregroundPackage: String = "",
        launchTargetPackage: String? = null,
        isStaticVpnApp: Boolean = false
    ): DynamicDecision {
        if (launchTargetPackage != null && packageName == launchTargetPackage) {
            return DynamicDecision(false, false, GuardProtectionReason.LAUNCH_TARGET, "即将启动的目标应用")
        }
        if (foregroundPackage.isNotBlank() && packageName == foregroundPackage) {
            return DynamicDecision(false, false, GuardProtectionReason.FOREGROUND, "当前位于前台")
        }
        if (dynamic.visible.known && packageName in dynamic.visible.packages) {
            return DynamicDecision(false, false, GuardProtectionReason.VISIBLE_PANEL, "当前在可见空间面板中")
        }
        if (dynamic.activeVpn.known && packageName in dynamic.activeVpn.packages) {
            return DynamicDecision(false, false, GuardProtectionReason.ACTIVE_VPN, "当前为活跃 VPN 连接")
        }
        if (dynamic.activeCastOrRecord.known && packageName in dynamic.activeCastOrRecord.packages) {
            return DynamicDecision(false, false, GuardProtectionReason.ACTIVE_CAST_RECORD, "正在投屏或录屏")
        }

        // 音频维度：受 per-app keepWhilePlaying 开关控制；探针未知时仅跳过强停、仍执行待机
        if (entry.keepWhilePlaying) {
            if (dynamic.playingAudio.known && packageName in dynamic.playingAudio.packages) {
                return DynamicDecision(
                    allowForceStop = false,
                    allowStandby = true,
                    reason = GuardProtectionReason.PLAYING_AUDIO,
                    detail = "正在播放音频（已开启播放时不强停）"
                )
            }
            if (!dynamic.playingAudio.known) {
                return DynamicDecision(
                    allowForceStop = false,
                    allowStandby = true,
                    reason = GuardProtectionReason.PLAYING_AUDIO,
                    detail = "音频播放状态未知，跳过本次强停，改为待机"
                )
            }
        }

        // 仅在探针未知时做对应维度的精细降级，不影响其他维度
        if (!dynamic.activeCastOrRecord.known) {
            return DynamicDecision(
                allowForceStop = false,
                allowStandby = true,
                reason = GuardProtectionReason.ACTIVE_CAST_RECORD,
                detail = "投屏状态未知，跳过本次强停，改为待机"
            )
        }
        if (!dynamic.activeVpn.known && isStaticVpnApp) {
            return DynamicDecision(
                allowForceStop = false,
                allowStandby = true,
                reason = GuardProtectionReason.ACTIVE_VPN,
                detail = "VPN 活跃状态未知，跳过本次强停，改为待机"
            )
        }

        return DynamicDecision(allowForceStop = true, allowStandby = true)
    }

    /**
     * 解析 `dumpsys window visible-apps` 中的所有可见窗口包名（覆盖 Quest 3 多开空间 2D 面板）。
     * 注意：沉浸式 VR 游戏或桌面下输出无 ActivityRecord 是正常合法状态，返回 known=true + 空集。
     */
    fun parseVisibleAppsProbe(output: String?): ProbeResult {
        val now = System.currentTimeMillis()
        if (output == null || output.isBlank() ||
            output.contains("Permission Denial", ignoreCase = true) ||
            output.trimStart().startsWith("Can't find service")
        ) {
            return ProbeResult(known = false, error = "无法读取可见窗口", sampledAtMs = now)
        }
        val pkgs = parseVisibleAppsOutput(output)
        return ProbeResult(known = true, packages = pkgs, sampledAtMs = now)
    }

    /**
     * 解析 `dumpsys window visible-apps` 中的真正可见窗口包名（覆盖 Quest 3 多开空间 2D 面板）。
     * Android 14+ 的 `dumpsys window visible-apps` 会打印整个任务栈，包含 `visible=false` 的后台 Task；
     * 必须跳过 `visible=false`（且非 `visibleRequested=true`）的 Task 下的 ActivityRecord，避免把后台应用误判为可见！
     */
    fun parseVisibleAppsOutput(output: String): Set<String> {
        if (output.isBlank()) return emptySet()
        val visible = mutableSetOf<String>()
        var sawTaskBlock = false
        var currentTaskVisible = true
        var currentTaskIndent = -1

        for (rawLine in output.lineSequence()) {
            val trimmed = rawLine.trim()
            if (trimmed.isEmpty()) continue
            val indent = rawLine.indexOfFirst { !it.isWhitespace() }.coerceAtLeast(0)

            // mFocusedApp=ActivityRecord{...} 始终视为可见
            if (trimmed.startsWith("mFocusedApp=")) {
                ACTIVITY_RECORD_PKG_REGEX.find(trimmed)?.groupValues?.get(1)
                    ?.takeIf { isValidPackageName(it) }?.let { visible += it }
                continue
            }

            // 跳过 DisplayPolicy / deepestLastOrientationSource / mImeParent 等非任务列表元数据行
            if (trimmed.startsWith("deepestLastOrientationSource=") ||
                trimmed.startsWith("mImeParent=") ||
                trimmed.startsWith("mSystemBarColorApps=")
            ) {
                continue
            }

            // 遇到 Task{... visible=true/false ...} 时更新当前缩进作用域的可见性
            if (trimmed.contains("Task{") && trimmed.contains("visible=")) {
                sawTaskBlock = true
                val isVis = trimmed.contains("visible=true") || trimmed.contains("visibleRequested=true")
                currentTaskVisible = isVis
                currentTaskIndent = indent
                continue
            }

            // 离开当前 Task 缩进块后重置状态
            if (sawTaskBlock && currentTaskIndent >= 0 && indent <= currentTaskIndent && !trimmed.contains("ActivityRecord{")) {
                currentTaskVisible = false
            }

            if (trimmed.contains("ActivityRecord{")) {
                val shouldInclude = !sawTaskBlock || currentTaskVisible
                if (shouldInclude) {
                    ACTIVITY_RECORD_PKG_REGEX.find(trimmed)?.groupValues?.get(1)
                        ?.takeIf { isValidPackageName(it) }?.let { visible += it }
                }
            }
        }
        return visible
    }

    /** 解析 `dumpsys connectivity` 中当前活跃 VPN 的 OwnerUid/AdminUids。 */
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

    /** 解析 `dumpsys media_session` 中当前处于 PLAYING(3) 状态的媒体包名。 */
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

    /** 解析 `dumpsys audio` 中正在播放（state:started）的 UID；单独解析失败只影响音频维度。 */
    data class AudioUidParseResult(val known: Boolean, val uids: Set<Int>, val error: String? = null)

    fun parsePlayingAudioUids(raw: String?): AudioUidParseResult {
        if (raw == null || raw.isBlank() ||
            raw.contains("Permission Denial", ignoreCase = true) ||
            raw.trimStart().startsWith("Can't find service")
        ) {
            return AudioUidParseResult(known = false, uids = emptySet(), error = "无法读取音频状态")
        }
        val uids = mutableSetOf<Int>()
        var unresolvedStartedLine = false
        for (line in raw.lineSequence()) {
            if (!line.contains("state:started", true) && !line.contains("state=started", true)) continue
            val number = AUDIO_UID_REGEX.find(line)?.groupValues?.get(1)?.toIntOrNull()
            if (number == null) {
                unresolvedStartedLine = true
            } else if (number >= 10000) {
                uids += number
            }
        }
        return if (unresolvedStartedLine) {
            AudioUidParseResult(known = false, uids = uids, error = "部分音频流归属 UID 未知")
        } else {
            AudioUidParseResult(known = true, uids = uids)
        }
    }

    /** 解析 `dumpsys media_projection` 中正在投屏/录屏的包名。 */
    fun parseProjectionOwners(raw: String?): Set<String>? {
        if (raw == null || raw.isBlank() ||
            raw.contains("Permission Denial", ignoreCase = true) ||
            raw.trimStart().startsWith("Can't find service")
        ) return null
        val names = Regex("""\b[a-zA-Z][\w]*(?:\.[\w]+)+\b""").findAll(raw)
            .map { it.value }
            .filter { isValidPackageName(it) }
            .toSet()
        return names.takeIf { it.isNotEmpty() || raw.contains("null", true) || raw.contains("none", true) }
    }

    /** 解析 `ps -A -o PID,RSS,NAME`，按主包名聚合（包含 `:service` / `:MSF` 等子进程）RSS（单位 kB）。 */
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

    /** 解析 `/proc/meminfo` 原文（单位 kB）。 */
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

    /** 解析 `dumpsys meminfo <pkg>` 输出中的精确 TOTAL PSS（单位 kB）。 */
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
