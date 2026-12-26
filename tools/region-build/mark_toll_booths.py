#!/usr/bin/env python3
"""Marks the roads through toll booths as toll roads, so the routing graph knows a route has tolls.

In OpenStreetMap many booths are a node (barrier=toll_booth) on a road without toll=yes. Valhalla
steers clear of the booth when asked to avoid tolls, but the route's "has toll" flag comes from the
road alone, so the app would not warn of them. Only a short stretch around the booth is marked: some
of those roads are 40 km long, and leaving before the booth is free.

The optional third file (data/peajes.csv) corrects the map where it is behind the road: stations that
closed ("cerrado": the booth is taken out) and stations it lacks ("abierto": one is put on each
carriageway of that road). A row the map has caught up with is reported and does nothing.

Needs osmium-tool, and osmium in the venv.
Usage: mark_toll_booths.py in.osm.pbf out.osm.pbf [peajes.csv]
"""
import csv
import math
import os
import subprocess
import sys

import osmium
from osmium.osm import NODE, RELATION, WAY

ROADS = {"motorway", "trunk", "primary", "secondary", "tertiary"}
ROADS |= {r + "_link" for r in ROADS}
# A road this short is marked whole; of a longer one, this much to each side of the booth.
WHOLE_M = 300.0
SIDE_M = 100.0
# How far from the listed point the booths of a closed station, and the carriageways of a new one, can be.
CLOSED_M = 150.0
OPEN_M = 60.0
# With a booth this near, the map already has the station.
SAME_STATION_M = 1000.0


def dist(a, b):
    k = math.cos(math.radians((a[0] + b[0]) / 2))
    return 6371000 * math.hypot(math.radians(b[1] - a[1]) * k, math.radians(b[0] - a[0]))


def is_toll(tags):
    return tags.get("toll", "no") != "no"


def is_booth(tags):
    return tags.get("barrier") == "toll_booth" or tags.get("highway") == "toll_gantry"


def read_fixes(path):
    """[(is open, name, road ref, (lat, lon))]"""
    if not path:
        return []
    with open(path, encoding="utf-8", newline="") as f:
        rows = list(csv.DictReader(f))
    for x in rows:
        if x["estado"] not in ("abierto", "cerrado"):
            raise SystemExit(f"{path}: estado must be abierto or cerrado, not {x['estado']!r}")
    return [(x["estado"] == "abierto", x["nombre"], x["ruta"], (float(x["lat"]), float(x["lon"]))) for x in rows]


def nearest(points, p):
    """Where on a road, [(node id, (lat, lon))], p falls: (metres away, index of the next node, (lat, lon))."""
    k = math.cos(math.radians(p[0]))
    best = (math.inf, 0, p)
    for i, ((_, a), (_, b)) in enumerate(zip(points, points[1:]), 1):
        dy, dx = b[0] - a[0], (b[1] - a[1]) * k
        n = dx * dx + dy * dy
        t = max(0.0, min(1.0, ((p[0] - a[0]) * dy + (p[1] - a[1]) * k * dx) / n)) if n else 0.0
        q = (a[0] + (b[0] - a[0]) * t, a[1] + (b[1] - a[1]) * t)
        best = min(best, (dist(p, q), i, q))
    return best


def split(points, booths, new_node):
    """Cuts a road, [(node id, (lat, lon))], around its booths: [(is toll, [node ids])], in order."""
    at = [0.0]
    for (_, a), (_, b) in zip(points, points[1:]):
        at.append(at[-1] + dist(a, b))
    if at[-1] <= WHOLE_M:
        return [(True, [n for n, _ in points])]
    spans = []
    for i in booths:
        lo, hi = max(0.0, at[i] - SIDE_M), min(at[-1], at[i] + SIDE_M)
        if spans and lo <= spans[-1][1]:
            spans[-1][1] = hi
        else:
            spans.append([lo, hi])
    cuts = sorted({c for s in spans for c in s if 1.0 < c < at[-1] - 1.0})
    line = []  # (metres, node id, is a cut)
    k = 0
    for i, (node, here) in enumerate(points):
        while k < len(cuts) and cuts[k] < at[i] - 1.0:
            a = points[i - 1][1]
            f = (cuts[k] - at[i - 1]) / (at[i] - at[i - 1])
            line.append((cuts[k], new_node(a[0] + (here[0] - a[0]) * f, a[1] + (here[1] - a[1]) * f), True))
            k += 1
        cut = k < len(cuts) and abs(cuts[k] - at[i]) <= 1.0
        k += cut
        line.append((at[i], node, cut))
    pieces, piece = [], [line[0]]
    for p in line[1:]:
        piece.append(p)
        if p[2] or p is line[-1]:
            middle = (piece[0][0] + piece[-1][0]) / 2
            pieces.append((any(lo <= middle <= hi for lo, hi in spans), [n for _, n, _ in piece]))
            piece = [p]
    return pieces


def main(src, dst, fixes=None):
    fixes = read_fixes(fixes)
    booths, closed, seen = set(), {}, set()  # closed: node -> (location, version, tags without the booth)
    for o in osmium.FileProcessor(src, NODE).with_filter(osmium.filter.KeyFilter("barrier", "highway")):
        if not is_booth(o.tags):
            continue
        here = (o.lat, o.lon)
        shut = [f for f in fixes if not f[0] and dist(here, f[3]) <= CLOSED_M]
        if shut:
            seen.update(shut)
            closed[o.id] = (here, o.version, {k: v for k, v in o.tags if (k, v) not in (("barrier", "toll_booth"), ("highway", "toll_gantry"))})
        else:
            booths.add(o.id)
            seen.update(f for f in fixes if f[0] and dist(here, f[3]) <= SAME_STATION_M)
    for f in seen ^ {f for f in fixes if not f[0]}:
        print(f"peajes.csv: the map already has {f[1]} as {'open' if f[0] else 'closed'}, the row can go")
    opened = {f: 0 for f in fixes if f[0] and f not in seen}

    # Valhalla sizes its tables by the highest id, so the new ones go right after the last.
    last = {k: int(subprocess.check_output(["osmium", "fileinfo", "-e", "-g", f"data.maxid.{k}", src])) for k in ("nodes", "ways")}
    new_nodes = []

    def new_node(lat, lon, **tags):
        new_nodes.append((last["nodes"] + 1 + len(new_nodes), lat, lon, tags))
        return new_nodes[-1][0]

    ways, marked = {}, set()
    for o in osmium.FileProcessor(src, NODE | WAY).with_locations() \
            .with_filter(osmium.filter.EntityFilter(WAY)).with_filter(osmium.filter.KeyFilter("highway")):
        if any(n.ref in closed for n in o.nodes) and is_toll(o.tags):
            print(f"peajes.csv: way {o.id} goes through a closed station and still says toll={o.tags['toll']}: look at it")
        ref = o.tags.get("ref", "").split(";")
        here = [f for f in opened if f[2] in ref and o.tags["highway"] in ROADS and all(n.location.valid() for n in o.nodes)]
        if here:
            points = [(n.ref, (n.lat, n.lon)) for n in o.nodes]
            here = [(f, at) for f in here for at in [nearest(points, f[3])] if at[0] <= OPEN_M]
        if here:
            f, (_, i, q) = here[0]
            opened[f] += 1
            points.insert(i, (new_node(*q, barrier="toll_booth"), q))
            ways[o.id] = (dict(o.tags), o.version, points, sorted([i] + [j for j, (n, _) in enumerate(points) if n in booths]))
            continue
        hits = [i for i, n in enumerate(o.nodes) if n.ref in booths]
        if not hits:
            continue
        if is_toll(o.tags):
            marked.update(o.nodes[i].ref for i in hits)
        elif (o.tags["highway"] in ROADS and o.tags.get("access") not in ("no", "private")
              and all(n.location.valid() for n in o.nodes)):
            ways[o.id] = (dict(o.tags), o.version, [(n.ref, (n.lat, n.lon)) for n in o.nodes], hits)

    lost = [f[1] for f, n in opened.items() if not n]
    if lost:
        raise SystemExit(f"peajes.csv: no road of that number near {', '.join(lost)}")

    pieces, fixed = {}, set()  # way -> [(id, is toll, nodes)], the first with the way's own id
    for way, (_, _, points, hits) in ways.items():
        # A booth already on a toll road is known: every route through it uses that road too.
        hits = [i for i in hits if points[i][0] not in marked]
        if not hits:
            continue
        fixed.update(points[i][0] for i in hits)
        pieces[way] = []
        for i, (toll, nodes) in enumerate(split(points, hits, new_node)):
            last["ways"] += i > 0
            pieces[way].append((last["ways"] if i else way, toll, nodes))

    cut = {w: p for w, p in pieces.items() if len(p) > 1}
    relations = 0
    changes = dst + ".osc.gz"
    with osmium.SimpleWriter(changes, overwrite=True) as out:
        for i, ((lat, lon), version, tags) in sorted(closed.items()):
            out.add_node(osmium.osm.mutable.Node(id=i, location=(lon, lat), version=version + 1, tags=tags))
        for i, lat, lon, tags in new_nodes:
            out.add_node(osmium.osm.mutable.Node(id=i, location=(lon, lat), version=1, tags=tags))
        for i, toll, nodes, tags, version in sorted(
                (i, toll, nodes, ways[w][0], ways[w][1] + 1 if i == w else 1) for w, p in pieces.items() for i, toll, nodes in p):
            out.add_way(osmium.osm.mutable.Way(id=i, nodes=nodes, version=version, tags={**tags, "toll": "yes"} if toll else tags))
        for o in osmium.FileProcessor(src, RELATION):
            if not any(m.type == "w" and m.ref in cut for m in o.members):
                continue
            via = {m.ref for m in o.members if m.type == "n" and m.role == "via"}
            members = []
            for m in o.members:
                parts = cut.get(m.ref, ()) if m.type == "w" else ()
                if parts and via:
                    # A turn restriction: only the piece that touches the junction.
                    parts = [p for p in parts if via & {p[2][0], p[2][-1]}] or parts[:1]
                members += [("w", p[0], m.role) for p in parts] or [(m.type, m.ref, m.role)]
            out.add_relation(o.replace(members=members, version=o.version + 1))
            relations += 1
    subprocess.check_call(["osmium", "apply-changes", "-O", "-o", dst, src, changes])
    os.remove(changes)
    print(f"toll booths: {len(booths)}, already on a toll road {len(marked)}, marked now {len(fixed)}; "
          f"roads marked {len(pieces)}, of them cut {len(cut)}, relations updated {relations}")
    print(f"peajes.csv: booths taken out {len(closed)}; put in " + (", ".join(f"{f[1]} {n}" for f, n in opened.items()) or "none"))


if __name__ == "__main__":
    main(*sys.argv[1:4])
