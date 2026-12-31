#!/usr/bin/env bash
# Builds the offline data for one region (default: Argentina) for Waydash:
#   - valhalla_tiles.tar : Valhalla routing graph (tile_extract), built with Valhalla 3.9.2, the
#                          version inside the app's valhalla-mobile 0.6.6 .so (see valhalla/README.md).
#                          Roads through toll booths are marked as toll first (mark_toll_booths.py),
#                          with the stations that opened or closed since (data/peajes.csv).
#   - <region>.pmtiles   : vector map in the OpenMapTiles schema (what VectorTileRasterizer and
#                          style_dark.json expect), built with Planetiler.
#   - <region>-search.sqlite(.gz) : offline address / place search index (build_search_index.py)
#                                   + speed limits table (build_speed_limits.py).
#                                   Argentina: petrol stations fixed with the official list
#                                   (fix_fuel_stations.py). OVERTURE_RELEASE=2026-12-16.0 also lets it
#                                   correct flags; without it none is corrected.
#   - manifest.json      : what the app downloads (make_manifest.py). URLs are relative.
#
# Run inside WSL Ubuntu (needs docker, osmium-tool, curl, python3-venv):
#   bash build_region.sh [geofabrik-path] [region-id] [region-name]
#   e.g. bash build_region.sh south-america/argentina argentina Argentina
# To rebuild one artifact, delete it from $WORK/out and re-run (existing ones are kept).
#
# Output: $WORK/out/  (and copied to $COPY_TO if set)
set -euo pipefail

GEOFABRIK_PATH="${1:-south-america/argentina}"
REGION="${2:-argentina}"
REGION_NAME="${3:-Argentina}"
SCRIPT_DIR="${SCRIPT_DIR:-$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)}"
PYVENV="${PYVENV:-/opt/osmvenv}"
WORK="${WORK:-$HOME/recon-data/$REGION}"
VALHALLA_IMAGE="ghcr.io/valhalla/valhalla:3.9.2"
PLANETILER_IMAGE="ghcr.io/onthegomap/planetiler:latest"
JAVA_XMX="${JAVA_XMX:-8g}"

mkdir -p "$WORK"/{valhalla,planetiler,out}
cd "$WORK"
log() { echo "[$(date +%H:%M:%S)] $*"; }
need_venv() {
  if [ ! -x "$PYVENV/bin/python" ]; then
    log "Creating Python venv $PYVENV (osmium, shapely)…"
    python3 -m venv "$PYVENV" && "$PYVENV/bin/pip" install -q osmium shapely
  fi
}

# ── 1. OSM extract ───────────────────────────────────────────────────────────
PBF="$WORK/$REGION-latest.osm.pbf"
if [ ! -s "$PBF" ]; then
  log "Downloading $GEOFABRIK_PATH from Geofabrik…"
  curl -fL --retry 3 -o "$PBF.part" "https://download.geofabrik.de/$GEOFABRIK_PATH-latest.osm.pbf"
  mv "$PBF.part" "$PBF"
fi
log "PBF: $(du -h "$PBF" | cut -f1)"
OSM_DATE=$(osmium fileinfo -g header.option.osmosis_replication_timestamp "$PBF" 2>/dev/null | cut -c1-10 || date +%F)
VERSION="${OSM_DATE//-/}"
log "Data version: $VERSION"

# ── 2. Valhalla routing graph ────────────────────────────────────────────────
if [ ! -s "$WORK/out/valhalla_tiles.tar" ]; then
  need_venv
  log "Marking the roads through toll booths…"
  tr -d '\r' < "$SCRIPT_DIR/mark_toll_booths.py" > "$WORK/mark_toll_booths.py"
  TOLL_FIXES=(); [ "$REGION" != "argentina" ] || TOLL_FIXES=("$SCRIPT_DIR/data/peajes.csv")
  "$PYVENV/bin/python" "$WORK/mark_toll_booths.py" "$PBF" "$WORK/valhalla/input.osm.pbf" ${TOLL_FIXES[@]+"${TOLL_FIXES[@]}"}
  log "Building Valhalla graph with $VALHALLA_IMAGE…"
  docker run --rm -v "$WORK/valhalla:/data" "$VALHALLA_IMAGE" bash -euc '
    cd /data
    rm -rf tiles && mkdir -p tiles
    valhalla_build_config \
      --mjolnir-tile-dir /data/tiles \
      --mjolnir-tile-extract /data/valhalla_tiles.tar \
      --mjolnir-admin /data/admins.sqlite \
      --mjolnir-timezone /data/timezones.sqlite \
      > /data/valhalla.json
    echo "== timezones"; valhalla_build_timezones > /data/timezones.sqlite
    echo "== admins";    valhalla_build_admins -c /data/valhalla.json /data/input.osm.pbf
    echo "== tiles";     valhalla_build_tiles  -c /data/valhalla.json /data/input.osm.pbf
    echo "== extract";   valhalla_build_extract -c /data/valhalla.json -v
  '
  mv "$WORK/valhalla/valhalla_tiles.tar" "$WORK/out/valhalla_tiles.tar"
  rm -f "$WORK/valhalla/input.osm.pbf"
fi
log "Routing tar: $(du -h "$WORK/out/valhalla_tiles.tar" | cut -f1)"

# ── 3. Vector map (OpenMapTiles schema) ──────────────────────────────────────
if [ ! -s "$WORK/out/$REGION.pmtiles" ]; then
  log "Building PMTiles with Planetiler ($PLANETILER_IMAGE)…"
  # The Docker image ships its own JVM (latest Planetiler needs Java 25+).
  # Layers the app never draws are dropped to save space (poi, housenumber, labels for
  # aerodromes / peaks). building is kept (rasterizer draws it at z>=15).
  cp -f "$PBF" "$WORK/planetiler/input.osm.pbf"
  docker run --rm -e JAVA_TOOL_OPTIONS="-Xmx$JAVA_XMX" -v "$WORK/planetiler:/data" "$PLANETILER_IMAGE" \
      --osm-path=/data/input.osm.pbf \
      --output="/data/$REGION.pmtiles" \
      --download \
      --exclude-layers=poi,housenumber,aerodrome_label,mountain_peak \
      --force
  mv "$WORK/planetiler/$REGION.pmtiles" "$WORK/out/$REGION.pmtiles"
  rm -f "$WORK/planetiler/input.osm.pbf"
fi
log "Map pmtiles: $(du -h "$WORK/out/$REGION.pmtiles" | cut -f1)"

# ── 4. Offline search index ──────────────────────────────────────────────────
if [ ! -s "$WORK/out/$REGION-search.sqlite.gz" ]; then
  need_venv
  log "Building search index…"
  osmium tags-filter -O -o "$WORK/admin.osm.pbf" "$PBF" r/boundary=administrative
  tr -d '\r' < "$SCRIPT_DIR/build_search_index.py" > "$WORK/build_search_index.py"
  "$PYVENV/bin/python" "$WORK/build_search_index.py" "$PBF" "$WORK/admin.osm.pbf" \
      "$WORK/out/$REGION-search.sqlite" "$REGION"
  log "Adding speed limits to the search index…"
  tr -d '\r' < "$SCRIPT_DIR/build_speed_limits.py" > "$WORK/build_speed_limits.py"
  "$PYVENV/bin/python" "$WORK/build_speed_limits.py" "$PBF" "$WORK/out/$REGION-search.sqlite"
  log "Adding cameras to the search index…"
  tr -d '\r' < "$SCRIPT_DIR/build_cameras.py" > "$WORK/build_cameras.py"
  "$PYVENV/bin/python" "$WORK/build_cameras.py" "$PBF" "$WORK/out/$REGION-search.sqlite"
  if [ "$REGION" = "argentina" ]; then
    log "Adding the official camera lists (CABA, Provincia de Buenos Aires, ANSV, cinemómetros del INTI)…"
    tr -d '\r' < "$SCRIPT_DIR/official_cameras.py" > "$WORK/official_cameras.py"
    "$PYVENV/bin/python" "$WORK/official_cameras.py" "$WORK/out/$REGION-search.sqlite" "$WORK/official-cameras" \
        "$SCRIPT_DIR/data/cinemometros.csv"
    log "Fixing the petrol stations (Secretaría de Energía, Overture)…"
    for f in fetch_fuel_prices.py fetch_overture_places.py fix_fuel_stations.py fuel_rules.py overture_rules.py; do
      tr -d '\r' < "$SCRIPT_DIR/$f" > "$WORK/$f"
    done
    "$PYVENV/bin/python" "$WORK/fetch_fuel_prices.py" "$WORK/surtidor.csv"
    OVERTURE="-"
    if [ -n "${OVERTURE_RELEASE:-}" ]; then
      OVERTURE="$WORK/overture-$OVERTURE_RELEASE.jsonl.gz"
      [ -s "$OVERTURE" ] || "$PYVENV/bin/python" "$WORK/fetch_overture_places.py" \
          "$WORK/out/$REGION-search.sqlite" "$OVERTURE_RELEASE" "$OVERTURE"
    else
      log "OVERTURE_RELEASE not set: no station flag will be corrected"
    fi
    osmium tags-filter -O -o "$WORK/fuel.osm.pbf" "$PBF" nwr/amenity=fuel nwr/shop=fuel w/highway
    "$PYVENV/bin/python" "$WORK/fix_fuel_stations.py" "$WORK/out/$REGION-search.sqlite" "$WORK/fuel.osm.pbf" \
        "$WORK/admin.osm.pbf" "$WORK/surtidor.csv" "$OVERTURE" "$WORK/out/fuel-report.csv"
  fi
  gzip -kf -6 "$WORK/out/$REGION-search.sqlite"
fi
log "Search index: $(du -h "$WORK/out/$REGION-search.sqlite.gz" | cut -f1) (gz)"

# ── 5. Manifest + checksums ──────────────────────────────────────────────────
tr -d '\r' < "$SCRIPT_DIR/make_manifest.py" > "$WORK/make_manifest.py"
"$PYVENV/bin/python" "$WORK/make_manifest.py" "$WORK/out" "$REGION" "$REGION_NAME" "$VERSION" > /dev/null
( cd "$WORK/out" && sha256sum valhalla_tiles.tar "$REGION.pmtiles" "$REGION-search.sqlite.gz" > SHA256SUMS && echo "$VERSION" > VERSION )
log "Done. Output in $WORK/out:"
ls -la "$WORK/out"

if [ -n "${COPY_TO:-}" ]; then
  mkdir -p "$COPY_TO"
  # The raw .sqlite stays in WSL (the app downloads the .gz).
  for f in valhalla_tiles.tar "$REGION.pmtiles" "$REGION-search.sqlite.gz" manifest.json SHA256SUMS VERSION; do
    cp -f "$WORK/out/$f" "$COPY_TO/"
  done
  log "Copied to $COPY_TO"
fi
