package com.recon.dash.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RideGateTest {
    private val gate = RideGate()

    @Test fun `starts only when riding with the dash or a navigation`() {
        assertFalse(gate.begins(0, 10f, 5f))
        gate.onDashConnected(true, 0)
        assertFalse("walking", gate.begins(1_000, 1.5f, 5f))
        assertFalse("bad fix", gate.begins(1_000, 10f, 80f))
        assertTrue(gate.begins(1_000, 10f, 5f))
    }

    @Test fun `bike off ends the ride two minutes later, at the time it went off`() {
        gate.onDashConnected(true, 0)
        gate.onDashPacket(600_000)
        gate.onDashConnected(false, 601_000)
        gate.update(620_000)
        assertFalse(gate.alive(620_000))
        assertFalse(gate.over(700_000))
        gate.update(725_000)
        assertTrue(gate.over(725_000))
        assertEquals(601_000, gate.lastAliveAt)
    }

    @Test fun `wifi drop during a ride does not end it`() {
        gate.onDashConnected(true, 0)
        gate.onDashConnected(false, 100_000)
        gate.update(130_000)
        assertFalse(gate.alive(130_000))
        // The connection state can stay behind; telemetry alone brings the ride back.
        gate.onDashPacket(131_000)
        assertTrue(gate.alive(131_000))
        assertFalse(gate.over(250_000))
    }

    @Test fun `arriving with the dash connected keeps the ride going`() {
        gate.onDashConnected(true, 0)
        gate.onNavigating(true, 1_000)
        gate.onNavigating(false, 500_000)
        assertTrue(gate.alive(500_000))
    }

    @Test fun `phone-only navigation ends with the navigation`() {
        gate.onNavigating(true, 0)
        gate.onNavigating(false, 300_000)
        assertTrue(gate.over(300_000))
        assertEquals(300_000, gate.lastAliveAt)
    }

    @Test fun `navigation keeps the ride alive without the dash`() {
        gate.onDashConnected(true, 0)
        gate.onNavigating(true, 0)
        gate.onDashConnected(false, 10_000)
        gate.update(900_000)
        assertTrue(gate.alive(900_000))
        assertFalse(gate.over(900_000))
    }
}
