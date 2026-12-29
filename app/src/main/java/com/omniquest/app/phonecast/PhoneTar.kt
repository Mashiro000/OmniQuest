package com.omniquest.app.phonecast

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.DataInputStream
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer

/**
 * Only forward the daemon's regular files and directories to the single privileged tar process.
 * No links, devices, absolute paths, PAX overrides or unbounded metadata allocations.
 */
internal suspend fun relayTar(input: InputStream, out: OutputStream, progress: (Long) -> Unit) {
    val data = DataInputStream(input)
    val header = ByteArray(512)
    val buffer = ByteArray(131072)
    var longName = false

    fun field(offset: Int, length: Int) =
        String(header, offset, length, Charsets.UTF_8).substringBefore('\u0000')

    while (true) {
        currentCoroutineContext().ensureActive()
        data.readFully(header)
        if (header.all { it == 0.toByte() }) {
            data.readFully(header)
            require(!longName && header.all { it == 0.toByte() })
            out.write(header)
            out.write(header)
            return
        }
        val checksum = field(148, 8).trim().toInt(8)
        require(header.indices.sumOf { if (it in 148..155) 32 else header[it].toInt() and 255 } == checksum)
        require(field(257, 6) == "ustar" && header.sliceArray(345..511).all { it == 0.toByte() })
        val size = if (header[124] == Byte.MIN_VALUE) {
            require((125..127).all { header[it] == 0.toByte() })
            ByteBuffer.wrap(header).getLong(128)
        } else {
            val octal = field(124, 12)
            require(octal.length == 11 && header[135] == 0.toByte())
            octal.toLong(8)
        }
        require(size >= 0)
        val name = field(0, 100)
        val type = header[156].toInt().toChar()
        if (type == 'L') {
            require(!longName && name == "././@LongLink" && size in 2..4096)
            val padded = ((size + 511) / 512 * 512).toInt()
            data.readFully(buffer, 0, padded)
            require(buffer[size.toInt() - 1] == 0.toByte())
            require(safeRelative(String(buffer, 0, size.toInt() - 1, Charsets.UTF_8)))
            out.write(header)
            out.write(buffer, 0, padded)
            longName = true
            continue
        }
        require(safeRelative(name) && (!longName || name == "long-name"))
        longName = false
        require(type == '0' || type == '5' && size == 0L)
        out.write(header)
        var remaining = size
        while (remaining > 0) {
            currentCoroutineContext().ensureActive()
            val n = minOf(remaining, buffer.size.toLong()).toInt()
            data.readFully(buffer, 0, n)
            out.write(buffer, 0, n)
            progress(n.toLong())
            remaining -= n
        }
        val padding = ((512 - size % 512) % 512).toInt()
        data.readFully(buffer, 0, padding)
        out.write(buffer, 0, padding)
    }
}
