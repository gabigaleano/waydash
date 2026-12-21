# Datos de radares

## `cinemometros_bsas_corrientes.csv`

Cinemómetros fijos (radares de velocidad) de las provincias de Buenos Aires y Corrientes, con su
ubicación y, cuando se conoce, la velocidad máxima del lugar. `official_cameras.py` los suma a la
base de radares de RutaLink al armar los mapas de Argentina.

### Fuentes

- Registro de cinemómetros verificados del **INTI** (Instituto Nacional de Tecnología Industrial).
- **Relevamiento propio de RutaLink.**

Las fuentes dan una dirección o una ruta y un kilómetro, sin coordenadas. Las posiciones se
calcularon una sola vez con datos de **© OpenStreetMap contributors**: la altura exacta de la calle
o una interpolación entre alturas vecinas de la misma calle, y los mojones kilométricos de las rutas.
Para controlar, también se usaron la API Georef de datos.gob.ar y los radares de la ANSV y del
Ministerio de Transporte de la Provincia de Buenos Aires. Solo se incluyeron equipos con la
verificación vigente al 21/12/2026 que todavía no estaban en esas fuentes.

| Columna | Contenido |
|---|---|
| `lat`, `lon` | Posición sobre el eje de la calle o ruta (WGS84) |
| `maxspeed` | Velocidad máxima en km/h; 0 = sin dato |
| `provincia`, `localidad` | Según la fuente |
| `metodo` | `altura exacta en OSM`, `altura interpolada en OSM` o `km de ruta` |
| `vencimiento` | Vencimiento de la verificación según la fuente (informativo) |
| `ubicacion` | Texto original de la fuente |

### Si usás estos datos, citá la fuente

Este archivo llevó trabajo de relevamiento y de ubicación. Si lo usás, lo copiás o lo adaptás en
otro proyecto, una app, un mapa o una publicación, **pedimos que des el crédito**:

> Radares de Buenos Aires y Corrientes: RutaLink (https://github.com/gabigaleano/rutalink), con
> datos del INTI y de © OpenStreetMap contributors.

Las posiciones salen de OpenStreetMap, así que la base también queda bajo la
[Open Database License (ODbL) 1.0](https://opendatacommons.org/licenses/odbl/1-0/): hay que
mencionar a OpenStreetMap y compartir con la misma licencia las bases que se deriven de esta.
