# ISO-1.7 — HEIC/HEIF (vertical 3)

> Objetivo: limpiar metadata de fotos HEIC/HEIF sin re-codificar la imagen ni mover sus bytes: quitar
> los items `Exif` y los `mime` XMP (`application/rdf+xml`) de `meta/iinf`/`iloc`/`iref` y poner a
> cero sus bytes en `mdat`/`idat`, conservando tamaño de fichero y offsets de los items de imagen.
> Rama `feat/iso-1-7-heic`; entrega en PR; runner `just qa`.

## Specs

- **S1** · Del owner, respuesta a la `question` del 2026-12-17, verbatim:

  > ISO-1.7 HEIC — vertical de motor

- **S2** · De `odd/tasks/iso-bmff-engine.md` fila `ISO-1.7`, verbatim:

  > HEIC: `meta`/`iinf`/`iloc`/`iref`, items `Exif` y `mime`

- **S3** · De `investigation.md` H3.d, verbatim:

  > HEIC/HEIF usa la misma especificación ISO-BMFF que MP4/MOV: `meta` con `iinf`, `iloc`, `iref`;
  > los datos Exif residen en un item tipo `Exif`; XMP en un item `mime`.

- **S4** · **Alcance confirmado por el owner** (respuesta a la `question` del 2026-12-17, verbatim):

  > Exif + XMP, fixture real, meta padded (Recommended)

  - limpiar items `Exif` y `mime` con `content_type` XMP (`application/rdf+xml`), incluidos los
    `mime` XMP con `content_encoding` no vacío;
  - conservar las imágenes codificadas (`hvc1`, `grid`, tiles, miniaturas), el resto de items y cajas,
    y la geometría del fichero (mismos offsets/tamaños de items no-metadato);
  - borrar las entradas de metadata de `iinf`/`iloc`/`iref` y rellenar `meta` con `free` hasta su
    tamaño original, poniendo a cero los bytes de los items de metadata en `mdat` o `idat`;
  - ambas rutas de lectura (seekable y streaming) producen los mismos bytes;
  - `FileFormat.HEIF` deja de lanzar `FormatNotYetSupported` en `Sanitizer` y devuelve
    `FileFormat.HEIF`; la app muestra un mensaje de foto/HEIC limpiado;
  - aceptar HEIC/HEIF con brands de la lista `HEIF_BRANDS` ya reconocida por `FormatDetector`.

- **S5** · **Fixture**: HEIC real generado con `heif-enc` (libheif 1.23.7) y metadatos escritos con
  `exiftool` 13.68 (Exif con GPS/cámara y XMP `dc:Description`); el generador verifica que
  `exiftool` ve los campos antes de limpiar y que la imagen conserva bytes/decodificación. Si el
  toolchain de CI no lleva `heif-enc`, se añade `libheif` pineado a `Containerfile.ci` con la misma
  verificación de versión que `ffmpeg`/`exiftool`.

- **S6** · **Rechazos**: un `meta` de imagen sin `hdlr` `pict`, un `iinf`/`iloc`/`iref`/`infe`
  malformado, un item de metadata con `construction_method` desconocido o un rango fuera de
  `mdat`/`idat` lanza `IsoBmffParseException` en ambas rutas; nunca se devuelve limpio un HEIC con
  metadata sin localizar.

## Fuera de alcance (explícitamente)

| No | Por qué |
|---|---|
| Re-codificar HEVC o tocar píxeles | El objetivo es no re-codificar; los items de imagen se copian byte a byte |
| C2PA/Content Credentials (`uuid`), ICC/`colr`, `pitm`/descripciones no Exif-XMP | S4/S2 nombran items `Exif` y `mime`; otros metadatos se deciden aparte |
| HEIC con `construction_method = 2` (items derivados de items) para metadata | Se rechaza; no se asume |
| Convertir HEIC a JPEG o mostrarlo | La app solo limpia el fichero elegido por SAF |
| AVIF/fMP4/ISO-1.6 | Siguen fuera de esta vertical |

## Superficie de edición autorizada (propuesta)

```
odd/tasks/heic-iso-1-7.md
odd/tasks/iso-bmff-engine.md
odd/tasks/core-and-app.md
data-iso/src/main/kotlin/com/metaexorcist/data/iso/**
data-iso/src/test/kotlin/com/metaexorcist/data/iso/**
core/src/main/kotlin/com/metaexorcist/core/Sanitizer.kt
core/src/main/kotlin/com/metaexorcist/core/FormatDetector.kt
core/src/test/kotlin/com/metaexorcist/core/**
app/src/main/kotlin/com/metaexorcist/app/UserMessage.kt
app/src/test/kotlin/com/metaexorcist/app/UserMessageTest.kt
app/src/test/kotlin/com/metaexorcist/app/CleanFileTest.kt
tools/generate-fixtures.sh
tools/heic-fixtures.py
tools/acceptance.py
Containerfile.ci
.github/workflows/ci.yml
justfile
README.md
AGENTS.md
```

## Tasks

| ID | Tarea | Spec | Ruta | Estado |
|---|---|---|---|---|
| `T1` | Fixture HEIC real con Exif+GPS y XMP (`heif-enc` + `exiftool`), verificación previa y `libheif` pineado si falta en CI | S5 | inline | ✅ **Hecho 2026-12-17** — `tools/heic-fixtures.py` + `heic-metadata.heic` (5548 B, md5 `dccad6cc…` determinista); `Containerfile.ci` pinea `libheif=1.23.7` y verifica `heif-enc`/`heif-info` |
| `T2` | Parser de `meta` HEIC: `hdlr` `pict`, `iinf`/`infe` (versiones 2/3), `iloc` (v0–2, métodos 0/1), `iref`, `idat`/`mdat`; detección de items `Exif` y `mime` XMP | S2, S3, S6 | inline | ✅ **Hecho 2026-12-17** — `HeifMetaParser`/`HeifByteReader` (v0–2, campos 0/4/8, `infe` 2/3, `iref` 0/1) |
| `T3` | Sanitizer HEIC: elimina entradas `iinf`/`iloc`/`iref`, rellena `meta` con `free` hasta el tamaño original y devuelve rangos a cero en `mdat`/`idat`; no toca items de imagen | S4, S6 | inline | ✅ **Hecho 2026-12-17** — `HeifMetaSanitizer`/`HeifMetadataRanges`/`HeifMetaRewriter`; `idat` a ceros in-place y `free` al final de `meta` |
| `T4` | Integración en `IsoBmffFileSanitizer`/`Sanitizer` para `FileFormat.HEIF`, paridad streaming/seekable, mensaje de app y README | S4 | inline | ✅ **Hecho 2026-12-17** — `IsoHeifFileSanitizer` en ambas rutas, `Sanitizer` devuelve `FileFormat.HEIF`, spool si `mdat` precede a `meta`, mensaje de app y README actualizados |
| `T5` | Pruebas (RED→GREEN): fixture real limpia Exif/XMP, imagen intacta, idat y mdat, dos rutas mismas bytes, rechazos, propiedad jqwik de parser | S3–S6 | inline | ✅ **Hecho 2026-12-17** — 5 tests de sanitizer, 8 métodos de rechazo (27 casos), 3 propiedades jqwik a 300 intentos, 3 tests de fachada y mensaje de app |
| `T6` | Checks: `just qa`, `just qa-acceptance`, `ruff`/`ty`, verificación independiente (Risk items 1/6) | S4–S6 | inline | ✅ **Hecho 2026-12-17** — `just qa` y `just qa-acceptance` verdes; `gentle-ai-verify`: 2 blockers corregidos (versión `libheif` en CI y OOM por extents en `iloc`) y recheck sin bloqueadores; selector CI ampliado a `libheif 1.23.7` |

## Risk

Risk: item 1 (datos del usuario: bytes de la foto y offsets de items deben quedar intactos; metadata
cero) y item 6 (parser de estructura HEIF nueva con cobertura de pruebas; malformados rechazados).

## Checks aplicables

```bash
just test-one <Clase>
ruff check tools/ && ruff format --check tools/ && ty check tools/
just qa
just qa-acceptance
```

## Log

- **L1** — 2026-12-17, el owner eligió por `question` `ISO-1.7 HEIC — vertical de motor` tras
  cerrar #48. Exploración inicial: `Sanitizer` reconoce `FileFormat.HEIF` y lo rechaza con
  `FormatNotYetSupported`; no hay parser HEIC; `heif-enc` (libheif 1.23.7) y `exiftool` 13.68 están
  en el host y generan un HEIC real con Exif+GPS+XMP; `Containerfile.ci` aún no instala `libheif`.
  Pendiente confirmar S4 (alcance Exif/XMP y fixture con `libheif` en CI) antes de escribir código.

- **L2** — 2026-12-17, el owner confirmó el alcance por `question`: `Exif + XMP, fixture real,
  meta padded (Recommended)`. Se autoriza implementar T1–T6 en `feat/iso-1-7-heic`, con
  `libheif` pineado en `Containerfile.ci` si el fixture real lo necesita.

- **L3** — 2026-12-17, T1–T6 implementados en `feat/iso-1-7-heic` (sin commit; lo cierra el parent).
  **Fixture**: `tools/heic-fixtures.py` genera `heic-metadata.heic` con `heif-enc` (`libheif 1.23.7`)
  y `exiftool` 13.68; dos ejecuciones dan 5548 bytes y md5 `dccad6cc51a9deac1285d7d49a34a488`; los
  fixtures previos no cambian y solo aparece el nuevo más `MANIFEST.md`. `Containerfile.ci` añade
  `libheif=1.23.7` pineado, `libpng` sin pin y comprueba `heif-enc`/`heif-info` 1.23.7 en el build.
  **Motor**: parser separado (`HeifByteReader`, `HeifMetaParser`), rangos (`HeifMetadataRanges`),
  reconstrucción con `free` (`HeifMetaRewriter`) y fachada `IsoHeifFileSanitizer` con ruta streaming
  (spool si `mdat` precede a `meta`) y seekable; `Sanitizer` despacha `FileFormat.HEIF` por ambas
  puertas y devuelve `FileFormat.HEIF`. **API**: solo se añade `IsoHeifFileSanitizer` con
  `sanitizeReporting` y `sanitizeSeekableReporting` a `data-iso/api/data-iso.api`; `core.api` no
  cambia. **Verificación externa del fixture limpio**: `heif-info` lo lee como imagen 160x120 id 1
  con `metadata: none` y un `free`; `heif-dec` decodifica 28832 bytes; `exiftool` no ve Make, Model,
  GPS ni XMP; los bytes del item de imagen y los tamaños/offsets de cajas no cambian.
  **Checks observados**: `just test-fresh` ✅ (RC=0), `just check` ✅ (RC=0, detekt/ktlint/ABI/Kover),
  `ruff check tools/ && ruff format --check tools/ && ty check tools/` ✅ (RC=0), `just qa` ✅
  (RC=0), `just qa-acceptance` ✅ (RC=0, 7 PASS · 0 FAIL · 1 NO PROBADO; el criterio 7 añade
  `IsoHeifSanitizerTest` y suma 15 pruebas de paridad). Verificación independiente de Risk items 1/6:
  no lanzada por este subagente; queda al parent/revisión nativa.

- **L4** — 2026-12-17, verificación independiente (`gentle-ai-verify`): S1–S4 y Risk 1 PASS; S5/S6 y
  Risk 6 con **2 blockers**: (1) los checks de `Containerfile.ci` y la extracción de versión de
  `generate-fixtures.sh` esperaban `libheif version: 1.23.7` pero `heif-enc/info --version` imprime
  `1.23.7` en la primera línea; (2) un `iloc` de 2799 B con 100 items × 65535 extents de campos
  cero causaba `OutOfMemoryError` en ambas rutas. Avisos: falsa superposición de rango cero en
  `idat`, `infe uri ` rechazado, `CleanFileTest` con narrativa HEIF obsoleta, `just doctor` sin
  `heif-*`. **Corrección en lote único**: checks `grep -qx '1\.23\.7'` + `head -1` en el manifiesto;
  `validateExtentBudget` rechaza `bytesPerExtent == 0` con extents y `extentCount * bytesPerExtent >
  remaining` (extraído top-level para detekt); `refuseOverlap` filtra rangos vacíos y comprueba
  ambos límites; `parseInfe` acepta `uri ` con `item_uri_type`; `just doctor` verifica
  `heif-enc`/`heif-info`/`heif-dec`; `CleanFileTest` usa `ISO_BMFF`. Pruebas de regresión
  `IsoHeifRegressionProbesTest` (2) añadidas.

- **L5** — 2026-12-17, recheck de `gentle-ai-verify`: **ambos blockers resueltos, sin problemas
  restantes en el área corregida**; advs 3/4/7 confirmados resueltos; probes propios en scratch
  (100×65535 extents → `IsoBmffParseException` en ~11 ms, sin OOM; versión `libheif` rc=0). El
  selector de `ci.yml` se amplió además para exigir `libheif=1.23.7` en la imagen publicada
  (leído de `Containerfile.ci`) o reconstruirla desde el checkout; `CiContractTest` actualizado y
  verde. Evidencia local final: `just doctor` (heif 1.23.7), `just fixtures` (MANIFEST
  `heif-enc 1.23.7`), `just qa` y `just qa-acceptance` verdes, `ruff`/`format`/`ty` verdes.
