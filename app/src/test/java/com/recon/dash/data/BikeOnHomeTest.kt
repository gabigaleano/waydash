package com.recon.dash.data

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class BikeOnHomeTest {
    /** As when the app is opened again. */
    private fun store() = BikeArtStore(ApplicationProvider.getApplicationContext())

    private fun BikeArtStore.bike(color: Int = 0) = BikeLook(models.first(), models.first().colors[color])

    @Test fun `the home starts without a bike`() {
        assertFalse(store().showOnHome.value)
        assertNull(store().onHome.value)
        assertNotNull("others still fall back to the first one", store().look.value)
    }

    @Test fun `choosing a bike does not put it there`() {
        val store = store()
        store.choose(store.bike())
        assertNull(store.onHome.value)
        assertNull(store().onHome.value)
    }

    @Test fun `turned on, it shows the one chosen and stays so`() {
        val store = store()
        store.setShowOnHome(true)
        assertNull("never one the rider didn't pick", store.onHome.value)
        store.choose(store.bike())
        assertEquals(store.bike(), store.onHome.value)
        store.choose(store.bike(1))
        assertEquals(store.bike(1), store.onHome.value)
        assertEquals(store.bike(1), store().onHome.value)
        store.setShowOnHome(false)
        assertNull(store.onHome.value)
        assertNull(store().onHome.value)
    }

    @Test fun `each bike keeps its own gauge adjustment`() {
        val store = store()
        store.setKmPerPercent(3.0)
        assertNull("nothing to adjust without a bike", store.kmPerPercent.value)
        fun pick(id: String) = store.models.first { it.id == id }.let { store.choose(BikeLook(it, it.colors.first())) }
        pick("grr450")
        assertEquals("measured", 1.739, store.kmPerPercent.value!!, 0.001)
        pick("himalayan450")
        assertNull(store.kmPerPercent.value)
        store.setKmPerPercent(2.6)
        assertEquals(2.6, store().kmPerPercent.value!!, 0.001)
        pick("grr450")
        assertEquals(1.739, store.kmPerPercent.value!!, 0.001)
        pick("himalayan450")
        assertEquals(2.6, store.kmPerPercent.value!!, 0.001)
    }
}
