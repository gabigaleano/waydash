#!/usr/bin/env python3
"""Add red-light and speed cameras from OpenStreetMap to the offline search index.

  build_cameras.py <region.osm.pbf> <search.sqlite>

  camera(lat, lon, kind, maxspeed, heading, axis)
    lat, lon   degrees * 1e6, on the road where the rider is caught
    kind       1 = red light, 2 = speed, 3 = both
    maxspeed   km/h, 0 = not on record
    heading    degrees of the travel direction it watches, -1 = not on record
    axis       1 = heading may be either way along the road (see below)
  meta('camera_version', '1')

Read by app/.../camera/Cameras.kt, which applies the same rules to online data: keep in sync.

Enforcement relations carry the direction as from/to nodes. The camera node's own `direction` tag
does not: in Argentina half of them give the way the traffic goes and half the way the lens looks
(109 against 86 of those that can be compared), so it only says which road it is, not which way.
"""
import collections
import math
import sqlite3
import sys

import osmium

CAMERA_VERSION = "1"
RED, SPEED = 1, 2
ON_LINE_M = 30.0
POINTS = ["N", "NNE", "NE", "ENE", "E", "ESE", "SE", "SSE", "S", "SSW", "SW", "WSW", "W", "WNW", "NW", "NNW"]


def kind_of(enforcement):
    k = 0
    for v in (enforcement or "").replace(" ", "_").split(";"):
        if v in ("traffic_signals", "red_light_camera", "redlight"):
            k |= RED
        elif v == "maxspeed":
            k |= SPEED
    return k


def node_kind(t):
    return kind_of(t.get("enforcement")) | (SPEED if t.get("highway") == "speed_camera" else 0)


def kmh(v):
    return int(v) if v and v.isdigit() and 5 <= int(v) <= 150 else 0


def degrees(v):
    if not v:
        return -1
    if v.upper() in POINTS:
        return round(POINTS.index(v.upper()) * 22.5)
    try:
        return round(float(v)) % 360
    except ValueError:
        return -1


def xy(p, o):
    return (p[1] - o[1]) * 111320 * math.cos(math.radians(o[0])), (p[0] - o[0]) * 110540


def bearing(a, b):
    x, y = xy(b, a)
    return round(math.degrees(math.atan2(x, y))) % 360


def on_road(device, a, b):
    """The camera moved onto the line a-b; b when it stands away from it."""
    if not device:
        return b
    px, py = xy(device, a)
    dx, dy = xy(b, a)
    n = dx * dx + dy * dy
    t = min(1.0, max(0.0, (px * dx + py * dy) / n)) if n else 0.0
    if math.hypot(px - dx * t, py - dy * t) > ON_LINE_M:
        return b
    return a[0] + (b[0] - a[0]) * t, a[1] + (b[1] - a[1]) * t


class Cams(osmium.SimpleHandler):
    def __init__(self):
        super().__init__()
        self.rels, self.nodes = [], {}

    def node(self, n):
        k = node_kind(n.tags)
        if k:
            self.nodes[n.id] = ((n.location.lat, n.location.lon), k, kmh(n.tags.get("maxspeed")),
                                degrees(n.tags.get("direction")))

    def relation(self, r):
        k = kind_of(r.tags.get("enforcement"))
        if r.tags.get("type") == "enforcement" and k:
            ids = collections.defaultdict(list)
            for m in r.members:
                if m.type == "n":
                    ids[m.role].append(m.ref)
            self.rels.append((k, kmh(r.tags.get("maxspeed")), ids))


class Places(osmium.SimpleHandler):
    def __init__(self, ids):
        super().__init__()
        self.ids, self.at = ids, {}

    def node(self, n):
        if n.id in self.ids:
            self.at[n.id] = (n.location.lat, n.location.lon)


def main(pbf, out):
    c = Cams()
    c.apply_file(pbf)
    p = Places({i for _, _, ids in c.rels for l in ids.values() for i in l})
    p.apply_file(pbf)

    found = collections.defaultdict(lambda: [0, 0])     # (lat, lon, heading, axis) -> kind, maxspeed
    in_relation = set()

    def add(at, kind, limit, heading, axis):
        f = found[(round(at[0] * 1e6), round(at[1] * 1e6), heading, axis)]
        f[0] |= kind
        f[1] = f[1] or limit

    for kind, limit, ids in c.rels:
        def first(role):
            return next((p.at[i] for i in ids.get(role, []) if i in p.at), None)
        device = first("device")
        a, b = first("from") or device, first("to") or device
        if not a or not b or a == b:
            continue                                    # its node, if tagged, still counts below
        # Also from/to: the traffic light itself is often tagged too, without the direction.
        in_relation.update(i for l in ids.values() for i in l)
        for i in ids.get("device", []):
            if i in c.nodes:
                kind |= c.nodes[i][1]
                limit = limit or c.nodes[i][2]
        add(on_road(device, a, b), kind, limit if kind & SPEED else 0, bearing(a, b), 0)
    directed = len(found)
    for i, (at, kind, limit, heading) in c.nodes.items():
        if i not in in_relation:
            add(at, kind, limit if kind & SPEED else 0, heading, int(heading >= 0))

    db = sqlite3.connect(out)
    db.execute("DROP TABLE IF EXISTS camera")
    db.execute("CREATE TABLE camera(lat INT, lon INT, kind INT, maxspeed INT, heading INT, axis INT)")
    db.executemany("INSERT INTO camera VALUES(?,?,?,?,?,?)",
                   [(la, lo, f[0], f[1], h, ax) for (la, lo, h, ax), f in sorted(found.items())])
    db.execute("INSERT OR REPLACE INTO meta VALUES('camera_version', ?)", (CAMERA_VERSION,))
    db.commit()
    print(f"cameras: {len(found)} ({directed} with their direction)",
          dict(db.execute("SELECT kind, count(*) FROM camera GROUP BY kind")))
    db.close()


if __name__ == "__main__":
    main(sys.argv[1], sys.argv[2])
