package com.recon.dash.trip

import com.recon.dash.dash.nav.GeoPoint
import com.recon.dash.fuel.FuelStation

/**
 * A place the trip goes through before the destination: one the rider chose, or a fuel station
 * ([station] set). Every route and reroute passes through all of them, in list order.
 */
data class TripStop(val name: String, val location: GeoPoint, val station: FuelStation? = null) {
    val isFuel: Boolean get() = station != null

    companion object {
        /** Most places the rider can add (Valhalla allows 50 locations; fuel stops share the list). */
        const val MAX_USER_STOPS = 10

        fun fuel(s: FuelStation) = TripStop(s.name, s.location, s)
    }
}
