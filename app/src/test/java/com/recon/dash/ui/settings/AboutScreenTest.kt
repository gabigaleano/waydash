package com.recon.dash.ui.settings

import android.app.Application
import android.content.ComponentName
import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.test.core.app.ApplicationProvider
import com.recon.dash.R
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

/** "Acerca de" and "Avisos y licencias", left in app/build/screens. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], application = Application::class, qualifiers = "es-rAR-w360dp-h2000dp-xhdpi")
class AboutScreenTest {
    private val compose = createAndroidComposeRule<ComponentActivity>()

    // The test activity is not in the app's manifest.
    private val register = object : ExternalResource() {
        override fun before() {
            val app = ApplicationProvider.getApplicationContext<Application>()
            shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        }
    }

    @get:Rule val rules: RuleChain = RuleChain.outerRule(register).around(compose)

    private var licenses = 0
    private var backs = 0

    private fun showAbout() {
        compose.setContent {
            ReconDashTheme {
                AboutScreen(onLicensesTap = { licenses++ }, onBack = { backs++ })
            }
        }
    }

    private fun text(id: Int): String = compose.activity.getString(id)

    private fun save(name: String) {
        compose.waitForIdle()
        val view = compose.activity.window.decorView
        val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        compose.runOnUiThread { view.draw(Canvas(bitmap)) }
        File("build/screens/$name.png").apply { parentFile!!.mkdirs() }.outputStream()
            .use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun `about says whose the pictures are, that there is no warranty, and its links work`() {
        showAbout()
        compose.onNodeWithText(text(R.string.about_pictures)).assertIsDisplayed()
        compose.onNodeWithText(text(R.string.about_license)).assertIsDisplayed()
        compose.onNodeWithText("Overture Maps Foundation, ", substring = true).assertIsDisplayed()
        compose.onNodeWithText("Secretaría de Energía", substring = true).assertIsDisplayed()
        // The last line is in sight, so the picture holds the whole page.
        assertTrue(compose.onNodeWithText(text(R.string.about_contact_link)).getUnclippedBoundsInRoot().bottom.value <= 2000f)
        save("acerca-de")

        compose.onNodeWithText("Avisos y licencias").performScrollTo().performClick()
        assertEquals(1 to 0, licenses to backs)
        compose.onNodeWithText("Atrás").performScrollTo().performClick()
        assertEquals(1 to 1, licenses to backs)
    }

    @Test fun `the contact line opens a mail to the address it shows`() {
        showAbout()
        compose.onNodeWithText(text(R.string.about_contact_link)).performScrollTo().performClick()
        val opened = shadowOf(compose.activity).nextStartedActivity.data!!
        assertEquals("mailto", opened.scheme)
        assertTrue(text(R.string.about_contact_link).endsWith(opened.schemeSpecificPart))
    }

    @Test @Config(qualifiers = "en-rUS-w360dp-h2000dp-xhdpi")
    fun `about reads in English`() {
        showAbout()
        compose.onNodeWithText("About").assertIsDisplayed()
        compose.onNodeWithText(text(R.string.about_pictures)).assertIsDisplayed()
        compose.onNodeWithText("Notices and licenses").assertIsDisplayed()
        compose.onNodeWithText("Report a problem").assertIsDisplayed()
        assertTrue(compose.onNodeWithText(text(R.string.about_contact_link)).getUnclippedBoundsInRoot().bottom.value <= 2000f)
        save("acerca-de-ingles")
    }

    @Test @Config(qualifiers = "es-rAR-w360dp-h780dp-xhdpi")
    fun `the notice comes first and the licenses follow it in the same page`() {
        compose.setContent { ReconDashTheme { LicensesScreen(onBack = { backs++ }) } }
        compose.onNodeWithText("Copyright 2026 Gabriel Galeano", substring = true).assertIsDisplayed()
        save("licencias")

        val page = compose.onNode(hasScrollToIndexAction())
        page.performScrollToNode(hasText("Motorcycle pictures"))
        for ((_, title) in LEGAL_TEXTS) if (title != null) page.performScrollToNode(hasText(title))
        page.performScrollToNode(hasText("GNU AFFERO GENERAL PUBLIC LICENSE", substring = true))
        save("licencias-agpl")

        compose.onNodeWithText("Atrás").performClick()
        assertEquals(1, backs)
    }

    @Test fun `every legal text in the app is the one at the root of the repository`() {
        val assets = ApplicationProvider.getApplicationContext<Application>().assets
        for ((file, _) in LEGAL_TEXTS) {
            val packed = assets.open(file).bufferedReader().use { it.readText() }
            assertEquals(file, original(file).unixLines(), packed.unixLines())
        }
    }

    @Test fun `joining the lines of a legal text loses no word`() {
        for ((file, _) in LEGAL_TEXTS) {
            val text = original(file)
            val kept = text.lineSequence()
                .filterNot { line -> line.trim().let { t -> t.isNotEmpty() && t.all { it == '=' || it == '-' } } }
                .joinToString("\n")
            assertEquals(file, words(kept), words(legalBlocks(text).joinToString("\n") { it.text }))
        }
    }

    @Test fun `a wrapped line is joined and a short one keeps its break`() {
        val text = "This line is long enough to have been wrapped by the editor,\n" +
            "so it goes on here.\n" +
            "\n" +
            "Jane Doe\n" +
            "https://example.org"
        assertEquals(
            listOf(
                "This line is long enough to have been wrapped by the editor, so it goes on here.",
                "Jane Doe\nhttps://example.org",
            ),
            legalBlocks(text).map { it.text },
        )
    }

    @Test fun `only the ruled lines of the notice are titles`() {
        assertEquals(
            listOf("Motorcycle pictures", "Code that came with Recon Dash", "Libraries and other material in the app"),
            legalBlocks(original("legal/NOTICE.txt")).filter { it.isTitle }.map { it.text },
        )
        assertTrue(legalBlocks(original("legal/LICENSE.txt")).none { it.isTitle })
    }

    /** The unit tests run in the app module; the texts live one folder up. */
    private fun original(asset: String): String {
        val name = asset.removePrefix("legal/")
        val path = when (name) {
            "NOTICE.txt", "LICENSE.txt" -> name.removeSuffix(".txt")
            else -> "LICENSES/$name"
        }
        return File("..", path).readText()
    }

    private fun String.unixLines() = replace("\r\n", "\n")

    private fun words(text: String) = text.split(Regex("\\s+")).filter { it.isNotEmpty() }
}
