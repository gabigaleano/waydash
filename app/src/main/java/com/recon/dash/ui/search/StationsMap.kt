package com.recon.dash.ui.search

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.recon.dash.R
import com.recon.dash.dash.nav.GeoPoint
import com.recon.dash.fuel.NumberedStation
import com.recon.dash.fuel.StationInfo
import com.recon.dash.fuel.StationSearch
import com.recon.dash.search.AreaFormat
import com.recon.dash.search.SearchResult
import com.recon.dash.ui.common.AppButton
import com.recon.dash.ui.common.BottomPanel
import com.recon.dash.ui.common.NumberBadge
import com.recon.dash.ui.map.MapViewComposable
import com.recon.dash.ui.map.NumberedPlace
import com.recon.dash.ui.theme.*

/** The pins, with the numbers of the list. [top] and [bottom] are what the search and the list cover. */
@Composable
internal fun StationsMap(shown: StationsShown, selected: Int?, top: Dp, bottom: Dp, onSelect: (NumberedStation) -> Unit) {
    val statusBar = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    MapViewComposable(
        modifier = Modifier.fillMaxSize(),
        centerLat = shown.here.lat,
        centerLng = shown.here.lng,
        zoom = 13.0,
        riderLocation = shown.here,
        compassTop = (top - statusBar).coerceAtLeast(0.dp) + Space.s,
        places = remember(shown.list) { shown.list.map { NumberedPlace(it.number, it.info.station.location) } },
        selectedPlace = selected,
        onPlaceTap = { number -> shown.list.firstOrNull { it.number == number }?.let(onSelect) },
        fitPoints = remember(shown.list, shown.here) { StationSearch.framed(shown.list, shown.here) },
        fitTop = top,
        fitBottom = bottom,
    )
}

/** "All" and the brands there are around. */
@Composable
internal fun BrandPills(brands: List<String>, selected: String?, onSelect: (String?) -> Unit, modifier: Modifier = Modifier) {
    val pills = rememberLazyListState()
    LaunchedEffect(selected, brands) { pills.showWhole(if (selected == null) 0 else brands.indexOf(selected) + 1) }
    LazyRow(modifier.fillMaxWidth(), state = pills, horizontalArrangement = Arrangement.spacedBy(Space.s)) {
        item(key = "") { Pill(stringResource(R.string.search_all_brands), selected == null) { onSelect(null) } }
        items(brands, key = { it }) { brand -> Pill(brand, brand == selected) { onSelect(brand) } }
    }
}

/** Scrolls to an item only if part of it can't be seen: what the rider is looking at stays put. */
private suspend fun LazyListState.showWhole(index: Int) {
    withFrameNanos { }   // laid out with its new size
    val view = layoutInfo
    val item = view.visibleItemsInfo.firstOrNull { it.index == index }
    val whole = item != null && item.offset >= view.viewportStartOffset && item.offset + item.size <= view.viewportEndOffset
    if (!whole) animateScrollToItem(index)
}

@Composable
private fun Pill(text: String, on: Boolean, onClick: () -> Unit) {
    val shape = RoundedCornerShape(Radius.pill)
    Box(
        Modifier
            .heightIn(min = 48.dp)
            .clip(shape)
            .background(if (on) GoldAccent else DarkSurface)
            .border(1.dp, if (on) GoldAccent else Separator, shape)
            .selectable(selected = on, role = Role.RadioButton, onClick = onClick)
            .padding(horizontal = Space.l),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, color = if (on) DarkBackground else OnSurface, fontSize = TextSize.body, fontWeight = FontWeight.SemiBold, maxLines = 1)
    }
}

/**
 * The list under the map. A tap only marks a station, here and on the map; [action] on the marked one
 * is what takes the rider there.
 */
@Composable
internal fun StationsPanel(
    shown: StationsShown,
    selected: Int?,
    distances: Map<GeoPoint, Double>,
    action: String,
    onSelect: (NumberedStation) -> Unit,
    onAction: (NumberedStation) -> Unit,
    onOtherPlaces: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val rows = rememberLazyListState()
    // Tapped on the map, its row may be out of view; tapped here, its button may be.
    LaunchedEffect(selected, shown.list) {
        val index = shown.list.indexOfFirst { it.number == selected }
        if (index >= 0) rows.showWhole(index)
    }
    BottomPanel(modifier) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                stringResource(R.string.search_stations_nearest), color = OnSurface,
                fontSize = TextSize.title, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f),
            )
            TextButton(onClick = onOtherPlaces, modifier = Modifier.heightIn(min = 48.dp)) {
                Text(stringResource(R.string.search_other_places), color = GoldAccent, fontSize = TextSize.body, fontWeight = FontWeight.SemiBold)
            }
        }
        if (shown.loading) {
            Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) { CircularProgressIndicator(color = GoldAccent) }
        } else {
            LazyColumn(Modifier.fillMaxWidth().weight(1f), state = rows, verticalArrangement = Arrangement.spacedBy(Space.xxs)) {
                items(shown.list, key = { it.number }) { station ->
                    StationRow(
                        station = station,
                        on = station.number == selected,
                        distance = distances[station.info.station.location]?.let(::formatDistance),
                        action = action,
                        onSelect = { onSelect(station) },
                        onAction = { onAction(station) },
                    )
                }
            }
        }
    }
}

@Composable
private fun StationRow(
    station: NumberedStation,
    on: Boolean,
    distance: String?,
    action: String,
    onSelect: () -> Unit,
    onAction: () -> Unit,
) {
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(Radius.l))
            .background(if (on) DarkSurfaceElevated else Color.Transparent)
            .selectable(selected = on, onClick = onSelect)
            .padding(Space.s),
        verticalArrangement = Arrangement.spacedBy(Space.s),
    ) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 48.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Space.m),
        ) {
            NumberBadge(station.number, selected = on)
            Column(Modifier.weight(1f)) {
                Text(station.info.station.name, color = OnSurface, fontSize = TextSize.button, fontWeight = FontWeight.SemiBold,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                val detail = stationDetail(station.info)
                if (detail.isNotEmpty()) {
                    Text(detail, color = if (on) OnSurface.copy(alpha = 0.75f) else OnSurfaceDim, fontSize = TextSize.small,
                        maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
            // By road, or nothing: a straight line would promise less than there is to ride.
            if (distance != null) Text(distance, color = OnSurface, fontSize = TextSize.button, fontWeight = FontWeight.Bold, maxLines = 1)
        }
        if (on) AppButton(action, onAction, Modifier.fillMaxWidth())
    }
}

/** "YPF · Av. Hipólito Yrigoyen 4901": the brand if the name doesn't say it, and the area when the street isn't known. */
internal fun stationDetail(info: StationInfo): String {
    val brand = info.brand?.takeUnless { info.station.name.contains(it, ignoreCase = true) }
    val where = info.shortStreet ?: AreaFormat.forList(info.address).ifBlank { null }
    return listOfNotNull(brand, where).joinToString(" · ")
}

/** The station as any other result, for the route, the saved places and the recent searches. */
internal fun NumberedStation.asResult() =
    SearchResult(info.station.name, info.address, info.station.location, type = "fuel", street = info.street)
