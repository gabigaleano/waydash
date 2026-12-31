#!/usr/bin/env python3
"""Download the current prices at the pump of the Secretaría de Energía (standard library only):
"Precios en surtidor - Resolución 314/2016", datos.energia.gob.ar, CC BY. It lists each station with
its flag, address and position.

  fetch_fuel_prices.py <surtidor.csv>
"""
import json
import sys
import urllib.request

PORTAL = "https://datos.energia.gob.ar/api/3/action/resource_show?id=3805dd67-4b26-456f-8d9f-261ccd37bb4a"
COLUMNS = ("direccion", "localidad", "fecha_vigencia", "empresabandera", "latitud", "longitud", "producto")


def get(url):
    rq = urllib.request.Request(url, headers={"User-Agent": "offline-search-build"})
    with urllib.request.urlopen(rq, timeout=300) as r:
        return r.read()


def main(out):
    resource = json.loads(get(PORTAL))["result"]           # the file name changes: ask for it
    data = get(resource["url"])
    header = data[:2000].decode("utf-8-sig", "replace").splitlines()[0].split(",")
    missing = [c for c in COLUMNS if c not in header]
    if missing:
        raise SystemExit(f"the official file changed, no column {missing}")
    with open(out, "wb") as f:
        f.write(data)
    print(f"{len(data) / 1e6:.1f} MB, last modified {resource.get('last_modified')}")


if __name__ == "__main__":
    main(sys.argv[1])
