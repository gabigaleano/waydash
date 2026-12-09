package com.recon.dash.ui.places

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.recon.dash.data.FavoritePlace
import com.recon.dash.data.FavoriteRepository
import com.recon.dash.data.FavoriteSlot
import com.recon.dash.data.defaultIconKey
import com.recon.dash.data.isOther
import com.recon.dash.data.presetName
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class SavedPlacesViewModel @Inject constructor(
    private val favoriteRepo: FavoriteRepository,
) : ViewModel() {

    /** All saved places keyed by slot (includes Home and Office). */
    val allPlaces = favoriteRepo.observeAll()
        .map { list -> list.associateBy { it.slot } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyMap())

    fun clear(slot: FavoriteSlot) {
        viewModelScope.launch { favoriteRepo.delete(slot) }
    }

    /**
     * Save edits to a place. Changing its type to one another place already has swaps the two
     * (that place takes the old type), so retyping never deletes anything.
     */
    fun update(slot: FavoriteSlot, edit: PlaceEdit) {
        viewModelScope.launch {
            val existing = favoriteRepo.getBySlot(slot).getOrNull() ?: return@launch
            val newSlot = edit.slot
            val label = if (newSlot.isOther) edit.typeName else newSlot.presetName()
            val edited = existing.copy(slot = newSlot, label = label, name = edit.name.ifBlank { existing.name },
                icon = edit.iconKey, color = edit.color)
            if (newSlot == slot) {
                favoriteRepo.save(edited)
                return@launch
            }
            val other = favoriteRepo.getBySlot(newSlot).getOrNull()
            favoriteRepo.save(edited)
            if (other != null) {
                // Its icon followed the old type's default; keep following it.
                val icon = if (other.icon.isBlank() || other.icon == newSlot.defaultIconKey()) "" else other.icon
                val otherLabel = if (slot.isOther) existing.label else slot.presetName()
                favoriteRepo.save(other.copy(slot = slot, label = otherLabel, icon = icon))
            } else {
                favoriteRepo.delete(slot)
            }
        }
    }
}
