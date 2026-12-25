# :valhalla module

On-device routing via the Valhalla engine (C++), consumed through JNI.

## Prebuilt native library

`src/main/jniLibs/{arm64-v8a,armeabi-v7a,x86_64}/libvalhalla-wrapper.so` are **prebuilt
binaries** (~375 MB total), not built from this repo: Valhalla 3.9.2, from Rallista/valhalla-mobile
0.6.6. They export `Java_com_valhalla_valhalla_ValhallaKotlin_{createActor,deleteActor,route,
traceRoute,traceAttributes,height,matrix}`, consumed by `ValhallaKotlin.kt` through
`ValhallaActor.kt`. The `.so` also reaches `http/ValhallaHttpClient` and `http/ValhallaHttpResponse`
by name over JNI (tile fetching, unused here: RutaLink routes from the downloaded tar), so those
names are fixed too, and `consumer-rules.pro` keeps them through R8.

sha256 of the 0.6.6 libraries:
- arm64-v8a `d5b976e0b34ef101b3dc6b9663b20d518b302f89bceb6941f4c285dfe2f4c87c`
- armeabi-v7a `c4d6001bda2ebeb971029a25a36a2839fce28568fc48ddf94fed74c447175bd5`
- x86_64 `e220d1097b25ae8b2db91767465b9e0a07127e8e988dec947fe56d32ba615ef2`

To get them, take `jni/<abi>/libvalhalla-wrapper.so` out of
`https://repo1.maven.org/maven2/io/github/rallista/valhalla-mobile/0.6.6/valhalla-mobile-0.6.6.aar`
(check the `.aar.sha1` next to it).

### The .so are NOT in git

They are gitignored (too large, and hard to rebuild). To get a build-ready checkout,
**take them from the 0.6.6 AAR above.** The R2 backup below still holds the previous 0.5.1
libraries (Valhalla 3.6.3), which do NOT match the current `ValhallaKotlin.kt`:

```bash
cd valhalla/src/main/jniLibs
curl -L -o so.zip https://pub-10f8e863c0f544798593ccdb61ffd2a9.r2.dev/deps/valhalla-wrapper-so.zip
unzip so.zip && rm so.zip     # restores arm64-v8a/, armeabi-v7a/, x86_64/
```

(R2 bucket `recon-dash-data`, key `deps/valhalla-wrapper-so.zip`, sha256
`67f1fdef7b593396ffdd59596dd1e4af60285f30474e51ffa819eecb57eb6690`.)

### Provenance

- Original source: the **Rallista / valhalla-mobile** prebuilt AAR (`valhallaMobile` version
  pinned in `gradle/libs.versions.toml`). The `.so` were extracted from that AAR; this module
  wraps them with its own public `ValhallaKotlin` binding + config, because the AAR's own
  binding is `internal` and its public API references unpublished model classes. The R2 backup
  above exists so the build survives the upstream AAR disappearing.
- Building from source is hard: it requires cross-compiling Valhalla (C++) plus Boost,
  Protobuf, zlib and geometry deps for all three Android ABIs with the NDK. Valhalla's CMake
  is not Android-friendly out of the box — this is why a prebuilt is used.

### Config

`src/main/assets/valhalla_config_template.json` is `valhalla_build_config` from Valhalla 3.9.2,
with the phone settings applied: 64 MB LRU tile cache with hard control, search label pools
quartered with `clear_reserved_memory` (no OOM on long routes), and motorcycle `max_distance` /
`max_matrix_distance` of 2000 km. No `tile_dir`: the phone reads only the tar. `ValhallaConfig.kt` substitutes `__TILE_EXTRACT__` with the
on-device `valhalla_tiles.tar` path. Routing tiles are downloaded per-region at runtime
(see `data/RegionManager.kt`), not bundled.
