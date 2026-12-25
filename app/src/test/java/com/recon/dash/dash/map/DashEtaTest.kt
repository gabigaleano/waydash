package com.recon.dash.dash.map

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.provider.Settings
import com.recon.dash.dash.nav.GeoPoint
import com.recon.dash.ui.dashEta
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.time.LocalDateTime
import java.time.ZoneId

/** A frame of the dash drawn by the real renderer, left in app/build/screens. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], application = Application::class, qualifiers = "es-rAR")
class DashEtaTest {
    private val context = RuntimeEnvironment.getApplication()
    private val now = LocalDateTime.of(2026, 12, 22, 16, 25).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()

    @Test fun `time left and hour of arrival`() {
        Settings.System.putString(context.contentResolver, Settings.System.TIME_12_24, "24")
        assertEquals("2h 15m" to "18:40", dashEta(context, 2 * 3600.0 + 15 * 60, now))
        assertEquals("24 min" to "16:49", dashEta(context, 24 * 60.0 + 20, now))
        assertEquals("1 min", dashEta(context, 10.0, now).first)
    }

    @Test fun `the pill is drawn low and centred, inside the round screen`() {
        Settings.System.putString(context.contentResolver, Settings.System.TIME_12_24, "24")
        val eta = dashEta(context, 2 * 3600.0 + 15 * 60, now)
        val with = draw(eta)
        assertTrue(dark(with, 263, 241))
        assertFalse(dark(draw(null), 263, 241))
        // Below the rider's arrow, clear of the dash's own bar.
        assertFalse(dark(with, 263, 232))
        // Narrow: nothing reaches the sides, and the rider stays in view.
        assertFalse(dark(with, 170, 260) || dark(with, 356, 260) || dark(with, 263, 288))
        File("build/screens/tablero-llegada.png").apply { parentFile!!.mkdirs() }.outputStream()
            .use { with.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun dark(b: Bitmap, x: Int, y: Int) = b.getPixel(x, y).let { Color.red(it) < 60 && Color.green(it) < 60 && Color.blue(it) < 60 }

    private fun draw(eta: Pair<String, String>?): Bitmap {
        // A finished scope: no map tile is asked for.
        val tiles = TileProvider(context, CoroutineScope(Job().apply { cancel() }))
        val at = GeoPoint(-36.0, -62.0)
        val ahead = listOf(at, GeoPoint(-35.9994, -62.0), GeoPoint(-35.9988, -61.9995), GeoPoint(-35.997, -61.9992))
        return Bitmap.createBitmap(526, 300, Bitmap.Config.ARGB_8888).also {
            MapRenderer(tiles).draw(Canvas(it), MapRenderer.Frame(
                centerLat = at.lat, centerLng = at.lng, zoom = 17, headingUp = true, riderLat = at.lat, riderLng = at.lng,
                route = ahead, travelledRoute = listOf(GeoPoint(-36.002, -62.0), at),
                etaPrimary = eta?.first, etaSecondary = eta?.second,
            ))
        }
    }
}
