package com.omniquest.app

import com.omniquest.core.adb.LocalAdbClient
import com.omniquest.core.model.AdbConnectionState
import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class LocalAdbClientRegressionTest {
    private fun tempKeyDir(): File = Files.createTempDirectory("local-adb-keys").toFile()

    @Test fun handshakeTimeoutIsReportedAsErrorNotAuthorizationFailure() = runBlocking {
        val server = ServerSocket(0, 1, InetAddress.getLoopbackAddress())
        val accepted = AtomicReference<java.net.Socket?>()
        val release = CountDownLatch(1)
        val peer = thread(isDaemon = true) {
            runCatching {
                val socket = server.accept()
                accepted.set(socket)
                release.await(5, TimeUnit.SECONDS)
                socket.close()
            }
        }
        try {
            val client = LocalAdbClient(tempKeyDir())
            val result = client.connect("127.0.0.1", server.localPort, 250)
            assertTrue(result.isFailure)
            assertEquals(AdbConnectionState.ERROR, client.connectionState.value)
            assertNotEquals(AdbConnectionState.UNAUTHORIZED, client.connectionState.value)
        } finally {
            release.countDown()
            accepted.get()?.close()
            server.close()
            peer.join(1000)
        }
    }

    @Test fun cancellingBlockedHandshakeDisconnectsAndKeepsCancellation() = runBlocking {
        val server = ServerSocket(0, 1, InetAddress.getLoopbackAddress())
        val accepted = CountDownLatch(1)
        val release = CountDownLatch(1)
        val peer = thread(isDaemon = true) {
            runCatching {
                val socket = server.accept()
                accepted.countDown()
                release.await(5, TimeUnit.SECONDS)
                socket.close()
            }
        }
        val client = LocalAdbClient(tempKeyDir())
        try {
            val job = launch(Dispatchers.Default) {
                client.connect("127.0.0.1", server.localPort, 10_000)
            }
            assertTrue(accepted.await(3, TimeUnit.SECONDS))
            Thread.sleep(150)
            job.cancelAndJoin()
            assertTrue(job.isCancelled)
            assertEquals(AdbConnectionState.DISCONNECTED, client.connectionState.value)
            assertFalse(client.isConnected)
        } finally {
            release.countDown()
            server.close()
            peer.join(1000)
        }
    }
}
