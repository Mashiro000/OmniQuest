package com.omniquest.core.adb

import com.omniquest.core.model.AdbConnectionState
import com.omniquest.core.model.OptimizationProfile
import com.omniquest.core.model.QuestModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class QuestCommandGatewayTest {
    @Test
    fun shellPreservesOutputAndExitStatus() = runBlocking {
        val gateway = QuestCommandGateway(TestShellBackend())

        assertEquals("It's working\n", gateway.runShell("printf \"It's working\\n\"").getOrThrow())
        assertTrue(gateway.runShell("printf 'rejected'; exit 7").isFailure)
        assertEquals(7, gateway.commandLogs.value.first().exitCode)
        assertTrue(gateway.isConnected)
    }

    @Test
    fun shellWithoutCompletionMarkerFails() = runBlocking {
        val gateway = QuestCommandGateway(object : TestShellBackend() {
            override suspend fun executeShell(command: String, timeoutMs: Int) = Result.success("partial output")
        })

        assertTrue(gateway.runShell("true").isFailure)
        assertEquals(-1, gateway.commandLogs.value.first().exitCode)
    }

    @Test
    fun profileWithReadbackMismatchFails() = runBlocking {
        val gateway = QuestCommandGateway(object : TestShellBackend() {
            override suspend fun executeShell(command: String, timeoutMs: Int): Result<String> {
                val output = if ("getprop debug.oculus.refreshRate" in command) "72" else ""
                val marker = Regex("__OMNI_EXIT_[a-f0-9]+__").find(command)!!.value
                return Result.success("$output\n${marker}0\n")
            }
        })

        val profile = OptimizationProfile(id = "test", name = "Test", refreshRateHz = 90)
        val result = gateway.applyOptimizationProfile(profile, QuestModel.QUEST_3)

        assertFalse(result.success)
        assertEquals("72", result.verifiedProps["debug.oculus.refreshRate"])
    }

    private open class TestShellBackend : PrivilegedShellBackend {
        override val connectionState = MutableStateFlow(AdbConnectionState.CONNECTED)
        override val lastError = MutableStateFlow<String?>(null)
        override val isConnected = true

        override suspend fun connect(host: String, port: Int, timeoutMs: Int) = Result.success("")
        override suspend fun disconnect() = Unit

        override suspend fun executeShell(command: String, timeoutMs: Int): Result<String> = runCatching {
            val process = ProcessBuilder("sh", "-c", command).redirectErrorStream(true).start()
            val response = process.inputStream.bufferedReader().use { it.readText() }
            check(process.waitFor() == 0)
            response
        }
    }
}
