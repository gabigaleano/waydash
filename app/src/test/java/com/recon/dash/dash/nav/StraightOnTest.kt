package com.recon.dash.dash.nav

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class StraightOnTest {
    private val a = GeoPoint(-34.6, -58.4)
    private val b = GeoPoint(-34.7, -58.4)

    /** A route whose first turn is at [turnAt] metres. */
    private fun route(seconds: Double, turnAt: Double, toll: Boolean? = false) = Route(
        listOf(a, b),
        listOf(Maneuver(ManeuverType.DEPART, "", a, 0.0), Maneuver(ManeuverType.CONTINUE, "", a, 50.0), Maneuver(ManeuverType.TURN_LEFT, "", a, turnAt)),
        5_000.0, seconds, doubleArrayOf(0.0, 5_000.0), hasToll = toll,
    )

    private val back = route(420.0, turnAt = 150.0)

    @Test fun `going straight on wins when it is no slower`() {
        val straight = route(380.0, turnAt = 3_600.0)
        assertSame(straight, StraightOn().pick(back, straight))
        val slower = route(450.0, turnAt = 3_600.0)
        assertSame(back, StraightOn().pick(back, slower))
    }

    @Test fun `each turn not taken allows a bit more, up to a point`() {
        val s = StraightOn()
        val slower = route(470.0, turnAt = 3_600.0)
        val muchSlower = route(530.0, turnAt = 3_600.0)
        val wayOff = route(1_100.0, turnAt = 3_600.0)
        s.onReroute(0, 150f)
        assertSame(back, s.pick(back, slower))
        s.onReroute(60_000, 149f)
        assertSame(slower, s.pick(back, slower))
        assertSame(back, s.pick(back, muchSlower))
        repeat(5) { s.onReroute(120_000 + it * 60_000L, 153f) }
        assertSame(muchSlower, s.pick(back, muchSlower))
        assertSame(back, s.pick(back, wayOff))
    }

    @Test fun `a turn elsewhere, or long after, starts over`() {
        val s = StraightOn()
        s.onReroute(0, 358f)
        s.onReroute(60_000, 5f)
        assertEquals(1, s.ignored)
        s.onReroute(120_000, 95f)
        assertEquals(0, s.ignored)
        s.onReroute(400_000, 95f)
        assertEquals(0, s.ignored)
        s.onReroute(410_000, null)
        assertEquals(0, s.ignored)
    }

    @Test fun `never into a toll, nor for a route that turns just as soon`() {
        assertSame(back, StraightOn().pick(back, route(300.0, turnAt = 3_600.0, toll = true)))
        assertSame(back, StraightOn().pick(back, route(300.0, turnAt = 150.0)))
    }

    @Test fun `the turn penalty goes only in the second request`() {
        assertFalse("maneuver_penalty" in Router.buildRequest(a, b, RouteOptions(), 90f))
        assertTrue("\"maneuver_penalty\":60" in Router.buildRequest(a, b, RouteOptions(), 90f, turnPenaltyS = StraightOn.TURN_PENALTY_S))
    }
}
