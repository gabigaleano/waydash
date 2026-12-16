package com.recon.dash.ui.places

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.recon.dash.R
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.recon.dash.data.CUSTOM_SLOTS
import com.recon.dash.data.FavoritePlace
import com.recon.dash.data.FavoriteSlot
import com.recon.dash.data.isOther
import com.recon.dash.data.PlaceIcons
import com.recon.dash.data.defaultIconKey
import com.recon.dash.data.presetName
import com.recon.dash.ui.theme.*

@Composable
fun ManagePlacesScreen(
    onBack: () -> Unit,
    onSetPlace: (FavoriteSlot, relocate: Boolean) -> Unit,
    viewModel: SavedPlacesViewModel = hiltViewModel(),
) {
    val places by viewModel.allPlaces.collectAsStateWithLifecycle()
    var editing by remember { mutableStateOf<FavoriteSlot?>(null) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(DarkBackground)
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(horizontal = Space.xl)
            .verticalScroll(rememberScrollState()),
    ) {
        Spacer(Modifier.height(Space.l))

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(stringResource(R.string.places_saved_places), color = OnSurface, fontSize = TextSize.headline, fontWeight = FontWeight.Bold)
            IconButton(onClick = onBack, modifier = Modifier.size(40.dp)) {
                Icon(Icons.Rounded.Close, stringResource(R.string.common_close), tint = OnSurfaceDim, modifier = Modifier.size(22.dp))
            }
        }

        Spacer(Modifier.height(Space.xxl))

        Text(stringResource(R.string.places_pinned), color = OnSurface.copy(alpha = 0.5f), fontSize = TextSize.small, fontWeight = FontWeight.Medium)
        Spacer(Modifier.height(Space.s))
        Column(
            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(Radius.m)).background(DarkSurface).padding(vertical = Space.xxs),
        ) {
            PlaceRow(FavoriteSlot.HOME, places, { onSetPlace(it, false) }, viewModel::clear) { editing = it }
            PlaceRow(FavoriteSlot.OFFICE, places, { onSetPlace(it, false) }, viewModel::clear) { editing = it }
        }

        Spacer(Modifier.height(Space.xl))

        Text(stringResource(R.string.places_custom), color = OnSurface.copy(alpha = 0.5f), fontSize = TextSize.small, fontWeight = FontWeight.Medium)
        Spacer(Modifier.height(Space.s))
        Column(
            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(Radius.m)).background(DarkSurface).padding(vertical = Space.xxs),
        ) {
            val firstFreeOther = com.recon.dash.data.OTHER_SLOTS.firstOrNull { it !in places }
            for (slot in CUSTOM_SLOTS.filter { !it.isOther || it in places || it == firstFreeOther }) {
                PlaceRow(slot, places, { onSetPlace(it, false) }, viewModel::clear) { editing = it }
            }
        }

        Spacer(Modifier.height(Space.xxxl))
    }

    editing?.let { slot ->
        val place = places[slot]
        if (place != null) {
            EditPlaceDialog(
                place = place,
                places = places,
                onDismiss = { editing = null },
                onSave = { edit ->
                    viewModel.update(slot, edit)
                    editing = null
                },
                onChangeLocation = { editing = null; onSetPlace(slot, true) },
                onDelete = { viewModel.clear(slot); editing = null },
            )
        } else {
            editing = null // nothing to edit until a location is set
        }
    }
}

@Composable
private fun PlaceRow(
    slot: FavoriteSlot,
    places: Map<FavoriteSlot, FavoritePlace>,
    onSetPlace: (FavoriteSlot) -> Unit,
    onClear: (FavoriteSlot) -> Unit,
    onEdit: (FavoriteSlot) -> Unit,
) {
    val place = places[slot]
    val icon = place?.let { PlaceIcons.forPlace(it) } ?: PlaceIcons.forSlot(slot)
    val tapToSet = stringResource(R.string.places_tap_to_set)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { if (place != null) onEdit(slot) else onSetPlace(slot) }
            .padding(horizontal = Space.l, vertical = Space.ml),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier.size(36.dp).clip(CircleShape).background(DarkBackground),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, contentDescription = null, tint = GoldAccent, modifier = Modifier.size(20.dp))
        }
        Spacer(Modifier.width(Space.m))
        Column(modifier = Modifier.weight(1f)) {
            Text(text = place?.let { slot.displayLabel(it.name) } ?: slot.displayName(), color = OnSurface, fontSize = TextSize.bodyLarge)
            if (place != null) Text(place.displayTypeName(), color = GoldAccent.copy(alpha = 0.7f), fontSize = TextSize.caption)
            Text(
                text = place?.address?.let { com.recon.dash.search.AreaFormat.forList(it) }?.ifBlank { tapToSet } ?: tapToSet,
                color = OnSurface.copy(alpha = 0.45f),
                fontSize = TextSize.small,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (place != null) {
            IconButton(onClick = { onEdit(slot) }, modifier = Modifier.size(36.dp)) {
                Icon(Icons.Rounded.Edit, stringResource(R.string.common_edit), tint = OnSurface.copy(alpha = 0.6f), modifier = Modifier.size(18.dp))
            }
            Text(
                text = stringResource(R.string.places_clear),
                color = Error.copy(alpha = 0.8f),
                fontSize = TextSize.small,
                modifier = Modifier.clickable { onClear(slot) }.padding(Space.s),
            )
        }
    }
}
