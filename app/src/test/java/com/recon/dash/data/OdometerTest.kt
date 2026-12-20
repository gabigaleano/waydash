package com.recon.dash.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class OdometerTest {
    private val read = OdometerState().withReading(4320, 1_000L)

    @Test fun `rides add up without losing the metres of each one`() {
        var s = read
        repeat(10) { s = s.plusMeters(400.0) }
        assertEquals(4324, s.estimateKm())
    }

    @Test fun `nothing is counted before the first reading`() {
        val s = OdometerState().plusMeters(50_000.0)
        assertFalse(s.isSet)
        assertEquals(0, s.estimateKm())
        assertEquals(4320, s.withReading(4320, 1L).estimateKm())
    }

    @Test fun `a reading replaces the estimate, also when it is lower`() {
        val s = read.plusMeters(80_000.0).withReading(4390, 2_000L)
        assertEquals(4390, s.estimateKm())
        assertEquals(2_000L, s.readingAtMs)
        assertEquals(0.0, s.metersSince, 0.0)
    }

    @Test fun `two readings tune the factor towards the bike`() {
        val s = read.plusMeters(200_000.0).withReading(4528, 2_000L)   // 208 on the dash, 200 by GPS
        assertEquals(1.02, s.factor, 1e-9)
        assertEquals(4528 + 102, s.plusMeters(100_000.0).estimateKm())
    }

    @Test fun `unrecorded rides, typos and short stretches do not touch the factor`() {
        assertEquals(1.0, read.plusMeters(200_000.0).withReading(4620, 2L).factor, 0.0)
        assertEquals(1.0, read.plusMeters(200_000.0).withReading(45200, 2L).factor, 0.0)
        assertEquals(1.0, read.plusMeters(200_000.0).withReading(4000, 2L).factor, 0.0)
        assertEquals(1.0, read.plusMeters(50_000.0).withReading(4372, 2L).factor, 0.0)
    }

    @Test fun `a reading in the middle of a ride does not count its first half twice`() {
        // 30 km ridden, fuel stop with a reading, 20 km more.
        val atStop = read.plusMeters(30_000.0).withReading(4350, 2L)
        assertEquals(4360, atStop.estimateKm(extraMeters = 10_000.0))
        assertEquals(4370, atStop.plusMeters(20_000.0).estimateKm())
    }
}
