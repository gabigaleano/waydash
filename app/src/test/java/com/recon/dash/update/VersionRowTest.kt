package com.recon.dash.update

import android.app.Application
import android.content.ComponentName
import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.recon.dash.ui.settings.VersionRow
import com.recon.dash.ui.theme.DarkSurface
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

/** The version row of Settings, left in app/build/screens. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], application = Application::class, qualifiers = "es-rAR-w360dp-h160dp-xhdpi")
class VersionRowTest {
    private val compose = createAndroidComposeRule<ComponentActivity>()

    // The test activity is not in the app's manifest.
    private val register = object : ExternalResource() {
        override fun before() {
            val app = ApplicationProvider.getApplicationContext<Application>()
            shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        }
    }

    @get:Rule val rules: RuleChain = RuleChain.outerRule(register).around(compose)

    @Test fun `the button is there only with a newer version`() {
        var state by mutableStateOf<UpdateState>(UpdateState.UpToDate)
        var taps = 0
        var updates = 0
        compose.setContent {
            ReconDashTheme { Column(Modifier.background(DarkSurface)) { VersionRow(state, { taps++ }, { updates++ }) } }
        }
        compose.onNodeWithText("Actualizar").assertDoesNotExist()
        compose.onNodeWithText("No hay una versión más nueva").performClick()
        assertEquals(1 to 0, taps to updates)

        state = UpdateState.Available(AppRelease("0.2.0", "", "", 1, null))
        compose.onNodeWithText("Versión 0.2.0 disponible").assertExists()
        compose.onNodeWithText("Actualizar").performClick()
        assertEquals(1 to 1, taps to updates)

        compose.waitForIdle()
        val view = compose.activity.window.decorView
        val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        compose.runOnUiThread { view.draw(Canvas(bitmap)) }
        File("build/screens/ajustes-version.png").apply { parentFile!!.mkdirs() }.outputStream()
            .use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
}
