package com.recon.dash.dash.nav

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.recon.dash.dash.DashConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class GoogleBudgetTest {
    @Test fun `traffic and divergence capture share the free requests of the month`() {
        val config = DashConfig.get(ApplicationProvider.getApplicationContext())
        val month = "2001-01"   // only this test counts there
        val traffic = TrafficEta(config)
        repeat(TrafficEta.MONTHLY_CAP - 1) { config.recordGoogleRoutesCall(month) }
        assertTrue(traffic.spend(month))
        assertFalse(traffic.spend(month))
        assertEquals(TrafficEta.MONTHLY_CAP, config.googleTwoWheelerCallsThisMonth(month))
        assertTrue("Google gives 1000 two-wheeler routes a month", TrafficEta.MONTHLY_CAP <= 1000)
        assertTrue(traffic.spend("2001-02"))
    }
}
