# Aviso legal, créditos y privacidad

Última actualización: 29 de diciembre de 2026.

## Proyecto independiente

Waydash es un proyecto comunitario de Gabriel Galeano, sin relación con Royal Enfield ni aprobado, patrocinado o respaldado por ella. "Royal Enfield", "Tripper" y los nombres de sus motos son marcas de sus respectivos dueños. Se mencionan solo para indicar con qué equipos funciona la app.

### Imágenes de las motos

Las imágenes de las motos no son propiedad de Waydash. Están adaptadas de las que publica Royal Enfield en su sitio web y pertenecen a Royal Enfield o a sus respectivos titulares. Se muestran solo para que cada persona reconozca su modelo y color.

No están incluidas en la licencia de Waydash: quien quiera reutilizarlas necesita el permiso de su titular. Si el titular pide que se retiren, se retiran. El pedido se puede hacer por el medio indicado en [Contacto](#contacto).

## Uso en la moto

- **La atención va en el camino.** Prepará el viaje con la moto detenida.
- **La señalización manda.** Rutas, giros, velocidades máximas, radares, peajes, clima, autonomía, estaciones de servicio y hora de llegada son orientativos: pueden estar incompletos, desactualizados o equivocados. Si un cartel dice otra cosa, vale el cartel.
- **Que no haya un aviso no significa que no haya nada.** Puede haber radares sin cargar y puede llover sin que la app lo anticipe.
- **Avisos de radares:** en algunos países o regiones están prohibidos o restringidos. Quien usa la app tiene que conocer y cumplir las normas del lugar donde circula.
- **Conexión con el tablero:** usa un protocolo que no es una interfaz oficial del fabricante. Puede fallar o dejar de funcionar con una actualización de la moto.

## Sin garantía

Waydash se entrega tal como está, sin garantía de ningún tipo, en los términos de las secciones 15 y 16 de la [licencia](../LICENSE). Cada persona la usa bajo su responsabilidad, en la medida en que lo permita la ley.

## Licencia y origen

Waydash es software libre, con licencia [GNU AGPL-3.0](../LICENSE), salvo las [imágenes de las motos](#imágenes-de-las-motos). Se puede usar, estudiar, modificar y compartir; quien distribuya una versión, modificada o no, tiene que ofrecer su código fuente con la misma licencia. El de Waydash está en [github.com/gabigaleano/waydash](https://github.com/gabigaleano/waydash), con una etiqueta por cada versión publicada.

Es una versión modificada de [Recon Dash](https://github.com/dubey44/recon-dash) (AGPL-3.0), con cambios importantes de Gabriel Galeano desde diciembre de 2026.

Parte del código, sobre todo el de conexión con el tablero, llegó a través de Recon Dash y proviene de [OpenDash](https://github.com/OpenMotoDash/open-dash), © 2026 Subtle Sayak y colaboradores (licencia Apache 2.0). OpenDash reconoce a su vez trabajo de NorthStar y better-dash.

El archivo [NOTICE](../NOTICE) tiene los avisos completos, las librerías que incluye la app y sus licencias.

## Datos que usa la app

| Datos | Fuente | Licencia |
|---|---|---|
| Mapa, rutas, direcciones, velocidades máximas, estaciones y parte de los radares | © [colaboradores de OpenStreetMap](https://www.openstreetmap.org/copyright) | [ODbL 1.0](https://opendatacommons.org/licenses/odbl/1-0/) |
| Marcas y direcciones de estaciones de servicio | Secretaría de Energía de la Nación: [Precios en surtidor, Res. 314/2016](https://datos.energia.gob.ar/dataset/precios-en-surtidor), confirmadas con [Overture Maps Foundation](https://overturemaps.org/) | Creative Commons Atribución (CC BY); CDLA Permissive 2.0 |
| Lugares marcados "Sin verificar" en la búsqueda | [Overture Maps Foundation](https://overturemaps.org/), con datos de Meta, Microsoft, Uberall, OpenTravel Alliance, PinMeTo y AllThePlaces ([créditos de Overture](https://docs.overturemaps.org/attribution/)) | [CDLA Permissive 2.0](../LICENSES/CDLA-Permissive-2.0.txt); AllThePlaces, [CC0 1.0](https://creativecommons.org/publicdomain/zero/1.0/deed.es) |
| Esquema del mapa | © [OpenMapTiles](https://openmaptiles.org/) | [CC BY 4.0](https://creativecommons.org/licenses/by/4.0/) |
| Mapa en línea | [OpenFreeMap](https://openfreemap.org/) | Datos de OpenStreetMap |
| Clima | [Open-Meteo.com](https://open-meteo.com/) | [CC BY 4.0](https://creativecommons.org/licenses/by/4.0/) |
| Radares de la Ciudad de Buenos Aires | Gobierno de la Ciudad de Buenos Aires, BA Data: [cámaras](https://data.buenosaires.gob.ar/dataset/camaras-fijas-control-vehicular) y [semáforos](https://data.buenosaires.gob.ar/dataset/semaforos) | [CC BY 2.5 AR](https://creativecommons.org/licenses/by/2.5/ar/) |
| Radares de rutas de la Provincia de Buenos Aires | Ministerio de Transporte de la Provincia: [equipos de constatación](https://infraccionesba.gba.gob.ar/equiposDeConstatacion) | No indicada en la página de la fuente |
| Radares de rutas nacionales | Agencia Nacional de Seguridad Vial: [radares autorizados](https://www.argentina.gob.ar/seguridadvial/radares-fijos-y-moviles-autorizados-para-operar-en-rutas-nacionales) | [CC BY 4.0](https://creativecommons.org/licenses/by/4.0/) |
| Otros radares fijos | Registro de cinemómetros verificados del INTI y relevamiento propio | [ODbL 1.0, con crédito](../tools/region-build/data/README.md) |

Waydash combina, corrige y adapta estos datos: por ejemplo, ajusta la probabilidad de lluvia, completa velocidades y peajes que faltan y elige qué lugares de Overture mostrar. Las fuentes no respaldan ese resultado ni responden por él. Los mapas descargables y sus créditos están en [waydash-maps](https://github.com/gabigaleano/waydash-maps).

## Privacidad

Waydash no tiene cuentas, publicidad, estadísticas de uso ni servidores propios. Quien la desarrolla no recibe tus datos.

### Lo que queda en el teléfono

- **Viajes.** Se graban solos cuando el tablero está conectado o hay una navegación en curso, también con la pantalla apagada: recorrido, horarios, distancia, velocidad y combustible.
- **Lugares guardados, búsquedas recientes, paradas, cargas de nafta, servicios de la moto y ajustes.**
- **Nombre y contraseña del WiFi del tablero**, cifrados siempre que el teléfono lo permita.
- **En las versiones de prueba** (las que terminan en `-debug.apk`), también un registro técnico de cada sesión, que puede incluir ubicaciones, búsquedas y nombres de lugares. Las versiones normales no lo guardan.

Un viaje se borra desde su pantalla. Para borrar todo, alcanza con borrar los datos de la app o desinstalarla.

Si la copia de seguridad de Android está activada, puede incluir datos de la app. Esa copia la guarda el proveedor elegido en el teléfono, por lo general Google, con sus propias condiciones.

### Lo que va al tablero

Por el WiFi de la moto se mandan el mapa, las indicaciones y si suena música. Si el usuario lo activa en Ajustes, también el título y el artista, leídos del widget de Spotify o YouTube Music, con la tapa del disco; no se guardan ni salen a internet.

Si el usuario activa "Ver y hacer llamadas" en Ajustes, van también el nombre o el número de quien llama y, cuando se piden desde el tablero, hasta cinco nombres de cada lista: favoritos, recibidas, perdidas, realizadas y recientes. Los nombres viajan cifrados. Waydash los lee del teléfono en ese momento: no los guarda, no los anota en ningún registro ni los manda por internet.

### Lo que sale a internet

Cada servicio recibe lo que figura en la tabla y, como cualquier sitio, la dirección IP del teléfono. Lo que hace con eso depende de su propia política de privacidad.

| Servicio | Cuándo | Qué recibe |
|---|---|---|
| [Photon](https://photon.komoot.io/) (Komoot) | Al buscar con internet, aunque haya mapas descargados, o al abrir un lugar compartido sin coordenadas. Al marcar un punto, solo si el mapa descargado no lo reconoce | El texto y la ubicación del teléfono, o el punto marcado |
| [Open-Meteo](https://open-meteo.com/en/terms) | En la vista previa y durante el viaje, si "Clima en ruta" está activado | Puntos de la ruta, redondeados a cerca de 1 km |
| [OSRM](https://project-osrm.org/) y [Valhalla de FOSSGIS](https://www.fossgis.de/arbeitsgruppen/osm-server/nutzungsbedingungen/) | Cuando la ruta no se puede calcular en el teléfono. OSRM, también al buscar, para la distancia a los lugares que el mapa descargado no alcanza | Origen, paradas, destino, sentido de marcha y opciones de ruta. Al buscar, la ubicación del teléfono y la de esos lugares |
| Overpass, de VK Maps (Rusia) y de [FOSSGIS](https://overpass-api.de/) (Alemania) | Para buscar estaciones, velocidades y radares donde no alcanzan los mapas descargados | Las zonas por las que pasa la ruta |
| [OpenFreeMap](https://openfreemap.org/privacy/) y [OpenStreetMap](https://osmfoundation.org/wiki/Privacy_Policy) | Al ver zonas que no están en el mapa descargado | Las zonas del mapa |
| [GitHub](https://docs.github.com/site-policy/privacy-policies/github-general-privacy-statement) | Al buscar versiones nuevas, una vez por día como máximo o a pedido, y al descargar mapas o actualizaciones | El archivo pedido |
| El sitio del enlace, por lo general Google Maps o Waze | Al abrir en Waydash un lugar compartido cuyo enlace no trae las coordenadas | Ese enlace |

Además:

- **Ubicación:** se obtiene con los servicios de Google Play del teléfono.
- **Voz:** las indicaciones las lee el motor de voz elegido en Android, que recibe el texto, con nombres de calles.
- **Google Places y Routes:** la versión publicada no los usa. Solo los consulta una versión de prueba compilada con una clave de Google; en ese caso, Google recibe el texto y la ubicación al buscar, y el origen y el destino para calcular el tránsito y comparar rutas.

### Permisos

| Permiso | Para qué |
|---|---|
| Ubicación, también en segundo plano | Navegar y grabar viajes con la pantalla apagada |
| WiFi y dispositivos cercanos | Encontrar el tablero y conectarse |
| Acceso a notificaciones, solo en las versiones de prueba | Android lo exige para saber qué canción suena. Waydash no lee el contenido de las notificaciones |
| Teléfono, registro de llamadas y contactos, solo si se activa "Ver y hacer llamadas" | Mostrar en el tablero quién llama y las listas de contactos, y llamar al elegido. Waydash no los pide antes |
| Mostrar notificaciones | Avisar que la navegación o la conexión con el tablero siguen activas |
| Instalar aplicaciones | Instalar las versiones nuevas de Waydash que aceptes |

## Contacto

Los errores del mapa (calles, sentidos, velocidades) se pueden avisar o corregir en [OpenStreetMap](https://www.openstreetmap.org/fixthemap), y mejoran para todos.

Por errores de Waydash, créditos que falten, pedidos sobre las imágenes o preguntas sobre este documento: [waydash.contacto@gmail.com](mailto:waydash.contacto@gmail.com) o [github.com/gabigaleano/waydash/issues](https://github.com/gabigaleano/waydash/issues).
