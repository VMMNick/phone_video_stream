package com.vmmnick.phonestream.core.streaming

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class PinAuthTest {
    private val port = ServerSocket(0).use { it.localPort }
    private val connected = CountDownLatch(1)
    private var now = 0L
    private val server = TcpStreamServer(
        port,
        onClientConnected = { connected.countDown() },
        pin = "4821",
        guard = AuthGuard(maxFailures = 2, lockMs = 30_000, clock = { now }),
    )

    @After
    fun tearDown() = server.stop()

    @Test
    fun `response matches the documented formula`() {
        // sha256("abc:1234"), also checked in the OBS plugin's own test
        assertEquals("1755a2d5b309d75bede226f2b6cf858bb14287b917e76ad3b943de0dda4683fb", PinAuth.response("abc", "1234"))
        assertTrue(PinAuth.newNonce().length == 32)
    }

    @Test
    fun `right PIN gets the stream`() {
        server.start()
        Socket("127.0.0.1", port).use { socket ->
            socket.soTimeout = 2000
            val reader = BufferedReader(InputStreamReader(socket.getInputStream(), Charsets.US_ASCII))
            val nonce = reader.readLine().removePrefix(PinAuth.AUTH)
            socket.getOutputStream().write("${PinAuth.PIN}${PinAuth.response(nonce, "4821")}\n".toByteArray())
            assertEquals(PinAuth.OK, reader.readLine())
            assertEquals(true, connected.await(2, TimeUnit.SECONDS))
            server.broadcast(byteArrayOf(0x47), isKey = true)
            assertEquals(0x47, reader.read())
        }
    }

    @Test
    fun `wrong PIN is refused and repeated guesses lock the stream`() {
        server.start()
        repeat(2) { assertEquals(PinAuth.DENIED, tryPin("0000")) }
        assertEquals(PinAuth.LOCKED, tryPin("4821")) // even the right PIN waits out the lock
        now += 31_000
        assertEquals(PinAuth.OK, tryPin("4821"))
        assertEquals(2, server.stats().rejected)
    }

    private fun tryPin(pin: String): String = Socket("127.0.0.1", port).use { socket ->
        socket.soTimeout = 2000
        val reader = BufferedReader(InputStreamReader(socket.getInputStream(), Charsets.US_ASCII))
        val first = reader.readLine()
        if (!first.startsWith(PinAuth.AUTH)) return first
        val nonce = first.removePrefix(PinAuth.AUTH)
        socket.getOutputStream().write("${PinAuth.PIN}${PinAuth.response(nonce, pin)}\n".toByteArray())
        reader.readLine()
    }
}
