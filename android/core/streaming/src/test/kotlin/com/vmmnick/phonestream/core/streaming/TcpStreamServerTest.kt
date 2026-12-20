package com.vmmnick.phonestream.core.streaming

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class TcpStreamServerTest {
    private val port = ServerSocket(0).use { it.localPort }
    private val connected = CountDownLatch(1)
    private val server = TcpStreamServer(port, onClientConnected = { connected.countDown() })

    @After
    fun tearDown() = server.stop()

    @Test
    fun `new client skips delta frames and starts at the next key frame`() {
        server.start()
        Socket("127.0.0.1", port).use { socket ->
            socket.soTimeout = 2000
            assertEquals(true, connected.await(2, TimeUnit.SECONDS))
            server.broadcast(byteArrayOf(1), isKey = false) // must be skipped
            server.broadcast(byteArrayOf(2), isKey = true)
            server.broadcast(byteArrayOf(3), isKey = false)
            val input = socket.getInputStream()
            assertEquals(2, input.read())
            assertEquals(3, input.read())
        }
    }
}
