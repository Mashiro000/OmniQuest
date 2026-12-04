package com.omniquest.app.webcast

import android.os.ParcelFileDescriptor
import rikka.shizuku.Shizuku
import moe.shizuku.server.IRemoteProcess
import moe.shizuku.server.IShizukuService
import java.io.ByteArrayOutputStream

/** Reads the shell encoder's Annex-B access units without writing a recording to disk. */
internal class AdbWebCastSource(width: Int, height: Int, bitrateMbps: Int) : AutoCloseable {
    private val process: IRemoteProcess
    private val input: ParcelFileDescriptor.AutoCloseInputStream

    init {
        val binder = Shizuku.getBinder()?.takeIf { it.pingBinder() } ?: error("请先启动内置 Shizuku")
        process = IShizukuService.Stub.asInterface(binder).newProcess(
            arrayOf("screenrecord", "--output-format=h264", "--size", "${width}x$height",
                "--bit-rate", (bitrateMbps * 1_000_000).toString(), "--time-limit", "0", "-"),
            null, null
        )
        try {
            input = ParcelFileDescriptor.AutoCloseInputStream(process.inputStream)
            process.outputStream?.close()
            Thread({
                runCatching { ParcelFileDescriptor.AutoCloseInputStream(process.errorStream).use {
                    val discard = ByteArray(4096)
                    while (it.read(discard) >= 0) Unit
                } }
            }, "WebCast-ADB-stderr").apply { isDaemon = true; start() }
        } catch (e: Exception) {
            runCatching { process.destroy() }
            throw e
        }
    }

    fun read(
        onConfig: (ByteArray, ByteArray) -> Unit,
        onFrame: (ByteArray, Boolean) -> Unit
    ) {
        val nal = ByteArrayOutputStream()
        val frame = ByteArrayOutputStream()
        var started = false
        var zeros = 0
        val startCode = byteArrayOf(0, 0, 0, 1)
        var sps: ByteArray? = null
        var pps: ByteArray? = null
        var configured = false
        var hasSlice = false
        var key = false

        fun flushFrame() {
            if (hasSlice && configured) onFrame(frame.toByteArray(), key)
            frame.reset()
            hasSlice = false
            key = false
        }

        fun finishNal() {
            val bytes = nal.toByteArray()
            nal.reset()
            if (bytes.isEmpty()) return
            val type = bytes[0].toInt() and 31
            val slice = type == 1 || type == 5
            val firstSlice = slice && bytes.size > 1 && (bytes[1].toInt() and 0x80) != 0
            if (hasSlice && (firstSlice || type in 6..9)) flushFrame()
            when (type) {
                7 -> sps = bytes
                8 -> pps = bytes
                9 -> Unit
                else -> {
                    frame.write(startCode)
                    frame.write(bytes)
                    check(frame.size() <= MAX_UNIT_SIZE) { "ADB 录屏帧过大" }
                    hasSlice = hasSlice || slice
                    key = key || type == 5
                }
            }
            if (!configured) {
                val sequence = sps
                val picture = pps
                if (sequence != null && sequence.size >= 4 && picture != null) {
                    onConfig(sequence, picture)
                    configured = true
                }
            }
        }

        val stream = input.buffered(64 * 1024)
        val prefix = ByteArrayOutputStream()
        while (true) {
            val byte = stream.read()
            if (byte == -1) break
            if (byte == 0) {
                zeros++
            } else if (byte == 1 && zeros >= 2) {
                if (started) finishNal()
                started = true
                zeros = 0
            } else {
                if (started) {
                    check(zeros + nal.size() < MAX_UNIT_SIZE) { "ADB 录屏编码数据过大" }
                    repeat(zeros) { nal.write(0) }
                    nal.write(byte)
                } else if (prefix.size() < 256) {
                    prefix.write(byte)
                }
                zeros = 0
            }
        }
        finishNal()
        if (!configured) {
            val detail = prefix.toString(Charsets.UTF_8.name()).trim()
            error(when {
                "INVALID_LAYER_STACK" in detail -> "头显当前没有可录制的画面，请戴上并唤醒头显后重试"
                detail.isBlank() -> "ADB 录屏未输出视频，请确认头显已唤醒"
                else -> detail
            })
        }
        flushFrame()
    }

    override fun close() {
        runCatching { process.destroy() }
        runCatching { input.close() }
    }

    private companion object {
        const val MAX_UNIT_SIZE = 8 * 1024 * 1024
    }
}
