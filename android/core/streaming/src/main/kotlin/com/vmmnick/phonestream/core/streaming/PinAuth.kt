package com.vmmnick.phonestream.core.streaming

import java.security.MessageDigest
import java.security.SecureRandom

/**
 * PIN check at the start of a connection, so others on the same Wi-Fi can't open the stream.
 *
 * The phone sends `PHONESTREAM/1 AUTH <nonce>\n`; the viewer answers with
 * `PHONESTREAM/1 PIN <hex sha256("<nonce>:<pin>")>\n`, so the PIN itself never crosses the network.
 * The phone replies `PHONESTREAM/1 OK\n` and starts the MPEG-TS stream, or `PHONESTREAM/1 DENIED\n`
 * (wrong PIN) / `PHONESTREAM/1 LOCKED\n` (too many wrong tries, wait) and closes.
 * Without a PIN the stream starts at once, as before.
 */
object PinAuth {
    const val PREFIX = "PHONESTREAM/1 "
    const val AUTH = PREFIX + "AUTH "
    const val PIN = PREFIX + "PIN "
    const val OK = PREFIX + "OK"
    const val DENIED = PREFIX + "DENIED"
    const val LOCKED = PREFIX + "LOCKED"

    private val random = SecureRandom()

    fun newNonce(): String = ByteArray(16).also(random::nextBytes).toHex()

    fun response(nonce: String, pin: String): String =
        MessageDigest.getInstance("SHA-256").digest("$nonce:$pin".toByteArray(Charsets.UTF_8)).toHex()

    private fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }
}

/** Slows down guessing: after [maxFailures] wrong PINs in a row, every attempt is refused for [lockMs]. */
class AuthGuard(
    private val maxFailures: Int = 5,
    private val lockMs: Long = 30_000,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private var failures = 0
    private var lockedUntil = 0L

    @Synchronized fun isLocked(): Boolean = clock() < lockedUntil

    @Synchronized fun onFailure() {
        if (++failures >= maxFailures) {
            failures = 0
            lockedUntil = clock() + lockMs
        }
    }

    @Synchronized fun onSuccess() {
        failures = 0
    }
}
