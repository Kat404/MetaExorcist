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
