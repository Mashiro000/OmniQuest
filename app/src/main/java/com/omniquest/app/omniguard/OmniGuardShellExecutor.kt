package com.omniquest.app.omniguard

import android.content.Context
import android.os.Process
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import com.omniquest.app.shizuku.ShizukuController
import com.omniquest.app.webcast.QuestWebCast
import com.omniquest.core.adb.QuestCommandGateway
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File

internal data class ShellActionResult(
    val outcome: GuardActionOutcome,
    val detail: String
)

internal class OmniGuardShellExecutor(
    private val context: Context,
    private val shizuku: ShizukuController,
    private val commandGateway: QuestCommandGateway
) {
    private val actionMutex = Mutex()
    private val currentUserId: Int = Process.myUserHandle().hashCode().takeIf { it in 0..999 } ?: -1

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

    suspend fun probeDynamicProtections(): DynamicProtectionSnapshot {
        val now = System.currentTimeMillis()
        if (!isPrivilegedConnected) {
            return DynamicProtectionSnapshot(probeSucceeded = false, sampledAtMs = now)
        }
        val visibleRes = runShell("dumpsys window visible-apps", timeoutMs = 4_000L)
        val visiblePkgs = visibleRes.getOrNull()?.let { OmniGuardSafetyGuard.parseVisibleAppsOutput(it) }.orEmpty()

        val vpnRes = runShell("dumpsys connectivity", timeoutMs = 4_000L)
        val vpnUids = vpnRes.getOrNull()?.let { OmniGuardSafetyGuard.parseActiveVpnUids(it) }.orEmpty()
        val uidLookups = vpnUids.map { uid -> runCatching { context.packageManager.getPackagesForUid(uid) } }
        val activeVpnPkgs = uidLookups.flatMap { it.getOrNull()?.toList().orEmpty() }.toSet()

        val mediaRes = runShell("dumpsys media_session", timeoutMs = 4_000L)
        val playingPkgs = mediaRes.getOrNull()?.let { OmniGuardSafetyGuard.parsePlayingMediaPackages(it) }.orEmpty()
        fun invalidDump(result: Result<String>): Boolean {
            val output = result.getOrNull() ?: return true
            return output.isBlank() || output.contains("Permission Denial", ignoreCase = true) ||
                output.trimStart().startsWith("Can't find service")
        }
        val projection = runShell("dumpsys media_projection").getOrNull()?.let(::projectionOwners)
        val audioUids = runShell("dumpsys audio").getOrNull()?.let(::playingAudioUids)
        val audioOwners = audioUids.orEmpty().map { uid -> runCatching {
            context.packageManager.getPackagesForUid(uid)?.toList()
        }.getOrNull() }
        val probeFailures = buildList {
            if (projection == null) add("无法读取投屏状态")
            if (audioUids == null || audioOwners.any { it.isNullOrEmpty() }) add("音频进程归属未知")
            if (invalidDump(visibleRes) || visiblePkgs.isEmpty()) add("无法读取可见窗口")
            if (invalidDump(vpnRes)) add("无法读取 VPN 状态")
            if (vpnRes.isSuccess && uidLookups.any { it.getOrNull().isNullOrEmpty() }) add("无法解析 VPN 所属应用")
            if (invalidDump(mediaRes)) add("无法读取音频播放状态")
        }

        val castPkgs = buildSet {
            addAll(projection.orEmpty())
            if (QuestWebCast.state.value.running) {
                add(context.packageName)
            }
        }

        return DynamicProtectionSnapshot(
            visiblePackages = visiblePkgs,
            activeVpnPackages = activeVpnPkgs,
            playingAudioPackages = playingPkgs + audioOwners.filterNotNull().flatten(),
            activeCastOrRecordPackages = castPkgs,
            probeSucceeded = probeFailures.isEmpty(),
            sampledAtMs = now,
            probeError = probeFailures.takeIf { it.isNotEmpty() }?.joinToString("；")
        )
    }

    suspend fun queryAppIdle(packageName: String): Boolean? {
        if (!OmniGuardSafetyGuard.isValidPackageName(packageName) || !isPrivilegedConnected) return null
        val out = runShell("am get-inactive --user $currentUserId $packageName", timeoutMs = 3_000L).getOrNull()
            ?: return null
        return when {
            out.contains("Idle=true", ignoreCase = true) -> true
            out.contains("Idle=false", ignoreCase = true) -> false
            else -> null
        }
    }

    internal fun status(pkg: String): FreezeStatus? = runCatching {
        val info = context.packageManager.getApplicationInfo(pkg, PackageManager.MATCH_DISABLED_COMPONENTS)
        FreezeStatus(info.flags and ApplicationInfo.FLAG_SUSPENDED != 0, !info.enabled)
    }.getOrNull()

    suspend fun perform(pkg: String, action: String, systemPackage: Boolean, originals: Map<String, String>,
                        rememberModes: (Map<String, String>) -> Unit, stillSafe: suspend () -> Boolean): ShellActionResult =
        actionMutex.withLock {
            if (currentUserId < 0 || !isPrivilegedConnected || !OmniGuardSafetyGuard.isValidPackageName(pkg) ||
                !OmniGuardSafetyGuard.supportsGuard(pkg, context.packageName, systemPackage)) {
                return@withLock ShellActionResult(GuardActionOutcome.SKIPPED, "特权通道不可用或目标受保护")
            }
            if (!stillSafe()) return@withLock ShellActionResult(GuardActionOutcome.SKIPPED, "实时保护复核未通过")
            GuardCommands(pkg, currentUserId, { runShell(it) }, { status(pkg) }, stillSafe, originals, rememberModes).execute(action)
        }

    suspend fun inspectAppDetail(packageName: String): GuardAppLiveDetail {
        val frozen = status(packageName)?.frozen == true
        if (!OmniGuardSafetyGuard.isValidPackageName(packageName) || !isPrivilegedConnected) {
            return GuardAppLiveDetail(packageName = packageName, isFrozen = frozen)
        }
        val idle = queryAppIdle(packageName)
        val appOpsOut = runShell("cmd appops get --user $currentUserId $packageName RUN_ANY_IN_BACKGROUND", timeoutMs = 3_000L)
            .getOrNull().orEmpty()
        val mode = appOpMode(appOpsOut, "RUN_ANY_IN_BACKGROUND")
        val bgRestricted = mode?.let { it == "ignore" || it == "deny" }
        val bootMode = runShell("cmd appops get --user $currentUserId $packageName BOOT_COMPLETED")
            .getOrNull()?.let { appOpMode(it, "BOOT_COMPLETED") }
        val bucket = runShell("am get-standby-bucket --user $currentUserId $packageName")
            .getOrNull()?.let(::standbyName)
        val services = runShell("dumpsys activity services $packageName").getOrNull()
            ?.takeIf { it.contains("ACTIVITY MANAGER SERVICES") }?.lineSequence()
            ?.filter { it.contains("* ServiceRecord{") && it.contains("$packageName/") }?.distinct()?.count()
        val uid = runCatching { context.packageManager.getApplicationInfo(packageName, 0).uid }.getOrNull()
        val wakeLocks = runShell("dumpsys power").getOrNull()?.substringAfter("Wake Locks: " , "")
            ?.takeIf { it.isNotBlank() && uid != null }?.substringBefore("\n\n")
            ?.lineSequence()?.any { Regex("""\buid=$uid\b""").containsMatchIn(it) }
        val memOut = runShell("dumpsys meminfo $packageName", timeoutMs = 4_000L).getOrNull().orEmpty()
        val pssKb = OmniGuardSafetyGuard.parseTotalPssKb(memOut)
        return GuardAppLiveDetail(
            packageName = packageName,
            pssKb = pssKb,
            bootMode = bootMode, standbyBucket = bucket, backgroundMode = mode,
            serviceCount = services, holdsWakeLock = wakeLocks,
            isIdle = idle,
            bgRestricted = bgRestricted,
            isFrozen = frozen,
            sampledAtMs = System.currentTimeMillis()
        )
    }
}
