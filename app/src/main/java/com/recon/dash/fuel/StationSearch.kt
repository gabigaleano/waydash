package com.recon.dash.fuel

import com.recon.dash.dash.nav.GeoPoint
import com.recon.dash.search.OfflineSearch

/** A station with the number it has both in the list and on the map. */
data class NumberedStation(val number: Int, val info: StationInfo)

/** Picks, orders and numbers the stations of a [FuelQuery]. */
object StationSearch {
    const val LIMIT = 20
    private const val MAX_BRANDS = 8
    /** The brands offered are those of this many stations around, not of the whole country. */
    private const val AROUND = 60
    /** Two of the same name closer than this are one station mapped twice. */
    private const val SAME_SPOT_M = 60.0
    /** The map opens on the first few: with all twenty the pins would pile up. */
    private const val FRAMED = 5
    /** Further than this the rider is left out of the picture, or the stations would be a single dot. */
    private const val RIDER_IN_VIEW_M = 50_000.0

    /** [brand] is the one the list is limited to; [brands] those there are for these words, most common first. */
    class Found(val stations: List<StationInfo>, val brands: List<String>, val brand: String?)

    /**
     * The nearest [LIMIT] in a straight line. A brand that was typed also finds the stations that had it
     * before; [onlyBrand], picked from the list of brands, only those that have it now.
     */
    fun find(all: List<StationInfo>, asked: FuelQuery, onlyBrand: String?, here: GeoPoint): Found {
        val near = all.map { it to GeoPoint.distMeters(here, it.station.location) }.sortedBy { it.second }.map { it.first }
        fun ofBrand(s: StationInfo) = when {
            onlyBrand != null -> s.brand == onlyBrand
            asked.brand != null -> s.brand == asked.brand || FuelBrands.mentions(s.oldName, asked.brand)
            else -> true
        }
        fun placed(words: List<String>) = near.filter { matches(it, words, asked.streetOnly) }

        var there = placed(asked.words)
        var listed = there.filter(::ofBrand)
        if (listed.isEmpty()) {
            // Few stations have a house number, and "General Paz" may be just "Paz".
            val must = withoutOptional(asked.words)
            if (must.isNotEmpty() && must.size < asked.words.size) {
                there = placed(must)
                listed = there.filter(::ofBrand)
            }
        }
        val brand = onlyBrand ?: asked.brand
        val common = there.take(AROUND).mapNotNull { it.brand }.groupingBy { it }.eachCount()
            .entries.sortedByDescending { it.value }.map { it.key }.take(MAX_BRANDS)
        return Found(distinct(listed), if (brand == null || brand in common) common else common + brand, brand)
    }

    private fun distinct(stations: List<StationInfo>): List<StationInfo> {
        val out = ArrayList<StationInfo>()
        for (s in stations) {
            if (out.size == LIMIT) break
            val twice = out.any {
                it.station.name.equals(s.station.name, ignoreCase = true) &&
                    GeoPoint.distMeters(it.station.location, s.station.location) < SAME_SPOT_M
            }
            if (!twice) out += s
        }
        return out
    }

    /**
     * Numbers the list, once: nearest by road first when [road] has them all, otherwise as they come.
     * Distances that arrive later are shown but move nothing, so a number keeps meaning the same station.
     */
    fun number(stations: List<StationInfo>, road: Map<GeoPoint, Double>): List<NumberedStation> {
        val all = stations.all { it.station.location in road }
        val ordered = if (all) stations.sortedBy { road.getValue(it.station.location) } else stations
        return ordered.mapIndexed { i, s -> NumberedStation(i + 1, s) }
    }

    /** What the map opens on: the first few stations and the rider, unless they are far apart. */
    fun framed(list: List<NumberedStation>, here: GeoPoint): List<GeoPoint> {
        val first = list.take(FRAMED).map { it.info.station.location }
        val close = first.isNotEmpty() && first.minOf { GeoPoint.distMeters(here, it) } <= RIDER_IN_VIEW_M
        return if (close) first + here else first
    }

    // ── Matching ──

    internal fun words(text: String): List<String> =
        OfflineSearch.normalize(text).split(' ').filter { it.isNotEmpty() }.map(::sameSpelling)

    /** The street is written both ways. */
    internal fun sameSpelling(word: String) = if (word == "irigoyen") "yrigoyen" else word

    /** Every word typed begins one of the station's, or stands for an initial of its street ("H. Yrigoyen"). */
    internal fun matches(s: StationInfo, typed: List<String>, streetOnly: Boolean): Boolean {
        if (typed.isEmpty()) return true
        val own = if (streetOnly) s.streetWords else s.words
        var whole = false
        for (t in typed) {
            when {
                own.any { if (t[0].isDigit()) it == t else it.startsWith(t) } -> whole = true
                t.length > 3 && s.streetWords.any { it.length == 1 && it != "y" && it[0] == t[0] } -> Unit
                else -> return false
            }
        }
        return whole   // initials alone are no match
    }

    private val TITLES = setOf("general", "presidente", "doctor", "doctora", "ingeniero", "coronel", "teniente", "capitan",
        "sargento", "comandante", "almirante", "profesor", "monsenor", "presbitero")
    private val ROADS = setOf("ruta", "rn", "rp", "nacional", "provincial", "autopista", "km")

    /** Without titles and house numbers; the number of a road stays. */
    private fun withoutOptional(words: List<String>) = words.filterIndexed { i, w ->
        w !in TITLES && !(w.length >= 3 && w.all { it.isDigit() } && words.getOrNull(i - 1) !in ROADS)
    }
}
