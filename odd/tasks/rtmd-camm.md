# Telemetría `rtmd` (Sony) y `camm` (Insta360)

> Rama `feat/109-rtmd-camm` (desde `main` `8446f60`). Issue: #109 (épico #102). Runner: `just`;
> indexador: CodeGraph.

## Specs

- **S1** · «Extend the telemetry recogniser to `rtmd` and `camm` (handler type and sample entry).»
- **S2** · «Route them through the **existing** excision path — the `trak` becomes a zeroed `free` box and its samples in `mdat` are zeroed. Do not build a second path.»
- **S3** · «Decide what happens with an unknown timed-metadata handler: refuse, or list it in the report. Never silently keep it.»
- **S4** · «A real Sony `rtmd` file and a real Insta360 `camm` file are sanitized; `ffprobe` shows no telemetry track and `exiftool -ee -G1 -a -s -u` shows no GPS in the output.»
- **S5** · «`framemd5` of the surviving tracks is identical, as with the existing telemetry excision.»
- **S6** · «`stco`/`co64` stay identical to the original.»
- **S7** · «A file with an unknown timed-metadata handler is refused or reported, never silently kept.»
- **S8** · «Risk: item 1 (zeroing a track a player needed) — the excision path already exists and is measured; the new handlers must go through it, not around it.»

## Decision (recorded before implementation)

- `rtmd` and `camm` are added to the telemetry handler set and sample-entry set; they go through
  `IsoBmffTelemetry.isTelemetryTrack` and the existing `zeroedFree` + sample-range zeroing path.
- A track with samples whose handler type is neither a known retained media handler (`vide`,
  `soun`, `text`, `sbtl`, `mdta`, `mdir`, `hint`, `tmcd`, `alis`, `url `) nor a recognised
  telemetry handler is **refused** with `IsoBmffParseException`; an unknown timed-metadata handler
  is never silently kept.

## Tasks

| ID | Tarea | Spec | Ruta | Estado |
|---|---|---|---|---|
| `T1` | Reconocer `rtmd`/`camm` y rechazar handler desconocido en `IsoBmffTelemetry` | S1, S3 | inline | ✅ **Hecho** — handlers/entries `rtmd`/`camm`; handler desconocido con muestras lanza `IsoBmffParseException` |
| `T2` | Fixtures `telemetry-rtmd.mp4` / `telemetry-camm.mp4` derivados y verificación | S4-S6 | inline | ✅ **Hecho** — `mp4-fixtures.py` generaliza `telemetry_trak`/`make_telemetry_track`; `generate-fixtures.sh` exige ambos; `acceptance.py` conoce `OtherFormat`/marcadores; `qa-acceptance` criterio 5/6 verdes |
| `T3` | Tests de detección, excision, rutas y rechazo; gates | S1-S8 | inline | ✅ **Hecho** — 2 tests nuevos en `IsoBmffTelemetryTest`; `just qa` ✅ |

## Log

- **L1** — Issue #109: *mp4: timed-metadata handlers rtmd (Sony) and camm (Insta360) are not recognised as telemetry* (https://github.com/Kat404/MetaExorcist/issues/109), parte del épico #102. Base `main` `8446f60`; `just qa-fast` y `just qa` verdes antes de tocar nada.
- **L2** — Decisión registrada antes del código (2026-12-27): `rtmd`/`camm` por la vía existente; handler desconocido con muestras se rechaza.

- **L3** — 2026-12-27, implementación y evidencia observada:
  - **RED:** `IsoBmffTelemetryTest` falló en `detects rtmd and camm...` (handler desconocido no lanzaba) y en el test de fixtures (no existían `telemetry-rtmd.mp4`/`telemetry-camm.mp4`); tras implementar y generar fixtures, 23/23 verdes.
  - **Implementación:** `TELEMETRY_HANDLER_TYPES`/`TELEMETRY_SAMPLE_ENTRY_TYPES` aceptan `rtmd` y `camm`; `PRESERVED_TRACK_HANDLERS` define los handlers retenidos conocidos y cualquier otro con `hdlr` se rechaza con `IsoBmffParseException` (decisión S3). La excision usa `zeroedFree` y `sampleRanges` existentes, sin ruta nueva.
  - **Fixtures/gates:** `telemetry-rtmd.mp4` y `telemetry-camm.mp4` derivados de `moov-after-mdat.mp4`; `ffprobe` orig muestra `video,avc1` + `data,rtmd`/`data,camm`, clean solo `video,avc1`; muestra secreta desaparece; `just qa` ✅ (framemd5 idéntico en todos los clean), `just qa-acceptance` ✅ (criterio 5: 10 tablas `stco`/`co64` idénticas; criterio 6: mdat fuera de muestras de telemetría intacto). `just qa-tools` ✅.
  - **Límite declarado (S4):** no hay archivos reales Sony/Insta360 en el entorno; S4 se verifica sobre fixtures sintéticos con la misma forma (`handler`/`stsd` `rtmd`/`camm`, pista + muestras en `mdat`), no contra hardware.
  - **Verificación independiente (`gentle-ai-verify`):** S1–S3, S5–S8 cumplidos; S4 sin archivos reales Sony/Insta360 (declarado). Encontró 1 blocker: el rechazo de handler desconocido rechazaba `clcp` (closed captions) que la línea base retenía; corregido añadiendo handlers estándar retenidos (`clcp`, `pict`, `auxv`, `subp`) y limitando el rechazo a pistas con muestras (`active.isNotEmpty()`), con tests de regresión de handlers retenidos (`vide/soun/text/sbtl/clcp/pict`).
  - **Risk:** item 1 (zeroing a track a player needed) — la excision existente ya retiraba `gpmd`/`djmd`/`mett`/`subt`; `rtmd`/`camm` entran por la misma ruta y `framemd5` de las pistas supervivientes sigue idéntico; handlers retenidos preservados. Verificación independiente hecha (blocker corregido).
