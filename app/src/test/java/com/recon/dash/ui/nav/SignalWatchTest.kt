package com.recon.dash.ui.nav

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SignalWatchTest {
    @Test
    fun `slow fixes with the battery saver are not a lost signal`() {
        val watch = GpsWatch()
        for (t in 0L..200_000L step 20_000L) {
            watch.onFix(t, 10f, 20f)
            assertEquals(GpsSignal.OK, watch.check(t + 19_000))
        }
    }

    @Test
    fun `lost while moving, and back only after a few good fixes`() {
        val watch = GpsWatch()
        watch.onFix(0, 10f, 20f)
        assertEquals(GpsSignal.OK, watch.check(29_999))
        assertEquals(GpsSignal.LOST, watch.check(30_000))
        watch.onFix(31_000, 10f, 20f)
        assertEquals(GpsSignal.LOST, watch.check(31_000))
        watch.onFix(32_000, 10f, 20f)
        assertEquals(GpsSignal.LOST, watch.check(32_000))
        watch.onFix(33_000, 10f, 20f)
        assertEquals(GpsSignal.OK, watch.check(33_000))
    }

    @Test
    fun `standing still is not warned`() {
        val watch = GpsWatch()
        watch.onFix(0, 10f, 0f)
        assertEquals(GpsSignal.OK, watch.check(600_000))
    }

    @Test
    fun `never a fix since the start is warned`() {
        val watch = GpsWatch()
        watch.start(5_000)
        assertEquals(GpsSignal.OK, watch.check(20_000))
        assertEquals(GpsSignal.LOST, watch.check(35_000))
    }

    @Test
    fun `only poor fixes is a weak signal`() {
        val watch = GpsWatch()
        watch.onFix(0, 10f, 20f)
        for (t in 1_000L..30_000L step 1_000L) watch.onFix(t, 120f, 20f)
        assertEquals(GpsSignal.WEAK, watch.check(30_000))
        assertEquals(GpsSignal.LOST, watch.check(60_000))
    }

    @Test
    fun `the dash is lost only if it was there, and not for a short cut`() {
        val watch = DashWatch()
        watch.onState(false, 0)
        assertFalse(watch.lost(60_000))
        watch.onState(true, 60_000)
        watch.onState(false, 70_000)
        assertFalse(watch.lost(75_999))
        // Trying again and failing does not start the count over.
        watch.onState(false, 75_000)
        assertTrue(watch.lost(76_000))
        watch.onState(true, 80_000)
        assertFalse(watch.lost(90_000))
    }
}
