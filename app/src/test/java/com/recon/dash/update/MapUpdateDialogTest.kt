package com.recon.dash.update

import android.app.Application
import android.content.ComponentName
import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.recon.dash.data.RegionAsset
import com.recon.dash.ui.theme.ReconDashTheme
import com.recon.dash.ui.update.MapUpdateDialog
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowDialog
import java.io.File

/** The dialog that offers newer maps, left in app/build/screens. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], application = Application::class, qualifiers = "es-rAR-w360dp-h640dp-xhdpi")
class MapUpdateDialogTest {
    private val compose = createAndroidComposeRule<ComponentActivity>()

    // The test activity is not in the app's manifest.
    private val register = object : ExternalResource() {
        override fun before() {
            val app = ApplicationProvider.getApplicationContext<Application>()
            shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        }
    }

    @get:Rule val rules: RuleChain = RuleChain.outerRule(register).around(compose)

    private fun shot(name: String) {
        compose.waitForIdle()
        val view = ShadowDialog.getLatestDialog().window!!.decorView
        val picture = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        compose.runOnUiThread { view.draw(Canvas(picture)) }
        val file = File("build/screens/map_update_$name.png").apply { parentFile?.mkdirs() }
        file.outputStream().use { picture.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun `each step has its texts and its buttons`() {
        var step by mutableStateOf<MapUpdateStep>(MapUpdateStep.Ready)
        val taps = mutableListOf<String>()
        val update = MapUpdate("Argentina", listOf(RegionAsset.ROUTING), 725,
            listOf(mapOf("es" to "Avisos de peaje completos.", "en" to "Complete toll warnings.")))
        var mobileData by mutableStateOf<Boolean?>(false)
        compose.setContent {
            ReconDashTheme { MapUpdateDialog(update, step, mobileData, { mobileData = it }, { taps += "install" }, { taps += "cancel" }, { taps += "close" }) }
        }
        compose.onNodeWithText("Argentina: rutas · 725 MB").assertExists()
        compose.onNodeWithText("Avisos de peaje completos.").assertExists()
        compose.onNodeWithText("Está con datos móviles: la descarga va a esperar al WiFi.").assertExists()
        shot("ready")
        compose.onNodeWithText("Permitir datos móviles").performClick()
        assertEquals(true, mobileData)
        compose.onNodeWithText("Está con datos móviles: la descarga va a esperar al WiFi.").assertDoesNotExist()
        mobileData = null
        compose.onNodeWithText("Permitir datos móviles").assertDoesNotExist()
        compose.onNodeWithText("Actualizar").performClick()
        compose.onNodeWithText("Más tarde").performClick()

        step = MapUpdateStep.Downloading(42)
        compose.onNodeWithText("Descargando… 42 %").assertExists()
        shot("downloading")
        compose.onNodeWithText("Ocultar").performClick()
        compose.onNodeWithText("Cancelar").performClick()

        step = MapUpdateStep.Waiting
        mobileData = false
        compose.onNodeWithText("Esperando WiFi. La descarga empieza sola con la app abierta.").assertExists()
        compose.onNodeWithText("Ocultar").assertExists()
        shot("waiting")
        mobileData = null

        step = MapUpdateStep.Failed
        compose.onNodeWithText("Reintentar").performClick()

        step = MapUpdateStep.Done
        compose.onNodeWithText("Mapas actualizados").assertExists()
        shot("done")
        compose.onNodeWithText("Más tarde").assertDoesNotExist()
        compose.onNodeWithText("Aceptar").performClick()
        assertEquals(listOf("install", "close", "close", "cancel", "install", "close"), taps)
    }
}
