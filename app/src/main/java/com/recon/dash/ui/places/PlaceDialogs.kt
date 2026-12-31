package com.recon.dash.ui.places

import com.recon.dash.ui.common.AppDialog
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.border
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.ui.graphics.toArgb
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.recon.dash.R
import androidx.compose.ui.unit.sp
import com.recon.dash.data.FavoritePlace
import com.recon.dash.data.FavoriteSlot
import com.recon.dash.data.OTHER_SLOTS
import com.recon.dash.data.isOther
import com.recon.dash.data.PlaceIcons
import com.recon.dash.data.defaultIconKey
import com.recon.dash.data.presetName
import com.recon.dash.ui.theme.*

/** Preset types offered as chips; "Other" (user-named, several allowed) is the last chip. */
val PRESET_TYPES: List<FavoriteSlot> = listOf(
    FavoriteSlot.HOME, FavoriteSlot.OFFICE, FavoriteSlot.GYM, FavoriteSlot.FRIEND_1,
    FavoriteSlot.FRIEND_2, FavoriteSlot.FUEL, FavoriteSlot.FOOD,
)

/** Card colours to choose from; [Color.Unspecified] = the type's default. */
val PLACE_COLORS: List<Color> = listOf(
    Color.Unspecified, TileBlue, TileTeal, TileGreen, TileOrange, TilePink, TileRed,
    TilePurple, TileIndigo, TileGray, TileBrown,
)

/** Default card colour per type. */
fun defaultPlaceColor(slot: FavoriteSlot): Color = when (slot) {
    FavoriteSlot.HOME -> TileBlue
    FavoriteSlot.OFFICE -> TileGray
    FavoriteSlot.GYM -> TileOrange
    FavoriteSlot.FRIEND_1 -> TilePink
    FavoriteSlot.FRIEND_2 -> TileTeal
    FavoriteSlot.FUEL -> TileIndigo
    FavoriteSlot.FOOD -> TileGreen
    else -> TilePurple
}

fun placeColor(place: FavoritePlace): Color =
    if (place.color != 0) Color(place.color) else defaultPlaceColor(place.slot)

/** Result of the edit dialog. [color] 0 = type default. */
data class PlaceEdit(val name: String, val iconKey: String, val slot: FavoriteSlot, val typeName: String, val color: Int)

/**
 * Edit a saved place: name, type, card colour, icon, location, or delete it. Picking a preset
 * type another place already uses swaps the two, so nothing is lost by accident. "Other" places
 * get a type name of their own ("Mecánico", "Trabajo 2"…); there can be several.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun EditPlaceDialog(
    place: FavoritePlace,
    places: Map<FavoriteSlot, FavoritePlace>,
    onDismiss: () -> Unit,
    onSave: (PlaceEdit) -> Unit,
    onChangeLocation: () -> Unit,
    onDelete: () -> Unit,
) {
    var name by remember { mutableStateOf(place.name) }
    var type by remember { mutableStateOf(place.slot) }
    var typeName by remember { mutableStateOf(if (place.slot.isOther) place.typeName else "") }
    var iconKey by remember { mutableStateOf(place.icon.ifBlank { place.slot.defaultIconKey() }) }
    var color by remember { mutableIntStateOf(place.color) }
    var confirmDelete by remember { mutableStateOf(false) }
    // "Other": keep this place's slot if it already is one, else the first free one.
    val otherSlot = if (place.slot.isOther) place.slot else OTHER_SLOTS.firstOrNull { it !in places }

    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            TextButton(onClick = {
                onSave(PlaceEdit(name.trim().ifBlank { place.name }, iconKey, type,
                    typeName.trim().ifBlank { "Other" }, color))
            }) { Text(stringResource(R.string.common_save), color = GoldAccent) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.common_cancel), color = OnSurface.copy(alpha = 0.6f)) } },
        title = { Text(stringResource(R.string.places_edit_place), color = OnSurface, fontSize = TextSize.headline) },
        containerColor = DarkSurface,
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text(stringResource(R.string.places_name)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (place.address.isNotBlank()) {
                    Spacer(Modifier.height(Space.xxs))
                    Text(com.recon.dash.search.AreaFormat.full(place.address), color = OnSurface.copy(alpha = 0.45f),
                        fontSize = TextSize.caption, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    // Weighted: in the narrow dialog "Tap to confirm" squeezed the other one.
                    SmallAction(Icons.Rounded.EditLocationAlt, stringResource(R.string.places_change_location), OnSurface,
                        Modifier.weight(1f, fill = false).padding(end = Space.s), onChangeLocation)
                    SmallAction(
                        Icons.Rounded.DeleteOutline,
                        stringResource(R.string.common_delete),
                        TileRed,
                    ) { confirmDelete = true }
                }

                SectionLabel(stringResource(R.string.places_type))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(Space.xs), verticalArrangement = Arrangement.spacedBy(0.dp)) {
                    for (t in PRESET_TYPES) {
                        TypeChip(t.displayName(), selected = t == type) {
                            if (iconKey == type.defaultIconKey()) iconKey = t.defaultIconKey()
                            type = t
                        }
                    }
                    if (otherSlot != null) {
                        TypeChip(stringResource(R.string.places_type_other), selected = type.isOther) {
                            if (iconKey == type.defaultIconKey()) iconKey = otherSlot.defaultIconKey()
                            type = otherSlot
                        }
                    }
                }
                if (type.isOther) {
                    OutlinedTextField(
                        value = typeName,
                        onValueChange = { typeName = it },
                        label = { Text(stringResource(R.string.places_type_name_hint)) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                val other = places[type]?.takeIf { type != place.slot }
                if (other != null) {
                    Text(
                        stringResource(R.string.places_swap_note, other.name, type.displayName(), place.displayTypeName()),
                        color = GoldAccent.copy(alpha = 0.8f), fontSize = TextSize.caption,
                    )
                }

                SectionLabel(stringResource(R.string.places_colour))
                LazyRow(horizontalArrangement = Arrangement.spacedBy(Space.s)) {
                    items(PLACE_COLORS) { c ->
                        val argb = if (c == Color.Unspecified) 0 else c.toArgb()
                        val shown = if (c == Color.Unspecified) defaultPlaceColor(type) else c
                        val selected = argb == color
                        Box(
                            modifier = Modifier
                                .size(32.dp)
                                .clip(CircleShape)
                                .background(shown)
                                .border(if (selected) 3.dp else 0.dp, if (selected) Color.White else Color.Transparent, CircleShape)
                                .clickable { color = argb },
                            contentAlignment = Alignment.Center,
                        ) {
                            if (c == Color.Unspecified) Text("A", color = Color.White, fontSize = TextSize.caption, fontWeight = FontWeight.Bold)
                        }
                    }
                }

                SectionLabel(stringResource(R.string.places_icon))
                LazyRow(horizontalArrangement = Arrangement.spacedBy(Space.xs)) {
                    items(PlaceIcons.all) { (key, vector) ->
                        val selected = key == iconKey
                        Box(
                            modifier = Modifier
                                .size(38.dp)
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
            }
        },
    )
    // On top of the editor, so cancelling keeps what was typed there.
    if (confirmDelete) AppDialog(
        title = stringResource(R.string.places_delete_title, place.slot.displayLabel(place.name)),
        body = stringResource(R.string.places_delete_body),
        confirm = stringResource(R.string.common_delete),
        dismiss = stringResource(R.string.common_cancel),
        onConfirm = { confirmDelete = false; onDelete() },
        onDismiss = { confirmDelete = false },
        danger = true,
    )
}

@Composable
private fun SectionLabel(text: String) {
    Spacer(Modifier.height(Space.sm))
    Text(text, color = OnSurface.copy(alpha = 0.6f), fontSize = TextSize.small)
    Spacer(Modifier.height(Space.xxs))
}

@Composable
private fun TypeChip(label: String, selected: Boolean, onClick: () -> Unit) {
    FilterChip(
        selected = selected,
        onClick = onClick,
        label = { Text(label, fontSize = TextSize.small) },
        colors = FilterChipDefaults.filterChipColors(
            selectedContainerColor = GoldAccent.copy(alpha = 0.25f),
            selectedLabelColor = GoldAccent,
            labelColor = OnSurface.copy(alpha = 0.75f),
        ),
    )
}

@Composable
private fun SmallAction(
    icon: androidx.compose.ui.graphics.vector.ImageVector, text: String, color: Color,
    modifier: Modifier = Modifier, onClick: () -> Unit,
) {
    Row(
        modifier = modifier.clip(RoundedCornerShape(Radius.s)).clickable(onClick = onClick)
            .padding(vertical = Space.s, horizontal = Space.xxs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, tint = color.copy(alpha = 0.85f), modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(Space.xs))
        Text(text, color = color.copy(alpha = 0.9f), fontSize = TextSize.small, fontWeight = FontWeight.Medium)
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
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.common_cancel), color = OnSurface.copy(alpha = 0.6f)) } },
        title = { Text(stringResource(R.string.places_choose_type_title), color = OnSurface) },
        containerColor = DarkSurface,
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                val freeOther = OTHER_SLOTS.firstOrNull { it !in places }
                for (t in PRESET_TYPES + listOfNotNull(freeOther)) {
                    val existing = places[t]
                    Row(
                        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(Radius.s)).clickable { onChoose(t) }
                            .padding(vertical = Space.sm, horizontal = Space.xxs),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(PlaceIcons.forSlot(t), null, tint = GoldAccent, modifier = Modifier.size(22.dp))
                        Spacer(Modifier.width(Space.m))
                        Column(Modifier.weight(1f)) {
                            Text(if (t.isOther) stringResource(R.string.places_other_name_it) else t.displayName(), color = OnSurface, fontSize = TextSize.bodyLarge)
                            if (existing != null) {
                                Text(stringResource(R.string.places_replaces, existing.slot.displayLabel(existing.name)), color = OnSurface.copy(alpha = 0.45f), fontSize = TextSize.caption,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
            }
        },
    )
}
