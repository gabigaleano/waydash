package com.recon.dash.ui.history

import android.app.Application
import android.content.ComponentName
import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.height
import androidx.test.core.app.ApplicationProvider
import com.recon.dash.dash.nav.GeoPoint
import com.recon.dash.data.RideRecord
import com.recon.dash.ui.theme.ReconDashTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** The ride page around its map (a plain box here), left in app/build/screens. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], application = Application::class, qualifiers = "es-rAR-w360dp-h780dp-xhdpi")
class RideDetailPageTest {
    private val compose = createAndroidComposeRule<ComponentActivity>()

    // The test activity is not in the app's manifest.
    private val register = object : ExternalResource() {
        override fun before() {
            val app = ApplicationProvider.getApplicationContext<Application>()
            shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        }
    }

    @get:Rule val rules: RuleChain = RuleChain.outerRule(register).around(compose)

    private var backs = 0
    private var deletes = 0

    private fun show(withMap: Boolean) {
        val ride = RideRecord(
            startTime = 1_781_870_000_000, endTime = 1_781_878_640_000, distanceMeters = 138_600.0, durationSeconds = 8640,
            avgSpeedKmh = 57.8, maxSpeedKmh = 104.0, fuelLitres = 4.2, fuelDistanceMeters = 138_600.0, fuelCost = 7560.0,
        )
        val ends = RideEnds(
            RidePlace("Villa Carlos Paz", null, "Punilla, Córdoba"), RidePlace("Mina Clavero", null, "San Alberto, Córdoba"),
            null, GeoPoint(-31.7, -65.0), "Mina Clavero",
        )
        compose.setContent {
            ReconDashTheme {
                RideDetailPage(ride, ends, { backs++ }, { _, _, _ -> }, { deletes++ },
                    map = if (withMap) { _ -> Box(Modifier.fillMaxSize().background(Color(0xFF25303A)).testTag("map")) } else null)
            }
        }
    }

    private fun save(name: String) {
        compose.waitForIdle()
        val view = compose.activity.window.decorView
        val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        compose.runOnUiThread { view.draw(Canvas(bitmap)) }
        File("build/screens/$name.png").apply { parentFile!!.mkdirs() }.outputStream()
            .use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun `the map takes a third, opens to the whole screen and back closes it first`() {
        show(withMap = true)
        assertEquals(260f, compose.onNodeWithTag("map").getUnclippedBoundsInRoot().height.value, 1f)
        save("viaje-mapa")

        compose.onNodeWithContentDescription("Ver el mapa en pantalla completa").performClick()
        assertEquals(780f, compose.onNodeWithTag("map").getUnclippedBoundsInRoot().height.value, 1f)
        compose.onNodeWithText("Distancia").assertDoesNotExist()

        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.onNodeWithText("Distancia").assertIsDisplayed()
        assertEquals(0, backs)
        compose.onNodeWithContentDescription("Atrás").performClick()
        assertEquals(1, backs)
    }

    /** As much room for the data as a 360x780 phone leaves under the map with Android's three-button bar. */
    @Test @Config(qualifiers = "es-rAR-w360dp-h708dp-xhdpi")
    fun `the delete button fits without scrolling`() {
        show(withMap = true)
        save("viaje-justo")
        assertTrue(compose.onNodeWithText("Eliminar viaje").getUnclippedBoundsInRoot().bottom.value <= 708f)
    }

    @Test fun `deleting asks first`() {
        show(withMap = true)
        compose.onNodeWithText("Eliminar viaje").performClick()
        compose.onNodeWithText("¿Eliminar este viaje?").assertIsDisplayed()
        compose.onNodeWithText("Cancelar").performClick()
        compose.onNodeWithText("¿Eliminar este viaje?").assertDoesNotExist()
        assertEquals(0, deletes)

        compose.onNodeWithText("Eliminar viaje").performClick()
        compose.onNodeWithText("Eliminar").performClick()
        assertEquals(1, deletes)
    }

    @Test fun `a ride without its track keeps the plain title`() {
        show(withMap = false)
        compose.onNodeWithText("Detalle del viaje").assertIsDisplayed()
        save("viaje-sin-mapa")
    }

    @Test @Config(qualifiers = "es-rAR-w320dp-h480dp-xhdpi")
    fun `on a small phone the data scrolls under the map`() {
        show(withMap = true)
        compose.onNodeWithText("Eliminar viaje").performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag("map").assertIsDisplayed()
    }
}
