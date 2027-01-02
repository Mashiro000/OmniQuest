package com.omniquest.app.omniguard

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class GuardCommandsTest {
    private val pkg = "org.example.player"
    private val calls = mutableListOf<String>()
    private val modes = mutableMapOf<String, String>()
    private var bucket = "active"
    private var idle = "false"
    private var processAlive = false
    private var failMatch = ""
    private var frozen = FreezeStatus(false, false)

    private fun shell(command: String): Result<String> {
        calls += command
        if (failMatch.isNotBlank() && command.contains(failMatch)) {
            return Result.failure(IllegalStateException("simulated failure: $command"))
        }
        val args = command.split(" ")
        val last = args.last()
        val output = when {
            command.startsWith("cmd appops get") -> "$last: ${modes[last] ?: "default"}"
            command.startsWith("cmd appops set") -> {
                modes[args[args.size - 2]] = last
                ""
            }
            command.startsWith("am set-standby-bucket") -> {
                bucket = last
                ""
            }
            command.startsWith("am get-standby-bucket") -> bucket
            command.startsWith("am make-uid-idle") -> ""
            command.startsWith("am set-inactive") -> {
                idle = last
                ""
            }
            command.startsWith("am get-inactive") -> "Idle=$idle"
            command == "am force-stop --user 10 $pkg" -> ""
            command.startsWith("ps ") -> "PID RSS NAME\n100 2000 system_server\n" +
                if (processAlive) "201 9000 $pkg:service" else ""
            command.startsWith("pm suspend") -> {
                frozen = frozen.copy(suspended = true)
                ""
            }
            command.startsWith("pm unsuspend") -> {
                frozen = frozen.copy(suspended = false)
                ""
            }
            command.startsWith("pm enable") -> {
                frozen = frozen.copy(disabled = false)
                ""
            }
            else -> error("unexpected shell command: $command")
        }
        return Result.success(output)
    }

    private fun commands() = GuardCommands(pkg, 10, ::shell)

    @Test
    fun persistentRestrictionsWriteReadbackAndRestoreExactOriginals() = runBlocking {
        modes["RUN_IN_BACKGROUND"] = "allow"
        modes["RUN_ANY_IN_BACKGROUND"] = "default"
        bucket = "working_set"

        var recorded: OriginalAppState? = null
        val restrictRes = commands().applyPersistentRestrictions(
            entry = GuardEntry(mode = GuardMode.FORCE_STOP, allowSync = false),
            recordedOriginal = null,
            onRecordOriginal = { recorded = it }
        )
        assertEquals(GuardOutcome.RESTRICTED, restrictRes.outcome)
        assertEquals(OriginalAppState("allow", "default", "working_set"), recorded)
        assertEquals("ignore", modes["RUN_IN_BACKGROUND"])
        assertEquals("ignore", modes["RUN_ANY_IN_BACKGROUND"])
        assertEquals("restricted", bucket)

        // Standby calls make-uid-idle + set-inactive true
        val standbyRes = commands().applyStandby()
        assertEquals(GuardOutcome.STOPPED, standbyRes.outcome)
        assertTrue(calls.contains("am make-uid-idle --user 10 $pkg"))
        assertTrue(calls.contains("am set-inactive --user 10 $pkg true"))
        assertEquals("true", idle)

        // Restore brings back exact recorded original values
        val restoreRes = commands().restoreOriginal(recorded)
        assertEquals(GuardOutcome.STOPPED, restoreRes.outcome)
        assertEquals("allow", modes["RUN_IN_BACKGROUND"])
        assertEquals("default", modes["RUN_ANY_IN_BACKGROUND"])
        assertEquals("working_set", bucket)
        assertEquals("false", idle)
    }

    @Test
    fun forceStopProcessRespawnNeverRollsBackAppOpsAndReturnsRestartedBy() = runBlocking {
        modes["RUN_IN_BACKGROUND"] = "allow"
        modes["RUN_ANY_IN_BACKGROUND"] = "allow"
        bucket = "active"

        val restrictRes = commands().applyPersistentRestrictions(
            entry = GuardEntry(mode = GuardMode.FORCE_STOP, allowSync = false),
            recordedOriginal = null,
            onRecordOriginal = {}
        )
        assertEquals(GuardOutcome.RESTRICTED, restrictRes.outcome)

        // Process immediately respawns after force-stop
        processAlive = true
        val stopRes = commands().applyForceStop()
        assertEquals(GuardOutcome.RESTARTED_BY, stopRes.outcome)

        // CRITICAL Brevent invariant: persistent AppOps and restricted bucket MUST remain intact!
        assertEquals("ignore", modes["RUN_IN_BACKGROUND"])
        assertEquals("ignore", modes["RUN_ANY_IN_BACKGROUND"])
        assertEquals("restricted", bucket)

        // When process stays dead -> STOPPED
        processAlive = false
        assertEquals(GuardOutcome.STOPPED, commands().applyForceStop().outcome)
    }

    @Test
    fun allowSyncRestrictsOnlyRunInBackgroundAndPreservesRunAnyAndBucket() = runBlocking {
        modes["RUN_IN_BACKGROUND"] = "allow"
        modes["RUN_ANY_IN_BACKGROUND"] = "allow"
        bucket = "frequent"
        var recorded: OriginalAppState? = null

        val res = commands().applyPersistentRestrictions(
            entry = GuardEntry(mode = GuardMode.STANDBY, allowSync = true),
            recordedOriginal = null,
            onRecordOriginal = { recorded = it }
        )
        assertEquals(GuardOutcome.RESTRICTED, res.outcome)
        assertEquals("ignore", modes["RUN_IN_BACKGROUND"])
        assertEquals("allow", modes["RUN_ANY_IN_BACKGROUND"])
        assertEquals("frequent", bucket)
        assertNotNull(recorded)
    }

    @Test
    fun commandErrorReturnsFailedAndMissingReadbackIsDetected() = runBlocking {
        failMatch = "am force-stop"
        assertEquals(GuardOutcome.FAILED, commands().applyForceStop().outcome)

        failMatch = "RUN_IN_BACKGROUND ignore"
        val res = commands().applyPersistentRestrictions(
            entry = GuardEntry(mode = GuardMode.FORCE_STOP),
            recordedOriginal = OriginalAppState("allow", "allow", "active"),
            onRecordOriginal = {}
        )
        assertEquals(GuardOutcome.FAILED, res.outcome)

        assertNull(appOpMode("Permission Denial", "RUN_IN_BACKGROUND"))
        assertNull(appOpMode("RUN_ANY_IN_BACKGROUND: ignore", "RUN_IN_BACKGROUND"))
        assertEquals("restricted", standbyName("45"))
        assertEquals("restricted", standbyName("Bucket: restricted"))
    }

    @Test
    fun independentFreezeToolWorksSeparatelyFromBackgroundModes() = runBlocking {
        val freezeCmd = AppFreezeCommands(pkg, 10, ::shell) { frozen }
        assertEquals(GuardOutcome.RESTRICTED, freezeCmd.freeze().outcome)
        assertTrue(frozen.suspended)

        frozen = frozen.copy(disabled = true)
        assertEquals(GuardOutcome.STOPPED, freezeCmd.unfreeze().outcome)
        assertFalse(frozen.frozen)
    }
}
