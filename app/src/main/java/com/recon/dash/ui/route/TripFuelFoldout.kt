package com.recon.dash.ui.route

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.LocalGasStation
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.collapse
import androidx.compose.ui.semantics.expand
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.recon.dash.R
import com.recon.dash.fuel.TripFuel
import com.recon.dash.ui.theme.DarkSurface
import com.recon.dash.ui.theme.DarkSurfaceElevated
import com.recon.dash.ui.theme.GoldAccent
import com.recon.dash.ui.theme.OnSurface
import com.recon.dash.ui.theme.OnSurfaceDim
import com.recon.dash.ui.theme.Radius
import com.recon.dash.ui.theme.Space
import com.recon.dash.ui.theme.TextSize

/** The closed look of a [Foldout], for something that opens on another screen. */
@Composable
internal fun LinkRow(
    title: String,
    action: String,
    /** What a tap does, for screen readers. */
    description: String,
    icon: @Composable (Modifier) -> Unit,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(Radius.m))
            .background(DarkSurface)
            .clickable(onClickLabel = description, onClick = onClick)
            .heightIn(min = 44.dp)
            .padding(start = Space.l, end = Space.m),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Space.sm),
    ) {
        icon(Modifier.size(20.dp))
        Text(title, color = OnSurface, fontSize = TextSize.body, fontWeight = FontWeight.SemiBold, maxLines = 1)
        Text(
            text = action,
            color = GoldAccent,
            fontSize = TextSize.small,
            textAlign = TextAlign.End,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, contentDescription = null, tint = OnSurfaceDim, modifier = Modifier.size(18.dp))
    }
}

/** One line that says the essential, and opens to the rest. */
@Composable
internal fun Foldout(
    title: String,
    summary: String,
    icon: @Composable (Modifier) -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    var open by rememberSaveable { mutableStateOf(false) }
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(Radius.m))
            .background(DarkSurface)
            .animateContentSize(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable { open = !open }
                .semantics { if (open) collapse { open = false; true } else expand { open = true; true } }
                .heightIn(min = 44.dp)
                .padding(start = Space.l, end = Space.m),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Space.sm),
        ) {
            icon(Modifier.size(20.dp))
            Text(title, color = OnSurface, fontSize = TextSize.body, fontWeight = FontWeight.SemiBold, maxLines = 1)
            Text(
                text = summary,
                color = OnSurfaceDim,
                fontSize = TextSize.small,
                textAlign = TextAlign.End,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Icon(
                if (open) Icons.Rounded.KeyboardArrowUp else Icons.Rounded.KeyboardArrowDown,
                contentDescription = null, tint = OnSurfaceDim, modifier = Modifier.size(18.dp),
            )
        }
        if (open) Column(Modifier.padding(start = Space.l, end = Space.l, top = Space.xxs, bottom = Space.m), content = content)
    }
}

/** Where to refuel, going by the range of the bike. */
@Composable
internal fun FuelFoldout(
    state: RoutePreviewState.Ready,
    onToggleStops: () -> Unit,
    onRetry: () -> Unit,
    onChooseBike: () -> Unit,
) {
    val fuel = state.fuel
    val status = fuel?.status
    val stops = fuel?.stops.orEmpty()
    // What the offline stations already solve needs no answer from the internet.
    val solved = status == TripFuel.Status.ENOUGH || status == TripFuel.Status.RANGE_UNKNOWN
    val planned = status == TripFuel.Status.REFUEL && fuel.reachesDestination
    val searching = fuel == null || (state.fuelSearch == FuelSearch.SEARCHING && !solved && !planned)
    val failed = state.fuelSearch == FuelSearch.FAILED && !solved && !planned
    // On a full tank there is nothing to fill up before leaving: the stations are too far apart.
    val tooFar = status == TripFuel.Status.OUT_OF_REACH && state.fuelEstimated

    Foldout(
        title = stringResource(R.string.route_fuel_title),
        summary = when {
            searching -> stringResource(R.string.route_fuel_searching_short)
            failed -> stringResource(R.string.route_fuel_failed_short)
            planned -> pluralStringResource(
                if (state.fuelStopAdded) R.plurals.route_fuel_added else R.plurals.route_fuel_suggested, stops.size, stops.size,
            )
            status == TripFuel.Status.ENOUGH -> stringResource(R.string.route_fuel_enough_short)
            status == TripFuel.Status.RANGE_UNKNOWN -> stringResource(R.string.route_fuel_choose_bike)
            status == TripFuel.Status.OUT_OF_REACH && !tooFar -> stringResource(R.string.route_fuel_before_leaving_short)
            status == TripFuel.Status.NO_STATIONS -> stringResource(R.string.route_fuel_no_stations_short)
            else -> stringResource(R.string.route_fuel_not_enough_short)
        },
        icon = { Icon(Icons.Rounded.LocalGasStation, contentDescription = null, tint = GoldAccent, modifier = it) },
    ) {
        val range = fuel?.rangeKm
        if (range != null) {
            Note(
                if (state.fuelEstimated) stringResource(R.string.route_fuel_estimated, range)
                else stringResource(R.string.route_fuel_range, range, fuel.fullTankKm ?: range),
            )
        }
        if (!searching && !failed) fuel?.gap?.let { Note(stringResource(R.string.route_fuel_gap, it.lengthKm, it.fromKm)) }
        when {
            searching -> Note(stringResource(R.string.route_fuel_searching))
            failed -> {
                Note(stringResource(R.string.route_fuel_failed))
                Action(stringResource(R.string.common_retry), onRetry)
            }
            status == TripFuel.Status.RANGE_UNKNOWN -> {
                Note(stringResource(R.string.route_fuel_unknown))
                Action(stringResource(R.string.route_fuel_choose_bike), onChooseBike)
            }
            status == TripFuel.Status.ENOUGH -> Note(stringResource(R.string.route_fuel_arrive_with, fuel.spareKm ?: 0))
            status == TripFuel.Status.OUT_OF_REACH && !tooFar -> Note(stringResource(R.string.route_fuel_before_leaving))
            status == TripFuel.Status.NO_STATIONS -> Note(stringResource(R.string.route_fuel_no_stations))
            !planned -> Note(stringResource(R.string.route_fuel_not_enough_stations))
        }
        if (!searching && !failed && status == TripFuel.Status.REFUEL) {
            stops.zip(fuel.rangeAtStops) { stop, left ->
                Row(Modifier.fillMaxWidth().padding(bottom = Space.s), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            stop.station.name.ifBlank { stringResource(R.string.route_fuel_station) },
                            color = OnSurface, fontSize = TextSize.body, fontWeight = FontWeight.SemiBold,
                            maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                        Text(stringResource(R.string.route_fuel_arrive_with, left), color = OnSurfaceDim, fontSize = TextSize.caption)
                    }
                    Text(
                        stringResource(R.string.route_fuel_km, (stop.alongMeters / 1000).toInt()),
                        color = OnSurface, fontSize = TextSize.body, modifier = Modifier.padding(start = Space.m),
                    )
                }
            }
            Action(
                if (state.fuelStopAdded) stringResource(R.string.route_fuel_remove)
                else pluralStringResource(R.plurals.route_fuel_add, stops.size, stops.size),
                onToggleStops,
            )
        }
    }
}

@Composable
private fun Note(text: String) =
    Text(text, color = OnSurfaceDim, fontSize = TextSize.small, modifier = Modifier.padding(bottom = Space.sm))

@Composable
private fun Action(label: String, onClick: () -> Unit) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(Radius.sm))
            .background(DarkSurfaceElevated)
            .clickable(onClick = onClick)
            .heightIn(min = 44.dp),
    ) { Text(label, color = GoldAccent, fontSize = TextSize.small, fontWeight = FontWeight.SemiBold) }
}
