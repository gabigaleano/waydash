package com.recon.dash.data

import android.app.Application
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class TripPlanPrefsTest {
    private fun open() = TripPlanPrefs(RuntimeEnvironment.getApplication())

    @Test fun `both are on until turned off, each on its own, and it is remembered`() {
        val prefs = open()
        assertTrue(prefs.weather.value && prefs.fuelStops.value)
        prefs.setWeather(false)
        assertFalse(prefs.weather.value)
        assertFalse(open().weather.value)
        assertTrue(open().fuelStops.value)
        prefs.setWeather(true)
        prefs.setFuelStops(false)
        assertTrue(open().weather.value)
        assertFalse(open().fuelStops.value)
    }
}
