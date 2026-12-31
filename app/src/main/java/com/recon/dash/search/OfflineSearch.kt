package com.recon.dash.search

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import com.recon.dash.dash.nav.GeoPoint
import com.recon.dash.util.DebugLog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.text.Normalizer
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Offline address / place search over the region's search index (`filesDir/search/region-search.sqlite`),
 * built by `tools/region-build/build_search_index.py` (schema 3 — keep both in sync):
 *
 *   label(id, text) · street(id, name, locality_id, admin_id, lat, lon)
 *   addr(street_id, number, label, lat, lon) · interp(street_id, n1, n2, lat1, lon1, lat2, lon2)
 *   place(id, kind, name, cat, locality_id, admin_id, lat, lon)       kind 'l' locality / 'p' POI
 *   search contentless FTS4(name, area); docid = ref_id * 4 + kind (1 street, 2 locality, 3 POI)
 *
 * Extra places from Overture Maps, when the index has them (meta 'extra_version', add_extra_places.py):
 *
 *   extra(id, name, cat, locality_id, admin_id, lat, lon) · extra_search contentless FTS4(name, area); docid = id
 *
 * They are apart from `place` on purpose: only [searchExtra] reads them, so fuel stops, map picks,
 * shared places and ride names never use a place nobody checked.
 *
 * What is known of the petrol stations, when the index has it (fix_fuel_stations.py):
 *
 *   fuel(place_id, brand, street, old_name)
 *
 * Query grammar (Argentine style): "Calle 1234, Localidad" — the number and the ", area" part are
 * optional; "ypf lanus" (no comma) also works by trying trailing words as the area.
 */
object OfflineSearch {
    private const val TAG = "OfflineSearch"
    const val DIR = "search"
    const val FILE = "region-search.sqlite"
    private const val SUPPORTED_SCHEMA = "3"
    private const val EXTRA_VERSION = "1"
    /** Asked for in general, these are never answered with a place nobody checked. */
    private val EMERGENCY = setOf("amenity=hospital", "amenity=clinic", "amenity=police")
    // FTS returns docids in docid order (not by distance), so the cap must be high enough that the
    // nearest "YPF" isn't cut off before ranking. Docid fetches are cheap; only street groups need
    // per-row work, and those are capped separately ([MAX_NUMBER_GROUPS]).
    private const val FTS_LIMIT = 8000
    private const val MAX_NUMBER_GROUPS = 60
    private const val MAX_RESULTS = 14
    /** POIs closer than this to the rider compete with localities instead of ranking below streets. */
    private const val NEAR_KM = 30.0
    private const val E6 = 1_000_000.0

    private const val KIND_STREET = 1
    private const val KIND_LOCALITY = 2

    // Identical tables in build_search_index.py.
    private val ABBREV = mapOf(
        "av" to "avenida", "avda" to "avenida", "avd" to "avenida", "ave" to "avenida",
        "bv" to "bulevar", "bvd" to "bulevar", "blvd" to "bulevar", "bvard" to "bulevar", "boulevard" to "bulevar",
        "gral" to "general", "gal" to "general", "pte" to "presidente", "pres" to "presidente",
        "dr" to "doctor", "dra" to "doctora", "ing" to "ingeniero", "cnel" to "coronel", "tte" to "teniente",
        "cap" to "capitan", "sgto" to "sargento", "cmte" to "comandante", "alte" to "almirante",
        "sta" to "santa", "sto" to "santo", "pje" to "pasaje", "psje" to "pasaje", "cno" to "camino",
        "diag" to "diagonal", "prof" to "profesor", "mons" to "monsenor", "fray" to "fray", "pbro" to "presbitero",
        "nro" to "", "n" to "", "no" to "", "calle" to "calle",
    )
    internal val STREET_TYPES = setOf("avenida", "calle", "bulevar", "pasaje", "diagonal", "camino", "costanera")
    private val ARTICLES = setOf("el", "la", "los", "las")
    private val LOCALITY_WEIGHT = mapOf("city" to 0, "town" to 1, "village" to 2, "suburb" to 3, "quarter" to 3,
        "neighbourhood" to 4, "hamlet" to 4)

    // Category words → OSM `cat` values in the place table ("key=value"). Most fuel stations are
    // named just "YPF"/"Shell" and many gomerías have no "gomería" in the name, so these are
    // searched by category (nearest first) instead of by name. Keys are already normalize()d.
    private val FUEL = listOf("amenity=fuel")
    private val TYRES = listOf("shop=tyres")
    private val REPAIR = listOf("shop=car_repair", "shop=motorcycle_repair", "shop=tyres")
    private val MOTO = listOf("shop=motorcycle", "shop=motorcycle_repair")
    private val CATEGORIES: List<Pair<String, List<String>>> = listOf(
        "estacion de servicio" to FUEL, "estaciones de servicio" to FUEL, "estacion servicio" to FUEL,
        "nafta" to FUEL, "combustible" to FUEL, "gasolinera" to FUEL, "surtidor" to FUEL,
        "petrol pump" to FUEL, "gas station" to FUEL, "fuel" to FUEL,
        "gomeria" to TYRES, "gomerias" to TYRES, "gomero" to TYRES, "neumaticos" to TYRES, "cubiertas" to TYRES,
        "taller mecanico" to REPAIR, "taller" to REPAIR, "mecanico" to REPAIR,
        "taller de motos" to MOTO, "motos" to MOTO, "motocicletas" to MOTO, "concesionaria" to listOf("shop=car", "shop=motorcycle"),
        "repuestos" to listOf("shop=car_parts", "shop=motorcycle"),
        "farmacia" to listOf("amenity=pharmacy"), "farmacias" to listOf("amenity=pharmacy"),
        "hospital" to listOf("amenity=hospital"), "guardia" to listOf("amenity=hospital", "amenity=clinic"),
        "clinica" to listOf("amenity=clinic", "amenity=hospital"),
        "supermercado" to listOf("shop=supermarket"), "kiosco" to listOf("shop=kiosk", "shop=convenience"),
        "kiosko" to listOf("shop=kiosk", "shop=convenience"), "shopping" to listOf("shop=mall"),
        "centro comercial" to listOf("shop=mall"), "banco" to listOf("amenity=bank"),
        "estacionamiento" to listOf("amenity=parking"), "cochera" to listOf("amenity=parking"),
        "lavadero" to listOf("amenity=car_wash"), "policia" to listOf("amenity=police"),
        "comisaria" to listOf("amenity=police"),
        "hotel" to listOf("tourism=hotel", "tourism=motel", "tourism=hostel"),
        "hostel" to listOf("tourism=hostel"), "camping" to listOf("tourism=camp_site"),
        "restaurante" to listOf("amenity=restaurant"), "restaurant" to listOf("amenity=restaurant"),
        "comida rapida" to listOf("amenity=fast_food"), "cafe" to listOf("amenity=cafe"),
        "cafeteria" to listOf("amenity=cafe"), "heladeria" to listOf("amenity=ice_cream"),
        "bar" to listOf("amenity=bar", "amenity=pub"),
    ).sortedByDescending { it.first.length }

    private lateinit var appContext: Context
    @Volatile private var db: SQLiteDatabase? = null
    private val lock = Any()

    fun init(context: Context) {
        appContext = context.applicationContext
    }

    fun file(context: Context = appContext): File = File(File(context.filesDir, DIR), FILE)

    val isAvailable: Boolean get() = ::appContext.isInitialized && file().let { it.exists() && it.length() > 0 }

    /** Close the DB (before the file is replaced or deleted). Next query reopens it. */
    fun close() = synchronized(lock) {
        runCatching { db?.close() }
        db = null
    }

    /** The shared read-only connection (also used by [com.recon.dash.speed.SpeedLimits]). */
    internal fun open(): SQLiteDatabase? = synchronized(lock) {
        db?.let { if (it.isOpen) return it }
        if (!isAvailable) return null
        return runCatching {
            SQLiteDatabase.openDatabase(
                file().absolutePath, null,
                SQLiteDatabase.OPEN_READONLY or SQLiteDatabase.NO_LOCALIZED_COLLATORS,
            ).also { d ->
                val schema = d.rawQuery("SELECT value FROM meta WHERE key='schema_version'", null)
                    .use { if (it.moveToFirst()) it.getString(0) else null }
                if (schema != SUPPORTED_SCHEMA) {
                    DebugLog.w(TAG) { "Search index schema $schema != $SUPPORTED_SCHEMA — ignoring" }
                    d.close(); return null
                }
                db = d
            }
        }.getOrElse { e -> DebugLog.e(TAG, { "open failed: ${e.message}" }, e); null }
    }

    /** True when the device has a validated internet connection (online search is worth trying). */
    fun hasInternet(): Boolean {
        if (!::appContext.isInitialized) return true
        val cm = appContext.getSystemService(ConnectivityManager::class.java) ?: return true
        val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    }

    // ── Text normalization (must match build_search_index.normalize) ──────────────────────────

    private val ACCENTS = Regex("\\p{Mn}+")
    private val NOT_WORD = Regex("[^a-z0-9]+")

    fun normalize(s: String): String {
        val noAccents = Normalizer.normalize(s, Normalizer.Form.NFKD).replace(ACCENTS, "")
        return noAccents.lowercase()
            .replace(NOT_WORD, " ")
            .split(' ')
            .filter { it.isNotEmpty() }
            .mapNotNull { w -> (ABBREV[w] ?: w).ifEmpty { null } }
            .joinToString(" ")
    }

    private fun canonicalStreet(name: String): String {
        var words = normalize(name).split(' ').filter { it.isNotEmpty() }
        while (words.size > 1 && words[0] in STREET_TYPES) words = words.drop(1)
        return words.joinToString(" ")
    }

    // ── Query parsing ──────────────────────────────────────────────────────────────────────────

    internal data class ParsedQuery(val nameTokens: List<String>, val areaTokens: List<String>,
                                    val number: Int?, val hasComma: Boolean)

    internal fun parse(raw: String): ParsedQuery {
        val commaIdx = raw.indexOf(',')
        var left = (if (commaIdx >= 0) raw.substring(0, commaIdx) else raw).trim()
        val area = if (commaIdx >= 0) raw.substring(commaIdx + 1) else ""
        var number: Int? = null
        Regex("(?:^|\\s)(\\d{1,5})\\s*$").find(left)?.let { m ->
            number = m.groupValues[1].toInt()
            left = left.substring(0, m.range.first)
        }
        var tokens = normalize(left).split(' ').filter { it.isNotEmpty() }
        // "el unicenter" → "unicenter" (names in the index rarely carry the article).
        while (tokens.size > 1 && tokens[0] in ARTICLES) tokens = tokens.drop(1)
        val nameTokens = tokens.filter { it !in STREET_TYPES }.ifEmpty { tokens }
        val areaTokens = normalize(area).split(' ').filter { it.isNotEmpty() }
        return ParsedQuery(nameTokens, areaTokens, number, commaIdx >= 0)
    }

    private fun ftsExpr(name: List<String>, area: List<String>): String =
        (name.map { "name:${it.ftsSafe()}*" } + area.map { "area:${it.ftsSafe()}*" }).joinToString(" ")

    private fun String.ftsSafe() = filter { it.isLetterOrDigit() }

    /** Category phrase at the start of the query ("nafta", "estacion de servicio …"), with the
     *  leftover words (treated as an area / name filter). While typing, a query of 4+ letters that
     *  is a prefix of a phrase ("gomer") also matches. */
    internal fun matchCategory(nameTokens: List<String>): Pair<List<String>, List<String>>? {
        val joined = nameTokens.joinToString(" ")
        for ((phrase, cats) in CATEGORIES) {
            if (joined == phrase || joined.startsWith("$phrase ")) {
                val rest = joined.removePrefix(phrase).trim().split(' ').filter { it.isNotEmpty() }
                return cats to rest
            }
        }
        if (joined.length >= 4) {
            CATEGORIES.lastOrNull { (phrase, _) -> phrase.startsWith(joined) }?.let { return it.second to emptyList() }
        }
        return null
    }

    // ── Search ─────────────────────────────────────────────────────────────────────────────────

    /** [stationId]: its row in `place` when it is a petrol station. */
    private data class Ranked(val tier: Int, val sub: Int, val distKm: Double, val result: SearchResult, val stationId: Long? = null)

    suspend fun search(query: String, biasLat: Double?, biasLng: Double?, limit: Int = 8): List<SearchResult> =
        withContext(Dispatchers.IO) {
            val d = open() ?: return@withContext emptyList()
            val q = parse(query)
            if (q.nameTokens.isEmpty()) return@withContext emptyList()
            val t0 = System.currentTimeMillis()
            runCatching { searchIn(d, q, biasLat, biasLng, limit) }
                .onSuccess { r ->
                    DebugLog.i(TAG) {
                        "'$query' -> ${r.size} results in ${System.currentTimeMillis() - t0} ms " +
                            "bias=${biasLat?.let { "%.4f,%.4f".format(java.util.Locale.ROOT, it, biasLng) } ?: "none"} " +
                            "top=${r.take(3).joinToString(" | ") { "${it.name} (${it.address.substringBefore(',')})" }}"
                    }
                }
                .getOrElse { e -> DebugLog.e(TAG, { "search failed: ${e.message}" }, e); emptyList() }
        }

    private fun fts(d: SQLiteDatabase, expr: String): List<Long> =
        d.rawQuery("SELECT docid FROM search WHERE search MATCH ? LIMIT $FTS_LIMIT", arrayOf(expr)).use { c ->
            buildList { while (c.moveToNext()) add(c.getLong(0)) }
        }

    internal fun searchIn(d: SQLiteDatabase, q: ParsedQuery, biasLat: Double?, biasLng: Double?, limit: Int): List<SearchResult> {
        var docs = fts(d, ftsExpr(q.nameTokens, q.areaTokens))
        if (docs.isEmpty() && !q.hasComma && q.nameTokens.size > 1) {
            // "ypf lanus": try the trailing words as the area.
            for (k in q.nameTokens.size - 1 downTo 1) {
                docs = fts(d, ftsExpr(q.nameTokens.take(k), q.nameTokens.drop(k)))
                if (docs.isNotEmpty()) break
            }
        }
        val category = if (q.number == null) matchCategory(q.nameTokens) else null
        // "hospital" asks for the nearest hospital, however far: not for the 18 neighbourhoods called
        // Hospital, nor for a street called "Acceso Hospital" across the country.
        val wholeCategory = category != null && CATEGORIES.any { it.first == q.nameTokens.joinToString(" ") }
        if (docs.isEmpty() && category == null) return emptyList()

        val labels = HashMap<Long, String>()
        fun label(id: Long): String? = if (id <= 0) null else labels.getOrPut(id) {
            d.rawQuery("SELECT text FROM label WHERE id=?", arrayOf(id.toString())).use { c ->
                if (c.moveToFirst()) c.getString(0) else ""
            }
        }.ifEmpty { null }
        val hasBias = biasLat != null && biasLng != null
        fun dist(lat: Double, lon: Double) =
            if (biasLat != null && biasLng != null) haversineKm(biasLat, biasLng, lat, lon) else 0.0
        val queryName = q.nameTokens.joinToString(" ")

        // Streets come split per locality; group by (canonical name, partido) so one street = one result
        // and house numbers are resolved across all its pieces.
        data class StreetGroup(val name: String, val adminId: Long, val ids: MutableList<Long> = mutableListOf(),
                               val pts: MutableList<Triple<Double, Double, Long>> = mutableListOf())
        val groups = LinkedHashMap<Pair<String, Long>, StreetGroup>()
        val ranked = mutableListOf<Ranked>()

        val streetIds = docs.filter { (it % 4).toInt() == KIND_STREET }.map { it / 4 }
        val placeDocs = docs.filter { (it % 4).toInt() != KIND_STREET }
        for (chunk in streetIds.chunked(500)) {
            d.rawQuery("SELECT id, name, locality_id, admin_id, lat, lon FROM street WHERE id IN (${chunk.joinToString(",")})", null).use { c ->
                while (c.moveToNext()) {
                    val name = c.getString(1)
                    val g = groups.getOrPut(canonicalStreet(name) to c.getLong(3)) { StreetGroup(name, c.getLong(3)) }
                    g.ids += c.getLong(0)
                    g.pts += Triple(c.getLong(4) / E6, c.getLong(5) / E6, c.getLong(2))
                }
            }
        }

        val seenPlaces = HashSet<Long>()
        fun addPlace(id: Long, kind: String, name: String, cat: String, locId: Long, adminId: Long,
                     lat: Double, lon: Double, fromCategory: Boolean) {
            if (!seenPlaces.add(id)) return
            val km = dist(lat, lon)
            val near = !hasBias || km <= NEAR_KM
            val exact = normalize(name) == queryName
            val address = listOfNotNull(label(locId), label(adminId)).joinToString(", ")
            val (tier, sub) = when {
                wholeCategory && kind == "l" -> 4 to (LOCALITY_WEIGHT[cat] ?: 5)
                wholeCategory && cat in category!!.first -> 1 to (if (near) 0 else 2)
                wholeCategory -> (if (near) 1 else 3) to 1
                kind == "l" && q.number == null -> (if (exact) 0 else 1) to (LOCALITY_WEIGHT[cat] ?: 5)
                kind == "l" -> 4 to (LOCALITY_WEIGHT[cat] ?: 5)
                q.number != null -> 5 to 0
                // Category search ("gomeria", "nafta"): nearest first, whatever the exact name.
                category != null && near -> 1 to 2
                // A nearby POI competes with localities (a village weighs 2): "ypf" near you beats
                // a far-away "Barrio YPF"; a city/town of that name still comes first.
                near -> (if (exact) 0 else 1) to 2
                fromCategory -> 3 to 0
                else -> (if (exact) 2 else 3) to 0
            }
            ranked += Ranked(tier, sub, km, SearchResult(
                name = name, address = address, location = GeoPoint(lat, lon),
                type = if (kind == "l") cat else cat.substringAfter('='),
            ), stationId = id.takeIf { cat == "amenity=fuel" || cat == "shop=fuel" })
        }

        for (chunk in placeDocs.chunked(500)) {
            d.rawQuery("SELECT id, kind, name, cat, locality_id, admin_id, lat, lon FROM place WHERE id IN (${chunk.joinToString(",") { (it / 4).toString() }})", null).use { c ->
                while (c.moveToNext()) {
                    addPlace(c.getLong(0), c.getString(1), c.getString(2), c.getString(3), c.getLong(4),
                        c.getLong(5), c.getLong(6) / E6, c.getLong(7) / E6, fromCategory = false)
                }
            }
        }

        if (category != null) {
            val (cats, rest) = category
            val filter = rest + q.areaTokens
            data class Cand(val id: Long, val name: String, val cat: String, val locId: Long, val adminId: Long,
                            val lat: Double, val lon: Double, val km: Double)
            val cands = mutableListOf<Cand>()
            d.rawQuery("SELECT id, name, cat, locality_id, admin_id, lat, lon FROM place WHERE kind='p' AND cat IN (${cats.joinToString(",") { "?" }})",
                cats.toTypedArray()).use { c ->
                while (c.moveToNext()) {
                    val lat = c.getLong(5) / E6; val lon = c.getLong(6) / E6
                    cands += Cand(c.getLong(0), c.getString(1), c.getString(2), c.getLong(3), c.getLong(4), lat, lon, dist(lat, lon))
                }
            }
            var added = 0
            for (cand in cands.sortedBy { it.km }) {
                if (added >= limit * 2) break
                if (filter.isNotEmpty()) {
                    val words = normalize(listOfNotNull(cand.name, label(cand.locId), label(cand.adminId)).joinToString(" "))
                        .split(' ')
                    if (!filter.all { t -> words.any { it.startsWith(t) } }) continue
                }
                addPlace(cand.id, "p", cand.name, cand.cat, cand.locId, cand.adminId, cand.lat, cand.lon, fromCategory = true)
                added++
            }
        }

        val num = q.number
        // House-number resolution costs a few queries per street, so only do it for the nearest groups.
        val numberGroups = if (num != null) {
            groups.values.sortedBy { g -> g.pts.minOf { dist(it.first, it.second) } }.take(MAX_NUMBER_GROUPS).toSet()
        } else emptySet()
        for (g in groups.values) {
            if (num != null && g !in numberGroups) continue
            val pos = if (num != null) resolveNumber(d, g.ids, num) else null
            val (lat, lon, locId) = if (pos != null) {
                val nearestLoc = g.pts.minByOrNull { haversineKm(pos.lat, pos.lon, it.first, it.second) }?.third ?: 0L
                Triple(pos.lat, pos.lon, nearestLoc)
            } else {
                g.pts.minByOrNull { dist(it.first, it.second) }!!
            }
            val tier = when {
                num == null -> 2
                pos == null -> 4
                pos.exact -> 0
                else -> 1
            }
            val shownNumber = pos?.number ?: num
            ranked += Ranked(tier, nameMatch(g.name, q.nameTokens), dist(lat, lon), SearchResult(
                name = if (shownNumber != null) "${g.name} $shownNumber" else g.name,
                address = listOfNotNull(label(locId), label(g.adminId)).joinToString(", "),
                location = GeoPoint(lat, lon),
                type = when {
                    num == null -> "street"
                    pos == null -> "street (number not found)"
                    pos.exact -> "address"
                    else -> "address (approx.)"
                },
            ))
        }

        // Same name + area is a duplicate only when it is also the same spot: two "YPF" stations in
        // the same barrio are both kept.
        return ranked.sortedWith(compareBy<Ranked>({ it.tier }, { it.sub }, { it.distKm }))
            .distinctBy { Triple(it.result.name, it.result.address, cellKey(it.result.location)) }
            .take(limit)
            .let { withStreets(d, it) }
    }

    /** The results, with the street of the petrol stations among them. */
    private fun withStreets(d: SQLiteDatabase, ranked: List<Ranked>): List<SearchResult> {
        val ids = ranked.mapNotNull { it.stationId }
        if (ids.isEmpty() || !hasFuelTable(d)) return ranked.map { it.result }
        val streets = HashMap<Long, String>()
        d.rawQuery("SELECT place_id, street FROM fuel WHERE street <> '' AND place_id IN (${ids.joinToString(",")})", null).use { c ->
            while (c.moveToNext()) streets[c.getLong(0)] = c.getString(1)
        }
        return ranked.map { r ->
            val street = r.stationId?.let { streets[it] }
            if (street != null) r.result.copy(street = street) else r.result
        }
    }

    /** Indexes built before the stations had their street and brand don't have the table. */
    internal fun hasFuelTable(d: SQLiteDatabase): Boolean =
        d.rawQuery("SELECT 1 FROM sqlite_master WHERE type='table' AND name='fuel'", null).use { it.moveToFirst() }

    // ── Extra places (unverified) ─────────────────────────────────────────────────────────────

    /** Places missing from OpenStreetMap, nearest first; [mergeResults] puts them last. Empty when
     *  the installed index has none. */
    suspend fun searchExtra(query: String, biasLat: Double?, biasLng: Double?, limit: Int = 4): List<SearchResult> =
        withContext(Dispatchers.IO) {
            val d = open() ?: return@withContext emptyList()
            val t0 = System.currentTimeMillis()
            runCatching { searchExtraIn(d, parse(query), biasLat, biasLng, limit) }
                .onSuccess { r -> DebugLog.i(TAG) { "'$query' -> ${r.size} unverified in ${System.currentTimeMillis() - t0} ms" } }
                .getOrElse { e -> DebugLog.e(TAG, { "extra search failed: ${e.message}" }, e); emptyList() }
        }

    internal fun searchExtraIn(d: SQLiteDatabase, q: ParsedQuery, biasLat: Double?, biasLng: Double?, limit: Int): List<SearchResult> {
        val version = d.rawQuery("SELECT value FROM meta WHERE key='extra_version'", null)
            .use { if (it.moveToFirst()) it.getString(0) else null }
        if (version != EXTRA_VERSION) return emptyList()
        // A number at the end is part of the name here ("Bar 1810"): there are no addresses to find.
        val tokens = q.nameTokens + listOfNotNull(q.number?.toString())
        if (tokens.isEmpty()) return emptyList()

        fun match(name: List<String>, area: List<String>): List<Long> =
            d.rawQuery("SELECT docid FROM extra_search WHERE extra_search MATCH ? LIMIT $FTS_LIMIT", arrayOf(ftsExpr(name, area)))
                .use { c -> buildList { while (c.moveToNext()) add(c.getLong(0)) } }

        var nameTokens = tokens
        var areaTokens = q.areaTokens
        var ids = match(nameTokens, areaTokens)
        if (ids.isEmpty() && !q.hasComma) {
            for (k in tokens.size - 1 downTo 1) {
                ids = match(tokens.take(k), tokens.drop(k))
                if (ids.isNotEmpty()) { nameTokens = tokens.take(k); areaTokens = tokens.drop(k); break }
            }
        }
        val category = if (q.number == null) matchCategory(q.nameTokens) else null
        if (category != null && category.second.isEmpty() && category.first.any { it in EMERGENCY }) return emptyList()

        val hasBias = biasLat != null && biasLng != null
        val typed = nameTokens.joinToString(" ")
        val found = LinkedHashMap<Long, Ranked>()
        fun read(where: String, args: Array<String>?, areaWords: List<String>, byCategory: Boolean) {
            d.rawQuery("SELECT e.id, e.name, e.cat, l.text, a.text, e.lat, e.lon FROM extra e " +
                "LEFT JOIN label l ON l.id = e.locality_id LEFT JOIN label a ON a.id = e.admin_id WHERE $where", args).use { c ->
                while (c.moveToNext()) {
                    val name = c.getString(1)
                    val address = listOfNotNull(c.getString(3), c.getString(4)).filter { it.isNotEmpty() }.joinToString(", ")
                    val words = normalize(name).split(' ')
                    if (byCategory && areaWords.isNotEmpty()) {
                        val all = words + normalize(address).split(' ')
                        if (!areaWords.all { t -> all.any { it.startsWith(t) } }) continue
                    }
                    val lat = c.getLong(5) / E6; val lon = c.getLong(6) / E6
                    val km = if (biasLat != null && biasLng != null) haversineKm(biasLat, biasLng, lat, lon) else 0.0
                    val exact = words.joinToString(" ") == typed || words.dropWhile { it in ARTICLES }.joinToString(" ") == typed
                    // Far away, a loose match is noise: it has to be the place asked for.
                    val asked = (exact && category == null) || areaWords.isNotEmpty() || (nameTokens.size > 1 && nameTokens.all { it in words })
                    if (hasBias && km > NEAR_KM && !asked) continue
                    // By category the nearest goes first, whatever it is called.
                    val tier = if (!hasBias || km <= NEAR_KM) (if (exact && category == null) 0 else 1) else 2
                    found.putIfAbsent(c.getLong(0), Ranked(tier, 0, km, SearchResult(
                        name = name, address = address, location = GeoPoint(lat, lon),
                        type = c.getString(2).substringAfter('='), unverified = true,
                    )))
                }
            }
        }
        for (chunk in ids.chunked(500)) read("e.id IN (${chunk.joinToString(",")})", null, areaTokens, byCategory = false)
        category?.let { (cats, rest) ->
            read("e.cat IN (${cats.joinToString(",") { "?" }})", cats.toTypedArray(), rest + q.areaTokens, byCategory = true)
        }
        return found.values.sortedWith(compareBy<Ranked>({ it.tier }, { it.distKm })).take(limit).map { it.result }
    }

    /**
     * What the search screen lists: the offline index, then the online hits that are not the same
     * place (same name within 300 m, or anything within 30 m), then the unverified ones that neither
     * of them has. These come last and have their own room, or ten "Hotel" would always hide them.
     */
    internal fun mergeResults(offline: List<SearchResult>, online: List<SearchResult>, extra: List<SearchResult>): List<SearchResult> {
        val out = offline.toMutableList()
        for (r in online) {
            val dup = out.any { o ->
                val m = GeoPoint.distMeters(o.location, r.location)
                m < 30 || (m < 300 && normalize(o.name) == normalize(r.name))
            }
            if (!dup) out += r
        }
        val known = out.take(MAX_RESULTS)
        return known + extra.filter { e ->
            known.none { GeoPoint.distMeters(it.location, e.location) < 300 && sameName(normalize(it.name), normalize(e.name)) }
        }
    }

    private fun sameName(a: String, b: String): Boolean =
        a == b || (minOf(a.length, b.length) >= 5 && (a in b || b in a))

    /**
     * How well a street name matches what was typed: 0 = the whole name ("gobernador ugarte" →
     * Gobernador Ugarte), 1 = every typed word is a whole word of it ("ugarte" → Manuel Ugarte),
     * 2 = only as a prefix ("ugarte" → Ugarteche). Ranks before distance, so typing the full street
     * name and number finds that street even when another one with the same number is nearer.
     */
    internal fun nameMatch(streetName: String, tokens: List<String>): Int {
        val canon = canonicalStreet(streetName)
        if (canon == tokens.joinToString(" ")) return 0
        val words = canon.split(' ').toSet()
        return if (tokens.all { it in words }) 1 else 2
    }

    private fun cellKey(p: GeoPoint) = Math.round(p.lat * 500) to Math.round(p.lng * 500)   // ~200 m

    // ── Reverse geocoding (map pick) ─────────────────────────────────────────────────────────────

    /**
     * Best label for an arbitrary map point: a POI within ~40 m, else the nearest numbered address
     * within ~120 m ("Calle 1234"), else the nearest street. The address line is "Localidad, Partido,
     * Provincia". Returns null when there is no index or nothing is near.
     */
    suspend fun reverse(lat: Double, lon: Double): SearchResult? = withContext(Dispatchers.IO) {
        val d = open() ?: return@withContext null
        val t0 = System.currentTimeMillis()
        runCatching { reverseIn(d, lat, lon) }
            .onSuccess { DebugLog.i(TAG) { "reverse $lat,$lon -> ${it?.name} in ${System.currentTimeMillis() - t0} ms" } }
            .getOrElse { e -> DebugLog.e(TAG, { "reverse failed: ${e.message}" }, e); null }
    }

    private fun boxArgs(lat: Double, lon: Double, deg: Double): Array<String> {
        val dLon = deg / cos(Math.toRadians(lat)).coerceAtLeast(0.2)
        return arrayOf(((lat - deg) * E6).toLong(), ((lat + deg) * E6).toLong(),
            ((lon - dLon) * E6).toLong(), ((lon + dLon) * E6).toLong()).map { it.toString() }.toTypedArray()
    }

    /** Neighbourhood, town and province of a point [reverse] found in [address]; null without an index. */
    suspend fun areaLine(address: String, lat: Double, lon: Double): String? = withContext(Dispatchers.IO) {
        val d = open() ?: return@withContext null
        // "Locality, Partido, Provincia", as [reverse] writes it.
        val admin = address.split(", ").takeLast(2).joinToString(", ")
        val locality = address.removeSuffix(admin).removeSuffix(", ").ifEmpty { null }
        runCatching { Settlements.area(locality, admin.ifEmpty { null }, settlementsNear(d, lat, lon)).line() }.getOrNull()
    }

    private fun settlementsNear(d: SQLiteDatabase, lat: Double, lon: Double): List<Settlement> =
        d.rawQuery("SELECT p.name, p.cat, l.text, p.lat, p.lon FROM place p LEFT JOIN label l ON l.id = p.admin_id " +
            "WHERE p.kind='l' AND p.lat BETWEEN ? AND ? AND p.lon BETWEEN ? AND ?", boxArgs(lat, lon, 0.12)).use { c ->
            buildList {
                while (c.moveToNext()) add(Settlement(c.getString(0), c.getString(1), c.getString(2)?.ifEmpty { null },
                    haversineKm(lat, lon, c.getLong(3) / E6, c.getLong(4) / E6)))
            }
        }

    private fun reverseIn(d: SQLiteDatabase, lat: Double, lon: Double): SearchResult? {
        fun label(id: Long): String? = if (id <= 0) null else
            d.rawQuery("SELECT text FROM label WHERE id=?", arrayOf(id.toString())).use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            }?.ifEmpty { null }
        fun area(locId: Long, adminId: Long): String {
            val locality = label(locId)
            val a = Settlements.area(locality, label(adminId), settlementsNear(d, lat, lon))
            return listOfNotNull(locality, a.admin).joinToString(", ")
        }
        val here = GeoPoint(lat, lon)

        // 1. A named place right under the pin.
        d.rawQuery("SELECT name, cat, locality_id, admin_id, lat, lon FROM place WHERE kind='p' " +
            "AND lat BETWEEN ? AND ? AND lon BETWEEN ? AND ?", boxArgs(lat, lon, 0.0005)).use { c ->
            var best: SearchResult? = null; var bestKm = 0.04
            while (c.moveToNext()) {
                val km = haversineKm(lat, lon, c.getLong(4) / E6, c.getLong(5) / E6)
                if (km <= bestKm) {
                    bestKm = km
                    best = SearchResult(c.getString(0), area(c.getLong(2), c.getLong(3)), here, c.getString(1).substringAfter('='))
                }
            }
            if (best != null) return best
        }

        // 2. Nearest house number.
        d.rawQuery("SELECT a.number, a.label, a.lat, a.lon, s.name, s.locality_id, s.admin_id FROM addr a " +
            "JOIN street s ON s.id = a.street_id WHERE a.lat BETWEEN ? AND ? AND a.lon BETWEEN ? AND ?",
            boxArgs(lat, lon, 0.0012)).use { c ->
            var best: SearchResult? = null; var bestKm = 0.12
            while (c.moveToNext()) {
                val km = haversineKm(lat, lon, c.getLong(2) / E6, c.getLong(3) / E6)
                if (km <= bestKm) {
                    bestKm = km
                    val number = c.getString(1)?.ifEmpty { null } ?: c.getInt(0).toString()
                    best = SearchResult("${c.getString(4)} $number", area(c.getLong(5), c.getLong(6)), here, "address")
                }
            }
            if (best != null) return best
        }

        // 3. Nearest street (rows are per-locality centroids, so this is only "around here").
        d.rawQuery("SELECT name, locality_id, admin_id, lat, lon FROM street WHERE lat BETWEEN ? AND ? AND lon BETWEEN ? AND ?",
            boxArgs(lat, lon, 0.01)).use { c ->
            var best: SearchResult? = null; var bestKm = Double.MAX_VALUE
            while (c.moveToNext()) {
                val km = haversineKm(lat, lon, c.getLong(3) / E6, c.getLong(4) / E6)
                if (km < bestKm) {
                    bestKm = km
                    best = SearchResult("Near ${c.getString(0)}", area(c.getLong(1), c.getLong(2)), here, "street")
                }
            }
            return best
        }
    }

    private data class NumberHit(val number: Int, val lat: Double, val lon: Double, val exact: Boolean)

    /** House number → position: exact address point, else interpolated along an addr:interpolation
     *  segment, else the closest numbered address within 100. */
    private fun resolveNumber(d: SQLiteDatabase, ids: List<Long>, num: Int): NumberHit? {
        val inList = ids.joinToString(",")
        d.rawQuery("SELECT number, lat, lon FROM addr WHERE street_id IN ($inList) AND number=? LIMIT 1",
            arrayOf(num.toString())).use { c ->
            if (c.moveToFirst()) return NumberHit(num, c.getLong(1) / E6, c.getLong(2) / E6, true)
        }
        // [num] is inlined, not bound: rawQuery binds arguments as TEXT, and min()/max() have no
        // column affinity, so "min(n1, n2) <= '3476'" compared INTEGER < TEXT and never matched.
        d.rawQuery("SELECT n1, n2, lat1, lon1, lat2, lon2 FROM interp WHERE street_id IN ($inList) " +
            "AND min(n1, n2) <= $num AND max(n1, n2) >= $num LIMIT 1", null).use { c ->
            if (c.moveToFirst()) {
                val n1 = c.getInt(0); val n2 = c.getInt(1)
                val f = (num - n1).toDouble() / (n2 - n1)
                val lat = (c.getLong(2) + (c.getLong(4) - c.getLong(2)) * f) / E6
                val lon = (c.getLong(3) + (c.getLong(5) - c.getLong(3)) * f) / E6
                return NumberHit(num, lat, lon, true)
            }
        }
        d.rawQuery("SELECT number, lat, lon FROM addr WHERE street_id IN ($inList) ORDER BY abs(number - $num) LIMIT 1",
            null).use { c ->
            if (c.moveToFirst() && abs(c.getInt(0) - num) <= 100) {
                return NumberHit(c.getInt(0), c.getLong(1) / E6, c.getLong(2) / E6, false)
            }
        }
        return null
    }

    private fun haversineKm(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val dLat = Math.toRadians(lat2 - lat1)
        val dLon = Math.toRadians(lon2 - lon1)
        val a = sin(dLat / 2) * sin(dLat / 2) +
            cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) * sin(dLon / 2) * sin(dLon / 2)
        return 6371.0 * 2 * asin(sqrt(a))
    }
}
