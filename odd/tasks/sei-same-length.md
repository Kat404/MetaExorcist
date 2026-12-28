# SEI en `mdat`: cableado con zeroing de la misma longitud

> Rama `feat/112-sei-same-length-zeroing` (desde `main` `8446f60`). Issue: #112 (épico #102). Runner:
> `just`; indexador: CodeGraph.

## Specs

- **S1** · «Add a **same-length** mode: replace the SEI payload with zeros of the same length instead of removing it, so every sample size and offset stays identical. This mirrors what the telemetry excision already does.»
- **S2** · «Decide which SEI messages are zeroed (the GPS-bearing ones the signature match already targets) and which are left alone, and record it.»
- **S3** · «Integrate it into the `mdat` copy path in **both** the streaming and the seekable route.»
- **S4** · «Change `qa-sei` from a ceiling ("the output may never carry more GPS than the input") to a floor of zero — or keep the ceiling as a second guard.»
- **S5** · «Update `README.md`, `SECURITY.md` and `CHANGELOG.md` so the contract and the implementation agree.»
- **S6** · «A fixture with GPS in an SEI NAL comes out with no GPS: `qa-sei` counts zero NMEA statements in the output.»
- **S7** · «`framemd5` of the output is identical to the input (SEI is not part of the decoded picture).»
- **S8** · «`stco`/`co64` and every sample size are identical to the original.»
- **S9** · «Both reading routes produce the same bytes, as they do today.»
- **S10** · «`SECURITY.md` and `README.md` no longer contradict each other.»
- **S11** · «The 14 existing tests still pass, plus new ones for the same-length mode.»
- **S12** · «Risk: item 1 (writing inside `mdat`) and item 3 (the output format changes for files carrying SEI GPS). Both are the point of the change, and both are proven by `framemd5` and the offset tables.»

## Tasks

| ID | Tarea | Spec | Ruta | Estado |
|---|---|---|---|---|
| `T1` | `IsoBmffSeiSanitizer.zeroUserData` (misma longitud, mensajes GPS con firma/NMEA) + tests | S1, S2, S11 | inline | ✅ **Hecho** — `zeroUserData` + `IsoBmffSeiGps` (mapeo EBSP/RBSP y NMEA); 4 tests nuevos; los 14 existentes verdes |
| `T2` | Localizar muestras de vídeo con SEI y cablear zeroing en copia de `mdat` en ambas rutas | S1, S3 | inline | ✅ **Hecho** — `IsoBmffSeiSamples`, `IsoBmffSeiMdatCopy`, `MdatCopyPlan`; streaming, spool, seekable y HEIF encaminados; fragmentados (`moof`) conservan su copia y devuelven `false` |
| `T3` | `qa-sei` suelo cero + README/SECURITY/CHANGELOG | S4-S6, S10 | inline | ✅ **Hecho** — `qa-sei` falla si sobrevive cualquier NMEA; README/SECURITY/CHANGELOG actualizados; `acceptance.py` criterio 3 probado |
| `T4` | Tests de integración y gates | S6-S9, S11, S12 | inline | ✅ **Hecho** — `IsoBmffSeiWiringTest`; `just check`, `just test`, `just qa`, `just qa-acceptance` verdes |

## Log

- **L1** — Issue #112: *sei: wire IsoBmffSeiSanitizer with same-length zeroing so GPS in an SEI NAL no longer survives* (https://github.com/Kat404/MetaExorcist/issues/112), parte del épico #102. Base `main` `8446f60`; `just qa-fast` y `just qa` verdes antes de tocar nada.

- **L2** — 2026-12-27, implementación y evidencia observada:
  - **S2 decisión:** se zeroan los mensajes SEI `user_data_unregistered` cuyo payload empieza por la firma GPS (`METAGHOSTFIXTURE`) **o** contiene una frase NMEA (`G[PN][A-Z]{3},`). Se conservan `pic_timing`, el mensaje del encoder y cualquier otro mensaje SEI byte a byte. El modo `removeUserData` existente no cambia.
  - **RED:** `:data-iso:compileTestKotlin` falló con `Unresolved reference 'zeroUserData'` antes de implementar; los 14 tests previos siguen pasando (20/20 en `IsoBmffSeiSanitizerTest` + `IsoBmffSeiWiringTest`).
  - **S1/S3:** `zeroUserData` zeroa en el EBSP original con mapa de posiciones RBSP→EBSP (longitud idéntica); `IsoBmffSeiMdatCopy` recorre NALs AVCC/HEVC con `avcC`/`hvcC` (`IsoBmffSeiSamples`), bufferea solo SEI con límite de 16 MiB, y copia el resto en streaming. Rutas: streaming directo, spool (mdat antes de moov), seekable y HEIF (plan vacío). Un fichero con `moof` conserva la copia previa y devuelve `false`.
  - **S6/S7/S8/S9:** `just qa-sei` ✅: `sei-h264-gps.mp4`, `sei-mixed-sei.mp4`, `sei-multichunk.mp4`, `sei-stz2.mp4` pasan de 1 NMEA a 0 en la salida; los demás 0→0. `just qa-playback` ✅ (`framemd5` idéntico en todos). `IsoBmffSeiWiringTest` ✅: tamaño idéntico, `stsz`/`stz2`/`stco`/`co64` idénticos, streaming == seekable, y en `mdat` solo cambian los bytes del mensaje GPS (el `pic_timing` y el resto del NAL quedan intactos).
  - **S10/S5:** `README.md` quita el hueco declarado y documenta el zeroing; `SECURITY.md` incluye el contrato SEI; `CHANGELOG.md` lo añade y actualiza la decisión; `tools/acceptance.py` criterio 3 pasa a PASS (`7 PASS · 0 FAIL · 1 NO PROBADO`).
  - **Gates:** `just check` ✅; `just test` ✅; `just qa-tools` ✅ (10 tests); `just qa` ✅; `just qa-acceptance` ✅ (criterio 3 PASS).
  - **Verificación independiente (`gentle-ai-verify`):** dos blockers encontrados y corregidos el mismo día:
    1. **Divergencia entre rutas con `moof`:** el streaming decidía con los `moof` ya vistos y el seekable con «hay algún `moof` en el fichero». El seekable ahora replica la regla del streaming (`boxes.subList(0, index)`), así que `moof` antes de `moov` desactiva el zeroing y `moof` después no; test de regresión añadido.
    2. **Track de vídeo local con el flag self-contained de `dref` a 0 era rechazado:** `IsoBmffTelemetry.sampleRanges(trak, requireLocal = false)` permite a `IsoBmffSeiSamples` localizar las muestras sin la comprobación de telemetría; test de regresión añadido.
    Advisories aceptados/documentados: NMEA también matchea sin firma; el diagnóstico de tablas de vídeo reutiliza el texto de telemetría; un NAL SEI >16 MiB se rechaza; los NAL malformados del vídeo se rechazan como fichero malformado. `IsoBmffSeiWiringTest` pasa a 4 tests.
  - **Risk:** items 1 y 3 — escritura en `mdat` y cambio de formato para ficheros con SEI GPS; probados por `framemd5` idéntico, tamaño/tablas idénticos y ambas rutas iguales; blockers de la verificación independiente corregidos y re-check en curso.

- **L4** — 2026-12-27, revisión y correcciones de hallazgos de CodeRabbit en PR #125:
  1. **Rendimiento del seekable (`moof`):** se calcula `firstMoofIndex` una vez en lugar de recorrer `boxes.subList(0, index)` por caja (evita O(N²)).
  2. **Fallback fragmentado:** la discovery SEI ya no lanza antes de saber si hay `moof`; en streaming/seekable se difiere el error `IsoBmffParseException` y solo se relanza si el fichero final no es fragmentado; si hay `moof` se ignora y se devuelve `false` (el facade mantiene `FormatNotYetSupported`). Test de track sin `stsz`/`stz2` con `moof` antes y después de `moov`.
  3. **Objetivos SEI duplicados:** `IsoBmffSeiMdatCopy` deduplica rangos idénticos con el mismo layout (códec/anchura de prefijo) y rechaza duplicados con layout en conflicto; test de dos pistas de vídeo compartiendo chunk y de conflicto.
  4. **Referencia de datos externa:** `IsoBmffTelemetry.sampleMap(allowEmptyLocation=true)` acepta el flag self-contained claro solo si la localización está vacía (compatibilidad existente) y rechaza URL/URN real; `IsoBmffSeiSamples` lo aplica antes de crear objetivos; test de URL externa rechazada en ambas rutas.
  5. **Descripción activa por chunk:** `SampleTableMap` añade `rangeDescriptions` y `IsoBmffSeiSamples` resuelve el layout (`avcC`/`hvcC`) de la descripción `stsc` seleccionada por cada chunk en vez de la primera entrada soportada; test AVC primero + HEVC seleccionado.
  6. **Formato de longitud SEI:** `readSeiLength` usa la codificación estándar aditiva (`0xFF` suma 255, primer byte no-`0xFF` resta); se actualizó el escritor de tests y se añadieron fronteras 128/254/255/40 000.
  7. **Framing/emulation prevention:** `zeroUserData` conserva los campos type/size y reemplaza solo el payload por relleno seguro `0x41` en posiciones EBSP, preservando bytes `0x00..0x03` y escapes para no mover la longitud ni crear `00 00 00..03`; tests de payload impar antes de `pic_timing` y ausencia de start codes; README/SECURITY/CHANGELOG actualizados (S1 se ajusta: payload neutralizado en vez de ceros literales para no romper el framing).
  8. **Coste NMEA:** `IsoBmffSeiGps.nmeaPositions` precalcula posiciones una vez por RBSP y `hasNmeaIn` consulta por búsqueda binaria; sin rescaneo cuadrático durante resync.
  9. **Cobertura de entradas:** `IsoBmffSeiSamples` reconoce `avc1..avc4`, `dvav`, `dva1` (avcC) y `hvc1`, `hev1`, `hvm1`, `dvh1`, `dvhe` (hvcC); una entrada visual completa sin configuración se rechaza en vez de reportar limpio; tests de `avc2`, `avc4`, `dva1`, `dvh1`, `dvhe` y entrada sin `avcC`.
  10. **`qa-sei`:** distingue `grep` sin coincidencias (exit 1) de error de lectura (exit >1) y falla el gate en ese caso.
  11. **`acceptance.py` criterio 3:** cuenta un par solo cuando hay `stsz`/`stz2` comparado y falla si un par no tiene tabla.
  - **Evidencia:** `:data-iso:test` ✅ (incluye `IsoBmffSeiCoverageTest` 9 tests, `IsoBmffSeiSanitizerTest`, `IsoBmffSeiWiringTest`); `:data-iso:detekt`/`ktlintCheck` ✅; `just qa-tools` ✅; `just qa` ✅; `just qa-acceptance` ✅ (7 PASS · 0 FAIL · 1 NO PROBADO, criterio 3 PASS).
  - **Re-verificación independiente:** encontró un blocker residual (entradas AVC/HEVC completas pero cortas `<78` bytes se saltaban en silencio) y dos advisorys (dref de tipo desconocido con localización vacía aceptado; `readSeiLength` podía escanear cuadráticamente una RBSP de `0xFF` puros; texto de error de telemetría cambiado). Corregido: `IsoBmffSeiSamples` ya no exime entradas cortas (config ausente => fallo), tests sintéticos de telemetría usan entradas visuales completas y muestras AVCC válidas, `locationEmpty` exige tipo `url `/`urn ` soportado, `findMessages` salta posiciones no-`user_data_unregistered` tras romperse la cadena y `readSeiLength` corta al superar el espacio restante, mensaje de telemetría restaurado; tests nuevos de entrada corta `avc1`/`hvc1` y dref `zzzz`; `IsoBmffSeiCoverageTest` pasa a 9 tests.
  - **Risk:** items 1 y 3 — sin cambio de tamaño/tablas; neutralización segura de payload y validaciones de cobertura; pendiente re-verificación independiente.
