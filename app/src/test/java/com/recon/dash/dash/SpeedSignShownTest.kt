package com.recon.dash.dash

import com.recon.dash.dash.NavSessionManager.CameraAlert
import com.recon.dash.dash.NavSessionManager.SpeedSign
import com.recon.dash.speed.SpeedLimit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class SpeedSignShownTest {
    private val road = SpeedSign(SpeedLimit(60, estimated = true), over = false)
    private fun camera(max: Int?) = CameraAlert(red = false, speed = max != null, text = "300 m", maxKmh = max)

    @Test fun `no camera warning shows the road's sign`() {
        assertSame(road, NavSessionManager.signShown(road, null, 50f))
        assertNull(NavSessionManager.signShown(null, null, 50f))
    }

    @Test fun `a speed camera puts its own limit on the sign`() {
        val shown = NavSessionManager.signShown(road, camera(40), 38f)!!
        assertEquals(SpeedLimit(40, estimated = false), shown.limit)
        assertFalse(shown.over)
    }

    @Test fun `over the camera's limit past the margin`() {
        assertFalse(NavSessionManager.signShown(road, camera(40), 43f)!!.over)
        assertTrue(NavSessionManager.signShown(road, camera(40), 44f)!!.over)
    }

    @Test fun `the camera's limit shows even where the road's is unknown`() {
        assertEquals(40, NavSessionManager.signShown(null, camera(40), 30f)!!.limit.kmh)
    }

    @Test fun `a camera with no known limit leaves the road's sign`() {
        assertSame(road, NavSessionManager.signShown(road, camera(null), 50f))
    }
}
