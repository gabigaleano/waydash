#!/usr/bin/env python3
"""Add Argentina's official traffic-camera lists to a search index built by build_cameras.py.

  official_cameras.py <search.sqlite> <cache-dir> [<cinemometros.csv>]

OpenStreetMap misses many cameras on Buenos Aires routes and in the City. These open lists fill in:

  CABA   Cámaras fijas de control vehicular, Gobierno de la Ciudad de Buenos Aires, BA Data,
         CC BY 2.5 AR. Speed cameras; "Analítica de video" ones count as red-light cameras when
         a signalised crossing of the City's `semaforos` dataset (same licence) is within
         VIDEO_SIGNAL_M, else they are left out.
  PBA    Equipos de constatación vigentes on provincial and national routes, Ministerio de
         Transporte de la Provincia de Buenos Aires (the map on infraccionesba.gba.gob.ar). Fixed
         speed cameras and red-light controllers. Not the ones on municipal streets.
  ANSV   Radares fijos autorizados en rutas nacionales, Agencia Nacional de Seguridad Vial
         (argentina.gob.ar, CC BY 4.0).
  LISTA  data/cinemometros.csv: fixed speed cameras of several provinces (its `provincia` column),
         from INTI's verified devices and RutaLink's own survey (see data/README.md, which asks
         for credit). The list gives an address or a route and km, not coordinates. Placed by
         camera_list/ and kept in the repository: an address by its house number in OpenStreetMap
         (exact, or interpolated between numbers on the same street, and only where every match
         agrees and Georef does not place it elsewhere), a route and km between known km points
         (OSM milestones, PBA and ANSV cameras) no more than 1 km away; then moved onto the street
         or road. A device counts whether its verification still holds or ran out less than two
         years before the list was placed, not one whose authorization was withdrawn, and none
         within 150 m (50 m on streets) of a camera the other sources already have, nor one on a
         route where PBA or ANSV have a camera within 1 km of its km watching the same way. Its
         limit goes in as maxspeed. The file is a snapshot and this script does not filter it by
         date again: devices are verified again every year (`vencimiento` is for information).

None of them gives the travel direction, so a camera goes in with heading -1; only LISTA gives the
limit, the others go in with maxspeed 0 and the app's speed sign keeps the road's limit. One that
stands within SAME_M of an OpenStreetMap camera of the same kind is left out: OSM may know its
direction.

Each download is cached in <cache-dir>. When one fails, or brings far fewer cameras than the
copy before it, the cached copy is used; with no cached copy that source is skipped.
"""
import csv
import io
import json
import math
import os
import sqlite3
import sys
import urllib.request

RED, SPEED = 1, 2
SAME_M = 20.0
VIDEO_SIGNAL_M = 60.0
# A list shrinking below this share of its last good copy is taken as a broken download.
MIN_SHARE = 0.85

CABA_URL = ("https://cdn.buenosaires.gob.ar/datosabiertos/datasets/transporte-y-obras-publicas/"
            "camaras-fijas-control-vehicular/camaras-fijas-de-control-vehicular.csv")
CABA_SIGNALS_URL = ("https://cdn.buenosaires.gob.ar/datosabiertos/datasets/transporte-y-obras-publicas/"
                    "semaforos/semaforos.csv")
PBA_URL = "https://sgtvonline.com.ar/publico/api/radares"
# The spreadsheet behind the map on argentina.gob.ar/seguridadvial/radares-fijos-y-moviles-autorizados-para-operar-en-rutas-nacionales
ANSV_URL = ("https://docs.google.com/spreadsheets/d/1qKy9Ok4BSOkuFpmeTvLMsre6ZkHGZRY7aYwmnUbpTwE/"
            "gviz/tq?tqx=out:csv&sheet=fijo")

ATTRIBUTION = ("Cámaras: GCBA (BA Data, CC BY 2.5 AR), Ministerio de Transporte PBA, "
               "ANSV (CC BY 4.0), cinemómetros del INTI y relevamiento propio de RutaLink")


class SourceError(Exception):
    pass


def metres(a, b):
    return math.hypot((a[0] - b[0]) * 110540, (a[1] - b[1]) * 111320 * math.cos(math.radians(a[0])))


def number(v):
    """Coordinates come with a decimal comma in the City's files."""
    return float(str(v).strip().replace(",", "."))


def in_argentina(lat, lon):
    return -56 <= lat <= -21 and -74 <= lon <= -53


def parse_caba(cameras_csv, signals_csv):
    signals = [(number(r["lat"]), number(r["long"]))
               for r in csv.DictReader(io.StringIO(cameras_text(signals_csv)))]
    out, video_away = [], 0
    for r in csv.DictReader(io.StringIO(cameras_text(cameras_csv)), delimiter=";"):
        kind = r.get("tipo_de_fiscalizador", "").strip().lower()
        at = (number(r["latitud"]), number(r["longitud"]))
        if kind.startswith("cinem"):
            out.append((at, SPEED))
        elif kind.startswith("anal"):
            if any(metres(at, s) <= VIDEO_SIGNAL_M for s in signals
                   if abs(s[0] - at[0]) < 0.001 and abs(s[1] - at[1]) < 0.001):
                out.append((at, RED))
            else:
                video_away += 1
    return out, video_away


def caba_rows(data):
    rows = list(csv.DictReader(io.StringIO(cameras_text(data)), delimiter=";"))
    if not rows or "latitud" not in rows[0]:
        raise SourceError("unexpected CABA file")
    return rows


def cameras_text(data):
    return data.decode("utf-8-sig") if isinstance(data, bytes) else data


def parse_pba(data):
    doc = json.loads(cameras_text(data))
    if not doc.get("activo") or not doc.get("radares"):
        raise SourceError("the province's map is switched off or empty")
    kinds = {"FIJO": SPEED, "CONTROLADOR DE SEMÁFORO": RED}
    return [((r["lat"], r["lon"]), kinds[r["tipo"].strip().upper()]) for r in doc["radares"]
            if r.get("tipo", "").strip().upper() in kinds and r.get("lat") and r.get("lon")]


def parse_ansv(data):
    rows = list(csv.reader(io.StringIO(cameras_text(data))))
    head = [h.split(" ")[0].lower() for h in rows[0]] if rows else []
    if "latitud" not in head:
        raise SourceError("unexpected ANSV sheet")
    i = {k: head.index(k) for k in ("tipo", "latitud", "longitud")}
    out = []
    for r in rows[1:]:
        try:
            if r[i["tipo"]].strip().lower() == "fijo":
                out.append(((number(r[i["latitud"]]), number(r[i["longitud"]])), SPEED))
        except (ValueError, IndexError):
            continue
    return out


def parse_list(data):
    """The curated list: [((lat, lon), SPEED, maxspeed)]."""
    rows = list(csv.DictReader(io.StringIO(cameras_text(data))))
    if not rows or "lat" not in rows[0]:
        raise SourceError("unexpected camera list")
    out = []
    for r in rows:
        kmh = int(r.get("maxspeed") or 0)
        out.append(((float(r["lat"]), float(r["lon"])), SPEED, kmh if 5 <= kmh <= 150 else 0))
    return out


def merge(existing, official):
    """Official cameras to add: [(lat, lon, kind, maxspeed)] not already in [existing].

    [existing] holds (lat, lon, kind, ...); [official] holds ((lat, lon), kind[, maxspeed]).
    """
    cells = {}

    def cell(p):
        return round(p[0] * 500), round(p[1] * 500)

    def put(p, kind):
        cells.setdefault(cell(p), []).append((p, kind))

    for lat, lon, kind, *_ in existing:
        put((lat, lon), kind)
    added = []
    for p, kind, *rest in official:
        if not in_argentina(*p):
            continue
        cy, cx = cell(p)
        near = [q for dy in (-1, 0, 1) for dx in (-1, 0, 1) for q in cells.get((cy + dy, cx + dx), [])]
        if any(k & kind and metres(p, q) <= SAME_M for q, k in near):
            continue
        put(p, kind)
        added.append((p[0], p[1], kind, rest[0] if rest else 0))
    return added


def fetch(url, cache, parse, label):
    """Parsed cameras of one source, from the network or else its last good copy."""
    os.makedirs(os.path.dirname(cache), exist_ok=True)
    old = None
    if os.path.exists(cache):
        try:
            with open(cache, "rb") as f:
                old = f.read()
            old_n = len(parse(old))
        except Exception:
            old, old_n = None, 0
    try:
        req = urllib.request.Request(url, headers={"User-Agent": "rutalink-region-build"})
        with urllib.request.urlopen(req, timeout=120) as r:
            data = r.read()
        n = len(parse(data))
        if old is not None and n < old_n * MIN_SHARE:
            raise SourceError(f"{n} cameras against {old_n} last time")
        with open(cache, "wb") as f:
            f.write(data)
        return data, "downloaded"
    except Exception as e:
        if old is None:
            print(f"  {label}: skipped ({e})")
            return None, "skipped"
        print(f"  {label}: using the cached copy ({e})")
        return old, "cached"


def main(db_path, cache_dir, list_path=None):
    caba_csv, caba_state = fetch(CABA_URL, os.path.join(cache_dir, "caba.csv"), caba_rows, "CABA")
    signals, _ = fetch(CABA_SIGNALS_URL, os.path.join(cache_dir, "caba-semaforos.csv"),
                       lambda d: list(csv.DictReader(io.StringIO(cameras_text(d)))), "CABA signals")
    pba, pba_state = fetch(PBA_URL, os.path.join(cache_dir, "pba.json"), parse_pba, "PBA")
    ansv, ansv_state = fetch(ANSV_URL, os.path.join(cache_dir, "ansv.csv"), parse_ansv, "ANSV")

    sources = {}
    if caba_csv is not None:
        caba, away = parse_caba(caba_csv, signals or "lat,long,tipo\n")
        sources["CABA"] = caba
        print(f"  CABA: {len(caba)} cameras ({caba_state}); {away} video cameras away from signals left out")
    if pba is not None:
        sources["PBA"] = parse_pba(pba)
        print(f"  PBA: {len(sources['PBA'])} cameras ({pba_state})")
    if ansv is not None:
        sources["ANSV"] = parse_ansv(ansv)
        print(f"  ANSV: {len(sources['ANSV'])} cameras ({ansv_state})")

    if list_path:
        try:
            with open(list_path, "rb") as f:
                sources["LISTA"] = parse_list(f.read())
            print(f"  LISTA: {len(sources['LISTA'])} cameras")
        except (OSError, SourceError, ValueError, KeyError) as e:
            print(f"  LISTA: skipped ({e})")

    db = sqlite3.connect(db_path)
    existing = [(la / 1e6, lo / 1e6, k) for la, lo, k in db.execute("SELECT lat, lon, kind FROM camera")]
    total = {}
    for name, cams in sources.items():
        added = merge(existing, cams)
        existing += added
        db.executemany("INSERT INTO camera VALUES(?,?,?,?,-1,0)",
                       [(round(la * 1e6), round(lo * 1e6), k, kmh) for la, lo, k, kmh in added])
        total[name] = {"added": len(added), "red": sum(k & RED > 0 for _, _, k, _ in added),
                       "speed": sum(k & SPEED > 0 for _, _, k, _ in added)}
    db.execute("INSERT OR REPLACE INTO meta VALUES('camera_sources', ?)", (json.dumps(total),))
    db.commit()
    print("official cameras added:", total, "| total now:", db.execute("SELECT count(*) FROM camera").fetchone()[0])
    db.close()


if __name__ == "__main__":
    main(sys.argv[1], sys.argv[2], sys.argv[3] if len(sys.argv) > 3 else None)
