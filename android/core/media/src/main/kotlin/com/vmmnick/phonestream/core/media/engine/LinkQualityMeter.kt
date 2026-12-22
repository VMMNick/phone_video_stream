package com.vmmnick.phonestream.core.media.engine

import com.vmmnick.phonestream.core.domain.model.LinkQuality
import com.vmmnick.phonestream.core.domain.model.StreamLink
import com.vmmnick.phonestream.core.streaming.LinkStats

/** Turns the server's counters into a simple verdict over the last [windowMs]. */
internal class LinkQualityMeter(private val windowMs: Long = 10_000) {
    private val history = ArrayDeque<Pair<Long, Int>>()

    fun update(stats: LinkStats, nowMs: Long): StreamLink {
        history.addLast(nowMs to stats.drops)
        while (history.size > 1 && history.first().first < nowMs - windowMs) history.removeFirst()
        val recentDrops = stats.drops - history.first().second
        val quality = when {
            stats.clients == 0 -> LinkQuality.NONE
            recentDrops >= 2 -> LinkQuality.BAD
            recentDrops == 1 || stats.queueFill > WEAK_QUEUE_FILL -> LinkQuality.WEAK
            else -> LinkQuality.GOOD
        }
        return StreamLink(quality, usb = stats.usbOnly, rejectedAttempts = stats.rejected)
    }

    private companion object {
        /** About half a second of backlog. */
        const val WEAK_QUEUE_FILL = 0.3f
    }
}
