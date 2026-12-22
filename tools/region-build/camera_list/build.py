"""From parsed rows to placed cameras: the CSV official_cameras.py reads, a GeoJSON and a report."""
import collections
import csv
import json

from .geo import dist, proj, same_street

NEAR_ANCHOR_KM = 1.0    # route + km: an anchor at most this far in km
GEOREF_AGREE_M = 300    # Georef has the address and none of its points is this close: left out
SNAP_M = 60.0           # onto a street of that name at most this far
KNOWN_M = 150.0         # a camera of the other sources this close on a route: already in the index
STREET_KNOWN_M = 50.0   # on streets cameras of other crossings can be close
SAME_POST_M = 25.0      # rows of one post (lanes, directions) are one camera
SAME_KM = 1.0           # an official camera this close in km, same way: the same device
COLUMNS = ['lat', 'lon', 'maxspeed', 'provincia', 'localidad', 'metodo', 'vencimiento', 'ubicacion']


def street_point(row, geocoder, addresses):
    """(lat, lon), method; or None, why."""
    p = geocoder.house(row)
    gpts = geocoder.georef(row)
    if p:
        how = 'altura exacta en OSM'
    else:
        hint = geocoder.street_hint(row)
        hints = ([hint] if hint else []) or gpts or ([geocoder.town(row)] if geocoder.town(row) else [])
        if not hints:
            return None, 'no street of that name in the locality'
        sols, fails = [], []
        for h in hints[:6]:
            q, why = addresses.interpolate(row['street'], row['number'], tuple(h))
            (sols if q else fails).append(q or why)
        if not sols:
            return None, 'interpolation: ' + fails[0]
        if any(dist(sols[0], q) > 200 for q in sols) or 'ambiguous' in fails:
            return None, 'interpolation: ambiguous'
        p, how = sols[0], 'altura interpolada en OSM'
    if gpts and min(dist(p, q) for q in gpts) > GEOREF_AGREE_M:
        return None, how + ': Georef disagrees'
    return p, how


def official_twin(row, by_km):
    """An official speed camera on the row's route at most SAME_KM away in km and watching the
    same way (or either side not saying), taken as the same device: None, or its (km, sentido)."""
    for km, s in by_km.get(row['route'], []):
        if abs(km - row['km']) <= SAME_KM and (s is None or row.get('sentido') is None or s == row['sentido']):
            return km, s
    return None


class Streets:
    def __init__(self, ways):
        self.grid = collections.defaultdict(list)
        for w in ways:
            for a, b in zip(w['pts'], w['pts'][1:]):
                self.grid[(round(a[0] * 500), round(a[1] * 500))].append((w, a, b))

    def snap(self, p, street):
        cy, cx = round(p[0] * 500), round(p[1] * 500)
        best = None
        for dy in (-1, 0, 1):
            for dx in (-1, 0, 1):
                for w, a, b in self.grid.get((cy + dy, cx + dx), []):
                    if not (same_street(street, w['name']) or any(same_street(street, n) for n in w['alt'].split(';') if n)):
                        continue
                    q, d, _ = proj(p, a, b)
                    if best is None or d < best[1]:
                        best = (q, d)
        return best[0] if best and best[1] <= SNAP_M else None


class Known:
    def __init__(self, pts):
        self.grid = collections.defaultdict(list)
        for p in pts:
            self.grid[(round(p[0] * 100), round(p[1] * 100))].append(tuple(p))

    def nearest(self, p):
        cy, cx = round(p[0] * 100), round(p[1] * 100)
        ds = [dist(p, q) for dy in (-1, 0, 1) for dx in (-1, 0, 1) for q in self.grid.get((cy + dy, cx + dx), [])]
        return min(ds) if ds else 1e9


def place_all(rows, routes, street_pts, streets, known, by_km=None):
    """[camera dict], Counter of what happened to each row by (province, outcome).

    by_km: sources.speed_cameras_by_km(), the official cameras by route and km.
    """
    by_km = by_km or {}
    placed, report = [], collections.Counter()
    for r in rows:
        if r['drop']:
            report[(r['prov'], 'fuera: ' + r['drop'])] += 1
            continue
        if 'route' in r:
            if official_twin(r, by_km):
                report[(r['prov'], 'ya está en la base: radar oficial a menos de 1 km, mismo sentido')] += 1
                continue
            pts = routes.anchors.get(r['route'], [])
            q, how = routes.place(r['route'], r['km'], pts)
            if q is None:
                report[(r['prov'], 'ruta+km sin ubicar: ' + how.split(' (')[0])] += 1
                continue
            if min(abs(a[0] - r['km']) for a in pts) > NEAR_ANCHOR_KM:
                report[(r['prov'], 'ruta+km sin ubicar: referencia a más de 1 km')] += 1
                continue
            p, method = q, 'km de ruta'
        elif 'number' in r:
            n = street_pts.get(r['key'])
            if not n:
                report[(r['prov'], 'calle sin ubicar: la altura no se pudo ubicar con seguridad')] += 1
                continue
            p = streets.snap(n[0], r['street'])
            if not p:
                report[(r['prov'], 'calle sin ubicar: no queda sobre la calle')] += 1
                continue
            method = n[1]
        else:
            report[(r['prov'], 'sin ubicar: cruce o texto sin calle y número' if 'cross' in r else
                    'sin ubicar: texto sin ruta ni dirección')] += 1
            continue
        if known.nearest(p) <= (KNOWN_M if 'route' in r else STREET_KNOWN_M):
            report[(r['prov'], 'ya está en la base (OSM/PBA/ANSV/CABA)')] += 1
            continue
        placed.append({**r, 'lat': round(p[0], 6), 'lon': round(p[1], 6), 'metodo': method})
    out = []
    for c in placed:
        same = [o for o in out if dist((o['lat'], o['lon']), (c['lat'], c['lon'])) <= SAME_POST_M]
        if same:
            same[0]['maxspeed'] = same[0]['maxspeed'] or c['maxspeed']
            report[(c['prov'], 'misma cámara que otra fila (carril/sentido)')] += 1
            continue
        out.append(c)
    for c in out:
        report[(c['prov'], 'AGREGADA: ' + c['metodo'])] += 1
    return sorted(out, key=lambda c: (c['prov'], c['localidad'], c['ubicacion'])), report


def write(cams, csv_path, geojson_path):
    with open(csv_path, 'w', encoding='utf-8', newline='') as f:
        w = csv.writer(f, lineterminator='\n')
        w.writerow(COLUMNS)
        for c in cams:
            w.writerow([c['lat'], c['lon'], c['maxspeed'], c['provincia'], c['localidad'], c['metodo'], c['vence'],
                        c['ubicacion']])
    with open(geojson_path, 'w', encoding='utf-8') as f:
        json.dump({'type': 'FeatureCollection', 'features': [
            {'type': 'Feature', 'geometry': {'type': 'Point', 'coordinates': [c['lon'], c['lat']]},
             'properties': {'localidad': c['localidad'], 'metodo': c['metodo'], 'maxspeed': c['maxspeed'],
                            'ubicacion': c['ubicacion']}} for c in cams]}, f, ensure_ascii=False)
