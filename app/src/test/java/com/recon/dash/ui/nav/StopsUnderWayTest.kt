package com.recon.dash.ui.nav

import com.recon.dash.dash.nav.GeoPoint
import com.recon.dash.dash.nav.Route
import com.recon.dash.trip.StopCost
import com.recon.dash.trip.StopsUnderWay
import com.recon.dash.trip.TripBasis
import com.recon.dash.trip.TripStop
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StopsUnderWayTest {
    // On the equator, where 0.01° is about 1112 m both ways.
    private fun p(east: Double, north: Double = 0.0) = GeoPoint(north / 100, east / 100)

    private fun route(vararg points: GeoPoint): Route {
        val cumulative = DoubleArray(points.size)
        for (i in 1 until points.size) cumulative[i] = cumulative[i - 1] + GeoPoint.distMeters(points[i - 1], points[i])
        return Route(points.toList(), emptyList(), cumulative.last(), 600.0, cumulative)
    }

    private fun stop(name: String, at: GeoPoint) = TripStop(name, at)

    private val unit = GeoPoint.distMeters(p(0.0), p(1.0))
    /** Straight east for ten units. */
    private val east = route(*Array(11) { p(it.toDouble()) })

    @Test
    fun `extra minutes are rounded and never negative`() {
        assertEquals(4, StopsUnderWay.extraMinutes(1240.0, 1000.0))
        assertEquals(0, StopsUnderWay.extraMinutes(1020.0, 1000.0))
        assertEquals(0, StopsUnderWay.extraMinutes(900.0, 1000.0))
    }

    @Test
    fun `stops gone by with no signal are the ones between both ends of the jump`() {
        val stops = listOf(p(2.0), p(4.0), p(8.0))
        assertEquals(2, StopsUnderWay.passedUnseen(east, stops, p(1.0), p(6.0)))
        assertEquals(0, StopsUnderWay.passedUnseen(east, stops, p(0.5), p(1.5)))
        // Seen all along: whoever rides past the turning may want to go back.
        assertEquals(0, StopsUnderWay.passedUnseen(east, stops, p(5.9), p(6.0)))
        // Back somewhere else than on the route.
        assertEquals(0, StopsUnderWay.passedUnseen(east, stops, p(1.0), p(6.0, north = 3.0)))
    }

    @Test
    fun `where the road goes by twice the stop is not taken for passed`() {
        val outAndBack = route(p(0.0), p(5.0), p(0.0))
        assertEquals(0, StopsUnderWay.passedUnseen(outAndBack, listOf(p(5.0)), p(1.0), p(3.0)))
    }

    @Test
    fun `what is left starts at the rider`() {
        val rest = StopsUnderWay.ahead(east, 2.5 * unit)
        assertEquals(7.5 * unit, rest.totalMeters, 1.0)
        assertEquals(0.0, rest.cumulative.first(), 0.0)
        assertEquals(0.025, rest.geometry.first().lng, 1e-6)
        assertEquals(p(3.0), rest.geometry[1])
    }

    @Test
    fun `nothing left still makes a line`() {
        val rest = StopsUnderWay.ahead(east, 20 * unit)
        assertEquals(2, rest.geometry.size)
        assertEquals(0.0, rest.totalMeters, 0.01)
    }

    @Test
    fun `a stop on the way ahead is not behind`() {
        assertFalse(StopsUnderWay.isBehind(east, 5 * unit, p(5.0), p(8.0, 0.2)))
    }

    @Test
    fun `a stop already passed is behind`() {
        assertTrue(StopsUnderWay.isBehind(east, 5 * unit, p(5.0), p(2.0, 0.1)))
    }

    @Test
    fun `behind too with the route starting at the rider, as after a reroute`() {
        assertTrue(StopsUnderWay.isBehind(east, 0.0, p(0.0), p(-3.0)))
    }

    @Test
    fun `beside the rider is not behind`() {
        assertFalse(StopsUnderWay.isBehind(east, 5 * unit, p(5.0), p(4.95)))
    }

    @Test
    fun `on a way there and back the stop still comes up`() {
        val round = route(p(0.0), p(1.0), p(2.0), p(3.0), p(4.0), p(3.0), p(2.0), p(1.0), p(0.0))
        assertFalse(StopsUnderWay.isBehind(round, 3 * unit, p(3.0), p(1.0)))
    }

    @Test
    fun `a new stop goes where the way passes it, and first when behind or with no route`() {
        val a = stop("a", p(6.0))
        val b = stop("b", p(9.0))
        val new = stop("new", p(8.0))
        assertEquals(listOf(a, new, b), StopsUnderWay.placed(east, 5 * unit, listOf(a, b), new, behind = false))
        assertEquals(listOf(new, a, b), StopsUnderWay.placed(east, 5 * unit, listOf(a, b), new, behind = true))
        assertEquals(listOf(new, a, b), StopsUnderWay.placed(null, 0.0, listOf(a, b), new, behind = false))
    }

    @Test
    fun `a stop put back returns to its place, though others are gone`() {
        val (a, b, c) = listOf(stop("a", p(1.0)), stop("b", p(2.0)), stop("c", p(3.0)))
        val before = listOf(a, b, c)
        assertEquals(listOf(a, b, c), StopsUnderWay.restored(before, listOf(a, c), b))
        assertEquals(listOf(b, c), StopsUnderWay.restored(before, listOf(c), b))
        assertEquals(listOf(a, b), StopsUnderWay.restored(before, listOf(a), b))
    }

    @Test
    fun `a candidate holds only while nothing changed and the rider is on it before its first stop`() {
        val a = stop("a", p(6.0))
        val basis = TripBasis(1L, listOf(a))
        val stops = listOf(a.location)
        assertTrue(StopsUnderWay.stillGood(basis, basis, east, stops, p(2.0)))
        assertFalse(StopsUnderWay.stillGood(basis, TripBasis(2L, listOf(a)), east, stops, p(2.0)))
        assertFalse(StopsUnderWay.stillGood(basis, TripBasis(1L, emptyList()), east, stops, p(2.0)))
        assertFalse(StopsUnderWay.stillGood(basis, basis, east, stops, p(2.0, 0.1)))
        assertFalse(StopsUnderWay.stillGood(basis, basis, east, stops, p(7.0)))
    }

    @Test
    fun `clearly dearer than shown has to be accepted again`() {
        val shown = StopCost(4, 1000.0, behind = false)
        assertFalse(StopsUnderWay.dearer(shown, shown.copy(extraMinutes = 6)))
        assertTrue(StopsUnderWay.dearer(shown, shown.copy(extraMinutes = 7)))
        assertTrue(StopsUnderWay.dearer(shown, shown.copy(behind = true)))
        assertFalse(StopsUnderWay.dearer(shown.copy(behind = true), shown))
    }
}
