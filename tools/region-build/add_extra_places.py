#!/usr/bin/env python3
"""Add the reliable Overture Maps places that OpenStreetMap lacks to the offline search index.

  add_extra_places.py <search.sqlite> <overture.jsonl.gz> <admin-boundaries.osm.pbf>

(the places come from fetch_overture_places.py, the boundaries from build_region.sh)

  extra(id, name, cat, locality_id, admin_id, lat, lon)    columns as in `place`
  extra_search   contentless FTS4(name, area); docid = extra.id
  meta('extra_version', '1')

Read by OfflineSearch.searchExtra() in the app, which shows them last and as unverified: about one
in four may be closed, misplaced or gone. They are not in `place` and `search` so that nothing else
(fuel stops, map picks, app versions that cannot mark them) takes them for checked places.

NOT part of build_region.sh yet: a trial. Overture Maps and the sources its places come from are
credited in the app, NOTICE and docs/LEGAL_NOTES.md (update them if a source appears or goes), and
make_manifest.py adds the credit to the manifest. Their license, LICENSES/CDLA-Permissive-2.0.txt, has
to be published next to the search file.

Needs (in a venv): osmium, shapely.
"""
import collections
import gzip
import json
import sqlite3
import sys
import time

from build_search_index import AdminAreas, AdminLookup, E6, Grid, canonical_street, normalize
from overture_geo import ADDRESS_MAX_M, TOWN_MAX_KM, Index, repeats
from overture_rules import is_junk_name, osm_category, source_ok

EXTRA_VERSION = "1"
# Found by name only: "hospital" or "policia" must never answer with a place nobody checked.
BY_NAME_ONLY = {"amenity=hospital", "amenity=clinic", "amenity=police", "amenity=fire_station"}
FUEL_NAME_MIN = 5       # OpenStreetMap stations sharing a name that make it a fuel brand
# "YPF San Cristóbal" filed as a café is the station's café: still a promise of fuel.
FUEL_WORDS = {"ypf", "shell", "axion", "refinor", "petrobras", "esso"}


def fuel_brands(db):
    """Names of petrol stations ("ypf", "shell"): a café or shop called just that is one too."""
    n = collections.Counter(normalize(a) for a, in db.execute("SELECT name FROM place WHERE cat='amenity=fuel'"))
    return {a for a, k in n.items() if k >= FUEL_NAME_MIN}


def pick(rows, db, geo, province):
    """(kept places, how many each step dropped)."""
    drops, kept, brands = collections.Counter(), [], fuel_brands(db)
    for p in rows:
        name, lat, lon = (p.get("name") or "").strip(), p["lat"], p["lon"]
        if not source_ok(p):
            drops["source"] += 1
            continue
        address = (p.get("addresses") or [{}])[0]
        town, nm = address.get("locality"), normalize(name)
        if not nm or is_junk_name(name) or nm == normalize(town or ""):
            drops["name"] += 1
            continue
        cat = osm_category(p)
        if cat is None:
            drops["category"] += 1
            continue
        if (nm in brands and cat != "shop=clothes") or FUEL_WORDS & set(nm.split()):    # Puma also sells clothes
            drops["fuel brand"] += 1
            continue
        if not province.find(lat, lon):
            drops["outside the country"] += 1
            continue
        km = geo.town_distance(lat, lon, town) if town else None
        if km is not None and km > TOWN_MAX_KM:
            drops["far from its town"] += 1
            continue
        if geo.is_osm_duplicate(name, lat, lon, cat):
            drops["already in OpenStreetMap"] += 1
            continue
        m = geo.address_distance(lat, lon, address["freeform"], town) if address.get("freeform") else None
        if m is not None and m > ADDRESS_MAX_M:
            drops["far from its address"] += 1
            continue
        kept.append({"id": p.get("id"), "name": name, "lat": lat, "lon": lon, "confidence": p["confidence"],
                     "cat": cat.replace("amenity=", "overture=") if cat in BY_NAME_ONLY else cat})
    again = repeats(kept, normalize)
    drops["repeated"] = len(again)
    return [p for i, p in enumerate(kept) if i not in again], drops


def write(db, places, province, partido):
    towns = db.execute("SELECT name, lat, lon FROM place WHERE kind='l'").fetchall()
    grid = Grid([(la / E6, lo / E6) for _, la, lo in towns])
    labels = {t: i for i, t in db.execute("SELECT id, text FROM label")}

    def lid(text):
        if not text:
            return None
        if text not in labels:
            labels[text] = max(labels.values(), default=0) + 1
            db.execute("INSERT INTO label VALUES(?,?)", (labels[text], text))
        return labels[text]

    db.executescript("""
      DROP TABLE IF EXISTS extra; DROP TABLE IF EXISTS extra_search;
      CREATE TABLE extra(id INTEGER PRIMARY KEY, name TEXT, cat TEXT, locality_id INT, admin_id INT, lat INT, lon INT);
      CREATE VIRTUAL TABLE extra_search USING fts4(content="", name, area);
    """)
    for i, p in enumerate(sorted(places, key=lambda p: (p["lat"], p["lon"], p["name"])), 1):
        la, lo = p["lat"], p["lon"]
        j = grid.nearest(la, lo)
        town = towns[j][0] if j is not None else ""
        admin = ", ".join(x for x in (partido.find(la, lo), province.find(la, lo)) if x)
        db.execute("INSERT INTO extra VALUES(?,?,?,?,?,?,?)",
                   (i, p["name"], p["cat"], lid(town), lid(admin), round(la * E6), round(lo * E6)))
        db.execute("INSERT INTO extra_search(docid, name, area) VALUES(?,?,?)",
                   (i, normalize(p["name"]), f"{normalize(town)} {normalize(admin)}"))
    db.execute("INSERT INTO extra_search(extra_search) VALUES('optimize')")
    db.execute("INSERT OR REPLACE INTO meta VALUES('extra_version',?)", (EXTRA_VERSION,))
    db.commit()


def main(index, source, admin_pbf):
    t0 = time.time()
    adm = AdminAreas()
    adm.apply_file(admin_pbf, locations=True, idx="flex_mem")
    province, partido = AdminLookup(adm.areas[4]), AdminLookup(adm.areas[5])
    db = sqlite3.connect(index)
    geo = Index(db, normalize, canonical_street)
    with gzip.open(source, "rt", encoding="utf-8") as f:
        places, drops = pick((json.loads(line) for line in f), db, geo, province)
    for step, n in drops.items():
        print(f"  dropped {n:7} {step}")
    write(db, places, province, partido)
    db.close()
    print(f"extra places={len(places)} total {time.time() - t0:.0f}s")


if __name__ == "__main__":
    main(*sys.argv[1:4])
