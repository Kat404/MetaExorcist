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
  `mdia/hdlr` declara handler `meta` o `subt`, **o** si las descripciones de muestra que sus chunks
  seleccionan de verdad vía `stsc` son `gpmd`, `djmd` o `mett`. Una entrada de telemetría declarada
  en `stsd` pero no seleccionada por ningún chunk no autoriza a borrar una pista de vídeo/audio; una
  pista con descripciones activas mezcladas (telemetría y no telemetría) se rechaza, y una pista con
  handler de telemetría cuyas descripciones activas sean audiovisuales también se rechaza. Los tipos
  salen de la lista `T1` y de las fuentes de arriba; una pista `subt` se trata como portadora de
  telemetría aunque contenga subtítulos normales (los drones escriben GPS en subtítulos y la lista
  del plan la incluye).

- **S4** · **Efecto en `moov`**: cada `trak` de telemetría se sustituye por una caja `free` del
  **mismo tamaño total** con el payload a ceros; no se conserva nada de su `tkhd`, `hdlr`, `stsd` ni
  tablas. El resto del saneado de `moov` (quitar `meta`/`udta`, timestamps a cero, `compressorname`)
  sigue igual y el padder restaura el tamaño original de `moov`. El fichero mantiene exactamente su
  longitud.

- **S5** · **Muestras de telemetría a ceros**: se leen las tablas `stbl` de la pista de telemetría
  (`stsz`/`stz2`, `stsc`, `stco`/`co64`) para calcular el rango absoluto de cada muestra; antes de
  autorizar la máscara se verifica que cada descripción activa referencia mediante `dinf/dref` una
  entrada local self-contained (`url `/`urn ` con flag self-contained), y una referencia externa o
  inválida se rechaza. Durante la copia de `mdat` esos bytes se sobrescriben con `0x00` y el resto de
  `mdat` se copia bit a bit idéntico. Un rango fuera de todo `mdat` o una tabla de telemetría
  inconsistente se rechaza con `IsoBmffParseException` (nunca se declara limpio un fichero con
  muestras sin tratar).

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
tools/acceptance.py
justfile
README.md
AGENTS.md
```

## Tasks

| ID | Tarea | Spec | Ruta | Estado |
|---|---|---|---|---|
| `T1` | `IsoBmffTelemetry`: detección de pista (`hdlr`/`stsd`) y cálculo de rangos de muestras (`stsz`/`stz2`, `stsc`, `stco`/`co64`) con validación; pruebas unitarias (RED antes que GREEN) | S3, S5 | inline | ✅ **Hecho 2026-12-15** — `IsoBmffTelemetry`/`IsoBmffSampleTables`, 8 pruebas |
| `T2` | `IsoBmffMoovSanitizer`: reemplazo del `trak` por `free` zeroed del mismo tamaño y recogida de rangos; prueba en `IsoBmffTelemetryTest` | S4 | inline | ✅ **Hecho 2026-12-15** — `sanitizeWithTelemetry`, rango y `free` same-size |
| `T3` | `IsoBmffFileSanitizer`: puesta a cero de rangos en `mdat` en ambas rutas, spool temporal para `mdat` antes de `moov`, validación y misma salida; pruebas de rutas y fichero | S5, S6 | inline | ✅ **Hecho 2026-12-15** — `SampleRanges`, `StreamingFilePass`, seekable |
| `T4` | Fixture `telemetry-gpmd.mp4` en `mp4-fixtures.py`/generador con autoverificación y `ffprobe`/decodificación; evidencia | S2, S3 | inline | ✅ **Hecho 2026-12-15** — `ffprobe` ve `data,gpmd`; clean sólo `video,avc1`; `framemd5` idéntico |
| `T5` | Checks: `just test`, `just qa`, `ruff/ty`, `just qa-manifest`; verificación independiente; esperar a CodeRabbit en el PR | S1, S4, S5 | inline | ✅ **Hecho 2026-12-17** — PR #85 mergeado en `main` (`c50d11b`); CI/CodeQL/analyze/gate y publish-image verdes sobre `75a4c1a` |

## Progreso

### Work unit — TELEM: excise de telemetría (2026-12-15)

**Qué**: el motor identifica pistas de telemetría (`hdlr` `meta`/`subt` o sample entry `gpmd`/`djmd`/`mett`), sustituye su `trak` en `moov` por un `free` del mismo tamaño con el payload a ceros, y sobrescribe con `0x00` los bytes de sus muestras en `mdat` usando las tablas `stsz`/`stz2`, `stsc`, `stco`/`co64`. El resto de `mdat` se copia bit a bit idéntico; el fichero conserva longitud y offsets.

**Medido**:
- **RED**: `:data-iso:compileTestKotlin` falló por `IsoBmffTelemetry`, `SampleRange` y `sanitizeWithTelemetry` inexistentes; tras implementar, `IsoBmffTelemetryTest` corre **19 pruebas** (detección por hdlr/stsd, `stsz`/`stz2`/`stsc`/`stco`/`co64`, moov antes/después de mdat, mismas bytes en ambas rutas, rango fuera de mdat y tabla inconsistente rechazados, ausencia de `stsz`/`stz2` o `stbl` rechazada, `stsz` constante con conteo absurdo rechazado sin OOM, dos `moov` con telemetría rechazados igual en ambas rutas y sin telemetría siguen saneándose, solapamiento con pista conservada rechazado, fixture real).
- `:data-iso:test` 175 pruebas, `:core:test` 100, `:app:testDebugUnitTest` 75; `just qa` completo en verde (incluye `qa-playback`, `qa-oracle` con la fixture nueva).
- `just qa-oracle-fields` ✓ (`MetaFormat` de `gpmd` está en `EXPECTED` porque la pista se elimina); `just qa-acceptance` ✓ 7 PASS · 0 FAIL · 1 NO PROBADO declarado (criterio 3).
- Fixture `telemetry-gpmd.mp4`: `ffprobe` original ve `video,avc1 | data,gpmd`; saneado sólo `video,avc1`; `rg` no encuentra `gpmf`/`GPS5`/`gpmd` en `clean-`; `framemd5` orig vs clean idéntico.
- `ruff check tools/`, `ruff format --check tools/`, `ty check tools/` ✓; `just lint`/`:data-iso:check` ✓ sin cambios de API pública.

**Decisiones**:
- Detección: `hdlr` `meta` o `subt`, o sample entry `gpmd`/`djmd`/`mett` (S3). Todo `subt` se trata como telemetría; los drones pueden escribir GPS en subtítulos y la lista `T1` lo incluye. `tmcd` y `dbgi` no listados quedan fuera (si `dbgi` usa handler `meta`, lo alcanza la regla de handler).
- `moov`: `trak` de telemetría → `free` del mismo tamaño total con payload a ceros; el padder sigue cubriendo la reducción de `meta`/`udta`.
- `mdat`: sólo se ponen a cero los rangos de muestras de la pista de telemetría; un rango fuera de todo `mdat` o tablas inconsistentes lanzan `IsoBmffParseException` en ambas rutas con el mismo mensaje.
- Streaming: si `mdat` aparece antes de `moov`, se guarda ese tramo en un temporal privado (`metaexorcist-telem-*.tmp`) hasta leer el `moov`, se reproduce con los rangos a ceros y se borra siempre en `finally`; el heap no crece con el fichero.

### Correcciones tras la verificación independiente (2026-12-15)

La verificación read-only devolvió cinco bloqueadores; todos tienen prueba nueva o puerta verde:

- **B1 — falta `stsz`/`stz2`**: una pista de telemetría con tablas de chunks pero sin tabla de tamaños ya no se declara limpia: `IsoBmffSampleTables.ranges` lanza `IsoBmffParseException` en ambas rutas.
- **B2 — `stsz` constante con conteo absurdo**: los rangos se agrupan por chunk y el conteo se valida contra `stsc` antes de reservar memoria; `sample_count = Int.MAX_VALUE` lanza `IsoBmffParseException`, nunca `OutOfMemoryError` (prueba nueva con ambas rutas).
- **B3 — dos `moov` con telemetría**: la ruta streaming podía dejar muestras de un segundo `moov` sin poner a cero. Ahora ambas rutas rechazan con el mismo `IsoBmffParseException` un fichero con más de un `moov` y telemetría; los ficheros con varios `moov` sin telemetría conservan el comportamiento anterior (S7).
- **B4 — `qa-oracle-fields`**: `mat2 -s` reporta `MetaFormat` (`gpmd`) en el original; se clasifica en `EXPECTED` porque TELEM elimina la pista entera. `just qa` no ejecuta `qa-oracle-fields` ni `qa-acceptance` (sí `ci-gate`); ambas se corrieron aparte y quedan verdes.
- **B5 — `qa-acceptance`**: el criterio 5 ahora exige que los `stco`/`co64` de las pistas conservadas sean bit-idénticos en el mismo offset (el de la pista de telemetría desaparece a propósito); el criterio 6 sigue exigiendo el `mdat` bit a bit idéntico salvo SEI o telemetría, y en telemetría comprueba que sólo el tramo de sus muestras queda a cero. `just qa-acceptance` queda 7 PASS · 0 FAIL · 1 NO PROBADO declarado.

### Avisos de CodeRabbit (PR #85, 2026-12-15)

- **Solapamiento con muestras conservadas (Major)**: antes de autorizar la máscara se leen los rangos de todas las pistas `trak` no-telemetría del `moov`; cualquier intersección con un rango de telemetría lanza `IsoBmffParseException` en ambas rutas (`SampleRanges.validateNoRetainedOverlap`), con prueba nueva.
- **Streaming y segundo `moov` (Major)**: cubierto por el rechazo simétrico de B3; un `moov` posterior no puede aportar rangos sobre bytes ya emitidos.
- **Pista de telemetría sin `stbl` (Minor)**: `IsoBmffTelemetry.sampleRanges` ya no devuelve lista vacía cuando falta `mdia/minf/stbl`; se rechaza, y sólo un `stsz`/`stz2` con `count == 0` explícito se considera pista sin muestras. Prueba nueva.
- **Spool temporal (Minor)**: el fichero temporal se crea con permisos de solo propietario `rw-------` en POSIX, se registra con `deleteOnExit` y el borrado comprueba el resultado; la muerte abrupta del proceso queda a la limpieza del directorio temporal del sistema (el staging de la app es #21).
- **Asignación por `sample_count` constante (Minor)**: rangos agrupados por chunk y conteo validado contra `stsc` antes de reservar; sin `OutOfMemoryError` (B2).
- **Reutilización del decodificador**: `IsoBmffTelemetry.u32` y `IsoBmffSampleTables.TableReader.u32` usan el `ByteArray.toBigEndianLong` existente de `IsoBmffHeader.kt`.
- **`acceptance.py` fuera del diff**: los criterios 5 y 6 quedaron adaptados y verdes (B5), sin eximir la fixture de telemetría.

### Segunda revisión de CodeRabbit sobre `0fbe97a` (2026-12-15)

- **Major — `stsz` con `count = 0` pero tablas que describen muestras**: `IsoBmffSampleTables.ranges` ya no devuelve vacío antes de mirar `stsc`/`stco`/`co64`; rechaza un conteo 0 con chunks o entradas de `stsc`, y acepta la pista explícitamente vacía con tablas vacías. Dos pruebas nuevas.
- **Major — escritor concurrente en la ruta seekable**: tras copiar el medio se relee cada `moov` y se compara con los bytes validados; si cambió, se lanza `IsoBmffParseException` y no se publican rangos obsoletos. Prueba nueva con un `IsoBmffSeekableInput` que muta el `moov` durante la copia.
- **Major (rendimiento) — solapamiento de rangos**: `SampleRanges.validateNoRetainedOverlap` hace un barrido con cursor sobre rangos ordenados en vez de un escaneo completo por rango de telemetría; prueba de adyacencia permitida.
- **Minor — fallo de I/O del spool**: `StreamingFilePass` traduce fallos de creación, apertura, copia y cierre del spool temporal a `IsoBmffParseException`, conservando la limpieza en `finally`; prueba nueva con una fuente que falla a mitad de la copia.
- **Minor — `acceptance.py`**: el criterio 5 identifica las pistas de telemetría (handler/sample entry), exige que toda tabla `stco`/`co64` de pistas conservadas siga presente y bit-idéntica, y falla si una tabla de telemetría sobrevive; el criterio 6 comprueba la longitud del `mdat` antes de comparar el tramo de telemetría. `just qa-acceptance` sigue 7 PASS · 0 FAIL · 1 NO PROBADO.
- **Pruebas**: el test de telemetría creció por encima de `LargeClass`; los helpers se movieron a `IsoBmffTelemetryTestSupport.kt` (19 pruebas en `IsoBmffTelemetryTest`).

## Revisión final de CodeRabbit (PR #85, `a53d1d6`)

- **Rendimiento de rangos**: el streaming cachea `SampleRanges.merge` al aceptar el `moov` y reutiliza
  la lista para copiar cada `mdat`, reproducir el spool y validar; `SampleRanges.validate` usa un
  cursor monótono sobre rangos/spans ordenados y `copy` busca el primer rango con búsqueda binaria.
- **Spool seguro**: `createSpoolFile` crea el temporal con `Files.createTempFile` y atributo POSIX
  `rw-------` atómico; en filesystems sin vista POSIX se rechaza con `IsoBmffParseException` en vez
  de crear un fichero legible.
- **Verificación seekable**: la relectura de `moov` en `verifyMoovSnapshots` traduce `IOException` a
  `IsoBmffParseException`, conservando `use` y la comparación de bytes.
- **Test input**: `:core:test` declara `justfile` como input para que un cambio en `qa:` invalide el
  UP-TO-DATE de `JustfileContractTest`.
- **Tradeoff documentado**: la ruta streaming necesita el spool cuando `mdat` precede a `moov` para
  conocer los rangos; un fallo de disco temporal durante esa fase es un límite aceptado (la copia
  directa del base no podía enmascarar muestras sin rewind). En filesystems sin vista POSIX el
  streaming con `mdat` antes de `moov` se rechaza de forma explícita en vez de crear un spool
  legible; es el comportamiento seguro acordado.
- **API pública `IsoBmffMoovSanitizer.sanitize`**: el saneado de un `moov` suelto ya no excisa pistas
  de telemetría (no puede devolver los rangos de muestras para ponerlas a cero); conserva el
  comportamiento del base y solo `sanitizeWithTelemetry`/las rutas de fichero completo hacen TELEM.
  Prueba añadida en `IsoBmffTelemetryTest`.

### Última revisión de CodeRabbit (`6346595599`, 2026-12-17)

- **Major — ambigüedad en la jerarquía del `trak`**: `IsoBmffTelemetry` busca ahora cada hijo
  estructural con `singleChild` (un `mdia` por `trak`, un `hdlr` y un `minf` por `mdia`, un `stbl`
  por `minf`, un `stsd` por `stbl`); más de uno lanza `IsoBmffParseException` antes de autorizar la
  excisión. `IsoBmffSampleTables.ranges` rechaza también tablas de muestras duplicadas
  (`stsz`/`stz2`/`stsc`/`stco`/`co64`) y pares conflictivos `stsz`+`stz2` o `stco`+`co64`, en vez
  de quedarse con una y dejar que la ignorada describa bytes que sobreviven.
- **Major — sample entry con `largesize`**: `IsoBmffTelemetry.sampleEntryTypes` decodifica las
  entradas `stsd` con `IsoBmffHeader.read`, así una entrada `size == 1` + `largesize` (`gpmd`) se
  clasifica como las ordinarias; una entrada truncada, con `size == 0` o una declaración imposible
  se rechaza con `IsoBmffParseException` en vez de tratarse como no-telemetría.
- **Pruebas (RED → GREEN)**: `IsoBmffTelemetryStructuresTest` (4 pruebas) cubre la entrada extendida
  y su control de tamaño ordinario en ambas rutas, `trak` con dos `mdia`, `mdia` con dos `minf`,
  `minf` con dos `stbl`, `stbl` con dos `stsd` y tablas duplicadas/conflictivas en ambas rutas. Antes
  de implementar, las pruebas de largesize y ambigüedad fallaron (21 pruebas, 2 fallos).

## Revisión de CodeRabbit `6383476380` (2026-12-17)

- **Major — descripción activa vs declarada**: `IsoBmffSampleTables.map` devuelve los índices de
  descripción seleccionados por `stsc`; una pista no-handler solo se excise si **todas** las
  descripciones activas son de telemetría, las mezcladas se rechazan (`ambiguous`) y una entrada
  `gpmd` no usada deja intacta una pista de vídeo activa. Una pista con handler de telemetría cuyas
  descripciones activas sean audiovisuales (`avc1`, `mp4a`, ...) se rechaza con error explícito.
- **Major — referencia de datos local**: antes de autorizar la máscara, `requireLocalData` exige
  `dinf/dref` y que cada descripción activa apunte a una entrada self-contained (`url `/`urn ` flags
  bit 0); una referencia externa o inválida se rechaza para no poner a cero bytes locales ajenos.
- **Trivial — serializador de cabecera extendida**: `stsdExtended` del soporte de pruebas construye
  un `IsoBmffBox` con `size = 1` y lo serializa con `IsoBmffBox.write`.
- **Fixture**: `tools/mp4-fixtures.py` escribe `data_reference_index = 1` en la entrada `gpmd` de la
  pista sintética (antes 0), coherente con el `dref` local que ya generaba; fixtures regeneradas.
- **Pruebas nuevas** en `IsoBmffTelemetryStructuresTest` (4): entrada no usada no borra vídeo,
  descripciones activas mezcladas rechazadas, handler de telemetría con descripción audiovisual
  rechazado, y referencia de datos externa rechazada; todas en ambas rutas.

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

- **L2** — 2026-12-15, corrección de los bloqueadores B1–B5 de `gentle-ai-verify` sobre `feat/telem` (PR #85): rechazo de pistas sin `stsz`/`stz2`, conteo constante absurdo sin OOM (rangos por chunk), rechazo simétrico de dos `moov` con telemetría, `MetaFormat` en el allowlist de `qa-oracle-fields` y criterios 5/6 de `acceptance.py` adaptados a la pista de telemetría eliminada. Evidencia: `:data-iso:test` 167 · `:core:test` 99 · `:app:testDebugUnitTest` 75; `just qa`, `just qa-oracle-fields` y `just qa-acceptance` verdes; herramientas `ruff`/`ty` verdes.
- **L3** — 2026-12-15, primera revisión de CodeRabbit sobre `feat/telem`: se añade rechazo de solapamiento entre rangos de telemetría y pistas conservadas, rechazo de pista de telemetría sin `stbl`, endurecimiento del spool temporal (permisos de propietario, `deleteOnExit`, borrado comprobado) y reutilización de `ByteArray.toBigEndianLong`; `acceptance.py` ya cumplía el criterio 5/6 corregido. Pendiente: recheck final y nueva pasada de CodeRabbit sobre el HEAD.

- **L4** — 2026-12-15, segunda revisión de CodeRabbit sobre `feat/telem` (PR #85, commit `0fbe97a`): se corrigen el falso vacío de `stsz` con `count = 0` y tablas de chunks, el riesgo de rangos obsoletos ante modificación concurrente del `moov` en la ruta seekable (relectura y comparación antes de devolver), el coste del chequeo de solapamiento (barrido con cursor), la traducción de fallos del spool temporal a `IsoBmffParseException` y los criterios 5/6 de `acceptance.py`. Verificación local: `just qa`, `just qa-acceptance`, `:data-iso:check :core:check`, `ruff` y `ty` verdes; pendiente recheck independiente y nueva pasada de CodeRabbit.

- **L5** — 2026-12-15, revisión final de CodeRabbit sobre `feat/telem`: se cachean los rangos
  fusionados en streaming, se cambian `validate`/`copy` a recorrido monótono/búsqueda binaria, el
  spool se crea atómicamente con permisos POSIX de propietario (y se rechaza fuera de POSIX), la
  relectura de verificación traduce `IOException` a `IsoBmffParseException` y `:core:test` declara
  `justfile` como input. `just qa` verde.

- **L6** — 2026-12-15, revisión posterior de CodeRabbit (arquitectura): se separa el TELEM de
  `IsoBmffMoovSanitizer.sanitize` (moov suelto) para no ocultar una pista cuyas muestras no puede
  vaciar; el spool de streaming sigue rechazándose en filesystems no POSIX (tradeoff de seguridad
  documentado). `:data-iso:check :core:check` y `just qa` verdes.

- **L7** — 2026-12-17, corrección de los dos majors de la revisión CodeRabbit `6346595599`:
  ambigüedad de jerarquía (`singleChild` en `mdia`/`hdlr`/`minf`/`stbl`/`stsd` y tablas únicas y no
  conflictivas en `IsoBmffSampleTables`) y sample entry con `largesize` (`IsoBmffHeader.read` en
  `IsoBmffTelemetry.sampleEntryTypes`, rechazo de entradas malformadas). RED observado en
  `IsoBmffTelemetryStructuresTest` (2 fallos/21) y luego 4 pruebas nuevas verdes; evidencia local:
  `:data-iso:check :core:check` ✓, `just qa` ✓, `just qa-acceptance` ✓ (7 PASS · 0 FAIL · 1 NO
  PROBADO declarado). Pendiente: push, CI y merge del PR #85.

- **L8** — 2026-12-17, corrección de los dos majors y el trivial de la revisión CodeRabbit
  `6383476380`: descripciones activas vía `stsc` (S3) y verificación de referencia local
  `dinf/dref` (S5); fixture `gpmd` con `data_reference_index = 1` y regenerada; 4 pruebas nuevas
  (8 en `IsoBmffTelemetryStructuresTest`). Evidencia local: `:data-iso:check :core:check` ✓, `just
  qa` ✓, `just qa-acceptance` ✓ (7 PASS · 0 FAIL · 1 NO PROBADO), `ruff`/`format`/`ty` ✓.

- **L9** — 2026-12-17, PR #85 mergeado en `main` (`c50d11b`) con `d093b9f` y `75a4c1a`; CI,
  CodeQL, analyze y gate verdes sobre `75a4c1a`, y `just qa` verde en `main` tras ambos merges.
  CodeRabbit revisó `d093b9f` (revisión `6383476380`) y para `75a4c1a` quedó en `skipping`
  (`manual review required for this OSS repository`); no quedan hallazgos abiertos. Rama
  `feat/telem` eliminada.

## Estado final (2026-12-17)

- **PR #85** (`feat/telem`): **mergeado** en `main` (`c50d11b`); commits `d093b9f` y `75a4c1a`
  incluidos. Rama local y remota eliminada.
- Hallazgos menores ya atendidos/documentados: `sanitize` público de `moov` deja visible la pista de
  telemetría (solo el pasillo de fichero excise), spool atómico POSIX (rechazo en no-POSIX), caché de
  rangos, cursor/binaria, `verifyMoovSnapshots` traduce IOException y `justfile` es input de
  `:core:test`.
