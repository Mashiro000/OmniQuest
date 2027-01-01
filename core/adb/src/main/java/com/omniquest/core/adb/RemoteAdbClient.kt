package com.omniquest.core.adb

import com.omniquest.core.model.AdbConnectionState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.Socket
import java.nio.ByteBuffer
import java.nio.ByteOrder
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/**
 * Full multiplexed pure-Kotlin ADB TCP/IP client for connecting from Meta Quest to a remote Android phone
 * (or Android emulator) without any external `adb` binary.
 *
 * Supports:
 * - Concurrent multiplexed ADB streams (video, audio, control, shell, sync) over one TCP connection
 * - `localabstract:<name>` tunneling directly for `scrcpy-server` (`tunnel_forward=true`)
 * - ADB `sync:` protocol for pushing `scrcpy-server.jar` and bidirectional file transfer
 * - `tcpip:5555` port pinning for fast automatic reconnection
 */
class RemoteAdbClient(
    keyDir: File,
    private val sslContextProvider: (() -> SSLContext)? = null
) : Closeable {
    companion object {
        private const val A_CNXN = 0x4e584e43
        private const val A_AUTH = 0x48545541
        private const val A_STLS = 0x534c5453
        private const val A_OPEN = 0x4e45504f
        private const val A_OKAY = 0x59414b4f
        private const val A_CLSE = 0x45534c43
        private const val A_WRTE = 0x45545257

        private const val A_VERSION = 0x01000001
        private const val A_VERSION_SKIP_CHECKSUM = 0x01000001
        private const val A_STLS_VERSION = 0x01000000
        private const val MAX_DATA = 1024 * 1024

        private const val AUTH_TOKEN = 1
        private const val AUTH_SIGNATURE = 2
        private const val AUTH_RSAPUBLICKEY = 3

        private val EOF_SENTINEL = ByteArray(0)
    }

    private val crypto = AdbCrypto(keyDir)
    private val writeLock = ReentrantLock()
    private val connectLock = ReentrantLock()
    private val localIdGen = AtomicInteger(1)

    @Volatile private var socket: Socket? = null
    val transportIdentity: Any? get() = socket
    val localAddress: String? get() = socket?.localAddress?.hostAddress
    val peerAddress: String? get() = socket?.inetAddress?.hostAddress
    @Volatile private var input: DataInputStream? = null
    @Volatile private var output: DataOutputStream? = null
    @Volatile private var readerThread: Thread? = null
    @Volatile private var maxPayload: Int = MAX_DATA
    @Volatile private var skipChecksum: Boolean = false
    @Volatile var connectedHost: String = ""
        private set
    @Volatile var connectedPort: Int = 5555
        private set
    @Volatile var deviceBanner: String = ""
        private set

    private val streams = ConcurrentHashMap<Int, AdbStream>()
    private val pendingOpens = ConcurrentHashMap<Int, CompletableDeferred<Int>>()

    private val _connectionState = MutableStateFlow(AdbConnectionState.DISCONNECTED)
    val connectionState: StateFlow<AdbConnectionState> = _connectionState.asStateFlow()

    private val _lastError = MutableStateFlow<String?>(null)
    val lastError: StateFlow<String?> = _lastError.asStateFlow()

    val isConnected: Boolean
        get() = _connectionState.value == AdbConnectionState.CONNECTED &&
            socket?.isConnected == true && socket?.isClosed == false

    suspend fun connect(host: String, port: Int, timeoutMs: Int = 8000, pairedSigner: ((ByteArray) -> ByteArray)? = null): Result<String> =
        withContext(Dispatchers.IO) {
            connectLock.withLock {
                connectInternalLocked(host, port, timeoutMs, pairedSigner)
            }
        }

    private fun connectInternalLocked(host: String, port: Int, timeoutMs: Int, pairedSigner: ((ByteArray) -> ByteArray)?): Result<String> {
        disconnectInternal()
        connectedHost = host
        connectedPort = port
        _connectionState.value = AdbConnectionState.CONNECTING
        _lastError.value = null
        try {
            val s = Socket(Proxy.NO_PROXY)
            s.tcpNoDelay = true
            s.receiveBufferSize = 2 * 1024 * 1024
            s.sendBufferSize = 512 * 1024
            s.connect(InetSocketAddress(host, port), timeoutMs)
            s.soTimeout = 20_000
            socket = s
            var activeSocket: Socket = s
            // IMPORTANT: Keep handshake streams UNBUFFERED so BufferedInputStream never pre-reads bytes
            // needed by SSLSocket.startHandshake() during Android 11+ A_STLS TLS 1.3 upgrade!
            var dis = DataInputStream(s.getInputStream())
            var dos = DataOutputStream(s.getOutputStream())
            input = dis
            output = dos
            skipChecksum = false

            sendPacket(A_CNXN, A_VERSION, MAX_DATA, "host::features=shell_v2,cmd\u0000".toByteArray())

            var sentSignature = false
            while (true) {
                val pkt = readPacket(dis)
                when (pkt.command) {
                    A_STLS -> {
                        val sslCtx = sslContextProvider?.invoke()
                            ?: throw IOException("当前端口需要 Android 11+ 无线调试 TLS 握手，请先使用 6 位配对码配对设备")
                        // Reply A_STLS and upgrade the live TCP socket to TLS 1.3 (Android 11+ Wireless Debugging)
                        sendPacket(A_STLS, A_STLS_VERSION, 0, ByteArray(0))
                        try {
                            val tls = sslCtx.socketFactory.createSocket(activeSocket, host, port, true) as SSLSocket
                            tls.soTimeout = 12_000
                            tls.startHandshake()
                            activeSocket = tls
                            socket = tls
                            dis = DataInputStream(tls.inputStream)
                            dos = DataOutputStream(tls.outputStream)
                            input = dis
                            output = dos
                        } catch (e: Exception) {
                            throw IOException("无线调试 TLS 验证未通过：该手机尚未与本机配对，请先点击「配对码配对」输入手机上的 6 位无线配对码", e)
                        }
                    }
                    A_CNXN -> {
                        skipChecksum = pkt.arg0 >= A_VERSION_SKIP_CHECKSUM
                        maxPayload = pkt.arg1.coerceIn(4096, MAX_DATA)
                        deviceBanner = String(pkt.data, Charsets.UTF_8).trimEnd('\u0000')
                        activeSocket.soTimeout = 0 // switch to blocking demux loop
                        // Now that handshake/TLS upgrade is complete, wrap in large buffers for 60fps streaming!
                        val bufferedDis = DataInputStream(BufferedInputStream(activeSocket.getInputStream(), 512 * 1024))
                        val bufferedDos = DataOutputStream(BufferedOutputStream(activeSocket.getOutputStream(), 64 * 1024))
                        input = bufferedDis
                        output = bufferedDos
                        _connectionState.value = AdbConnectionState.CONNECTED
                        startReaderLoop(bufferedDis)
                        return Result.success(deviceBanner)
                    }
                    A_AUTH -> {
                        if (pkt.arg0 == AUTH_TOKEN) {
                            if (!sentSignature) {
                                sentSignature = true
                                if (pkt.data.size != 20) throw IOException("无效的 ADB 认证请求")
                                sendPacket(A_AUTH, AUTH_SIGNATURE, 0, pairedSigner?.invoke(pkt.data) ?: crypto.signToken(pkt.data))
                            } else {
                                if (pairedSigner != null) throw IOException("手机未接受配对身份，请使用无线调试首页的连接端口")
                                _connectionState.value = AdbConnectionState.UNAUTHORIZED
                                sendPacket(A_AUTH, AUTH_RSAPUBLICKEY, 0, crypto.getAdbPublicKeyPayload())
                            }
                        }
                    }
                    else -> {
                        val msg = "ADB 握手收到未知包: 0x${pkt.command.toString(16)}"
                        _lastError.value = msg
                        _connectionState.value = AdbConnectionState.ERROR
                        disconnectInternal()
                        return Result.failure(IOException(msg))
                    }
                }
            }
        } catch (e: Exception) {
            val msg = e.message ?: "无法连接到 $host:$port"
            _lastError.value = msg
            _connectionState.value = AdbConnectionState.ERROR
            disconnectInternal()
            return Result.failure(IOException(msg, e))
        }
    }

    fun disconnect() {
        connectLock.withLock {
            disconnectInternal()
            _connectionState.value = AdbConnectionState.DISCONNECTED
        }
    }

    override fun close() = disconnect()

    private fun disconnectInternal() {
        runCatching { socket?.close() }
        socket = null
        input = null
        output = null
        readerThread?.interrupt()
        readerThread = null
        pendingOpens.values.forEach { it.completeExceptionally(IOException("ADB connection closed")) }
        pendingOpens.clear()
        streams.values.forEach { it.markRemoteClosed() }
        streams.clear()
    }

    private fun startReaderLoop(dis: DataInputStream) {
        val t = Thread({
            try {
                while (!Thread.currentThread().isInterrupted) {
                    val pkt = readPacket(dis)
                    when (pkt.command) {
                        A_OKAY -> {
                            val localId = pkt.arg1
                            val remoteId = pkt.arg0
                            val deferred = pendingOpens.remove(localId)
                            if (deferred != null) {
                                deferred.complete(remoteId)
                            } else {
                                val stream = streams[localId]
                                if (stream != null) stream.onRemoteOkay()
                                else if (remoteId != 0) runCatching { sendPacket(A_CLSE, localId, remoteId, ByteArray(0)) }
                            }
                        }
                        A_WRTE -> {
                            val localId = pkt.arg1
                            val remoteId = pkt.arg0
                            val stream = streams[localId]
                            if (stream != null) {
                                stream.enqueueIncoming(pkt.data)
                                // Backpressure only sync transfers. Never block the shared scrcpy reader.
                                if (!stream.deferAck || pkt.data.isEmpty()) {
                                    runCatching { sendPacket(A_OKAY, localId, remoteId, ByteArray(0)) }
                                }
                            } else {
                                runCatching { sendPacket(A_CLSE, localId, remoteId, ByteArray(0)) }
                            }
                        }
                        A_CLSE -> {
                            val localId = pkt.arg1
                            val remoteId = pkt.arg0
                            pendingOpens.remove(localId)?.completeExceptionally(
                                IOException("ADB stream refused (CLSE)")
                            )
                            val stream = streams.remove(localId)
                            if (stream != null) {
                                stream.markRemoteClosed()
                                runCatching { sendPacket(A_CLSE, localId, remoteId, ByteArray(0)) }
                            }
                        }
                    }
                }
            } catch (_: Exception) {
                if (_connectionState.value == AdbConnectionState.CONNECTED) {
                    _connectionState.value = AdbConnectionState.DISCONNECTED
                }
            } finally {
                pendingOpens.values.forEach { it.completeExceptionally(IOException("ADB disconnected")) }
                pendingOpens.clear()
                streams.values.forEach { it.markRemoteClosed() }
                streams.clear()
            }
        }, "OmniLink-AdbDemux")
        t.isDaemon = true
        t.priority = Thread.MAX_PRIORITY
        t.start()
        readerThread = t
    }

    /**
     * Opens a multiplexed ADB stream (e.g., `shell:ls`, `localabstract:scrcpy_12345678`, `sync:`, `tcpip:5555`).
     */
    suspend fun openStream(destination: String, timeoutMs: Long = 10_000L): AdbStream =
        withContext(Dispatchers.IO) {
            if (!isConnected) throw IOException("远端手机未连接")
            val localId = localIdGen.getAndIncrement()
            val deferred = CompletableDeferred<Int>()
            val stream = AdbStream(this@RemoteAdbClient, localId, destination == "sync:")
            streams[localId] = stream
            pendingOpens[localId] = deferred
            try {
                sendPacket(A_OPEN, localId, 0, "$destination\u0000".toByteArray(Charsets.UTF_8))
                val remoteId = withTimeoutOrNull(timeoutMs) { deferred.await() }
                    ?: throw IOException("ADB 通道打开超时")
                stream.attachRemoteId(remoteId)
                stream
            } catch (e: Exception) {
                pendingOpens.remove(localId)
                streams.remove(localId)
                stream.markRemoteClosed()
                if (e is CancellationException) throw e
                throw IOException("打开 ADB 通道失败: ${e.message}", e)
            }
        }

    suspend fun openLocalAbstract(socketName: String, timeoutMs: Long = 8_000L): AdbStream =
        openStream("localabstract:$socketName", timeoutMs)

    suspend fun execShell(command: String, timeoutMs: Long = 15_000L): Result<String> =
        try {
            withTimeoutOrNull(timeoutMs) {
                openStream("shell:$command", timeoutMs).use { stream ->
                    runInterruptible(Dispatchers.IO) {
                        val out = ByteArrayOutputStream()
                        stream.inputStream.copyTo(out)
                        Result.success(out.toString("UTF-8"))
                    }
                }
            } ?: Result.failure(IOException("ADB 命令读取超时"))
        } catch (e: CancellationException) {
            throw e
        } catch (e: IOException) {
            Result.failure(e)
        }

    /**
     * Pins remote adbd to a fixed TCP port (default 5555) so future reconnects don't suffer random ports.
     */
    suspend fun enableTcpIpPort(port: Int = 5555): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            openStream("tcpip:$port", 6_000L).use { stream ->
                stream.inputStream.readBytes().toString(Charsets.UTF_8).trim()
            }
        }
    }

    /**
     * Pushes a stream to a remote path using the native ADB `sync:` protocol (`SEND` / `DATA` / `DONE`).
     */
    suspend fun pushBytes(
        data: ByteArray,
        remotePath: String,
        mode: Int = 0b110100100 // 0644
    ) = pushFileFromStream(data.inputStream(), remotePath, mode)

    suspend fun pushFileFromStream(
        source: InputStream, remotePath: String, mode: Int = 420, progress: (Long) -> Unit = {}
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            openStream("sync:", 10_000L).use { stream ->
                runInterruptible {
                    val os = stream.outputStream
                    val isStream = DataInputStream(stream.inputStream)

                    val spec = "$remotePath,$mode".toByteArray(Charsets.UTF_8)
                    os.write(buildSyncHeader("SEND", spec.size))
                    os.write(spec)

                    val chunkMax = 64 * 1024
                    val data = ByteArray(chunkMax)
                    while (true) {
                        val len = source.read(data)
                        if (len < 0) break
                        os.write(buildSyncHeader("DATA", len))
                        os.write(data, 0, len)
                        progress(len.toLong())
                    }

                    val mtime = (System.currentTimeMillis() / 1000L).toInt()
                    os.write(buildSyncHeader("DONE", mtime))
                    os.flush()

                    val respId = ByteArray(4)
                    isStream.readFully(respId)
                    val status = String(respId, Charsets.US_ASCII)
                    val lenBytes = ByteArray(4)
                    isStream.readFully(lenBytes)
                    val msgLen = ByteBuffer.wrap(lenBytes).order(ByteOrder.LITTLE_ENDIAN).int
                    if (status != "OKAY") {
                        val err = if (msgLen in 1..4096) {
                            ByteArray(msgLen).also { isStream.readFully(it) }.toString(Charsets.UTF_8)
                        } else ""
                        throw IOException("ADB sync push failed ($status): $err")
                    }
                }
            }
        }.onFailure { if (it is CancellationException) throw it }
    }

    /**
     * Pulls a file from the remote phone using the native ADB `sync:` protocol (`RECV`).
     */
    suspend fun pullBytes(remotePath: String): Result<ByteArray> {
        val buffer = ByteArrayOutputStream()
        return pullFileToStream(remotePath, buffer).map { buffer.toByteArray() }
    }

    suspend fun pullFileToStream(
        remotePath: String, out: OutputStream, progress: (Long) -> Unit = {}
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            openStream("sync:", 10_000L).use { stream ->
                runInterruptible {
                    val os = stream.outputStream
                    val dis = DataInputStream(stream.inputStream)

                    val pathBytes = remotePath.toByteArray(Charsets.UTF_8)
                    os.write(buildSyncHeader("RECV", pathBytes.size))
                    os.write(pathBytes)
                    os.flush()

                    val chunk = ByteArray(65536)
                    val hdr = ByteArray(8)
                    while (true) {
                        dis.readFully(hdr)
                        val id = String(hdr, 0, 4, Charsets.US_ASCII)
                        val len = ByteBuffer.wrap(hdr, 4, 4).order(ByteOrder.LITTLE_ENDIAN).int
                        when (id) {
                            "DATA" -> {
                                require(len in 1..chunk.size)
                                dis.readFully(chunk, 0, len)
                                out.write(chunk, 0, len)
                                progress(len.toLong())
                            }
                            "DONE" -> break
                            "FAIL" -> {
                                val err = if (len in 1..4096) {
                                    ByteArray(len).also { dis.readFully(it) }.toString(Charsets.UTF_8)
                                } else "sync FAIL"
                                throw IOException("ADB sync pull failed: $err")
                            }
                            else -> throw IOException("Unexpected sync packet: $id")
                        }
                    }
                }
            }
        }.onFailure { if (it is CancellationException) throw it }
    }

    private fun buildSyncHeader(id: String, value: Int): ByteArray {
        val bb = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN)
        bb.put(id.toByteArray(Charsets.US_ASCII), 0, 4)
        bb.putInt(value)
        return bb.array()
    }

    internal fun writeStreamChunk(localId: Int, remoteId: Int, data: ByteArray, offset: Int, length: Int) {
        var pos = offset
        val end = offset + length
        val chunkLimit = maxPayload.coerceAtMost(MAX_DATA)
        while (pos < end) {
            val len = minOf(chunkLimit, end - pos)
            val slice = if (pos == 0 && len == data.size) data else data.copyOfRange(pos, pos + len)
            sendPacket(A_WRTE, localId, remoteId, slice)
            pos += len
        }
    }

    internal fun closeStream(localId: Int, remoteId: Int) {
        streams.remove(localId)
        if (remoteId > 0) {
            runCatching { sendPacket(A_CLSE, localId, remoteId, ByteArray(0)) }
        }
    }

    private data class AdbPacket(val command: Int, val arg0: Int, val arg1: Int, val data: ByteArray)

    private fun sendPacket(command: Int, arg0: Int, arg1: Int, data: ByteArray) {
        val dos = output ?: throw IOException("ADB 输出流未就绪")
        var checksum = 0
        if (!skipChecksum && data.isNotEmpty()) {
            for (b in data) checksum += (b.toInt() and 0xFF)
        }
        val header = ByteBuffer.allocate(24).order(ByteOrder.LITTLE_ENDIAN)
            .putInt(command)
            .putInt(arg0)
            .putInt(arg1)
            .putInt(data.size)
            .putInt(checksum)
            .putInt(command xor -1)
            .array()
        writeLock.withLock {
            dos.write(header)
            if (data.isNotEmpty()) dos.write(data)
            dos.flush()
        }
    }

    private fun readPacket(dis: DataInputStream): AdbPacket {
        val hdr = ByteArray(24)
        dis.readFully(hdr)
        val bb = ByteBuffer.wrap(hdr).order(ByteOrder.LITTLE_ENDIAN)
        val cmd = bb.int
        val arg0 = bb.int
        val arg1 = bb.int
        val dataLen = bb.int
        if (dataLen !in 0..MAX_DATA) throw IOException("ADB packet too large: $dataLen")
        bb.int // checksum
        bb.int // magic
        val data = if (dataLen > 0) {
            ByteArray(dataLen).also { dis.readFully(it) }
        } else ByteArray(0)
        return AdbPacket(cmd, arg0, arg1, data)
    }

    /**
     * Bidirectional blocking stream multiplexed over [RemoteAdbClient].
     */
    class AdbStream internal constructor(
        private val client: RemoteAdbClient,
        private val localId: Int,
        internal val deferAck: Boolean = false
    ) : Closeable {
        @Volatile private var remoteId: Int = 0
        private val closed = AtomicBoolean(false)
        private val incoming = LinkedBlockingQueue<ByteArray>()
        private val okayQueue = LinkedBlockingQueue<Boolean>()
        private val writeSync = Any()

        internal fun attachRemoteId(id: Int) {
            remoteId = id
        }

        internal fun enqueueIncoming(data: ByteArray) {
            if (data.isNotEmpty()) incoming.offer(data)
        }

        internal fun onRemoteOkay() {
            okayQueue.offer(true)
        }

        internal fun markRemoteClosed() {
            if (closed.compareAndSet(false, true)) {
                incoming.offer(EOF_SENTINEL)
                okayQueue.offer(false)
            }
        }

        val inputStream: InputStream = object : InputStream() {
            private var current: ByteArray? = null
            private var pos = 0
            private var eof = false

            private fun ensureBuffer(): Boolean {
                if (eof) return false
                while (current == null || pos >= current!!.size) {
                    val next = incoming.take()
                    if (next === EOF_SENTINEL) {
                        eof = true
                        current = null
                        return false
                    }
                    if (deferAck && !closed.get()) client.sendPacket(A_OKAY, localId, remoteId, ByteArray(0))
                    current = next
                    pos = 0
                }
                return true
            }

            override fun read(): Int {
                if (!ensureBuffer()) return -1
                return current!![pos++].toInt() and 0xFF
            }

            override fun read(b: ByteArray, off: Int, len: Int): Int {
                if (len == 0) return 0
                if (!ensureBuffer()) return -1
                val cur = current!!
                val avail = cur.size - pos
                val toCopy = minOf(len, avail)
                System.arraycopy(cur, pos, b, off, toCopy)
                pos += toCopy
                return toCopy
            }

            override fun close() = this@AdbStream.close()
        }

        val outputStream: OutputStream = object : OutputStream() {
            override fun write(b: Int) = write(byteArrayOf(b.toByte()), 0, 1)

            override fun write(b: ByteArray, off: Int, len: Int) {
                if (closed.get()) throw IOException("ADB stream closed")
                if (len <= 0) return
                synchronized(writeSync) {
                    var pos = off
                    val end = off + len
                    val limit = client.maxPayload.coerceAtMost(MAX_DATA)
                    while (pos < end) {
                        if (closed.get()) throw IOException("ADB stream closed")
                        val chunk = minOf(limit, end - pos)
                        okayQueue.clear()
                        client.writeStreamChunk(localId, remoteId, b, pos, chunk)
                        val ok = okayQueue.poll(10, TimeUnit.SECONDS)
                        if (ok != true) {
                            if (closed.get()) throw EOFException("ADB stream closed while writing")
                            throw IOException("ADB stream write ACK timeout")
                        }
                        pos += chunk
                    }
                }
            }

            override fun close() = this@AdbStream.close()
        }

        override fun close() {
            if (closed.compareAndSet(false, true)) {
                incoming.offer(EOF_SENTINEL)
                okayQueue.offer(false)
                client.closeStream(localId, remoteId)
            }
        }
    }
}
