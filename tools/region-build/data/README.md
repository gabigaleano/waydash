# Datos de radares

## `cinemometros.csv`

Cinemómetros fijos (radares de velocidad) de varias provincias argentinas (columna `provincia`), con su
ubicación y, cuando se conoce, la velocidad máxima del lugar. `official_cameras.py` los suma a la
base de radares de RutaLink al armar los mapas de Argentina.

### Fuentes

- Registro de cinemómetros verificados del **INTI** (Instituto Nacional de Tecnología Industrial).
- **Relevamiento propio de RutaLink.**

Las fuentes dan una dirección o una ruta y un kilómetro, sin coordenadas. Las posiciones se
calcularon una sola vez con datos de **© OpenStreetMap contributors**: la altura exacta de la calle
o una interpolación entre alturas vecinas de la misma calle, y los mojones kilométricos de las rutas.
Para controlar, también se usaron la API Georef de datos.gob.ar y los radares de la ANSV y del
Ministerio de Transporte de la Provincia de Buenos Aires. Se incluyen los equipos con la
verificación vigente y también los vencidos hace menos de 2 años al armar la lista, que pueden seguir
instalados. No entran los que la ANSV dio de baja, ni los móviles, portátiles o de tramo, ni los que
ya estaban en esas fuentes. Un radar de ruta cuenta como ya cargado si la Provincia o la ANSV tienen
uno en la misma ruta, el mismo sentido y a menos de 1 km de diferencia de km: suelen ser el mismo
equipo con el km anotado distinto. Cuando el mismo poste aparece con una verificación vieja y una
nueva, queda un solo radar.

| Columna | Contenido |
|---|---|
| `lat`, `lon` | Posición sobre el eje de la calle o ruta (WGS84) |
| `maxspeed` | Velocidad máxima en km/h; 0 = sin dato |
| `provincia`, `localidad` | Según la fuente |
| `metodo` | `altura exacta en OSM`, `altura interpolada en OSM` o `km de ruta` |
| `vencimiento` | Vencimiento de la verificación según la fuente (informativo) |
| `ubicacion` | Texto original de la fuente |

### Regenerar la lista

Cuando llegue una versión nueva de las listas (JSON con `provincia`, `localidad`, `ubicacion`,
`tipo_equipo`, `velocidad_maxima_kmh`, `estado_verificacion` y `vencimiento_verificacion`), el
paquete [`camera_list`](../camera_list) vuelve a ubicarlas:

```bash
pip install osmium
# extractos por provincia: https://download.openstreetmap.fr/extracts/south-america/argentina/
cd tools/region-build
python -m camera_list --work ~/camera-work \
    --list radares_buenos_aires.json --list radares_corrientes.json \
    --pbf B=buenos_aires.osm.pbf --pbf W=corrientes.osm.pbf \
    --out data/cinemometros.csv
```

- Las letras son los códigos ISO 3166-2:AR de cada provincia (B Buenos Aires, W Corrientes, S Santa Fe,
  M Mendoza, A Salta, H Chaco, E Entre Ríos, D San Luis, Q Neuquén, N Misiones, etc.). Van todas las
  listas en una misma corrida, cada una con el extracto de su provincia: el archivo sale completo.
- La carpeta de trabajo guarda las descargas, lo que se leyó de OSM y las respuestas de Nominatim y
  Georef. Una segunda corrida solo consulta lo nuevo; Nominatim va a una consulta por segundo.
- Deja `cameras.geojson` en la carpeta de trabajo, para revisar los puntos en un mapa, e imprime
  cuántas filas entraron y por qué quedaron afuera las demás.
- `--oldest AAAA-MM-DD` cambia la fecha de vencimiento más vieja que cuenta (por defecto, 2 años
  antes del día en que se corre).
- `--validate` no escribe nada: mide el error de los dos métodos sacando de a un punto conocido.

### Si usás estos datos, citá la fuente

Este archivo llevó trabajo de relevamiento y de ubicación. Si lo usás, lo copiás o lo adaptás en
otro proyecto, una app, un mapa o una publicación, **pedimos que des el crédito**:

> Radares de Argentina: RutaLink (https://github.com/gabigaleano/rutalink), con datos del INTI y
> de © OpenStreetMap contributors.

Las posiciones salen de OpenStreetMap, así que la base también queda bajo la
[Open Database License (ODbL) 1.0](https://opendatacommons.org/licenses/odbl/1-0/): hay que
mencionar a OpenStreetMap y compartir con la misma licencia las bases que se deriven de esta.

# Peajes

## `peajes.csv`

Correcciones a los peajes de OpenStreetMap, para las estaciones que abrieron o cerraron y el mapa todavía
no refleja. `mark_toll_booths.py` las aplica al armar las rutas de Argentina. Revisada en diciembre de 2026.

| Columna | Contenido |
|---|---|
| `estado` | `abierto`: falta en el mapa, se agrega una cabina en cada mano. `cerrado`: ya no cobra, se saca |
| `nombre`, `ruta` | La ruta va como figura en `ref` de OSM (`RN19`, `RP6`); la cabina se pone solo en esa ruta |
| `lat`, `lon` | Punto sobre la ruta (WGS84). Para agregar, a menos de 60 m; para sacar, a menos de 150 m. Si al lado hay calles que saltean el peaje, correr el punto dentro del mismo tramo entre salidas |
| `desde` | Fecha del cambio |
| `fuente`, `nota` | De dónde salió |

Cuando OSM se pone al día, el armado avisa que la fila ya se puede borrar. Si una estación nueva queda
lejos de su ruta, el armado se corta. Las estaciones anunciadas que todavía no cobran no van en la lista.
