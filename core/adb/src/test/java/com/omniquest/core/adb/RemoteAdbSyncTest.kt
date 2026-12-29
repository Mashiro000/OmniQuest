package com.omniquest.core.adb

import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test

class RemoteAdbSyncTest {
    private fun buffer(size: Int) = ByteBuffer.allocate(size).order(ByteOrder.LITTLE_ENDIAN)
    private fun sync(id: String, value: Int) = buffer(8).put(id.toByteArray()).putInt(value).array()

    @Test(timeout = 15000)
    fun streamingRoundTripAndCancel() = runBlocking {
        val source = ByteArray(3 * 65536 + 77) { (it % 251).toByte() }
        ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { server ->
            val waiting = CompletableDeferred<Unit>()
            val peer = launch(Dispatchers.IO) {
                server.accept().use { socket ->
                    socket.soTimeout = 5000
                    val input = DataInputStream(socket.getInputStream())
                    var stream = 0
                    fun send(cmd: String, body: ByteArray = byteArrayOf()) {
                        val tag = buffer(4).put(cmd.toByteArray()).getInt(0)
                        val cnxn = cmd == "CNXN"
                        val header = buffer(24).putInt(tag).putInt(if (cnxn) 0x01000001 else 33)
                            .putInt(if (cnxn) 1048576 else stream).putInt(body.size).putInt(0).putInt(tag.inv())
                        socket.getOutputStream().write(header.array() + body)
                    }
                    fun read(cmd: String): ByteArray {
                        val h = buffer(24)
                        input.readFully(h.array())
                        assertEquals(cmd, String(h.array(),0,4))
                        stream = h.getInt(4)
                        val body = ByteArray(h.getInt(12))
                        input.readFully(body)
                        if (cmd == "WRTE" || cmd == "OPEN") send("OKAY")
                        return body
                    }
                    read("CNXN")
                    send("CNXN","device::\u0000".toByteArray())
                    assertEquals("sync:\u0000",String(read("OPEN")))
                    assertEquals("SEND",String(read("WRTE"),0,4))
                    read("WRTE")
                    val pushed = ByteArrayOutputStream()
                    while (String(read("WRTE"),0,4) == "DATA") pushed.write(read("WRTE"))
                    assertArrayEquals(source,pushed.toByteArray())
                    send("WRTE",sync("OKAY",0))
                    read("OKAY")
                    read("CLSE")

                    repeat(2) { attempt ->
                        read("OPEN")
                        assertEquals("RECV",String(read("WRTE"),0,4))
                        read("WRTE")
                        if (attempt == 0) {
                            for (start in source.indices step 65536) {
                                val chunk = source.copyOfRange(start,minOf(start+65536,source.size))
                                send("WRTE",sync("DATA",chunk.size)+chunk)
                                read("OKAY")
                            }
                            send("WRTE",sync("DONE",0))
                            read("OKAY")
                        } else waiting.complete(Unit)
                        read("CLSE")
                    }
                }
            }
            RemoteAdbClient(File(".")).use { adb ->
                adb.connect("127.0.0.1",server.localPort).getOrThrow()
                val path = "/sdcard/Download/测试.bin"
                var sent = 0L
                adb.pushFileFromStream(source.inputStream(),path) { sent+=it }.getOrThrow()
                assertEquals(source.size.toLong(),sent)
                val result = ByteArrayOutputStream()
                var received = 0L
                adb.pullFileToStream(path,result) { received+=it }.getOrThrow()
                assertEquals(sent,received)
                assertArrayEquals(source,result.toByteArray())
                val pending = launch { adb.pullFileToStream(path,result).getOrThrow() }
                waiting.await()
                pending.cancelAndJoin()
                assertTrue(pending.isCancelled)
                peer.join()
            }
        }
    }
}
