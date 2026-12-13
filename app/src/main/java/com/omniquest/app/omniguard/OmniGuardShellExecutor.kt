package com.omniquest.app.omniguard

import android.content.Context
import android.os.Process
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
    private val currentUserId: Int = Process.myUserHandle().hashCode().takeIf { it in 0..999 } ?: 0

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
                commandGateway.runShell(command, source = "OMNIGUARD")
            } else {
                Result.failure(IllegalStateException("Shizuku 与本地 ADB 均未连接"))
            }
        }
        return res ?: Result.failure(IllegalStateException("命令执行超时 (${timeoutMs}ms)"))
    }

    suspend fun sampleProcessRssKb(): Result<Map<String, Long>> {
        val res = runShell("ps -A -o PID,RSS,NAME", timeoutMs = 4_000L)
        return res.map { OmniGuardSafetyGuard.parseProcessRssKb(it) }
    }

    suspend fun probeDynamicProtections(): DynamicProtectionSnapshot {
        val now = System.currentTimeMillis()
        if (!isPrivilegedConnected) {
            return DynamicProtectionSnapshot(probeSucceeded = false, sampledAtMs = now)
        }
        val visibleRes = runShell("dumpsys window visible-apps", timeoutMs = 4_000L)
        val visiblePkgs = visibleRes.getOrNull()?.let { OmniGuardSafetyGuard.parseVisibleAppsOutput(it) } ?: emptySet()

        val vpnRes = runShell("dumpsys connectivity", timeoutMs = 4_000L)
        val vpnUids = vpnRes.getOrNull()?.let { OmniGuardSafetyGuard.parseActiveVpnUids(it) } ?: emptySet()
        val activeVpnPkgs = vpnUids.flatMap { uid ->
            runCatching { context.packageManager.getPackagesForUid(uid)?.toList().orEmpty() }.getOrDefault(emptyList())
        }.toSet()

        val mediaRes = runShell("dumpsys media_session", timeoutMs = 4_000L)
        val playingPkgs = mediaRes.getOrNull()?.let { OmniGuardSafetyGuard.parsePlayingMediaPackages(it) } ?: emptySet()

        val castPkgs = buildSet {
            if (QuestWebCast.state.value.running) {
                add(context.packageName)
            }
        }

        return DynamicProtectionSnapshot(
            visiblePackages = visiblePkgs,
            activeVpnPackages = activeVpnPkgs,
            playingAudioPackages = playingPkgs,
            activeCastOrRecordPackages = castPkgs,
            probeSucceeded = visibleRes.isSuccess,
            sampledAtMs = now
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

    suspend fun applyStandby(packageName: String): ShellActionResult = actionMutex.withLock {
        if (!OmniGuardSafetyGuard.isValidPackageName(packageName)) {
            return ShellActionResult(GuardActionOutcome.FAILED, "包名格式非法")
        }
        if (!isPrivilegedConnected) {
            return ShellActionResult(GuardActionOutcome.FAILED, "特权通道未连接")
        }
        val r1 = runShell("am set-inactive --user $currentUserId $packageName true")
        if (r1.isFailure) {
            return ShellActionResult(GuardActionOutcome.FAILED, r1.exceptionOrNull()?.message ?: "set-inactive 失败")
        }
        runShell("am set-standby-bucket --user $currentUserId $packageName restricted")
        val verified = queryAppIdle(packageName) == true
        if (verified) {
            ShellActionResult(GuardActionOutcome.VERIFIED, "Idle=true · restricted")
        } else {
            ShellActionResult(GuardActionOutcome.COMMAND_OK, "已下发待机与 restricted 分组")
        }
    }

    suspend fun clearStandby(packageName: String): ShellActionResult = actionMutex.withLock {
        if (!OmniGuardSafetyGuard.isValidPackageName(packageName)) {
            return ShellActionResult(GuardActionOutcome.FAILED, "包名格式非法")
        }
        if (!isPrivilegedConnected) {
            return ShellActionResult(GuardActionOutcome.FAILED, "特权通道未连接")
        }
        val r1 = runShell("am set-inactive --user $currentUserId $packageName false")
        if (r1.isFailure) {
            return ShellActionResult(GuardActionOutcome.FAILED, r1.exceptionOrNull()?.message ?: "解除待机失败")
        }
        runShell("am set-standby-bucket --user $currentUserId $packageName active")
        val verified = queryAppIdle(packageName) == false
        if (verified) {
            ShellActionResult(GuardActionOutcome.VERIFIED, "Idle=false · active")
        } else {
            ShellActionResult(GuardActionOutcome.COMMAND_OK, "已解除待机")
        }
    }

    suspend fun applyRestrictBackground(packageName: String): ShellActionResult = actionMutex.withLock {
        if (!OmniGuardSafetyGuard.isValidPackageName(packageName)) {
            return ShellActionResult(GuardActionOutcome.FAILED, "包名格式非法")
        }
        if (!isPrivilegedConnected) {
            return ShellActionResult(GuardActionOutcome.FAILED, "特权通道未连接")
        }
        val r1 = runShell("cmd appops set --user $currentUserId $packageName RUN_IN_BACKGROUND ignore")
        val r2 = runShell("cmd appops set --user $currentUserId $packageName RUN_ANY_IN_BACKGROUND ignore")
        runShell("am set-inactive --user $currentUserId $packageName true")
        runShell("am set-standby-bucket --user $currentUserId $packageName restricted")
        if (r1.isFailure && r2.isFailure) {
            return ShellActionResult(GuardActionOutcome.FAILED, r2.exceptionOrNull()?.message ?: "AppOps 限制失败")
        }
        val check = runShell("cmd appops get --user $currentUserId $packageName RUN_ANY_IN_BACKGROUND").getOrNull().orEmpty()
        if (check.contains("ignore", ignoreCase = true)) {
            ShellActionResult(GuardActionOutcome.VERIFIED, "RUN_ANY_IN_BACKGROUND=ignore + 待机")
        } else {
            ShellActionResult(GuardActionOutcome.COMMAND_OK, "已下发禁止后台与待机")
        }
    }

    suspend fun clearRestrictBackground(packageName: String): ShellActionResult = actionMutex.withLock {
        if (!OmniGuardSafetyGuard.isValidPackageName(packageName)) {
            return ShellActionResult(GuardActionOutcome.FAILED, "包名格式非法")
        }
        if (!isPrivilegedConnected) {
            return ShellActionResult(GuardActionOutcome.FAILED, "特权通道未连接")
        }
        val r1 = runShell("cmd appops set --user $currentUserId $packageName RUN_IN_BACKGROUND allow")
        val r2 = runShell("cmd appops set --user $currentUserId $packageName RUN_ANY_IN_BACKGROUND allow")
        runShell("am set-inactive --user $currentUserId $packageName false")
        runShell("am set-standby-bucket --user $currentUserId $packageName active")
        if (r1.isFailure && r2.isFailure) {
            return ShellActionResult(GuardActionOutcome.FAILED, r2.exceptionOrNull()?.message ?: "恢复后台权限失败")
        }
        ShellActionResult(GuardActionOutcome.VERIFIED, "已恢复后台权限与活跃状态")
    }

    suspend fun applyHibernate(packageName: String, alsoRestrictBg: Boolean = false): ShellActionResult = actionMutex.withLock {
        if (!OmniGuardSafetyGuard.isValidPackageName(packageName)) {
            return ShellActionResult(GuardActionOutcome.FAILED, "包名格式非法")
        }
        if (!isPrivilegedConnected) {
            return ShellActionResult(GuardActionOutcome.FAILED, "特权通道未连接")
        }
        if (alsoRestrictBg) {
            runShell("cmd appops set --user $currentUserId $packageName RUN_IN_BACKGROUND ignore")
            runShell("cmd appops set --user $currentUserId $packageName RUN_ANY_IN_BACKGROUND ignore")
        }
        val stopRes = runShell("am force-stop --user $currentUserId $packageName")
        if (stopRes.isFailure) {
            return ShellActionResult(GuardActionOutcome.FAILED, stopRes.exceptionOrNull()?.message ?: "force-stop 失败")
        }
        val pidOut = runShell("pidof $packageName", timeoutMs = 2_000L).getOrNull().orEmpty().trim()
        if (pidOut.isEmpty()) {
            ShellActionResult(GuardActionOutcome.VERIFIED, "进程已终止 (pidof 为空)")
        } else {
            ShellActionResult(GuardActionOutcome.COMMAND_OK, "已执行强停 (残留 pid=$pidOut)")
        }
    }
}
