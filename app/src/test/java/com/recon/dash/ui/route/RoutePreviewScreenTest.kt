package com.recon.dash.ui.route

import android.app.Application
import android.content.ComponentName
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.view.View
import androidx.activity.ComponentActivity
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.semantics.SemanticsActions
import androidx.test.core.app.ApplicationProvider
import com.recon.dash.R
import com.recon.dash.dash.nav.GeoPoint
import com.recon.dash.dash.nav.Route
import com.recon.dash.fuel.FuelPlan
import com.recon.dash.fuel.FuelStation
import com.recon.dash.fuel.RouteStation
import com.recon.dash.trip.TripStop
import com.recon.dash.ui.theme.ReconDashTheme
import com.recon.dash.weather.Hazard
import com.recon.dash.weather.OpenMeteo
import com.recon.dash.weather.RouteWeather
import com.recon.dash.weather.Stretch
import com.recon.dash.weather.WeatherReport
import com.recon.dash.weather.WeatherSegment
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assume.assumeTrue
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
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

/**
 * The real route preview (all but the map), drawn and tapped on the PC: no phone or emulator. Each test leaves a
 * picture in app/build/screens.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], application = Application::class, qualifiers = "es-rAR-w360dp-h780dp-xhdpi")
class RoutePreviewScreenTest {
    private val compose = createAndroidComposeRule<ComponentActivity>()

    // The test activity is not in the app's manifest.
    private val register = object : ExternalResource() {
        override fun before() {
            val app = ApplicationProvider.getApplicationContext<Application>()
            shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        }
    }

    @get:Rule val rules: RuleChain = RuleChain.outerRule(register).around(compose)

    private var state by mutableStateOf<WeatherState>(WeatherState.Loading)
    private var departure by mutableStateOf<Long?>(null)
    private var retries = 0

    private var stopsAsked = 0
    private var starts = 0
    private val trip = RoutePreviewState.Ready(
        destinationName = "San Carlos de Bariloche", distanceText = "1580 km", etaText = "18h 40m", turnCount = 24,
        totalMeters = 1_580_000.0, totalSeconds = 67_200.0, maneuvers = listOf("Salga por Avenida del Libertador"),
    )

    /** MapLibre does not draw here: a picture of the map if there is one in build/screens-map, else grey. */
    @Composable
    private fun MapPicture() {
        val name = if ((state as? WeatherState.Ready)?.report?.segments.isNullOrEmpty()) "clear" else "weather"
        val picture = BitmapFactory.decodeFile("build/screens-map/$name.png")
        if (picture != null) Image(picture.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        else Box(Modifier.fillMaxSize().background(Color.DarkGray))
    }

    private var fuelRetries = 0
    private var bikeAsked = 0
    private var fuelToggles = 0
    private var downloads = 0

    /** Opens [unfold], one of the two lines that fold out. */
    private fun show(first: WeatherState, trip: RoutePreviewState.Ready = this.trip, unfold: String? = "Clima en ruta") {
        state = first
        compose.setContent {
            ReconDashTheme {
                PreviewPage(onStart = { starts++ }, map = { MapPicture() }) {
                    ReadyContent(
                        trip, { fuelToggles++ }, {}, {}, {}, onAddStop = { stopsAsked++ },
                        onDownloadRegion = { downloads++ }, onRetryFuel = { fuelRetries++ }, onChooseBike = { bikeAsked++ }, departure = departure,
                    ) {
                        TripWeather(state, trip.totalMeters, departure, { departure = it }, { retries++ })
                    }
                }
            }
        }
        compose.waitForIdle()
        if (unfold != null) compose.onNodeWithText(unfold).performScrollTo().performClick()
        compose.waitForIdle()
    }

    private fun save(name: String, view: View = compose.activity.window.decorView) {
        compose.waitForIdle()
        val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        compose.runOnUiThread { view.draw(Canvas(bitmap)) }
        val file = File("build/screens/$name.png").apply { parentFile!!.mkdirs() }
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun at(day: Long, hour: Int, minute: Int = 0): Long =
        LocalDate.now().plusDays(day).atTime(LocalTime.of(hour, minute)).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()

    private fun segment(hazard: Hazard, from: Int, to: Int, start: Long, end: Long, hail: Boolean = false) =
        WeatherSegment(hazard, from * 1000.0, to * 1000.0, start, end, 70, 3.2, 75.0, hail)

    private fun ready(segments: List<WeatherSegment>, missing: List<Stretch> = emptyList(), clear: Boolean = false) =
        WeatherState.Ready(WeatherReport(segments, 8.6, 31.2, missing, clear), emptyList())

    @Test fun `what may well not happen is told as possible`() {
        show(ready(listOf(
            segment(Hazard.STORM, 0, 15, at(0, 15), at(0, 15, 15)).copy(likely = false, maxProbability = 68),
            segment(Hazard.RAIN, 15, 29, at(0, 15, 15), at(0, 15, 30)).copy(maxProbability = 68),
        )))
        compose.onNodeWithText("Lluvia y posible tormenta").assertExists()
        compose.onNodeWithText("Posible tormenta").assertExists()
        save("5-posible")
    }

    @Test fun `unsure rain is told as possible, with how much`() {
        show(ready(listOf(segment(Hazard.RAIN, 15, 29, at(0, 15, 15), at(0, 15, 30)).copy(likely = false, maxProbability = 51, maxPrecipitation = 0.6))))
        compose.onAllNodesWithText("Posible lluvia").assertCountEquals(2)
        save("6-posible-lluvia")
    }

    @Test fun `every hazard and a stretch without forecast`() {
        val d = at(1, 6)
        departure = d
        show(ready(
            listOf(
                segment(Hazard.RAIN, 280, 350, at(1, 9, 15), at(1, 10, 5)),
                segment(Hazard.STORM, 510, 590, at(1, 12), at(1, 12, 55), hail = true),
                segment(Hazard.WIND, 890, 1120, at(1, 16, 30), at(1, 19, 10)),
                segment(Hazard.FOG, 1200, 1240, at(1, 20), at(1, 20, 30)),
                segment(Hazard.SNOW, 1490, 1530, at(1, 23, 35), at(2, 0, 5)),
                segment(Hazard.FREEZING_RAIN, 1530, 1560, at(2, 0, 5), at(2, 0, 30)),
                segment(Hazard.WIND, 1540, 1580, at(2, 0, 10), at(2, 0, 45)),
            ),
            missing = listOf(Stretch(1_560_000.0, 1_580_000.0)),
        ))
        compose.onNodeWithText("km 280 a 350").assertExists()
        compose.onNodeWithText("km 1560 a 1580").assertExists()
        compose.onNodeWithText("Buen clima en el camino").assertDoesNotExist()
        save("1-avisos")
        compose.onNodeWithText("+3 más").performScrollTo().performClick()
        compose.onNodeWithText("km 1540 a 1580").assertExists()
    }

    @Test fun `all clear`() {
        show(ready(emptyList(), clear = true))
        compose.onNodeWithText("Buen clima en el camino").assertIsDisplayed()
        compose.onNodeWithText("Si sale ahora").assertIsDisplayed()
        save("2-buen-clima")
    }

    @Test fun `the usual trip in one glance`() {
        val rain = segment(Hazard.RAIN, 280, 350, at(0, 23, 15), at(0, 23, 50))
        val wind = segment(Hazard.WIND, 890, 1120, at(1, 6, 30), at(1, 9, 10))
        show(ready(listOf(rain, wind)), unfold = null)
        compose.onNodeWithText("Lluvia y viento fuerte").assertIsDisplayed()
        compose.onNodeWithText("km 280 a 350").assertDoesNotExist()
        save("8-dos-avisos")
        compose.onNodeWithText("Agregar parada").performClick()
        assertEquals(1, stopsAsked)
        compose.onNodeWithText("Iniciar navegación").performClick()
        assertEquals(1, starts)
        departure = at(1, 7)
        compose.onNodeWithText("Sale mañana 07:00", substring = true).assertIsDisplayed()
        save("9-otra-hora")
        compose.onNodeWithText("Salga por Avenida del Libertador").assertDoesNotExist()
        compose.onNodeWithText("Indicaciones").performScrollTo().performClick()
        compose.onNodeWithText("Salga por Avenida del Libertador").performScrollTo().assertIsDisplayed()
    }

    @Test fun `alternatives, and a name too long for its line`() {
        show(
            ready(emptyList(), clear = true),
            trip.copy(
                destinationName = "Estación de Servicio YPF Full Ruta Nacional 237 Piedra del Águila",
                alternatives = listOf(RouteChoice("1580 km", "18h 40m", 24, true), RouteChoice("1622 km", "19h 5m", 30, false)),
            ),
        )
        compose.onNodeWithText("18h 40m").assertIsDisplayed()
        save("10-alternativas")
    }

    private fun fuel(rangeKm: Int?, full: Int? = null) = FuelPlan.trip(
        trip.totalMeters,
        listOf("YPF" to 198, "Shell" to 489, "Axion" to 775, "" to 1064, "Puma" to 1352)
            .map { (name, km) -> RouteStation(FuelStation(name, GeoPoint(0.0, 0.0)), km * 1000.0) },
        rangeKm, hasStationData = true, fullTankKm = full,
    )

    @Test fun `fuel stops with the range left at each`() {
        show(ready(emptyList(), clear = true), trip.copy(fuel = fuel(240, 330)), unfold = "Nafta en ruta")
        compose.onNodeWithText("5 paradas sugeridas").assertExists()
        compose.onNodeWithText("Autonomía actual 240 km, con tanque lleno 330 km").assertExists()
        compose.onAllNodesWithText("Llega con 42 km de autonomía").assertCountEquals(2)
        compose.onNodeWithText("Llega con 39 km de autonomía").assertExists()
        save("11-nafta")
        compose.onNodeWithText("Agregar las 5 paradas").performScrollTo().performClick()
        assertEquals(1, fuelToggles)
    }

    @Test fun `a suggested stop is changed for another station`() {
        val plan = FuelPlan.trip(
            700_000.0,
            listOf("YPF Las Flores" to 120, "Shell" to 185, "" to 198, "Axion Azul" to 210, "Puma" to 420, "YPF Olavarría" to 480)
                .map { (name, km) -> RouteStation(FuelStation(name, GeoPoint(0.0, km.toDouble())), km * 1000.0) },
            240, hasStationData = true, fullTankKm = 330,
        )
        val picked = ArrayList<Pair<Int, String>>()
        compose.setContent {
            ReconDashTheme {
                PreviewPage(onStart = {}, map = { MapPicture() }) {
                    ReadyContent(trip.copy(fuel = plan), {}, {}, {}, {}, onChangeFuelStop = { i, c -> picked += i to c.at.station.name }, weather = null)
                }
            }
        }
        compose.onNodeWithText("Nafta en ruta").performClick()
        compose.onNodeWithText("YPF Las Flores").assertDoesNotExist()
        compose.onNodeWithText("Axion Azul").performScrollTo().performClick()
        save("nafta-cambiar")
        compose.onNodeWithText("YPF Las Flores").performScrollTo().performClick()
        assertEquals(listOf(0 to "YPF Las Flores"), picked)
        // Folded again.
        compose.onNodeWithText("Shell").assertDoesNotExist()
    }

    @Test fun `without the dash it says the range is an estimate`() {
        show(ready(emptyList(), clear = true), trip.copy(fuel = fuel(324, 324), fuelEstimated = true), unfold = "Nafta en ruta")
        compose.onNodeWithText("Estimado con tanque lleno: 324 km", substring = true).assertExists()
        compose.onNodeWithText("5 paradas sugeridas").assertExists()
    }

    @Test fun `without a bike it asks for one`() {
        show(ready(emptyList(), clear = true), trip.copy(fuel = fuel(null), fuelSearch = FuelSearch.SEARCHING), unfold = "Nafta en ruta")
        compose.onNode(hasText("Elija su moto") and hasClickAction() and !hasText("Nafta en ruta")).performScrollTo().performClick()
        assertEquals(1, bikeAsked)
        save("12-sin-moto")
    }

    @Test fun `stations that do not answer can be asked again`() {
        val none = FuelPlan.trip(trip.totalMeters, emptyList(), 240, hasStationData = false, fullTankKm = 330)
        show(ready(emptyList(), clear = true), trip.copy(fuel = none, fuelSearch = FuelSearch.FAILED), unfold = "Nafta en ruta")
        compose.onNodeWithText("Sin respuesta").assertExists()
        compose.onNodeWithText("Reintentar").performScrollTo().performClick()
        assertEquals(1, fuelRetries)
        save("13-sin-respuesta")
    }

    @Test fun `weather and fuel turned off leave no line`() {
        compose.setContent {
            ReconDashTheme { ReadyContent(trip, {}, {}, {}, {}, showFuel = false, weather = null) }
        }
        compose.onNodeWithText("Clima en ruta").assertDoesNotExist()
        compose.onNodeWithText("Nafta en ruta").assertDoesNotExist()
        compose.onNodeWithText("Indicaciones").assertExists()
    }

    @Test fun `gravel and tolls are each switched on their own`() {
        var gravel = 0
        var tolls = 0
        compose.setContent {
            ReconDashTheme {
                PreviewPage(onStart = {}, map = { MapPicture() }) {
                    ReadyContent(trip.copy(allowGravel = true), {}, {}, { tolls++ }, {}, onToggleAllowGravel = { gravel++ }, weather = null)
                }
            }
        }
        compose.onNodeWithText("Evitar peajes").performScrollTo().performClick()
        assertEquals(1 to 0, tolls to gravel)
        compose.onNodeWithText("Permitir ripio").performScrollTo().performClick()
        assertEquals(1 to 1, tolls to gravel)
        save("ripio")
    }

    @Test fun `a toll that may not be avoided is said next to the time`() {
        show(ready(emptyList(), clear = true), trip.copy(avoidTolls = true, tollWarning = true), unfold = null)
        compose.onNodeWithText("Esta ruta puede tener peajes").assertIsDisplayed()
        save("peajes")
    }

    @Test fun `without tolls to warn of, nothing is said`() {
        show(ready(emptyList(), clear = true), trip.copy(avoidTolls = true), unfold = null)
        compose.onNodeWithText("Esta ruta puede tener peajes").assertDoesNotExist()
        compose.onNodeWithText("Evitando peajes").assertIsDisplayed()
        save("evitando-peajes")
    }

    @Test fun `a region not downloaded is one more line`() {
        show(ready(emptyList(), clear = true), trip.copy(downloadableRegionName = "Argentina"), unfold = null)
        compose.onNodeWithText("Mapa sin conexión").performScrollTo().performClick()
        assertEquals(1, downloads)
        save("mapa-sin-conexion")
    }

    @Test fun `only the rider's own stops can be moved`() {
        val at = GeoPoint(-36.0, -62.0)
        val moved = mutableListOf<Pair<Int, Int>>()
        compose.setContent {
            ReconDashTheme {
                StopsCard(
                    listOf(TripStop.fuel(FuelStation("YPF", at)), TripStop("Santa Rosa", at), TripStop.fuel(FuelStation("Axion", at))),
                    places = listOf(StopPlace(223, "2h 44m"), StopPlace(610, "7h 20m"), StopPlace(718, "8h 45m")),
                    canAdd = true, showAdd = false, onAdd = {}, onChange = {}, onMove = { i, d -> moved += i to d }, onRemove = {},
                )
            }
        }
        compose.onNodeWithText("Santa Rosa").assertDoesNotExist()
        compose.onNodeWithText("3, la primera en el km 223").performClick()
        compose.onNodeWithText("km 610, a 7h 20m").assertExists()
        compose.onAllNodesWithContentDescription(compose.activity.getString(R.string.route_stop_remove)).assertCountEquals(3)
        compose.onAllNodesWithContentDescription(compose.activity.getString(R.string.route_stop_move_down)).assertCountEquals(1)
        compose.onNodeWithContentDescription(compose.activity.getString(R.string.route_stop_move_up)).performClick()
        assertEquals(listOf(1 to -1), moved)
    }

    @Test fun `loading then failure offers a retry`() {
        show(WeatherState.Loading)
        save("3-cargando")
        state = WeatherState.Failed
        compose.onNodeWithText("Reintentar").performScrollTo().performClick()
        assertEquals(1, retries)
        save("4-sin-conexion")
    }

    @Test fun `picking tomorrow keeps the local day and now clears it`() {
        show(ready(emptyList(), clear = true))
        compose.onNodeWithText("Si sale ahora").performClick()
        compose.onNodeWithText("Mañana").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Aceptar").performClick()
        compose.waitForIdle()
        val picked = java.time.Instant.ofEpochMilli(departure!!).atZone(ZoneId.systemDefault()).toLocalDate()
        assertEquals(LocalDate.now().plusDays(1), picked)

        compose.onNodeWithText("Si sale mañana", substring = true).performClick()
        compose.onNodeWithText("Ahora").performClick()
        compose.waitForIdle()
        assertNull(departure)
    }

    private fun pickTomorrow() {
        show(ready(emptyList(), clear = true))
        compose.onNodeWithText("Si sale ahora").performClick()
        compose.onNodeWithText("Mañana").performClick()
    }

    private fun accept(): java.time.ZonedDateTime {
        compose.onNodeWithText("Aceptar").performClick()
        compose.waitForIdle()
        return java.time.Instant.ofEpochMilli(departure!!).atZone(ZoneId.systemDefault())
    }

    private fun turn(wheel: String, value: Float) =
        compose.onNodeWithContentDescription(wheel).performSemanticsAction(SemanticsActions.SetProgress) { it(value) }

    @Test fun `the wheels turn with a finger`() {
        pickTomorrow()
        turn("Hora", 7f)
        turn("Minutos", 30f)
        compose.waitForIdle()
        save("5-hora-de-salida", ShadowDialog.getLatestDialog().window!!.decorView)
        compose.onNodeWithContentDescription("Hora").performTouchInput { swipeUp(durationMillis = 600) }
        compose.waitForIdle()
        val picked = accept()
        assertEquals(LocalDate.now().plusDays(1), picked.toLocalDate())
        assertEquals(30, picked.minute)
        assertNotEquals("the swipe moved the hour", 7, picked.hour)
    }

    @Test fun `tapping the chosen number types it and goes on to the minutes`() {
        pickTomorrow()
        turn("Hora", 7f)
        turn("Minutos", 30f)
        compose.waitForIdle()
        compose.onNodeWithContentDescription("Hora").performClick()
        compose.waitForIdle()
        compose.onNodeWithContentDescription("Hora").performTextInput("1")
        compose.waitForIdle()
        save("7-escribiendo", ShadowDialog.getLatestDialog().window!!.decorView)
        compose.onNodeWithContentDescription("Hora").performTextInput("5")
        compose.waitForIdle()
        compose.onNodeWithContentDescription("Minutos").performTextInput("4") // one digit, then OK
        compose.waitForIdle()
        val picked = accept()
        assertEquals(15, picked.hour)
        assertEquals(4, picked.minute)
    }

    @Test fun `an impossible number is not taken`() {
        pickTomorrow()
        turn("Hora", 7f)
        turn("Minutos", 30f)
        compose.waitForIdle()
        compose.onNodeWithContentDescription("Minutos").performClick()
        compose.waitForIdle()
        compose.onNodeWithContentDescription("Minutos").performTextInput("75")
        compose.waitForIdle()
        val picked = accept()
        assertEquals(7, picked.hour)
        assertEquals(30, picked.minute)
    }

    @Test fun `typed hour on a 12 h clock keeps the half of the day`() {
        assertEquals(18, typedHour("6", 14, is24hour = false))
        assertEquals(6, typedHour("6", 9, is24hour = false))
        assertEquals(0, typedHour("12", 9, is24hour = false))
        assertEquals(12, typedHour("12", 14, is24hour = false))
        assertEquals(15, typedHour("15", 9, is24hour = false))
        assertNull(typedHour("27", 9, is24hour = true))
    }

    /** Real forecast, only on request: WEATHER_LIVE=1. A made-up straight line, Buenos Aires to Bariloche. */
    @Test fun `live forecast`() {
        assumeTrue(System.getenv("WEATHER_LIVE") == "1")
        val route = Route(
            geometry = listOf(GeoPoint(-34.6, -58.4), GeoPoint(-38.9, -68.0), GeoPoint(-41.1, -71.3)),
            maneuvers = emptyList(), totalMeters = 1_350_000.0, totalSeconds = 16 * 3600.0,
            cumulative = doubleArrayOf(0.0, 980_000.0, 1_350_000.0),
        )
        val points = RouteWeather.sample(route)
        val hourly = runBlocking { OpenMeteo.forecast(points.map { it.location }) }
        assertNotNull(hourly)
        val report = RouteWeather.evaluate(points, hourly!!, System.currentTimeMillis())
        show(WeatherState.Ready(report, RouteWeather.stretches(route, report)))
        save("6-pronostico-real")
    }
}
