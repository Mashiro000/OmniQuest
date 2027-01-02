package com.omniquest.app.omniguard

internal fun appOpMode(output: String, op: String): String? {
    val mode = Regex("""(?m)^\s*${Regex.escape(op)}:\s*(allow|ignore|deny|default|foreground|errored)\b""")
        .find(output)?.groupValues?.get(1)
    return mode ?: "default".takeIf { output.trim().startsWith("No operations.") }
}

internal fun standbyName(raw: String): String? {
    val token = raw.trim().substringAfterLast(':').trim().substringBefore(' ').lowercase()
    return when (token) {
        "5", "exempted" -> "active"
        "10", "active" -> "active"
        "20", "working_set" -> "working_set"
        "30", "frequent" -> "frequent"
        "40", "rare" -> "rare"
        "45", "restricted" -> "restricted"
        "50", "never" -> "never"
        else -> null
    }
}

internal data class FreezeStatus(val suspended: Boolean, val disabled: Boolean) {
    val frozen: Boolean get() = suspended || disabled
}

/**
 * 黑域式后台管理命令执行器：
 *
 * 1. **持久限制 = 状态**（加入名单时一次性写入，移出名单/一键还原时恢复）：
 *    - `cmd appops set --user U pkg RUN_IN_BACKGROUND ignore`
 *    - 若未开启「允许同步/推送」：
 *      - `cmd appops set --user U pkg RUN_ANY_IN_BACKGROUND ignore`
 *      - `am set-standby-bucket --user U pkg restricted`
 *    - 写入前记录原值，写入后回读校验；**绝不因进程存活或复活而回滚**。
 *
 * 2. **运行态压制动作**：
 *    - 待机：`am make-uid-idle --user U pkg` + `am set-inactive --user U pkg true`
 *    - 强停：`am force-stop --user U pkg`；若进程立即被外部拉活，判定为 RESTARTED_BY（不是 FAILED，不回滚限制）。
 */
internal class GuardCommands(
    private val pkg: String,
    private val user: Int,
    private val run: suspend (String) -> Result<String>
) {
    init {
        require(user >= 0 && OmniGuardSafetyGuard.isValidPackageName(pkg)) {
            "Invalid target user=$user pkg=$pkg"
        }
    }

    private val target = "--user $user $pkg"

    private suspend fun readAppOp(op: String): String? =
        run("cmd appops get $target $op").getOrNull()?.let { appOpMode(it, op) }

    private suspend fun writeAppOp(op: String, mode: String): Boolean {
        if (run("cmd appops set $target $op $mode").isFailure) return false
        val actual = readAppOp(op)
        return actual == mode || (mode == "default" && actual == null)
    }

    private suspend fun readBucket(): String? =
        run("am get-standby-bucket $target").getOrNull()?.let(::standbyName)

    private suspend fun writeBucket(bucket: String): Boolean {
        if (run("am set-standby-bucket $target $bucket").isFailure) return false
        val actual = readBucket()
        // 部分系统/应用可能返回 restricted 或 45（standbyName 均归一化为 restricted）
        return actual == bucket
    }

    /** 读取并快照原始 AppOps 与待机分组。 */
    suspend fun readOriginalState(): OriginalAppState {
        return OriginalAppState(
            runInBackground = readAppOp("RUN_IN_BACKGROUND"),
            runAnyInBackground = readAppOp("RUN_ANY_IN_BACKGROUND"),
            standbyBucket = readBucket()
        )
    }

    /**
     * 写入持久限制（并按 allowSync 调整 RUN_ANY_IN_BACKGROUND 与待机分组）。
     * 进程是否存活与该状态无关，绝不因进程存在或复活而回滚。
     */
    suspend fun applyPersistentRestrictions(
        entry: GuardEntry,
        recordedOriginal: OriginalAppState?,
        onRecordOriginal: (OriginalAppState) -> Unit
    ): GuardActionResult {
        val original = recordedOriginal ?: run {
            val snap = readOriginalState()
            if (snap.runInBackground == null && snap.runAnyInBackground == null && snap.standbyBucket == null) {
                return GuardActionResult(pkg, GuardOutcome.FAILED, "无法读取原始 AppOps / 待机分组状态")
            }
            onRecordOriginal(snap)
            snap
        }

        // 1. RUN_IN_BACKGROUND 始终设为 ignore
        if (!writeAppOp("RUN_IN_BACKGROUND", "ignore")) {
            return GuardActionResult(pkg, GuardOutcome.FAILED, "写入 RUN_IN_BACKGROUND=ignore 未通过回读")
        }

        if (entry.allowSync) {
            // 允许同步/推送：保留 RUN_ANY_IN_BACKGROUND 和待机分组为原值（或 default/active）
            val origAny = sanitizeAppOpMode(original.runAnyInBackground)
            val origBucket = sanitizeBucket(original.standbyBucket)
            val anyOk = writeAppOp("RUN_ANY_IN_BACKGROUND", origAny)
            val bucketOk = writeBucket(origBucket)
            return if (anyOk && bucketOk) {
                GuardActionResult(pkg, GuardOutcome.RESTRICTED, "已限制 RUN_IN_BACKGROUND（保留同步/推送）")
            } else {
                GuardActionResult(pkg, GuardOutcome.FAILED, "恢复同步例外状态未通过回读")
            }
        } else {
            // 完整黑域限制：RUN_ANY_IN_BACKGROUND=ignore + restricted 待机分组
            val anyOk = writeAppOp("RUN_ANY_IN_BACKGROUND", "ignore")
            val bucketOk = writeBucket("restricted")
            return when {
                anyOk && bucketOk -> GuardActionResult(
                    pkg,
                    GuardOutcome.RESTRICTED,
                    "已写入后台限制（AppOps ignore + restricted 分组）"
                )
                !anyOk -> GuardActionResult(pkg, GuardOutcome.FAILED, "写入 RUN_ANY_IN_BACKGROUND=ignore 未通过回读")
                else -> GuardActionResult(pkg, GuardOutcome.FAILED, "写入 restricted 待机分组未通过回读")
            }
        }
    }

    /**
     * 待机压制：立即触发 make-uid-idle + set-inactive true，使后台限制立即生效。
     */
    suspend fun applyStandby(): GuardActionResult {
        val idleRes = run("am make-uid-idle $target")
        val inactiveRes = run("am set-inactive $target true")
        if (idleRes.isFailure && inactiveRes.isFailure) {
            return GuardActionResult(pkg, GuardOutcome.FAILED, "执行 make-uid-idle 与 set-inactive 失败")
        }
        val actualInactive = run("am get-inactive $target").getOrNull()?.trim()
        val detail = buildString {
            append("已执行待机（make-uid-idle + inactive）")
            if (actualInactive != null && actualInactive.contains("Idle=true", ignoreCase = true)) {
                append("，已回读确认")
            }
        }
        return GuardActionResult(pkg, GuardOutcome.STOPPED, detail)
    }

    /**
     * 强停压制：执行 am force-stop，绝不回滚已写入的持久限制。
     * 若执行后进程立即被拉活，返回 RESTARTED_BY 而非 FAILED。
     */
    suspend fun applyForceStop(isProcessStillAlive: suspend () -> Boolean = { defaultIsProcessAlive() }): GuardActionResult {
        val stopRes = run("am force-stop $target")
        if (stopRes.isFailure) {
            return GuardActionResult(
                pkg,
                GuardOutcome.FAILED,
                "force-stop 执行失败：${stopRes.exceptionOrNull()?.message ?: "命令错误"}"
            )
        }
        val stillAlive = runCatching { isProcessStillAlive() }.getOrDefault(false)
        return if (!stillAlive) {
            GuardActionResult(pkg, GuardOutcome.STOPPED, "已强停，进程已退出")
        } else {
            GuardActionResult(
                pkg,
                GuardOutcome.RESTARTED_BY,
                "已执行强停，但进程很快被外部重新拉起（持久限制继续保持）"
            )
        }
    }

    /**
     * 移出名单或一键还原：将两项 AppOps、待机分组和 inactive 状态精确恢复至记录的原值。
     */
    suspend fun restoreOriginal(original: OriginalAppState?): GuardActionResult {
        val runInBgTarget = sanitizeAppOpMode(original?.runInBackground)
        val runAnyTarget = sanitizeAppOpMode(original?.runAnyInBackground)
        val bucketTarget = sanitizeBucket(original?.standbyBucket)

        val ok1 = writeAppOp("RUN_IN_BACKGROUND", runInBgTarget)
        val ok2 = writeAppOp("RUN_ANY_IN_BACKGROUND", runAnyTarget)
        val ok3 = writeBucket(bucketTarget)
        val ok4 = run("am set-inactive $target false").isSuccess
        val actualInactive = run("am get-inactive $target").getOrNull()?.trim()
        val inactiveVerified = ok4 && (actualInactive == null || actualInactive.contains("Idle=false", ignoreCase = true))

        return if (ok1 && ok2 && ok3 && inactiveVerified) {
            GuardActionResult(
                pkg,
                GuardOutcome.STOPPED,
                "已还原后台权限（$runInBgTarget/$runAnyTarget）与分组（$bucketTarget）"
            )
        } else {
            val missing = buildList {
                if (!ok1) add("RUN_IN_BACKGROUND")
                if (!ok2) add("RUN_ANY_IN_BACKGROUND")
                if (!ok3) add("待机分组")
                if (!inactiveVerified) add("活跃状态")
            }
            GuardActionResult(pkg, GuardOutcome.FAILED, "以下项还原未通过回读：${missing.joinToString("、")}")
        }
    }

    private suspend fun defaultIsProcessAlive(): Boolean {
        val ps = run("ps -A -o PID,RSS,NAME").getOrNull().orEmpty()
        if (!ps.contains("system_server")) return false
        return pkg in OmniGuardSafetyGuard.parseProcessRssKb(ps)
    }

    companion object {
        private val VALID_MODES = setOf("allow", "ignore", "deny", "default", "foreground")
        private val VALID_BUCKETS = setOf("active", "working_set", "frequent", "rare", "restricted")

        fun sanitizeAppOpMode(mode: String?): String =
            if (mode != null && mode in VALID_MODES) mode else "default"

        fun sanitizeBucket(bucket: String?): String =
            if (bucket != null && bucket in VALID_BUCKETS) bucket else "active"
    }
}

/**
 * 独立「应用冻结」工具（pm suspend / unsuspend / enable），与后台管理待机/强停完全解耦。
 */
internal class AppFreezeCommands(
    private val pkg: String,
    private val user: Int,
    private val run: suspend (String) -> Result<String>,
    private val status: () -> FreezeStatus?
) {
    init {
        require(user >= 0 && OmniGuardSafetyGuard.isValidPackageName(pkg))
    }

    private val target = "--user $user $pkg"

    suspend fun freeze(): GuardActionResult {
        val current = status() ?: return GuardActionResult(pkg, GuardOutcome.FAILED, "无法读取应用冻结状态")
        if (current.frozen) return GuardActionResult(pkg, GuardOutcome.RESTRICTED, "应用已处于冻结状态")
        val res = run("pm suspend $target")
        return if (res.isSuccess && status()?.suspended == true) {
            GuardActionResult(pkg, GuardOutcome.RESTRICTED, "已冻结（pm suspend 已核验）")
        } else {
            GuardActionResult(pkg, GuardOutcome.FAILED, "冻结命令未通过状态核验")
        }
    }

    suspend fun unfreeze(): GuardActionResult {
        val current = status() ?: return GuardActionResult(pkg, GuardOutcome.FAILED, "无法读取应用冻结状态")
        val unsuspendedOk = !current.suspended || run("pm unsuspend $target").isSuccess
        val enabledOk = !current.disabled || run("pm enable $target").isSuccess
        return if (unsuspendedOk && enabledOk && status()?.frozen == false) {
            GuardActionResult(pkg, GuardOutcome.STOPPED, "已解冻并恢复启用")
        } else {
            GuardActionResult(pkg, GuardOutcome.FAILED, "解冻未通过状态核验")
        }
    }
}
