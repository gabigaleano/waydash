#!/usr/bin/env python3
"""
Builds the offline search index (SQLite + FTS4) for one Recon Dash region from an OSM .pbf.

Output schema (read by app/src/main/java/com/recon/dash/search/OfflineSearch.kt — keep in sync):

  meta(key, value)                                   schema_version, region, built
  label(id, text)                                    shared locality / "Partido, Provincia" strings
  street(id, name, locality_id, admin_id, lat, lon)  one row per (canonical street name, locality)
  addr(street_id, number, label, lat, lon)           addr:housenumber points   (WITHOUT ROWID,
  interp(street_id, n1, n2, lat1, lon1, lat2, lon2)  addr:interpolation ends    clustered by street)
  place(id, kind, name, cat, locality_id, admin_id, lat, lon)   kind 'l' locality / 'p' POI
  search  contentless FTS4(name, area); docid = ref_id * 4 + kind (1 street, 2 locality, 3 POI)
          name = normalized name, area = normalized locality + admin names

  lat/lon are INT microdegrees (1e-6). admin = "Partido, Provincia" (OSM admin_level 5 + 4).
  Text normalization (lowercase, no accents, abbreviations expanded) MUST match
  OfflineSearch.normalize() in the app.

Needs (in a venv): osmium, shapely.   Usage:
  python build_search_index.py input.osm.pbf admin-boundaries.osm.pbf out.sqlite region-id
where admin-boundaries.osm.pbf = `osmium tags-filter input.osm.pbf r/boundary=administrative`.
"""
import math
import os
import re
import sqlite3
import sys
import time
import unicodedata
from collections import Counter, defaultdict

import osmium
import shapely.wkb
from shapely import STRtree
from shapely.geometry import Point
from shapely.prepared import prep

SCHEMA_VERSION = "3"
KIND_STREET, KIND_LOCALITY, KIND_POI = 1, 2, 3
SETTLEMENT_KINDS = ("city", "town", "village", "hamlet", "suburb", "neighbourhood", "quarter")
POI_KEYS = ("amenity", "shop", "tourism", "leisure", "historic", "aeroway")
POI_SKIP = {"amenity": {"bench", "waste_basket", "parking_space", "bicycle_parking", "vending_machine",
                        "waste_disposal", "recycling", "telephone", "post_box", "drinking_water",
                        "shelter", "toilets", "atm", "parking_entrance", "hunting_stand"}}
E6 = 1_000_000
GENERIC_NAMES = {"amenity=fuel": "Estación de servicio", "shop=tyres": "Gomería",
                 "shop=motorcycle_repair": "Taller de motos", "amenity=pharmacy": "Farmacia",
                 "amenity=hospital": "Hospital"}

# Abbreviation expansion — identical table in OfflineSearch.kt.
ABBREV = {
    "av": "avenida", "avda": "avenida", "avd": "avenida", "ave": "avenida",
    "bv": "bulevar", "bvd": "bulevar", "blvd": "bulevar", "bvard": "bulevar", "boulevard": "bulevar",
    "gral": "general", "gal": "general", "pte": "presidente", "pres": "presidente",
    "dr": "doctor", "dra": "doctora", "ing": "ingeniero", "cnel": "coronel", "tte": "teniente",
    "cap": "capitan", "sgto": "sargento", "cmte": "comandante", "alte": "almirante",
    "sta": "santa", "sto": "santo", "pje": "pasaje", "psje": "pasaje", "cno": "camino",
    "diag": "diagonal", "prof": "profesor", "mons": "monsenor", "fray": "fray", "pbro": "presbitero",
    "nro": "", "n": "", "no": "", "calle": "calle",
}
# Leading street-type words dropped to form the canonical name used for grouping
# ("Avenida Corrientes", "Av. Corrientes" and "Corrientes" → "corrientes").
STREET_TYPES = {"avenida", "calle", "bulevar", "pasaje", "diagonal", "camino", "costanera"}


def normalize(s: str) -> str:
    s = unicodedata.normalize("NFKD", s or "")
    s = "".join(c for c in s if not unicodedata.combining(c)).lower()
    s = re.sub(r"[^a-z0-9]+", " ", s)
    out = []
    for w in s.split():
        w = ABBREV.get(w, w)
        if w:
            out.append(w)
    return " ".join(out)


def canonical_street(name: str) -> str:
    words = normalize(name).split()
    while len(words) > 1 and words[0] in STREET_TYPES:
        words = words[1:]
    return " ".join(words)


def house_int(s):
    m = re.match(r"\s*(\d{1,6})", s or "")
    return int(m.group(1)) if m else None


# ── Admin areas (partido = admin_level 5, provincia = 4) ─────────────────────
class AdminAreas(osmium.SimpleHandler):
    def __init__(self):
        super().__init__()
        self.wkb = osmium.geom.WKBFactory()
        self.areas = {4: [], 5: []}

    def area(self, a):
        lvl = a.tags.get("admin_level")
        name = a.tags.get("name")
        if not name or lvl not in ("4", "5"):
            return
        try:
            geom = shapely.wkb.loads(self.wkb.create_multipolygon(a), hex=True)
        except Exception:
            return
        self.areas[int(lvl)].append((name, geom))


class AdminLookup:
    def __init__(self, items):
        self.names = [n for n, _ in items]
        self.geoms = [g for _, g in items]
        self.prepared = [prep(g) for g in self.geoms]
        self.tree = STRtree(self.geoms)

    def find(self, lat, lon):
        p = Point(lon, lat)
        for i in self.tree.query(p):
            if self.prepared[i].contains(p):
                return self.names[i]
        return None


# ── Main pass over the extract ───────────────────────────────────────────────
class Pass(osmium.SimpleHandler):
    def __init__(self):
        super().__init__()
        self.settlements = []                # (name, kind, lat, lon)
        self.street_pts = defaultdict(list)  # display name -> [(lat, lon)]
        self.addrs = []                      # (street, number, lat, lon)
        self.addr_no_street = 0
        self.interps = []                    # (street, ref1, ref2, lat1, lon1, lat2, lon2)
        self.pois = []                       # (name, cat, lat, lon)

    def _poi(self, tags, lat, lon):
        # Many fuel stations / chains carry only brand=YPF (no name): index them under the brand;
        # useful unnamed ones (a fuel station, a gomería) get a generic name so category search
        # ("nafta", "gomeria") still finds them.
        name = tags.get("name") or tags.get("brand") or tags.get("operator")
        for k in POI_KEYS:
            v = tags.get(k)
            if v and v not in POI_SKIP.get(k, ()):
                n = name or GENERIC_NAMES.get(f"{k}={v}")
                if n:
                    self.pois.append((n, f"{k}={v}", lat, lon))
                return

    def _addr(self, tags, lat, lon):
        num = tags.get("addr:housenumber")
        if not num:
            return
        street = tags.get("addr:street")
        if not street:
            self.addr_no_street += 1
            return
        self.addrs.append((street, num, lat, lon))

    def node(self, n):
        if not n.location.valid():
            return
        t = n.tags
        if len(t) == 0:
            return
        lat, lon = n.location.lat, n.location.lon
        if t.get("place") in SETTLEMENT_KINDS and t.get("name"):
            self.settlements.append((t["name"], t["place"], lat, lon))
        self._addr(t, lat, lon)
        self._poi(t, lat, lon)

    def way(self, w):
        t = w.tags
        hw = t.get("highway")
        interp = t.get("addr:interpolation")
        has_addr = "addr:housenumber" in t
        has_poi = any(k in t for k in POI_KEYS)
        if not (hw or interp or has_addr or has_poi):
            return
        try:
            nodes = w.nodes
            if len(nodes) < 2:
                return
            a, b = nodes[0].location, nodes[len(nodes) - 1].location
            mid = nodes[len(nodes) // 2].location
            if not (a.valid() and b.valid() and mid.valid()):
                return
        except osmium.InvalidLocationError:
            return
        lat, lon = mid.lat, mid.lon
        name = t.get("name")
        if hw and name and hw not in ("footway", "path", "cycleway", "steps", "track", "service",
                                      "bridleway", "corridor", "platform", "proposed", "construction"):
            self.street_pts[name].append((lat, lon))
        if interp:
            self.interps.append((t.get("addr:street"), nodes[0].ref, nodes[len(nodes) - 1].ref,
                                 a.lat, a.lon, b.lat, b.lon))
        if has_addr:
            self._addr(t, lat, lon)
        if has_poi:
            self._poi(t, lat, lon)


class EndNodeNumbers(osmium.SimpleHandler):
    def __init__(self, wanted):
        super().__init__()
        self.wanted = wanted
        self.found = {}

    def node(self, n):
        if n.id in self.wanted:
            num = n.tags.get("addr:housenumber")
            if num:
                self.found[n.id] = (num, n.tags.get("addr:street"))


class Grid:
    """Nearest-point lookup on a lat/lon grid."""
    def __init__(self, pts, cell=0.05):
        self.cell = cell
        self.g = defaultdict(list)
        for i, (lat, lon) in enumerate(pts):
            self.g[(int(lat // cell), int(lon // cell))].append((lat, lon, i))

    def nearest(self, lat, lon, max_ring=12):
        cy, cx = int(lat // self.cell), int(lon // self.cell)
        best, bd = None, 1e18
        k = math.cos(math.radians(lat))
        for r in range(max_ring + 1):
            for dy in range(-r, r + 1):
                for dx in range(-r, r + 1):
                    if max(abs(dy), abs(dx)) != r:
                        continue
                    for plat, plon, i in self.g.get((cy + dy, cx + dx), ()):
                        d = (plat - lat) ** 2 + ((plon - lon) * k) ** 2
                        if d < bd:
                            bd, best = d, i
            if best is not None and r >= 1:
                return best
        return best


def main(pbf, admin_pbf, out, region):
    t0 = time.time()
    adm = AdminAreas()
    adm.apply_file(admin_pbf, locations=True, idx="flex_mem")
    prov = AdminLookup(adm.areas[4])
    part = AdminLookup(adm.areas[5])
    print(f"admin areas: provincias={len(adm.areas[4])} partidos={len(adm.areas[5])} ({time.time()-t0:.0f}s)")

    h = Pass()
    h.apply_file(pbf, locations=True, idx="flex_mem")
    print(f"settlements={len(h.settlements)} street names={len(h.street_pts)} addrs={len(h.addrs)} "
          f"(no street: {h.addr_no_street}) interps={len(h.interps)} pois={len(h.pois)} ({time.time()-t0:.0f}s)")
    e = EndNodeNumbers({i[1] for i in h.interps} | {i[2] for i in h.interps})
    e.apply_file(pbf)

    # Locality = nearest settlement (town/village/suburb…), admin = "Partido, Provincia".
    grid = Grid([(s[2], s[3]) for s in h.settlements])
    admin_cache = {}

    def admin_of(lat, lon):
        key = (round(lat, 2), round(lon, 2))          # ~1 km cache cell
        if key not in admin_cache:
            p, q = part.find(lat, lon), prov.find(lat, lon)
            admin_cache[key] = ", ".join(x for x in (p, q) if x)
        return admin_cache[key]

    def locality_of(lat, lon):
        j = grid.nearest(lat, lon)
        return h.settlements[j][0] if j is not None else ""

    if os.path.exists(out):
        os.remove(out)
    db = sqlite3.connect(out)
    c = db.cursor()
    c.executescript("""
      PRAGMA page_size=4096; PRAGMA journal_mode=OFF; PRAGMA synchronous=OFF;
      CREATE TABLE meta(key TEXT PRIMARY KEY, value TEXT);
      CREATE TABLE label(id INTEGER PRIMARY KEY, text TEXT);
      CREATE TABLE street(id INTEGER PRIMARY KEY, name TEXT, locality_id INT, admin_id INT, lat INT, lon INT);
      CREATE TABLE addr(street_id INT, number INT, label TEXT, lat INT, lon INT,
                        PRIMARY KEY(street_id, number, lat, lon)) WITHOUT ROWID;
      CREATE TABLE interp(street_id INT, n1 INT, n2 INT, lat1 INT, lon1 INT, lat2 INT, lon2 INT,
                          PRIMARY KEY(street_id, n1, n2, lat1, lon1)) WITHOUT ROWID;
      CREATE TABLE place(id INTEGER PRIMARY KEY, kind TEXT, name TEXT, cat TEXT, locality_id INT, admin_id INT, lat INT, lon INT);
      CREATE VIRTUAL TABLE search USING fts4(content="", name, area);
    """)
    c.executemany("INSERT INTO meta VALUES(?,?)", [
        ("schema_version", SCHEMA_VERSION), ("region", region), ("built", time.strftime("%Y-%m-%d"))])

    # Streets: group segments by (canonical name, locality); display name = most frequent spelling.
    groups = defaultdict(lambda: {"pts": [], "names": Counter()})
    for name, pts in h.street_pts.items():
        canon = canonical_street(name)
        if not canon:
            continue
        for la, lo in pts:
            g = groups[(canon, locality_of(la, lo))]
            g["pts"].append((la, lo))
            g["names"][name] += 1

    street_id = {}
    srows, fts = [], []
    labels = {"": None}

    def lid(text):
        if text not in labels:
            labels[text] = len(labels)
        return labels[text]

    def add_street(key, display, la, lo):
        sid = len(srows) + 1
        street_id[key] = sid
        adm_ = admin_of(la, lo)
        srows.append((sid, display, lid(key[1]), lid(adm_), round(la * E6), round(lo * E6)))
        fts.append((sid * 4 + KIND_STREET, normalize(display), f"{normalize(key[1])} {normalize(adm_)}"))
        return sid

    for key, g in groups.items():
        lat = sum(p[0] for p in g["pts"]) / len(g["pts"])
        lon = sum(p[1] for p in g["pts"]) / len(g["pts"])
        display = max(g["names"].items(), key=lambda kv: (kv[1], len(kv[0])))[0]
        add_street(key, display, lat, lon)
    n_streets = len(srows)

    def sid_for(street, lat, lon):
        key = (canonical_street(street), locality_of(lat, lon))
        if not key[0]:
            return None
        return street_id.get(key) or add_street(key, street, lat, lon)

    arows = []
    for s, num, la, lo in h.addrs:
        n = house_int(num)
        sid = sid_for(s, la, lo)
        if n is not None and sid:
            arows.append((sid, n, num if str(n) != num else "", round(la * E6), round(lo * E6)))

    irows = []
    for street, r1, r2, la1, lo1, la2, lo2 in h.interps:
        a, b = e.found.get(r1), e.found.get(r2)
        if not a or not b:
            continue
        n1, n2 = house_int(a[0]), house_int(b[0])
        st = street or a[1] or b[1]
        if n1 is None or n2 is None or n1 == n2 or not st:
            continue
        sid = sid_for(st, (la1 + la2) / 2, (lo1 + lo2) / 2)
        if sid:
            irows.append((sid, n1, n2, round(la1 * E6), round(lo1 * E6), round(la2 * E6), round(lo2 * E6)))

    prow = []
    for name, kind, la, lo in h.settlements:
        pid = len(prow) + 1
        adm_ = admin_of(la, lo)
        prow.append((pid, "l", name, kind, None, lid(adm_), round(la * E6), round(lo * E6)))
        fts.append((pid * 4 + KIND_LOCALITY, normalize(name), normalize(adm_)))
    for name, cat, la, lo in h.pois:
        pid = len(prow) + 1
        loc = locality_of(la, lo)
        adm_ = admin_of(la, lo)
        prow.append((pid, "p", name, cat, lid(loc), lid(adm_), round(la * E6), round(lo * E6)))
        fts.append((pid * 4 + KIND_POI, normalize(name), f"{normalize(loc)} {normalize(adm_)}"))

    c.executemany("INSERT INTO label VALUES(?,?)", [(i, t) for t, i in labels.items() if i is not None])
    c.executemany("INSERT INTO street VALUES(?,?,?,?,?,?)", srows)
    c.executemany("INSERT OR IGNORE INTO addr VALUES(?,?,?,?,?)", sorted(arows))
    c.executemany("INSERT OR IGNORE INTO interp VALUES(?,?,?,?,?,?,?)", sorted(irows))
    c.executemany("INSERT INTO place VALUES(?,?,?,?,?,?,?,?)", prow)
    c.executemany("INSERT INTO search(docid, name, area) VALUES(?,?,?)", fts)
    c.execute("INSERT INTO search(search) VALUES('optimize')")
    db.commit()
    db.execute("VACUUM")
    db.close()
    print(f"streets={n_streets} (+{len(srows) - n_streets} from addr tags) addrs={len(arows)} "
          f"interps={len(irows)} places={len(prow)} admin cells={len(admin_cache)}")
    print(f"size_mb={os.path.getsize(out) / 1e6:.1f} total {time.time()-t0:.0f}s")


if __name__ == "__main__":
    main(sys.argv[1], sys.argv[2], sys.argv[3], sys.argv[4] if len(sys.argv) > 4 else "region")
