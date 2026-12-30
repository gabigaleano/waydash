package com.recon.dash.ui.nav

import android.app.Application
import android.content.ComponentName
import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import com.recon.dash.dash.NavSessionManager.CameraAlert
import com.recon.dash.dash.nav.GeoPoint
import com.recon.dash.dash.nav.Maneuver
import com.recon.dash.dash.nav.ManeuverType
import com.recon.dash.dash.nav.ValhallaTripParser
import com.recon.dash.ui.theme.ReconDashTheme
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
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

/** The turn card's words, and the cards drawn on a phone, left in app/build/screens. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], application = Application::class, qualifiers = "es-rAR-w360dp-h1500dp-xhdpi")
class NavCardsTest {
    private val compose = createAndroidComposeRule<ComponentActivity>()
    private val app get() = ApplicationProvider.getApplicationContext<Application>()

    // The test activity is not in the app's manifest.
    private val register = object : ExternalResource() {
        override fun before() {
            shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        }
    }

    @get:Rule val rules: RuleChain = RuleChain.outerRule(register).around(compose)

    private fun m(type: ManeuverType, at: Double = 0.0, street: String = "", sign: String = "", exit: Boolean = false, count: Int = 0, pre: String = "") =
        Maneuver(type, "", GeoPoint(0.0, 0.0), at, roundaboutExitCount = count, streetName = street, sign = sign, isExit = exit, verbalPre = pre)

    private fun label(m: Maneuver, meters: Double = 300.0, on: String = "") = turnView(app, m, meters, "", on, "Casa").label

    @Test fun `the card says the exit, the street or, without a name, the turn`() {
        assertEquals("Salida AU7", label(m(ManeuverType.KEEP_RIGHT, street = "Autopista", sign = "AU7", exit = true)))
        assertEquals("AU1", label(m(ManeuverType.KEEP_RIGHT, street = "Autopista 25 de Mayo", sign = "AU1")))
        assertEquals("Avenida Rivadavia", label(m(ManeuverType.TURN_RIGHT, street = "Avenida Rivadavia")))
        assertEquals("Gire a la izquierda", label(m(ManeuverType.TURN_LEFT)))
        assertEquals("Mantenga la derecha", label(m(ManeuverType.KEEP_RIGHT, street = "AU1"), on = "AU1"))
        assertEquals("Rotonda, 2.ª salida", label(m(ManeuverType.ROUNDABOUT, street = "Murguiondo", count = 2)))
        assertEquals("Salga de la rotonda", label(m(ManeuverType.ROUNDABOUT, pre = "Salga de la rotonda.")))
        assertEquals("Llegada a Casa", label(m(ManeuverType.ARRIVE)))
    }

    @Test fun `far from the turn it says to go on, with the turn below`() {
        val exit = m(ManeuverType.KEEP_RIGHT, 9_000.0, sign = "AU7", exit = true)
        assertEquals("Siga por AU1", label(exit, 3_200.0, "AU1"))
        assertEquals("Siga derecho", label(exit, 3_200.0))
        assertEquals("Salida AU7", thenView(app, exit, null, 3_200.0, "AU1", "Casa")?.label)
    }

    @Test fun `only a turn right after the first is added`() {
        val exit = m(ManeuverType.KEEP_RIGHT, 1_000.0, sign = "AU7", exit = true)
        fun then(second: Maneuver?) = thenView(app, exit, second, 500.0, "AU1", "Casa")?.label
        assertEquals("AU7 Norte", then(m(ManeuverType.KEEP_LEFT, 1_300.0, street = "AU7 Norte")))
        assertNull(then(m(ManeuverType.KEEP_LEFT, 1_500.0, street = "AU7 Norte")))
        assertNull(then(m(ManeuverType.ROUNDABOUT, 1_050.0, pre = "Salga de la rotonda.")))
        assertNull(then(null))
    }

    @Test fun `the sign says the road first, then the exit number, then the place`() {
        fun sign(json: String) = ValhallaTripParser.signText(JSONObject(json))
        assertEquals("AU7", sign("""{"exit_toward_elements":[{"text":"Lugano"}],"exit_branch_elements":[{"text":"AU7"}]}"""))
        assertEquals("12", sign("""{"exit_toward_elements":[{"text":"Lugano"}],"exit_number_elements":[{"text":"12"}]}"""))
        assertEquals("Lugano", sign("""{"exit_toward_elements":[{"text":"Lugano"}]}"""))
        assertEquals("", sign("{}"))
        assertEquals("", ValhallaTripParser.signText(null))
    }

    @Test fun `draw them`() {
        val exit = m(ManeuverType.KEEP_RIGHT, 1_500.0, sign = "AU7", exit = true)
        val keep = m(ManeuverType.KEEP_LEFT, 1_700.0, street = "AU7")
        fun state(next: Maneuver, meters: Double, distance: String, second: Maneuver? = null, stop: String? = null) = NavDisplayState(
            etaText = "26 min", remainingText = "12,2 km", arrivalText = "20:59", nextStopName = stop,
            turn = turnView(app, next, meters, distance, "AU1", "Casa"), thenTurn = thenView(app, next, second, meters, "AU1", "Casa"),
        )
        compose.setContent {
            ReconDashTheme {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    TurnCard(state(exit, 1_500.0, "1,5 km", keep)) { CameraLine(CameraAlert(red = false, speed = true, "220 m", 80), 0.56f, over = false) }
                    TurnCard(state(exit, 3_200.0, "3,2 km"))
                    TurnCard(state(m(ManeuverType.TURN_LEFT, street = "Avenida Teniente General Luis Dellepiane"), 300.0, "300 m", stop = "Estación YPF"))
                    TurnCard(state(m(ManeuverType.ROUNDABOUT, count = 2), 200.0, "200 m"))
                    TurnCard(state(m(ManeuverType.UTURN), 100.0, "100 m")) { CameraLine(CameraAlert(red = true, speed = true, "90 m", 80), 0.8f, over = true) }
                    TurnCard(state(m(ManeuverType.TURN_RIGHT), 100.0, "100 m")) { CameraLine(CameraAlert(red = true, speed = false, "150 m"), 0.4f, over = false) }
                    TurnCard(state(m(ManeuverType.ARRIVE), 80.0, "80 m"))
                    TurnCard(NavDisplayState(rerouting = true))
                    TripBar(state(exit, 1_500.0, "1,5 km")) {}
                    TripBar(NavDisplayState(remainingText = "Ruta no disponible")) {}
                }
            }
        }
        compose.waitForIdle()
        val view = compose.activity.window.decorView
        val picture = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(picture))
        File("build/screens").mkdirs()
        File("build/screens/nav-cards.png").outputStream().use { picture.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
}
