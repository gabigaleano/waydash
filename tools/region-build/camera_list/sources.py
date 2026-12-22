"""The official camera lists the index already has (PBA, ANSV, CABA): km anchors and duplicates."""
import csv
import io
import json
import os
import re
import sys
import urllib.request

sys.path.insert(0, os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
import official_cameras as oc  # noqa: E402

from .geo import province_code, route_key  # noqa: E402

FILES = {'pba.json': oc.PBA_URL, 'ansv.csv': oc.ANSV_URL, 'caba.csv': oc.CABA_URL}


def download(src_dir, refresh=False):
    """The three lists in src_dir; a copy already there is kept unless refresh."""
    os.makedirs(src_dir, exist_ok=True)
    for name, url in FILES.items():
        path = os.path.join(src_dir, name)
        if os.path.exists(path) and not refresh:
            continue
        req = urllib.request.Request(url, headers={"User-Agent": "rutalink-region-build"})
        with urllib.request.urlopen(req, timeout=120) as r:
            data = r.read()
        with open(path, 'wb') as f:
            f.write(data)
        print(f'  {name}: {len(data)} bytes')


def num(s):
    return float(s.replace(',', '.'))


def km_points(src_dir):
    """[(route key, km, (lat, lon), source)] of the PBA and ANSV cameras."""
    out = []
    with open(os.path.join(src_dir, 'pba.json'), encoding='utf-8') as f:
        pba = json.load(f)
    for r in pba['radares']:
        m = re.search(r'\bRuta (Provincial|Nacional) (\d+)\b', r['ruta'])
        k = re.search(r'(\d+(?:[.,]\d+)?)', r['km'] or '')
        if m and k and r.get('lat'):
            key = route_key('RN' if m.group(1) == 'Nacional' else 'RP', m.group(2), 'B')
            out.append((key, num(k.group(1)), (r['lat'], r['lon']), 'PBA'))
    with open(os.path.join(src_dir, 'ansv.csv'), encoding='utf-8') as f:
        rows = list(csv.reader(f))
    for r in rows[1:]:
        m = re.match(r'(RN|RP)\s*([A-Z]?\d+)\b', r[5].strip())
        prov = province_code(r[0])
        try:
            if m and (m.group(1) == 'RN' or prov):
                out.append((route_key(m.group(1), m.group(2), prov), num(r[6]), (float(r[8]), float(r[9])), 'ANSV'))
        except ValueError:
            pass
    return out


def speed_cameras_by_km(src_dir):
    """{route key: [(km, 'asc' | 'desc' | None)]} of the fixed speed cameras of PBA and ANSV.

    Their km and the list's often differ by a few hundred metres for one device, more than the
    distance check of build.place_all forgives.
    """
    out = {}
    with open(os.path.join(src_dir, 'pba.json'), encoding='utf-8') as f:
        pba = json.load(f)
    for r in pba['radares']:
        m = re.search(r'\bRuta (Provincial|Nacional) (\d+)\b', r['ruta'])
        k = re.search(r'(\d+(?:[.,]\d+)?)', r['km'] or '')
        if m and k and r['tipo'] == 'FIJO':
            key = route_key('RN' if m.group(1) == 'Nacional' else 'RP', m.group(2), 'B')
            out.setdefault(key, []).append((num(k.group(1)), {'A': 'asc', 'D': 'desc'}.get(r.get('sentido'))))
    with open(os.path.join(src_dir, 'ansv.csv'), encoding='utf-8') as f:
        rows = list(csv.reader(f))
    for r in rows[1:]:
        m = re.match(r'(RN|RP)\s*([A-Z]?\d+)\b', r[5].strip())
        prov = province_code(r[0])
        s = r[4].strip().lower()
        try:
            if m and (m.group(1) == 'RN' or prov):
                out.setdefault(route_key(m.group(1), m.group(2), prov), []).append(
                    (num(r[6]), 'asc' if s.startswith('asc') else 'desc' if s.startswith('desc') else None))
        except ValueError:
            pass
    return out


def camera_points(src_dir):
    """Positions of every camera these lists put in the index (and some they do not: better a miss)."""
    with open(os.path.join(src_dir, 'pba.json'), encoding='utf-8') as f:
        pba = json.load(f)['radares']
    out = [(r['lat'], r['lon']) for r in pba if r.get('lat') and r['tipo'] in ('FIJO', 'CONTROLADOR DE SEMÁFORO')]
    with open(os.path.join(src_dir, 'ansv.csv'), encoding='utf-8') as f:
        for r in list(csv.reader(f))[1:]:
            try:
                out.append((float(r[8]), float(r[9])))
            except (ValueError, IndexError):
                pass
    with open(os.path.join(src_dir, 'caba.csv'), encoding='utf-8-sig') as f:
        text = f.read()
    for r in csv.DictReader(io.StringIO(text), delimiter=';'):
        out.append((num(r['latitud']), num(r['longitud'])))
    return out
