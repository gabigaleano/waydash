package com.recon.dash.ui.theme

import androidx.compose.ui.graphics.Color
import com.recon.dash.weather.Hazard

/**
 * One colour per hazard, shared by the weather card and the preview map; null is "no forecast".
 * All stand apart from the blue route line they are drawn over.
 */
val Hazard?.color: Color
    get() = when (this) {
        Hazard.STORM -> TilePurple
        Hazard.FREEZING_RAIN -> TilePink
        Hazard.SNOW -> OnSurface
        Hazard.RAIN -> TileTeal
        Hazard.WIND -> TileOrange
        Hazard.FOG -> TileBrown
        null -> TileGray
    }

/** The route line on the phone map; the ribbon of the preview copies it. */
val RouteBlue = Color(0xFF4285F4)
