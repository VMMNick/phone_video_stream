package com.vmmnick.phonestream.core.streaming

import java.io.IOException
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/**
 * TCP server that sends the MPEG-TS stream to every connected client (OBS).
 *
 * Each client starts at a key frame. If a client falls behind (slow Wi-Fi), its
 * queue is dropped and it resumes at the next key frame instead of building delay.
 * Pure JVM code, no Android dependencies.
 */
class TcpStreamServer(
    private val port: Int,
    /** Called on a background thread when a client connects, so the encoder can emit a key frame. */
    private val onClientConnected: () -> Unit = {},
    /** Called with the new client count whenever it changes. */
    private val onClientCountChanged: (Int) -> Unit = {},
) {
    private val clients = CopyOnWriteArrayList<Client>()
    @Volatile private var serverSocket: ServerSocket? = null
    @Volatile private var running = false

    val clientCount: Int get() = clients.size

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
            try {
                socket.tcpNoDelay = true
                socket.sendBufferSize = 512 * 1024
            } catch (_: IOException) {}
            val client = Client(socket)
            clients.add(client)
            client.start()
            onClientCountChanged(clients.size)
            onClientConnected()
        }
    }

    private inner class Client(private val socket: Socket) {
        private val queue = LinkedBlockingQueue<ByteArray>(MAX_QUEUED_FRAMES)
        @Volatile private var waitingForKey = true
        @Volatile private var open = true

        fun start() {
            Thread({ sendLoop() }, "TcpStreamServer-client").apply { isDaemon = true }.start()
        }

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
                onClientConnected()
            }
        }

        private fun sendLoop() {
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
            try { socket.close() } catch (_: IOException) {}
        }
    }

    companion object {
        private const val MAX_QUEUED_FRAMES = 120 // ~1.5 s of 30 fps video plus 48 kHz AAC audio
    }
}
