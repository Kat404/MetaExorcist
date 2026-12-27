# Telemetría in-band: GoPro APP6 y Novatek `freeGPS` en `mdat`

> Rama `feat/110-telemetry-inband` (desde `main` `8446f60`). Issue: #110 (épico #102). Runner:
> `just`; indexador: CodeGraph.

## Specs

- **S1** · «Detect and handle the GoPro `APP6` segment in the JPEG path.»
- **S2** · «Detect `freeGPS` blocks inside `mdat` and **zero them in place** (same length, so every offset stays identical) — or refuse the file.»
- **S3** · «Never report clean for a file whose in-band telemetry could not be located.»
- **S4** · «A GoPro JPEG with an `APP6` GPMF segment comes out with no GPS/IMU.»
- **S5** · «A Novatek dashcam MP4 comes out with no `freeGPS` block (`grep -aob freeGPS` finds none) and identical `stco`/`co64`.»
- **S6** · «`framemd5` is identical for the surviving media.»
- **S7** · «A file whose in-band telemetry cannot be located is refused, not reported clean.»
- **S8** · «Risk: item 1 (writing inside `mdat` risks corrupting media) — the zeroing must be same-length and proven by `framemd5`.»

## Decision (recorded before implementation)

- JPEG `APP6` whose payload starts with `GoPro\0` is the GoPro GPMF segment and is **stripped**;
  other `APP6` segments stay.
- `freeGPS ` blocks inside an `mdat` (`4-byte big-endian size` + `freeGPS `, as ExifTool's
  `QuickTimeStream.pl` reads them) are located while copying and **zeroed in place** with the same
  length; malformed or out-of-mdat blocks are refused (`IsoBmffParseException`). Both streaming and
  seekable routes use the same scanner; spooled and direct mdat copies share it.

## Tasks

| ID | Tarea | Spec | Ruta | Estado |
|---|---|---|---|---|
| `T1` | Tests RED de APP6 GoPro y `freeGPS` en `mdat` + fixtures derivados | S1-S5 | inline | ✅ **Hecho** — `JpegApp6Test` (2) y `MdatFreeGpsTest` (2) en RED; fixtures `gopro-app6.jpg` y `novatek-freegps.mp4` derivados |
| `T2` | `JpegSanitizer`: quitar APP6 `GoPro\0` | S1 | inline | ✅ **Hecho** — APP6 con prefijo `GoPro\0` se elimina; otros APP6 y el scan quedan intactos |
| `T3` | Zeroing `freeGPS` same-length en copia de `mdat` (streaming/spool/seekable) | S2, S3 | inline | ✅ **Hecho** — `MdatFreeGps` (cabecera 4B+`freeGPS `, carry de 11, zero same-length, bloque inválido/fuera de mdat → `IsoBmffParseException`) cableado en streaming directo, spool y seekable; `acceptance.py` criterio 6 actualizado |
| `T4` | Gates/evidencia y límites reales | S4-S8 | inline | ✅ **Hecho** — `just check`, `just qa`, `just qa-acceptance` verdes; evidencia de `grep` y tamaños; límite real declarado |

## Log

- **L1** — Issue #110: *telemetry in band: GoPro GPMF in JPEG APP6 and Novatek freeGPS blocks inside mdat* (https://github.com/Kat404/MetaExorcist/issues/110), parte del épico #102. Base `main` `8446f60`.
- **L2** — Decisión registrada antes de implementar (2026-12-27): strip APP6 `GoPro\0`; zeroing same-length de bloques `size+freeGPS ` en `mdat`; bloque inválido/fuera de mdat se rechaza.

- **L3** — 2026-12-27, implementación y evidencia observada:
  - **RED:** `JpegApp6Test` (2 fallos) y `MdatFreeGpsTest` (2 fallos) antes de implementar/generar fixtures; tras implementar, 4/4 verdes.
  - **Implementación:** `JpegSanitizer` quita el segmento `APP6` cuyo payload empieza por `GoPro\0` (otros APP6 intactos). `MdatFreeGps` escanea cada chunk con un carry de 11 bytes (cabecera completa `size` 4B + `freeGPS ` 8B puede cruzar frontera), zeroa el bloque completo en el mismo sitio, mantiene el `zeroUntil` entre chunks, y rechaza tamaño <12 o bloque fuera del `mdat` con `IsoBmffParseException`; cableado en `IsoBmffFileSanitizer` (seekable y streaming) y `StreamingCopyState` (directo y spool). `acceptance.py` criterio 6 reconoce los spans `freeGPS` y exige que solo ellos cambien.
  - **Fixtures/evidencia:** `gopro-app6.jpg` (gps-ifd0 + APP6 GoPro/GPMF) y `novatek-freegps.mp4` (moov-after-mdat + bloque `freeGPS ` de 128 B con `GNRMC`); `orig` tiene los marcadores, `clean` no tiene ninguno (`grep -aob` vacío); tamaños iguales (4198→4198 en Novatek); `just check` ✅, `just qa` ✅ (framemd5 idéntico en todos los clean), `just qa-acceptance` ✅ (criterio 5: tablas idénticas; criterio 6 PASS; criterio 7 22 tests).
  - **Límite declarado:** no hay GoPro/Novatek reales en el entorno; S4-S6 se verifican sobre fixtures sintéticos con la misma forma de bloque/segmento, no contra hardware.
  - **Verificación independiente (`gentle-ai-verify`):** S1, S4–S6, S8 cumplidos; S4–S6 sintéticos (sin GoPro/Novatek reales). Encontró 1 blocker: en la ruta streaming con spool, `MdatFreeGps` escaneaba todo el spool en vez de solo los `mdat`, aceptando bloques que desbordaban a la caja siguiente y zeroando `freeGPS` dentro de un `free`; corregido guardando `mdatRanges` por spool y copiando solo esas payloads con el zeroer (el resto byte a byte), con tests de regresión de desbordamiento y `freeGPS` en caja no-mdat. `MdatFreeGpsTest` pasa a 4 tests.
  - **Risk:** item 1 — escritura en `mdat` same-length probada por `MdatFreeGpsTest` (solo el bloque cambia, tamaño idéntico) y `framemd5` idéntico en `qa-playback`; bloque malformado/desbordado se rechaza en todas las rutas; verificación independiente hecha (blocker corregido).
