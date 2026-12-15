# TELEM — excise de pistas de telemetría en MP4

> Objetivo: quitar de un MP4 las pistas de telemetría (GoPro `gpmd`, DJI `djmd`, Parrot `mett`,
> subtítulos `subt`) sin tocar el vídeo, el audio ni el resto de muestras del medio; el fichero sale
> del mismo tamaño y las dos rutas de lectura dan los mismos bytes. Rama `feat/telem`; una entrega
> en PR; runner `just qa`.
>
> **Origen de la especificación:** fila `T1` de [`core-and-app.md`](./core-and-app.md) y fila
> `TELEM` de [`iso-bmff-engine.md`](./iso-bmff-engine.md), más las fuentes externas investigadas el
> 2026-12-15:
> - GoPro GPMF parser docs (github.com/gopro/gpmf-parser): track `meta`, `stsd` sample entry `gpmd`,
>   el resto de la pista es `tkhd/mdia(mdhd, hdlr meta, minf(stbl(stsd, stts, stsz, stco)))`.
> - DJI `djmd`/`dbgi` timed metadata (`CallMarcus/dji-drone-metadata-embedder/docs/MP4_TIMED_METADATA.md`).
> - Parrot Anafi: pista `mett` con `application/octet-stream;type=com.parrot.videometadata3`
>   (ExifTool `Image::ExifTool::Parrot`).
> - mp4ra: `subt` es handler de subtítulos; drones como DJI pueden escribir GPS como subtítulos
>   (startprivate.com/remove-gps-from-gopro-video, karelialabs video hidden data reference).
> - ISO/IEC 14496-12: `stsc`/`stsz`/`stz2`/`stco`/`co64` localizan cada muestra en `mdat`;
>   sobrescribir las muestras con ceros y renombrar el `trak` a `free` mantiene tamaño y offsets
>   (método observado en startprivate.com/remove-metadata-from-video).
> - Okio: contrato de `BufferedSource.read`, `readByteArray`, `Buffer` (Context7 `/lysine-dev/okio`).

## Specs

- **S1** · Del owner, respuesta a la `question` del 2026-12-15, verbatim:

  > TELEM — excise de pista de telemetría (Recommended)

  Instrucciones del owner al pedirlo: verificar la documentación con Context7 y web, usar CodeGraph
  como indexador/buscador principal, y **aguardar la revisión de CodeRabbit sí o sí** en el PR.

- **S2** · De `core-and-app.md` fila `T1`, verbatim:

  > Excise de `trak` de telemetría (`gpmd`, `djmd`, `mett`, `subt`)

  y de `iso-bmff-engine.md` fila `TELEM`, verbatim:

  > Mecanismo **medido y viable**: delta 0 B y vídeo bit a bit idéntico; mat2 y exiftool no pueden

- **S3** · **Detección (asunción documentada)**: una pista `trak` es de telemetría si su
  `mdia/hdlr` declara handler `meta` o `subt`, **o** si su `mdia/minf/stbl/stsd` declara un sample
  entry `gpmd`, `djmd` o `mett`. Los tipos salen de la lista `T1` y de las fuentes de arriba; una
  pista `subt` se trata como portadora de telemetría aunque contenga subtítulos normales (los drones
  escriben GPS en subtítulos y la lista del plan la incluye).

- **S4** · **Efecto en `moov`**: cada `trak` de telemetría se sustituye por una caja `free` del
  **mismo tamaño total** con el payload a ceros; no se conserva nada de su `tkhd`, `hdlr`, `stsd` ni
  tablas. El resto del saneado de `moov` (quitar `meta`/`udta`, timestamps a cero, `compressorname`)
  sigue igual y el padder restaura el tamaño original de `moov`. El fichero mantiene exactamente su
  longitud.

- **S5** · **Muestras de telemetría a ceros**: se leen las tablas `stbl` de la pista de telemetría
  (`stsz`/`stz2`, `stsc`, `stco`/`co64`) para calcular el rango absoluto de cada muestra; durante la
  copia de `mdat` esos bytes se sobrescriben con `0x00` y el resto de `mdat` se copia bit a bit
  idéntico. Un rango fuera de todo `mdat` o una tabla de telemetría inconsistente se rechaza con
  `IsoBmffParseException` (nunca se declara limpio un fichero con muestras sin tratar).

- **S6** · **Dos rutas, mismos bytes**: `sanitizeSeekableReporting` (fichero/seekable, lee el `moov`
  antes que el medio) y `sanitizeReporting` (stream, puede ver `mdat` antes que `moov`) producen los
  mismos bytes y el mismo error. Si en la ruta streaming el `mdat` aparece antes que el `moov`, se
  guarda temporalmente el tramo hasta el `moov` en un fichero temporal que se borra siempre, para
  conocer los rangos antes de escribirlo; el heap sigue acotado por `moov` y un chunk de 64 KiB.

- **S7** · **Sin pista de telemetría** el comportamiento es el existente (salvo el saneado ya
  conocido): `IsoBmffFileSanitizerTest` y las fixtures actuales no cambian de bytes.

## Fuera de alcance (explícitamente)

| No | Por qué |
|---|---|
| Re-codificar el medio | `mdat` se copia; sólo se ponen a cero las muestras de la pista de telemetría |
| Pistas `tmcd` (timecode) u otras no listadas | Fuera de la lista `T1`; se dejan como están y se anota |
| `ISO-1.6` fMP4 | Sigue rechazado por la fachada (PR #80) |
| HEIC (`ISO-1.7`) | Otra vertical |
| Dispositivo/SAF real | #21 |

## Superficie de edición autorizada

```
odd/tasks/telem-excise.md
odd/tasks/core-and-app.md
odd/tasks/iso-bmff-engine.md
data-iso/src/main/kotlin/com/metaexorcist/data/iso/**
data-iso/src/test/kotlin/com/metaexorcist/data/iso/**
core/src/main/kotlin/com/metaexorcist/core/**
core/src/test/kotlin/com/metaexorcist/core/**
tools/generate-fixtures.sh
tools/mp4-fixtures.py
README.md
AGENTS.md
```

## Tasks

| ID | Tarea | Spec | Ruta | Estado |
|---|---|---|---|---|
| `T1` | `IsoBmffTelemetry`: detección de pista (`hdlr`/`stsd`) y cálculo de rangos de muestras (`stsz`/`stz2`, `stsc`, `stco`/`co64`) con validación; pruebas unitarias (RED antes que GREEN) | S3, S5 | inline | ✅ **Hecho 2026-12-15** — `IsoBmffTelemetry`/`IsoBmffSampleTables`, 8 pruebas |
| `T2` | `IsoBmffMoovSanitizer`: reemplazo del `trak` por `free` zeroed del mismo tamaño y recogida de rangos; prueba en `IsoBmffMoovSanitizerTest` | S4 | inline | ✅ **Hecho 2026-12-15** — `sanitizeWithTelemetry`, rango y `free` same-size |
| `T3` | `IsoBmffFileSanitizer`: puesta a cero de rangos en `mdat` en ambas rutas, spool temporal para `mdat` antes de `moov`, validación y misma salida; pruebas de rutas y fichero | S5, S6 | inline | ✅ **Hecho 2026-12-15** — `SampleRanges`, `StreamingFilePass`, seekable |
| `T4` | Fixture `telemetry-gpmd.mp4` en `mp4-fixtures.py`/generador con autoverificación y `ffprobe`/decodificación; evidencia | S2, S3 | inline | ✅ **Hecho 2026-12-15** — `ffprobe` ve `data,gpmd`; clean sólo `video,avc1`; `framemd5` idéntico |
| `T5` | Checks: `just test`, `just qa`, `ruff/ty`, `just qa-manifest`; verificación independiente; esperar a CodeRabbit en el PR | S1, S4, S5 | inline | 🟡 **Local verde 2026-12-15** — verificación y revisión en el PR |

## Progreso

### Work unit — TELEM: excise de telemetría (2026-12-15)

**Qué**: el motor identifica pistas de telemetría (`hdlr` `meta`/`subt` o sample entry `gpmd`/`djmd`/`mett`), sustituye su `trak` en `moov` por un `free` del mismo tamaño con el payload a ceros, y sobrescribe con `0x00` los bytes de sus muestras en `mdat` usando las tablas `stsz`/`stz2`, `stsc`, `stco`/`co64`. El resto de `mdat` se copia bit a bit idéntico; el fichero conserva longitud y offsets.

**Medido**:
- **RED**: `:data-iso:compileTestKotlin` falló por `IsoBmffTelemetry`, `SampleRange` y `sanitizeWithTelemetry` inexistentes; tras implementar, `IsoBmffTelemetryTest` corre **8 pruebas** (detección por hdlr/stsd, `stsz`/`stz2`/`stsc`/`stco`/`co64`, moov antes/después de mdat, mismas bytes en ambas rutas, rango fuera de mdat y tabla inconsistente rechazados, fixture real).
- `:data-iso:test` 164 pruebas, `:core:test` 99, `:app:testDebugUnitTest` 75; `just qa` completo en verde (incluye `qa-playback`, `qa-oracle`, `qa-oracle-fields` con la fixture nueva).
- Fixture `telemetry-gpmd.mp4`: `ffprobe` original ve `video,avc1 | data,gpmd`; saneado sólo `video,avc1`; `rg` no encuentra `gpmf`/`GPS5`/`gpmd` en `clean-`; `framemd5` orig vs clean idéntico.
- `ruff check tools/`, `ruff format --check tools/`, `ty check tools/` ✓; `just lint`/`:data-iso:check` ✓ sin cambios de API pública.

**Decisiones**:
- Detección: `hdlr` `meta` o `subt`, o sample entry `gpmd`/`djmd`/`mett` (S3). Todo `subt` se trata como telemetría; los drones pueden escribir GPS en subtítulos y la lista `T1` lo incluye. `tmcd` y `dbgi` no listados quedan fuera (si `dbgi` usa handler `meta`, lo alcanza la regla de handler).
- `moov`: `trak` de telemetría → `free` del mismo tamaño total con payload a ceros; el padder sigue cubriendo la reducción de `meta`/`udta`.
- `mdat`: sólo se ponen a cero los rangos de muestras de la pista de telemetría; un rango fuera de todo `mdat` o tablas inconsistentes lanzan `IsoBmffParseException` en ambas rutas con el mismo mensaje.
- Streaming: si `mdat` aparece antes de `moov`, se guarda ese tramo en un temporal privado (`metaexorcist-telem-*.tmp`) hasta leer el `moov`, se reproduce con los rangos a ceros y se borra siempre en `finally`; el heap no crece con el fichero.

## Log

**Declaración de ruta**: inline. Verificación independiente por la línea `Risk:`.

## Risk

Risk: item 1 (datos del medio: sólo se ponen a cero las muestras de la pista de telemetría, no se
toca vídeo/audio/offsets; el fichero conserva tamaño) y item 6 (lógica de tablas de muestras con
cobertura nueva de pruebas).

## Checks aplicables

```bash
just test
just qa
ruff check tools/ && ruff format --check tools/ && ty check tools/
just qa-manifest
```

## Log

- **L1** — 2026-12-15, el owner eligió por `question` **TELEM — excise de pista de telemetría**,
  pidiendo verificar documentación con Context7 y web, usar CodeGraph y esperar la revisión de
  CodeRabbit en el PR.
