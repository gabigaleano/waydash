package com.recon.dash.fuel

import com.recon.dash.search.OfflineSearch

/** The flags a station can fly, as they are written. */
object FuelBrands {
    // The first one found wins: "YPF ACA" is a YPF.
    private val ALL = listOf("YPF", "Shell", "Axion", "Puma", "Gulf", "Dapsa", "Refinor", "Petrobras", "Esso", "Voy", "ACA")
    /** Everyday words in Spanish: typed on their own they don't ask for a station. */
    private val COMMON_WORDS = setOf("Voy", "ACA")
    private val BY_WORD = ALL.associateBy { it.lowercase() }
    private val NOT_WORD = Regex("[^a-z0-9]+")

    /** The flag named in [text] ("Puma Energy" is Puma), or null. */
    fun of(text: String?): String? {
        if (text.isNullOrBlank()) return null
        val words = text.lowercase().split(NOT_WORD)
        return ALL.firstOrNull { it.lowercase() in words }
    }

    /** Whether [text], maybe a list of names ("YPF;Puma"), has [brand] in it. */
    fun mentions(text: String?, brand: String): Boolean = text != null && brand.lowercase() in text.lowercase().split(NOT_WORD)

    /** The flag asked for with that one [word], or null. */
    fun asked(word: String): String? = BY_WORD[word.lowercase()]?.takeUnless { it in COMMON_WORDS }
}

/**
 * A search for petrol stations: "nafta", "shell", "estación de servicio lanús", "shell yrigoyen",
 * "yrigoyen shell". Asked for like this, they are shown on a map.
 *
 * It has to begin with the whole fuel word or brand (or end with the brand, after a street), and say
 * nothing that is another kind of place: "Shell Select kiosco" and "Barrio YPF" are ordinary searches.
 * [words] still have to match a station ([StationSearch.find]); when none does it is an ordinary one too.
 */
data class FuelQuery(
    val brand: String?,
    /** What else was typed: a street, a town, part of a name. */
    val words: List<String>,
    /** [words] came before the brand: only a street goes there. */
    val streetOnly: Boolean,
    /** [words] as they were typed, to change the brand and keep them. */
    val rest: String,
) {
    companion object {
        private val PHRASES = listOf(
            "estacion de servicio", "estaciones de servicio", "estacion servicio", "estaciones servicio",
            "cargar nafta", "cargar combustible", "nafta", "combustible", "combustibles", "gasolinera", "gasolineras", "surtidor",
            "gas station", "gas stations", "petrol station", "petrol stations", "petrol pump", "petrol", "fuel station", "fuel stations", "fuel",
        ).map { it.split(' ') }.sortedByDescending { it.size }

        private val STATION = setOf("estacion", "estaciones")

        /** Shops of the brands, other things they sell, and compressed gas, which is no use to a bike. */
        private val OTHER_PLACES = setOf(
            "select", "shop", "full", "store", "spot", "boxes", "box", "recharge", "kiosco", "kiosko", "cafe", "cafeteria",
            "lavadero", "gomeria", "taller", "tienda", "minimercado", "supermercado", "estacionamiento", "cochera", "cocheras",
            "gas", "garrafa", "garrafas", "gnc", "agro", "agricola", "club", "hotel", "outlet",
        )

        /** Before a brand they name something else ("Barrio YPF"); after it, where the station is ("ypf plaza huincul"). */
        private val NAMED_AFTER = setOf("barrio", "plaza", "cancha")

        /** Says nothing about which station. */
        private val NOISE = setOf(
            "de", "del", "en", "la", "el", "los", "las", "y", "a", "mi", "mas", "por", "cerca", "cercana", "cercanas", "proxima", "proximas",
            "energy", "super", "premium", "near", "nearby", "nearest", "me", "the", "in", "on",
        )

        fun of(raw: String): FuelQuery? {
            val typed = raw.split(' ', ',').filter { it.isNotBlank() }
            // Each word with the place it was typed in: "H.Yrigoyen" is two words.
            val placed = typed.flatMapIndexed { i, t -> OfflineSearch.normalize(t).split(' ').filter { it.isNotEmpty() }.map { it to i } }
            val words = placed.map { it.first }
            if (words.isEmpty()) return null
            val phrase = PHRASES.firstOrNull { words.take(it.size) == it }
            val after = phrase?.size ?: if (words[0] in STATION) 1 else 0
            if (words.drop(after).any { it in OTHER_PLACES }) return null

            // "nafta en shell", "estación ypf"
            var at = after
            while (at < words.size && words[at] in NOISE) at++
            val brand = words.getOrNull(at)?.let(FuelBrands::asked)
            if (brand == null && phrase == null) {
                val last = FuelBrands.asked(words.last()) ?: return null
                if (words.any { it in NAMED_AFTER }) return null
                val street = useful(words.dropLast(1)).ifEmpty { return null }
                return FuelQuery(last, street, streetOnly = true, rest = typed.dropLast(1).joinToString(" "))
            }
            val next = if (brand != null) at + 1 else after
            val restFrom = placed.getOrNull(next)?.second ?: typed.size
            return FuelQuery(brand, useful(words.drop(next)), streetOnly = false, rest = typed.drop(restFrom).joinToString(" "))
        }

        private fun useful(words: List<String>) =
            words.filter { it !in NOISE && it !in OfflineSearch.STREET_TYPES }.map(StationSearch::sameSpelling)
    }
}
