#!/usr/bin/env python3
"""
Position and duplicate checks for Overture places, against the offline search index
(schema in build_search_index.py; open it read-only).

  geo = Index(conn, normalize, canonical_street)     # the two functions of build_search_index
  geo.address_distance(lat, lon, freeform, locality=None) -> metres or None
  geo.town_distance(lat, lon, locality)     -> km or None
  geo.is_osm_duplicate(name, lat, lon, cat=None) -> bool     # cat: "key=value", as in the place table
  repeats(places, normalize)                -> indexes of places to drop

lat/lon are degrees. None always means "cannot tell", never "wrong".
"""
import bisect
import difflib
import math
import re
from collections import defaultdict

# Beyond these a place is taken as badly positioned.
# 500 m: a rural or long avenue number can easily be a few hundred metres off in OSM.
ADDRESS_MAX_M = 500
# 50 km: lakes, hills, farms and estates are listed under the town that serves them.
TOWN_MAX_KM = 50
NEARBY_NAME_KM = 25         # how far to look for a longer or shorter spelling of the town
OUTSIDE_TOWN_M = 3000       # an address match this far from the declared town may be the next town's
DUPLICATE_M = 300           # equal names
# Looser matches only this close: farther off they are mostly neighbours sharing a mall or street name.
LOOSE_DUPLICATE_M = 100

SEARCH_DEG = 0.09           # about 10 km of latitude
NEAR_NUMBER = 20            # a neighbouring door is good enough to judge a few hundred metres
STREET_WORDS = {"avenida", "calle", "bulevar", "pasaje", "diagonal", "camino", "costanera"}
# Only these can prove a place is far from its town; small names repeat and are often missing.
REAL_TOWNS = {"city", "town", "village"}
CABA = "ciudad autonoma de buenos aires"
# normalize() turns "Cap Fed" into "capitan fed" and "C.A.B.A." into "c a b a".
CABA_NAMES = re.compile(r"(caba|c a b a|(capital|capitan) fed.*|ciudad (autonoma )?de buenos aires|"
                        r"ciudad autonoma|city of buenos aires)$")
TOWN_ALIASES = {"bariloche": "san carlos de bariloche"}
# Towns named after a date are written both ways ("25 de Mayo" / "Veinticinco de Mayo").
DATE_WORDS = re.compile(r"\b(veinticinco|nueve)(?= de )")
DATE_NUMBERS = {"veinticinco": "25", "nueve": "9"}
# Words often added to or left out of a street or town name: "General Jose Maria Paz" is "General Paz".
TITLES = set("""general doctor doctora presidente coronel teniente capitan sargento comandante almirante
  ingeniero profesor intendente gobernador brigadier mayor de del la las los el y""".split())

# Words that say what a place is, not which one it is. Short on purpose: brands must not get in.
TYPE_WORDS = set("""hotel hostel hosteria cabanas apart posada camping complejo residencial farmacia
  kiosco supermercado autoservicio almacen mercado restaurante bar cafe cafeteria parrilla pizzeria
  heladeria panaderia carniceria verduleria ferreteria libreria optica peluqueria taller gomeria
  estacion banco escuela colegio instituto jardin club iglesia capilla plaza museo hospital clinica
  sanatorio consultorio veterinaria agroveterinaria laboratorio automotores""".split())
SYNONYMS = {"kiosko": "kiosco", "maxikiosco": "kiosco", "restaurant": "restaurante", "resto": "restaurante", "parroquia": "iglesia"}
FILLER = {"de", "del", "la", "las", "el", "los", "y", "e", "s", "servicio", "centro", "motos"}


def metres(lat1, lon1, lat2, lon2):
    return math.hypot(lat2 - lat1, (lon2 - lon1) * math.cos(math.radians(lat1))) * 111320


def key_words(name):
    words = set(name.split())
    return words - TITLES or words


def date_digits(name):
    return DATE_WORDS.sub(lambda m: DATE_NUMBERS[m[1]], name)


def related(a, b):
    """One name may be a longer or shorter way of writing the other. Only ever used to spare a place."""
    a, b = key_words(a), key_words(b)
    return a <= b or b <= a


# ── Names ────────────────────────────────────────────────────────────────────
class Name:
    """A normalized name split once, because each one is compared many times."""
    __slots__ = ("full", "plain", "types", "core", "numbers")

    def __init__(self, full):
        self.full = full
        words = [SYNONYMS.get(w, w) for w in full.split()]
        self.types = frozenset(w for w in words if w in TYPE_WORDS)
        self.core = " ".join(w for w in words if w not in TYPE_WORDS and w not in FILLER)
        self.plain = " ".join(w for w in words if w not in FILLER)
        self.numbers = sorted(w for w in words if w.isdigit())


def _similar(a, b):
    # The two cheap tests are upper bounds of ratio(), which is slow.
    if 2 * min(len(a), len(b)) < 0.8 * (len(a) + len(b)):
        return False
    m = difflib.SequenceMatcher(None, a, b, autojunk=False)
    return m.quick_ratio() >= 0.8 and m.ratio() >= 0.8


def _contains(a, b):
    """Whole words only, at least 5 letters."""
    short, long_ = sorted((a, b), key=len)
    return len(short.replace(" ", "")) >= 5 and f" {short} " in f" {long_} "


def same_name(a, b):
    if a.full == b.full:
        return bool(a.full)
    # A hotel and a pharmacy called after the same street are two places.
    if a.types and b.types and not a.types & b.types:
        return False
    if a.numbers != b.numbers:          # "Escuela 12" is not "Escuela 15"
        return False
    if not a.core or not b.core:        # "Farmacia" alone must not swallow every named one
        return a.core == b.core and a.types == b.types
    # "Banco Nacion" is inside "Banco de la Nacion Argentina" once "de la" is ignored.
    if _contains(a.plain, b.plain):
        return True
    # "Hotel Los Andes" / "Los Andes Apart Hotel". Only equal cores: a core that is merely contained
    # is often a town or province ("Banco Santa Fe" / "Peatonal Santa Fe").
    if a.core == b.core and len(a.core.replace(" ", "")) >= 5:
        return True
    # "Farmacia San Juan" / "Farmacia San Jose" are only close because of the generic word.
    # Not for tiny names: "Cleo" and "CEO" are one letter apart.
    return (min(len(a.core), len(b.core)) >= 5
            and _similar(a.full, b.full) and _similar(a.core, b.core))


def same_business(a, b):
    """"Bristol Hotel Buenos Aires" / "Hotel Bristol": one core inside the other. Only for places of
    one kind, even at one spot, since a core is often a town too ("Optica La Plata" / "Hotel La Plata")."""
    if a.types and b.types and not a.types & b.types or a.numbers != b.numbers:
        return False
    return bool(a.core and b.core) and _contains(a.core, b.core)


class Grid:
    """Names by position. A cell is over 300 m wide down to Ushuaia, so 3x3 cells are enough."""
    CELL = 0.005

    def __init__(self):
        self.cells = defaultdict(list)

    def add(self, name, lat, lon, cat=None):
        self.cells[int(lat // self.CELL), int(lon // self.CELL)].append((name, lat, lon, cat))

    def has_same(self, name, lat, lon, cat=None):
        cy, cx = int(lat // self.CELL), int(lon // self.CELL)
        for y in (cy - 1, cy, cy + 1):
            for x in (cx - 1, cx, cx + 1):
                for other, la, lo, kind in self.cells.get((y, x), ()):
                    limit = DUPLICATE_M if name.full == other.full else LOOSE_DUPLICATE_M
                    d = metres(lat, lon, la, lo)
                    if d <= limit and (same_name(name, other) or same_business(name, other) and (
                            name.types & other.types or cat and cat == kind)):
                        return True
        return False


def repeats(places, normalize):
    """
    Indexes of places (dicts with name, lat, lon, confidence) that repeat a surer one nearby.
    Run it last, on the survivors of the other checks: otherwise a badly placed copy and the good
    copy it repeats are both lost.
    """
    grid, drop = Grid(), set()
    order = sorted(range(len(places)),
                   key=lambda i: (-places[i]["confidence"], str(places[i].get("id", "")), i))
    for i in order:
        p = places[i]
        name = Name(normalize(p["name"]))
        if grid.has_same(name, p["lat"], p["lon"], p.get("cat")):
            drop.add(i)
        else:
            grid.add(name, p["lat"], p["lon"], p.get("cat"))
    return drop


# ── Index ────────────────────────────────────────────────────────────────────
class Index:
    def __init__(self, conn, normalize, canonical_street):
        self.conn = conn
        self.normalize = normalize
        self.canonical_street = canonical_street
        self._streets = None
        self._street_words = None
        self._towns = None
        self._osm = None

    # Each table is read only if its check is used.
    def _load_streets(self):
        self._streets = defaultdict(list)
        self._street_words = defaultdict(list)     # word -> [(lat, lon, id, canonical name)]
        canon = {}
        for sid, name, lat, lon in self.conn.execute("select id, name, lat, lon from street"):
            if name not in canon:
                canon[name] = self.canonical_street(name)
            row = (lat / 1e6, lon / 1e6, sid)
            self._streets[canon[name]].append(row)
            for word in key_words(canon[name]):
                self._street_words[word].append(row + (canon[name],))
        for rows in list(self._streets.values()) + list(self._street_words.values()):
            rows.sort()

    def _load_towns(self):
        self._towns = defaultdict(list)      # name -> [(lat, lon, cat)]
        self._admins = defaultdict(set)      # 0.1 degree cell -> partido and province names
        self._local = defaultdict(list)      # 0.1 degree cell -> [(lat, lon, name)]
        for name, cat, lat, lon, admin in self.conn.execute(
                "select p.name, p.cat, p.lat, p.lon, l.text from place p "
                "left join label l on l.id = p.admin_id where p.kind = 'l'"):
            lat, lon = lat / 1e6, lon / 1e6
            town = date_digits(self.normalize(name))
            self._towns[town].append((lat, lon, cat))
            self._local[int(lat // 0.1), int(lon // 0.1)].append((lat, lon, town))
            for part in (admin or "").split(","):
                part = re.sub(r"^(partido de|departamento) ", "", self.normalize(part))
                if part:
                    self._admins[int(lat // 0.1), int(lon // 0.1)].add(part)
                if part == CABA:
                    self._towns[CABA].append((lat, lon, "city"))

    def _load_osm(self):
        self._osm = Grid()
        for name, cat, lat, lon in self.conn.execute("select name, cat, lat, lon from place where kind = 'p'"):
            self._osm.add(Name(self.normalize(name)), lat / 1e6, lon / 1e6, cat)

    def is_osm_duplicate(self, name, lat, lon, cat=None):
        if self._osm is None:
            self._load_osm()
        return self._osm.has_same(Name(self.normalize(name)), lat, lon, cat)

    # ── Declared address ─────────────────────────────────────────────────────
    def _candidates(self, freeform):
        """Every (canonical street, number) reading of an address, most literal first."""
        freeform = re.sub(r"(?<=\d)\.(?=\d{3}\b)", "", freeform)     # "1.234"
        parts = [freeform]
        pieces = re.split(r",| - ", freeform)
        if len(pieces) > 1:
            parts += pieces
        for part in parts:
            words = self.normalize(part).split()
            for i, word in enumerate(words):
                m = re.fullmatch(r"(\d{1,5})[a-z]?", word)
                if not m or not int(m[1]):
                    continue
                if i:
                    before = words[:i]
                elif len(words) > 1 and words[1] in STREET_WORDS:
                    before = words[1:]                                # "3101 Av. Corrientes"
                else:
                    continue
                if "km" in before or before[-1] == "km" or before[0] == "ruta":
                    continue                                          # a kilometre is not a door
                street = self.canonical_street(" ".join(before))
                if street and street not in STREET_WORDS:             # "Calle 50 1234"
                    yield street, int(m[1])

    def _on_street(self, sid, number, lat, lon):
        """Distance to that number on one street row: exact, else interpolated, else a close one."""
        rows = self.conn.execute(
            "select number, lat, lon from addr where street_id = ? and number between ? and ?",
            (sid, number - NEAR_NUMBER, number + NEAR_NUMBER)).fetchall()
        def at(a, o):                       # (metres, lat, lon) of a point in microdegrees
            return metres(lat, lon, a / 1e6, o / 1e6), a / 1e6, o / 1e6

        def pick(found, how):
            d, a, o = min(found)
            return d, how, a, o

        found = [at(a, o) for n, a, o in rows if n == number]
        if found:
            return pick(found, "exact")
        for n1, n2, a1, o1, a2, o2 in self.conn.execute(
                "select n1, n2, lat1, lon1, lat2, lon2 from interp where street_id = ?", (sid,)):
            if min(n1, n2) <= number <= max(n1, n2) and n1 != n2:
                t = (number - n1) / (n2 - n1)
                found.append(at(a1 + (a2 - a1) * t, o1 + (o2 - o1) * t))
        if found:
            return pick(found, "interpolated")
        found = [at(a, o) for n, a, o in rows]
        return pick(found, "close number") if found else None

    @staticmethod
    def _near(rows, lat, lon):
        """The rows of a latitude-sorted list inside the search box."""
        dlon = SEARCH_DEG / math.cos(math.radians(lat))
        for i in range(bisect.bisect_left(rows, (lat - SEARCH_DEG,)), len(rows)):
            if rows[i][0] > lat + SEARCH_DEG:
                break
            if abs(rows[i][1] - lon) <= dlon:
                yield rows[i]

    def resolve_address(self, lat, lon, freeform, locality=None):
        """(metres, how it was found) or None."""
        if not freeform:
            return None
        if self._streets is None:
            self._load_streets()
        for street, number in self._candidates(freeform):
            best, unnumbered = None, []
            for slat, slon, sid in self._near(self._streets.get(street, ()), lat, lon):
                hit = self._on_street(sid, number, lat, lon)
                if hit is None:
                    unnumbered.append(metres(lat, lon, slat, slon))
                elif best is None or hit < best:
                    best = hit
            if best is None:
                continue
            if best[0] > ADDRESS_MAX_M:
                best = self._second_look(lat, lon, street, number, best, unnumbered)
            if best and best[0] > ADDRESS_MAX_M and self._outside_town(lat, lon, best, locality):
                return None
            return best and best[:2]
        return None

    def _second_look(self, lat, lon, street, number, best, unnumbered):
        """Before condemning: the right street may be nearer under a longer or shorter name."""
        rows = set()
        for word in key_words(street):
            for slat, slon, sid, other in self._near(self._street_words.get(word, ()), lat, lon):
                if other != street and related(street, other):
                    rows.add((slat, slon, sid))
        for slat, slon, sid in rows:
            hit = self._on_street(sid, number, lat, lon)
            if hit is None:
                unnumbered.append(metres(lat, lon, slat, slon))
            else:
                best = min(best, hit)
        # A nearer street of that name without this number may be the right one: the far
        # match is then probably the namesake in the next town.
        if best[0] > ADDRESS_MAX_M and unnumbered and min(unnumbered) < best[0]:
            return None
        return best

    def _outside_town(self, lat, lon, hit, locality):
        """The match is out of the declared town and the place is not: likely a namesake street."""
        towns = locality and self._towns_named(locality)[1]
        if not towns:
            return False
        of_hit = min(metres(hit[2], hit[3], a, o) for a, o, _ in towns)
        of_place = min(metres(lat, lon, a, o) for a, o, _ in towns)
        return of_hit > OUTSIDE_TOWN_M and of_hit - of_place > hit[0] / 2

    def address_distance(self, lat, lon, freeform, locality=None):
        hit = self.resolve_address(lat, lon, freeform, locality)
        return hit[0] if hit else None

    # ── Declared town ────────────────────────────────────────────────────────
    def _towns_named(self, locality):
        """(name, settlements, whether "capital" was written) for a declared locality."""
        if self._towns is None:
            self._load_towns()
        name = date_digits(self.normalize(locality.split(",")[0]))
        name = re.sub(r"^(ciudad de(?! buenos aires)|partido de) ", "", name)
        capital = name.endswith(" capital")        # "Cordoba Capital" is the city, not the province
        if capital:
            name = name[:-len(" capital")]
        if CABA_NAMES.match(name):
            name = CABA
        name = TOWN_ALIASES.get(name, name)
        return name, self._towns.get(name), capital

    def town_distance(self, lat, lon, locality):
        if not locality:
            return None
        name, towns, capital = self._towns_named(locality)
        nearest = min((metres(lat, lon, a, o) for a, o, _ in towns), default=None) if towns else None
        if nearest is not None and nearest <= TOWN_MAX_KM * 1000:
            return nearest / 1000
        # A partido or province is often written instead of the town: being inside it is fine.
        written = [name] + [short for short, full in TOWN_ALIASES.items() if full == name]
        if not capital and any(self._in_admin(lat, lon, w) for w in written):
            return None
        # "Merlo" is mapped as "Villa de Merlo", "San Bernardo" as "San Bernardo del Tuyu".
        if self._known_locally_as(lat, lon, name):
            return None
        if nearest is None or not any(cat in REAL_TOWNS for _, _, cat in towns):
            return None
        return nearest / 1000

    def _known_locally_as(self, lat, lon, name):
        cy, cx = int(lat // 0.1), int(lon // 0.1)
        dy = math.ceil(NEARBY_NAME_KM / 11.1)                # cells of 0.1 degree
        dx = math.ceil(NEARBY_NAME_KM / 11.1 / math.cos(math.radians(lat)))
        return any(related(name, other) and metres(lat, lon, a, o) <= NEARBY_NAME_KM * 1000
                   for y in range(cy - dy, cy + dy + 1) for x in range(cx - dx, cx + dx + 1)
                   for a, o, other in self._local.get((y, x), ()))

    def _in_admin(self, lat, lon, name):
        """Whether the area around the place belongs to a partido or province of that name."""
        cy, cx = int(lat // 0.1), int(lon // 0.1)
        for ring in range(1, 6):          # open country has settlements far apart
            names = set()
            for y in range(cy - ring, cy + ring + 1):
                for x in range(cx - ring, cx + ring + 1):
                    names |= self._admins.get((y, x), set())
            if names:
                return name in names or "general " + name in names
        return False
