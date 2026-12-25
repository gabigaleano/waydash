package com.recon.dash.dash.map

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import com.recon.dash.R
import com.recon.dash.dash.NavSessionManager
import com.recon.dash.dash.nav.GeoPoint
import com.recon.dash.speed.SpeedLimit
import com.recon.dash.weather.Hazard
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

/** Every weather badge drawn by the real renderer, left in app/build/screens. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], application = Application::class, qualifiers = "es-rAR")
class DashWeatherTest {
    private val context = RuntimeEnvironment.getApplication()
    private val at = GeoPoint(-36.0, -62.0)

    @Test fun `the badge sits under the speed sign and inside the round screen`() {
        val ahead = context.getString(R.string.nav_weather_ahead, 25)
        val left = context.getString(R.string.nav_weather_left, 25)
        assertEquals("25 km" to "25 km más", ahead to left)
        val none = draw(null)
        val frames = Hazard.entries.mapIndexed { i, h -> draw(NavSessionManager.WeatherBadge(h, if (i % 2 == 0) left else ahead)) }

        save("tablero-lluvia", listOf(frames[Hazard.RAIN.ordinal]))
        save("tablero-climas", frames)
        for (f in frames) {
            assertTrue(changed(none, f, 415..460, 172..216))
            // Nothing outside its place: not the sign, the arrival pill nor the bezel.
            assertFalse(changed(none, f, 0..525, 0..167))
            assertFalse(changed(none, f, 0..380, 0..299))
            assertFalse(changed(none, f, 496..525, 0..299))
            // Centred on the sign, whose middle is at 438.
            val xs = (0..525).filter { changed(none, f, it..it, 172..216) }
            assertEquals(438.0, (xs.first() + xs.last()) / 2.0, 1.5)
            assertFalse(changed(none, f, 0..525, 223..299))
        }
    }

    private fun changed(a: Bitmap, b: Bitmap, xs: IntRange, ys: IntRange) =
        ys.any { y -> xs.any { x -> a.getPixel(x, y) != b.getPixel(x, y) } }

    /** In rows of three. */
    private fun save(name: String, frames: List<Bitmap>) {
        val columns = minOf(3, frames.size)
        val sheet = Bitmap.createBitmap(columns * 526, (frames.size + columns - 1) / columns * 300, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(sheet)
        frames.forEachIndexed { i, f -> canvas.drawBitmap(f, i % columns * 526f, i / columns * 300f, Paint()) }
        File("build/screens/$name.png").apply { parentFile!!.mkdirs() }.outputStream()
            .use { sheet.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun draw(weather: NavSessionManager.WeatherBadge?): Bitmap {
        // A finished scope: no map tile is asked for.
        val tiles = TileProvider(context, CoroutineScope(Job().apply { cancel() }))
        val ahead = listOf(at, GeoPoint(-35.9994, -62.0), GeoPoint(-35.9988, -61.9995), GeoPoint(-35.997, -61.9992))
        return Bitmap.createBitmap(526, 300, Bitmap.Config.ARGB_8888).also {
            MapRenderer(tiles).draw(Canvas(it), MapRenderer.Frame(
                centerLat = at.lat, centerLng = at.lng, zoom = 17, headingUp = true, riderLat = at.lat, riderLng = at.lng,
                route = ahead, travelledRoute = listOf(GeoPoint(-36.002, -62.0), at),
                etaPrimary = "2h 15m", etaSecondary = "18:40",
                speedSign = NavSessionManager.SpeedSign(SpeedLimit(110, estimated = false), over = true),
                weather = weather,
            ))
        }
    }
}
