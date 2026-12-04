package com.omniquest.core.adb

import com.omniquest.core.model.AdbConnectionState
import kotlinx.coroutines.flow.StateFlow

/** User-authorized shell transport used by the system command gateway. */
interface PrivilegedShellBackend {
    val connectionState: StateFlow<AdbConnectionState>
    val lastError: StateFlow<String?>
    val isConnected: Boolean

    suspend fun connect(host: String = "127.0.0.1", port: Int = 5555, timeoutMs: Int = 5000): Result<String>
    suspend fun disconnect()
    suspend fun executeShell(command: String, timeoutMs: Int = 15000): Result<String>
}
