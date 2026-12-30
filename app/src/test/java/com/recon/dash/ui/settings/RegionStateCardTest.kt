package com.recon.dash.ui.settings

import android.app.Application
import android.content.ComponentName
import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import com.recon.dash.data.DownloadState
import com.recon.dash.data.RegionAsset
import com.recon.dash.data.RegionManager
import com.recon.dash.ui.theme.ReconDashTheme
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
import java.io.File
import java.util.Locale

/** The card with the state of the offline data, left in app/build/screens. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], application = Application::class, qualifiers = "es-rAR-w360dp-h1000dp-xhdpi")
class RegionStateCardTest {
    private val compose = createAndroidComposeRule<ComponentActivity>()

    // The test activity is not in the app's manifest.
    private val register = object : ExternalResource() {
        override fun before() {
            val app = ApplicationProvider.getApplicationContext<Application>()
            shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        }
    }

    @get:Rule val rules: RuleChain = RuleChain.outerRule(register).around(compose)

    private val manifest = RegionManager.parseManifest(
        javaClass.getResource("/region_manifest_argentina.json")!!.readText(), "https://example.org/")

    private fun status(missing: Set<RegionAsset> = emptySet(), outdated: Set<RegionAsset> = emptySet()) =
        RegionAsset.entries.associateWith { AssetStatus(it !in missing, it in outdated, "20261226") }

    @Test fun `each state has its card`() {
        var downloads = 0
        val all = RegionAsset.entries.toSet()
        compose.setContent {
            ReconDashTheme {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(
                        status() to DownloadState.Complete("Argentina"),
                        status(missing = all) to DownloadState.Downloading(0.64f, "Argentina routing", RegionAsset.ROUTING),
                        status(missing = all) to DownloadState.Waiting("Argentina"),
                        status(missing = all) to DownloadState.Failed("Argentina map: sin conexión"),
                        status(missing = setOf(RegionAsset.SEARCH)) to DownloadState.Idle,
                        status(outdated = setOf(RegionAsset.MAP)) to DownloadState.Idle,
                        status(missing = all) to DownloadState.Idle,
                    ).forEach { (parts, download) -> RegionStateCard(manifest, parts, download, 1_544, false) { downloads++ } }
                }
            }
        }
        compose.onNodeWithText("Mapa de Argentina listo").assertIsDisplayed()
        compose.onNodeWithText("Descargando Argentina").assertIsDisplayed()
        compose.onNodeWithText("Descarga en espera").assertIsDisplayed()
        compose.onNodeWithText("Falta la búsqueda").assertIsDisplayed()
        compose.onNodeWithText("Hay datos nuevos de Argentina").assertIsDisplayed()
        compose.onNodeWithText("Descargar").performClick()
        compose.onNodeWithText("Actualizar").performClick()
        assertEquals(2, downloads)

        val view = compose.activity.window.decorView
        val picture = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(picture))
        File("build/screens").mkdirs()
        File("build/screens/region-cards.png").outputStream().use { picture.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun `the version reads as a date`() {
        assertEquals("26 dic 2026", dataDate("20261226", Locale.forLanguageTag("es-AR")).replace(".", ""))
        assertEquals("prueba", dataDate("prueba"))
    }
}
