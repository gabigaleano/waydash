# Waydash

[English](#english) · [Português](#português)

Navegación para moto inspirada en CarPlay, pensada para el **tablero Tripper de Royal Enfield** (Guerrilla 450, Himalayan 450 y Bear 650). Waydash calcula la ruta en el teléfono, sin conexión, y manda al tablero por WiFi el mapa en vivo y las indicaciones giro a giro. El teléfono queda para preparar el viaje; en marcha, la vista está en el tablero.

> Basada en [Recon Dash](https://github.com/dubey44/recon-dash), de sus autores originales, con la misma licencia.

> Proyecto independiente y comunitario, sin relación con Royal Enfield. "Royal Enfield" y "Tripper" son marcas de sus respectivos dueños.

## Funciones

**Navegación**
- **Sin conexión durante el viaje:** ruteo en el teléfono (Valhalla), mapa vectorial (PMTiles) y búsqueda de direcciones y lugares descargados de antemano. Los mapas de Argentina se bajan desde [waydash-maps](https://github.com/gabigaleano/waydash-maps); en otros países, la ruta y los datos se piden por internet.
- **Rutas a medida:** modos (más rápida, equilibrada, sin autopistas, explorar, más corta), evitar peajes, rutas alternativas y paradas intermedias. El viaje se retoma si la app se cierra.
- **Llegada estimada realista:** según el tramo que falta. Las versiones de prueba con clave de Google suman el tránsito.
- **Límites de velocidad y radares:** cartel con la máxima del tramo y aviso de radares y cámaras de semáforo, por voz, en el teléfono y en el tablero.
- **Combustible:** usa la autonomía que informa el tablero para sugerir paradas en estaciones sobre la ruta.
- **Clima en ruta:** antes de salir, qué se espera en cada tramo a la hora en que se pasa (lluvia, tormenta, nieve, viento fuerte, niebla), con hora de salida a elección y los tramos afectados pintados en el mapa. Necesita internet; datos de [Open-Meteo.com](https://open-meteo.com/).
- **Indicaciones por voz**, en español o en inglés.
- **Compartir desde Google Maps o Waze** para abrir el destino en Waydash.

**Tablero**
- **Mapa en vivo** (video H.264 por WiFi) cuando el tablero está en estilo digital, y **flechas de giro** cuando está en analógico; el estilo se detecta solo.
- **Se conecta solo** al tablero vinculado y se reconecta si se pierde la señal. Avisa si el WiFi del teléfono está apagado o si el tablero dejó de responder.
- **Música:** el tablero avisa cuando suena música en el teléfono. Con Spotify y YouTube Music puede mostrar la canción y su tapa (se activa en Ajustes). El joystick pausa, cambia de tema y ajusta el volumen.
- **Zoom con el joystick** sobre el mapa del tablero.
- **Llamadas** (apagado de fábrica, se activa en Ajustes): el tablero muestra quién llama y permite llamar desde sus listas. Se atiende y se corta con el teléfono.

**En el teléfono**
- **Inicio:** la autonomía y el medidor de nafta del tablero, con tu moto si querés verla ahí.
- **Viajes:** cada recorrido con el tablero conectado o con navegación se guarda con distancia, tiempo y combustible consumido.
- **Garaje:** tu moto, cargas de combustible, servicios y odómetro estimado.
- **Lugares guardados** (casa, trabajo y otros) con accesos directos en la pantalla de inicio.
- Interfaz oscura y de un vistazo, con acento dorado. Idiomas: español e inglés.

## Instalar

Guía con imágenes y descarga directa: [gabigaleano.github.io/waydash](https://gabigaleano.github.io/waydash/).

Hace falta Android 8 o posterior y un teléfono de 64 bits (arm64).

1. Desde el teléfono, bajá el APK de la [última versión](https://github.com/gabigaleano/waydash/releases/latest) y abrilo.
2. Si Android lo pide, permití instalar apps desde esa fuente (el navegador o el administrador de archivos).
3. Puede aparecer un aviso de Google Play Protect: "Play Protect no vio una app de este desarrollador antes". Sale porque Waydash no está en Google Play. Si bajaste el APK de este repositorio, tocá **Instalar de todas formas**. No hace falta desactivar Play Protect.

La versión 0.1.0 puede quedar bloqueada sin esa opción; usá la 0.1.1 o una posterior.

## Estado

En desarrollo activo y en uso diario. Hoy el foco está en la fiabilidad de la navegación y de la conexión con el tablero.

- Probado en una GRR 450 (Guerrilla 450, firmware 13.10) en Buenos Aires, Argentina. El protocolo del tablero también está validado en Himalayan 450 (firmware 11.63).
- Mapas sin conexión: Argentina. En el resto de los países hace falta conexión.
- A veces el tablero deja de responder aunque su WiFi siga activo; la app lo avisa y se arregla apagando y encendiendo la moto.

## Tecnología

Kotlin · Jetpack Compose · Hilt · Room · Coroutines · MapLibre GL · Valhalla (en el teléfono, JNI) · C++/NDK para cálculos geográficos.

## Compilar

```bash
./gradlew :app:assembleDebug        # APK de prueba
./gradlew :app:testDebugUnitTest    # tests
```

Hace falta:
- JDK 17 o posterior y el Android SDK (`sdk.dir` en `local.properties`), con el NDK y CMake para la capa nativa.
- La librería de ruteo Valhalla, que no está en el repo: ver [`valhalla/README.md`](valhalla/README.md).

En `local.properties` (ignorado por git) se pueden agregar, si se quiere:
- `GOOGLE_PLACES_KEY`: suma Google Places a la búsqueda; sin ella se usa Photon (OpenStreetMap). Solo para la versión de prueba.
- `GOOGLE_ROUTES_KEY`: llegada estimada con tránsito; sin ella se usa la de Places. Solo para la versión de prueba.
- `REGION_MANIFEST_URL`: otra fuente de mapas sin conexión, por ejemplo un servidor local de prueba.

La versión publicada no usa Google ni lleva esas claves, aunque estén configuradas: los términos de Google no permiten usar Places ni Routes con un mapa que no sea de Google. El APK de prueba sí las lleva adentro, así que no conviene compartirlo.

Para publicar una versión, `./gradlew :app:assembleRelease` arma el APK optimizado. Lo firma si en la raíz del repo hay un `keystore.properties` (ignorado por git) con estos cuatro valores completos:
- `storeFile`: ruta al archivo de la clave, con barras `/` también en Windows. Conviene guardarlo fuera del repo.
- `storePassword`: contraseña del archivo.
- `keyAlias`: nombre de la clave dentro del archivo.
- `keyPassword`: contraseña de la clave; en un archivo PKCS12 es la misma que `storePassword`.

Sin ese archivo, o si falta algún valor, sale `app-release-unsigned.apk`, que Android no deja instalar. Las versiones de prueba no lo usan. Android solo acepta una actualización firmada con la misma clave que la versión instalada: si se pierde la clave o su contraseña, hay que desinstalar la app para pasar a otra.

Los datos de mapas se arman con los scripts de [`tools/region-build`](tools/region-build).

## Licencia

[GNU AGPL-3.0](LICENSE). Autores, código heredado y librerías: [NOTICE](NOTICE). Uso, datos y privacidad: [aviso legal](docs/LEGAL_NOTES.md).

---

## English

Waydash is a CarPlay-style motorcycle navigation app for the Royal Enfield Tripper dash (Guerrilla 450, Himalayan 450 and Bear 650). It routes offline on the phone and streams a live map and turn-by-turn directions to the dash over Wi-Fi. It also warns about speed limits and traffic cameras, suggests fuel stops from the dash's range, controls the phone's music from the dash, and logs every ride. Offline maps cover Argentina; elsewhere it works online. The app is in Spanish and English. Based on [Recon Dash](https://github.com/dubey44/recon-dash), under the same license (AGPL-3.0). Not affiliated with Royal Enfield.

## Português

Waydash é um app de navegação para moto no estilo CarPlay, feito para o painel Tripper da Royal Enfield (Guerrilla 450, Himalayan 450 e Bear 650). Calcula a rota offline no celular e envia ao painel, por Wi-Fi, o mapa ao vivo e as indicações curva a curva. Também avisa limites de velocidade e radares, sugere paradas para abastecer com base na autonomia do painel, controla a música do celular pelo painel e registra cada viagem. Os mapas offline cobrem a Argentina; em outros países funciona com internet. O app está em espanhol e inglês. Baseado no [Recon Dash](https://github.com/dubey44/recon-dash), com a mesma licença (AGPL-3.0). Sem vínculo com a Royal Enfield.
