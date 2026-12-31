#!/usr/bin/env python3
"""Fix the petrol stations of an offline search index, in place.

  fix_fuel_stations.py <search.sqlite> <region.osm.pbf> <admin-boundaries.osm.pbf> <surtidor.csv>
                       <overture.jsonl.gz> <report.csv> [--today YYYY-MM-DD]

(surtidor.csv from fetch_fuel_prices.py, the places from fetch_overture_places.py, or "-" to correct no
flag; the pbf can be the extract the index was built from or a newer one: only the stations change. To read
it faster: osmium tags-filter -o fuel.osm.pbf region.osm.pbf nwr/amenity=fuel nwr/shop=fuel w/highway)

  * every amenity=fuel / shop=fuel of the extract is in `place`, also those without a name;
  * a flag is corrected only when the Energy Secretariat AND Overture agree against OpenStreetMap
    (fuel_rules.decide); the other disagreements go to <report.csv>;
  * fuel(place_id INTEGER PRIMARY KEY, brand TEXT, street TEXT, old_name TEXT): one row per station.
    Older apps ignore it. `street` includes the house number when known ("Avenida X 5450");
  * `search` (contentless FTS4, so rebuilt whole) also finds a station by brand, former name and street;
  * meta('fuel_version', '1').

Every other table is left as it was. Running it again on its own output changes nothing.

Needs (in a venv): osmium, shapely.
"""
import argparse
import collections
import csv
import datetime
import gzip
import json
import math
import sqlite3
import time

import osmium

from build_search_index import (E6, KIND_LOCALITY, KIND_POI, KIND_STREET, POI_KEYS, AdminAreas, AdminLookup,
                                Grid, normalize)
from fuel_rules import (CLOSED, ENERGIA_FLAGS, FLAGS, GENERIC, INDEPENDENT, clean_street, decide, describe, flags,
                        fold, is_gas_only_name, one_flag, parse_address, same_street, shown_flag)
from overture_rules import source_ok

FUEL_VERSION = "1"
FUEL_CATS = ("amenity=fuel", "shop=fuel")
NOT_STREETS = {"footway", "path", "cycleway", "steps", "track", "service", "bridleway", "corridor",
               "platform", "proposed", "construction", "pedestrian", "elevator", "raceway"}
MATCH_M = 80          # station to official record
STREET_M = 60         # station to the street it is said to be on
RECENT_DAYS = 730     # a price this old still counts: the case that started this was 20 months old


def metres(lat1, lon1, lat2, lon2):
    k = math.cos(math.radians((lat1 + lat2) / 2))
    return math.hypot((lat2 - lat1) * 111_320, (lon2 - lon1) * 111_320 * k)


def segment_metres(lat, lon, a, b):
    k = math.cos(math.radians(lat)) * 111_320
    ax, ay = (a[1] - lon) * k, (a[0] - lat) * 111_320
    dx, dy = (b[1] - a[1]) * k, (b[0] - a[0]) * 111_320
    t = max(0.0, min(1.0, -(ax * dx + ay * dy) / ((dx * dx + dy * dy) or 1)))
    return math.hypot(ax + t * dx, ay + t * dy)


class Cells:
    """Points on a ~550 m grid, to look around one of them."""

    def __init__(self, items, at):
        self.at, self.g = at, collections.defaultdict(list)
        for item in items:
            lat, lon = at(item)
            self.g[(int(lat * 200), int(lon * 200))].append(item)

    def around(self, lat, lon, radius):
        a, b = int(lat * 200), int(lon * 200)
        found = [(metres(lat, lon, *self.at(x)), n, x)
                 for n, x in enumerate(x for i in (-1, 0, 1) for j in (-1, 0, 1) for x in self.g.get((a + i, b + j), ()))]
        return [(d, x) for d, _, x in sorted(found) if d <= radius]


class Stations(osmium.SimpleHandler):
    """The fuel stations, with the same point for each as build_search_index.Pass."""

    def __init__(self):
        super().__init__()
        self.found = []

    def _add(self, oid, o, lat, lon, ring):
        tags = {t.k: t.v for t in o.tags}
        cat = next((f"{k}={tags[k]}" for k in POI_KEYS if tags.get(k)), None)
        if cat not in FUEL_CATS or CLOSED.search(fold(f"{tags.get('name', '')} {tags.get('brand', '')}")):
            return
        self.found.append({"id": oid, "tags": tags, "cat": cat, "lat": lat, "lon": lon, "ring": ring,
                           "edited": o.timestamp.strftime("%Y-%m-%d")})

    def node(self, n):
        if len(n.tags) and n.location.valid():
            self._add(f"n{n.id}", n, n.location.lat, n.location.lon, [(n.location.lat, n.location.lon)])

    def way(self, w):
        if "amenity" not in w.tags and "shop" not in w.tags:
            return
        pts = [(x.location.lat, x.location.lon) for x in w.nodes if x.location.valid()]
        if len(w.nodes) >= 2 and len(pts) == len(w.nodes):
            self._add(f"w{w.id}", w, *pts[len(pts) // 2], pts)


def reach(station, lat, lon):
    """Metres from a point to the station: its outline, not one node of it."""
    ring = station["ring"]
    if len(ring) == 1:
        return metres(lat, lon, *ring[0])
    centre = (sum(p[0] for p in ring) / len(ring), sum(p[1] for p in ring) / len(ring))
    return min(metres(lat, lon, *centre), *(segment_metres(lat, lon, a, b) for a, b in zip(ring, ring[1:])))


class Streets(osmium.SimpleHandler):
    """Named (or numbered) road segments near any station."""

    def __init__(self, stations):
        super().__init__()
        self.near = collections.defaultdict(list)          # cell -> station indexes
        for i, s in enumerate(stations):
            a, b = int(s["lat"] * 200), int(s["lon"] * 200)
            for dy in (-1, 0, 1):
                for dx in (-1, 0, 1):
                    self.near[(a + dy, b + dx)].append(i)
        self.stations = stations
        self.best = [dict() for _ in stations]             # name -> metres

    def way(self, w):
        t = w.tags
        hw = t.get("highway")
        if not hw or hw in NOT_STREETS:
            return
        name = clean_street(t.get("name"))
        if not name and t.get("ref"):
            name = "Ruta " + t["ref"].split(";")[0]
        if not name:
            return
        pts = [(x.location.lat, x.location.lon) for x in w.nodes if x.location.valid()]
        for a, b in zip(pts, pts[1:]):
            # walk long segments so that a station half way along one is not missed
            steps = int(max(abs(a[0] - b[0]), abs(a[1] - b[1])) / 0.004) + 1
            cells = {(int((a[0] + (b[0] - a[0]) * k / steps) * 200), int((a[1] + (b[1] - a[1]) * k / steps) * 200))
                     for k in range(steps + 1)}
            for i in {i for c in cells for i in self.near.get(c, ())}:
                s = self.stations[i]
                d = min(segment_metres(p[0], p[1], a, b) for p in s["ring"])
                if d <= 120 and d < self.best[i].get(name, 1e9):
                    self.best[i][name] = d


def read_energia(path, today):
    """One record per site, with its latest price date, what it sells and its flag."""
    sites = {}
    with open(path, encoding="utf-8-sig", newline="") as f:
        for r in csv.DictReader(f):
            key = (r["idempresa"], fold(r["direccion"]), fold(r["localidad"]), r["provincia"])
            s = sites.setdefault(key, {"last": "", "products": set(), "address": r["direccion"],
                                       "town": r["localidad"], "company": r["empresa"]})
            s["products"].add(r["producto"])
            if r["fecha_vigencia"] >= s["last"]:
                s["last"], s["brand_text"] = r["fecha_vigencia"], r["empresabandera"]
                s["lat_text"], s["lon_text"] = r["latitud"], r["longitud"]
    out, by_point = [], collections.defaultdict(list)
    since = (today - datetime.timedelta(days=RECENT_DAYS)).isoformat()
    for s in sites.values():
        try:
            s["lat"], s["lon"] = float(s["lat_text"]), float(s["lon_text"])
        except ValueError:
            continue
        if not (-56 < s["lat"] < -21 and -74 < s["lon"] < -53):
            continue
        s["flag"] = ENERGIA_FLAGS.get(s["brand_text"])
        s["recent"] = s["last"][:10] >= since
        by_point[(round(s["lat"], 4), round(s["lon"], 4))].append(s)
    for same in by_point.values():                       # the same point given to several records
        latest = max(same, key=lambda s: s["last"])
        latest["doubt"] = len({s["flag"] for s in same}) > 1
        latest["products"] = set().union(*(s["products"] for s in same))
        out.append(latest)
    return out


def read_overture(path):
    out = []
    with gzip.open(path, "rt", encoding="utf-8") as f:
        for line in f:
            if "gas_station" not in line:
                continue
            p = json.loads(line)
            if p.get("basic_category") not in ("gas_station", "truck_gas_station") or not source_ok(p):
                continue
            flag = one_flag(p.get("name"))
            if flag:
                out.append({"lat": p["lat"], "lon": p["lon"], "flag": flag, "uberall": "Uberall" in p["sources"]})
    return out


def match(stations, official):
    """{station index: official site} for the pairs that are each other's nearest."""
    near_stations = Cells(range(len(stations)), lambda i: (stations[i]["lat"], stations[i]["lon"]))
    near_official = Cells(range(len(official)), lambda j: (official[j]["lat"], official[j]["lon"]))

    def closest(i):
        s = stations[i]
        c = sorted((reach(s, official[j]["lat"], official[j]["lon"]), j)
                   for _, j in near_official.around(s["lat"], s["lon"], 250))
        return c[0][1] if c and c[0][0] <= MATCH_M else None

    nearest = {i: closest(i) for i in range(len(stations))}
    pairs = {}
    for i, j in nearest.items():
        if j is None:
            continue
        e = official[j]
        back = sorted((reach(stations[k], e["lat"], e["lon"]), k)
                      for _, k in near_stations.around(e["lat"], e["lon"], 300))
        if back and back[0][1] == i:
            pairs[i] = e
    return pairs


def street_of(tags, roads, official):
    """(street to show, other street names worth searching)."""
    ordered = sorted(roads.items(), key=lambda kv: kv[1])
    text, number = parse_address(official["address"]) if official else ("", None)
    tagged = clean_street(tags.get("addr:street"))
    house = (tags.get("addr:housenumber") or "").strip()
    by_address = max(((same_street(text, n), -d, n) for n, d in ordered), default=(0, 0, None))
    by_address = by_address[2] if by_address[0] > 0 else None
    if tagged and (house or not (by_address and number)):
        street = tagged
        if not house and number and same_street(text, tagged):
            house = str(number)
    elif by_address:                      # the official street, with its number, over a bare addr:street
        street, house = by_address, str(number) if number else ""
    elif ordered and ordered[0][1] <= STREET_M:
        street, house = ordered[0][0], ""
    else:
        return None, []
    # searched too: the other streets of a corner, and whatever either source calls it
    corner = [n for n, d in ordered if d <= min(STREET_M, ordered[0][1] + 20)]
    others = [n for n in dict.fromkeys([tagged, by_address] + corner) if n and n != street]
    return (f"{street} {house}".strip()), others[:3]


def regenerate_search(db, terms):
    """Rebuild `search` from the tables, as build_search_index does. terms: {place id: (name, area)} extra words."""
    labels = dict(db.execute("SELECT id, text FROM label"))
    text = lambda i: normalize(labels.get(i, ""))
    db.execute("DROP TABLE search")
    db.execute('CREATE VIRTUAL TABLE search USING fts4(content="", name, area)')

    def rows():
        for i, name, loc, adm in db.execute("SELECT id, name, locality_id, admin_id FROM street"):
            yield i * 4 + KIND_STREET, normalize(name), f"{text(loc)} {text(adm)}"
        for i, kind, name, loc, adm in db.execute("SELECT id, kind, name, locality_id, admin_id FROM place"):
            if kind == "l":
                yield i * 4 + KIND_LOCALITY, normalize(name), text(adm)
            else:
                more_name, more_area = terms.get(i, ("", ""))
                yield (i * 4 + KIND_POI, f"{normalize(name)} {more_name}".strip(),
                       f"{text(loc)} {text(adm)}" + (f" {more_area}" if more_area else ""))

    db.executemany("INSERT INTO search(docid, name, area) VALUES(?,?,?)", rows())
    db.execute("INSERT INTO search(search) VALUES('optimize')")


def main():
    ap = argparse.ArgumentParser()
    for a in ("index", "pbf", "admin", "prices", "overture", "report"):
        ap.add_argument(a)
    ap.add_argument("--today", default=datetime.date.today().isoformat())
    args = ap.parse_args()
    t0 = time.time()
    today = datetime.date.fromisoformat(args.today)

    handler = Stations()
    handler.apply_file(args.pbf, locations=True, idx="flex_mem")
    stations = sorted(handler.found, key=lambda s: s["id"])
    streets = Streets(stations)
    streets.apply_file(args.pbf, locations=True, idx="flex_mem")
    official = read_energia(args.prices, today)
    overture = Cells([] if args.overture == "-" else read_overture(args.overture), lambda p: (p["lat"], p["lon"]))
    print(f"stations={len(stations)} official sites={len(official)} ({time.time() - t0:.0f}s)")

    pairs = match(stations, official)
    around = Cells(stations, lambda s: (s["lat"], s["lon"]))

    db = sqlite3.connect(args.index)
    existing = collections.defaultdict(list)          # point -> [(id, name, cat)]
    for i, name, cat, la, lo in db.execute(
            "SELECT id, name, cat, lat, lon FROM place WHERE kind='p' AND cat IN (?,?) ORDER BY id", FUEL_CATS):
        existing[(la, lo)].append((i, name, cat))

    report, out, stats = [], [], collections.Counter()
    for i, s in enumerate(stations):
        tags, e = s["tags"], pairs.get(i)
        flag = shown_flag(tags)
        e_ok = e if e and not e["doubt"] else None
        near_ov = [(reach(s, p["lat"], p["lon"]), p["flag"], p["uberall"])
                   for _, p in overture.around(s["lat"], s["lon"], 150)]
        rivals = e_ok and any(o is not s and shown_flag(o["tags"]) == e_ok["flag"]
                              for _, o in around.around(s["lat"], s["lon"], 150))
        new, why = decide(tags, s["edited"], e_ok, near_ov, rivals)
        if e and e["doubt"] and e["flag"] != flag:
            why = "coordenada oficial repetida con banderas distintas"
        name, brand = describe(tags, e_ok["products"] if e_ok else None)
        old_name, old_flag = tags.get("old_name"), None
        if new and is_gas_only_name(name):
            new, why = None, "solo GNC: no se le pone bandera"
        if new:
            stats["corrected" if flag else "flag filled"] += 1
            old_flag, brand = flag, FLAGS[new][0]
            shown = tags.get("name", "").strip()
            unnamed = shown == GENERIC or fold(shown) in INDEPENDENT       # "Bandera Blanca" is not a name
            if (flag and flags(shown)) or (not shown and name != brand) or unnamed:
                previous_shown, name = name, brand
                if previous_shown != GENERIC:
                    old_name = old_name or previous_shown
            elif flag:
                old_name = old_name or FLAGS[flag][0]
        if (why or new) and e:
            report.append({
                "decision": "corregido" if new else "revisar", "motivo": why or "", "osm": s["id"],
                "lat": s["lat"], "lon": s["lon"], "name": tags.get("name", ""), "brand": tags.get("brand", ""),
                "bandera_oficial": e["brand_text"], "direccion_oficial": e["address"], "localidad": e["town"],
                "ultimo_precio": e["last"][:10], "osm_editado": s["edited"],
                "overture": " ".join(f"{f}@{d:.0f}m{'(uberall)' if u else ''}" for d, f, u in near_ov if d <= 80),
            })
        street, other = street_of(tags, streets.best[i], e_ok)
        out.append({"s": s, "name": name, "brand": brand, "street": street, "other": other,
                    "old_name": old_name, "old_flag": old_flag})

    # A station without a name that doubles another one is left out. Decided from the extract alone, so
    # that a second run keeps the same ones: named first, then by brand or operator, then the bare ones.
    def rank(r):
        t = r["s"]["tags"]
        return 0 if t.get("name") else 1 if t.get("brand") or t.get("operator") else 2

    accepted, points = [], []
    for r in sorted(out, key=rank):                  # stable: by OSM id within each rank
        s, t = r["s"], r["s"]["tags"]
        near = [p for p in points if metres(s["lat"], s["lon"], p["s"]["lat"], p["s"]["lon"]) <= 40]
        twin = rank(r) == 1 and any(p["name"] == r["name"] or (
            p["s"]["tags"].get("name") and shown_flag(p["s"]["tags"]) == shown_flag(t)) for p in near)
        if twin or (rank(r) == 2 and near):
            stats["duplicate skipped"] += 1
            continue
        accepted.append(r)
        points.append(r)

    # ── place rows: keep the id of those already there, add the missing ones ──
    keep, new_rows = [], []
    for r in accepted:
        key = (round(r["s"]["lat"] * E6), round(r["s"]["lon"] * E6))
        rows = existing.get(key)
        if rows:
            r["place_id"] = rows.pop(0)[0]
            keep.append(r)
        else:
            new_rows.append(r)
    stale = [i for rows in existing.values() for i, _, _ in rows]
    accepted = sorted(new_rows, key=lambda r: r["s"]["id"])

    adm = AdminAreas()
    adm.apply_file(args.admin, locations=True, idx="flex_mem")
    province, partido = AdminLookup(adm.areas[4]), AdminLookup(adm.areas[5])
    towns = db.execute("SELECT name, lat, lon FROM place WHERE kind='l' ORDER BY id").fetchall()
    grid = Grid([(la / E6, lo / E6) for _, la, lo in towns])
    labels = {t: i for i, t in db.execute("SELECT id, text FROM label")}

    def lid(value):
        if not value:
            return None
        if value not in labels:
            labels[value] = max(labels.values(), default=0) + 1
            db.execute("INSERT INTO label VALUES(?,?)", (labels[value], value))
        return labels[value]

    for i in stale:
        db.execute("DELETE FROM place WHERE id=?", (i,))
    next_id = (db.execute("SELECT max(id) FROM place").fetchone()[0] or 0) + 1
    for r in accepted:
        la, lo = r["s"]["lat"], r["s"]["lon"]
        j = grid.nearest(la, lo)
        admin = ", ".join(x for x in (partido.find(la, lo), province.find(la, lo)) if x)
        db.execute("INSERT INTO place VALUES(?,?,?,?,?,?,?,?)",
                   (next_id, "p", r["name"], r["s"]["cat"], lid(towns[j][0] if j is not None else ""), lid(admin),
                    round(la * E6), round(lo * E6)))
        r["place_id"] = next_id
        next_id += 1
    stats["added"], stats["removed"] = len(accepted), len(stale)

    db.execute("DROP TABLE IF EXISTS fuel")
    db.execute("CREATE TABLE fuel(place_id INTEGER PRIMARY KEY, brand TEXT, street TEXT, old_name TEXT)")
    terms = {}
    for r in keep + accepted:
        i, tags = r["place_id"], r["s"]["tags"]
        db.execute("UPDATE place SET name=? WHERE id=?", (r["name"], i))
        db.execute("INSERT INTO fuel VALUES(?,?,?,?)", (i, r["brand"], r["street"], r["old_name"]))
        words = [r["brand"], r["old_name"], FLAGS[r["old_flag"]][0] if r["old_flag"] else None,
                 tags.get("old_name")]
        if fold(tags.get("brand")) == "bandera blanca" and not r["brand"]:
            words.append("Bandera Blanca")
        have = set(normalize(r["name"]).split())
        more = []
        for w in normalize(" ".join(x for x in words if x)).split():
            if w not in have:
                have.add(w)
                more.append(w)
        area = normalize(" ".join([r["street"] or ""] + r["other"]))
        terms[i] = (" ".join(more), area)
    regenerate_search(db, terms)
    db.execute("INSERT OR REPLACE INTO meta VALUES('fuel_version',?)", (FUEL_VERSION,))
    db.commit()
    db.execute("VACUUM")
    db.close()

    columns = ["decision", "motivo", "osm", "lat", "lon", "name", "brand", "bandera_oficial", "direccion_oficial",
               "localidad", "ultimo_precio", "osm_editado", "overture"]
    with open(args.report, "w", encoding="utf-8-sig", newline="") as f:
        w = csv.DictWriter(f, columns)
        w.writeheader()
        w.writerows(sorted(report, key=lambda r: (r["decision"], r["motivo"], r["osm"])))
    total = len(keep) + len(accepted)
    streets_known = sum(bool(r["street"]) for r in keep + accepted)
    print(f"fuel rows={total} with street={streets_known} " + " ".join(f"{k}={v}" for k, v in sorted(stats.items())))
    print("review: " + " | ".join(f"{k}: {v}" for k, v in
                                  collections.Counter(r["motivo"] for r in report if r["motivo"]).most_common()))
    print(f"total {time.time() - t0:.0f}s")


if __name__ == "__main__":
    main()
