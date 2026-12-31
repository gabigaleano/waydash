package com.recon.dash.fuel

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class FuelLevelTest {
    private val guerrilla = FuelLevel.defaultFor("grr450")
    private fun level(km: Int, inBar: Int?, slope: Double? = guerrilla) =
        FuelLevel.percent(RangeReading(km, 0L, inBar), slope)

    @Test fun `matches the photo of the dash with two bars lit`() {
        assertEquals(48, level(139, 23))
        assertEquals(listOf(1f, 0.92f, 0f, 0f), FuelLevel.bars(48))
    }

    /** Readings of the bike, from a full tank down to the next fill-up. */
    @Test fun `a real tank goes down bar by bar without jumping`() {
        val ride = listOf(
            235 to 23, 231 to 23, 218 to 23, 214 to 23, 214 to 17, 210 to 10, 200 to 5, 193 to 0, 191 to 0,
            191 to 25, 185 to 21, 170 to 13, 160 to 8, 150 to 2, 144 to 0,
            144 to 25, 139 to 22, 130 to 18, 120 to 12, 113 to 8,
        )
        val levels = ride.map { (km, bar) -> level(km, bar)!! }
        assertEquals(98, levels.first())
        assertEquals(33, levels.last())
        levels.zipWithNext { a, b -> assertEquals("$a -> $b", 0, maxOf(0, b - a)) }
        levels.zipWithNext { a, b -> assertEquals("$a -> $b", true, a - b <= 12) }
    }

    @Test fun `unknown rather than wrong`() {
        assertNull(level(139, null))            // the dash has not sent the bar yet
        assertNull(level(139, 40))
        assertNull(level(139, 23, null))        // no bike chosen, or not adjusted yet
        assertNull(FuelLevel.defaultFor("himalayan450"))
        assertNull(level(139, 10))              // halfway between two bars
        assertNull(FuelLevel.percent(null, guerrilla))
    }

    /** The same tank on a bike that goes twice as far, adjusted at any point of it, stays on the right bar. */
    @Test fun `one look at the dash is enough on another bike`() {
        val ride = listOf(235 to 23, 210 to 10, 200 to 5, 185 to 21, 170 to 13, 160 to 8, 139 to 22, 130 to 18, 120 to 12, 113 to 8)
        for ((km, bar) in ride) {
            val seen = level(km, bar)!!
            val slope = FuelLevel.kmPerPercent(RangeReading(km * 2, 0L, bar), seen)
            for ((k, b) in ride) {
                val told = level(k * 2, b, slope)
                if (told != null) assertEquals("adjusted at $km, now $k", level(k, b), told)
            }
            assertEquals(seen, level(km * 2, bar, slope))
        }
    }

    @Test fun `adjusted only when the last bar can be seen`() {
        assertEquals(listOf(23, 48, 73, 98), FuelLevel.options(RangeReading(139, 0L, 23)))
        assertEquals(emptyList<Int>(), FuelLevel.options(RangeReading(139, 0L, null)))
        assertEquals(true, FuelLevel.canAdjust(RangeReading(139, 0L, 23)))
        assertEquals(false, FuelLevel.canAdjust(RangeReading(139, 0L, 2)))
        assertEquals(false, FuelLevel.canAdjust(RangeReading(139, 0L, null)))
        assertEquals(false, FuelLevel.canAdjust(null))
    }

    @Test fun `bars fill from the empty end`() {
        assertEquals(listOf(0f, 0f, 0f, 0f), FuelLevel.bars(0))
        assertEquals(listOf(1f, 0f, 0f, 0f), FuelLevel.bars(25))
        assertEquals(listOf(1f, 1f, 1f, 1f), FuelLevel.bars(100))
    }

    @Test fun `range and bar are joined in either order, only within the same moment`() {
        val a = RangePairing(null)
        assertEquals(null, a.onBar(23, 1_000))
        assertEquals(RangeReading(139, 2_000, 23), a.onRange(139, 2_000))
        assertEquals(RangeReading(139, 2_000, 22), a.onBar(22, 7_000))
        // The dash was off for an hour: the old bar must not go with the new range.
        assertEquals(RangeReading(235, 3_600_000, null), a.onRange(235, 3_600_000))
        assertEquals(RangeReading(235, 3_600_000, 23), a.onBar(23, 3_601_000))

        // What was kept on disk stays whole until the dash sends both again.
        val kept = RangeReading(113, 1_000, 8)
        val b = RangePairing(kept)
        assertEquals(kept, b.onBar(23, 3_600_000))
        assertEquals(RangeReading(235, 3_601_000, 23), b.onRange(235, 3_601_000))
    }
}
