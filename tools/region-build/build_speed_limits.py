#!/usr/bin/env python3
"""
Adds the speed-limit table to a region's search index (read by
app/src/main/java/com/recon/dash/speed/SpeedLimits.kt — keep both in sync):

  speed_seg(cell INT, lat1 INT, lon1 INT, lat2 INT, lon2 INT, fwd INT, bwd INT, flags INT)
        one row per simplified road segment per grid cell it touches; lat/lon INT microdegrees.
        fwd / bwd = km/h travelling lat1→lat2 / lat2→lat1 (0 = unknown / no entry).
        flags bit 0 = estimated (no maxspeed tag: legal default for the road class, Ley 24.449).
  cell = (floor(lat / 0.01) + 20000) * 100000 + (floor(lon / 0.01) + 20000)  (~1 km grid)
  meta('speed_version', '1')

Which roads:
  - every road with a maxspeed tag (maxspeed, maxspeed:forward/backward, AR:urban/rural/…);
  - untagged motorway/trunk/primary/secondary (+ tertiary/residential/unclassified when urban)
    with an estimated legal limit. Untagged rural minor roads get nothing (110 on a dirt road
    would be misleading).

Urban vs rural (for the estimates) = within a radius of a settlement node (city 6 km, town 3 km,
village / suburb 1.5 km, neighbourhood 0.8 km).

Needs (in a venv): osmium, shapely.   Usage:
  python build_speed_limits.py input.osm.pbf region-search.sqlite
"""
import math
import re
import sqlite3
import sys
import time
from collections import defaultdict

import osmium
from shapely.geometry import LineString

SPEED_VERSION = "1"
E6 = 1_000_000
CELL = 0.01
SIMPLIFY_DEG = 0.00004   # ~4 m: drops collinear nodes, keeps curves

ROADS = {"motorway", "trunk", "primary", "secondary", "tertiary", "unclassified", "residential",
         "living_street", "motorway_link", "trunk_link", "primary_link", "secondary_link",
         "tertiary_link", "service", "road"}
# Ley 24.449 art. 51 (motorcycles = cars). (urban, rural); None = don't guess.
DEFAULTS = {
    "motorway": (130, 130), "trunk": (60, 110), "primary": (60, 110), "secondary": (60, 110),
    "tertiary": (60, None), "unclassified": (40, None), "residential": (40, None),
    "living_street": (20, 20),
}
IMPLICIT = {"ar:urban": 40, "ar:rural": 110, "ar:motorway": 130, "ar:trunk": 120,
            "ar:living_street": 20, "ar:zone30": 30, "ar:zone20": 20}
SETTLEMENT_RADIUS_KM = {"city": 6.0, "town": 3.0, "village": 1.5, "suburb": 1.5,
                        "quarter": 1.0, "neighbourhood": 0.8}


def parse_speed(v):
    if not v:
        return None
    v = v.strip().lower()
    if v in IMPLICIT:
        return IMPLICIT[v]
    m = re.match(r"^(\d{1,3})(\s*km/h)?$", v)
    if m:
        n = int(m.group(1))
        return n if 5 <= n <= 150 else None
    m = re.match(r"^(\d{1,3})\s*mph$", v)
    if m:
        return round(int(m.group(1)) * 1.609)
    return None


class Settlements(osmium.SimpleHandler):
    def __init__(self):
        super().__init__()
        self.pts = []   # (lat, lon, radius_km)

    def node(self, n):
        r = SETTLEMENT_RADIUS_KM.get(n.tags.get("place", ""))
        if r and n.location.valid():
            self.pts.append((n.location.lat, n.location.lon, r))


class UrbanIndex:
    def __init__(self, pts, cell=0.05):
        self.cell = cell
        self.g = defaultdict(list)
        for p in pts:
            self.g[(int(p[0] // cell), int(p[1] // cell))].append(p)

    def urban(self, lat, lon):
        cy, cx = int(lat // self.cell), int(lon // self.cell)
        k = math.cos(math.radians(lat))
        for dy in (-1, 0, 1):
            for dx in (-1, 0, 1):
                for plat, plon, r in self.g.get((cy + dy, cx + dx), ()):
                    d = math.hypot((plat - lat) * 111.0, (plon - lon) * 111.0 * k)
                    if d <= r:
                        return True
        return False


class Roads(osmium.SimpleHandler):
    def __init__(self, urban):
        super().__init__()
        self.urban = urban
        self.rows = []
        self.ways = {"tagged": 0, "estimated": 0}

    def way(self, w):
        t = w.tags
        hw = t.get("highway")
        if hw not in ROADS:
            return
        both = parse_speed(t.get("maxspeed"))
        fwd = parse_speed(t.get("maxspeed:forward")) or both
        bwd = parse_speed(t.get("maxspeed:backward")) or both
        if not (fwd or bwd):
            src = (t.get("maxspeed:type") or t.get("source:maxspeed") or t.get("zone:maxspeed") or "").lower()
            both = IMPLICIT.get(src)
            fwd = bwd = both
        try:
            coords = [(n.location.lon, n.location.lat) for n in w.nodes]
        except osmium.InvalidLocationError:
            return
        if len(coords) < 2:
            return
        estimated = 0
        if not (fwd or bwd):
            base = hw[:-5] if hw.endswith("_link") else hw
            d = DEFAULTS.get(base)
            if not d or hw.endswith("_link"):
                return
            mid = coords[len(coords) // 2]
            lim = d[0] if self.urban.urban(mid[1], mid[0]) else d[1]
            if not lim:
                return
            fwd = bwd = lim
            estimated = 1
        oneway = t.get("oneway")
        if oneway in ("yes", "1", "true") or hw == "motorway" or t.get("junction") == "roundabout":
            bwd = 0
        elif oneway == "-1":
            fwd = 0
        self.ways["estimated" if estimated else "tagged"] += 1
        line = LineString(coords).simplify(SIMPLIFY_DEG, preserve_topology=False)
        pts = list(line.coords)
        for (lo1, la1), (lo2, la2) in zip(pts, pts[1:]):
            cells = set()
            for la in (la1, la2):
                for lo in (lo1, lo2):
                    cells.add((math.floor(la / CELL), math.floor(lo / CELL)))
            # long segments: add the cells along the way too
            steps = int(max(abs(la2 - la1), abs(lo2 - lo1)) / CELL)
            for s in range(1, steps + 1):
                f = s / (steps + 1)
                cells.add((math.floor((la1 + (la2 - la1) * f) / CELL), math.floor((lo1 + (lo2 - lo1) * f) / CELL)))
            for cy, cx in cells:
                self.rows.append(((cy + 20000) * 100000 + (cx + 20000),
                                  round(la1 * E6), round(lo1 * E6), round(la2 * E6), round(lo2 * E6),
                                  fwd or 0, bwd or 0, estimated))


def main(pbf, out):
    t0 = time.time()
    s = Settlements()
    s.apply_file(pbf)
    urban = UrbanIndex(s.pts)
    r = Roads(urban)
    r.apply_file(pbf, locations=True, idx="flex_mem")
    print(f"speed: settlements={len(s.pts)} ways={r.ways} segments={len(r.rows)} ({time.time()-t0:.0f}s)")
    db = sqlite3.connect(out)
    db.executescript("""
      DROP TABLE IF EXISTS speed_seg;
      CREATE TABLE speed_seg(cell INT, lat1 INT, lon1 INT, lat2 INT, lon2 INT, fwd INT, bwd INT, flags INT);
    """)
    r.rows.sort()
    db.executemany("INSERT INTO speed_seg VALUES(?,?,?,?,?,?,?,?)", r.rows)
    db.execute("CREATE INDEX speed_seg_cell ON speed_seg(cell)")
    db.execute("INSERT OR REPLACE INTO meta VALUES('speed_version', ?)", (SPEED_VERSION,))
    db.commit()
    db.execute("VACUUM")
    db.close()
    print(f"speed: done in {time.time()-t0:.0f}s")


if __name__ == "__main__":
    main(sys.argv[1], sys.argv[2])
