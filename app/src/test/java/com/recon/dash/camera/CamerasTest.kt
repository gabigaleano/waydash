package com.recon.dash.camera

import com.recon.dash.dash.nav.GeoPoint
import com.recon.dash.dash.nav.Route
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CamerasTest {
    private val m = 1 / 110_540.0   // degrees of latitude in a metre
    private fun at(north: Double, east: Double) = GeoPoint(-34.6 + north * m, -58.4 + east * m / 0.823)

    private fun route(vararg p: GeoPoint): Route {
        val cum = DoubleArray(p.size)
        for (i in 1 until p.size) cum[i] = cum[i - 1] + GeoPoint.distMeters(p[i - 1], p[i])
        return Route(p.toList(), emptyList(), cum.last(), 100.0, cum)
    }

    private fun red(p: GeoPoint, heading: Int? = null, eitherWay: Boolean = false) =
        RoadCamera(p, red = true, speed = false, heading = heading, eitherWay = eitherWay)

    private val north = route(at(0.0, 0.0), at(2000.0, 0.0))

    @Test fun `only the watched direction`() {
        val cam = red(at(1000.0, 8.0), heading = 0)
        assertEquals(1000.0, Cameras.along(north, listOf(cam)).single().alongMeters, 10.0)
        assertTrue(Cameras.along(route(at(2000.0, 0.0), at(0.0, 0.0)), listOf(cam)).isEmpty())
    }

    @Test fun `a road-only heading takes both ways but not the cross street`() {
        assertEquals(1, Cameras.along(north, listOf(red(at(1000.0, 8.0), 180, eitherWay = true))).size)
        assertTrue(Cameras.along(north, listOf(red(at(1000.0, 8.0), 90, eitherWay = true))).isEmpty())
    }

    @Test fun `without a heading it counts, unless on another road`() {
        assertEquals(1, Cameras.along(north, listOf(red(at(1000.0, 20.0)))).size)
        assertTrue(Cameras.along(north, listOf(red(at(1000.0, 60.0)))).isEmpty())
    }

    @Test fun `turning into the watched street at its crossing is not being watched`() {
        // Watches eastbound traffic at the crossing; the rider comes from the south and turns east.
        val turn = route(at(0.0, 0.0), at(1000.0, 0.0), at(1000.0, 1000.0))
        assertTrue(Cameras.along(turn, listOf(red(at(1000.0, 5.0), heading = 90))).isEmpty())
        // Watching the rider's own approach, it counts although the rider turns there.
        assertEquals(1, Cameras.along(turn, listOf(red(at(1005.0, 0.0), heading = 0))).size)
    }

    @Test fun `cameras on one post are one warning, there and back are two`() {
        val post = listOf(red(at(1000.0, 8.0)), RoadCamera(at(1010.0, 8.0), red = false, speed = true, maxKmh = 60))
        val one = Cameras.along(north, post).single().camera
        assertTrue(one.red && one.speed)
        assertEquals(60, one.maxKmh)
        val back = route(at(0.0, 0.0), at(2000.0, 0.0), at(0.0, 10.0))
        assertEquals(listOf(1000, 3000), Cameras.along(back, post.take(1)).map { Math.round(it.alongMeters / 100).toInt() * 100 })
    }

    @Test fun `warning distances`() {
        val light = red(at(0.0, 0.0))
        val radar = RoadCamera(at(0.0, 0.0), red = false, speed = true, maxKmh = 110)
        assertEquals(150.0, Cameras.warnMeters(light, 60), 0.0)
        assertEquals(150.0, Cameras.warnMeters(light, null), 0.0)
        assertEquals(300.0, Cameras.warnMeters(light, 80), 0.0)
        assertEquals(500.0, Cameras.warnMeters(radar, null), 0.0)
        assertEquals(300.0, Cameras.warnMeters(radar, 60), 0.0)
        assertEquals(150.0, Cameras.warnMeters(light.copy(speed = true, maxKmh = 60), 60), 0.0)
    }

    @Test fun `each alert can be off on its own`() {
        val both = RoadCamera(at(0.0, 0.0), red = true, speed = true, maxKmh = 60)
        val radar = both.copy(red = false)
        assertEquals(both, both.only(red = true, speed = true))
        assertEquals(both.copy(speed = false, maxKmh = null), both.only(red = true, speed = false))
        assertEquals(radar, both.only(red = false, speed = true))
        assertNull(radar.only(red = true, speed = false))
        assertNull(both.only(red = false, speed = false))
    }

    @Test fun `online answer`() {
        val cams = OnlineCameras.parse("""{"elements":[
            {"type":"way","id":9,"geometry":[{"lat":-33.4,"lon":-70.6}]},
            {"type":"node","id":1,"lat":-33.4,"lon":-70.6,"tags":{"highway":"speed_camera","maxspeed":"60"}},
            {"type":"node","id":2,"lat":-33.5,"lon":-70.6,"tags":{"highway":"speed_camera","direction":"NE"}},
            {"type":"node","id":3,"lat":-33.6,"lon":-70.6,"tags":{"enforcement":"toll"}},
            {"type":"node","id":6,"lat":-33.3998,"lon":-70.6,"tags":{"highway":"traffic_signals","enforcement":"traffic_signals"}},
            {"type":"relation","id":4,"tags":{"type":"enforcement","enforcement":"traffic_signals"},"members":[
              {"type":"node","ref":1,"role":"device","lat":-33.4,"lon":-70.6},
              {"type":"node","ref":5,"role":"from","lat":-33.401,"lon":-70.6},
              {"type":"node","ref":6,"role":"to","lat":-33.3998,"lon":-70.6}]}]}""")
        assertEquals(2, cams.size)                       // the relation's own nodes are not more cameras
        assertTrue(cams[0].red && cams[0].speed && !cams[0].eitherWay)
        assertEquals(60, cams[0].maxKmh)
        assertEquals(0, cams[0].heading)
        assertEquals(-33.4, cams[0].location.lat, 1e-6)
        assertEquals(45, cams[1].heading)
        assertTrue(cams[1].eitherWay)
        assertNull(cams[1].maxKmh)
    }
}
