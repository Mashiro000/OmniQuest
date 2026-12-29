package com.omniquest.app.phonecast

import android.system.Os
import android.system.OsConstants
import java.io.BufferedReader
import java.io.FileDescriptor
import java.io.InputStreamReader
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Standalone shell-privileged daemon launched via Shizuku (`app_process`) that opens `/dev/uhid`
 * and registers a standard Linux USB HID Virtual Mouse + Keyboard (same open-source Linux UHID ABI
 * used by scrcpy --mouse=uhid). Horizon OS treats the UHID mouse as a real physical hardware mouse
 * and natively renders the 3D spatial cursor across all Quest windows.
 *
 * Stdin protocol (1 line per command):
 *   M <buttonsMask> <dx> <dy> <wheel>
 *   K <modMask> <hidUsageCode>
 *   Q
 */
object QuestUhidDaemon {
    // Linux <linux/uhid.h> constants (64-bit / 32-bit identical for CREATE2 & INPUT2 header)
    private const val UHID_DESTROY = 1
    private const val UHID_CREATE2 = 11
    private const val UHID_INPUT2 = 12
    private const val BUS_VIRTUAL: Short = 0x06

    // Standard USB HID Boot Mouse Report Descriptor (3 buttons + X/Y rel + Wheel)
    private val MOUSE_REPORT_DESC = byteArrayOf(
        0x05, 0x01,       // Usage Page (Generic Desktop)
        0x09, 0x02,       // Usage (Mouse)
        0xA1.toByte(), 0x01, // Collection (Application)
        0x09, 0x01,       //   Usage (Pointer)
        0xA1.toByte(), 0x00, //   Collection (Physical)
        0x05, 0x09,       //     Usage Page (Buttons)
        0x19, 0x01,       //     Usage Minimum (1)
        0x29, 0x03,       //     Usage Maximum (3)
        0x15, 0x00,       //     Logical Minimum (0)
        0x25, 0x01,       //     Logical Maximum (1)
        0x95.toByte(), 0x03, //     Report Count (3)
        0x75, 0x01,       //     Report Size (1)
        0x81.toByte(), 0x02, //     Input (Data, Var, Abs)
        0x95.toByte(), 0x01, //     Report Count (1)
        0x75, 0x05,       //     Report Size (5)
        0x81.toByte(), 0x01, //     Input (Const)
        0x05, 0x01,       //     Usage Page (Generic Desktop)
        0x09, 0x30,       //     Usage (X)
        0x09, 0x31,       //     Usage (Y)
        0x09, 0x38,       //     Usage (Wheel)
        0x15, 0x81.toByte(), //     Logical Minimum (-127)
        0x25, 0x7F,       //     Logical Maximum (127)
        0x75, 0x08,       //     Report Size (8)
        0x95.toByte(), 0x03, //     Report Count (3)
        0x81.toByte(), 0x06, //     Input (Data, Var, Rel)
        0xC0.toByte(),    //   End Collection
        0xC0.toByte()     // End Collection
    )

    // Standard USB HID Boot Keyboard Report Descriptor (8-byte report: mod, reserved, 6 keys)
    private val KEYBOARD_REPORT_DESC = byteArrayOf(
        0x05, 0x01,       // Usage Page (Generic Desktop)
        0x09, 0x06,       // Usage (Keyboard)
        0xA1.toByte(), 0x01, // Collection (Application)
        0x05, 0x07,       //   Usage Page (Keyboard/Keypad)
        0x19, 0xE0.toByte(), //   Usage Minimum (Left Control)
        0x29, 0xE7.toByte(), //   Usage Maximum (Right GUI)
        0x15, 0x00,       //   Logical Minimum (0)
        0x25, 0x01,       //   Logical Maximum (1)
        0x75, 0x01,       //   Report Size (1)
        0x95.toByte(), 0x08, //   Report Count (8)
        0x81.toByte(), 0x02, //   Input (Data, Var, Abs)
        0x95.toByte(), 0x01, //   Report Count (1)
        0x75, 0x08,       //   Report Size (8)
        0x81.toByte(), 0x01, //   Input (Const)
        0x95.toByte(), 0x06, //   Report Count (6)
        0x75, 0x08,       //   Report Size (8)
        0x15, 0x00,       //   Logical Minimum (0)
        0x25, 0x65,       //   Logical Maximum (101)
        0x05, 0x07,       //   Usage Page (Keyboard/Keypad)
        0x19, 0x00,       //   Usage Minimum (0)
        0x29, 0x65,       //   Usage Maximum (101)
        0x81.toByte(), 0x00, //   Input (Data, Array)
        0xC0.toByte()     // End Collection
    )

    @JvmStatic
    fun main(args: Array<String>) {
        var mouseFd: FileDescriptor? = null
        var kbFd: FileDescriptor? = null
        try {
            mouseFd = openAndCreateUhid("OmniQuest Virtual Mouse", 0x18D1, 0x4EE8, MOUSE_REPORT_DESC)
            kbFd = runCatching {
                openAndCreateUhid("OmniQuest Virtual Keyboard", 0x18D1, 0x4EE9, KEYBOARD_REPORT_DESC)
            }.getOrNull()
            println("READY")
            System.out.flush()

            val reader = BufferedReader(InputStreamReader(System.`in`))
            while (true) {
                val line = reader.readLine() ?: break
                if (line.isEmpty()) continue
                when (line[0]) {
                    'Q' -> break
                    'M' -> {
                        val parts = line.split(' ')
                        if (parts.size >= 5) {
                            val btn = parts[1].toIntOrNull() ?: 0
                            val dx = (parts[2].toIntOrNull() ?: 0).coerceIn(-127, 127)
                            val dy = (parts[3].toIntOrNull() ?: 0).coerceIn(-127, 127)
                            val wheel = (parts[4].toIntOrNull() ?: 0).coerceIn(-127, 127)
                            val report = byteArrayOf(btn.toByte(), dx.toByte(), dy.toByte(), wheel.toByte())
                            writeUhidInput2(mouseFd, report)
                        }
                    }
                    'K' -> {
                        val kfd = kbFd ?: continue
                        val parts = line.split(' ')
                        if (parts.size >= 3) {
                            val mod = parts[1].toIntOrNull() ?: 0
                            val usage = parts[2].toIntOrNull() ?: 0
                            val report = byteArrayOf(mod.toByte(), 0, usage.toByte(), 0, 0, 0, 0, 0)
                            writeUhidInput2(kfd, report)
                        }
                    }
                }
            }
        } catch (t: Throwable) {
            println("ERR:${t.javaClass.simpleName}:${t.message}")
            System.out.flush()
        } finally {
            mouseFd?.let { runCatching { destroyUhid(it); Os.close(it) } }
            kbFd?.let { runCatching { destroyUhid(it); Os.close(it) } }
        }
    }

    private fun openAndCreateUhid(name: String, vendor: Int, product: Int, reportDesc: ByteArray): FileDescriptor {
        val fd = Os.open("/dev/uhid", OsConstants.O_RDWR or OsConstants.O_CLOEXEC, 0)
        // struct uhid_event: u32 type (4) + uhid_create2_req:
        //   u8 name[128] (4..131), u8 phys[64] (132..195), u8 uniq[64] (196..259),
        //   u16 rd_size (260..261), u16 bus (262..263), u32 vendor (264..267),
        //   u32 product (268..271), u32 version (272..275), u32 country (276..279),
        //   u8 rd_data[4096] (280..4375) -> total 4380 bytes
        val buf = ByteBuffer.allocate(4380).order(ByteOrder.LITTLE_ENDIAN)
        buf.putInt(0, UHID_CREATE2)
        val nameBytes = name.toByteArray(Charsets.UTF_8)
        for (i in 0 until minOf(nameBytes.size, 127)) buf.put(4 + i, nameBytes[i])
        buf.putShort(260, reportDesc.size.toShort())
        buf.putShort(262, BUS_VIRTUAL)
        buf.putInt(264, vendor)
        buf.putInt(268, product)
        buf.putInt(272, 1)
        buf.putInt(276, 0)
        for (i in reportDesc.indices) buf.put(280 + i, reportDesc[i])
        val arr = buf.array()
        Os.write(fd, arr, 0, arr.size)
        return fd
    }

    private fun writeUhidInput2(fd: FileDescriptor, report: ByteArray) {
        // struct uhid_event: u32 type (4) + u16 size (2) + u8 data[4096]
        val buf = ByteBuffer.allocate(6 + report.size).order(ByteOrder.LITTLE_ENDIAN)
        buf.putInt(0, UHID_INPUT2)
        buf.putShort(4, report.size.toShort())
        for (i in report.indices) buf.put(6 + i, report[i])
        val arr = buf.array()
        Os.write(fd, arr, 0, arr.size)
    }

    private fun destroyUhid(fd: FileDescriptor) {
        val buf = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN)
        buf.putInt(0, UHID_DESTROY)
        Os.write(fd, buf.array(), 0, 4)
    }
}
