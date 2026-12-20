package com.recon.dash.speed

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class OnlineSpeedLimitsTest {
    /** Due north from Santiago, a sample every 15 m. */
    private fun north(n: Int) = List(n) { SpeedSample(-33.4 + it * 15 / 110_540.0, -70.6, 0.0, it * 15.0) }

    private fun way(tags: String, lon: Double = -70.6) = """{"type":"way","tags":{$tags},"geometry":[
        {"lat":-33.4,"lon":$lon},{"lat":-33.3,"lon":$lon}]}"""

    @Test fun `only numbers are limits`() {
        assertEquals(80, OnlineSpeedLimits.kmh("80"))
        assertEquals(80, OnlineSpeedLimits.kmh("80 km/h"))
        assertEquals(80, OnlineSpeedLimits.kmh("50 mph"))
        for (t in listOf("", "none", "signals", "CL:urban", "999", "50;80")) assertNull(t, OnlineSpeedLimits.kmh(t))
    }

    @Test fun `each direction gets its own limit`() {
        val roads = OnlineSpeedLimits.parse("""{"elements":[${way("\"maxspeed\":\"100\",\"maxspeed:backward\":\"60\"")}]}""")
        val at = SpeedSample(-33.35, -70.6, 0.0, 0.0)
        assertEquals(SpeedLimit(100, false), SpeedLimits.match(at) { roads }!!.limit)
        assertEquals(SpeedLimit(60, false), SpeedLimits.match(SpeedSample(-33.35, -70.6, 180.0, 0.0)) { roads }!!.limit)
        assertNull(SpeedLimits.match(SpeedSample(-33.35, -70.6, 90.0, 0.0)) { roads })   // crossing it
    }

    @Test fun `a road without a limit does not take the one next to it`() {
        val roads = OnlineSpeedLimits.parse("""{"elements":[${way("\"highway\":\"residential\"")},${way("\"maxspeed\":\"120\"", -70.5999)}]}""")
        val m = SpeedLimits.match(SpeedSample(-33.35, -70.6, 0.0, 0.0)) { roads }
        assertNotNull(m)
        assertNull(m!!.limit)
    }

    @Test fun `only long holes are asked for, in order and in parts`() {
        val s = north(8_000)                                        // 120 km
        assertEquals(0, OnlineSpeedLimits.plan(s, BooleanArray(8_000)).size)
        assertEquals(0, OnlineSpeedLimits.plan(s, BooleanArray(8_000) { it in 100..150 }).size)   // 750 m
        val abroad = OnlineSpeedLimits.plan(s, BooleanArray(8_000) { it >= 2_000 })               // from km 30
        assertEquals(2, abroad.size)
        assertEquals(2_000, abroad.first().first().first)
        assertEquals(7_999, abroad.last().last().last)
        val boxes = abroad.flatten()
        boxes.zipWithNext { a, b -> assertEquals(a.last, b.first) }
        // A crossing road known for a few metres does not split the hole.
        assertEquals(boxes, OnlineSpeedLimits.plan(s, BooleanArray(8_000) { it >= 2_000 && it !in 5_000..5_010 }).flatten())
    }

    @Test fun `cells cover the whole segment`() {
        val seg = SpeedSeg(-33.405, -70.605, -33.385, -70.595, 80, 80, false)
        for (f in listOf(0.0, 0.3, 0.5, 0.8, 1.0))
            assert(speedCell(-33.405 + 0.02 * f, -70.605 + 0.01 * f) in seg.cells())
    }
}
