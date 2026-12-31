package com.recon.dash.ui.nav

import com.recon.dash.dash.nav.GeoPoint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TripTraceTest {
    private fun at(meters: Double) = GeoPoint(0.0, meters / 111_195.0)

    @Test
    fun `adds up the way ridden and its top speed`() {
        val trace = TripTrace()
        trace.add(at(0.0), 0f, 10f, 0, 1_000)
        trace.add(at(100.0), 10f, 10f, 0, 11_000)
        trace.add(at(300.0), 20f, 10f, 0, 21_000)
        assertEquals(300.0, trace.meters, 1.0)
        assertEquals(72.0, trace.maxKmh, 0.01)
        assertEquals(1_000L, trace.startedAtMs)
        assertEquals(3, trace.points.size)
    }

    @Test
    fun `leaves out old and poor fixes and the shaking while still`() {
        val trace = TripTrace()
        trace.add(at(0.0), 0f, 10f, 60_000, 0)
        assertNull(trace.startedAtMs)
        trace.add(at(0.0), 0f, 10f, 0, 1_000)
        trace.add(at(3.0), 0f, 10f, 0, 2_000)
        trace.add(at(900.0), 60f, 80f, 0, 3_000)
        assertEquals(0.0, trace.meters, 0.0)
        assertEquals(0.0, trace.maxKmh, 0.0)
    }

    private val ride = RideSpan(7, startMs = 1_000, endMs = 100_000)

    @Test
    fun `the ride with this trip in it is the saved one`() {
        assertEquals(RideSaved.Yes(7), rideSaved(listOf(ride), 5_000, 102_000, 5_000.0, recording = false, dashUp = false))
        // One that ended before is another trip.
        assertEquals(RideSaved.Soon, rideSaved(listOf(ride), 5_000, 200_000, 5_000.0, recording = false, dashUp = false))
        assertEquals(RideSaved.WhenOff, rideSaved(listOf(ride), 150_000, 200_000, 5_000.0, recording = true, dashUp = true))
    }

    @Test
    fun `with the dash gone it is saved soon`() =
        assertEquals(RideSaved.Soon, rideSaved(emptyList(), 5_000, 100_000, 5_000.0, recording = true, dashUp = false))

    @Test
    fun `too short is only said when it is over`() {
        assertNull(rideSaved(emptyList(), 5_000, 100_000, 60.0, recording = true, dashUp = true))
        assertEquals(RideSaved.TooShort, rideSaved(emptyList(), 5_000, 100_000, 60.0, recording = false, dashUp = false))
        assertNull(rideSaved(emptyList(), null, 100_000, 0.0, recording = false, dashUp = false))
    }
}
