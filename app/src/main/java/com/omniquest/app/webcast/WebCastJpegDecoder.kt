package com.omniquest.app.webcast

import android.media.MediaCodec
import android.media.MediaFormat
import java.nio.ByteBuffer

/** Decodes the shared ADB bitstream only while a compatibility viewer is connected. */
internal class WebCastJpegDecoder(
    width: Int,
    height: Int,
    fps: Int,
    sps: ByteArray,
    pps: ByteArray,
    wanted: () -> Boolean,
    onJpeg: (ByteArray) -> Unit
) : AutoCloseable {
    private val gl = WebCastGlPipeline(width, height, fps, null, wanted, onJpeg)
    private val codec: MediaCodec
    private val info = MediaCodec.BufferInfo()
    private var waitingKey = true

    init {
        try {
            gl.start()
            val decoder = MediaCodec.createDecoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
            try {
                val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, width, height)
                val startCode = byteArrayOf(0, 0, 0, 1)
                format.setByteBuffer("csd-0", ByteBuffer.wrap(startCode + sps))
                format.setByteBuffer("csd-1", ByteBuffer.wrap(startCode + pps))
                decoder.configure(format, gl.inputSurface, null, 0)
                decoder.start()
            } catch (e: Exception) {
                decoder.release()
                throw e
            }
            codec = decoder
        } catch (e: Exception) {
            gl.release()
            throw e
        }
    }

    fun offer(frame: ByteArray, ptsUs: Long, key: Boolean) {
        while (true) {
            val index = codec.dequeueOutputBuffer(info, 0)
            if (index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) continue
            if (index < 0) break
            codec.releaseOutputBuffer(index, true)
        }

        if (waitingKey && !key) return
        val index = codec.dequeueInputBuffer(0)
        if (index < 0) {
            waitingKey = true
            return
        }
        val buffer = checkNotNull(codec.getInputBuffer(index))
        check(buffer.remaining() >= frame.size) { "ADB 录屏解码缓冲区不足" }
        buffer.put(frame)
        codec.queueInputBuffer(index, 0, frame.size, ptsUs, 0)
        waitingKey = false
    }

    override fun close() {
        runCatching { codec.stop() }
        runCatching { codec.release() }
        gl.release()
    }
}
