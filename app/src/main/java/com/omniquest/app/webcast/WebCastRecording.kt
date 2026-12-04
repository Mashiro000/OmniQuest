package com.omniquest.app.webcast

import android.content.ContentValues
import android.content.Context
import android.os.SystemClock
import android.provider.MediaStore
import java.nio.ByteBuffer
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.TimeUnit

/** Writes a local fragmented MP4 from the same samples used by the live viewers. */
internal class WebCastRecording(
    private val context: Context,
    private val init: ByteArray,
    private val onFinished: (String?, String?) -> Unit
) {
    val startedMs = SystemClock.elapsedRealtime()
    private val queue = ArrayBlockingQueue<ByteArray>(120)
    @Volatile private var stopping = false
    @Volatile private var storageSlow = false
    private var videoBase = -1L

    @Synchronized
    fun offer(fragment: ByteArray, key: Boolean, audio: Boolean) {
        if (stopping) return
        // The shared muxer emits one track per fragment with a version-1 tfdt.
        val data = ByteBuffer.wrap(fragment)
        val time = data.getLong(60)
        if (videoBase < 0) {
            if (audio || !key) return
            videoBase = time
        }
        val base = if (audio) videoBase * 48_000 / 90_000 else videoBase
        if (time < base) return
        val adjusted = fragment.copyOf()
        ByteBuffer.wrap(adjusted).putLong(60, time - base)
        if (!queue.offer(adjusted)) {
            storageSlow = true
            stopping = true
        }
    }

    fun stop() {
        stopping = true
    }

    fun start() {
        Thread(::writeFile, "WebCast-Recording").apply { isDaemon = true; start() }
    }

    private fun writeFile() {
        val resolver = context.contentResolver
        val name = "OmniLink-${System.currentTimeMillis()}.mp4"
        var uri: android.net.Uri? = null
        val result = runCatching {
            val first = queue.poll(1, TimeUnit.SECONDS)
                ?: waitForFirstFrame()
                ?: error("录制未收到关键帧")
            uri = checkNotNull(resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, ContentValues().apply {
                put(MediaStore.Video.Media.DISPLAY_NAME, name)
                put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
                put(MediaStore.Video.Media.RELATIVE_PATH, "Movies/OmniLink")
                put(MediaStore.Video.Media.IS_PENDING, 1)
            }))
            val entry = checkNotNull(uri)
            checkNotNull(resolver.openOutputStream(entry)).buffered().use { out ->
                out.write(init)
                out.write(first)
                while (!stopping || queue.isNotEmpty()) {
                    queue.poll(150, TimeUnit.MILLISECONDS)?.let(out::write)
                }
            }
            resolver.update(entry, ContentValues().apply { put(MediaStore.Video.Media.IS_PENDING, 0) }, null, null)
            "Movies/OmniLink/$name"
        }
        stopping = true
        if (result.isFailure) uri?.let { runCatching { resolver.delete(it, null, null) } }
        onFinished(result.getOrNull(), result.exceptionOrNull()?.message
            ?: if (storageSlow) "存储写入跟不上，已保存停止前的片段" else null)
    }

    private fun waitForFirstFrame(): ByteArray? {
        val deadline = SystemClock.elapsedRealtime() + 12_000
        while (!stopping && SystemClock.elapsedRealtime() < deadline) {
            queue.poll(150, TimeUnit.MILLISECONDS)?.let { return it }
        }
        return null
    }
}
