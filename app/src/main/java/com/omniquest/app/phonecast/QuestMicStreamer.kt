package com.omniquest.app.phonecast

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.NoiseSuppressor
import androidx.core.content.ContextCompat
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.OutputStreamWriter
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Low-latency Quest 3 microphone -> Mac/Windows PCM streamer (48kHz mono 16-bit)
 * with hardware Acoustic Echo Cancellation (AEC) & Noise Suppression (NS).
 */
internal object QuestMicStreamer {
    private const val SAMPLE_RATE = 48000
    private val running = AtomicBoolean(false)
    @Volatile private var workerThread: Thread? = null
    @Volatile private var activeSocket: Socket? = null

    fun hasRecordPermission(context: Context): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    fun start(
        context: Context,
        host: String,
        micPort: Int,
        deviceId: String,
        token: String,
        onStopped: (String?) -> Unit
    ) {
        stop()
        if (!hasRecordPermission(context)) {
            onStopped("未授予头显录音权限（RECORD_AUDIO）")
            return
        }
        running.set(true)
        workerThread = Thread({
            var recorder: AudioRecord? = null
            var aec: AcousticEchoCanceler? = null
            var ns: NoiseSuppressor? = null
            var errorMsg: String? = null
            try {
                val minBuf = AudioRecord.getMinBufferSize(
                    SAMPLE_RATE,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT
                ).coerceAtLeast(3840)

                val rec = AudioRecord(
                    MediaRecorder.AudioSource.VOICE_COMMUNICATION,
                    SAMPLE_RATE,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    minBuf * 2
                )
                if (rec.state != AudioRecord.STATE_INITIALIZED) {
                    throw IllegalStateException("无法初始化头显麦克风")
                }
                recorder = rec

                if (AcousticEchoCanceler.isAvailable()) {
                    aec = runCatching { AcousticEchoCanceler.create(rec.audioSessionId)?.apply { enabled = true } }.getOrNull()
                }
                if (NoiseSuppressor.isAvailable()) {
                    ns = runCatching { NoiseSuppressor.create(rec.audioSessionId)?.apply { enabled = true } }.getOrNull()
                }

                val sock = Socket()
                sock.connect(InetSocketAddress(host, micPort), 5_000)
                sock.tcpNoDelay = true
                activeSocket = sock

                val out = sock.getOutputStream()
                val writer = OutputStreamWriter(out, Charsets.UTF_8)
                val authLine = JSONObject()
                    .put("type", "mic_auth")
                    .put("deviceId", deviceId)
                    .put("token", token)
                    .toString() + "\n"
                writer.write(authLine)
                writer.flush()

                val bis = BufferedInputStream(sock.getInputStream())
                val sb = StringBuilder()
                while (running.get()) {
                    val b = bis.read()
                    if (b == -1) throw IllegalStateException("电脑端关闭了麦克风通道")
                    if (b == '\n'.code) break
                    if (b != '\r'.code) sb.append(b.toChar())
                }

                rec.startRecording()
                val pcmChunk = ByteArray(1920) // 20ms @ 48kHz mono 16-bit
                while (running.get()) {
                    val read = rec.read(pcmChunk, 0, pcmChunk.size)
                    if (read > 0) {
                        out.write(pcmChunk, 0, read)
                    } else if (read < 0) {
                        break
                    }
                }
            } catch (e: Exception) {
                if (running.get()) errorMsg = e.message ?: "头显麦克风传输中断"
            } finally {
                running.set(false)
                runCatching { recorder?.stop() }
                runCatching { recorder?.release() }
                runCatching { aec?.release() }
                runCatching { ns?.release() }
                runCatching { activeSocket?.close() }
                activeSocket = null
                onStopped(errorMsg)
            }
        }, "OmniLink-QuestMicTx").apply {
            isDaemon = true
            start()
        }
    }

    fun stop() {
        running.set(false)
        runCatching { activeSocket?.close() }
        activeSocket = null
        workerThread?.interrupt()
        workerThread = null
    }
}
