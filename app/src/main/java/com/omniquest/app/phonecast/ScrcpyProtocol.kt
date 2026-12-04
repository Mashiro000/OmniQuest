package com.omniquest.app.phonecast

import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.charset.StandardCharsets

/**
 * Exact wire protocol definitions for Genymobile/scrcpy v5.0.1 (Apache-2.0).
 */
object ScrcpyProtocol {
    const val SCRCPY_VERSION = "5.0.1"
    const val REMOTE_SERVER_PATH = "/data/local/tmp/omniquest-scrcpy-server.jar"

    // Streamer packet flags (v5.0.1 Streamer.java)
    const val PACKET_FLAG_SESSION: Long = 1L shl 63
    const val PACKET_FLAG_CONFIG: Long = 1L shl 62
    const val PACKET_FLAG_KEY_FRAME: Long = 1L shl 61
    const val PACKET_PTS_MASK: Long = (1L shl 61) - 1L

    // Video codec IDs
    const val CODEC_H264 = 0x68323634
    const val CODEC_H265 = 0x68323635
    const val CODEC_AV1 = 0x00617631

    // Audio codec IDs
    const val CODEC_OPUS = 0x6f707573
    const val CODEC_AAC = 0x00616163
    const val CODEC_RAW = 0x00726177
    const val CODEC_FLAC = 0x666c6163

    // Control message types (Client -> Server)
    const val TYPE_INJECT_KEYCODE = 0
    const val TYPE_INJECT_TEXT = 1
    const val TYPE_INJECT_TOUCH_EVENT = 2
    const val TYPE_INJECT_SCROLL_EVENT = 3
    const val TYPE_BACK_OR_SCREEN_ON = 4
    const val TYPE_EXPAND_NOTIFICATION_PANEL = 5
    const val TYPE_EXPAND_SETTINGS_PANEL = 6
    const val TYPE_COLLAPSE_PANELS = 7
    const val TYPE_GET_CLIPBOARD = 8
    const val TYPE_SET_CLIPBOARD = 9
    const val TYPE_SET_DISPLAY_POWER = 10
    const val TYPE_ROTATE_DEVICE = 11
    const val TYPE_UHID_CREATE = 12
    const val TYPE_UHID_INPUT = 13
    const val TYPE_UHID_DESTROY = 14
    const val TYPE_OPEN_HARD_KEYBOARD_SETTINGS = 15
    const val TYPE_START_APP = 16
    const val TYPE_RESET_VIDEO = 17
    const val TYPE_CAMERA_SET_TORCH = 18
    const val TYPE_CAMERA_ZOOM_IN = 19
    const val TYPE_CAMERA_ZOOM_OUT = 20
    const val TYPE_RESIZE_DISPLAY = 21
    const val TYPE_SCAN_FILE = 22

    // Device message types (Server -> Client)
    const val DEVICE_MSG_TYPE_CLIPBOARD = 0
    const val DEVICE_MSG_TYPE_ACK_CLIPBOARD = 1
    const val DEVICE_MSG_TYPE_UHID_OUTPUT = 2

    sealed interface StreamPacket {
        data class SessionResize(val width: Int, val height: Int, val isClientResize: Boolean) : StreamPacket
        data class MediaFrame(
            val ptsUs: Long,
            val isConfig: Boolean,
            val isKeyFrame: Boolean,
            val data: ByteArray
        ) : StreamPacket
    }

    sealed interface DeviceMessage {
        data class Clipboard(val text: String) : DeviceMessage
        data class AckClipboard(val sequence: Long) : DeviceMessage
        data class UhidOutput(val id: Int, val data: ByteArray) : DeviceMessage
    }

    /**
     * Reads one video/audio packet from a scrcpy v5.0.1 stream socket.
     * Handles both 12-byte `PACKET_FLAG_SESSION` resize headers (no payload) and media frames.
     */
    @Throws(IOException::class)
    fun readStreamPacket(dis: DataInputStream): StreamPacket {
        val ptsAndFlags = dis.readLong()
        val thirdWord = dis.readInt()
        if ((ptsAndFlags and PACKET_FLAG_SESSION) != 0L) {
            val flags = (ptsAndFlags ushr 32).toInt()
            val width = (ptsAndFlags and 0xFFFFFFFFL).toInt()
            val height = thirdWord
            return StreamPacket.SessionResize(
                width = width,
                height = height,
                isClientResize = (flags and 1) != 0
            )
        }
        val size = thirdWord
        if (size < 0 || size > 16 * 1024 * 1024) {
            throw IOException("Invalid scrcpy packet size: $size")
        }
        val payload = ByteArray(size)
        dis.readFully(payload)
        val isConfig = (ptsAndFlags and PACKET_FLAG_CONFIG) != 0L
        val isKeyFrame = (ptsAndFlags and PACKET_FLAG_KEY_FRAME) != 0L
        val ptsUs = if (isConfig) 0L else (ptsAndFlags and PACKET_PTS_MASK)
        return StreamPacket.MediaFrame(ptsUs, isConfig, isKeyFrame, payload)
    }

    @Throws(IOException::class)
    fun readDeviceMessage(dis: DataInputStream): DeviceMessage {
        val type = dis.readUnsignedByte()
        return when (type) {
            DEVICE_MSG_TYPE_CLIPBOARD -> {
                val len = dis.readInt()
                if (len < 0 || len > 512 * 1024) throw IOException("Invalid clipboard len: $len")
                val raw = ByteArray(len)
                dis.readFully(raw)
                DeviceMessage.Clipboard(String(raw, StandardCharsets.UTF_8))
            }
            DEVICE_MSG_TYPE_ACK_CLIPBOARD -> {
                val seq = dis.readLong()
                DeviceMessage.AckClipboard(seq)
            }
            DEVICE_MSG_TYPE_UHID_OUTPUT -> {
                val id = dis.readUnsignedShort()
                val len = dis.readUnsignedShort()
                val raw = ByteArray(len)
                dis.readFully(raw)
                DeviceMessage.UhidOutput(id, raw)
            }
            else -> throw IOException("Unknown scrcpy device message type: $type")
        }
    }

    fun writeInjectKeycode(dos: DataOutputStream, action: Int, keycode: Int, repeat: Int = 0, metaState: Int = 0) {
        val bb = ByteBuffer.allocate(14)
            .put(TYPE_INJECT_KEYCODE.toByte())
            .put(action.toByte())
            .putInt(keycode)
            .putInt(repeat)
            .putInt(metaState)
        dos.write(bb.array())
        dos.flush()
    }

    fun writeInjectText(dos: DataOutputStream, text: String) {
        val raw = text.toByteArray(StandardCharsets.UTF_8)
        val len = raw.size.coerceAtMost(300)
        val bb = ByteBuffer.allocate(5 + len)
            .put(TYPE_INJECT_TEXT.toByte())
            .putInt(len)
            .put(raw, 0, len)
        dos.write(bb.array())
        dos.flush()
    }

    fun writeInjectTouch(
        dos: DataOutputStream,
        action: Int,
        pointerId: Long,
        x: Int,
        y: Int,
        screenWidth: Int,
        screenHeight: Int,
        pressure: Float,
        actionButton: Int = 0,
        buttons: Int = 0
    ) {
        val pressureU16 = (pressure.coerceIn(0f, 1f) * 65535f).toInt().toShort()
        val bb = ByteBuffer.allocate(32)
            .put(TYPE_INJECT_TOUCH_EVENT.toByte())
            .put(action.toByte())
            .putLong(pointerId)
            .putInt(x)
            .putInt(y)
            .putShort(screenWidth.toShort())
            .putShort(screenHeight.toShort())
            .putShort(pressureU16)
            .putInt(actionButton)
            .putInt(buttons)
        dos.write(bb.array())
        dos.flush()
    }

    fun writeInjectScroll(
        dos: DataOutputStream,
        x: Int,
        y: Int,
        screenWidth: Int,
        screenHeight: Int,
        hScroll: Float,
        vScroll: Float,
        buttons: Int = 0
    ) {
        fun floatToI16(v: Float): Short {
            val norm = (v / 16f).coerceIn(-1f, 1f)
            return (norm * 32767f).toInt().toShort()
        }
        val bb = ByteBuffer.allocate(21)
            .put(TYPE_INJECT_SCROLL_EVENT.toByte())
            .putInt(x)
            .putInt(y)
            .putShort(screenWidth.toShort())
            .putShort(screenHeight.toShort())
            .putShort(floatToI16(hScroll))
            .putShort(floatToI16(vScroll))
            .putInt(buttons)
        dos.write(bb.array())
        dos.flush()
    }

    fun writeBackOrScreenOn(dos: DataOutputStream, action: Int) {
        dos.writeByte(TYPE_BACK_OR_SCREEN_ON)
        dos.writeByte(action)
        dos.flush()
    }

    fun writeEmptyCommand(dos: DataOutputStream, type: Int) {
        dos.writeByte(type)
        dos.flush()
    }

    fun writeSetDisplayPower(dos: DataOutputStream, on: Boolean) {
        dos.writeByte(TYPE_SET_DISPLAY_POWER)
        dos.writeBoolean(on)
        dos.flush()
    }

    fun writeSetClipboard(dos: DataOutputStream, sequence: Long, text: String, paste: Boolean) {
        val raw = text.toByteArray(StandardCharsets.UTF_8)
        val bb = ByteBuffer.allocate(14 + raw.size)
            .put(TYPE_SET_CLIPBOARD.toByte())
            .putLong(sequence)
            .put(if (paste) 1 else 0)
            .putInt(raw.size)
            .put(raw)
        dos.write(bb.array())
        dos.flush()
    }

    fun writeStartApp(dos: DataOutputStream, packageName: String) {
        val raw = packageName.toByteArray(StandardCharsets.UTF_8)
        if (raw.size > 255) return
        val bb = ByteBuffer.allocate(2 + raw.size)
            .put(TYPE_START_APP.toByte())
            .put(raw.size.toByte())
            .put(raw)
        dos.write(bb.array())
        dos.flush()
    }

    /**
     * Live virtual display resize (`flex_display=true`, scrcpy v5.0.1 TYPE_RESIZE_DISPLAY = 21).
     */
    fun writeResizeDisplay(dos: DataOutputStream, width: Int, height: Int) {
        val w = (width.coerceIn(320, 3840) and 0xFFF8)
        val h = (height.coerceIn(320, 3840) and 0xFFF8)
        val bb = ByteBuffer.allocate(5)
            .put(TYPE_RESIZE_DISPLAY.toByte())
            .putShort(w.toShort())
            .putShort(h.toShort())
        dos.write(bb.array())
        dos.flush()
    }

    fun writeScanFile(dos: DataOutputStream, path: String) {
        val raw = path.toByteArray(StandardCharsets.UTF_8)
        val bb = ByteBuffer.allocate(5 + raw.size)
            .put(TYPE_SCAN_FILE.toByte())
            .putInt(raw.size)
            .put(raw)
        dos.write(bb.array())
        dos.flush()
    }
}
