package com.recon.dash.ui.map

import android.app.Application
import android.content.ComponentName
import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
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

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], application = Application::class, qualifiers = "es-rAR-w360dp-h780dp-xhdpi")
class MapCreditTest {
    private val compose = createAndroidComposeRule<ComponentActivity>()

    // The test activity is not in the app's manifest.
    private val register = object : ExternalResource() {
        override fun before() {
            val app = ApplicationProvider.getApplicationContext<Application>()
            shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        }
    }

    @get:Rule val rules: RuleChain = RuleChain.outerRule(register).around(compose)

    private val opened = mutableListOf<String>()
    private val credit = "© OpenMapTiles © OpenStreetMap"
    private val icon = "Ver los créditos del mapa"

    private fun show(link: Boolean) {
        compose.mainClock.autoAdvance = false
        compose.setContent {
            CompositionLocalProvider(LocalUriHandler provides object : UriHandler {
                override fun openUri(uri: String) { opened += uri }
            }) { ReconDashTheme { MapCredit(link = link) } }
        }
    }

    /** Drawn a few times first: with the clock stopped nothing is, and what was never drawn still counts as transparent. */
    private fun assertCreditShown() {
        repeat(3) {
            compose.runOnUiThread {
                compose.activity.window.decorView.draw(Canvas(Bitmap.createBitmap(720, 200, Bitmap.Config.ARGB_8888)))
            }
            compose.mainClock.advanceTimeBy(100)
        }
        compose.onNodeWithText(credit).assertIsDisplayed()
    }

    @Test fun `it is whole for five seconds, then an icon that brings it back`() {
        show(link = true)
        compose.mainClock.advanceTimeBy(5_000)
        assertCreditShown()
        compose.onNodeWithText(credit).performClick()
        assertEquals(listOf("https://www.openstreetmap.org/copyright"), opened)

        compose.mainClock.advanceTimeBy(2_000)
        compose.onNodeWithText(credit).assertDoesNotExist()
        compose.onNodeWithContentDescription(icon).assertIsDisplayed().performClick()

        compose.mainClock.advanceTimeBy(1_000)
        assertCreditShown()
        compose.mainClock.advanceTimeBy(7_000)
        compose.onNodeWithText(credit).assertDoesNotExist()
        assertEquals("the icon opens no page", 1, opened.size)
    }

    @Test fun `where taps must not leave the app nothing stays`() {
        show(link = false)
        compose.mainClock.advanceTimeBy(5_000)
        assertCreditShown()
        compose.onNodeWithText(credit).performClick()
        compose.mainClock.advanceTimeBy(2_000)
        compose.onNodeWithText(credit).assertDoesNotExist()
        compose.onNodeWithContentDescription(icon).assertDoesNotExist()
        assertEquals(emptyList<String>(), opened)
    }
}
