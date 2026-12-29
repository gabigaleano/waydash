#!/usr/bin/env python3
"""Download the Overture Maps places of the region a search index covers (standard library only).

  fetch_overture_places.py <search.sqlite> <release> <out.jsonl.gz>
  e.g. fetch_overture_places.py argentina-search.sqlite 2026-11-18.0 overture.jsonl.gz

Reads the release's PMTiles by byte ranges and keeps only the z14 tiles that hold, or touch one that
holds, a street or place of the index: that leaves out most of the neighbouring countries.
Writes every place of those tiles, unfiltered; add_extra_places.py picks the reliable ones inside.

Data: Overture Maps Foundation, overturemaps.org. Overture keeps only its last releases online.
"""
import concurrent.futures as cf
import gzip
import http.client
import json
import math
import pathlib
import sqlite3
import struct
import sys
import time
import urllib.request

URL = "https://tiles.overturemaps.org/{}/places.pmtiles"
Z = 14
FIRST_ID = (4 ** Z - 1) // 3        # PMTiles id of the first tile of zoom Z
MERGE_GAP = 64 * 1024               # ranges closer than this are asked for together
MAX_RANGE = 8 * 1024 * 1024
KEEP = ("id", "confidence", "basic_category", "operating_status")
KEEP_JSON = ("addresses", "sources", "taxonomy")


def varint(b, p):
    r = s = 0
    while True:
        x = b[p]
        p += 1
        r |= (x & 127) << s
        s += 7
        if x < 128:
            return r, p


def fields(b):
    """(field number, value) of a protobuf message."""
    p = 0
    while p < len(b):
        k, p = varint(b, p)
        w = k & 7
        if w == 0:
            v, p = varint(b, p)
        elif w == 2:
            n, p = varint(b, p)
            v = b[p:p + n]
            p += n
        elif w == 1:
            v = struct.unpack("<d", b[p:p + 8])[0]
            p += 8
        elif w == 5:
            v = struct.unpack("<f", b[p:p + 4])[0]
            p += 4
        else:
            raise ValueError(f"wire type {w}")
        yield k >> 3, v


def tile_id(x, y):
    d, s = 0, 1 << (Z - 1)
    while s:
        rx, ry = int(bool(x & s)), int(bool(y & s))
        d += s * s * ((3 * rx) ^ ry)
        if ry == 0:
            if rx:
                x, y = s - 1 - (x & (s - 1)), s - 1 - (y & (s - 1))
            x, y = y, x
        s >>= 1
    return FIRST_ID + d


def tile_xy(lat, lon):
    n = 1 << Z
    return int((lon + 180) / 360 * n), int((1 - math.asinh(math.tan(math.radians(lat))) / math.pi) / 2 * n)


def parse_directory(b):
    """[(tile id, run length, length, offset)] of a decompressed PMTiles v3 directory."""
    n, p = varint(b, 0)
    cols = []
    for _ in range(4):
        col = []
        for _ in range(n):
            v, p = varint(b, p)
            col.append(v)
        cols.append(col)
    out, last, offset = [], 0, 0
    for i in range(n):
        last += cols[0][i]
        offset = offset + cols[2][i - 1] if cols[3][i] == 0 and i else cols[3][i] - 1
        out.append((last, cols[1][i], cols[2][i], offset))
    return out


def places(tile, x, y):
    """(attributes, lat, lon) of each point of the `place` layer; the tile's margin is left out."""
    n = 1 << Z
    for f, layer in fields(tile):
        if f != 3:
            continue
        keys, values, feats, extent, name = [], [], [], 4096, ""
        for g, v in fields(layer):
            if g == 1:
                name = v.decode()
            elif g == 2:
                feats.append(v)
            elif g == 3:
                keys.append(v.decode())
            elif g == 4:
                values.extend(q.decode("utf-8", "replace") if t == 1 else q for t, q in fields(v))
            elif g == 5:
                extent = v
        if name != "place":
            continue
        for feat in feats:
            tags = geom = b""
            for g, v in fields(feat):
                if g == 2:
                    tags = v
                elif g == 4:
                    geom = v
            p, pairs = 0, []
            while p < len(tags):
                q, p = varint(tags, p)
                pairs.append(q)
            _, p = varint(geom, 0)
            gx, p = varint(geom, p)
            gy, p = varint(geom, p)
            gx, gy = (gx >> 1) ^ -(gx & 1), (gy >> 1) ^ -(gy & 1)
            if not (0 <= gx < extent and 0 <= gy < extent):
                continue
            lat = math.degrees(math.atan(math.sinh(math.pi * (1 - 2 * (y + gy / extent) / n))))
            yield ({keys[pairs[i]]: values[pairs[i + 1]] for i in range(0, len(pairs), 2)},
                   lat, (x + gx / extent) / n * 360 - 180)


def slim(p, lat, lon):
    """Only what the filter needs: no phones, emails or social pages."""
    r = {"name": p.get("@name"), "lat": round(lat, 6), "lon": round(lon, 6)}
    r.update({k: p[k] for k in KEEP if p.get(k) is not None})
    r.update({k: json.loads(p[k]) for k in KEEP_JSON if p.get(k)})
    r["sources"] = sorted({s.get("dataset") or "?" for s in r.get("sources") or []})
    r["addresses"] = [{k: a[k] for k in ("country", "region", "locality", "freeform") if a.get(k)}
                      for a in r.get("addresses") or []]
    return r


def wanted_tiles(index):
    db = sqlite3.connect(pathlib.Path(index).resolve().as_uri() + "?mode=ro", uri=True)
    own = {tile_xy(la / 1e6, lo / 1e6)
           for t in ("street", "place") for la, lo in db.execute(f"SELECT lat, lon FROM {t}")}
    db.close()
    return {tile_id(x + dx, y + dy): (x + dx, y + dy) for x, y in own for dx in (-1, 0, 1) for dy in (-1, 0, 1)}


def merge_ranges(tiles):
    """[(start, end, [tile…])] joining the ranges that are close, tile = (offset, length, x, y)."""
    out = []
    for t in sorted(tiles):
        if out and t[0] - out[-1][1] <= MERGE_GAP and t[0] + t[1] - out[-1][0] <= MAX_RANGE:
            out[-1][1] = max(out[-1][1], t[0] + t[1])
            out[-1][2].append(t)
        else:
            out.append([t[0], t[0] + t[1], [t]])
    return out


def main(index, release, out):
    t0, url = time.time(), URL.format(release)

    def get(offset, length):
        for attempt in range(4):
            try:
                rq = urllib.request.Request(url, headers={"Range": f"bytes={offset}-{offset + length - 1}",
                                                          "User-Agent": "offline-search-build"})
                with urllib.request.urlopen(rq, timeout=60) as r:
                    b = r.read()
                if len(b) == length:
                    return b
            except (OSError, http.client.HTTPException):    # a body cut short is not an OSError
                if attempt == 3:
                    raise
            time.sleep(2 ** attempt)
        raise SystemExit(f"short answer for {offset}+{length}")

    h = get(0, 127)
    if h[:8] != b"PMTiles\x03" or h[97] != 2 or h[98] != 2:
        raise SystemExit("not a gzip PMTiles v3 archive")
    root, root_len, _, _, leaves, _, data, _ = struct.unpack("<8Q", h[8:72])

    want = wanted_tiles(index)
    ids = sorted(want)
    found = []

    def walk(offset, length):
        import bisect
        entries = parse_directory(gzip.decompress(get(offset, length)))
        todo = []
        for i, (tid, run, size, off) in enumerate(entries):
            end = entries[i + 1][0] if i + 1 < len(entries) else 1 << 62
            if run:
                end = tid + run
            a, b = bisect.bisect_left(ids, tid), bisect.bisect_left(ids, end)
            if a == b:
                continue
            if run:
                found.extend((off, size, *want[t]) for t in ids[a:b])
            else:
                todo.append((leaves + off, size))
        return todo

    with cf.ThreadPoolExecutor(8) as ex:
        level = [(root, root_len)]
        while level:
            level = [t for r in ex.map(lambda a: walk(*a), level) for t in r]
        ranges = merge_ranges(found)
        print(f"tiles={len(found)} requests={len(ranges)} download={sum(r[1] - r[0] for r in ranges) / 1e6:.0f} MB", flush=True)

        n = 0
        with gzip.open(out, "wt", encoding="utf-8", compresslevel=5) as f:
            def load(r):
                b = get(data + r[0], r[1] - r[0])
                return [slim(*p) for off, size, x, y in r[2]
                        for p in places(gzip.decompress(b[off - r[0]:off - r[0] + size]), x, y)]
            for i in range(0, len(ranges), 32):       # a few at a time: the answers stay in memory
                for rows in ex.map(load, ranges[i:i + 32]):
                    n += len(rows)
                    f.writelines(json.dumps(r, ensure_ascii=False) + "\n" for r in rows)
    print(f"places={n} total {time.time() - t0:.0f}s")


if __name__ == "__main__":
    main(*sys.argv[1:4])
