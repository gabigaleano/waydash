package com.recon.dash.ui.search

import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Map
import androidx.compose.material.icons.rounded.Place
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
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.recon.dash.R
import com.recon.dash.ui.places.displayName
import com.recon.dash.dash.nav.GeoPoint
import com.recon.dash.util.LocationHelper
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.recon.dash.data.FavoriteSlot
import com.recon.dash.search.SearchResult
import com.recon.dash.ui.theme.*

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
    val context = LocalContext.current
    val here = remember { LocationHelper.getLastKnown(context)?.let { GeoPoint(it.lat, it.lng) } }

    LaunchedEffect(Unit) { focusRequester.requestFocus() }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(DarkBackground)
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(horizontal = Space.xl),
    ) {
        Spacer(Modifier.height(Space.l))

        if (saveSlot != null) {
            Text(
                text = stringResource(if (viewModel.relocate) R.string.search_new_location_for else R.string.search_saving_as, saveSlot.displayName()),
                color = GoldAccent,
                fontSize = TextSize.small,
                fontWeight = FontWeight.Medium,
            )
            Spacer(Modifier.height(Space.m))
        }
        if (viewModel.stopIndex != null) {
            Text(
                text = stringResource(if (viewModel.stopIndex >= 0) R.string.search_change_stop else R.string.search_add_stop),
                color = GoldAccent,
                fontSize = TextSize.small,
                fontWeight = FontWeight.Medium,
            )
            Spacer(Modifier.height(Space.m))
        }

        // Search field with close button
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Space.s),
        ) {
            SearchField(
                value = query,
                onValueChange = { viewModel.updateQuery(it) },
                modifier = Modifier
                    .weight(1f)
                    .focusRequester(focusRequester),
            )
            IconButton(
                onClick = onBack,
                modifier = Modifier.size(40.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Close,
                    contentDescription = stringResource(R.string.common_close),
                    tint = OnSurfaceDim,
                    modifier = Modifier.size(22.dp),
                )
            }
        }

        Spacer(Modifier.height(Space.l))

        if (error != null) {
            Text(
                text = error ?: "",
                color = OnSurfaceDim,
                fontSize = TextSize.small,
            )
            Spacer(Modifier.height(Space.s))
        }

        // Empty query → show recent searches. Otherwise show live results.
        val showRecents = query.isBlank() && recents.isNotEmpty()

        if (results.isEmpty() && query.trim().length >= 2 && !isLoading) {
            Box(
                modifier = Modifier.fillMaxWidth().padding(top = 40.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(text = stringResource(R.string.search_no_results), color = OnSurfaceDim, fontSize = TextSize.body)
            }
        }

        if (showRecents) {
            Text(
                text = stringResource(R.string.search_recent),
                color = OnSurfaceDim,
                fontSize = TextSize.caption,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.padding(bottom = Space.xxs),
            )
        }

        val displayList = if (showRecents) recents else results

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.spacedBy(0.dp),
        ) {
            // Always available: for when the address isn't known, pick the spot on the map.
            item(key = "pick-on-map") {
                PickOnMapRow(onClick = { onPickOnMap(saveSlot, viewModel.relocate) })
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
                        distance = here?.let { formatDistance(GeoPoint.distMeters(it, result.location)) },
                        onClick = {
                            if (saveSlot != null) {
                                viewModel.saveAsFavorite(result, saveSlot)
                                onBack()
                            } else {
                                viewModel.recordSelection(result)
                                onResultTap(result)
                            }
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun SearchField(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .height(48.dp)
            .clip(RoundedCornerShape(Radius.l))
            .background(DarkSurface)
            .padding(horizontal = Space.ml),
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
            BasicTextField(
                value = value,
                onValueChange = onValueChange,
                singleLine = true,
                textStyle = TextStyle(
                    color = OnSurface,
                    fontSize = TextSize.bodyLarge,
                ),
                cursorBrush = SolidColor(GoldAccent),
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@Composable
private fun PickOnMapRow(onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(Radius.sm))
            .clickable(onClick = onClick)
            .padding(vertical = Space.ml, horizontal = Space.xxs),
        horizontalArrangement = Arrangement.spacedBy(Space.m),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Rounded.Map, contentDescription = null, tint = GoldAccent, modifier = Modifier.size(20.dp))
        Column(Modifier.weight(1f)) {
            Text(stringResource(R.string.search_choose_on_map), color = OnSurface, fontSize = TextSize.bodyLarge, fontWeight = FontWeight.Medium)
            Text(stringResource(R.string.search_move_map_hint), color = OnSurfaceDim, fontSize = TextSize.small, maxLines = 1)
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
            // First, so that a long address never cuts it off.
            val unverified = if (result.unverified) stringResource(R.string.search_unverified) else null
            val sub = listOfNotNull(unverified, distance, com.recon.dash.search.AreaFormat.forList(result.address).ifBlank { null }).joinToString(" · ")
            if (sub.isNotBlank()) {
                Text(
                    text = sub,
                    color = OnSurfaceDim,
                    fontSize = TextSize.small,
                    maxLines = 1,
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

/** "350 m", "1.3 km", "24 km" — straight-line distance from the rider. */
private fun formatDistance(m: Double): String = when {
    m < 1000 -> "${(Math.round(m / 10) * 10)} m"
    m < 10_000 -> String.format(java.util.Locale.US, "%.1f km", m / 1000)
    else -> "${Math.round(m / 1000)} km"
}
