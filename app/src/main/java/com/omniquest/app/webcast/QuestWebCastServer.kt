package com.omniquest.app.webcast

import android.util.Base64
import android.util.Log
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException
import java.net.URLDecoder
import java.security.MessageDigest
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

/**
 * 局域网明文 HTTP + WebSocket 推流服务器（零依赖，原生 ServerSocket）。
 *
 * 路由：
 * - `GET /`              观看页（单文件 HTML，离线可用）
 * - `GET /api/status`    JSON 状态
 * - `GET /ws`            WebSocket：先发 text `init` 元信息 → binary `ftyp+moov` → 逐帧 `moof+mdat`
 * - `GET /stream.mjpg`   MJPEG 兜底（multipart/x-mixed-replace），仅在有人请求时管线才产出 JPEG
 *
 * 单份编码、多端广播：每个观众持有独立的有界队列 + 写线程，编码线程只做 `offer`，绝不阻塞；
 * 队列积压超限即清空并等待下一个 IDR（同时向编码器请求关键帧），慢客户端不会拖慢其他人。
 */
class QuestWebCastServer(
    private val pageHtml: ByteArray,
    private val onKeyFrameNeeded: () -> Unit,
    private val onViewersChanged: (List<WebCastViewer>) -> Unit,
    private val statusJson: () -> String,
    private val cacheGop: Boolean = false
) {
    companion object {
        private const val TAG = "QuestWebCastServer"
        private const val WS_GUID = "258EAFA5-E914-47DA-95CA-C5AB0DC85B11"
        private const val MAX_QUEUE_BYTES = 6L * 1024 * 1024
        private const val MAX_QUEUE_FRAMES = 90
        private const val MAX_CONNECTIONS = 64
        private const val MAX_GOP_BYTES = 32 * 1024 * 1024
        private const val MAX_CLIENTS = 24
    }

    @Volatile var accessCode: String? = null
    @Volatile internal var recording: WebCastRecording? = null
    private val blockedIps = ConcurrentHashMap.newKeySet<String>()
    private val dropped = AtomicLong(0)
    private val congestedClients = ConcurrentHashMap.newKeySet<Long>()
    internal fun takeCongestedCount(): Int {
        val snapshot = congestedClients.toList()
        congestedClients.removeAll(snapshot.toSet())
        return snapshot.size
    }
    internal val websocketViewerCount: Int get() = wsClients.size
    val droppedFragments: Long get() = dropped.get()
    val initSegment: ByteArray? get() = streamInit?.segment
    @Volatile private var running = false
    private var serverSocket: ServerSocket? = null
    private var acceptThread: Thread? = null
    private val idGen = AtomicLong(1)
    private val connections = ConcurrentHashMap.newKeySet<Socket>()

    private val wsClients = CopyOnWriteArrayList<WsClient>()
    private val mjpegClients = CopyOnWriteArrayList<MjpegClient>()

    private data class StreamInit(val meta: String, val segment: ByteArray)
    private data class WsPacket(val opcode: Int, val payload: ByteArray, val media: Boolean)
    @Volatile private var streamInit: StreamInit? = null
    private val gopLock = Any()
    private val gop = ArrayList<ByteArray>()
    private var gopBytes = 0
    @Volatile private var lastJpeg: ByteArray? = null

    val port: Int get() = serverSocket?.localPort ?: 0
    val mjpegWanted: Boolean get() = mjpegClients.isNotEmpty()
    val viewerCount: Int get() = wsClients.size + mjpegClients.size

    /** 绑定端口，占用则递增顺延（最多 20 个）。 */
    fun start(preferredPort: Int): Int {
        var lastErr: IOException? = null
        for (p in preferredPort until preferredPort + 20) {
            val ss = ServerSocket()
            try {
                ss.reuseAddress = true
                ss.bind(InetSocketAddress(p), 32)
                serverSocket = ss
                running = true
                acceptThread = Thread({ acceptLoop(ss) }, "WebCast-Accept").apply { isDaemon = true; start() }
                return p
            } catch (e: IOException) {
                runCatching { ss.close() }
                lastErr = e
            }
        }
        throw lastErr ?: IOException("no free port")
    }

    fun stop() {
        recording?.stop()
        recording = null
        running = false
        runCatching { serverSocket?.close() }
        serverSocket = null
        connections.forEach { runCatching { it.close() } }
        wsClients.forEach { it.close() }
        mjpegClients.forEach { it.close() }
        wsClients.clear(); mjpegClients.clear()
        synchronized(gopLock) {
            gop.clear()
            gopBytes = 0
        }
        acceptThread?.interrupt(); acceptThread = null
        notifyViewers()
    }

    // region 广播 API（由编码线程调用，均为非阻塞）

    fun setStream(init: ByteArray, metaJson: String) {
        val stream = StreamInit(metaJson, init)
        streamInit = stream
        wsClients.forEach { it.sendInit(stream) }
        onKeyFrameNeeded()
    }

    /** 流参数改变（如音频中途失效需去掉音轨）：断开所有 WS，网页会自动重连并拿到新的 init。 */
    fun resetStream() {
        recording?.stop()
        recording = null
        synchronized(gopLock) {
            streamInit = null
            gop.clear()
            gopBytes = 0
        }
        wsClients.forEach { it.close() }
    }

    fun rotateCode(code: String) {
        accessCode = code
        blockedIps.clear()
        connections.forEach { runCatching { it.close() } }
        wsClients.forEach { it.close() }
        mjpegClients.forEach { it.close() }
    }

    fun removeViewer(id: Long) {
        val ip = wsClients.firstOrNull { it.info.id == id }?.info?.ip
            ?: mjpegClients.firstOrNull { it.info.id == id }?.info?.ip ?: return
        blockedIps.add(ip)
        wsClients.filter { it.info.ip == ip }.forEach { it.close() }
        mjpegClients.filter { it.info.ip == ip }.forEach { it.close() }
    }

    fun broadcastVideo(fragment: ByteArray, keyFrame: Boolean) {
        recording?.offer(fragment, keyFrame, audio = false)
        if (cacheGop) synchronized(gopLock) {
            if (keyFrame) {
                gop.clear()
                gopBytes = 0
            }
            if (keyFrame || gop.isNotEmpty()) cacheFragment(fragment)
            offerVideo(fragment, keyFrame)
        } else {
            offerVideo(fragment, keyFrame)
        }
    }

    private fun offerVideo(fragment: ByteArray, keyFrame: Boolean) {
        for (client in wsClients) {
            if (!client.offerMedia(fragment, keyFrame)) onKeyFrameNeeded()
        }
    }

    private fun cacheFragment(fragment: ByteArray) {
        if (gopBytes + fragment.size > MAX_GOP_BYTES) {
            gop.clear()
            gopBytes = 0
            return
        }
        gop.add(fragment)
        gopBytes += fragment.size
    }

    fun broadcastAudio(fragment: ByteArray) {
        recording?.offer(fragment, key = false, audio = true)
        if (cacheGop) synchronized(gopLock) {
            if (gop.isNotEmpty()) cacheFragment(fragment)
            offerAudio(fragment)
        } else offerAudio(fragment)
    }

    private fun offerAudio(fragment: ByteArray) {
        for (client in wsClients) {
            if (!client.offerMedia(fragment, false)) onKeyFrameNeeded()
        }
    }

    fun disconnectMjpeg() = mjpegClients.forEach { it.close() }

    fun pushJpeg(jpeg: ByteArray) {
        lastJpeg = jpeg
        mjpegClients.forEach { it.push(jpeg) }
    }

    // endregion

    private fun acceptLoop(ss: ServerSocket) {
        while (running) {
            val s = try { ss.accept() } catch (_: IOException) { break }
            if (!running || connections.size >= MAX_CONNECTIONS) {
                runCatching { s.close() }
                continue
            }
            connections += s
            Thread({
                try {
                    if (running) handle(s)
                } finally {
                    connections -= s
                    runCatching { s.close() }
                }
            }, "WebCast-Conn").apply { isDaemon = true; start() }
        }
    }

    private fun handle(socket: Socket) {
        try {
            socket.tcpNoDelay = true
            socket.soTimeout = 15_000
            val input = BufferedInputStream(socket.getInputStream(), 8192)
            val out = socket.getOutputStream()
            val requestLine = readLine(input) ?: return socket.close()
            val headers = HashMap<String, String>()
            var headerCount = 0
            while (true) {
                if (++headerCount > 64) throw IOException("too many headers")
                val l = readLine(input) ?: return
                if (l.isEmpty()) break
                val i = l.indexOf(':')
                if (i > 0) headers[l.substring(0, i).trim().lowercase()] = l.substring(i + 1).trim()
            }
            val parts = requestLine.split(' ')
            if (parts.size < 2) return socket.close()
            val method = parts[0]
            val target = parts[1]
            val path = target.substringBefore('?')
            val query = parseQuery(target.substringAfter('?', ""))
            if (socket.inetAddress.hostAddress?.let(blockedIps::contains) == true) {
                return simple(socket, out, 403, "text/plain", "Viewer removed".toByteArray())
            }
            val authorized = accessCode.let { code -> code == null || query["k"] == code }

            if (method != "GET") return simple(socket, out, 405, "text/plain", "Method Not Allowed".toByteArray())
            when (path) {
                "/", "/index.html" -> simple(socket, out, 200, "text/html; charset=utf-8", pageHtml)
                "/api/status" -> if (!authorized) unauthorized(socket, out)
                    else simple(socket, out, 200, "application/json; charset=utf-8", statusJson().toByteArray())
                "/ws" -> if (!authorized) unauthorized(socket, out)
                    else if (!headers["upgrade"].equals("websocket", true) || headers["sec-websocket-key"] == null)
                        simple(socket, out, 400, "text/plain", "WebSocket upgrade required".toByteArray())
                    else handleWebSocket(socket, input, out, headers.getValue("sec-websocket-key"))
                "/stream.mjpg" -> if (!authorized) unauthorized(socket, out) else handleMjpeg(socket, out)
                else -> simple(socket, out, 404, "text/plain", "Not Found".toByteArray())
            }
        } catch (e: Exception) {
            if (e !is SocketException) Log.w(TAG, "conn error: ${e.message}")
            runCatching { socket.close() }
        }
    }

    private fun simple(socket: Socket, out: OutputStream, code: Int, type: String, body: ByteArray) {
        val reason = when (code) { 200 -> "OK"; 400 -> "Bad Request"; 401 -> "Unauthorized"; 404 -> "Not Found"; else -> "Error" }
        val head = "HTTP/1.1 $code $reason\r\nContent-Type: $type\r\nContent-Length: ${body.size}\r\n" +
            "Cache-Control: no-store\r\nConnection: close\r\n\r\n"
        out.write(head.toByteArray()); out.write(body); out.flush()
        socket.close()
    }

    private fun unauthorized(socket: Socket, out: OutputStream) =
        simple(socket, out, 401, "application/json", "{\"error\":\"access_code_required\"}".toByteArray())

    // region WebSocket

    private fun handleWebSocket(socket: Socket, input: InputStream, out: OutputStream, key: String) {
        if (wsClients.size >= MAX_CLIENTS) return simple(socket, out, 503, "text/plain", "Too many viewers".toByteArray())
        val accept = Base64.encodeToString(
            MessageDigest.getInstance("SHA-1").digest((key + WS_GUID).toByteArray()), Base64.NO_WRAP
        )
        out.write(
            ("HTTP/1.1 101 Switching Protocols\r\nUpgrade: websocket\r\nConnection: Upgrade\r\n" +
                "Sec-WebSocket-Accept: $accept\r\n\r\n").toByteArray()
        )
        out.flush()
        socket.soTimeout = 0
        runCatching { socket.sendBufferSize = 512 * 1024 }
        val client = WsClient(socket, out, WebCastViewer(idGen.getAndIncrement(), socket.inetAddress.hostAddress ?: "?", "fMP4", System.currentTimeMillis()))
        if (cacheGop) synchronized(gopLock) {
            streamInit?.let(client::sendInit)
            if (gop.isNotEmpty()) client.sendGop(gop.toList(), gopBytes)
            wsClients += client
        } else {
            wsClients += client
            streamInit?.let(client::sendInit)
            onKeyFrameNeeded()
        }
        notifyViewers()
        client.startWriter()
        try {
            while (!client.closed) {
                val (op, payload) = readWsFrame(input) ?: break
                when (op) {
                    0x8 -> break
                    0x9 -> client.offerControl(0xA, payload)
                    0x1 -> if (String(payload) == "key") onKeyFrameNeeded()
                }
            }
        } catch (_: IOException) {
        } finally {
            client.close()
        }
    }

    private fun readWsFrame(input: InputStream): Pair<Int, ByteArray>? {
        val b0 = input.read(); if (b0 < 0) return null
        val b1 = input.read(); if (b1 < 0) return null
        return readWsFrameImpl(b0 and 0x0F, (b1 and 0x80) != 0, b1 and 0x7F, input)
    }

    private fun readWsFrameImpl(op: Int, masked: Boolean, len7: Int, input: InputStream): Pair<Int, ByteArray> {
        val len: Long = when (len7) {
            126 -> readN(input, 2).let { ((it[0].toLong() and 0xFF) shl 8) or (it[1].toLong() and 0xFF) }
            127 -> readN(input, 8).fold(0L) { acc, b -> (acc shl 8) or (b.toLong() and 0xFF) }
            else -> len7.toLong()
        }
        if (!masked || len !in 0..(64 * 1024L) || (op >= 8 && len > 125)) {
            throw IOException("invalid WebSocket frame")
        }
        val mask = readN(input, 4)
        val payload = readN(input, len.toInt())
        for (i in payload.indices) payload[i] = (payload[i].toInt() xor mask[i and 3].toInt()).toByte()
        return op to payload
    }

    private fun readN(input: InputStream, n: Int): ByteArray {
        val b = ByteArray(n)
        var off = 0
        while (off < n) {
            val r = input.read(b, off, n - off)
            if (r < 0) throw IOException("eof")
            off += r
        }
        return b
    }

    private inner class WsClient(val socket: Socket, val out: OutputStream, val info: WebCastViewer) {
        private val queue = LinkedBlockingQueue<WsPacket>(MAX_QUEUE_FRAMES + 2)
        private var queuedBytes = 0L
        private var started = false
        private var waitingKey = true
        @Volatile var closed = false
            private set
        private var writer: Thread? = null
        private var initialGop: List<ByteArray> = emptyList()
        private var initialGopBytes = 0

        fun sendGop(fragments: List<ByteArray>, size: Int) {
            initialGop = fragments
            initialGopBytes = size
            waitingKey = false
        }

        @Synchronized
        fun sendInit(init: StreamInit) {
            if (started || closed) return
            queue.offer(WsPacket(OP_TEXT, init.meta.toByteArray(), false))
            queue.offer(WsPacket(OP_BINARY, init.segment, false))
            started = true
        }

        @Synchronized
        fun offerMedia(data: ByteArray, keyFrame: Boolean): Boolean {
            if (!started || closed || (waitingKey && !keyFrame)) return true
            if (queuedBytes + data.size > MAX_QUEUE_BYTES || !queue.offer(WsPacket(OP_BINARY, data, true))) {
                // Keep initialization and control packets even if the client has not read them yet.
                queue.forEach {
                    if (it.media && queue.remove(it)) {
                        queuedBytes -= it.payload.size
                        dropped.incrementAndGet()
                    }
                }
                dropped.incrementAndGet()
                congestedClients.add(info.id)
                waitingKey = true
                return false
            }
            queuedBytes += data.size
            waitingKey = false
            return true
        }

        fun offerControl(op: Int, data: ByteArray) {
            queue.offer(WsPacket(op, data, false))
        }

        fun startWriter() {
            writer = Thread({
                try {
                    while (!closed) {
                        val packet = queue.poll(10, TimeUnit.SECONDS) ?: WsPacket(0x9, ByteArray(0), false)
                        if (packet.media) synchronized(this) { queuedBytes -= packet.payload.size }
                        writeFrame(packet.opcode, packet.payload)
                        if (packet.opcode == OP_BINARY && !packet.media && initialGop.isNotEmpty()) {
                            val batch = ByteArrayOutputStream(initialGopBytes)
                            initialGop.forEach { batch.write(it) }
                            initialGop = emptyList()
                            writeFrame(OP_BINARY, batch.toByteArray())
                        }
                    }
                } catch (_: Exception) {
                } finally {
                    close()
                }
            }, "WebCast-WsWriter-${info.id}").apply { isDaemon = true; start() }
        }

        private fun writeFrame(op: Int, data: ByteArray) {
            val len = data.size
            val header = when {
                len < 126 -> byteArrayOf((0x80 or op).toByte(), len.toByte())
                len < 65536 -> byteArrayOf((0x80 or op).toByte(), 126, (len ushr 8).toByte(), len.toByte())
                else -> ByteArray(10).also { h ->
                    h[0] = (0x80 or op).toByte(); h[1] = 127
                    for (i in 0 until 8) h[9 - i] = (len.toLong() ushr (8 * i)).toByte()
                }
            }
            out.write(header); out.write(data); out.flush()
        }

        fun close() {
            if (closed) return
            closed = true
            queue.clear()
            runCatching { socket.close() }
            writer?.interrupt()
            if (wsClients.remove(this)) notifyViewers()
        }
    }

    // endregion

    // region MJPEG

    private fun handleMjpeg(socket: Socket, out: OutputStream) {
        if (mjpegClients.size >= MAX_CLIENTS) {
            simple(socket, out, 503, "text/plain", "Too many viewers".toByteArray())
            return
        }
        out.write(
            ("HTTP/1.1 200 OK\r\nContent-Type: multipart/x-mixed-replace; boundary=qwcframe\r\n" +
                "Cache-Control: no-store\r\nConnection: close\r\n\r\n").toByteArray()
        )
        out.flush()
        val client = MjpegClient(socket, WebCastViewer(idGen.getAndIncrement(), socket.inetAddress.hostAddress ?: "?", "MJPEG", System.currentTimeMillis()))
        mjpegClients += client
        notifyViewers()
        onKeyFrameNeeded() // 触发管线重绘一帧，静止画面也能立即出图
        try {
            lastJpeg?.let { writePart(out, it) }
            while (!client.closed) {
                val jpeg = client.queue.poll(3, TimeUnit.SECONDS) ?: lastJpeg ?: continue
                writePart(out, jpeg)
            }
        } catch (_: Exception) {
        } finally {
            client.close()
        }
    }

    private fun writePart(out: OutputStream, jpeg: ByteArray) {
        out.write("--qwcframe\r\nContent-Type: image/jpeg\r\nContent-Length: ${jpeg.size}\r\n\r\n".toByteArray())
        out.write(jpeg)
        out.write("\r\n".toByteArray())
        out.flush()
    }

    private inner class MjpegClient(val socket: Socket, val info: WebCastViewer) {
        val queue = ArrayBlockingQueue<ByteArray>(2)
        @Volatile var closed = false

        fun push(jpeg: ByteArray) {
            if (!queue.offer(jpeg)) { queue.poll(); queue.offer(jpeg) }
        }

        fun close() {
            if (closed) return
            closed = true
            runCatching { socket.close() }
            if (mjpegClients.remove(this)) {
                if (!mjpegWanted) lastJpeg = null
                notifyViewers()
            }
        }
    }

    // endregion

    private fun notifyViewers() {
        onViewersChanged(wsClients.map { it.info } + mjpegClients.map { it.info })
    }

    private fun readLine(input: InputStream): String? {
        val sb = StringBuilder()
        while (true) {
            val c = input.read()
            if (c < 0) return if (sb.isEmpty()) null else sb.toString()
            if (c == '\n'.code) return sb.toString().trimEnd('\r')
            if (sb.length > 8192) throw IOException("header too long")
            sb.append(c.toChar())
        }
    }

    private fun parseQuery(q: String): Map<String, String> =
        q.split('&').filter { it.isNotEmpty() }.associate {
            val k = it.substringBefore('=')
            val v = it.substringAfter('=', "")
            runCatching { URLDecoder.decode(k, "UTF-8") to URLDecoder.decode(v, "UTF-8") }.getOrDefault(k to v)
        }
}

private const val OP_TEXT = 0x1
private const val OP_BINARY = 0x2
