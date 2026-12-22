"""Place a camera list that gives addresses or route + km, not coordinates.

  cd tools/region-build
  python -m camera_list --work ~/camera-work \\
      --list radares_buenos_aires.json --list radares_corrientes.json \\
      --pbf B=buenos_aires.osm.pbf --pbf W=corrientes.osm.pbf \\
      --out data/cinemometros.csv
  python -m camera_list --work ~/camera-work ... --validate     # accuracy, writes nothing

Needs pyosmium (`pip install osmium`) and the provinces' OSM extracts (codes ISO 3166-2:AR, see
geo.PROVINCES): https://download.openstreetmap.fr/extracts/south-america/argentina/
The work folder keeps the downloads of PBA, ANSV and CABA (src/), what was read from OSM and the
answers of Nominatim and Georef (geocache.json): a re-run asks the network only for what is new.
--refresh downloads the official lists again; what was read from OSM is read again by itself when
an extract or the streets looked for change.
"""
import argparse
import collections
import json
import os
import sys

from . import build, osm, rows as rows_mod, sources
from .geo import tokens
from .geocode import Geocoder
from .interp import Addresses
from .routes import Routes


def cached(path, make, sig):
    """make(), kept in path for as long as sig (what it was made from) stays the same."""
    if os.path.exists(path):
        with open(path, encoding='utf-8') as f:
            doc = json.load(f)
        if doc.get('sig') == sig:
            return doc['data']
    data = make()
    with open(path, 'w', encoding='utf-8') as f:
        json.dump({'sig': sig, 'data': data}, f)
    return data


def main(argv=None):
    ap = argparse.ArgumentParser(prog='python -m camera_list', description=__doc__.split('\n')[0])
    ap.add_argument('--work', required=True, help='folder for downloads and caches')
    ap.add_argument('--list', action='append', required=True, help='camera list (JSON), repeatable')
    ap.add_argument('--pbf', action='append', required=True, help='CODE=extract.osm.pbf, repeatable')
    ap.add_argument('--out', help='CSV to write (and cameras.geojson in the work folder, for a look on a map)')
    ap.add_argument('--validate', action='store_true', help='print the accuracy of both methods instead')
    ap.add_argument('--refresh', action='store_true', help='download PBA, ANSV and CABA again')
    ap.add_argument('--oldest', help='oldest verification expiry that counts, YYYY-MM-DD '
                                     f'(default: {rows_mod.EXPIRED_YEARS} years before today)')
    a = ap.parse_args(argv)
    if not a.out and not a.validate:
        ap.error('--out or --validate')
    work = os.path.expanduser(a.work)
    os.makedirs(work, exist_ok=True)
    pbfs = []
    for p in a.pbf:
        code, _, path = p.partition('=')
        if not path or len(code) != 1:
            ap.error(f'--pbf {p}: expected CODE=path, e.g. B=buenos_aires.osm.pbf')
        pbfs.append((code.upper(), path))

    oldest = a.oldest or rows_mod.cutoff()
    rows = rows_mod.load(a.list, oldest)
    print(f'rows: {len(rows)}, kept {sum(not r["drop"] for r in rows)} (verifications from {oldest} on)')
    src = os.path.join(work, 'src')
    sources.download(src, a.refresh)

    want = set()
    for r in rows:
        if not r['drop'] and 'number' in r:
            want |= tokens(r['street'])
    print('reading OSM (routes, milestones, cameras, addresses)…')
    sig = [[c, os.path.basename(p), os.path.getsize(p), int(os.path.getmtime(p))] for c, p in pbfs] + [sorted(want)]
    o = cached(os.path.join(work, 'osm-routes.json'), lambda: osm.routes(pbfs, want), sig)
    routes = Routes(o['ways'], o['milestones'], sources.km_points(src))
    addresses = Addresses(o['addresses'])
    if a.validate:
        routes.validate()
        addresses.validate()
        return

    geocoder = Geocoder(os.path.join(work, 'geocache.json'))
    street_pts, why = {}, collections.Counter()
    todo = [r for r in rows if not r['drop'] and 'number' in r]
    print(f'geocoding {len(todo)} addresses (Nominatim at one request a second, cached)…')
    try:
        for r in todo:
            p, how = build.street_point(r, geocoder, addresses)
            why[how] += 1
            if p:
                street_pts[r['key']] = (p, how)
    finally:
        geocoder.save()
    for k, v in sorted(why.items()):
        print(f'  {k}: {v}')

    print('reading OSM (streets around the addresses)…')
    ways = osm.streets(pbfs, [p for p, _ in street_pts.values()])
    known = build.Known(list(o['cams']) + sources.camera_points(src))
    cams, report = build.place_all(rows, routes, street_pts, build.Streets(ways), known,
                                   sources.speed_cameras_by_km(src))
    build.write(cams, a.out, os.path.join(work, 'cameras.geojson'))
    for k in sorted(report):
        print(k, report[k])
    print(f'{len(cams)} cameras, {sum(1 for c in cams if c["maxspeed"])} with a limit -> {a.out}')


if __name__ == '__main__':
    sys.exit(main())
