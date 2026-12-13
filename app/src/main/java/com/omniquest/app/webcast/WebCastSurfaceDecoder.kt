package com.omniquest.app.webcast

import android.media.MediaCodec
import android.media.MediaFormat
import android.view.Surface
import java.nio.ByteBuffer

/** Hardware-decodes the system Cast stream into the shared GL/encoder pipeline. */
internal class WebCastSurfaceDecoder(
    width: Int,
    height: Int,
    sps: ByteArray,
    pps: ByteArray,
    surface: Surface,
    private val onError: (Throwable) -> Unit
) : AutoCloseable {
    private val codec = MediaCodec.createDecoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
    @Volatile private var active = true
    private val drain: Thread

    init {
        try {
            val prefix = byteArrayOf(0, 0, 0, 1)
            val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, width, height).apply {
                setByteBuffer("csd-0", ByteBuffer.wrap(prefix + sps))
                setByteBuffer("csd-1", ByteBuffer.wrap(prefix + pps))
                setInteger(MediaFormat.KEY_PRIORITY, 0)
                setInteger(MediaFormat.KEY_LOW_LATENCY, 1)
            }
            codec.configure(format, surface, null, 0)
            codec.start()
        } catch (error: Throwable) {
            codec.release()
            throw error
        }
        drain = Thread({
            val result = runCatching {
                val info = MediaCodec.BufferInfo()
                while (active) {
                    val index = codec.dequeueOutputBuffer(info, 10_000)
                    if (index >= 0) codec.releaseOutputBuffer(index, true)
                }
            }
            if (active) result.exceptionOrNull()?.let(onError)
        }, "WebCast-SystemDecode").apply { start() }
    }

    fun offer(bytes: ByteArray) {
        while (active) {
            val index = codec.dequeueInputBuffer(10_000)
            if (index < 0) continue
            val input = checkNotNull(codec.getInputBuffer(index))
            check(input.capacity() >= bytes.size) { "系统投屏视频帧超出硬件解码缓冲" }
            input.clear()
            input.put(bytes)
            codec.queueInputBuffer(index, 0, bytes.size, System.nanoTime() / 1000, 0)
            return
        }
    }

    override fun close() {
        if (!active) return
        active = false
        runCatching { codec.stop() }
        runCatching { drain.join(800) }
        runCatching { codec.release() }
    }
}
