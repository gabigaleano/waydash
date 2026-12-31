package com.recon.dash.dash

import com.recon.dash.dash.protocol.DashCommands

/**
 * Zoom of the dash map, moved with the joystick. Left or right on the map makes the dash show
 * "- +"; from there it sends its own codes, apart from those of the volume.
 */
class DashZoom {
    @Volatile var level = START
        private set

    val canZoomIn get() = level < CLOSEST
    val canZoomOut get() = level > FURTHEST

    /** False when [code] is not one of the zoom's. */
    fun onButton(code: Int): Boolean {
        level = when (code.toByte()) {
            DashCommands.BTN_ZOOM_IN -> (level + 1).coerceAtMost(CLOSEST)
            DashCommands.BTN_ZOOM_OUT -> (level - 1).coerceAtLeast(FURTHEST)
            DashCommands.BTN_RECENTER -> START
            else -> return false
        }
        return true
    }

    fun reset() { level = START }

    companion object {
        const val START = 17
        const val CLOSEST = 19
        /** About 100 km across, as far as the official app goes. */
        const val FURTHEST = 9
    }
}
