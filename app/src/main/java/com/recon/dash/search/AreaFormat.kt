package com.recon.dash.search

/**
 * Display forms of a result's area line. The offline index writes it as
 * "Barrio, Partido de Lanús, Buenos Aires" (or "Coghlan, Comuna 12, Ciudad Autónoma de Buenos
 * Aires", "Universitario, Departamento Eldorado, Misiones"). In a one-line list that got cut
 * before the partido — the part people actually know — so lists lead with it instead.
 */
object AreaFormat {
    data class Parts(val barrio: String?, val partido: String?, val provincia: String?)

    private val CABA_NAMES = setOf("ciudad autónoma de buenos aires", "ciudad autonoma de buenos aires",
        "autonomous city of buenos aires", "caba")

    /** Splits the offline index format; null when [address] isn't in it (online results). */
    fun parse(address: String): Parts? {
        val parts = address.split(',').map { it.trim() }.filter { it.isNotEmpty() }
        val i = parts.indexOfFirst {
            it.startsWith("Partido de ") || it.startsWith("Partido ") || it.startsWith("Comuna ") ||
                it.startsWith("Departamento ") || it.lowercase() in CABA_NAMES
        }
        if (i < 0) return null
        val marker = parts[i]
        val rest = parts.drop(i + 1)
        val isCaba = marker.startsWith("Comuna ") || marker.lowercase() in CABA_NAMES ||
            rest.any { it.lowercase() in CABA_NAMES }
        val partido = when {
            isCaba -> "CABA"
            marker.startsWith("Partido de ") -> marker.removePrefix("Partido de ")
            marker.startsWith("Partido ") -> marker.removePrefix("Partido ")
            marker.startsWith("Departamento ") -> marker.removePrefix("Departamento ")
            else -> marker
        }
        val barrio = parts.take(i).joinToString(", ").ifEmpty { null }
            ?.takeUnless { it.equals(partido, ignoreCase = true) }
        val provincia = if (isCaba) null else rest.lastOrNull()
        return Parts(barrio, partido, provincia)
    }

    /** "Lanús" / "CABA": the one word for a card. Falls back to the first part of the address. */
    fun short(address: String): String? =
        parse(address)?.partido ?: clean(address).split(',').firstOrNull()?.trim()?.ifEmpty { null }

    /** "Lanús · Villa Primero de Mayo": search rows, partido first so it's never cut off. */
    fun forList(address: String): String {
        val p = parse(address) ?: return clean(address)
        return listOfNotNull(p.partido, p.barrio).joinToString(" · ")
    }

    /** "Villa Primero de Mayo · Lanús, Buenos Aires": everything, for detail views. */
    fun full(address: String): String {
        val p = parse(address) ?: return clean(address)
        return listOfNotNull(p.barrio, listOfNotNull(p.partido, p.provincia).joinToString(", ")).joinToString(" · ")
    }

    /** Online (Google / Photon) addresses: drop the country and postal codes ("B1604 Florida"). */
    private fun clean(address: String): String = address
        .split(',').map { it.trim() }
        .filter { it.isNotEmpty() && !it.equals("Argentina", ignoreCase = true) }
        .map { it.replace(Regex("^[A-Z]?\\d{4}[A-Z]{0,3}\\s+"), "") }
        .joinToString(", ")
}
