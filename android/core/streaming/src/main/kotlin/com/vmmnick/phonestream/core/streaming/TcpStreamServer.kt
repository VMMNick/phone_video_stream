package com.vmmnick.phonestream.core.streaming

import java.io.IOException
import java.io.InputStream
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException
import java.security.MessageDigest
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/** How the connection to the viewers is doing. */
data class LinkStats(
    val clients: Int,
    /** Fullest send queue among the clients, 0..1; near 1 means the network can't keep up. */
    val queueFill: Float,
    /** Times since start a client fell so far behind that its backlog was dropped (a visible stutter). */
    val drops: Int,
    /** True if every client comes through the USB tunnel (adb forward). */
    val usbOnly: Boolean,
    /** Connections that gave a wrong PIN, since start. */
    val rejected: Int,
)

/**
 * TCP server that sends the MPEG-TS stream to every connected client (OBS).
 *
 * Each client starts at a key frame. If a client falls behind (slow Wi-Fi), its
 * queue is dropped and it resumes at the next key frame instead of building delay.
 * With a [pin], a client must pass [PinAuth] first.
 * Pure JVM code, no Android dependencies.
 */
class TcpStreamServer(
    private val port: Int,
    /** Called on a background thread when a client connects, so the encoder can emit a key frame. */
    private val onClientConnected: () -> Unit = {},
    /** Called with the new client count whenever it changes. */
    private val onClientCountChanged: (Int) -> Unit = {},
    /** PIN the clients must know, or null for an open stream. */
    private val pin: String? = null,
    private val guard: AuthGuard = AuthGuard(),
) {
    private val clients = CopyOnWriteArrayList<Client>()
    private val pending = CopyOnWriteArrayList<Socket>()
    private val drops = AtomicInteger()
    private val rejected = AtomicInteger()
    @Volatile private var serverSocket: ServerSocket? = null
    @Volatile private var running = false

    val clientCount: Int get() = clients.size

    fun stats(): LinkStats {
        val list = clients.toList()
        return LinkStats(
            clients = list.size,
            queueFill = list.maxOfOrNull { it.queueFill } ?: 0f,
            drops = drops.get(),
            usbOnly = list.isNotEmpty() && list.all { it.loopback },
            rejected = rejected.get(),
        )
    }

    /** Binds the port. Throws [java.net.BindException] if it is already in use. */
    fun start() {
        if (running) return
        val ss = ServerSocket()
        ss.reuseAddress = true
        ss.bind(InetSocketAddress(port))
        serverSocket = ss
        running = true
        Thread({ acceptLoop(ss) }, "TcpStreamServer-accept").apply { isDaemon = true }.start()
    }

    fun stop() {
        running = false
        try { serverSocket?.close() } catch (_: IOException) {}
        serverSocket = null
        pending.forEach { closeQuietly(it) }
        pending.clear()
        clients.forEach { it.close() }
        clients.clear()
        onClientCountChanged(0)
    }

    /** Sends one muxed frame (video or audio) to all clients. */
    fun broadcast(data: ByteArray, isKey: Boolean) {
        for (c in clients) c.offer(data, isKey)
    }

    private fun acceptLoop(ss: ServerSocket) {
        while (running) {
            val socket = try { ss.accept() } catch (_: SocketException) { break } catch (_: IOException) { continue }
            pending.add(socket)
            Thread({ handshake(socket) }, "TcpStreamServer-client").apply { isDaemon = true }.start()
        }
    }

    private fun handshake(socket: Socket) {
        val ok = try {
            socket.tcpNoDelay = true
            socket.sendBufferSize = 512 * 1024
            authenticate(socket)
        } catch (_: IOException) {
            false
        }
        pending.remove(socket)
        if (!ok || !running) {
            closeQuietly(socket)
            return
        }
        val client = Client(socket)
        clients.add(client)
        onClientCountChanged(clients.size)
        onClientConnected()
        client.sendLoop()
    }

    private fun authenticate(socket: Socket): Boolean {
        val pin = pin ?: return true
        val out = socket.getOutputStream()
        if (guard.isLocked()) {
            out.write("${PinAuth.LOCKED}\n".toByteArray())
            return false
        }
        val nonce = PinAuth.newNonce()
        out.write("${PinAuth.AUTH}$nonce\n".toByteArray())
        out.flush()
        socket.soTimeout = AUTH_TIMEOUT_MS
        val answer = try { readLine(socket.getInputStream()) } catch (_: IOException) { null }
        socket.soTimeout = 0
        val expected = PinAuth.PIN + PinAuth.response(nonce, pin)
        val good = answer != null &&
            MessageDigest.isEqual(answer.trim().toByteArray(), expected.toByteArray())
        if (good) {
            guard.onSuccess()
            out.write("${PinAuth.OK}\n".toByteArray())
        } else {
            if (answer != null) { // a viewer without a PIN just hangs up; that isn't a guess
                guard.onFailure()
                rejected.incrementAndGet()
            }
            out.write("${PinAuth.DENIED}\n".toByteArray())
        }
        out.flush()
        return good
    }

    /** One short ASCII line; null if the client sends something else or closes. */
    private fun readLine(input: InputStream): String? {
        val sb = StringBuilder()
        while (sb.length < MAX_LINE) {
            val b = input.read()
            if (b < 0) return null
            if (b == '\n'.code) return sb.toString()
            sb.append(b.toChar())
        }
        return null
    }

    private fun closeQuietly(socket: Socket) {
        try { socket.close() } catch (_: IOException) {}
    }

    private inner class Client(private val socket: Socket) {
        private val queue = LinkedBlockingQueue<ByteArray>(MAX_QUEUED_FRAMES)
        @Volatile private var waitingForKey = true
        @Volatile private var open = true
        val loopback: Boolean = socket.inetAddress?.isLoopbackAddress == true
        val queueFill: Float get() = queue.size.toFloat() / MAX_QUEUED_FRAMES

        fun offer(data: ByteArray, isKey: Boolean) {
            if (!open) return
            if (waitingForKey) {
                if (!isKey) return
                waitingForKey = false
            }
            if (!queue.offer(data)) {
                // Client is too slow: drop the backlog and restart from the next key frame.
                queue.clear()
                waitingForKey = true
                drops.incrementAndGet()
                onClientConnected()
            }
        }

        fun sendLoop() {
            try {
                val out = socket.getOutputStream()
                while (open && running) {
                    val data = queue.poll(500, TimeUnit.MILLISECONDS) ?: continue
                    out.write(data)
                    out.flush()
                }
            } catch (_: IOException) {
            } catch (_: InterruptedException) {
            } finally {
                close()
                if (clients.remove(this)) onClientCountChanged(clients.size)
            }
        }

        fun close() {
            open = false
            closeQuietly(socket)
        }
    }

    companion object {
        private const val MAX_QUEUED_FRAMES = 120 // ~1.5 s of 30 fps video plus 48 kHz AAC audio
        private const val AUTH_TIMEOUT_MS = 5_000
        private const val MAX_LINE = 200
    }
}
