package com.recon.dash.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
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

/** Dimmed when it may well not happen. */
fun Hazard?.shade(likely: Boolean): Color = if (likely) color else lerp(color, DarkSurface, 0.5f)

/** The route line on the phone map; the ribbon of the preview copies it. */
val RouteBlue = Color(0xFF4285F4)
