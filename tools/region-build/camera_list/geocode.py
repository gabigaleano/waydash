"""Nominatim (house level) and Georef (datos.gob.ar) answers for street rows, cached on disk.

Nominatim's usage policy: at most one request a second, an identifying User-Agent. Re-runs read
the cache and send nothing.
"""
import json
import os
import re
import time
import urllib.parse
import urllib.request

from .geo import dist, same_street

UA = {'User-Agent': 'rutalink-region-build/1.0 (camera list geocoding)'}
NOMINATIM = 'https://nominatim.openstreetmap.org/search?'
GEOREF = 'https://apis.datos.gob.ar/georef/api/direcciones?'
CABA = 'Ciudad Autónoma de Buenos Aires'


def clean_street(s):
    return re.sub(r'(?i)^(av|avda|avenida)\.?\s+', 'Avenida ', s)


class Geocoder:
    def __init__(self, cache_path):
        self.path = cache_path
        self.cache = {}
        if os.path.exists(cache_path):
            with open(cache_path, encoding='utf-8') as f:
                self.cache = json.load(f)
        self.last = 0.0

    def save(self):
        with open(self.path, 'w', encoding='utf-8') as f:
            json.dump(self.cache, f)

    def get(self, url, polite):
        if url in self.cache:
            return self.cache[url]
        if polite:
            wait = 1.1 - (time.time() - self.last)
            if wait > 0:
                time.sleep(wait)
            self.last = time.time()
        data = None
        for _ in range(3):
            try:
                with urllib.request.urlopen(urllib.request.Request(url, headers=UA), timeout=40) as r:
                    data = json.loads(r.read().decode('utf-8'))
                break
            except Exception as e:  # noqa: BLE001 - kept as an answer, so a re-run does not retry forever
                data = {'error': str(e)}
                time.sleep(3)
        self.cache[url] = data
        if len(self.cache) % 10 == 0:
            self.save()
        return data

    def _search(self, row):
        q = f"{clean_street(row['street'])} {row['number']}, {row['localidad']}, {row['provincia']}, Argentina"
        return self.get(NOMINATIM + urllib.parse.urlencode(
            {'q': q, 'format': 'jsonv2', 'addressdetails': 1, 'limit': 5, 'countrycodes': 'ar'}), True)

    def house(self, row):
        """Nominatim's answer at the very house number, or None."""
        res = self._search(row)
        if not isinstance(res, list):
            return None
        for r in res:
            a = r.get('address', {})
            if str(a.get('house_number', '')).strip() == str(row['number']) and same_street(row['street'], a.get('road')) \
                    and a.get('state') in (row['provincia'], CABA):
                return float(r['lat']), float(r['lon'])
        return None

    def street_hint(self, row):
        """A point of the street in the locality (Nominatim's street-level answer), or None."""
        for r in self._search(row) or []:
            if isinstance(r, dict) and same_street(row['street'], r.get('address', {}).get('road')):
                return float(r['lat']), float(r['lon'])
        return None

    def town(self, row):
        """Centre of the locality, or None."""
        res = self.get(NOMINATIM + urllib.parse.urlencode(
            {'q': f"{row['localidad']}, {row['provincia']}, Argentina", 'format': 'jsonv2', 'limit': 1,
             'countrycodes': 'ar'}), True)
        return (float(res[0]['lat']), float(res[0]['lon'])) if isinstance(res, list) and res else None

    def georef(self, row):
        """Georef's points for the address on a street of that name: [] when it has none."""
        params = {'provincia': row['provincia'], 'max': 10}
        params['direccion'] = (f"{row['street']} {row['number']}" if 'number' in row
                               else f"{row['street']} y {row['cross']}")
        if row['localidad'].upper() not in ('CABA', CABA.upper()):
            params['departamento'] = row['localidad']
        res = self.get(GEOREF + urllib.parse.urlencode(params), False)
        pts = [d for d in (res or {}).get('direcciones', []) if d.get('ubicacion', {}).get('lat') is not None]
        ps = [(d['ubicacion']['lat'], d['ubicacion']['lon']) for d in pts if same_street(row['street'], d['calle']['nombre'])]
        if ps and max(dist(p, q) for p in ps for q in ps) <= 150:
            return [(sum(p[0] for p in ps) / len(ps), sum(p[1] for p in ps) / len(ps))]
        return ps
