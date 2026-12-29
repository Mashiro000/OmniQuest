package com.omniquest.app.omniguard

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class GuardCommandsTest {
    private val pkg = "org.example.player"
    private val calls = mutableListOf<String>()
    private val modes = mutableMapOf<String, String>()
    private var baseline = emptyMap<String, String>()
    private var frozen = FreezeStatus(false, false)
    private var bucket = "active"
    private var idle = "false"
    private var safe = true
    private var badStop = false
    private var fail = ""

    private fun shell(command: String): Result<String> {
        calls += command
        if (fail.isNotBlank() && command.contains(fail)) return Result.failure(IllegalStateException())
        val args = command.split(" ")
        val last = args.last()
        val output = when {
            command.startsWith("cmd appops get") -> "$last: ${modes[last] ?: "default"}"
            command.startsWith("cmd appops set") -> { modes[args[args.size - 2]] = last; "" }
            command.startsWith("am set-standby-bucket") -> { bucket = last; "" }
            command.startsWith("am set-inactive") -> { idle = last; "" }
            command.startsWith("am get-inactive") -> "Idle=$idle"
            command.startsWith("am get-standby-bucket") -> bucket
            command.startsWith("pm suspend") -> { frozen = frozen.copy(suspended = true); "" }
            command.startsWith("pm unsuspend") -> { frozen = frozen.copy(suspended = false); "" }
            command.startsWith("pm enable") -> { frozen = frozen.copy(disabled = false); "" }
            command.startsWith("dumpsys package") -> "User 10: installed=true stopped=true"
            command.startsWith("ps ") -> "PID RSS NAME\n100 2000 system_server\n" + if (badStop) "201 9000 $pkg:audio" else ""
            command == "am force-stop --user 10 $pkg" -> ""
            else -> error(command)
        }
        return Result.success(output)
    }

    private fun execute(action: String) = runBlocking {
        GuardCommands(pkg, 10, ::shell, { frozen }, { safe }, baseline, { if (baseline.isEmpty()) baseline = it })
            .execute(action).outcome
    }

    @Test fun levelsAndCompleteRestoreReadBackBothAppOpsAndUserState() {
        modes["RUN_IN_BACKGROUND"] = "allow"
        assertEquals(GuardActionOutcome.VERIFIED, execute("standby"))
        assertEquals("rare", bucket)
        assertEquals("true", idle)
        assertEquals(GuardActionOutcome.VERIFIED, execute("restrict_bg"))
        assertEquals(2, modes.values.count { it == "ignore" })
        assertFalse(calls.any { "force-stop" in it })
        assertEquals(GuardActionOutcome.VERIFIED, execute("hibernate"))
        assertTrue(calls.contains("am force-stop --user 10 $pkg"))
        assertEquals(GuardActionOutcome.VERIFIED, execute("freeze"))
        assertTrue(frozen.suspended)
        frozen = frozen.copy(disabled = true)
        assertEquals(GuardActionOutcome.VERIFIED, execute("unfreeze"))
        assertFalse(frozen.frozen)
        assertEquals(GuardActionOutcome.VERIFIED, execute("restore_bg"))
        assertEquals("allow", modes["RUN_IN_BACKGROUND"])
        assertEquals("default", modes["RUN_ANY_IN_BACKGROUND"])
        assertEquals("active", bucket)
        assertEquals("false", idle)
    }

    @Test fun incompleteOrLateProtectedStopRollsBack() {
        safe = false
        assertEquals(GuardActionOutcome.FAILED, execute("hibernate"))
        assertFalse(calls.any { it.contains("force-stop") })
        assertTrue(modes.values.all { it == "default" })
        safe = true
        badStop = true
        assertEquals(GuardActionOutcome.FAILED, execute("hibernate"))
        assertTrue(modes.values.all { it == "default" })
    }

    @Test fun failedWriteOrMissingReadbackCannotClaimSuccess() {
        fail = "RUN_IN_BACKGROUND ignore"
        assertEquals(GuardActionOutcome.FAILED, execute("hibernate"))
        assertFalse(calls.any { "force-stop" in it })
        assertEquals("default", modes["RUN_ANY_IN_BACKGROUND"])
        fail = "get-standby-bucket"
        assertEquals(GuardActionOutcome.FAILED, execute("standby"))
        fail = "pm suspend"
        assertEquals(GuardActionOutcome.FAILED, execute("freeze"))
        assertNull(appOpMode("Permission Denial", "RUN_IN_BACKGROUND"))
        assertNull(appOpMode("RUN_ANY_IN_BACKGROUND: ignore", "RUN_IN_BACKGROUND"))
    }

    @Test fun presetsPreserveUserExceptions() {
        val cfg = OmniGuardConfig(userProtectedPackages = setOf(pkg))
        assertTrue(GuardPreset.PREVIEW.applyTo(cfg).dryRunOnly)
        val balanced = GuardPreset.BALANCED.applyTo(cfg)
        assertTrue(balanced.autoEnabled && !balanced.dryRunOnly)
        assertEquals(5, balanced.closeWindowDelaySeconds)
        assertEquals(10, balanced.autoStandbyMinutes)
        assertEquals(2, balanced.screenOffDelayMinutes)
        val gaming = GuardPreset.GAMING.applyTo(cfg)
        assertEquals(1, gaming.screenOffDelayMinutes)
        assertEquals(2000, gaming.lowMemThresholdMb)
        assertTrue(gaming.gamingSweep && pkg in gaming.userProtectedPackages)
    }

    @Test fun dynamicRolesAndStaticVpnRemainProtected() {
        fun reason(dynamic: DynamicProtectionSnapshot = DynamicProtectionSnapshot(), ime: Boolean = false,
                   a11y: Boolean = false, vpn: Boolean = false) =
            OmniGuardSafetyGuard.evaluateProtection(pkg, "org.test.self",
                if (ime) setOf(pkg) else emptySet(), if (a11y) setOf(pkg) else emptySet(),
                if (vpn) setOf(pkg) else emptySet(), setOf(pkg), emptySet(), dynamic)
        assertTrue(OmniGuardSafetyGuard.isHardProtectedSystemPackage("com.android.random", "x"))
        assertEquals(GuardProtectionReason.ACTIVE_IME, reason(ime = true))
        assertEquals(GuardProtectionReason.ACTIVE_A11Y, reason(a11y = true))
        assertTrue(reason(vpn = true).isHardLock)
        assertEquals(GuardProtectionReason.ACTIVE_CAST_RECORD,
            reason(DynamicProtectionSnapshot(activeCastOrRecordPackages = setOf(pkg))))
        assertEquals(setOf(pkg), projectionOwners("Media Projection: ($pkg, uid=10012)"))
        assertEquals(setOf(10012), playingAudioUids("piid:33 u/pid:10012/213 state:started"))
        assertNull(projectionOwners("Permission Denial"))
        assertNull(playingAudioUids("state:started"))
    }
}
