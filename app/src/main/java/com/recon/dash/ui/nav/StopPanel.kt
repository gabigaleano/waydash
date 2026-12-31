package com.recon.dash.ui.nav

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Flag
import androidx.compose.material.icons.rounded.Map
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.StarBorder
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.recon.dash.R
import com.recon.dash.dash.nav.GeoPoint
import com.recon.dash.data.FavoritePlace
import com.recon.dash.data.PlaceIcons
import com.recon.dash.fuel.FuelStation
import com.recon.dash.trip.StopCost
import com.recon.dash.trip.TripStop
import com.recon.dash.ui.common.AppButton
import com.recon.dash.ui.common.BottomPanel
import com.recon.dash.ui.common.ButtonKind
import com.recon.dash.ui.common.NumberBadge
import com.recon.dash.ui.places.displayLabel
import com.recon.dash.ui.theme.DarkSurfaceElevated
import com.recon.dash.ui.theme.Error
import com.recon.dash.ui.theme.GoldAccent
import com.recon.dash.ui.theme.OnSurface
import com.recon.dash.ui.theme.OnSurfaceDim
import com.recon.dash.ui.theme.Radius
import com.recon.dash.ui.theme.Separator
import com.recon.dash.ui.theme.Space
import com.recon.dash.ui.theme.TextSize
import com.recon.dash.ui.theme.TileBlue
import com.recon.dash.ui.theme.Warning

/** What the panel over the map is about, in place of the trip bar. */
sealed class StopPanel {
    /** Where to stop: the fuel ahead first, then the ways to look for a place. */
    data object Pick : StopPanel()
    /** The rider's saved places. */
    data object Saved : StopPanel()
    /** The stops still ahead, to take one out. */
    data object Trip : StopPanel()
    /** One place and what it costs, before saying yes. [number] is the one on its pin. */
    data class Confirm(
        val stop: TripStop, val name: String, val number: Int,
        val check: StopCheck = StopCheck.Working, val adding: Boolean = false,
    ) : StopPanel()
}

sealed class StopCheck {
    data object Working : StopCheck()
    data object NoWay : StopCheck()
    /** [extra]: the time it adds, in words; null when it adds none, or there is no route to compare with. */
    data class Known(
        val cost: StopCost, val extra: String?, val arrival: String, val distance: String, val mayHaveToll: Boolean,
    ) : StopCheck()
}

/** A station ahead on the route. */
data class FuelAhead(val station: FuelStation, val name: String, val distance: String, val street: String = "")

/** A stop of the trip; [detail] is how far it is and when. */
data class StopAhead(val stop: TripStop, val name: String, val detail: String)

/** What the panel can ask for. */
internal class StopPanelActions(
    val onClose: () -> Unit = {},
    val onBack: () -> Unit = {},
    val onOpen: (StopPanel) -> Unit = {},
    val onFuel: (number: Int) -> Unit = {},
    val onSearch: () -> Unit = {},
    val onMap: () -> Unit = {},
    val onPlace: (TripStop) -> Unit = {},
    val onAccept: () -> Unit = {},
    val onRemove: (TripStop) -> Unit = {},
)

@Composable
internal fun StopPanelView(
    panel: StopPanel,
    /** Null while they are being looked for. */
    fuel: List<FuelAhead>?,
    stops: List<StopAhead>,
    places: List<FavoritePlace>,
    destinationName: String,
    arrivalText: String,
    /** A change is being worked out: no other one meanwhile. */
    busy: Boolean,
    actions: StopPanelActions,
) = BottomPanel {
    when (panel) {
        StopPanel.Pick -> {
            Header(stringResource(R.string.nav_stop_add_title), actions.onClose)
            FuelList(fuel, actions.onFuel)
            Row(horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
                WayTo(Icons.Rounded.Search, stringResource(R.string.nav_stop_search), Modifier.weight(1f), actions.onSearch)
                WayTo(Icons.Rounded.Map, stringResource(R.string.nav_stop_on_map), Modifier.weight(1f), actions.onMap)
                WayTo(Icons.Rounded.StarBorder, stringResource(R.string.nav_stop_saved), Modifier.weight(1f)) { actions.onOpen(StopPanel.Saved) }
            }
        }
        StopPanel.Saved -> {
            Header(stringResource(R.string.nav_stop_saved), actions.onClose)
            SavedList(places, actions.onPlace)
            AppButton(stringResource(R.string.nav_stop_back), actions.onBack, Modifier.fillMaxWidth(), ButtonKind.SOFT)
        }
        StopPanel.Trip -> {
            Header(stringResource(R.string.nav_trip_title), actions.onClose)
            TripList(stops, destinationName, arrivalText, busy, actions.onRemove)
            AppButton(stringResource(R.string.nav_stop_add_another), { actions.onOpen(StopPanel.Pick) }, Modifier.fillMaxWidth(), ButtonKind.SOFT)
        }
        is StopPanel.Confirm -> Confirm(panel, actions)
    }
}

@Composable
private fun Header(title: String, onClose: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(title, color = OnSurface, fontSize = TextSize.headline, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
        IconButton(onClick = onClose, modifier = Modifier.size(48.dp)) {
            Icon(Icons.Rounded.Close, contentDescription = stringResource(R.string.common_close), tint = OnSurface)
        }
    }
}

@Composable
private fun FuelList(fuel: List<FuelAhead>?, onFuel: (Int) -> Unit) {
    if (fuel.isNullOrEmpty()) {
        Text(
            stringResource(if (fuel == null) R.string.nav_stop_fuel_looking else R.string.nav_stop_fuel_none),
            color = OnSurfaceDim, fontSize = TextSize.body,
        )
        return
    }
    Column {
        Text(stringResource(R.string.nav_stop_fuel_ahead), color = OnSurfaceDim, fontSize = TextSize.small, fontWeight = FontWeight.Medium)
        fuel.forEachIndexed { i, row ->
            if (i > 0) HorizontalDivider(thickness = 1.dp, color = Separator)
            PanelRow(onClick = { onFuel(i + 1) }) {
                NumberBadge(i + 1)
                NameAndDetail(row.name, row.street, Modifier.weight(1f))
                Text(row.distance, color = OnSurface, fontSize = TextSize.button, fontWeight = FontWeight.Bold)
            }
        }
    }
}

@Composable
private fun PanelRow(onClick: (() -> Unit)? = null, content: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit) {
    Row(
        Modifier.fillMaxWidth().then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier).heightIn(min = 60.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Space.m),
        content = content,
    )
}

/** One of the ways to look for a place: a square easy to hit with gloves on. */
@Composable
private fun WayTo(icon: ImageVector, label: String, modifier: Modifier, onClick: () -> Unit) {
    Column(
        modifier.clip(RoundedCornerShape(Radius.l)).background(DarkSurfaceElevated).clickable(onClick = onClick)
            .heightIn(min = 84.dp).padding(Space.s),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(Space.s, Alignment.CenterVertically),
    ) {
        Icon(icon, contentDescription = null, tint = GoldAccent, modifier = Modifier.size(26.dp))
        Text(label, color = OnSurface, fontSize = TextSize.body, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
    }
}

@Composable
private fun SavedList(places: List<FavoritePlace>, onPlace: (TripStop) -> Unit) {
    if (places.isEmpty()) {
        Text(stringResource(R.string.nav_stop_saved_none), color = OnSurfaceDim, fontSize = TextSize.body)
        return
    }
    Column(Modifier.heightIn(max = 300.dp).verticalScroll(rememberScrollState())) {
        places.forEachIndexed { i, place ->
            if (i > 0) HorizontalDivider(thickness = 1.dp, color = Separator)
            val name = place.slot.displayLabel(place.name)
            PanelRow(onClick = { onPlace(TripStop(name, GeoPoint(place.lat, place.lng))) }) {
                Icon(PlaceIcons.forPlace(place), contentDescription = null, tint = GoldAccent, modifier = Modifier.size(26.dp))
                Column(Modifier.weight(1f)) {
                    Text(name, color = OnSurface, fontSize = TextSize.button, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (place.address.isNotBlank()) {
                        Text(place.address, color = OnSurfaceDim, fontSize = TextSize.small, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }
}

@Composable
private fun TripList(stops: List<StopAhead>, destinationName: String, arrivalText: String, busy: Boolean, onRemove: (TripStop) -> Unit) {
    Column(Modifier.heightIn(max = 300.dp).verticalScroll(rememberScrollState())) {
        stops.forEachIndexed { i, row ->
            PanelRow {
                Box(Modifier.size(32.dp).clip(CircleShape).background(TileBlue), contentAlignment = Alignment.Center) {
                    Text("${i + 1}", color = Color.White, fontSize = TextSize.bodyLarge, fontWeight = FontWeight.Bold)
                }
                NameAndDetail(row.name, row.detail, Modifier.weight(1f))
                IconButton(
                    onClick = { onRemove(row.stop) }, enabled = !busy,
                    modifier = Modifier.size(48.dp).clip(RoundedCornerShape(Radius.m)).background(DarkSurfaceElevated),
                ) {
                    Icon(
                        Icons.Rounded.DeleteOutline, contentDescription = stringResource(R.string.nav_stop_remove, row.name),
                        tint = if (busy) OnSurfaceDim else Error,
                    )
                }
            }
            HorizontalDivider(thickness = 1.dp, color = Separator)
        }
        PanelRow {
            Box(Modifier.size(32.dp), contentAlignment = Alignment.Center) {
                Icon(Icons.Rounded.Flag, contentDescription = null, tint = GoldAccent, modifier = Modifier.size(24.dp))
            }
            NameAndDetail(
                destinationName,
                if (arrivalText.isBlank()) stringResource(R.string.nav_trip_destination)
                else stringResource(R.string.nav_trip_destination_at, arrivalText),
                Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun NameAndDetail(name: String, detail: String, modifier: Modifier) {
    Column(modifier) {
        Text(name, color = OnSurface, fontSize = TextSize.button, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (detail.isNotBlank()) Text(detail, color = OnSurfaceDim, fontSize = TextSize.small)
    }
}

@Composable
private fun Confirm(panel: StopPanel.Confirm, actions: StopPanelActions) {
    when (val check = panel.check) {
        StopCheck.NoWay -> {
            Warned(stringResource(R.string.nav_stop_no_way_title), stringResource(R.string.nav_stop_no_way_detail))
            TwoButtons(
                stringResource(R.string.common_close), actions.onClose,
                stringResource(R.string.nav_stop_other), { actions.onOpen(StopPanel.Pick) },
            )
        }
        is StopCheck.Known -> if (check.cost.behind) {
            Warned(
                stringResource(R.string.nav_stop_behind_title, panel.name),
                if (check.extra != null) stringResource(R.string.nav_stop_behind_detail, check.distance, check.extra)
                else stringResource(R.string.nav_stop_behind_detail_short, check.distance),
            )
            if (check.mayHaveToll) TollLine()
            TwoButtons(
                stringResource(R.string.nav_stop_other), { actions.onOpen(StopPanel.Pick) },
                stringResource(if (panel.adding) R.string.nav_stop_adding else R.string.nav_stop_go_anyway), actions.onAccept,
                enabled = !panel.adding,
            )
        } else {
            Row(horizontalArrangement = Arrangement.spacedBy(Space.m)) {
                NameAndPlace(panel.name, stringResource(R.string.nav_stop_at, check.distance), Modifier.weight(1f))
                Column(horizontalAlignment = Alignment.End) {
                    // With nothing to compare with, only the hour.
                    if (check.cost.extraMinutes != null) Text(
                        check.extra?.let { "+$it" } ?: stringResource(R.string.nav_stop_no_delay),
                        color = GoldAccent, fontSize = TextSize.headline, fontWeight = FontWeight.Bold,
                    )
                    Text(stringResource(R.string.nav_stop_arrival, check.arrival), color = OnSurfaceDim, fontSize = TextSize.small)
                }
            }
            if (check.mayHaveToll) TollLine()
            AddButtons(panel, actions, ready = true)
        }
        StopCheck.Working -> {
            Row(horizontalArrangement = Arrangement.spacedBy(Space.m)) {
                NameAndPlace(panel.name, "", Modifier.weight(1f))
                Text(stringResource(R.string.nav_stop_working), color = OnSurfaceDim, fontSize = TextSize.bodyLarge)
            }
            AddButtons(panel, actions, ready = false)
        }
    }
}

@Composable
private fun NameAndPlace(name: String, place: String, modifier: Modifier) {
    Column(modifier) {
        Text(name, color = OnSurface, fontSize = TextSize.headline, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
        // Kept while empty, so the buttons stay where they are once it is known.
        Text(place, color = OnSurfaceDim, fontSize = TextSize.body)
    }
}

@Composable
private fun TollLine() = Text(stringResource(R.string.route_toll_warning), color = Warning, fontSize = TextSize.body)

@Composable
private fun AddButtons(panel: StopPanel.Confirm, actions: StopPanelActions, ready: Boolean) {
    Row(horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
        AppButton(stringResource(R.string.nav_stop_back), actions.onBack, Modifier.weight(1f), ButtonKind.SOFT)
        AppButton(
            stringResource(if (panel.adding) R.string.nav_stop_adding else R.string.nav_stop_add),
            actions.onAccept, Modifier.weight(2f), enabled = ready && !panel.adding,
        )
    }
}

@Composable
private fun Warned(title: String, detail: String) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.ml)) {
        Icon(Icons.Rounded.WarningAmber, contentDescription = null, tint = Warning, modifier = Modifier.size(28.dp))
        NameAndPlace(title, detail, Modifier.weight(1f))
    }
}

@Composable
private fun TwoButtons(soft: String, onSoft: () -> Unit, main: String, onMain: () -> Unit, enabled: Boolean = true) {
    Row(horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
        AppButton(soft, onSoft, Modifier.weight(1f), ButtonKind.SOFT)
        AppButton(main, onMain, Modifier.weight(1f), enabled = enabled)
    }
}
