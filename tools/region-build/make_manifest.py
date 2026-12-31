#!/usr/bin/env python3
"""
Writes manifest.json for a built region (read by RegionManager in the app — keep in sync).

  python make_manifest.py <out-dir> <region-id> <region-name> <version>

Expects in <out-dir>: valhalla_tiles.tar, <region-id>.pmtiles, <region-id>-search.sqlite.gz
URLs are relative to the manifest's own URL, so the same files work from a GitHub release, any
static host, or a local `python -m http.server` during development.

An asset can also have "notes": {"es": "…", "en": "…"}, written by hand: what the new version brings.
The app shows them when it offers the update.
"""
import hashlib
import json
import os
import sqlite3
import struct
import sys


def sha256(path):
    h = hashlib.sha256()
    with open(path, "rb") as f:
        for chunk in iter(lambda: f.read(1 << 20), b""):
            h.update(chunk)
    return h.hexdigest()


def pmtiles_bounds(path):
    with open(path, "rb") as f:
        h = f.read(127)
    if h[:7] != b"PMTiles":
        raise SystemExit(f"{path} is not a PMTiles v3 archive")
    min_lon, min_lat, max_lon, max_lat = struct.unpack("<iiii", h[102:118])
    return [min_lon / 1e7, min_lat / 1e7, max_lon / 1e7, max_lat / 1e7]


def asset(out_dir, name, version, **extra):
    p = os.path.join(out_dir, name)
    size = os.path.getsize(p)
    return {"version": version, "url": name, "bytes": size,
            "sizeMb": round(size / (1024 * 1024)), "sha256": sha256(p), **extra}


# Same text as official_cameras.ATTRIBUTION (that script adds those cameras for Argentina).
OFFICIAL_CAMERAS = ("Cámaras: GCBA (BA Data, CC BY 2.5 AR), Ministerio de Transporte PBA, "
                    "ANSV (CC BY 4.0), cinemómetros del INTI y relevamiento propio de Waydash")


OVERTURE = "Lugares sin verificar: Overture Maps Foundation (CDLA Permissive 2.0 y CC0)"


FUEL = ("Estaciones de servicio: Secretaría de Energía de la Nación (CC BY) y Overture Maps Foundation "
        "(CDLA Permissive 2.0)")


def attribution(region_id, search_raw):
    credits = ["© OpenStreetMap contributors, © OpenMapTiles"]
    if region_id == "argentina":
        credits.append(OFFICIAL_CAMERAS)
    if has_meta(search_raw, "fuel_version"):
        credits.append(FUEL)
    if has_meta(search_raw, "extra_version"):
        credits.append(OVERTURE)
    return "; ".join(credits)


def has_meta(search_raw, key):
    """Whether the step that leaves that key ran on the search index."""
    if not os.path.exists(search_raw):
        return False
    db = sqlite3.connect(search_raw)
    try:
        return db.execute("SELECT 1 FROM meta WHERE key=?", (key,)).fetchone() is not None
    finally:
        db.close()


def main(out_dir, region_id, region_name, version):
    pm = f"{region_id}.pmtiles"
    search_gz = f"{region_id}-search.sqlite.gz"
    search_raw = os.path.join(out_dir, f"{region_id}-search.sqlite")
    manifest = {
        "schema": 4,
        "region": {"id": region_id, "name": region_name, "bounds": pmtiles_bounds(os.path.join(out_dir, pm))},
        "version": version,
        "routing": asset(out_dir, "valhalla_tiles.tar", version, valhalla="3.9.2"),
        "map": asset(out_dir, pm, version),
        "search": asset(out_dir, search_gz, version, gzip=True, schemaVersion="3",
                        installedMb=round(os.path.getsize(search_raw) / (1024 * 1024))
                        if os.path.exists(search_raw) else None),
        "attribution": attribution(region_id, search_raw),
    }
    with open(os.path.join(out_dir, "manifest.json"), "w", encoding="utf-8") as f:
        json.dump(manifest, f, indent=2, ensure_ascii=False)
    print(json.dumps(manifest, indent=2, ensure_ascii=False))


if __name__ == "__main__":
    main(*sys.argv[1:5])
