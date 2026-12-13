package com.omniquest.app.webcast

import android.os.ParcelFileDescriptor
import rikka.shizuku.Shizuku
import moe.shizuku.server.IRemoteProcess
import moe.shizuku.server.IShizukuService
import java.io.ByteArrayOutputStream

/**
 * 读取 shell 编码器输出的 Annex-B 访问单元，不落盘。
 *
 * 采集的是**物理显示输出**（Quest 3 为 4128×2208，左右眼并排，含光学畸变），
 * 不是系统合成器画面。`--size` 只决定编码输出尺寸，与源细节无关：
 * 输出大于物理显示时属于放大输出，调用方必须如实标注。
 */
internal class AdbWebCastSource(
    width: Int,
    height: Int,
    bitrateMbps: Int,
    refreshRate: Int,
    /** 物理显示尺寸，用于如实上报源尺寸与判断是否放大。 */
    private val displayWidth: Int = 0,
    private val displayHeight: Int = 0
) : AutoCloseable {
    private val process: IRemoteProcess
    private val control: ParcelFileDescriptor.AutoCloseOutputStream?
    private val input: ParcelFileDescriptor.AutoCloseInputStream

    /** 采集源（物理显示）尺寸；未知时为 0。 */
    val sourceWidth: Int get() = displayWidth
    val sourceHeight: Int get() = displayHeight

    init {
        val binder = Shizuku.getBinder()?.takeIf { it.pingBinder() } ?: error("请先启动内置 Shizuku")
        require(refreshRate in webCastAdbRefreshRates)
        require(width > 0 && height > 0) { "ADB 录屏尺寸无效" }
        val record = arrayOf("screenrecord", "--output-format=h264", "--size", "${width}x$height",
            "--bit-rate", (bitrateMbps * 1_000_000).toString(), "--time-limit", "0", "-")
        val command = if (refreshRate == 0) record
            else arrayOf("sh", "-c", REFRESH_DURING_CAPTURE, "omnilink-capture", refreshRate.toString()) + record
        process = IShizukuService.Stub.asInterface(binder).newProcess(command, null, null)
        try {
            control = if (refreshRate == 0) {
                process.outputStream?.close()
                null
            } else ParcelFileDescriptor.AutoCloseOutputStream(process.outputStream)
            input = ParcelFileDescriptor.AutoCloseInputStream(process.inputStream)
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

        val chunk = ByteArray(64 * 1024)
        val prefix = ByteArrayOutputStream()
        while (true) {
            val count = input.read(chunk)
            if (count < 0) break
            for (i in 0 until count) {
                val byte = chunk[i].toInt() and 0xFF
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
        runCatching { control?.close() }
        if (control == null || !runCatching { process.waitForTimeout(800, "MILLISECONDS") }.getOrDefault(false)) {
            runCatching { process.destroy() }
        }
        runCatching { input.close() }
    }

    private companion object {
        // Keep stdin open for the lifetime of the session. EOF lets the shell restore the value
        // even when the app process is killed. Avoid overwriting a concurrent refresh-rate change.
        val REFRESH_DURING_CAPTURE = """
            rate="${'$'}1"
            shift
            prop=debug.oculus.refreshRate
            original="${'$'}(getprop "${'$'}prop")"
            capture=
            watcher=
            cleanup() {
                [ -z "${'$'}capture" ] || kill "${'$'}capture" 2>/dev/null
                [ -z "${'$'}watcher" ] || kill "${'$'}watcher" 2>/dev/null
                if [ "${'$'}(getprop "${'$'}prop")" = "${'$'}rate" ]; then
                    setprop "${'$'}prop" "${'$'}original"
                fi
            }
            trap cleanup EXIT
            trap 'exit 143' TERM HUP INT
            if ! setprop "${'$'}prop" "${'$'}rate"; then
                echo "Cannot set headset refresh rate to ${'$'}rate Hz"
                exit 1
            fi
            "${'$'}@" </dev/null &
            capture=${'$'}!
            exec 3<&0
            (cat <&3 >/dev/null; kill "${'$'}capture" 2>/dev/null) &
            watcher=${'$'}!
            wait "${'$'}capture"
        """.trimIndent()

        const val MAX_UNIT_SIZE = 8 * 1024 * 1024
    }
}
