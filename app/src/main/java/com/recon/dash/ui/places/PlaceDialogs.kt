package com.recon.dash.ui.places

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.EditLocationAlt
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.recon.dash.data.FavoritePlace
import com.recon.dash.data.FavoriteSlot
import com.recon.dash.data.PlaceIcons
import com.recon.dash.data.defaultIconKey
import com.recon.dash.data.presetName
import com.recon.dash.ui.theme.*

/** Every place type, in the order they are offered (Home / Office first). */
val ALL_PLACE_TYPES: List<FavoriteSlot> = FavoriteSlot.entries.toList()

/**
 * Edit a saved place: name, type (Home, Office, Gym…), icon, location, or delete it.
 * Picking a type another place already uses swaps the two, so nothing is lost by accident.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun EditPlaceDialog(
    place: FavoritePlace,
    places: Map<FavoriteSlot, FavoritePlace>,
    onDismiss: () -> Unit,
    onSave: (name: String, iconKey: String, type: FavoriteSlot) -> Unit,
    onChangeLocation: () -> Unit,
    onDelete: () -> Unit,
) {
    var name by remember { mutableStateOf(place.name) }
    var type by remember { mutableStateOf(place.slot) }
    var iconKey by remember { mutableStateOf(place.icon.ifBlank { place.slot.defaultIconKey() }) }
    var confirmDelete by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            TextButton(onClick = { onSave(name.trim().ifBlank { place.name }, iconKey, type) }) {
                Text("Save", color = GoldAccent)
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel", color = OnSurface.copy(alpha = 0.6f)) } },
        title = { Text("Edit place", color = OnSurface) },
        containerColor = DarkSurface,
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Name") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (place.address.isNotBlank()) {
                    Spacer(Modifier.height(6.dp))
                    Text(place.address, color = OnSurface.copy(alpha = 0.45f), fontSize = 12.sp, maxLines = 2,
                        overflow = TextOverflow.Ellipsis)
                }

                Spacer(Modifier.height(16.dp))
                Text("Type", color = OnSurface.copy(alpha = 0.6f), fontSize = 13.sp)
                Spacer(Modifier.height(6.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    for (t in ALL_PLACE_TYPES) {
                        FilterChip(
                            selected = t == type,
                            onClick = {
                                // Follow the type's default icon unless the user picked their own.
                                if (iconKey == type.defaultIconKey()) iconKey = t.defaultIconKey()
                                type = t
                            },
                            label = { Text(t.presetName(), fontSize = 13.sp) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = GoldAccent.copy(alpha = 0.25f),
                                selectedLabelColor = GoldAccent,
                                labelColor = OnSurface.copy(alpha = 0.75f),
                            ),
                        )
                    }
                }
                val other = places[type]?.takeIf { type != place.slot }
                if (other != null) {
                    Text(
                        "\"${other.name}\" is ${type.presetName()} now; it will become ${place.slot.presetName()}.",
                        color = GoldAccent.copy(alpha = 0.8f), fontSize = 12.sp,
                    )
                }

                Spacer(Modifier.height(16.dp))
                Text("Icon", color = OnSurface.copy(alpha = 0.6f), fontSize = 13.sp)
                Spacer(Modifier.height(8.dp))
                LazyVerticalGrid(
                    columns = GridCells.Fixed(6),
                    modifier = Modifier.fillMaxWidth().height(150.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    items(PlaceIcons.all) { (key, vector) ->
                        val selected = key == iconKey
                        Box(
                            modifier = Modifier
                                .aspectRatio(1f)
                                .clip(CircleShape)
                                .background(if (selected) GoldAccent.copy(alpha = 0.25f) else DarkBackground)
                                .clickable { iconKey = key },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                vector, contentDescription = key,
                                tint = if (selected) GoldAccent else OnSurface.copy(alpha = 0.7f),
                                modifier = Modifier.size(20.dp),
                            )
                        }
                    }
                }

                Spacer(Modifier.height(12.dp))
                DialogAction(Icons.Rounded.EditLocationAlt, "Change location", OnSurface, onChangeLocation)
                DialogAction(
                    Icons.Rounded.DeleteOutline,
                    if (confirmDelete) "Tap again to delete" else "Delete place",
                    Color(0xFFFF453A),
                ) { if (confirmDelete) onDelete() else confirmDelete = true }
            }
        },
    )
}

@Composable
private fun DialogAction(icon: androidx.compose.ui.graphics.vector.ImageVector, text: String, color: Color, onClick: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable(onClick = onClick)
            .padding(vertical = 10.dp, horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, tint = color.copy(alpha = 0.85f), modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(10.dp))
        Text(text, color = color.copy(alpha = 0.9f), fontSize = 14.sp, fontWeight = FontWeight.Medium)
    }
}

/** "What kind of place?" — asked before searching, so a new place isn't silently filed as Gym. */
@Composable
fun ChoosePlaceTypeDialog(
    places: Map<FavoriteSlot, FavoritePlace>,
    onDismiss: () -> Unit,
    onChoose: (FavoriteSlot) -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel", color = OnSurface.copy(alpha = 0.6f)) } },
        title = { Text("What kind of place?", color = OnSurface) },
        containerColor = DarkSurface,
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                for (t in ALL_PLACE_TYPES) {
                    val existing = places[t]
                    Row(
                        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable { onChoose(t) }
                            .padding(vertical = 10.dp, horizontal = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(PlaceIcons.forSlot(t), null, tint = GoldAccent, modifier = Modifier.size(22.dp))
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(t.presetName(), color = OnSurface, fontSize = 15.sp)
                            if (existing != null) {
                                Text("Replaces ${existing.name}", color = OnSurface.copy(alpha = 0.45f), fontSize = 12.sp,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
            }
        },
    )
}
