"""What the steps need from OpenStreetMap extracts (pyosmium).

  routes(pbfs, want)   numbered routes' ways, km milestones, speed cameras, and the addresses on
                       streets whose names share a word with `want`
  streets(pbfs, pts)   road ways passing within ~500 m of pts, for moving a point onto the street

pbfs: [(province code, path)], e.g. [('B', 'buenos_aires.osm.pbf')]. Province extracts:
https://download.openstreetmap.fr/extracts/south-america/argentina/
"""
import collections
import re

import osmium

from .geo import tokens

REF = re.compile(r'\b(RN|RP)\s*-?\s*(\d+)\b')
NO_ROUTE = ('footway', 'path', 'cycleway', 'service', 'track')
NO_STREET = {'footway', 'path', 'cycleway', 'steps', 'pedestrian', 'track', 'bridleway', 'construction', 'proposed'}


def _house_number(v):
    m = re.match(r'^\s*(\d{1,5})', v or '')
    return int(m.group(1)) if m else None


def routes(pbfs, want):
    out = {'milestones': [], 'ways': collections.defaultdict(list), 'cams': [], 'addresses': []}

    def address(tags, lat, lon):
        st = tags.get('addr:street')
        n = _house_number(tags.get('addr:housenumber'))
        if st and n is not None and tokens(st) & want:
            out['addresses'].append((st, n, lat, lon))

    class H(osmium.SimpleHandler):
        def __init__(self, prov):
            super().__init__()
            self.prov = prov

        def node(self, n):
            t = n.tags
            if t.get('highway') == 'milestone':
                out['milestones'].append({'lat': n.location.lat, 'lon': n.location.lon, 'tags': dict(t)})
            if t.get('highway') == 'speed_camera' or 'maxspeed' in (t.get('enforcement') or ''):
                out['cams'].append((n.location.lat, n.location.lon))
            if 'addr:housenumber' in t:
                address(t, n.location.lat, n.location.lon)

        def way(self, w):
            if 'addr:housenumber' in w.tags:
                try:
                    p = [(x.location.lat, x.location.lon) for x in w.nodes]
                    address(w.tags, sum(a for a, _ in p) / len(p), sum(b for _, b in p) / len(p))
                except osmium.InvalidLocationError:
                    pass
            hw = w.tags.get('highway')
            if not hw or hw in NO_ROUTE:
                return
            refs = (w.tags.get('ref') or '') + ';' + (w.tags.get('official_ref') or '')
            keys = {f'{a} {int(b)}' for a, b in REF.findall(refs.upper())}
            if not keys:
                return
            try:
                pts = [(n.location.lat, n.location.lon) for n in w.nodes]
            except osmium.InvalidLocationError:
                return
            for k in keys:
                out['ways'][k if k.startswith('RN') else f'{self.prov}:{k}'].append({'id': w.id, 'pts': pts})

    for prov, path in pbfs:
        H(prov).apply_file(path, locations=True)
    return out


def streets(pbfs, pts):
    cells = {(round(la * 200), round(lo * 200)) for la, lo in pts}  # ~500 m cells
    near = {(cy + dy, cx + dx) for cy, cx in cells for dy in (-1, 0, 1) for dx in (-1, 0, 1)}
    out = []

    class H(osmium.SimpleHandler):
        def way(self, w):
            hw = w.tags.get('highway')
            if not hw or hw in NO_STREET:
                return
            try:
                p = [(n.location.lat, n.location.lon) for n in w.nodes]
            except osmium.InvalidLocationError:
                return
            if not any((round(a * 200), round(b * 200)) in near for a, b in p):
                return
            out.append({'name': w.tags.get('name') or '',
                        'alt': ';'.join(w.tags.get(k, '') for k in ('alt_name', 'official_name', 'old_name', 'ref')),
                        'pts': p})

    for _, path in pbfs:
        H().apply_file(path, locations=True)
    return out
