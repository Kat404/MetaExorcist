# Cola JPEG: Motion Photo, MPF, Ultra HDR y trailers de fabricante

> Rama `feat/104-jpeg-trailer` (desde `main` `8446f60`). Issue: #104 (épico #102). Runner: `just`;
> indexador: CodeGraph.

## Specs

- **S1** · «Detect a trailer after `EOI` and an MPF index in `APP2`, and classify what the file actually carries.»
- **S2** · «Decide the policy per carrier and make it explicit: strip the appended MP4 and its metadata; strip or neutralise MPF secondary images and the gain map; refuse rather than report clean when a carrier cannot be handled.»
- **S3** · «Never report "clean" for a file whose trailer was not examined.»
- **S4** · «Keep the picture bytes from `SOS` to `EOI` untouched.»
- **S5** · «A real Pixel Motion Photo and a real Samsung/Xiaomi equivalent are sanitized, and `exiftool -ee -G1 -a -s -u` before/after shows no GPS, device or timestamp in the appended video.»
- **S6** · «A real Ultra HDR JPEG is sanitized without leaving an orphaned gain map, **or** the file is refused with a stated reason.»
- **S7** · «`grep -aob ftyp` on the output finds no appended MP4 when the policy is to strip it.»
- **S8** · «A JPEG with no trailer is byte-identical from `SOS` to `EOI`, as today.»
- **S9** · «An unhandled carrier makes the engine refuse, not report clean.»
- **S10** · «Risk: item 1 (a strip that removes media the user wanted) and item 3 (the output format changes for files carrying a trailer). Both need an explicit decision recorded before implementation.»

## Decision (recorded before implementation)

- `APP2` whose payload starts with `MPF\0` is an MPF index and is **stripped**; other `APP2`
  payloads (ICC, etc.) are untouched.
- Bytes after the primary `EOI` are examined:
  - ISO-BMFF box with `ftyp` (Motion Photo / embedded video) → **stripped** completely (MP4 and
    its metadata).
  - JPEG SOI (`FF D8 FF`, Ultra HDR gain map / secondary image) → **stripped** completely; the MPF
    index is stripped with it, so no orphan gain map is left.
  - Any other non-empty trailer → **refused** with `SanitizationException.MalformedFile`; a file
    whose trailer cannot be classified is never reported clean.
- No EOI found before EOF (some hand-built JPEGs in the suite are just headers): the bytes are
  copied as before, because there is no trailer region to classify.
- Picture bytes from `SOS` through `EOI` are copied exactly; header segments are rewritten as
  before.

## Tasks

| ID | Tarea | Spec | Ruta | Estado |
|---|---|---|---|---|
| `T1` | Tests RED de trailer/MPF/EOI/refusal + fixtures `motion-photo.jpg`, `ultra-hdr-gainmap.jpg` | S1-S4, S7-S9 | inline | ✅ **Hecho** — `JpegTrailerTest` (6 tests; 5 fallaban en RED antes de implementar); `mp4-fixtures.py` deriva los dos JPEG de trailer; `generate-fixtures.sh` los exige |
| `T2` | Implementar detección y política en `JpegSanitizer` (streaming) | S1-S4 | inline | ✅ **Hecho** — `JpegSanitizer` quita `APP2` `MPF\0` y llama a `JpegTrailer` (streaming, EOI con FF00/RST, strip MP4/JPEG trailer, rechazo `MalformedFile` de trailer desconocido) |
| `T3` | Generador de fixtures y verificación con `exiftool -ee`/`grep ftyp`/decodificación | S5-S8 | inline | ✅ **Hecho** — fixtures regenerados; `exiftool -ee` sin `EmbeddedVideo`/GPS en clean; `grep -aob ftyp` y `MPF` vacíos; `qa-image` decodifica clean y conserva orientación |
| `T4` | Gates y evidencia; documentar limitaciones reales (Pixel/Samsung/Ultra HDR no disponibles) | S5, S6, S10 | inline | ✅ **Hecho** — `just qa` ✅ (suite, playback, oracle, image gate, SEI, build, manifest); README/SECURITY/CHANGELOG actualizados; sin archivos reales de dispositivo (limitación declarada) |

## Log

- **L1** — Issue #104: *jpeg: the trailer survives sanitization — Motion Photo, MPF, Ultra HDR and vendor trailers* (https://github.com/Kat404/MetaExorcist/issues/104), parte del épico #102. Base `main` `8446f60`; `just qa-fast` y `just qa` verdes antes de tocar nada.
- **L2** — Decisión de política registrada arriba antes de escribir código (2026-12-27): strip MPF APP2, strip MP4/JPEG trailer, refuse unknown trailer; no re-encode.

- **L3** — 2026-12-27, implementación y evidencia observada:
  - **RED:** `JpegTrailerTest` 5 de 6 fallaban antes de tocar `JpegSanitizer` (MPF strip, EOI con stuffed FF, trailer MP4, trailer JPEG/gain map, rechazo de trailer desconocido); tras implementar, 6/6 verdes.
  - **Implementación:** `JpegSanitizer` lee el header hasta un `SOS` completo (`findsScan` exige `payloadEnd`), elimina `APP2` con prefijo `MPF\0` (ICC y otros `APP2` intactos) y delega la copia `SOS`→`EOI` + trailer en `JpegTrailer` (streaming por chunks, detecta `FF D9` ignorando `FF 00` y RST, clasifica el prefijo del trailer: `ftyp` o JPEG SOI → strip; cualquier otro → `SanitizationException.MalformedFile`). Sin `EOI` se conserva la copia previa para no romper JPEGs de cabecera sintéticos existentes.
  - **Fixtures:** `motion-photo.jpg` (gps-ifd0 + `moov-metadata.mp4` tras EOI) y `ultra-hdr-gainmap.jpg` (`APP2 MPF` + JPEG gain map tras EOI), generados por `tools/mp4-fixtures.py`; `just fixtures` ✅. `qa-image` 📎: `motion-photo.jpg` 13 GPS→0, orientación 6 preservada, decodifica; `ultra-hdr-gainmap.jpg` 13 GPS→0, orientación preservada, decodifica.
  - **AC observados:** `exiftool -ee -G1 -a -s -u build/qa/orig-motion-photo.jpg` → `EmbeddedVideo` + Make/Model/GPS; clean → sin `EmbeddedVideo` ni identidad/GPS. `grep -aob ftyp build/qa/clean-motion-photo.jpg` → vacío; `grep -aob MPF build/qa/clean-ultra-hdr-gainmap.jpg` → vacío; `just qa` ✅.
  - **Límites declarados:** no hay archivos reales Pixel/Samsung/Xiaomi/Ultra HDR en el repositorio; S5/S6 se verifican sobre fixtures sintéticos equivalentes y `exiftool -ee`/`ffmpeg`, no contra hardware real.
  - **Verificación independiente (`gentle-ai-verify`):** 9/10 specs cumplidos; S5/S6 sin archivo/real device (declarado). Encontró 1 blocker: un `SOS` truncado (EOF antes del payload declarado) acababa en `ReadFailed` por índice fuera de rango; corregido con `requireCompleteScan` → `SanitizationException.MalformedFile` con mensaje claro, y añadido test de regresión (más tests de EOI partido en 64 KiB y APP2 casi-MPF + trailer de 1 byte; `JpegTrailerTest` 9 tests). KDoc actualizada (`SOS`..`EOI`). Advisory aceptado: el `sanitize` streaming puede volcar bytes parciales antes del rechazo (la ruta `sanitizeFile` es atómica; queda documentado).
  - **Risk:** items 1 y 3 — strip de media querido y cambio de formato para ficheros con trailer; decisión explícita registrada, `SOS..EOI` byte a byte por test, `qa-image` decodifica, trailer desconocido se rechaza y `SOS` truncado se rechaza como `MalformedFile`; verificación independiente hecha.
