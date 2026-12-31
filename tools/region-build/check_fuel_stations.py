#!/usr/bin/env python3
"""Check a search index fix_fuel_stations.py has been through, against the one it started from.

  check_fuel_stations.py <before.sqlite> <after.sqlite> [--kotlin app/.../search/OfflineSearch.kt]

It checks that nothing was lost, that every other table is as it was, that rebuilding `search` without
changes gives the same index, and runs the app's queries (a port of OfflineSearch.searchIn,
FuelStations.load and the named-place step of reverseIn) on both, with their times on this computer.
The cases at the end are the ones this was written for. Exits 1 when a check fails.

Needs (in a venv): osmium, shapely (imported by fix_fuel_stations).
"""
import argparse
import datetime
import math
import os
import re
import shutil
import sqlite3
import sys
import tempfile
import time

from build_search_index import STREET_TYPES, canonical_street, normalize
from fix_fuel_stations import FUEL_CATS, Stations, match, read_energia, regenerate_search
from fuel_rules import PETROL_BRANDS, is_gas_only_name, shown_flag, tagged_gas_only

ARTICLES = {"el", "la", "los", "las"}
LOCALITY_WEIGHT = {"city": 0, "town": 1, "village": 2, "suburb": 3, "quarter": 3, "neighbourhood": 4, "hamlet": 4}
KOTLIN = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "..",
                      "app/src/main/java/com/recon/dash/search/OfflineSearch.kt")
FAILED = []


def check(ok, what):
    print(("ok   " if ok else "FAIL ") + what)
    if not ok:
        FAILED.append(what)


def categories(kotlin):
    """The app's category words, read from its source so they cannot drift."""
    src = open(kotlin, encoding="utf-8").read()
    named = {m[0]: re.findall(r'"([^"]+)"', m[1]) for m in re.findall(r"val (\w+) = listOf\(([^)]*)\)", src)}
    body = src[src.index("val CATEGORIES"):src.index("sortedByDescending")]
    out = []
    for phrase, constant, inline in re.findall(r'"([^"]+)" to (?:([A-Z]+)\b|listOf\(([^)]*)\))', body):
        out.append((phrase, named[constant] if constant else re.findall(r'"([^"]+)"', inline)))
    return sorted(out, key=lambda c: -len(c[0]))


def km(a, b, c, d):
    h = math.sin(math.radians(c - a) / 2) ** 2 + \
        math.cos(math.radians(a)) * math.cos(math.radians(c)) * math.sin(math.radians(d - b) / 2) ** 2
    return 6371.0 * 2 * math.asin(math.sqrt(h))


class App:
    """OfflineSearch.search(query, bias, limit = 10), as the search screen calls it."""

    def __init__(self, db, cats):
        self.db, self.cats = db, cats
        self.labels = dict(db.execute("SELECT id, text FROM label"))

    def label(self, i):
        return self.labels.get(i) or None

    def fts(self, name, area):
        expr = " ".join([f"name:{t}*" for t in name] + [f"area:{t}*" for t in area])
        return [r[0] for r in self.db.execute("SELECT docid FROM search WHERE search MATCH ? LIMIT 8000", (expr,))]

    def category(self, tokens):
        joined = " ".join(tokens)
        for phrase, cats in self.cats:
            if joined == phrase or joined.startswith(phrase + " "):
                return cats, joined[len(phrase):].split()
        if len(joined) >= 4:
            found = [c for p, c in self.cats if p.startswith(joined)]
            if found:
                return found[-1], []
        return None

    def number_tier(self, ids, num):
        marks = ",".join(map(str, ids))
        one = lambda q: self.db.execute(q).fetchone()
        if one(f"SELECT 1 FROM addr WHERE street_id IN ({marks}) AND number={num} LIMIT 1") or \
           one(f"SELECT 1 FROM interp WHERE street_id IN ({marks}) AND min(n1,n2)<={num} AND max(n1,n2)>={num} LIMIT 1"):
            return 0
        r = one(f"SELECT number FROM addr WHERE street_id IN ({marks}) ORDER BY abs(number-{num}) LIMIT 1")
        return 1 if r and abs(r[0] - num) <= 100 else 4

    def search(self, query, bias, limit=10):
        left, _, area = query.partition(",")
        num, m = None, re.search(r"(?:^|\s)(\d{1,5})\s*$", left.strip())
        left = left.strip()
        if m:
            num, left = int(m.group(1)), left[:m.start()]
        tokens = normalize(left).split()
        while len(tokens) > 1 and tokens[0] in ARTICLES:
            tokens = tokens[1:]
        names = [t for t in tokens if t not in STREET_TYPES] or tokens
        areas = normalize(area).split()
        if not names:
            return []
        docs = self.fts(names, areas)
        if not docs and "," not in query and len(names) > 1:
            for k in range(len(names) - 1, 0, -1):
                docs = self.fts(names[:k], names[k:])
                if docs:
                    break
        cat = self.category(names) if num is None else None
        whole = cat is not None and any(p == " ".join(names) for p, _ in self.cats)
        if not docs and cat is None:
            return []
        typed, ranked, seen = " ".join(names), [], set()

        def add(i, kind, name, c, loc, adm, lat, lon, from_category):
            if i in seen:
                return
            seen.add(i)
            lat, lon = lat / 1e6, lon / 1e6
            d = km(*bias, lat, lon)
            near, exact = d <= 30, normalize(name) == typed
            if whole and kind == "l":
                tier = (4, LOCALITY_WEIGHT.get(c, 5))
            elif whole and c in cat[0]:
                tier = (1, 0 if near else 2)
            elif whole:
                tier = (1 if near else 3, 1)
            elif kind == "l" and num is None:
                tier = (0 if exact else 1, LOCALITY_WEIGHT.get(c, 5))
            elif kind == "l":
                tier = (4, LOCALITY_WEIGHT.get(c, 5))
            elif num is not None:
                tier = (5, 0)
            elif cat is not None and near:
                tier = (1, 2)
            elif near:
                tier = (0 if exact else 1, 2)
            elif from_category:
                tier = (3, 0)
            else:
                tier = (2 if exact else 3, 0)
            address = ", ".join(x for x in (self.label(loc), self.label(adm)) if x)
            ranked.append((tier, d, i, name, address, lat, lon))

        columns = "SELECT id, kind, name, cat, locality_id, admin_id, lat, lon FROM place "
        for i in (d // 4 for d in docs if d % 4 != 1):
            add(*self.db.execute(columns + "WHERE id=?", (i,)).fetchone(), False)
        if cat:
            cats, rest = cat
            rows = self.db.execute(columns + f"WHERE kind='p' AND cat IN ({','.join('?' * len(cats))})", cats).fetchall()
            added = 0
            for r in sorted(rows, key=lambda r: km(*bias, r[6] / 1e6, r[7] / 1e6)):
                if added >= limit * 2:
                    break
                if rest + areas:
                    words = normalize(" ".join(x for x in (r[2], self.label(r[4]), self.label(r[5])) if x)).split()
                    if not all(any(w.startswith(t) for w in words) for t in rest + areas):
                        continue
                add(*r, True)
                added += 1
        groups = {}
        for i in (d // 4 for d in docs if d % 4 == 1):
            name, loc, adm, lat, lon = self.db.execute(
                "SELECT name, locality_id, admin_id, lat, lon FROM street WHERE id=?", (i,)).fetchone()
            g = groups.setdefault((canonical_street(name), adm), (name, [], []))
            g[1].append(i)
            g[2].append((lat / 1e6, lon / 1e6, loc))
        nearest = sorted(groups.items(), key=lambda kv: min(km(*bias, p[0], p[1]) for p in kv[1][2]))
        for (canon, adm), (name, ids, pts) in (nearest[:60] if num is not None else nearest):
            p = min(pts, key=lambda p: km(*bias, p[0], p[1]))
            words = set(canon.split())
            match = 0 if canon == typed else 1 if all(t in words for t in names) else 2
            tier = (2 if num is None else self.number_tier(ids, num), match)
            address = ", ".join(x for x in (self.label(p[2]), self.label(adm)) if x)
            ranked.append((tier, km(*bias, p[0], p[1]), None, f"{name} {num}" if num else name, address, p[0], p[1]))
        out, keys = [], set()
        for tier, d, i, name, address, lat, lon in sorted(ranked, key=lambda r: (r[0], r[1])):
            key = (name, address, round(lat * 500), round(lon * 500))
            if key not in keys:
                keys.add(key)
                out.append((i, name, address, d))
            if len(out) == limit:
                break
        return out


def fuel_stops(db):
    """FuelStations.load: the stations offered as stops."""
    rows = db.execute("SELECT name, lat, lon FROM place WHERE cat IN ('amenity=fuel','shop=fuel')").fetchall()
    return [r for r in rows if not is_gas_only_name(r[0])]


def index_terms(db):
    db.execute("CREATE VIRTUAL TABLE temp.terms USING fts4aux(main, search)")
    rows = db.execute("SELECT term, col, documents, occurrences FROM temp.terms ORDER BY 1, 2").fetchall()
    db.execute("DROP TABLE temp.terms")
    return rows


def same_table(a, b, table, where=""):
    columns = [r[1] for r in a.execute(f"PRAGMA table_info({table})")]
    q = f"SELECT * FROM {table} {where} ORDER BY {', '.join(columns)}"
    x, y = a.execute(q), b.execute(q)
    while True:
        i, j = x.fetchmany(20000), y.fetchmany(20000)
        if i != j:
            return False
        if not i:
            return True


def cng_only(old, new, pbf, prices):
    """No station added or renamed by the fix that either source says sells only CNG is offered."""
    handler = Stations()
    handler.apply_file(pbf, locations=True, idx="flex_mem")
    stations = sorted(handler.found, key=lambda s: s["id"])
    pairs = match(stations, read_energia(prices, datetime.date.today()))
    stops = {(r[1], r[2]): r[0] for r in fuel_stops(new)}
    before = {(r[1], r[2]): r[0] for r in old.execute("SELECT name, lat, lon FROM place WHERE cat IN (?,?)", FUEL_CATS)}
    bad, branded, evidence = [], 0, 0
    for i, s in enumerate(stations):
        key = (round(s["lat"] * 1e6), round(s["lon"] * 1e6))
        e = pairs.get(i)
        sells = e["products"] if e and not e["doubt"] else None
        petrol = sells is not None and any(p.startswith("Nafta") for p in sells)
        only = not petrol and (sells == {"GNC"} or tagged_gas_only(s["tags"]))
        if not only:
            continue
        evidence += 1
        name = stops.get(key)
        if name is None or before.get(key) == name:
            continue
        if shown_flag(s["tags"]) in PETROL_BRANDS:
            branded += 1                                    # a petrol brand: offered, as the app always has
        else:
            bad.append((s["id"], name))
    check(not bad, f"{evidence} stations look CNG only; none of the new ones without a petrol brand is a stop {bad[:5]}")
    print(f"     offered although tagged or listed as CNG only, for having a petrol brand: {branded} new")


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("before")
    ap.add_argument("after")
    ap.add_argument("--kotlin", default=KOTLIN)
    ap.add_argument("--stations", help="the .osm.pbf the fix read, to check the CNG-only stations")
    ap.add_argument("--prices", help="the surtidor.csv the fix read, for the same")
    args = ap.parse_args()
    ro = lambda p: sqlite3.connect("file:" + os.path.abspath(p).replace("\\", "/") + "?mode=ro", uri=True)
    old, new = ro(args.before), ro(args.after)

    # ── nothing else changed ──
    tables = lambda d: {r[0] for r in d.execute("SELECT name FROM sqlite_master WHERE type='table'")}
    check(tables(old) <= tables(new), f"no table lost; new: {sorted(tables(new) - tables(old))}")
    virtual = {r[0] for r in old.execute("SELECT name FROM sqlite_master WHERE sql LIKE 'CREATE VIRTUAL%'")}     # their shadow tables are compared
    same = sorted(t for t in tables(old) - virtual if not t.startswith("search") and t not in ("meta", "place", "label", "fuel"))
    changed = [t for t in same if not same_table(old, new, t)]
    check(not changed, f"{len(same)} other tables identical" + (f", but not {changed}" if changed else ""))
    fuel = "cat IN ('amenity=fuel','shop=fuel')"
    check(same_table(old, new, "place", f"WHERE cat IS NULL OR NOT {fuel}"), "every place that is not fuel identical")
    check(set(old.execute("SELECT * FROM label")) <= set(new.execute("SELECT * FROM label")), "labels only added")
    meta = dict(new.execute("SELECT key, value FROM meta"))
    check(all(meta.get(k) == v for k, v in old.execute("SELECT key, value FROM meta") if k != "fuel_version")
          and meta.get("schema_version") == "3" and meta.get("fuel_version") == "1", "meta kept, fuel_version added")

    q = f"SELECT id, lat, lon, cat, locality_id, admin_id, name FROM place WHERE {fuel}"
    was, now = {r[0]: r for r in old.execute(q)}, {r[0]: r for r in new.execute(q)}
    check(all(i in now and now[i][1:6] == r[1:6] for i, r in was.items()),
          f"all {len(was)} old stations still there, same point, locality and category")
    renamed = [(r[6], now[i][6]) for i, r in was.items() if i in now and now[i][6] != r[6]]
    print(f"     stations {len(was)} -> {len(now)}; renamed {len(renamed)}: {sorted(set(renamed))}")
    ids = {r[0] for r in new.execute("SELECT place_id FROM fuel")}
    check(ids == set(now), f"one fuel row per station ({len(ids)})")
    print("     with brand %d, street %d, old_name %d" % new.execute(
        "SELECT count(brand), count(street), count(old_name) FROM fuel").fetchone())
    print(f"     offered as stops: {len(fuel_stops(old))} -> {len(fuel_stops(new))}")

    # ── rebuilding `search` with no extra words gives the original index ──
    with tempfile.TemporaryDirectory() as d:
        copy = shutil.copy(args.before, os.path.join(d, "copy.sqlite"))
        db = sqlite3.connect(copy)
        original = index_terms(db)
        regenerate_search(db, {})
        check(index_terms(db) == original, f"search rebuilt without changes is identical ({len(original)} terms)")
        db.close()

    # ── the app's queries ──
    cats = categories(args.kotlin)
    check(len(cats) > 40, f"{len(cats)} category words read from OfflineSearch.kt")
    apps = App(old, cats), App(new, cats)
    lanus = (-34.718, -58.394)
    streets = dict(new.execute("SELECT place_id, street FROM fuel"))
    results = {}
    for query in ["shell", "axion", "ypf", "shell yrigoyen", "axion yrigoyen", "shell hipolito yrigoyen",
                  "shell av. h yrigoyen", "shell lanus", "shell san martin", "nafta", "nafta lanus",
                  "estacion de servicio", "hipolito yrigoyen", "hipolito yrigoyen 5450", "unicenter", "lanus"]:
        line = []
        for label, app in zip(("before", "after"), apps):
            app.search(query, lanus)                            # once to fill the page cache
            t = time.perf_counter()
            r = app.search(query, lanus)
            ms = (time.perf_counter() - t) * 1000
            results[query, label] = r
            shown = " | ".join(f"{n}{' <' + streets[i] + '>' if label == 'after' and streets.get(i) else ''}"
                               f" {d:.1f}km" for i, n, a, d in r[:4])
            line.append(f"   {label:6} {len(r):2} {ms:5.0f} ms  {shown}")
        print(f"## {query!r}\n" + "\n".join(line))

    # ── the cases ──
    def station(lat, lon, m=40):
        rows = new.execute("SELECT p.id, p.name, f.brand, f.street, f.old_name, p.lat, p.lon FROM place p "
                           "JOIN fuel f ON f.place_id = p.id").fetchall()
        near = sorted((km(lat, lon, r[5] / 1e6, r[6] / 1e6) * 1000, r) for r in rows)
        return near[0][1] if near and near[0][0] <= m else None

    a = station(-34.71792, -58.39352)
    print("     5450:", a)
    check(bool(a) and a[1:3] == ("Shell", "Shell") and a[4] == "Axion" and "5450" in (a[3] or ""),
          "Yrigoyen 5450 is a Shell, formerly Axion, with its street and number")
    for query in ("shell yrigoyen", "axion yrigoyen", "shell hipolito yrigoyen"):
        check(bool(a) and a[0] in [r[0] for r in results[query, "after"]], f"'{query}' finds it")
    b = station(-34.70174, -58.40123, 60)
    print("     J. M. Moreno 690:", b)
    check(bool(b) and b[1:3] == ("Shell", "Shell"), "José María Moreno 690 is there, as a Shell")
    gulf = new.execute("SELECT count(*) FROM place p JOIN fuel f ON f.place_id=p.id "
                       "WHERE p.name='Gulf' AND f.brand<>'Gulf'").fetchone()[0]
    check(gulf == 0, "no station named Gulf turned into another brand")
    lost = [r for r in fuel_stops(new) if is_gas_only_name(r[0])]
    check(not lost, "no name the app takes for CNG only is offered as a stop")
    if args.stations and args.prices:
        cng_only(old, new, args.stations, args.prices)

    def at_point(db, lat, lon):                              # reverseIn, step 1
        rows = db.execute("SELECT name, lat, lon FROM place WHERE kind='p' AND lat BETWEEN ? AND ? AND lon BETWEEN ? AND ?",
                          (int((lat - 0.0005) * 1e6), int((lat + 0.0005) * 1e6),
                           int((lon - 0.0007) * 1e6), int((lon + 0.0007) * 1e6))).fetchall()
        near = sorted((km(lat, lon, r[1] / 1e6, r[2] / 1e6), r[0]) for r in rows)
        return near[0][1] if near and near[0][0] <= 0.04 else None

    print(f"     map pick on 5450: {at_point(old, -34.71792, -58.39352)} -> {at_point(new, -34.71792, -58.39352)}")
    print(f"\n{len(FAILED)} checks failed" if FAILED else "\nall checks passed")
    sys.exit(1 if FAILED else 0)


if __name__ == "__main__":
    main()
