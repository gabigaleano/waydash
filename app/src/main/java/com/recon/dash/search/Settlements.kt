package com.recon.dash.search

/** A town or neighbourhood of the offline index. [admin] is its own "Partido de Lanús, Buenos Aires". */
data class Settlement(val name: String, val kind: String, val admin: String?, val km: Double)

/** Where a point is: the neighbourhood, the town it belongs to and the "Partido, Provincia". */
data class PlaceArea(val barrio: String?, val town: String?, val admin: String?) {
    /** "Centro · Villa Carlos Paz, Córdoba"; the partido stands in for a town that isn't known. */
    fun line(): String? {
        val p = admin?.let { AreaFormat.parse(it) }
        val caba = p?.partido == "CABA"
        val main = if (caba) "CABA" else town ?: p?.partido
        val where = listOfNotNull(main, if (caba) null else p?.provincia ?: admin?.substringAfterLast(", ")).joinToString(", ")
        return listOfNotNull(barrio?.takeUnless { it.equals(main, ignoreCase = true) }, where.ifEmpty { null })
            .joinToString(" · ").ifEmpty { null }
    }
}

object Settlements {
    /** How far a town's own neighbourhoods reach from its centre. */
    private val TOWN_KM = mapOf("city" to 12.0, "town" to 6.0, "village" to 3.0)

    /**
     * The area of a point whose nearest settlement is called [locality]. The index keeps one row for
     * streets of the same name in every "Centro" of the country, so its partido may be of another
     * province: the settlement's own is used instead, and [rowAdmin] only when it isn't [near].
     */
    fun area(locality: String?, rowAdmin: String?, near: List<Settlement>): PlaceArea {
        val own = near.filter { it.name == locality }.minByOrNull { it.km }
            ?: return PlaceArea(locality, null, rowAdmin)
        val admin = own.admin ?: rowAdmin
        if (own.kind in TOWN_KM || own.kind == "hamlet") return PlaceArea(null, own.name, admin)
        val town = near.filter { s -> TOWN_KM[s.kind]?.let { s.km <= it } == true && (own.admin == null || s.admin == own.admin) }
            .minByOrNull { it.km / TOWN_KM.getValue(it.kind) }
        return PlaceArea(own.name, town?.name, admin)
    }
}
