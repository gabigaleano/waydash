package com.recon.dash.ui.places

import androidx.compose.animation.core.*
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.recon.dash.data.presetName
import com.recon.dash.data.FavoritePlace
import com.recon.dash.data.FavoriteSlot
import com.recon.dash.ui.theme.*

@Composable
fun SavedPlacesScreen(
    onBack: () -> Unit,
    onPlaceTap: (FavoritePlace) -> Unit,
    onSetPlace: (FavoriteSlot, relocate: Boolean) -> Unit,
    viewModel: SavedPlacesViewModel = hiltViewModel(),
) {
    val places by viewModel.allPlaces.collectAsStateWithLifecycle()
    var editing by remember { mutableStateOf<FavoriteSlot?>(null) }
    var choosingType by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(DarkBackground)
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(horizontal = 16.dp),
    ) {
        Spacer(Modifier.height(16.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = "Saved Places",
                color = OnSurface,
                fontSize = 20.sp,
                fontWeight = FontWeight.Bold,
            )
            IconButton(onClick = onBack, modifier = Modifier.size(40.dp)) {
                Icon(Icons.Rounded.Close, "Close", tint = OnSurfaceDim, modifier = Modifier.size(22.dp))
            }
        }

        Spacer(Modifier.height(20.dp))

        LazyVerticalGrid(
            columns = GridCells.Fixed(2),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.fillMaxSize(),
        ) {
            val filledSlots = ALL_PLACE_TYPES.filter { places.containsKey(it) }
            items(filledSlots, key = { it.name }) { slot ->
                val place = places[slot]!!
                PlaceTile(
                    label = place.name,
                    subtitle = slot.presetName(),
                    icon = com.recon.dash.data.PlaceIcons.forPlace(place),
                    color = slotColor(slot),
                    onClick = { onPlaceTap(place) },
                    onEdit = { editing = slot },
                )
            }
            item {
                AddPlaceTile(onClick = { choosingType = true })
            }
        }
    }

    editing?.let { slot ->
        val place = places[slot]
        if (place == null) {
            editing = null
        } else {
            EditPlaceDialog(
                place = place,
                places = places,
                onDismiss = { editing = null },
                onSave = { name, icon, type ->
                    viewModel.update(slot, name, icon, type)
                    editing = null
                },
                onChangeLocation = { editing = null; onSetPlace(slot, true) },
                onDelete = { viewModel.clear(slot); editing = null },
            )
        }
    }
    if (choosingType) {
        ChoosePlaceTypeDialog(
            places = places,
            onDismiss = { choosingType = false },
            onChoose = { choosingType = false; onSetPlace(it, false) },
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun PlaceTile(
    label: String,
    subtitle: String,
    icon: ImageVector,
    color: Color,
    onClick: () -> Unit,
    onEdit: () -> Unit,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        if (isPressed) 0.92f else 1f,
        animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessHigh),
        label = "tileScale",
    )

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .aspectRatio(1f)
            .scale(scale)
            .shadow(8.dp, RoundedCornerShape(22.dp), spotColor = color.copy(alpha = 0.3f))
            .clip(RoundedCornerShape(22.dp))
            .background(Brush.verticalGradient(listOf(color, color.copy(alpha = 0.75f))))
            .combinedClickable(interactionSource = interactionSource, indication = null,
                onClick = onClick, onLongClick = onEdit),
    ) {
    IconButton(onClick = onEdit, modifier = Modifier.align(Alignment.TopEnd).padding(4.dp).size(36.dp)) {
        Icon(Icons.Rounded.Edit, "Edit", tint = Color.White.copy(alpha = 0.85f), modifier = Modifier.size(18.dp))
    }
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(14.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = label,
            tint = Color.White,
            modifier = Modifier.size(40.dp),
        )
        Spacer(Modifier.height(8.dp))
        Text(
            text = label,
            color = Color.White,
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 2,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            text = subtitle,
            color = Color.White.copy(alpha = 0.7f),
            fontSize = 11.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
    }
}

@Composable
private fun AddPlaceTile(onClick: () -> Unit) {
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        if (isPressed) 0.92f else 1f,
        animationSpec = spring(stiffness = Spring.StiffnessHigh),
        label = "addScale",
    )

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .aspectRatio(1f)
            .scale(scale)
            .clip(RoundedCornerShape(22.dp))
            .background(DarkSurface)
            .clickable(interactionSource = interactionSource, indication = null, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(
                imageVector = Icons.Outlined.Add,
                contentDescription = "Add place",
                tint = OnSurfaceDim,
                modifier = Modifier.size(36.dp),
            )
            Spacer(Modifier.height(6.dp))
            Text("Add place", color = OnSurfaceDim, fontSize = 12.sp)
        }
    }
}

private fun slotColor(slot: FavoriteSlot): Color = when (slot) {
    FavoriteSlot.HOME -> TileBlue
    FavoriteSlot.OFFICE -> Color(0xFF8E8E93)
    FavoriteSlot.GYM -> TileOrange
    FavoriteSlot.FRIEND_1 -> TilePink
    FavoriteSlot.FRIEND_2 -> TileTeal
    FavoriteSlot.FUEL -> Color(0xFF5E5CE6)
    FavoriteSlot.FOOD -> TileGreen
    else -> TileBlue
}
