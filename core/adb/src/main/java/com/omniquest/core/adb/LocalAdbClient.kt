package com.omniquest.core.adb

import com.omniquest.core.model.AdbConnectionState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.Job
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.net.InetSocketAddress
import java.net.Socket
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.atomic.AtomicInteger

/**
 * Pure Kotlin local wireless ADB protocol client (no external adb binary required).
 * Connects directly to Quest's adbd TCP socket (e.g., 127.0.0.1:5555).
 */
class LocalAdbClient(keyDir: File) : PrivilegedShellBackend {
    private class AuthorizationRequiredException : IllegalStateException("本机 ADB 需重新授权")

    companion object {
        private const val A_CNXN = 0x4e584e43
        private const val A_AUTH = 0x48545541
        private const val A_OPEN = 0x4e45504f
        private const val A_OKAY = 0x59414b4f
        private const val A_CLSE = 0x45534c43
        private const val A_WRTE = 0x45545257

        private const val A_VERSION = 0x01000000
        private const val MAX_DATA = 256 * 1024

        private const val AUTH_TOKEN = 1
        private const val AUTH_SIGNATURE = 2
        private const val AUTH_RSAPUBLICKEY = 3
    }

    private val crypto = AdbCrypto(keyDir)
    private val ioMutex = Mutex()
    private val localIdGen = AtomicInteger(1)

    private var socket: Socket? = null
    private var input: DataInputStream? = null
    private var output: DataOutputStream? = null
    private var connectedHost: String = "127.0.0.1"
    private var connectedPort: Int = 5555

    private val _connectionState = MutableStateFlow(AdbConnectionState.DISCONNECTED)
    override val connectionState: StateFlow<AdbConnectionState> = _connectionState.asStateFlow()

    private val _lastError = MutableStateFlow<String?>(null)
    override val lastError: StateFlow<String?> = _lastError.asStateFlow()

    override val isConnected: Boolean
        get() = _connectionState.value == AdbConnectionState.CONNECTED && socket?.isConnected == true && socket?.isClosed == false

    override suspend fun connect(host: String, port: Int, timeoutMs: Int): Result<String> =
        connectInternal(host, port, timeoutMs, allowPrompt = true)

    suspend fun restoreLocal(port: Int): Result<String> =
        connectInternal("127.0.0.1", port, 2500, allowPrompt = false)

    val localPort: Int? get() = connectedPort.takeIf { isLocalConnection }

    private suspend fun connectInternal(host: String, port: Int, timeoutMs: Int, allowPrompt: Boolean): Result<String> =
        withContext(Dispatchers.IO) {
            ioMutex.withLock {
                if (!allowPrompt && isConnected) return@withLock if (isLocalConnection)
                    Result.success("connected") else Result.failure(IllegalStateException("正在使用其他 ADB 连接"))
                disconnectInternal()
                connectedHost = host
                connectedPort = port
                _connectionState.value = AdbConnectionState.CONNECTING
                _lastError.value = null
                try {
                    closingConnectionOnCancellation {
                        val s = Socket()
                        socket = s
                        s.tcpNoDelay = true
                        s.connect(InetSocketAddress(host, port), timeoutMs)
                        s.soTimeout = if (allowPrompt) 15000 else timeoutMs
                        input = DataInputStream(s.getInputStream())
                        output = DataOutputStream(s.getOutputStream())

                        sendPacket(A_CNXN, A_VERSION, MAX_DATA, "host::features=shell_v2,cmd\u0000".toByteArray())

                        var sentSignature = false
                        while (true) {
                            val pkt = readPacket()
                            when (pkt.command) {
                                A_CNXN -> {
                                    _connectionState.value = AdbConnectionState.CONNECTED
                                    return@closingConnectionOnCancellation Result.success(String(pkt.data, Charsets.UTF_8).trimEnd('\u0000'))
                                }
                                A_AUTH -> {
                                    if (pkt.arg0 == AUTH_TOKEN) {
                                        if (!sentSignature) {
                                            sentSignature = true
                                            val sig = crypto.signToken(pkt.data)
                                            sendPacket(A_AUTH, AUTH_SIGNATURE, 0, sig)
                                        } else {
                                            _connectionState.value = AdbConnectionState.UNAUTHORIZED
                                            if (!allowPrompt) throw AuthorizationRequiredException()
                                            val pubPayload = crypto.getAdbPublicKeyPayload()
                                            sendPacket(A_AUTH, AUTH_RSAPUBLICKEY, 0, pubPayload)
                                        }
                                    }
                                }
                                else -> {
                                    throw IllegalStateException("Unexpected ADB handshake packet: 0x${pkt.command.toString(16)}")
                                }
                            }
                        }
                        @Suppress("UNREACHABLE_CODE")
                        Result.failure(IllegalStateException("Handshake exited"))
                    }
                } catch (e: CancellationException) {
                    disconnectInternal()
                    _lastError.value = "ADB 连接已取消"
                    _connectionState.value = AdbConnectionState.DISCONNECTED
                    throw e
                } catch (e: Exception) {
                    disconnectInternal()
                    if (!currentCoroutineContext().isActive) {
                        _lastError.value = "ADB 连接已取消"
                        _connectionState.value = AdbConnectionState.DISCONNECTED
                        throw CancellationException("ADB 连接已取消", e)
                    }
                    val msg = e.message ?: e.javaClass.simpleName
                    _lastError.value = msg
                    // A connect/handshake timeout is not an authorization decision.
                    _connectionState.value = if (e is AuthorizationRequiredException) {
                        AdbConnectionState.UNAUTHORIZED
                    } else {
                        AdbConnectionState.ERROR
                    }
                    Result.failure(e)
                }
            }
        }

    override suspend fun disconnect() = withContext(Dispatchers.IO) {
        ioMutex.withLock {
            disconnectInternal()
            _connectionState.value = AdbConnectionState.DISCONNECTED
        }
    }

    @Synchronized
    private fun disconnectInternal() {
        runCatching { input?.close() }
        runCatching { output?.close() }
        runCatching { socket?.close() }
        input = null
        output = null
        socket = null
    }

    override suspend fun executeShell(command: String, timeoutMs: Int): Result<String> =
        executeShell(command, timeoutMs, localOnly = false)

    suspend fun executeLocalShell(command: String, timeoutMs: Int): Result<String> =
        executeShell(command, timeoutMs, localOnly = true)

    private suspend fun executeShell(command: String, timeoutMs: Int, localOnly: Boolean): Result<String> =
        withContext(Dispatchers.IO) {
            ioMutex.withLock {
                if (!isConnected) {
                    return@withLock Result.failure(IllegalStateException("ADB 未连接，请先在 ADB 设置中开启无线调试并连接"))
                }
                if (localOnly && !isLocalConnection) {
                    return@withLock Result.failure(IllegalStateException("该操作需要已授权的本机 ADB 连接"))
                }
                try {
                    closingConnectionOnCancellation {
                        socket?.soTimeout = timeoutMs
                        val localId = localIdGen.getAndIncrement()
                        val dest = "shell:$command\u0000".toByteArray(Charsets.UTF_8)
                        sendPacket(A_OPEN, localId, 0, dest)

                        var remoteId = 0
                        val outBuf = ByteArrayOutputStream()
                        while (true) {
                            val pkt = readPacket()
                            when (pkt.command) {
                                A_OKAY -> {
                                    if (pkt.arg1 == localId) {
                                        remoteId = pkt.arg0
                                    }
                                }
                                A_WRTE -> {
                                    if (pkt.arg1 == localId) {
                                        remoteId = pkt.arg0
                                        if (pkt.data.isNotEmpty()) {
                                            outBuf.write(pkt.data)
                                        }
                                        sendPacket(A_OKAY, localId, remoteId, ByteArray(0))
                                    }
                                }
                                A_CLSE -> {
                                    if (pkt.arg1 == localId || (remoteId != 0 && pkt.arg0 == remoteId)) {
                                        if (remoteId != 0) {
                                            runCatching { sendPacket(A_CLSE, localId, remoteId, ByteArray(0)) }
                                        }
                                        break
                                    }
                                }
                            }
                        }
                        Result.success(outBuf.toString(Charsets.UTF_8.name()))
                    }
                } catch (e: CancellationException) {
                    disconnectInternal()
                    _connectionState.value = AdbConnectionState.DISCONNECTED
                    _lastError.value = "ADB 操作已取消"
                    throw e
                } catch (e: Exception) {
                    disconnectInternal()
                    _connectionState.value = AdbConnectionState.DISCONNECTED
                    if (!currentCoroutineContext().isActive) {
                        _lastError.value = "ADB 操作已取消"
                        throw CancellationException("ADB 操作已取消", e)
                    }
                    _lastError.value = e.message
                    Result.failure(e)
                }
            }
        }

    val isLocalConnection: Boolean
        get() = isConnected && socket?.inetAddress?.isLoopbackAddress == true

    suspend fun reconnectIfNeeded(): Boolean {
        if (isConnected) return true
        return connect(connectedHost, connectedPort).isSuccess
    }

    private data class AdbPacket(
        val command: Int,
        val arg0: Int,
        val arg1: Int,
        val data: ByteArray
    )

    private fun sendPacket(command: Int, arg0: Int, arg1: Int, data: ByteArray) {
        val out = output ?: throw IllegalStateException("ADB output stream closed")
        val header = ByteBuffer.allocate(24).order(ByteOrder.LITTLE_ENDIAN)
        header.putInt(command)
        header.putInt(arg0)
        header.putInt(arg1)
        header.putInt(data.size)
        header.putInt(checksum(data))
        header.putInt(command xor -1)
        out.write(header.array())
        if (data.isNotEmpty()) {
            out.write(data)
        }
        out.flush()
    }

    private fun readPacket(): AdbPacket {
        val inp = input ?: throw IllegalStateException("ADB input stream closed")
        val headerBytes = ByteArray(24)
        inp.readFully(headerBytes)
        val header = ByteBuffer.wrap(headerBytes).order(ByteOrder.LITTLE_ENDIAN)
        val cmd = header.int
        val arg0 = header.int
        val arg1 = header.int
        val dataLen = header.int
        header.int // checksum
        header.int // magic
        check(dataLen in 0..MAX_DATA) { "ADB 数据包长度无效: $dataLen" }
        val data = if (dataLen > 0) {
            ByteArray(dataLen).also { inp.readFully(it) }
        } else {
            ByteArray(0)
        }
        return AdbPacket(cmd, arg0, arg1, data)
    }

    /**
     * Socket reads cannot observe coroutine cancellation on their own. A sibling watcher closes
     * the socket when the caller is cancelled; normal completion only stops the watcher.
     */
    private suspend fun <T> closingConnectionOnCancellation(block: () -> T): T = coroutineScope {
        var cleanup = false
        val parent = currentCoroutineContext()[Job]
        val watcher = launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                awaitCancellation()
            } finally {
                if (!cleanup && parent?.isCancelled == true) disconnectInternal()
            }
        }
        try {
            block()
        } finally {
            cleanup = true
            withContext(NonCancellable) { watcher.cancelAndJoin() }
            if (parent?.isCancelled == true) disconnectInternal()
        }
    }

    private fun checksum(data: ByteArray): Int {
        var sum = 0
        for (b in data) {
            sum += (b.toInt() and 0xFF)
        }
        return sum
    }
}
