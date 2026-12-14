package com.recon.dash.dash

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DashLinkWatchTest {
    private val watch = DashSilenceWatch()
    private var now = 1_000_000L
    private var packets = 0

    /** Ticks for [seconds]; returns how many seconds in it reported silence, or null. */
    private fun run(seconds: Int, talking: Boolean, linkUp: Boolean = true): Int? {
        for (s in 2..seconds step 2) {
            now += DashSilenceWatch.TICK_MS
            if (talking) packets += 10
            if (watch.tick(now, packets, linkUp)) return s
        }
        return null
    }

    @Test fun `dash that stops answering is noticed in about 15 s`() {
        assertNull(run(600, talking = true))
        assertEquals(16, run(95, talking = false))
    }

    @Test fun `the gaps of a healthy ride are not a loss`() {
        run(60, talking = true)
        repeat(5) {
            assertNull(run(12, talking = false))
            assertNull(run(4, talking = true))
        }
    }

    @Test fun `a dash that rarely talks never triggers it`() {
        repeat(20) {
            assertNull(run(4, talking = true))
            assertNull(run(60, talking = false))
        }
    }

    @Test fun `with the link down it waits, and counts afresh when it is back`() {
        run(60, talking = true)
        assertNull(run(38, talking = false, linkUp = false))
        assertNull(run(12, talking = false))
        assertEquals(4, run(10, talking = false))
    }

    @Test fun `waking from sleep does not count as silence`() {
        run(60, talking = true)
        now += 300_000
        assertFalse(watch.tick(now, packets, linkUp = true))
        assertNull(run(10, talking = false))
    }

    @Test fun `gives up after four failures unless a trip needs the dash`() {
        val retry = DashRetryPolicy()
        assertEquals(listOf(3_000L, 8_000L, 15_000L, 30_000L), List(4) { retry.onFailed() })
        assertFalse(retry.mayTry(tripNeedsDash = false))
        assertTrue(retry.mayTry(tripNeedsDash = true))
        assertEquals(30_000L, retry.onFailed())
        retry.reset()
        assertTrue(retry.mayTry(tripNeedsDash = false))
        assertEquals(3_000L, retry.onFailed())
    }
}
