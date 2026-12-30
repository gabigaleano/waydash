package com.recon.dash.ui.permissions

import android.Manifest
import android.app.Application
import android.content.ComponentName
import android.graphics.Bitmap
import android.graphics.Canvas
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.core.app.ActivityOptionsCompat
import androidx.test.core.app.ApplicationProvider
import com.recon.dash.ui.settings.PermissionsRow
import com.recon.dash.ui.theme.ReconDashTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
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

/** The permissions in Settings: the row and the list it opens, left in app/build/screens. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], application = Application::class, qualifiers = "es-rAR-w360dp-h780dp-xhdpi")
class PermissionsScreenTest {
    private val compose = createAndroidComposeRule<ComponentActivity>()
    private val app = ApplicationProvider.getApplicationContext<Application>()

    // The test activity is not in the app's manifest.
    private val register = object : ExternalResource() {
        override fun before() {
            shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
            // Android's library keeps the last list it read, also between tests.
            Settings.Secure.putString(app.contentResolver, "enabled_notification_listeners", "")
        }
    }

    @get:Rule val rules: RuleChain = RuleChain.outerRule(register).around(compose)

    private val required = arrayOf(
        Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_BACKGROUND_LOCATION,
        Manifest.permission.POST_NOTIFICATIONS,
    )

    private fun allowListener(pkg: String) {
        Settings.Secure.putString(app.contentResolver, "enabled_notification_listeners", "$pkg/com.recon.dash.media.MediaNotificationListener")
    }

    /** Answers no to every permission, as Android does by itself once it stops asking. */
    private val asked = mutableListOf<List<String>>()
    private val refuses = object : ActivityResultRegistryOwner {
        override val activityResultRegistry = object : ActivityResultRegistry() {
            override fun <I, O> onLaunch(requestCode: Int, contract: ActivityResultContract<I, O>, input: I, options: ActivityOptionsCompat?) {
                @Suppress("UNCHECKED_CAST") val names = (input as Array<String>).toList()
                asked += names
                dispatchResult(requestCode, names.associateWith { false })
            }
        }
    }

    private var taps = 0
    private fun showRow() = compose.setContent { ReconDashTheme { Column { PermissionsRow { taps++ } } } }
    private fun showPage() = compose.setContent {
        CompositionLocalProvider(LocalActivityResultRegistryOwner provides refuses) {
            ReconDashTheme { PermissionsSettingsScreen(onBack = { taps++ }) }
        }
    }

    private fun save(name: String) {
        val view = compose.activity.window.decorView
        val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        compose.runOnUiThread { view.draw(Canvas(bitmap)) }
        File("build/screens/$name.png").apply { parentFile!!.mkdirs() }.outputStream()
            .use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun `the row names what is missing and opens the list`() {
        shadowOf(app).grantPermissions(Manifest.permission.ACCESS_FINE_LOCATION)
        allowListener(app.packageName)
        showRow()
        compose.onNodeWithText("Faltan 2 permisos").assertIsDisplayed()
        compose.onNodeWithText("Ubicación en segundo plano, Notificaciones").performClick()
        assertEquals(1, taps)
    }

    @Test fun `the row says when nothing is missing`() {
        shadowOf(app).grantPermissions(*required)
        allowListener(app.packageName)
        showRow()
        compose.onNodeWithText("Todos otorgados").assertIsDisplayed()
    }

    @Test fun `with everything granted the list stays open and offers nothing`() {
        shadowOf(app).grantPermissions(*required)
        allowListener(app.packageName)
        showPage()
        compose.onAllNodesWithText("Otorgado").assertCountEquals(4)
        compose.onAllNodesWithText("Otorgar").assertCountEquals(0)
        compose.onNodeWithText("Atrás").performClick()
        assertEquals(1, taps)
    }

    @Test fun `the list shows a permission granted meanwhile in the system settings`() {
        showPage()
        compose.onAllNodesWithText("Otorgar").assertCountEquals(4)
        save("permisos")
        allowListener(app.packageName)
        compose.mainClock.advanceTimeBy(1_500)
        compose.onAllNodesWithText("Otorgado").assertCountEquals(1)
    }

    @Test fun `a permission Android no longer asks for opens the app's page in the system settings`() {
        showPage()
        compose.onAllNodesWithText("Otorgar").onFirst().performClick()
        compose.waitForIdle()
        assertEquals(listOf(LOCATION), asked)
        val opened = shadowOf(compose.activity).nextStartedActivity
        assertEquals(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, opened.action)
        assertEquals("package:${app.packageName}", opened.data.toString())
    }

    @Test fun `turning down a question that was shown opens nothing`() {
        shadowOf(app.packageManager).setShouldShowRequestPermissionRationale(Manifest.permission.ACCESS_FINE_LOCATION, true)
        showPage()
        compose.onAllNodesWithText("Otorgar").onFirst().performClick()
        compose.waitForIdle()
        assertEquals(listOf(LOCATION), asked)
        assertNull(shadowOf(compose.activity).nextStartedActivity)
    }

    @Test fun `notification access given to the test version is not this one's`() {
        allowListener(app.packageName + ".debug")
        assertFalse(grantedPermissions(app).listener)
        allowListener(app.packageName)
        assertTrue(grantedPermissions(app).listener)
    }

    @Test fun `the published version has no notification access to ask for`() {
        shadowOf(app.packageManager).removeService(ComponentName(app, "com.recon.dash.media.MediaNotificationListener"))
        shadowOf(app).grantPermissions(*required)
        assertTrue(grantedPermissions(app).all)
        showPage()
        compose.onAllNodesWithText("Otorgado").assertCountEquals(3)
        compose.onAllNodesWithText("Acceso a notificaciones").assertCountEquals(0)
    }

    @Test @Config(sdk = [28])
    fun `Android 9 has no background location to ask for`() {
        shadowOf(app).grantPermissions(Manifest.permission.ACCESS_FINE_LOCATION)
        allowListener(app.packageName)
        assertTrue(grantedPermissions(app).all)
        showPage()
        compose.onAllNodesWithText("Ubicación en segundo plano").assertCountEquals(0)
    }
}
