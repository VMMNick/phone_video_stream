package com.vmmnick.phonestream.core.media.engine

import com.vmmnick.phonestream.core.domain.model.LinkQuality
import com.vmmnick.phonestream.core.streaming.LinkStats
import org.junit.Assert.assertEquals
import org.junit.Test

class LinkQualityMeterTest {
    private fun stats(drops: Int, fill: Float = 0f, clients: Int = 1) =
        LinkStats(clients = clients, queueFill = fill, drops = drops, usbOnly = false, rejected = 0)

    @Test
    fun `drops in the last ten seconds make the link weak or bad, then it recovers`() {
        val meter = LinkQualityMeter()
        assertEquals(LinkQuality.NONE, meter.update(stats(0, clients = 0), 0).quality)
        assertEquals(LinkQuality.GOOD, meter.update(stats(0), 1_000).quality)
        assertEquals(LinkQuality.WEAK, meter.update(stats(0, fill = 0.5f), 2_000).quality)
        assertEquals(LinkQuality.WEAK, meter.update(stats(1), 3_000).quality)
        assertEquals(LinkQuality.BAD, meter.update(stats(2), 4_000).quality)
        assertEquals(LinkQuality.BAD, meter.update(stats(2), 10_000).quality)
        assertEquals(LinkQuality.GOOD, meter.update(stats(2), 15_000).quality)
    }
}
