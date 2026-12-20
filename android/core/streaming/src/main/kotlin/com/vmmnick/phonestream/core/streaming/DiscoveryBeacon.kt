package com.vmmnick.phonestream.core.streaming

import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface

/**
 * Announces the phone on the local network so the PC side can list it without typing an IP.
 *
 * Every second it sends a small UDP broadcast to [DISCOVERY_PORT]:
 * `PHONESTREAM/1 name=<device name> port=<stream port>`
 * The PC takes the sender address of the packet as the phone's IP.
 */
class DiscoveryBeacon(
    private val deviceName: String,
    private val streamPort: Int,
    private val intervalMs: Long = 1_000,
) {
    @Volatile private var running = false
    private var thread: Thread? = null

    fun start() {
        if (running) return
        running = true
        thread = Thread({ loop() }, "DiscoveryBeacon").apply { isDaemon = true; start() }
    }

    fun stop() {
        running = false
        thread?.interrupt()
        thread = null
    }

    private fun loop() {
        val payload = message(deviceName, streamPort).toByteArray(Charsets.UTF_8)
        try {
            DatagramSocket().use { socket ->
                socket.broadcast = true
                while (running) {
                    for (target in broadcastAddresses()) {
                        runCatching { socket.send(DatagramPacket(payload, payload.size, target, DISCOVERY_PORT)) }
                    }
                    Thread.sleep(intervalMs)
                }
            }
        } catch (_: InterruptedException) {
        } catch (_: Exception) {
            // No network right now; the engine restarts the beacon with the next stream.
        }
    }

    /** Subnet broadcasts of every active IPv4 interface, plus the global broadcast as a fallback. */
    private fun broadcastAddresses(): List<InetAddress> {
        val subnet = runCatching {
            NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
                .filter { it.isUp && !it.isLoopback }
                .flatMap { it.interfaceAddresses }
                .filter { it.address is Inet4Address }
                .mapNotNull { it.broadcast }
        }.getOrDefault(emptyList())
        return (subnet + InetAddress.getByName("255.255.255.255")).distinct()
    }

    companion object {
        const val DISCOVERY_PORT = 9001
        private const val MAGIC = "PHONESTREAM/1"

        /** Spaces in the name are kept; the PC reads everything between `name=` and ` port=`. */
        fun message(deviceName: String, streamPort: Int): String =
            "$MAGIC name=${deviceName.replace('\n', ' ').take(64)} port=$streamPort"

        /** Parses a beacon; returns null for anything that is not ours. */
        fun parse(text: String): Pair<String, Int>? {
            if (!text.startsWith("$MAGIC name=")) return null
            val body = text.removePrefix("$MAGIC name=")
            val idx = body.lastIndexOf(" port=")
            if (idx < 0) return null
            val port = body.substring(idx + 6).trim().toIntOrNull() ?: return null
            return body.substring(0, idx) to port
        }
    }
}
