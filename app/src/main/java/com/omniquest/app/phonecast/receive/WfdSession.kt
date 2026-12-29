package com.omniquest.app.phonecast.receive

import java.io.*
import java.net.URI

/** Wi-Fi Display sink, RTSP M1–M7, unprotected MPEG-TS over RTP/UDP. */
internal class WfdSession(private val port: Int, private val hd: Boolean, private val highFps: Boolean = true) {
    private var seq = 0
    private var url = "rtsp://localhost/wfd1.0/streamid=0"
    private var session = ""
    private val pending = mutableMapOf<Int,String>()

    private fun request(method: String): String {
        pending[++seq] = method
        val extra = when(method) {
            "OPTIONS" -> "Require: org.wfa.wfd1.0\r\n"
            "SETUP" -> "Transport: RTP/AVP/UDP;unicast;client_port=$port\r\n"
            else -> "Session: $session\r\n"
        }
        return "$method ${if (method=="OPTIONS") "*" else url} RTSP/1.0\r\nCSeq: $seq\r\n$extra\r\n"
    }

    fun run(input: InputStream, output: OutputStream, play: () -> Unit) {
        val stream = BufferedInputStream(input)
        fun send(s: String) { output.write(s.toByteArray()); output.flush() }
        fun line(): String {
            val s = StringBuilder()
            while (s.length < 4096) {
                val b = stream.read()
                if (b < 0) throw EOFException("发送端已断开")
                if (b == 10) return s.toString().removeSuffix("\r")
                require(b in 32..126 || b == 13 || b == 9)
                s.append(b.toChar())
            }
            error("RTSP 消息过长")
        }
        while (true) {
            val first = line()
            if (first.isEmpty()) continue
            val headers = mutableMapOf<String,String>()
            var count = 0
            while (true) {
                val v = line()
                if (v.isEmpty()) break
                require(++count <= 64)
                headers[v.substringBefore(':').lowercase()] = v.substringAfter(':').trim()
            }
            val cseq = headers.getValue("cseq").toInt()
            val length = headers["content-length"]?.toInt() ?: 0
            require(length in 0..65536)
            val body = String(ByteArray(length).also { DataInputStream(stream).readFully(it) })
            if (first.startsWith("RTSP/")) {
                check(first.startsWith("RTSP/1.0 200")) { "发送端返回 ${first.take(60)}" }
                when (pending.remove(cseq)) {
                    "SETUP" -> {
                        session = headers.getValue("session").substringBefore(';').trim()
                        require(session.matches(Regex("[a-zA-Z0-9_.-]{1,128}")))
                        send(request("PLAY"))
                    }
                    "PLAY" -> play()
                }
                continue
            }
            fun ok(extra: String = "", data: String = "") {
                val fields = if (data.isEmpty()) "" else "Content-Type: text/parameters\r\nContent-Length: ${data.toByteArray().size}\r\n"
                send("RTSP/1.0 200 OK\r\nCSeq: $cseq\r\n$extra$fields\r\n$data")
            }
            when (first.substringBefore(' ')) {
                "OPTIONS" -> {
                    ok("Public: org.wfa.wfd1.0, GET_PARAMETER, SET_PARAMETER\r\n")
                    send(request("OPTIONS"))
                }
                "GET_PARAMETER" -> {
                    // CEA 5/6: 720p30/60; 7/8: 1080p30/60. Include LPCM + AAC + Samsung DeX vendor keys.
                    val formats = when {
                        hd && highFps -> "40 00 02 10 000001e1" // AVC level 4.2 (1080p60)
                        hd -> "38 00 02 04 000000a1"            // AVC level 4.0 (1080p30)
                        highFps -> "30 00 02 02 00000061"       // AVC level 3.2 (720p60)
                        else -> "28 00 02 01 00000021"          // AVC level 3.1 (720p30)
                    }
                    val params = mapOf(
                        "wfd_audio_codecs" to "LPCM 00000003 00, AAC 00000001 00",
                        "wfd_video_formats" to "$formats 00000000 00000000 00 0000 0000 00 none none",
                        "wfd_3d_video_formats" to "none",
                        "wfd_client_rtp_ports" to "RTP/AVP/UDP;unicast $port 0 mode=play",
                        "wfd_content_protection" to "none",
                        "wfd_display_edid" to "none",
                        "wfd_coupled_sink" to "none",
                        "wfd_uibc_capability" to "none",
                        "wfd_connector_type" to "05",
                        "wfd_standby_resume_capability" to "none",
                        "wfd_sec_dex_support" to "1",
                        "wfd_sec_rotation_capability" to "none",
                        "wfd_sec_uibc_capability" to "none"
                    )
                    ok(data = body.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.mapNotNull { key ->
                        params[key]?.let { "$key: $it\r\n" }
                    }.joinToString(""))
                }
                "SET_PARAMETER" -> {
                    val params = body.lineSequence().associate { it.substringBefore(':') to it.substringAfter(':').trim() }
                    params["wfd_presentation_URL"]?.substringBefore(' ')?.let {
                        require(URI(it).scheme == "rtsp")
                        url = it
                    }
                    ok()
                    when (params["wfd_trigger_method"]) {
                        "TEARDOWN" -> return
                        "SETUP" -> send(request("SETUP"))
                        "PLAY", "PAUSE" -> send(request(params.getValue("wfd_trigger_method")))
                    }
                }
                "TEARDOWN" -> { ok(); return }
                else -> send("RTSP/1.0 405 Method Not Allowed\r\nCSeq: $cseq\r\n\r\n")
            }
        }
    }
}

internal fun tsPayload(bytes: ByteArray, length: Int): IntRange? {
    if (length !in 12..bytes.size || bytes[0].toInt() and 192 != 128 || bytes[1].toInt() and 127 != 33) return null
    var start = 12 + 4 * (bytes[0].toInt() and 15)
    if (bytes[0].toInt() and 16 != 0) {
        if (start+4 > length) return null
        start += 4 + 4 * ((bytes[start+2].toInt() and 255)*256 + (bytes[start+3].toInt() and 255))
    }
    val end = length - if (bytes[0].toInt() and 32 != 0) bytes[length-1].toInt() and 255 else 0
    return (start until end).takeIf { start < end && (end-start)%188 == 0 && bytes[start].toInt() == 0x47 }
}
