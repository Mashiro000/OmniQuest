package com.omniquest.app.omniguard

import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

internal fun appOpMode(output: String, op: String): String? {
    val mode = Regex("""(?m)^\s*${Regex.escape(op)}:\s*(allow|ignore|deny|default|foreground|errored)\b""")
        .find(output)?.groupValues?.get(1)
    return mode ?: "default".takeIf { output.trim().startsWith("No operations.") }
}

internal fun standbyName(raw: String): String? = when (raw.trim().substringAfterLast(':').trim().lowercase()) {
    "10", "active" -> "active"
    "20", "working_set" -> "working_set"
    "30", "frequent" -> "frequent"
    "40", "rare" -> "rare"
    "45", "restricted" -> "restricted"
    "50", "never" -> "never"
    else -> null
}

internal data class FreezeStatus(val suspended: Boolean, val disabled: Boolean) {
    val frozen get() = suspended || disabled
}

internal class GuardCommands(
    private val pkg: String,
    private val user: Int,
    private val run: suspend (String) -> Result<String>,
    private val status: () -> FreezeStatus?,
    private val stillSafe: suspend () -> Boolean,
    private val originalModes: Map<String, String> = emptyMap(),
    private val rememberModes: (Map<String, String>) -> Unit = {}
) {
    init {
        require(user >= 0 && OmniGuardSafetyGuard.isValidPackageName(pkg))
    }

    private val target = "--user $user $pkg"
    private val ops = listOf("RUN_ANY_IN_BACKGROUND", "RUN_IN_BACKGROUND")
    private suspend fun readMode(op: String) =
        run("cmd appops get $target $op").getOrNull()?.let { appOpMode(it, op) }

    private suspend fun writeMode(op: String, mode: String): Boolean {
        if (run("cmd appops set $target $op $mode").isFailure) return false
        val actual = readMode(op)
        return actual == mode
    }

    private suspend fun standby(active: Boolean): Boolean {
        val bucket = if (active) "active" else "rare"
        val idle = !active
        val first = run("am set-inactive $target $idle")
        val second = run("am set-standby-bucket $target $bucket")
        val actualBucket = run("am get-standby-bucket $target").getOrNull()?.let(::standbyName)
        val actualIdle = run("am get-inactive $target").getOrNull()?.trim()
        return first.isSuccess && second.isSuccess && actualBucket == bucket &&
            actualIdle.equals("Idle=$idle", ignoreCase = true)
    }

    private suspend fun restrict(stop: Boolean): ShellActionResult {
        val previous = ops.associateWith { readMode(it) ?: return failed("无法读取 $it 原始状态") }
        rememberModes(previous)
        val changed = mutableListOf<String>()
        var writesOk = true
        var complete = false
        var rollbackOk = true
        try {
            for (op in ops) {
                if (previous[op] == "ignore" || previous[op] == "deny") continue
                changed += op
                if (!writeMode(op, "ignore")) {
                    writesOk = false
                    break
                }
            }
            complete = writesOk && ops.all { readMode(it) in setOf("ignore", "deny") }
            if (complete && stop) {
                complete = false
                if (stillSafe() && run("am force-stop $target").isSuccess) {
                    val dump = run("dumpsys package $pkg").getOrNull().orEmpty()
                    val stopped = dump.lineSequence().any {
                        it.trim().startsWith("User $user:") && Regex("""\bstopped=true\b""").containsMatchIn(it)
                    }
                    val processes = run("ps -A -o PID,RSS,NAME").getOrNull().orEmpty()
                    complete = stopped && processes.contains("system_server") &&
                        pkg !in OmniGuardSafetyGuard.parseProcessRssKb(processes)
                }
            }
        } finally {
            if (!complete) withContext(NonCancellable) {
                for (op in changed.asReversed()) if (!writeMode(op, previous.getValue(op))) rollbackOk = false
            }
        }
        return when {
            complete -> verified(if (stop) "两项后台权限受限，已核验停止状态与进程" else "两项后台权限已限制")
            rollbackOk -> failed("操作未核验，本次 AppOps 变更已回滚")
            else -> failed("操作未核验，部分 AppOps 未恢复，请一键还原")
        }
    }

    private suspend fun unfreeze(): Boolean {
        val current = status() ?: return false
        val suspendedOk = !current.suspended || run("pm unsuspend $target").isSuccess
        val enabledOk = !current.disabled || run("pm enable $target").isSuccess
        return suspendedOk && enabledOk && status()?.frozen == false
    }

    suspend fun execute(action: String): ShellActionResult {
        return when (action) {
            "standby" -> checked(standby(false), "待机 rare")
            "unstandby" -> checked(standby(true), "恢复 active")
            "restrict_bg" -> restrict(false)
            "hibernate" -> restrict(true)
            "restore_bg" -> {
                val restored = ops.map { op ->
                    val prior = originalModes[op]
                    val mode = when (prior) {
                        "foreground", "allow", "deny", "ignore", "default" -> prior
                        else -> "default"
                    }
                    writeMode(op, mode)
                }
                val active = standby(true)
                checked(active && restored.all { it }, "恢复后台权限和 active")
            }
            "freeze" -> {
                if (status()?.frozen != false) return failed("已冻结或无法核验应用状态")
                val suspended = run("pm suspend $target")
                checked(suspended.isSuccess && status()?.suspended == true, "暂停应用")
            }
            "unfreeze" -> checked(unfreeze(), "解冻并恢复启用")
            else -> failed("未知守护动作")
        }
    }

    private fun verified(message: String) = ShellActionResult(GuardActionOutcome.VERIFIED, message)
    private fun failed(message: String) = ShellActionResult(GuardActionOutcome.FAILED, message)
    private fun checked(ok: Boolean, title: String) = if (ok) verified("$title 已核验") else failed("$title 未通过回读")
}
