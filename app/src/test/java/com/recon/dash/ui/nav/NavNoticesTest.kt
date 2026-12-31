package com.recon.dash.ui.nav

import org.junit.Assert.assertEquals
import org.junit.Test

class NavNoticesTest {
    @Test
    fun `nothing wrong, nothing shown`() = assertEquals(emptyList<NavNotice>(), noticesToShow())

    @Test
    fun `the two most pressing ones`() = assertEquals(
        listOf(NavNotice.GPS_LOST, NavNotice.OLD_ROUTE),
        noticesToShow(RouteTrouble.OLD_ROUTE, GpsSignal.LOST, wifiOff = true, batterySaver = true),
    )

    @Test
    fun `of the dash only the cause`() = assertEquals(
        listOf(NavNotice.WIFI_OFF),
        noticesToShow(wifiOff = true, dashBusy = true, dashSilent = true, dashLost = true),
    )

    @Test
    fun `waiting for a position already tells about the GPS`() = assertEquals(
        listOf(NavNotice.WAITING_GPS), noticesToShow(RouteTrouble.WAITING_GPS, GpsSignal.LOST),
    )

    @Test
    fun `only one with a panel open`() = assertEquals(
        listOf(NavNotice.NO_ROUTE), noticesToShow(RouteTrouble.NO_ROUTE, GpsSignal.WEAK, batterySaver = true, room = 1),
    )
}
