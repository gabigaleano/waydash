package com.recon.dash.speed

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SpeedLimitProfileTest {
    private val profile = SpeedLimitProfile(
        routeId = 1,
        starts = doubleArrayOf(0.0, 210.0, 4680.0, 5000.0),
        limits = arrayOf(SpeedLimit(40, false), SpeedLimit(60, true), null, SpeedLimit(130, false)),
    )

    @Test fun lookupByDistance() {
        assertEquals(SpeedLimit(40, false), profile.at(0.0))
        assertEquals(SpeedLimit(40, false), profile.at(209.9))
        assertEquals(SpeedLimit(60, true), profile.at(210.0))
        assertNull(profile.at(4700.0))
        assertEquals(SpeedLimit(130, false), profile.at(99_999.0))
        assertNull(profile.at(-1.0))
    }

    @Test fun describeForLog() {
        assertEquals("0m:40 210m:60e 4680m:- 5000m:130", profile.describe())
    }
}
