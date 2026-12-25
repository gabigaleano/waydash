package com.recon.dash.ui.route

import android.text.format.DateFormat
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.HelpOutline
import androidx.compose.material.icons.rounded.AcUnit
import androidx.compose.material.icons.rounded.Air
import androidx.compose.material.icons.rounded.BlurOn
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material.icons.rounded.SevereCold
import androidx.compose.material.icons.rounded.Thunderstorm
import androidx.compose.material.icons.rounded.WaterDrop
import androidx.compose.material3.*
import androidx.compose.material3.AlertDialog
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink
import androidx.compose.ui.unit.dp
import com.recon.dash.R
import com.recon.dash.ui.theme.DarkSurface
import com.recon.dash.ui.theme.GoldAccent
import com.recon.dash.ui.theme.OnSurface
import com.recon.dash.ui.theme.OnSurfaceDim
import com.recon.dash.ui.theme.RouteBlue
import com.recon.dash.ui.theme.Space
import com.recon.dash.ui.theme.Success
import com.recon.dash.ui.theme.TextSize
import com.recon.dash.ui.theme.color
import com.recon.dash.ui.theme.shade
import com.recon.dash.weather.Hazard
import com.recon.dash.weather.RouteWeather
import com.recon.dash.weather.WeatherReport
import com.recon.dash.weather.WeatherSegment
import java.text.NumberFormat
import java.text.SimpleDateFormat
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

private const val SEGMENTS_SHOWN = 4
private const val CLOCK_TICK_MS = 15_000L
/** Days ahead the departure can be: the forecast reaches seven, and the ride takes its own. */
private const val DEPARTURE_DAYS_AHEAD = 5
private const val OPEN_METEO_URL = "https://open-meteo.com/"

/**
 * The weather of the trip in one line that folds out: the route as a ribbon with the bad stretches
 * where they fall, when the rider leaves, and one line per stretch.
 */
@Composable
internal fun TripWeather(
    weather: WeatherState,
    totalMeters: Double,
    departure: Long?,
    onDeparture: (Long?) -> Unit,
    onRetry: () -> Unit,
) {
    var picking by rememberSaveable { mutableStateOf(false) }
    val now = currentTime()
    val planned = departure?.takeIf { it > now }
    val report = (weather as? WeatherState.Ready)?.report

    // Worst first, as the names in the summary.
    val hazards = report?.segments.orEmpty().sortedWith(RouteWeather.WORST_FIRST).distinctBy { it.hazard }
    Foldout(
        title = stringResource(R.string.weather_title),
        summary = when {
            weather is WeatherState.Loading -> stringResource(R.string.weather_checking)
            weather is WeatherState.Failed -> stringResource(R.string.weather_unavailable)
            report?.allClear == true -> stringResource(R.string.weather_good)
            hazards.isEmpty() -> stringResource(R.string.weather_no_forecast)
            hazards.size == 1 -> stringResource(hazards[0].label)
            hazards.size == 2 -> stringResource(R.string.weather_two, stringResource(hazards[0].label), stringResource(hazards[1].label).lowercase())
            else -> stringResource(R.string.weather_and_more, stringResource(hazards[0].label), hazards.size - 1)
        },
        icon = {
            when {
                weather is WeatherState.Loading -> CircularProgressIndicator(color = OnSurfaceDim, strokeWidth = 2.dp, modifier = it)
                weather is WeatherState.Failed -> Icon(Icons.Rounded.CloudOff, contentDescription = null, tint = OnSurfaceDim, modifier = it)
                report?.allClear == true -> Icon(Icons.Rounded.CheckCircle, contentDescription = null, tint = Success, modifier = it)
                hazards.isEmpty() -> Icon(Icons.AutoMirrored.Rounded.HelpOutline, contentDescription = null, tint = null.color, modifier = it)
                else -> Icon(hazards[0].hazard.icon, contentDescription = null, tint = hazards[0].hazard.shade(hazards[0].likely), modifier = it)
            }
        },
    ) {
        RouteRibbon(report, totalMeters)
        Row(
            modifier = Modifier.fillMaxWidth().clickable { picking = true }.heightIn(min = 44.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = if (planned == null) stringResource(R.string.weather_if_now)
                    else stringResource(R.string.weather_if_at, departureText(planned)),
                color = OnSurface,
                fontSize = TextSize.small,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.weight(1f),
            )
            Text(stringResource(R.string.weather_change_time), color = GoldAccent, fontSize = TextSize.small, fontWeight = FontWeight.Medium)
        }

        when (weather) {
            is WeatherState.Loading -> StatusLine(stringResource(R.string.weather_loading)) {
                CircularProgressIndicator(color = OnSurfaceDim, strokeWidth = 2.dp, modifier = Modifier.size(16.dp))
            }
            is WeatherState.Failed -> StatusLine(
                text = stringResource(R.string.weather_failed),
                action = { TextButton(onClick = onRetry) { Text(stringResource(R.string.common_retry), color = GoldAccent, fontSize = TextSize.small) } },
            ) { Icon(Icons.Rounded.CloudOff, contentDescription = null, tint = OnSurfaceDim, modifier = Modifier.size(20.dp)) }
            is WeatherState.Ready -> Report(weather.report)
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) { WeatherCredit() }
    }

    if (picking) {
        DeparturePicker(
            initial = planned,
            onPick = { picking = false; onDeparture(it) },
            onDismiss = { picking = false },
        )
    }
}

/** The time of day, kept up while on screen: the preview may stay open long before leaving. */
@Composable
private fun currentTime(): Long {
    val now by produceState(System.currentTimeMillis()) {
        while (true) {
            delay(CLOCK_TICK_MS)
            value = System.currentTimeMillis()
        }
    }
    return now
}

/** When the trip ends, and when it starts if that is not now. */
@Composable
internal fun Arrival(totalSeconds: Double, departure: Long?) {
    val now = currentTime()
    val planned = departure?.takeIf { it > now }
    val at = (planned ?: now) + (totalSeconds * 1000).toLong()
    val arrival = dayAndTime(at, withDay = dateOf(at) != LocalDate.now())
    Text(
        text = if (planned == null) stringResource(R.string.route_arrives, arrival)
            else stringResource(R.string.route_leaves_arrives, departureText(planned), arrival),
        color = if (planned == null) OnSurfaceDim else GoldAccent,
        fontSize = TextSize.small,
    )
}

/** The credit Open-Meteo's licence asks for, next to its data. */
@Composable
private fun WeatherCredit() {
    Text(
        text = buildAnnotatedString {
            withLink(
                LinkAnnotation.Url(OPEN_METEO_URL, TextLinkStyles(SpanStyle(textDecoration = TextDecoration.Underline))),
            ) { append("Open-Meteo.com") }
        },
        color = OnSurfaceDim,
        fontSize = TextSize.micro,
    )
}

/** Start to finish, left to right, in the map's colours. The lines below say the same in words. */
@Composable
private fun RouteRibbon(report: WeatherReport?, totalMeters: Double) {
    Canvas(Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(50))) {
        drawRect(RouteBlue)
        if (report == null || totalMeters <= 0) return@Canvas
        fun paint(from: Double, to: Double, color: Color) {
            val x = (from / totalMeters * size.width).toFloat()
            // Never so thin that a short stretch of a long trip disappears.
            val width = ((to - from) / totalMeters * size.width).toFloat().coerceAtLeast(4.dp.toPx())
            drawRect(DarkSurface, Offset(x - 1.dp.toPx(), 0f), Size(width + 2.dp.toPx(), size.height))
            drawRect(color, Offset(x, 0f), Size(width, size.height))
        }
        report.noForecast.forEach { paint(it.fromMeters, it.toMeters, null.color) }
        // Worst last, on top, as on the map.
        report.segments.sortedWith(RouteWeather.WORST_FIRST.reversed()).forEach { paint(it.fromMeters, it.toMeters, it.hazard.shade(it.likely)) }
    }
}

@Composable
private fun StatusLine(text: String, action: @Composable () -> Unit = {}, icon: @Composable () -> Unit) {
    Row(
        modifier = Modifier.padding(bottom = Space.s),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Space.sm),
    ) {
        icon()
        Text(text, color = OnSurface, fontSize = TextSize.body, modifier = Modifier.weight(1f))
        action()
    }
}

@Composable
private fun Report(report: WeatherReport) {
    if (report.allClear) {
        StatusLine(stringResource(R.string.weather_good_title), action = { Temperatures(report) }) {
            Icon(Icons.Rounded.CheckCircle, contentDescription = null, tint = Success, modifier = Modifier.size(20.dp))
        }
        return
    }
    var expanded by rememberSaveable { mutableStateOf(false) }
    val shown = if (expanded) report.segments else report.segments.take(SEGMENTS_SHOWN)
    shown.forEach { segment ->
        WeatherLine(
            icon = segment.hazard.icon,
            tint = segment.hazard.shade(segment.likely),
            title = stringResource(segment.label),
            detail = details(segment),
            time = dayAndTime(segment.fromTime, withDay = dateOf(segment.fromTime) != LocalDate.now()),
            km = stringResource(R.string.weather_km_range, km(segment.fromMeters), km(segment.toMeters)),
        )
    }
    val hidden = report.segments.size - shown.size
    if (hidden > 0) {
        Text(
            text = stringResource(R.string.route_more, hidden),
            color = GoldAccent,
            fontSize = TextSize.small,
            modifier = Modifier.clickable { expanded = true }.padding(vertical = Space.sm),
        )
    }
    report.noForecast.forEach {
        WeatherLine(
            icon = Icons.AutoMirrored.Rounded.HelpOutline,
            tint = null.color,
            title = stringResource(R.string.weather_no_forecast),
            km = stringResource(R.string.weather_km_range, km(it.fromMeters), km(it.toMeters)),
        )
    }
}

@Composable
private fun Temperatures(report: WeatherReport) {
    val min = report.minTemperature?.roundToInt() ?: return
    val max = report.maxTemperature?.roundToInt() ?: return
    Text(
        text = if (min == max) stringResource(R.string.weather_temperature_one, min) else stringResource(R.string.weather_temperature, min, max),
        color = OnSurfaceDim,
        fontSize = TextSize.small,
    )
}

/** What and how strong on the left; when and where on the right. */
@Composable
private fun WeatherLine(icon: ImageVector, tint: Color, title: String, km: String, detail: String = "", time: String? = null) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(bottom = Space.s),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Space.sm),
    ) {
        // The title beside it names what the icon shows.
        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(20.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(title, color = OnSurface, fontSize = TextSize.body, fontWeight = FontWeight.SemiBold)
            if (detail.isNotEmpty()) Text(detail, color = OnSurfaceDim, fontSize = TextSize.caption)
        }
        Column(horizontalAlignment = Alignment.End) {
            if (time != null) Text(time, color = OnSurface, fontSize = TextSize.body)
            Text(km, color = OnSurfaceDim, fontSize = TextSize.caption)
        }
    }
}

private val Hazard.icon: ImageVector
    get() = when (this) {
        Hazard.STORM -> Icons.Rounded.Thunderstorm
        Hazard.FREEZING_RAIN -> Icons.Rounded.SevereCold
        Hazard.SNOW -> Icons.Rounded.AcUnit
        Hazard.RAIN -> Icons.Rounded.WaterDrop
        Hazard.WIND -> Icons.Rounded.Air
        Hazard.FOG -> Icons.Rounded.BlurOn
    }

private fun km(meters: Double): Int = (meters / 1000).roundToInt()

/** "70 %, up to 3 mm/h". */
@Composable
private fun details(segment: WeatherSegment): String {
    if (segment.hazard == Hazard.WIND) {
        return stringResource(R.string.weather_gusts, (segment.maxGust ?: 0.0).roundToInt())
    }
    if (segment.hazard == Hazard.FOG) return ""

    val parts = mutableListOf<String>()
    segment.maxProbability?.takeIf { it > 0 }?.let { parts += stringResource(R.string.weather_probability, it) }
    // Snow is not measured in millimetres of anything the rider knows.
    segment.maxPrecipitation?.takeIf { it >= 0.1 && segment.hazard != Hazard.SNOW }?.let {
        val amount = NumberFormat.getNumberInstance().apply { maximumFractionDigits = 1 }.format(it)
        parts += stringResource(R.string.weather_up_to_mm, amount)
    }
    if (segment.possibleHail) parts += stringResource(R.string.weather_possible_hail)
    return parts.joinToString(", ")
}

private val WeatherSegment.label: Int
    get() = when {
        likely -> hazard.label
        hazard == Hazard.STORM -> R.string.weather_possible_storm
        else -> R.string.weather_possible_rain
    }

internal val Hazard.label: Int
    get() = when (this) {
        Hazard.STORM -> R.string.weather_storm
        Hazard.FREEZING_RAIN -> R.string.weather_freezing_rain
        Hazard.SNOW -> R.string.weather_snow
        Hazard.RAIN -> R.string.weather_rain
        Hazard.WIND -> R.string.weather_wind
        Hazard.FOG -> R.string.weather_fog
    }

private fun dateOf(epochMs: Long): LocalDate = Instant.ofEpochMilli(epochMs).atZone(ZoneId.systemDefault()).toLocalDate()

/** Phone's zone and 12/24 h setting, after the weekday when [withDay]. */
@Composable
private fun dayAndTime(epochMs: Long, withDay: Boolean = true): String {
    val time = DateFormat.getTimeFormat(LocalContext.current).format(Date(epochMs))
    if (!withDay) return time
    return SimpleDateFormat("EEE", Locale.getDefault()).format(Date(epochMs)) + " " + time
}

/** "today 06:00", "tomorrow 06:00", then the weekday. */
@Composable
private fun departureText(epochMs: Long): String {
    val day = when (dateOf(epochMs)) {
        LocalDate.now() -> R.string.weather_today
        LocalDate.now().plusDays(1) -> R.string.weather_tomorrow
        else -> return dayAndTime(epochMs)
    }
    return stringResource(day).lowercase() + " " + dayAndTime(epochMs, withDay = false)
}

/** Day and time of departure. Not the Material date picker: its UTC days fall a day short here. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DeparturePicker(initial: Long?, onPick: (Long?) -> Unit, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val zone = ZoneId.systemDefault()
    val start = remember {
        initial?.let { Instant.ofEpochMilli(it).atZone(zone).toLocalDateTime() } ?: LocalDateTime.now()
    }
    val today = remember { LocalDate.now() }
    var dayOffset by rememberSaveable {
        mutableStateOf((start.toLocalDate().toEpochDay() - today.toEpochDay()).toInt().coerceIn(0, DEPARTURE_DAYS_AHEAD))
    }
    val time = rememberTimePickerState(start.hour, start.minute, DateFormat.is24HourFormat(context))

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = DarkSurface,
        title = { Text(stringResource(R.string.weather_picker_title), color = OnSurface) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(Space.l),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(Space.s),
                ) {
                    for (offset in 0..DEPARTURE_DAYS_AHEAD) {
                        val day = today.plusDays(offset.toLong())
                        ToggleChip(
                            label = when (offset) {
                                0 -> stringResource(R.string.weather_today)
                                1 -> stringResource(R.string.weather_tomorrow)
                                else -> day.format(java.time.format.DateTimeFormatter.ofPattern("EEE d", Locale.getDefault()))
                            },
                            selected = offset == dayOffset,
                            onClick = { dayOffset = offset },
                        )
                    }
                }
                TimeWheels(time)
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val at = LocalDateTime.of(today.plusDays(dayOffset.toLong()), LocalTime.of(time.hour, time.minute))
                val ms = at.atZone(zone).toInstant().toEpochMilli()
                // A time already gone is leaving now.
                onPick(ms.takeIf { it > System.currentTimeMillis() })
            }) { Text(stringResource(R.string.weather_ok), color = GoldAccent) }
        },
        dismissButton = {
            Row {
                TextButton(onClick = { onPick(null) }) { Text(stringResource(R.string.weather_now), color = GoldAccent) }
                TextButton(onClick = onDismiss) { Text(stringResource(R.string.weather_cancel), color = OnSurfaceDim) }
            }
        },
    )
}
