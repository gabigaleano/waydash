package com.recon.dash.ui.places

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.recon.dash.R
import com.recon.dash.data.FavoritePlace
import com.recon.dash.data.FavoriteSlot
import com.recon.dash.data.presetName

/** Translated name of a place type (the stored [presetName] stays English). */
@Composable
fun FavoriteSlot.displayName(): String = stringResource(
    when (this) {
        FavoriteSlot.HOME -> R.string.places_type_home
        FavoriteSlot.OFFICE -> R.string.places_type_office
        FavoriteSlot.GYM -> R.string.places_type_gym
        FavoriteSlot.FRIEND_1 -> R.string.places_type_friend_1
        FavoriteSlot.FRIEND_2 -> R.string.places_type_friend_2
        FavoriteSlot.FUEL -> R.string.places_type_fuel
        FavoriteSlot.FOOD -> R.string.places_type_food
        else -> R.string.places_type_other
    }
)

/** [name] as the rider sees it: the stored English preset (or blank) is translated, typed text stays. */
@Composable
fun FavoriteSlot.displayLabel(name: String): String =
    if (name.isBlank() || name == presetName()) displayName() else name

/** The place's type as shown on cards: translated preset, or the rider's own type name. */
@Composable
fun FavoritePlace.displayTypeName(): String = slot.displayLabel(typeName)
