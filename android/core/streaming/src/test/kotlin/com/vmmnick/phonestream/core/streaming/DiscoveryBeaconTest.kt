package com.vmmnick.phonestream.core.streaming

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DiscoveryBeaconTest {
    @Test
    fun `message round-trips, including spaces in the name`() {
        val text = DiscoveryBeacon.message("Kolya's Pixel 8 Pro", 9000)
        assertEquals("PHONESTREAM/1 name=Kolya's Pixel 8 Pro port=9000", text)
        assertEquals("Kolya's Pixel 8 Pro" to 9000, DiscoveryBeacon.parse(text))
    }

    @Test
    fun `foreign packets are ignored`() {
        assertNull(DiscoveryBeacon.parse("M-SEARCH * HTTP/1.1"))
        assertNull(DiscoveryBeacon.parse("PHONESTREAM/1 name=x port=abc"))
    }
}
