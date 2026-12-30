package com.recon.dash.util

import android.Manifest
import android.app.Application
import android.content.Context
import android.location.Location
import android.location.LocationManager
import android.os.Looper
import com.recon.dash.dash.nav.GeoPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class LocationHelperTest {
    private val app: Application = RuntimeEnvironment.getApplication()
    private val lm = shadowOf(app.getSystemService(Context.LOCATION_SERVICE) as LocationManager)

    @Before fun setUp() {
        shadowOf(app).grantPermissions(Manifest.permission.ACCESS_FINE_LOCATION)
        lm.setProviderEnabled(LocationManager.GPS_PROVIDER, true)
        lm.setProviderEnabled(LocationManager.NETWORK_PROVIDER, false)
    }

    private fun ask() = CoroutineScope(Dispatchers.Unconfined).async { LocationHelper.await(app) }

    private fun fix(lat: Double, lng: Double) = Location(LocationManager.GPS_PROVIDER).apply {
        latitude = lat; longitude = lng; accuracy = 5f
        time = System.currentTimeMillis(); elapsedRealtimeNanos = 1
    }

    @Test fun `waits for the first fix, then stops listening`() {
        val here = ask()
        shadowOf(Looper.getMainLooper()).idle()
        assertFalse(here.isCompleted)
        lm.simulateLocation(fix(-34.6, -58.4))
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(GeoPoint(-34.6, -58.4), here.getCompleted())
        assertTrue(lm.getLocationRequests(LocationManager.GPS_PROVIDER).isEmpty())
    }

    @Test fun `a known place needs no waiting`() {
        lm.simulateLocation(fix(-41.1, -71.3))
        assertEquals(GeoPoint(-41.1, -71.3), ask().getCompleted())
    }

    @Test fun `an old GPS fix loses to where the network saw the phone later`() {
        lm.setProviderEnabled(LocationManager.NETWORK_PROVIDER, true)
        lm.simulateLocation(fix(-34.6037, -58.3816).apply { time -= 3 * 3_600_000L })
        lm.simulateLocation(fix(-34.6098, -58.3925).apply { provider = LocationManager.NETWORK_PROVIDER; accuracy = 180f })
        assertEquals(GeoPoint(-34.6098, -58.3925), LocationHelper.getLastKnown(app))
        assertEquals(180f, LocationHelper.lastFix(app)!!.accuracy)
    }

    @Test fun `with location off it gives up at once`() {
        lm.setProviderEnabled(LocationManager.GPS_PROVIDER, false)
        assertNull(ask().getCompleted())
    }
}
