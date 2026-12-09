package com.recon.dash.dash.nav

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TrafficEtaTest {

    @Test
    fun `factor is google over offline`() {
        assertEquals(1.5, TrafficEta.factor(45 * 60.0, 30 * 60.0)!!, 1e-9)
    }

    @Test
    fun `factor is clamped against a wildly different google route`() {
        assertEquals(TrafficEta.MAX_FACTOR, TrafficEta.factor(10 * 3600.0, 600.0)!!, 1e-9)
        assertEquals(TrafficEta.MIN_FACTOR, TrafficEta.factor(60.0, 3600.0)!!, 1e-9)
    }

    @Test
    fun `no factor without data`() {
        assertNull(TrafficEta.factor(0.0, 600.0))
        assertNull(TrafficEta.factor(600.0, 0.0))
    }

    @Test
    fun `month key rolls over`() {
        assertEquals("2026-12", TrafficEta.monthKey(1_797_000_000_000L))
    }
}
