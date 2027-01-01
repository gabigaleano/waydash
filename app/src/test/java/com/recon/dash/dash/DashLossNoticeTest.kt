package com.recon.dash.dash

import com.recon.dash.dash.DashLossNotice.Notice
import org.junit.Assert.assertEquals
import org.junit.Test

class DashLossNoticeTest {
    private val said = mutableListOf<Pair<Int, Notice>>()
    private val notice = DashLossNotice()

    /** One tick a second, from [from] to [to]; times in seconds. */
    private fun run(from: Int, to: Int, lostAt: Int? = null, wifiOff: Boolean = false, navStartedAt: Int? = null, riding: Boolean = false) {
        for (s in from..to) {
            notice.tick(s * 1000L, lostAt?.times(1000L), wifiOff, navStartedAt?.times(1000L), riding)?.let { said += s to it }
        }
    }

    @Test fun lostWhileRidingIsSaidOnce() {
        run(100, 400, lostAt = 100, riding = true)
        assertEquals(listOf(108 to Notice.DASH_LOST), said)
    }

    @Test fun aShortCutIsNotSaid() {
        run(100, 106, lostAt = 100, riding = true)
        assertEquals(emptyList<Any>(), said)
    }

    /** Rides of 2026-12-31: the bike off, and the phone turns its WiFi off two minutes later. */
    @Test fun turningTheBikeOffIsSilent() {
        run(100, 222, lostAt = 100, navStartedAt = 10)
        run(223, 600, lostAt = 100, wifiOff = true, navStartedAt = 10)
        assertEquals(emptyList<Any>(), said)
    }

    /** 2026-12-30 19:10: stopped with a navigation open, then off again with the WiFi off. */
    @Test fun ridingOffWithTheWifiOffIsSaid() {
        run(100, 222, lostAt = 100, navStartedAt = 10)
        run(223, 290, lostAt = 100, wifiOff = true, navStartedAt = 10)
        run(291, 400, lostAt = 100, wifiOff = true, navStartedAt = 10, riding = true)
        assertEquals(listOf(293 to Notice.WIFI_OFF), said)
    }

    @Test fun aNavigationStartedWithTheWifiOffSaysItWhileStopped() {
        run(50, 400, wifiOff = true, navStartedAt = 50)
        assertEquals(listOf(54 to Notice.WIFI_OFF), said)
    }

    @Test fun theWifiGoingOffOnTheWayIsSaidInsteadOfTheLoss() {
        run(100, 101, lostAt = 100, riding = true)
        run(102, 200, lostAt = 100, wifiOff = true, riding = true)
        run(201, 300, lostAt = 100, riding = true)   // on again, the dash on its way back
        assertEquals(listOf(102 to Notice.WIFI_OFF), said)
    }

    @Test fun theWifiTurnedOffAfterTheLossIsAlsoSaid() {
        run(100, 150, lostAt = 100, riding = true)
        run(151, 200, lostAt = 100, wifiOff = true, riding = true)
        assertEquals(listOf(108 to Notice.DASH_LOST, 151 to Notice.WIFI_OFF), said)
    }

    @Test fun oneOddSpeedWhileParkedIsNotRiding() {
        for (s in 100..200) run(s, s, lostAt = 100, riding = s % 10 < 2)
        assertEquals(emptyList<Any>(), said)
    }

    @Test fun neverConnectedWithTheWifiOnIsNotALoss() {
        run(100, 300, navStartedAt = 100, riding = true)
        assertEquals(emptyList<Any>(), said)
    }
}
