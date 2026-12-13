package com.omniquest.app.webcast

import android.os.ParcelFileDescriptor
import moe.shizuku.server.IShizukuService
import rikka.shizuku.Shizuku
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID

/** Receives the device compositor's Cast transport over loopback. */
internal class QuestSystemCastSource(
    context: android.content.Context,
    private var width: Int,
    private var height: Int,
    private var fps: Int,
    private var bitrateMbps: Int,
    private var refreshRate: Int,
    private var eye: Int
) : AutoCloseable {
    private val localAdb = com.omniquest.core.adb.LocalAdbClient(java.io.File(context.filesDir, "adb_keys"))
    private val listener = ServerSocket(0, 2, InetAddress.getByName("127.0.0.1")).apply {
        soTimeout = 10_000
    }
    private val sockets = mutableListOf<Socket>()
    @Volatile private var closed = false
    private val cleanupStarted = java.util.concurrent.atomic.AtomicBoolean(false)
    private var previousPort: String? = null
    private val previousProperties = linkedMapOf<String, String>()
    private var sequence = 0
    private var messageSequence = 0
    private var subMagic = 0
    private var questSequence = 0
    private var stage = 0
    private var layerId = 0
    @Volatile private var pendingSyncRequest = false
    @Volatile private var pendingRehandshake = false
    private var lastKeyRequestNs = 0L
    private var lastRehandshakeNs = 0L
    @Volatile private var sessionEstablishedNs = 0L
    private var appliedRefreshRate = -1
    private var videoFrames = 0
    private var ack = 200
    private var sessionId = UUID.randomUUID().toString()
    private var sessionTime = System.currentTimeMillis().toString()
    private var control: DataOutputStream? = null
    private val controlLock = Any()
    private var sps: ByteArray? = null
    private var pps: ByteArray? = null
    private var deliveredSps: ByteArray? = null
    private var deliveredPps: ByteArray? = null
    private val configUpdateLock = Any()

    /** Level 1 轻量请求：仅通过控制 socket 发送 XRSP 101 重同步指令（零连接中断、零 Shell 开销，节流 >= 500ms）。 */
    fun requestSyncFrame() {
        pendingSyncRequest = true
    }

    /**
     * Level 2 受控快速重握手：仅在有观众卡在等待关键帧且轻量同步未产出 IDR 时调用。
     * 若正处于保护期或冷却期，返回需要等待的剩余毫秒数（> 0）以便调用方排队延迟执行，
     * 绝不直接丢弃导致新观众或快速刷新永久卡死。返回 0 表示已立即触发重握手，返回 -1 表示源已关闭。
     */
    fun requestRehandshakeWithDelayMs(): Long {
        if (closed) return -1L
        val now = System.nanoTime()
        val established = sessionEstablishedNs
        val graceRemainNs = if (established != 0L) SESSION_GRACE_NS - (now - established) else 0L
        val cooldownRemainNs = if (lastRehandshakeNs != 0L) REHANDSHAKE_COOLDOWN_NS - (now - lastRehandshakeNs) else 0L
        val waitNs = maxOf(graceRemainNs, cooldownRemainNs)
        if (waitNs > 0L) {
            return (waitNs / 1_000_000L).coerceAtLeast(100L)
        }
        lastRehandshakeNs = now
        pendingRehandshake = true
        android.util.Log.i("SystemCast", "requesting controlled Cast 2.0 rehandshake for fresh IDR")
        synchronized(sockets) {
            sockets.forEach { runCatching { it.close() } }
            sockets.clear()
        }
        return 0L
    }

    /** 在运行中的 Cast 2.0 会话上热更新分辨率、帧率、码率、刷新率与左右眼（带变更对比，避免冗余 Shell 调用）。 */
    fun updateLiveConfig(
        newWidth: Int,
        newHeight: Int,
        newFps: Int,
        newBitrateMbps: Int,
        newRefreshRate: Int,
        newEye: Int = eye
    ) {
        if (closed) return
        synchronized(configUpdateLock) {
            val prevW = width
            val prevH = height
            val prevFps = fps
            val prevBitrate = bitrateMbps
            val prevEye = eye
            val effectiveRefresh = if (newRefreshRate > 0) newRefreshRate else if (newFps >= 90) newFps else 0
            val dimsOrFpsChanged = newWidth != prevW || newHeight != prevH || newFps != prevFps || newEye != prevEye
            val bitrateChanged = newBitrateMbps != prevBitrate
            val refreshChanged = effectiveRefresh > 0 && effectiveRefresh != appliedRefreshRate
            if (!dimsOrFpsChanged && !bitrateChanged && !refreshChanged) return

            width = newWidth
            height = newHeight
            fps = newFps
            bitrateMbps = newBitrateMbps
            refreshRate = newRefreshRate
            eye = newEye

            runCatching {
                if (newFps != prevFps) {
                    shell("setprop", "debug.oculus.magic.maxFps", newFps.toString())
                    if (stage >= 2) send(10, string("debug.oculus.magic.maxFps") + string(newFps.toString()))
                }
                if (bitrateChanged) {
                    val bps = (newBitrateMbps * 1_000_000).toString()
                    shell("setprop", "debug.oculus.magic.bitrate", bps)
                    if (stage >= 2) send(10, string("debug.oculus.magic.bitrate") + string(bps))
                }
                if (refreshChanged) {
                    if ("debug.oculus.refreshRate" !in previousProperties) {
                        previousProperties["debug.oculus.refreshRate"] = shell("getprop", "debug.oculus.refreshRate")
                    }
                    shell("setprop", "debug.oculus.refreshRate", effectiveRefresh.toString())
                    appliedRefreshRate = effectiveRefresh
                }
                if (stage >= 2 && (dimsOrFpsChanged || bitrateChanged)) {
                    shell(
                        "am", "broadcast", "-a", "$PACKAGE.UPDATE_CASTING_CONFIG", "-p", PACKAGE,
                        "--ei", "width", newWidth.toString(),
                        "--ei", "height", newHeight.toString(),
                        "--ei", "fps", newFps.toString(),
                        "--ei", "eye", newEye.toString(),
                        "--ef", "fov", "0"
                    )
                }
                android.util.Log.i("SystemCast", "live updated Cast 2.0: ${newWidth}x$newHeight fps=$newFps bitrate=${newBitrateMbps}Mbps refresh=$effectiveRefresh eye=$newEye")
            }
        }
    }

    private fun shell(vararg command: String): String {
        if (!Shizuku.pingBinder()) {
            return kotlinx.coroutines.runBlocking {
                if (!localAdb.isConnected) localAdb.connect("127.0.0.1", 5555, 5000).getOrThrow()
                val text = command.joinToString(" ") { "'" + it.replace("'", "'\"'\"'") + "'" }
                localAdb.executeLocalShell(text, 5000).getOrThrow().trim()
            }
        }
        val binder = checkNotNull(Shizuku.getBinder())
        val process = IShizukuService.Stub.asInterface(binder).newProcess(command, null, null)
        try {
            process.outputStream?.close()
            return ParcelFileDescriptor.AutoCloseInputStream(process.inputStream).use {
                it.readBytes().toString(Charsets.UTF_8).trim()
            }
        } finally {
            runCatching { process.errorStream?.close() }
            runCatching { process.destroy() }
        }
    }

    fun read(onConfig: (ByteArray, ByteArray) -> Unit, onFrame: (ByteArray, Boolean, Long) -> Unit) {
        for (property in listOf("debug.oculus.magic.maxFps", "debug.oculus.magic.bitrate", "debug.oculus.fullRateCapture")) {
            previousProperties[property] = shell("getprop", property)
        }
        val effectiveRefresh = if (refreshRate > 0) refreshRate else if (fps >= 90) fps else 0
        shell("setprop", "debug.oculus.magic.maxFps", fps.toString())
        shell("setprop", "debug.oculus.magic.bitrate", (bitrateMbps * 1_000_000).toString())
        shell("setprop", "debug.oculus.fullRateCapture", "1")
        if (effectiveRefresh > 0) {
            previousProperties["debug.oculus.refreshRate"] = shell("getprop", "debug.oculus.refreshRate")
            shell("setprop", "debug.oculus.refreshRate", effectiveRefresh.toString())
            appliedRefreshRate = effectiveRefresh
        }
        android.util.Log.i("SystemCast", "starting Cast 2.0: ${width}x$height targetFps=$fps bitrate=${bitrateMbps}Mbps refresh=$effectiveRefresh eye=$eye")
        previousPort = shell("getprop", "debug.oculus.magic.port")
        shell("setprop", "debug.oculus.magic.port", listener.localPort.toString())

        val headerBuf = ByteArray(8)
        var packetBuf = ByteArray(65536)
        val frame = ByteArrayOutputStream(131072)
        var firstStart = true

        fun startServiceAndConnect(fullRestart: Boolean) {
            synchronized(sockets) {
                sockets.forEach { runCatching { it.close() } }
                sockets.clear()
            }
            if (fullRestart) {
                shell("am", "force-stop", PACKAGE)
                shell("am", "start-foreground-service", "-n", "$PACKAGE/.CastingService")
                Thread.sleep(650)
            } else {
                runCatching { shell("am", "broadcast", "-a", "$PACKAGE.STOP_CASTING") }
                Thread.sleep(120)
            }
            check(!closed) { "投屏已停止" }
            shell("am", "broadcast", "-a", "$PACKAGE.CONNECT")
            listener.soTimeout = if (fullRestart) 10_000 else 3_000
            repeat(2) {
                val socket = listener.accept().apply {
                    soTimeout = 10_000
                    tcpNoDelay = true
                }
                synchronized(sockets) {
                    if (closed) { socket.close(); error("投屏已停止") }
                    sockets.add(socket)
                }
            }
            sequence = 0
            messageSequence = 0
            subMagic = 0
            questSequence = 0
            stage = 0
            layerId = 0
            videoFrames = 0
            ack = 200
            sessionId = UUID.randomUUID().toString()
            sessionTime = System.currentTimeMillis().toString()
            sessionEstablishedNs = System.nanoTime()
            control = DataOutputStream(sockets[0].getOutputStream())
        }

        while (!closed) {
            pendingRehandshake = false
            try {
                startServiceAndConnect(fullRestart = firstStart)
            } catch (e: Exception) {
                if (closed) return
                if (!firstStart) {
                    // 快速重连超时时回退为完整重启 CastingService
                    startServiceAndConnect(fullRestart = true)
                } else {
                    throw e
                }
            }
            firstStart = false
            val input = DataInputStream(sockets[1].getInputStream())
            var datagramVersion = 0
            frame.reset()

            fun emitFrame() {
                if (frame.size() == 0) return
                val payload = frame.toByteArray()
                frame.reset()
                var hasSlice = false
                var isKey = false
                scanAnnexB(payload) { start, end ->
                    val nalType = payload[start].toInt() and 31
                    when (nalType) {
                        7 -> sps = payload.copyOfRange(start, end)
                        8 -> pps = payload.copyOfRange(start, end)
                        5 -> { hasSlice = true; isKey = true }
                        1 -> hasSlice = true
                    }
                }
                val sequenceHeader = sps
                val pictureHeader = pps
                if (sequenceHeader != null && pictureHeader != null) {
                    val changed = deliveredSps == null || !deliveredSps.contentEquals(sequenceHeader) ||
                        deliveredPps == null || !deliveredPps.contentEquals(pictureHeader)
                    if (changed) {
                        deliveredSps = sequenceHeader
                        deliveredPps = pictureHeader
                        onConfig(sequenceHeader, pictureHeader)
                    }
                }
                if (deliveredSps != null && deliveredPps != null && hasSlice) {
                    if (isKey) android.util.Log.d("SystemCast", "complete keyframe bytes=${payload.size}")
                    onFrame(payload, isKey, System.nanoTime() / 1_000L)
                }
            }

            var consecutiveTimeouts = 0
            try {
                while (!closed && !pendingRehandshake) {
                    if (stage >= 3 && pendingSyncRequest && System.nanoTime() - lastKeyRequestNs > 500_000_000L) {
                        pendingSyncRequest = false
                        send(101, numbers(layerId))
                        lastKeyRequestNs = System.nanoTime()
                    }
                    try {
                        input.readFully(headerBuf)
                        consecutiveTimeouts = 0
                    } catch (timeout: java.net.SocketTimeoutException) {
                        if (closed || pendingRehandshake) break
                        if (stage >= 3 && ++consecutiveTimeouts < 3) {
                            runCatching { keepalive() }
                            continue
                        }
                        throw timeout
                    }
                    val words = (headerBuf[2].toInt() and 255) or ((headerBuf[3].toInt() and 255) shl 8)
                    require(words >= 1) { "系统投屏数据包长度无效" }
                    val rawLen = (words - 1) * 4
                    if (packetBuf.size < rawLen) packetBuf = ByteArray(maxOf(rawLen, packetBuf.size * 2))
                    input.readFully(packetBuf, 0, rawLen)
                    val padding = if ((headerBuf[0].toInt() and 8) != 0 && rawLen > 0)
                        packetBuf[rawLen - 1].toInt() and 255 else 0
                    require(padding <= rawLen) { "系统投屏数据包填充无效" }
                    val payloadLen = rawLen - padding
                    if (payloadLen < 4) continue
                    val type = readBeInt(packetBuf, 0)
                    if (type == 0x4d47494b && payloadLen >= 8) {
                        datagramVersion = packetBuf[4].toInt() and 255
                        continue
                    }
                    if (payloadLen == 24 && readBeInt(packetBuf, 12) == 0 &&
                        readBeInt(packetBuf, 16) == 1 && readBeInt(packetBuf, 20) == 2) {
                        subMagic = type
                        questSequence = readBeInt(packetBuf, 4)
                        continue
                    }
                    if (type == subMagic) {
                        questSequence = readBeInt(packetBuf, 4)
                        continue
                    }
                    if (type == 100 && payloadLen == 16) {
                        emitFrame()
                    } else if (datagramVersion == 3) {
                        check(frame.size() + payloadLen <= 16 * 1024 * 1024) { "系统投屏视频帧过大" }
                        frame.write(packetBuf, 0, payloadLen)
                        continue
                    }
                    when {
                        type == 1 && stage == 0 && subMagic != 0 -> {
                            send(600, ByteArray(16))
                            stage = 1
                        }
                        type == 3 && stage == 1 -> {
                            send(10, string("debug.oculus.magic.maxFps") + string(fps.toString()))
                            send(10, string("debug.oculus.magic.bitrate") + string((bitrateMbps * 1_000_000).toString()))
                            send(7, numbers(width, height, 0, 1, 0, 0) + string(sessionId) + string(sessionTime))
                            stage = 2
                        }
                        type == 300 && stage == 2 -> {
                            layerId = readBeInt(packetBuf, 4)
                            android.util.Log.d("SystemCast", "layer id=$layerId config size=$payloadLen")
                            shell("am", "broadcast", "-a", "$PACKAGE.UPDATE_CASTING_CONFIG", "-p", PACKAGE,
                                "--ei", "width", width.toString(), "--ei", "height", height.toString(),
                                "--ei", "fps", fps.toString(), "--ei", "eye", eye.toString(), "--ef", "fov", "0")
                            keepalive()
                            repeat(3) { send(205, numbers(0)) }
                            send(301, numbers(0))
                            stage = 3
                        }
                        type == 3 && stage >= 3 -> {
                            if (stage == 3) { send(101, numbers(layerId)); stage = 4 }
                            keepalive()
                        }
                        type == 100 && stage >= 3 -> {
                            videoFrames++
                            if (videoFrames % 6 == 0) keepalive()
                        }
                    }
                }
            } catch (e: Exception) {
                if (closed) return
                if (!pendingRehandshake) throw e
            }
        }
    }

    private fun readBeInt(buf: ByteArray, offset: Int): Int =
        ((buf[offset].toInt() and 0xFF) shl 24) or
            ((buf[offset + 1].toInt() and 0xFF) shl 16) or
            ((buf[offset + 2].toInt() and 0xFF) shl 8) or
            (buf[offset + 3].toInt() and 0xFF)

    private inline fun scanAnnexB(bytes: ByteArray, visit: (Int, Int) -> Unit) {
        var i = 0
        var start = -1
        while (i + 2 < bytes.size) {
            if (bytes[i] == 0.toByte() && bytes[i + 1] == 0.toByte() &&
                (bytes[i + 2] == 1.toByte() ||
                    (i + 3 < bytes.size && bytes[i + 2] == 0.toByte() && bytes[i + 3] == 1.toByte()))
            ) {
                if (start >= 0 && i > start) visit(start, i)
                i += if (bytes[i + 2] == 1.toByte()) 3 else 4
                start = i
            } else i++
        }
        if (start >= 0 && start < bytes.size) visit(start, bytes.size)
    }

    private fun keepalive() {
        send(4, numbers(ack) + string(sessionId) + string(sessionTime), questSequence)
        ack += 200
    }

    private fun send(command: Int, body: ByteArray, message: Int = messageSequence++) {
        val payload = numbers(subMagic, message, message, 0, 1, 2, command) + body
        val padded = payload + ByteArray((4 - payload.size % 4) % 4)
        val header = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN)
            .put(0x10.toByte()).put(2.toByte()).putShort((padded.size / 4 + 1).toShort())
            .putShort((sequence++).toShort()).putShort(0).array()
        synchronized(controlLock) {
            checkNotNull(control).apply { write(header); write(padded); flush() }
        }
    }

    private fun numbers(vararg values: Int): ByteArray =
        ByteBuffer.allocate(values.size * 4).apply { values.forEach { putInt(it) } }.array()

    private fun string(value: String): ByteArray {
        val bytes = value.toByteArray(Charsets.UTF_8)
        return numbers(bytes.size) + bytes + ByteArray((4 - bytes.size % 4) % 4)
    }

    private fun annexUnits(bytes: ByteArray): List<ByteArray> {
        val starts = mutableListOf<Pair<Int, Int>>()
        var index = 0
        while (index + 3 < bytes.size) {
            val length = when {
                bytes[index] == 0.toByte() && bytes[index + 1] == 0.toByte() &&
                    bytes[index + 2] == 1.toByte() -> 3
                bytes[index] == 0.toByte() && bytes[index + 1] == 0.toByte() &&
                    bytes[index + 2] == 0.toByte() && bytes[index + 3] == 1.toByte() -> 4
                else -> 0
            }
            if (length > 0) { starts.add(index to length); index += length } else index++
        }
        return starts.mapIndexedNotNull { position, (start, prefix) ->
            val end = starts.getOrNull(position + 1)?.first ?: bytes.size
            if (end > start + prefix) bytes.copyOfRange(start + prefix, end) else null
        }
    }

    override fun close() {
        if (!cleanupStarted.compareAndSet(false, true)) return
        closed = true
        runCatching { listener.close() }
        synchronized(sockets) { sockets.forEach { runCatching { it.close() } } }
        if (previousPort != null) {
            runCatching { shell("am", "broadcast", "-a", "$PACKAGE.STOP_CASTING") }
            runCatching { shell("am", "force-stop", PACKAGE) }
            runCatching { shell("setprop", "debug.oculus.magic.port", previousPort.orEmpty()) }
            previousPort = null
        }
        previousProperties.forEach { (property, value) ->
            runCatching { shell("setprop", property, value) }
        }
        previousProperties.clear()
        kotlinx.coroutines.runBlocking { localAdb.disconnect() }
    }

    private companion object {
        const val PACKAGE = "com.oculus.magicislandcastingservice"
        const val SESSION_GRACE_NS = 1_800_000_000L
        const val REHANDSHAKE_COOLDOWN_NS = 4_000_000_000L
    }
}
