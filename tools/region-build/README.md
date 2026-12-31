# Datos de los mapas

Con estos scripts se arman los archivos que descarga la app: rutas, mapa y búsqueda. Se publican en [waydash-maps](https://github.com/gabigaleano/waydash-maps/releases/latest), junto con `manifest.json`, que le dice a la app cuál es la versión actual de cada uno.

Los comandos son para Ubuntu en WSL, todos en la misma terminal. Para subir hace falta además [`gh`](https://cli.github.com/) con la sesión iniciada en la cuenta dueña de waydash-maps.

## Armar todo desde cero

`bash build_region.sh` descarga los datos de OpenStreetMap y genera los tres archivos y el manifiesto. El encabezado del script explica qué necesita y qué opciones tiene. No agrega los lugares de Overture: eso va aparte.

## Estaciones de servicio

`fix_fuel_stations.py` arregla las estaciones de un archivo de búsqueda ya armado. `build_region.sh` lo corre solo para Argentina.

- Agrega las que OpenStreetMap no tiene con nombre (se muestran con la marca, o como "Estación de servicio"). Las de solo GNC llevan "GNC" en el nombre, y la app no las ofrece como parada.
- Corrige la bandera **solo** si la Secretaría de Energía ([Precios en surtidor](https://datos.energia.gob.ar/dataset/precios-en-surtidor), CC BY) y Overture coinciden contra OpenStreetMap, con un precio de hasta 2 años y posterior a la última edición en OSM (las reglas están en `fuel_rules.py`). El resto queda en `fuel-report.csv` para revisar.
- Busca cada estación también por marca, nombre anterior y calle, y agrega la tabla `fuel(place_id, brand, street, old_name)`, que las apps viejas ignoran.

### Refresco mensual

Cambia solo la búsqueda. En la terminal de la sección de Overture, con su paso 1 hecho (baja lo publicado):

```bash
curl -fL -o argentina.osm.pbf https://download.geofabrik.de/south-america/argentina-latest.osm.pbf
osmium tags-filter -O -o fuel.osm.pbf argentina.osm.pbf nwr/amenity=fuel nwr/shop=fuel w/highway
osmium tags-filter -O -o admin.osm.pbf argentina.osm.pbf r/boundary=administrative
"$PY" "$TOOLS/fetch_fuel_prices.py" surtidor.csv
"$PY" "$TOOLS/fetch_overture_places.py" argentina-search.sqlite 2026-12-16.0 overture.jsonl.gz
cp argentina-search.sqlite anterior.sqlite
"$PY" "$TOOLS/fix_fuel_stations.py" argentina-search.sqlite fuel.osm.pbf admin.osm.pbf surtidor.csv overture.jsonl.gz fuel-report.csv
"$PY" "$TOOLS/check_fuel_stations.py" anterior.sqlite argentina-search.sqlite
gzip -6 -c argentina-search.sqlite > "argentina-search-$V.sqlite.gz"
```

Si el archivo publicado ya estaba arreglado, el chequeo puede marcar estaciones que desaparecieron de OpenStreetMap, o el caso de prueba si OSM ya lo corrigió: mirar antes de publicar. Después, los pasos 3 a 6 de la sección de Overture. El crédito se suma solo al manifiesto, y `CDLA-Permissive-2.0.txt` tiene que estar publicado aunque no vayan los lugares sin verificar.

## Publicar la búsqueda con los lugares de Overture

Son los comercios que no están en OpenStreetMap. La app los muestra al final de los resultados, como "Sin verificar", porque cerca de uno de cada cuatro puede estar cerrado o mal ubicado.

> **No uses `make_manifest.py` ni `build_region.sh` para esto.** Le ponen la misma versión a los tres archivos, y todos tendrían que volver a bajar el mapa y las rutas (unos 1,4 GB). Acá se cambia solo el bloque `search` del manifiesto publicado.

### 1. Bajar lo publicado

Se parte del archivo de búsqueda actual, que ya trae velocidades y cámaras.

```bash
TOOLS=/ruta/al/repo/tools/region-build
PY=/opt/osmvenv/bin/python            # el entorno que crea build_region.sh, con osmium y shapely
V=$(date +%Y%m%d)                     # versión nueva: la fecha de hoy
URL=https://github.com/gabigaleano/waydash-maps/releases/latest/download
export PYTHONPATH=$TOOLS PYTHONDONTWRITEBYTECODE=1

mkdir -p ~/recon-data/publicar && cd ~/recon-data/publicar
curl -fL -o manifest-anterior.json "$URL/manifest.json"
ACTUAL=$("$PY" -c "import json; print(json.load(open('manifest-anterior.json'))['search']['url'])")
curl -fL "$URL/$ACTUAL" | gunzip > argentina-search.sqlite
```

### 2. Agregar los lugares

Overture deja en línea solo sus últimas versiones: hay que poner una de su [calendario](https://docs.overturemaps.org/release-calendar/). Los límites de provincias y partidos (`admin.osm.pbf`) quedan en la carpeta de trabajo de `build_region.sh`.

```bash
"$PY" "$TOOLS/fetch_overture_places.py" argentina-search.sqlite 2026-12-16.0 overture.jsonl.gz
"$PY" "$TOOLS/add_extra_places.py" argentina-search.sqlite overture.jsonl.gz ~/recon-data/argentina/admin.osm.pbf
gzip -6 -c argentina-search.sqlite > "argentina-search-$V.sqlite.gz"
```

Si falta `admin.osm.pbf`, se saca del archivo de Argentina de [Geofabrik](https://download.geofabrik.de/south-america/argentina.html):

```bash
osmium tags-filter -o admin.osm.pbf argentina-latest.osm.pbf r/boundary=administrative
```

### 3. Actualizar el manifiesto

```bash
"$PY" - "$V" <<'FIN'
import json, os, sys
from make_manifest import asset, attribution

v = sys.argv[1]
m = json.load(open("manifest-anterior.json", encoding="utf-8"))
m["search"].pop("notes", None)
m["search"].update(asset(".", f"argentina-search-{v}.sqlite.gz", v,
                         installedMb=round(os.path.getsize("argentina-search.sqlite") / 2**20)))
m["attribution"] = attribution("argentina", "argentina-search.sqlite")
json.dump(m, open("manifest.json", "w", encoding="utf-8"), indent=2, ensure_ascii=False)
FIN
diff --strip-trailing-cr manifest-anterior.json manifest.json
```

En la comparación solo tienen que cambiar el bloque `search` y `attribution`, que ahora termina con el crédito de Overture. Si ese crédito no aparece, el paso 2 no agregó los lugares.

Para contar qué trae la versión nueva, se puede agregar en `search` un `"notes": {"es": "…", "en": "…"}`: la app lo muestra al ofrecer la actualización.

### 4. Poner el crédito y la licencia

En el README de waydash-maps, bajo "License and credits":

```markdown
- Unverified places: [Overture Maps Foundation](https://overturemaps.org/), with data from Meta, Microsoft, Uberall, OpenTravel Alliance and PinMeTo, [CDLA Permissive 2.0](https://cdla.dev/permissive-2-0/), and AllThePlaces, [CC0 1.0](https://creativecommons.org/publicdomain/zero/1.0/).
```

El texto de la licencia, [`CDLA-Permissive-2.0.txt`](../../LICENSES/CDLA-Permissive-2.0.txt), se sube junto con el archivo de búsqueda.

### 5. Subir

Todo va a la publicación que ya existe, porque la app busca los archivos en el mismo lugar que el manifiesto. El manifiesto se sube al final: desde ese momento la app ofrece la actualización.

```bash
TAG=$(gh release view -R gabigaleano/waydash-maps --json tagName -q .tagName)
gh release upload "$TAG" "argentina-search-$V.sqlite.gz" "$TOOLS/../../LICENSES/CDLA-Permissive-2.0.txt" -R gabigaleano/waydash-maps
gh release upload "$TAG" manifest.json -R gabigaleano/waydash-maps --clobber
```

### 6. Probar

En la app, actualizar los mapas y buscar un comercio que antes no aparecía: tiene que salir al final, como "Sin verificar".

Si algo sale mal, se vuelve a subir el manifiesto anterior con el nombre `manifest.json`. Por eso no hay que borrar el archivo de búsqueda viejo.
