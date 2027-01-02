package com.omniquest.app.omniguard

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.Process
import com.omniquest.app.shizuku.ShizukuController
import com.omniquest.app.webcast.QuestWebCast
import com.omniquest.core.adb.QuestCommandGateway
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File

/**
 * App 侧特权命令与独立探针执行器：
 * - 各保护维度探针完全独立，单维度失败绝不作废整轮
 * - 重型 dumpsys（audio / connectivity / media_projection）仅在强停前按需调用，并带 10 秒缓存
 * - 可见窗口为空（沉浸 VR 游戏 / 主页）是完全合法状态
 */
internal class OmniGuardShellExecutor(
    private val context: Context,
    private val shizuku: ShizukuController,
    private val commandGateway: QuestCommandGateway
) {
    private val actionMutex = Mutex()
    val currentUserId: Int = Process.myUserHandle().hashCode().takeIf { it in 0..999 } ?: 0

    @Volatile private var cachedAudio: ProbeResult = ProbeResult()
    @Volatile private var cachedVpn: ProbeResult = ProbeResult()
    @Volatile private var cachedProjection: ProbeResult = ProbeResult()
    @Volatile private var cachedVisible: ProbeResult = ProbeResult()

    val isPrivilegedConnected: Boolean
        get() = shizuku.status.value.connected || commandGateway.isConnected

    fun readMemorySnapshot(): MemorySnapshot {
        val text = runCatching { File("/proc/meminfo").readText() }.getOrDefault("")
        return OmniGuardSafetyGuard.parseProcMemInfo(text)
    }

    suspend fun runShell(command: String, timeoutMs: Long = 5_000L): Result<String> {
        val res = withTimeoutOrNull(timeoutMs) {
            if (shizuku.status.value.connected) {
                shizuku.runShell(command)
            } else if (commandGateway.isConnected) {
                commandGateway.runShell(command, source = "OMNIGUARD", localOnly = true)
            } else {
                Result.failure(IllegalStateException("Shizuku 与本地 ADB 均未连接"))
            }
        }
        return res ?: Result.failure(IllegalStateException("命令执行超时 (${timeoutMs}ms)"))
    }

    suspend fun sampleProcessRssKb(): Result<Map<String, Long>> {
        val res = runShell("ps -A -o PID,RSS,NAME", timeoutMs = 4_000L)
        return res.mapCatching {
            check(it.contains("system_server") && it.contains("RSS")) { "进程快照不完整" }
            OmniGuardSafetyGuard.parseProcessRssKb(it)
        }
    }

    /**
     * 按需探测动态保护状态：
     * - visibleAlways=true 时刷新可见窗口（空集完全合法！）
     * - includeHeavy=true 时按需调用 audio / connectivity / media_projection，且复用 10 秒缓存
     */
    suspend fun probeDynamicProtections(
        includeHeavy: Boolean = false,
        forceRefresh: Boolean = false
    ): DynamicProtectionSnapshot {
        val now = System.currentTimeMillis()
        if (!isPrivilegedConnected) {
            return DynamicProtectionSnapshot(sampledAtMs = now)
        }

        val visible = if (forceRefresh || now - cachedVisible.sampledAtMs > VISIBLE_TTL_MS) {
            val res = runShell("dumpsys window visible-apps", timeoutMs = 3_500L).getOrNull()
            OmniGuardSafetyGuard.parseVisibleAppsProbe(res).also { cachedVisible = it }
        } else cachedVisible

        if (!includeHeavy) {
            return DynamicProtectionSnapshot(
                visible = visible,
                activeVpn = cachedVpn,
                playingAudio = cachedAudio,
                activeCastOrRecord = cachedProjection,
                sampledAtMs = now
            )
        }

        val vpn = if (forceRefresh || now - cachedVpn.sampledAtMs > HEAVY_CACHE_TTL_MS) {
            probeVpn(now).also { cachedVpn = it }
        } else cachedVpn

        val audio = if (forceRefresh || now - cachedAudio.sampledAtMs > HEAVY_CACHE_TTL_MS) {
            probeAudio(now).also { cachedAudio = it }
        } else cachedAudio

        val projection = if (forceRefresh || now - cachedProjection.sampledAtMs > HEAVY_CACHE_TTL_MS) {
            probeProjection(now).also { cachedProjection = it }
        } else cachedProjection

        return DynamicProtectionSnapshot(
            visible = visible,
            activeVpn = vpn,
            playingAudio = audio,
            activeCastOrRecord = projection,
            sampledAtMs = now
        )
    }

    private suspend fun probeVpn(now: Long): ProbeResult {
        val raw = runShell("dumpsys connectivity", timeoutMs = 3_500L).getOrNull()
        if (raw.isNullOrBlank() || raw.contains("Permission Denial", true) || raw.trimStart().startsWith("Can't find service")) {
            return ProbeResult(known = false, error = "无法读取 VPN 状态", sampledAtMs = now)
        }
        val uids = OmniGuardSafetyGuard.parseActiveVpnUids(raw)
        val pkgs = uids.flatMap { uid ->
            runCatching { context.packageManager.getPackagesForUid(uid)?.toList() }.getOrNull().orEmpty()
        }.toSet()
        return ProbeResult(known = true, packages = pkgs, sampledAtMs = now)
    }

    private suspend fun probeAudio(now: Long): ProbeResult {
        val mediaRaw = runShell("dumpsys media_session", timeoutMs = 3_500L).getOrNull()
        val mediaPkgs = mediaRaw?.let { OmniGuardSafetyGuard.parsePlayingMediaPackages(it) }.orEmpty()
        val audioRaw = runShell("dumpsys audio", timeoutMs = 3_500L).getOrNull()
        val parsed = OmniGuardSafetyGuard.parsePlayingAudioUids(audioRaw)
        if (!parsed.known) {
            return ProbeResult(known = false, packages = mediaPkgs, error = parsed.error ?: "音频状态未知", sampledAtMs = now)
        }
        val uidPkgs = parsed.uids.flatMap { uid ->
            runCatching { context.packageManager.getPackagesForUid(uid)?.toList() }.getOrNull().orEmpty()
        }.toSet()
        return ProbeResult(known = true, packages = mediaPkgs + uidPkgs, sampledAtMs = now)
    }

    private suspend fun probeProjection(now: Long): ProbeResult {
        val raw = runShell("dumpsys media_projection", timeoutMs = 3_500L).getOrNull()
        val owners = OmniGuardSafetyGuard.parseProjectionOwners(raw)
        val castPkgs = buildSet {
            addAll(owners.orEmpty())
            if (QuestWebCast.state.value.running) add(context.packageName)
        }
        return if (owners == null) {
            ProbeResult(known = false, packages = castPkgs, error = "无法读取投屏状态", sampledAtMs = now)
        } else {
            ProbeResult(known = true, packages = castPkgs, sampledAtMs = now)
        }
    }

    internal fun freezeStatus(pkg: String): FreezeStatus? = runCatching {
        val info = context.packageManager.getApplicationInfo(pkg, PackageManager.MATCH_DISABLED_COMPONENTS)
        FreezeStatus(info.flags and ApplicationInfo.FLAG_SUSPENDED != 0, !info.enabled)
    }.getOrNull()

    suspend fun withCommands(pkg: String, block: suspend (GuardCommands) -> GuardActionResult): GuardActionResult =
        actionMutex.withLock {
            if (!isPrivilegedConnected) {
                return@withLock GuardActionResult(pkg, GuardOutcome.FAILED, "特权通道未连接")
            }
            if (!OmniGuardSafetyGuard.isValidPackageName(pkg) ||
                OmniGuardSafetyGuard.isHardProtectedCorePackage(pkg, context.packageName)
            ) {
                return@withLock GuardActionResult(pkg, GuardOutcome.FAILED, "目标受硬保护")
            }
            block(GuardCommands(pkg, currentUserId) { runShell(it) })
        }

    suspend fun executeFreeze(pkg: String, freeze: Boolean): GuardActionResult = actionMutex.withLock {
        if (!isPrivilegedConnected) {
            return@withLock GuardActionResult(pkg, GuardOutcome.FAILED, "特权通道未连接")
        }
        if (!OmniGuardSafetyGuard.isValidPackageName(pkg) ||
            OmniGuardSafetyGuard.isHardProtectedCorePackage(pkg, context.packageName)
        ) {
            return@withLock GuardActionResult(pkg, GuardOutcome.FAILED, "目标受硬保护")
        }
        val cmd = AppFreezeCommands(pkg, currentUserId, { runShell(it) }, { freezeStatus(pkg) })
        if (freeze) cmd.freeze() else cmd.unfreeze()
    }

    suspend fun inspectAppDetail(packageName: String): GuardAppLiveDetail {
        val frozen = freezeStatus(packageName)?.frozen == true
        if (!OmniGuardSafetyGuard.isValidPackageName(packageName) || !isPrivilegedConnected) {
            return GuardAppLiveDetail(packageName = packageName, isFrozen = frozen)
        }
        val target = "--user $currentUserId $packageName"
        val idle = runShell("am get-inactive $target", 3_000L).getOrNull()?.let { out ->
            when {
                out.contains("Idle=true", ignoreCase = true) -> true
                out.contains("Idle=false", ignoreCase = true) -> false
                else -> null
            }
        }
        val runInBg = runShell("cmd appops get $target RUN_IN_BACKGROUND", 3_000L)
            .getOrNull()?.let { appOpMode(it, "RUN_IN_BACKGROUND") }
        val runAnyInBg = runShell("cmd appops get $target RUN_ANY_IN_BACKGROUND", 3_000L)
            .getOrNull()?.let { appOpMode(it, "RUN_ANY_IN_BACKGROUND") }
        val bucket = runShell("am get-standby-bucket $target", 3_000L)
            .getOrNull()?.let(::standbyName)
        val services = runShell("dumpsys activity services $packageName", 3_000L).getOrNull()
            ?.takeIf { it.contains("ACTIVITY MANAGER SERVICES") }?.lineSequence()
            ?.filter { it.contains("* ServiceRecord{") && it.contains("$packageName/") }?.distinct()?.count()
        val uid = runCatching { context.packageManager.getApplicationInfo(packageName, 0).uid }.getOrNull()
        val wakeLocks = runShell("dumpsys power", 3_000L).getOrNull()?.substringAfter("Wake Locks: ", "")
            ?.takeIf { it.isNotBlank() && uid != null }?.substringBefore("\n\n")
            ?.lineSequence()?.any { Regex("""\buid=$uid\b""").containsMatchIn(it) }
        val pssKb = runShell("dumpsys meminfo $packageName", 4_000L).getOrNull()
            ?.let { OmniGuardSafetyGuard.parseTotalPssKb(it) }
        return GuardAppLiveDetail(
            packageName = packageName,
            pssKb = pssKb,
            serviceCount = services,
            holdsWakeLock = wakeLocks,
            standbyBucket = bucket,
            runInBackgroundMode = runInBg,
            runAnyInBackgroundMode = runAnyInBg,
            isIdle = idle,
            isFrozen = frozen,
            sampledAtMs = System.currentTimeMillis()
        )
    }

    companion object {
        private const val HEAVY_CACHE_TTL_MS = 10_000L
        private const val VISIBLE_TTL_MS = 5_000L
    }
}
