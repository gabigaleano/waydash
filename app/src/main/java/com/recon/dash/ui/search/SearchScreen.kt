package com.recon.dash.ui.search

import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.LocalGasStation
import androidx.compose.material.icons.rounded.Map
import androidx.compose.material.icons.rounded.Place
import androidx.compose.material.icons.rounded.SearchOff
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.compose.ui.res.stringResource
import com.recon.dash.R
import com.recon.dash.ui.places.displayName
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.recon.dash.data.FavoriteSlot
import com.recon.dash.fuel.NumberedStation
import com.recon.dash.search.SearchResult
import com.recon.dash.ui.common.EmptyState
import com.recon.dash.ui.map.MapCredit
import com.recon.dash.ui.theme.*
import kotlinx.coroutines.delay

/** How much of the screen the list of stations takes; the map has the rest. */
private const val PANEL_SHARE = 0.48f
/** Room for a marked station with its button, also with the phone on its side. */
private val PANEL_MIN = 280.dp
/** Without typing, after which the keyboard makes room for the map; longer when another word seems to be coming. */
private const val TYPED_MS = 1_200L
private const val TYPING_MS = 2_500L

@Composable
fun SearchScreen(
    onResultTap: (SearchResult) -> Unit,
    onBack: () -> Unit,
    onPickOnMap: (saveSlot: FavoriteSlot?, relocate: Boolean) -> Unit = { _, _ -> },
    viewModel: SearchViewModel = hiltViewModel(),
) {
    val query by viewModel.query.collectAsStateWithLifecycle()
    val results by viewModel.results.collectAsStateWithLifecycle()
    val isLoading by viewModel.isLoading.collectAsStateWithLifecycle()
    val error by viewModel.error.collectAsStateWithLifecycle()
    val recents by viewModel.recents.collectAsStateWithLifecycle()
    val saveSlot = viewModel.saveToSlot

    val focusRequester = remember { FocusRequester() }
    val distances by viewModel.distances.collectAsStateWithLifecycle()

    val stations by viewModel.stations.collectAsStateWithLifecycle()
    val chosen by viewModel.chosen.collectAsStateWithLifecycle()
    val asPlaces by viewModel.asPlaces.collectAsStateWithLifecycle()
    val hasStations by viewModel.hasStations.collectAsStateWithLifecycle()
    val shown = stations
    // The nearest one until another is picked, so that there is always something to press.
    val selected = shown?.list?.let { list -> (list.firstOrNull { it.info.station.location == chosen } ?: list.firstOrNull())?.number }

    val keyboard = LocalSoftwareKeyboardController.current
    val focus = LocalFocusManager.current
    // Letters typed since the keyboard was last put away.
    var typed by remember { mutableIntStateOf(0) }
    val closeKeyboard = { typed = 0; keyboard?.hide(); focus.clearFocus() }

    // Not when coming back to something already typed: the keyboard would cover it.
    LaunchedEffect(Unit) { if (query.isBlank()) focusRequester.requestFocus() }
    // Only after typing: opened again on purpose, the keyboard stays until there is more of it.
    LaunchedEffect(typed, shown != null) {
        if (shown == null || typed == 0) return@LaunchedEffect
        delay(if (viewModel.query.value.endsWith(' ')) TYPING_MS else TYPED_MS)
        closeKeyboard()
    }

    val pick: (SearchResult) -> Unit = { result ->
        if (saveSlot != null) {
            viewModel.saveAsFavorite(result, saveSlot)
            onBack()
        } else {
            viewModel.recordSelection(result)
            onResultTap(result)
        }
    }
    val choose: (NumberedStation) -> Unit = { closeKeyboard(); viewModel.choose(it) }

    val density = LocalDensity.current
    var screenHeight by remember { mutableStateOf(0.dp) }
    var headerHeight by remember { mutableStateOf(0.dp) }
    val panelHeight = maxOf(screenHeight * PANEL_SHARE, minOf(PANEL_MIN, screenHeight - headerHeight))
    Box(Modifier.fillMaxSize().background(DarkBackground).onSizeChanged { screenHeight = with(density) { it.height.toDp() } }) {
        if (shown != null) StationsMap(shown, selected, top = headerHeight, bottom = panelHeight, onSelect = choose)

        Column(Modifier.fillMaxSize()) {
            // One header for both looks: with one in each, the field would lose the keyboard halfway through a word.
            Column(
                Modifier
                    .fillMaxWidth()
                    .onSizeChanged { headerHeight = with(density) { it.height.toDp() } }
                    .statusBarsPadding()
                    .padding(horizontal = if (shown != null) Space.l else Space.xl),
            ) {
                Spacer(Modifier.height(Space.l))
                val purpose = when {
                    saveSlot != null -> stringResource(if (viewModel.relocate) R.string.search_new_location_for else R.string.search_saving_as, saveSlot.displayName())
                    viewModel.stopIndex != null -> stringResource(if (viewModel.stopIndex >= 0) R.string.search_change_stop else R.string.search_add_stop)
                    else -> null
                }
                if (purpose != null) {
                    Text(
                        text = purpose,
                        color = GoldAccent,
                        fontSize = TextSize.small,
                        fontWeight = FontWeight.Medium,
                        modifier = if (shown == null) Modifier else {
                            Modifier.clip(RoundedCornerShape(Radius.s)).background(DarkSurface).padding(horizontal = Space.sm, vertical = Space.xxs)
                        },
                    )
                    Spacer(Modifier.height(Space.m))
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(Space.s),
                ) {
                    SearchField(
                        value = query,
                        onValueChange = { typed++; viewModel.updateQuery(it) },
                        onDone = closeKeyboard,
                        overMap = shown != null,
                        modifier = Modifier
                            .weight(1f)
                            .focusRequester(focusRequester),
                    )
                    IconButton(
                        onClick = onBack,
                        modifier = if (shown == null) Modifier.size(48.dp) else {
                            Modifier.size(52.dp).clip(CircleShape).background(DarkSurface).border(1.dp, Separator, CircleShape)
                        },
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = stringResource(R.string.common_close),
                            tint = if (shown != null) OnSurface else OnSurfaceDim,
                            modifier = Modifier.size(22.dp),
                        )
                    }
                }
                if (shown != null) {
                    Spacer(Modifier.height(Space.sm))
                    BrandPills(shown.brands, shown.brand, onSelect = { closeKeyboard(); viewModel.selectBrand(it) })
                }
            }

            if (shown != null) {
                Spacer(Modifier.weight(1f))
                MapCredit(Modifier.padding(start = Space.l, bottom = Space.xs))
                StationsPanel(
                    shown = shown,
                    selected = selected,
                    distances = distances,
                    action = stringResource(when {
                        saveSlot != null -> R.string.common_save
                        viewModel.stopIndex != null -> R.string.map_use_as_stop
                        else -> R.string.map_go
                    }),
                    onSelect = choose,
                    onAction = { pick(it.asResult()) },
                    onOtherPlaces = { viewModel.showAsPlaces(true) },
                    modifier = Modifier.height(panelHeight),
                )
            } else {
                // Empty query → recent searches. Otherwise the live results.
                val showRecents = query.isBlank() && recents.isNotEmpty()
                val displayList = if (showRecents) recents else results
                val nothing = results.isEmpty() && query.trim().length >= 2 && !isLoading
                LazyColumn(
                    modifier = Modifier.fillMaxSize().navigationBarsPadding().padding(horizontal = Space.xl),
                    contentPadding = PaddingValues(top = Space.l),
                ) {
                    if (asPlaces) item(key = "stations-again") {
                        ShortcutRow(
                            Icons.Rounded.LocalGasStation, stringResource(R.string.search_stations_on_map), null,
                            onClick = { closeKeyboard(); viewModel.showAsPlaces(false) },
                        )
                    }
                    if (nothing) {
                        item(key = "nothing") {
                            EmptyState(
                                icon = Icons.Rounded.SearchOff,
                                title = error ?: stringResource(R.string.search_no_results),
                                body = stringResource(if (error != null) R.string.search_error_hint else R.string.search_no_results_hint),
                                action = stringResource(R.string.search_choose_on_map),
                                onAction = { onPickOnMap(saveSlot, viewModel.relocate) },
                            )
                        }
                    } else {
                        // Always available: for when the address isn't known, pick the spot on the map.
                        item(key = "pick-on-map") {
                            ShortcutRow(
                                Icons.Rounded.Map, stringResource(R.string.search_choose_on_map), stringResource(R.string.search_move_map_hint),
                                onClick = { onPickOnMap(saveSlot, viewModel.relocate) },
                            )
                        }
                    }
                    if (query.isBlank() && hasStations) item(key = "stations-near") {
                        ShortcutRow(
                            Icons.Rounded.LocalGasStation, stringResource(R.string.search_stations_near), stringResource(R.string.search_stations_near_hint),
                            onClick = { closeKeyboard(); viewModel.nearbyStations() },
                        )
                    }
                    if (showRecents) item(key = "recent") {
                        Text(
                            text = stringResource(R.string.search_recent),
                            color = OnSurfaceDim,
                            fontSize = TextSize.caption,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier.padding(top = Space.m, bottom = Space.xxs),
                        )
                    }
                    itemsIndexed(displayList, key = { index, it -> "$index-${it.location.lat},${it.location.lng}" }) { index, result ->
                        AnimatedVisibility(
                            visible = true,
                            enter = fadeIn() + slideInVertically(
                                initialOffsetY = { 20 },
                                animationSpec = tween(200, delayMillis = index * 30),
                            ),
                        ) {
                            ResultRow(
                                result = result,
                                saveMode = saveSlot != null,
                                recent = showRecents,
                                distance = distances[result.location]?.let(::formatDistance),
                                onClick = { pick(result) },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SearchField(
    value: String,
    onValueChange: (String) -> Unit,
    onDone: () -> Unit,
    overMap: Boolean,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(if (overMap) Radius.pill else Radius.l)
    BasicTextField(
        value = value,
        onValueChange = onValueChange,
        singleLine = true,
        textStyle = TextStyle(
            color = OnSurface,
            fontSize = TextSize.bodyLarge,
        ),
        cursorBrush = SolidColor(GoldAccent),
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        keyboardActions = KeyboardActions(onSearch = { onDone() }),
        modifier = modifier
            .height(if (overMap) 52.dp else 48.dp)
            .clip(shape)
            .background(DarkSurface)
            .border(1.dp, if (overMap) Separator else DarkSurface, shape),
        // Drawn inside the field, so that all of it takes the tap: around it lies the map.
        decorationBox = { text ->
            Row(
                modifier = Modifier.padding(horizontal = Space.ml),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Space.sm),
            ) {
                Icon(
                    imageVector = Icons.Outlined.Search,
                    contentDescription = null,
                    tint = OnSurfaceDim,
                    modifier = Modifier.size(18.dp),
                )
                Box(modifier = Modifier.weight(1f)) {
                    if (value.isEmpty()) {
                        Text(
                            text = stringResource(R.string.search_placeholder),
                            color = OnSurface.copy(alpha = 0.35f),
                            fontSize = TextSize.bodyLarge,
                        )
                    }
                    text()
                }
            }
        },
    )
}

/** A way to find a place other than typing its name. */
@Composable
private fun ShortcutRow(icon: ImageVector, title: String, hint: String?, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(Radius.sm))
            .clickable(onClick = onClick)
            .padding(vertical = Space.ml, horizontal = Space.xxs),
        horizontalArrangement = Arrangement.spacedBy(Space.m),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = null, tint = GoldAccent, modifier = Modifier.size(20.dp))
        Column(Modifier.weight(1f)) {
            Text(title, color = OnSurface, fontSize = TextSize.bodyLarge, fontWeight = FontWeight.Medium)
            if (hint != null) Text(hint, color = OnSurfaceDim, fontSize = TextSize.small, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun ResultRow(result: SearchResult, saveMode: Boolean, recent: Boolean = false, distance: String? = null, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(Radius.sm))
            .clickable(onClick = onClick)
            .padding(vertical = Space.ml, horizontal = Space.xxs),
        horizontalArrangement = Arrangement.spacedBy(Space.m),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = if (recent) Icons.Rounded.History else Icons.Rounded.Place,
            contentDescription = null,
            tint = if (recent || result.unverified) OnSurfaceDim else GoldAccent,
            modifier = Modifier.size(20.dp),
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = result.name,
                color = OnSurface,
                fontSize = TextSize.bodyLarge,
                fontWeight = FontWeight.Medium,
            )
            // First, so that a long address never cuts them off.
            val unverified = if (result.unverified) stringResource(R.string.search_unverified) else null
            val sub = listOfNotNull(unverified, distance, result.street, com.recon.dash.search.AreaFormat.forList(result.address).ifBlank { null }).joinToString(" · ")
            if (sub.isNotBlank()) {
                Text(
                    text = sub,
                    color = OnSurfaceDim,
                    fontSize = TextSize.small,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (saveMode) {
            Text(
                text = stringResource(R.string.common_save),
                color = GoldAccent,
                fontSize = TextSize.small,
                fontWeight = FontWeight.SemiBold,
            )
        }
    }
}

/** "350 m", "1.3 km", "24 km": by road from the rider. */
internal fun formatDistance(m: Double): String = when {
    m < 1000 -> "${(Math.round(m / 10) * 10)} m"
    m < 10_000 -> String.format(java.util.Locale.US, "%.1f km", m / 1000)
    else -> "${Math.round(m / 1000)} km"
}
