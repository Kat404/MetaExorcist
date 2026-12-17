# Auditoría de endurecimiento previa a 0.1.0

> Rama `main` (`ce1da79`) · auditoría **read-only** (sin tocar código fuente; solo se escriben los
> planes/registros bajo `odd/tasks/`). Runner: `just`; indexador: CodeGraph (`.codegraph/`), 122
> ficheros / 2 381 nodos. Lente complementaria: `ponytail-review` (correcto, seguro, aguanta carga,
> probado, rápido, lean). Fecha: 2026-12-17.

## Specs

- **S1** · Auditoría profunda (`deep`) en las 9 categorías del playbook de improve: correctness/bugs,
  security, performance, test coverage, tech debt & architecture, dependencies & migrations, DX &
  tooling, docs y direction.
- **S2** · Toda afirmación lleva evidencia `ruta:línea` y un caso concreto; sin valoraciones sin
  evidencia. Formato de hallazgo del playbook (`[CATEGORY-NN]`, Evidence, Impact, Effort, Risk,
  Confidence, Fix sketch).
- **S3** · CodeGraph es el indexador y buscador principal (`codegraph explore` / tool); `rg` solo
  para búsquedas acotadas.
- **S4** · La revisión aplica además la lente `ponytail-review`: correcto, seguro, aguanta la carga
  esperada, testeado, rápido y lean (borrar/reusar/stdlib/yagni/merge/split).
- **S5** · Todo el registro vive en `odd/tasks/` (no se usa `plans/`): el plan de cada hallazgo
  seleccionado es autocontenido para un ejecutor sin contexto, con comandos y criterios verificables.
- **S6** · Se respetan las decisiones ya cerradas (no se reabren): `ISO-1.9` SEI sin cablear (hueco
  acotado por `qa-sei`), `ISO-1.6` fMP4 descartado, parser JPEG propio sin `ExifInterface`, dos
  modos de guardado, modal por tanda, sufijo `-cleaned`, fichero no escribible se salta en
  replacement, cancelar = no-op absoluto, omisión persistente solo en modo copia, replacement solo
  sobre el destino elegido, spool temporal aceptado, cero permisos runtime, sin FFmpeg/NDK, CI Arch
  con versiones pineadas.
- **S7** · Entregable: tabla de hallazgos priorizada por apalancamiento (impacto ÷ esfuerzo,
  descontado por confianza y riesgo), hallazgos de dirección aparte, y planes ODD para los
  seleccionados.

## Tasks

| ID | Tarea | Spec | Ruta | Estado |
|---|---|---|---|---|
| `T1` | Recon: estado, docs, decisiones, mapa de código | S1–S6 | inline | ✅ **Hecho 2026-12-17** — git, README, CHANGELOG, AGENTS.md, odd/tasks, codegraph |
| `T2` | Auditoría paralela por categorías (7 subagentes read-only) | S1–S4 | delegada | ✅ **Hecho 2026-12-17** — correctness, security, perf, tests, debt, DX, docs/direction |
| `T3` | Vetado de hallazgos (abrir código citado, dedupe, descartar by-design) | S2, S6 | inline | ✅ **Hecho 2026-12-17** — 1 rechazado (DX-02), duplicados fusionados |
| `T4` | Priorización y selección del owner | S7 | inline | ✅ **Hecho 2026-12-17** — owner eligió «P1 crítico + gate (Recommended)»: #1–#9, sin #10 |
| `T5` | Planes ODD autocontenidos en `odd/tasks/` | S5, S7 | inline | ✅ **Hecho 2026-12-17** — ejecutado como `odd/tasks/pre-release-hardening.md` (rama `fix/pre-release-hardening`, commits `dbe7eb6`…`5d1ee37`) |

## Hallazgos vetados (prioridad por apalancamiento)

### P1 — antes de 0.1.0 (crítico / alto apalancamiento)

| # | Hallazgo | Categoría | Impacto | Esfuerzo | Riesgo | Confianza | Evidencia |
|---|---|---|---|---|---|---|---|
| 1 | **Metadatos fuera de `moov` y en `uuid` sobreviven** | correctness / privacy | Un `meta`/`udta`/`uuid` de nivel fichero (XMP) o un `uuid` dentro de `moov` se copia intacto en ambas rutas y la app reporta «limpio»; el oráculo solo cubre `moov/meta` y `moov/udta` | M | MED (offsets `stco`/`co64`: sustituir por `free` a ceros del mismo tamaño) | HIGH | `IsoBmffFileSanitizer.kt:112-141,209-223`; `IsoBmffMoovSanitizer.kt:151,248-268`; `README.md:23` |
| 2 | **XMP HEIC con `content_type` con parámetros sobrevive** | security / privacy | `application/rdf+xml; charset=utf-8` u otra grafía no se reconoce como metadato y la app dice que limpió; no falla cerrado | S | LOW | MED/HIGH | `HeifMetaParser.kt:10-16`; `HeifMetaSanitizer.kt:19`; `IsoHeifFileSanitizer.kt:74` |
| 3 | **Backup automático expone URIs y nombres de recuperación** | security / privacy | `allowBackup` por defecto sube `content://…` y nombres a la nube del usuario; contradice «nada sale del dispositivo» | S | LOW | HIGH | `app/src/main/AndroidManifest.xml:30-41`; `Recovery.kt:73`; `MainViewModel.kt:322`; `Staging.kt:8-10` |
| 4 | **Cabecera JPEG sin tope + lectura de 1 byte + copias** | correctness / security / perf | Un fichero con magia JPEG y sin `SOS` agota memoria; una lectura de 1 byte en `readHeader` lanza `IndexOutOfBounds` (`copyOfRange(-1,1)`); `moov`/`meta` se materializan hasta `Int.MAX_VALUE` | M/S | LOW/MED | HIGH | `JpegSanitizer.kt:109,123-128,156-191`; `Sanitizer.kt:232-243`; `IsoBmffBox.kt:87-100,127-132` |
| 5 | **CI no ejecuta los tests de `:app` ni `test-sdk`; `test-one` no ve `app`; `clean` no borra `app/build`** | tests / dx | 75 tests de app (recovery, replacement, cancelación, nombres) pueden romperse con CI verde; `just test-one BatchFlowTest` falla; `just clean` deja APK/manifiestos obsoletos | S | LOW | HIGH | `justfile:196-198,221-242,674,661-687` |
| 6 | **Criterio 8 (1 GiB) corre en cada PR pese al contrato `qa-large`** | tests / dx | Cada PR paga generar/sanear 1 GiB sin el chequeo de 6 GiB de disco; `qa-large.yml` y su test proclaman que no corre en PR | S/M | MED | HIGH | `tools/acceptance.py:286-301,342-347`; `justfile:678`; `.github/workflows/qa-large.yml:3-5`; `QaLargeWorkflowContractTest.kt:23-27` |
| 7 | **El generador de fixtures traga el fallo de derivados** | tests / dx | `mp4-fixtures.py` o `python3` ausente solo avisan y `just fixtures` sale 0 con fixtures derivados (telemetría, SEI, stz2) ausentes | S | LOW | HIGH | `tools/generate-fixtures.sh:822-829` (vs `:552-558`) |
| 8 | **README/SECURITY/AGENTS describen una app sin pantalla y comandos falsos** | docs | Onboarding y reporte de seguridad leen que la app no existe; `just test` dice no necesitar SDK; `qa-sei` «no falla»; coverage/tests obsoletos | S | LOW | HIGH | `README.md:10-12,56-59,79-80,102,139-140`; `SECURITY.md:34-36,44-45`; `AGENTS.md:42,151,156,160,171,223,342` |
| 9 | **CHANGELOG omite HEIC/TELEM/pantalla y aún dice «no screen yet»** | docs | Las notas de 0.1.0 (#28) sub-reportarían lo principal y repetirían una afirmación falsa | S | LOW | HIGH | `CHANGELOG.md:8-52` |
| 10 | **Sin build/signing de release ni workflow de release (#28)** | dx / direction | `versionName=0.1.0` existe pero no hay `buildTypes`/firma/artefacto con SHA-256; publicar sigue siendo decisión del owner | M/L | MED | HIGH | `app/build.gradle.kts:12-28`; `.github/workflows/`; `investigation.md:766-788` |

### P2 — endurecimiento de calidad / gate

| # | Hallazgo | Categoría | Impacto | Esfuerzo | Riesgo | Confianza | Evidencia |
|---|---|---|---|---|---|---|---|
| 11 | **Diagnósticos capturados se pierden con `bash -e`** | dx | En `qa-files` un Gradle rojo aborta antes de imprimir `$out`; `coverage` manda salida a `/dev/null`; rutas sin comillas rompen con espacios | S | LOW | HIGH | `justfile:8,146,149,280,301,304,311,324,326,434` |
| 12 | **`moov` con `largesize` lanza `IllegalArgumentException`** | correctness | Se reporta `ReadFailed` genérico en vez de `MalformedFile`; el KDoc promete `IsoBmffParseException` | S | LOW | HIGH | `IsoBmffMoovPadder.kt:64-72`; `Sanitizer.kt:161-174` |
| 13 | **La limpieza del temporal puede tapar el error real** | correctness | Si `Files.deleteIfExists` falla, escapa `IOException`/`SecurityException` en vez de la `SanitizationException` original | S | LOW | HIGH | `Sanitizer.kt:86-109` |
| 14 | **Cancelación no se comprueba antes de escribir el documento final** | correctness | Tras limpiar, aún se copia el fichero completo al proveedor aunque el ViewModel esté cancelado; el KDoc dice que se comprueba antes de cada escritura | S | LOW | MED | `MainViewModel.kt:45-47,357,398-410` |
| 15 | **Modo copia escribe/lee dos veces vía staging temporal** | perf | Cada fichero (por defecto) se escribe a temporal y se relee al documento SAF; 1 GiB = doble disco/I/O | S | MED | HIGH | `MainViewModel.kt:330-371,398-410` |
| 16 | **CI repite suites/compilaciones varias veces** | perf / dx | `test-fresh`, `coverage`, `qa-acceptance`, probes y `build` relanzan Gradle y `--rerun-tasks`; alarga cada PR sin señal nueva | M | MED | HIGH | `justfile:434,661-687`; `tools/acceptance.py:232-283` |
| 17 | **Property tests no cubren `sanitizeFile` ni entradas estructuradas HEIC/MP4** | tests | Un escape no-domain por la fachada de fichero o por `ftyp`+payload no lo detecta la propiedad que promete «solo vocabulario de dominio» | M | LOW | HIGH | `SanitizerProperties.kt:43-103`; `IsoHeifParserProperties.kt:24-57` |
| 18 | **`MainViewModel` (rollback/recovery/cancelación) sin test JVM** | tests / debt | La lógica de seguridad del flujo (crear/borrar documento, ids provisionales, `finishFailure`) no se puede ejercitar sin dispositivo | M | MED | MED | `MainViewModel.kt:52-498`; `app/src/test/` |
| 19 | **Scripts de gate sin tests negativos; tests de contrato grepean prosa; `acceptance.py` decide por stdout** | tests / dx | Un detector roto puede imprimir «cero permisos»/PASS; el contrato falla por redacción y pasa por semántica; un cambio de log de Gradle confunde PASS/FAIL | M | LOW | HIGH | `tools/qa-manifest.py:49-115`; `tools/acceptance.py:248-283`; `QaLargeWorkflowContractTest.kt:63-90`; `JustfileContractTest.kt:21-45`; `CiContractTest.kt:121-183` |
| 20 | **`just doctor` no comprueba python3/ruff/ty/podman ni paridad de pins** | dx | Host o imagen publicada con ffmpeg/exiftool distintos pasan el doctor/selector y solo fallan (o cambian bytes) a mitad del gate | S | LOW | HIGH | `justfile:60-108`; `.github/workflows/ci.yml:77-86`; `Containerfile.ci:54,59,62` |
| 21 | **Cadena de suministro de CI floja** | security / dx | Acciones por tag mutable, `archlinux:latest`, wrapper sin `distributionSha256Sum`, token en `run:`, `publish-image` sin `concurrency` | S | LOW | HIGH | `.github/workflows/*.yml`; `Containerfile.ci:34`; `gradle-wrapper.properties:3`; `publish-image.yml:42-56` |
| 22 | **Registros/docs desfasados (coverage, spool, API de `:app`, próximos pasos, ISO-1.8)** | docs | `just odd` imprime como actuales #29/#48 abiertos, V1 necesita ExifInterface, ISO-1.8 ausente; `SECURITY.md` niega el spool | S/M | LOW | HIGH | `README.md:79-80`; `AGENTS.md:156,342`; `SECURITY.md:34-36`; `odd/tasks/core-and-app.md:6,171-179`; `iso-bmff-engine.md:90,148-155,478-501`; `iso-1-9-sei.md:332-364`; `justfile:375-376` |
| 23 | **`investigation.md` da por cerrados diseños ausentes** | docs | Compose/Material, Robolectric, Konsist, `values-es/`, D5/D6 figuran ✅ sin código ni dependencias | S | LOW | MED | `investigation.md:699-728` |
| 24 | **`UnsupportedMediaException` muerta en API pública** | debt | Clase pública nunca lanzada, congelada en `core.api`, con comentario falso | S | LOW | HIGH | `FormatDetector.kt:165-168`; `core/api/core.api:151-153` |
| 25 | **Limpieza lean: dependencia muerta, traducción triplicada, regex duplicada** | debt | `androidx-core-ktx` sin usar; tres copias de normalización de fallos; `STRUCTURAL` repetido en dos recetas | S | LOW | HIGH | `gradle/libs.versions.toml:25,30`; `CleanFile.kt:60-83`; `ReplaceFile.kt:68-78`; `MainViewModel.kt:292,309,334,424`; `justfile:360,466` |
| 26 | **Amplificación de parseo/copias en `moov`/HEIF/telemetría/tablas** | perf | Reparsea subárboles de `trak`, reparsea el `moov` ya sanado en el padder, copia payloads por nivel y asigna por muestra | M | LOW/MED | HIGH | `IsoBmffTelemetry.kt:78-148`; `IsoBmffMoovPadder.kt:96-101`; `IsoBmffMoovSanitizer.kt:233-268`; `IsoBmffSampleTables.kt:206-260` |
| 27 | **Deriva y duplicación del pase streaming ISO-BMFF/HEIF** | debt | ~145 líneas casi copiadas; HEIF no incrementa `writtenBytes` y drena con `file.length()` | M | MED | HIGH | `IsoHeifFileSanitizer.kt:98-242,165-178,222-234`; `IsoBmffFileSanitizer.kt:160-305` |
| 28 | **ABI pública expone parsers internos que `:app` no consume** | debt | Refactor interno obliga a cambio de ABI; contradice el comentario de `:app` y AGENTS | M | MED | HIGH | `data-iso/api/data-iso.api:7-100`; `core/api/core.api:1-22,95-122`; `app/build.gradle.kts:37-39` |
| 29 | **Lint sin cubrir `:app`, shell ni YAML** | dx | Sin feedback local en Kotlin Android, scripts y workflows (CodeRabbit es manual con <10 estrellas) | M | LOW/MED | HIGH | `justfile:170-175,417-420`; `tools/lint.sh`; `app/build.gradle.kts` |
| 30 | **Soporte de test duplicado entre módulos y probe HEIC permanente** | debt | `SyntheticFixtures` casi igual en `:core` y `:data-iso`; `QaHeicProbe` permanente vs probe temporal | S | LOW | HIGH | `core/src/test/.../SyntheticFixtures.kt`; `data-iso/src/test/.../SyntheticFixtures.kt`; `QaHeicProbe.kt`; `tools/qa-image-probe.kt` |

### P3 / diferido

- **PERF-05** — Ruta seekable desde SAF para evitar el spool de `mdat` (L, MED): `IsoBmffFileSanitizer.kt:214-261`, `IsoHeifFileSanitizer.kt:149-200`, `CleanFile.kt:44`, `Sanitizer.kt:119-128`.
- **PERF-04** — Concurrencia de lote: considerada y diferida; multiplica disco/memoria temporal en teléfono y no está medida (`MainViewModel.kt:57,266-272`).
- **PERF-07** — Imagen publicada: comentario dice que no lleva caché warm, pero `Containerfile.ci` la hornea por defecto (`publish-image.yml:14-17`, `Containerfile.ci:213-232`); aclarar y medir tamaño antes de tocar.
- **DEBT-10 / DIRECTION-03 / DIRECTION-04** — ver abajo.

### Considerados y rechazados

- **DX-02** — «`qa-files` no invalida al cambiar fixtures»: **falso**. Los fixtures viven en
  `data-iso/src/test/resources/generated`, dentro de `data-iso/src/test`, y el `find` ya los recorre
  (`justfile:270-273`). Solo faltan `build.gradle.kts`/`justfile`, de impacto bajo.
- **Reabrir decisiones cerradas** (SEI, fMP4, ExifInterface, dos modos, cancelar no-op, spool
  aceptado, cero permisos, sin FFmpeg/NDK, distribución escalonada): fuera de alcance por S6.

## Dirección (producto / siguiente paso)

1. **DIRECTION-01 — Camino de release 0.1.0 (#28)** (M, HIGH grounding): `versionName=0.1.0` ya
   existe pero faltan firma/build de release, workflow, `[0.1.0]` en CHANGELOG y README/SECURITY
   veraces; `investigation.md:766-788` ya fija las obligaciones de firma. Tag/publicación siguen
   siendo del owner.
2. **DIRECTION-02 — Tests de app en CI**: elevado a P1 #5 (no es solo dirección; es un agujero del
   gate).
3. **DIRECTION-03 — Verificación en dispositivo #21** (M/L, HIGH grounding): no hay `androidTest/`;
   el contrato SAF real, replacement no escribible, recuperación tras muerte y logcat solo se
   verifican en teléfono/emulador. Propuesta: plan de smoke instrumentado mínimo + checklist manual.
4. **DIRECTION-04 — Informe antes/después con tap-to-reveal (F6)** (M–L, MED grounding):
   `SECURITY.md:65-68` e `investigation.md:639-641` ya decidieron tap-to-reveal, pero no existe API
   de informe (`Sanitizer` solo devuelve `FileFormat`); requiere decisión de producto antes de UI.

## Planes ODD

- Pendientes de selección del owner (`T4`/`T5`). Cada plan seleccionado se escribirá como documento
  autocontenido en `odd/tasks/pre-release-*.md` (contexto, estado actual con extractos, comandos,
  alcance, pasos, plan de test, criterios de done, condiciones STOP y notas de mantenimiento), con
  `Planned at` = `ce1da79`.

## Chequeos aplicables

```bash
just test         # suite JVM (:core, :data-iso, :app:testDebugUnitTest)
just check        # detekt + ktlint + ABI + Kover
just qa           # puerta completa
just qa-acceptance
ruff check tools/ && ruff format --check tools/ && ty check tools/
```

## Log

- **L1** — 2026-12-17, petición del owner (verbatim):

  > Deep, vamos a tratar de mejorar al máximo el proyecto y perfeccionar errores antes de lanzar una
  > versión preliminar de código, vamos a seguir el protocolo ODD es decir registrar todo en @odd/
  > en vez de usar el protocolo de Improve pero con el mismo objetivo además de usar ponytail-review,
  > lanza múltiples subagentes así como usar codegraph como indexador y buscador principal de código.

- **L2** — 2026-12-17, recon inicial: `main` en `ce1da79` (PR #92 HEIC mergeado), CI/CodeQL/
  publish-image/qa-large verdes, 0 PRs abiertos; issues abiertos #21, #28, #30 y épicos #2/#3/#5.
  10 666 líneas de producción (Kotlin + tools + justfile), 351 `@Test`, codegraph indexado
  (122 ficheros). Observación temprana: README/CHANGELOG describían estado anterior.

- **L3** — 2026-12-17, olas de subagentes read-only ejecutadas con el playbook de improve y
  codegraph como indexador: correctness (5), security/dependencies (6), performance (9), tests (6),
  tech-debt/architecture (11), DX/tooling (13), docs/direction (12). El agente de correctness no
  tuvo codegraph/shell en su runtime y mapeó leyendo todos los fuentes Kotlin; el resto sí usó
  codegraph. Vetado inline contra el código: confirmados `CORRECTNESS-01` (top-level `meta`/`udta`/
  `uuid` copiados; `uuid` dentro de `moov` conservado en `else -> kept.add(child)`), `CORRECTNESS-02`
  (`copyOfRange(-1, 1)` con lectura de 1 byte), `CORRECTNESS-03` (`require` en `IsoBmffMoovPadder`),
  `CORRECTNESS-04` (`deleteIfExists` sin guarda), `CORRECTNESS-05` (sin check de `cancelled` antes
  de `copyToDocument`), `SECURITY-02` (sin `allowBackup=false`/`dataExtractionRules`), `SECURITY-03`
  (MIME exacto), `TESTS-01`/`DX-03` (`test-fresh` sin `:app:testDebugUnitTest`; `ci-gate` lo usa),
  `TESTS-02`/`DX-04` (`acceptance.py` ejecuta `qa-largefile.py` siempre), `TESTS-06`/`DX-01`
  (derivados solo avisan), `PERF-01` (staging + copia al documento), `PERF-02`/`DX-05` (reruns),
  `DEBT-02` (deriva `writtenBytes` vs `file.length()`), `DEBT-03`/`DEBT-04` (catálogo y clase
  muertas), `DX-06` (`out=$(…)` con `bash -e`), `DX-08`, `DX-12`, docs obsoletos. Rechazado
  `DX-02` por falso (fixtures dentro de `data-iso/src/test`).

- **L4** — 2026-12-17, estado al cierre de la auditoría: `main` sin cambios (`ce1da79`); solo se
  creó/actualizó este documento en `odd/tasks/`. Sin builds ni tests ejecutados (auditoría
  read-only; las cifras de cobertura/tests actuales quedan como medición pendiente en el plan de
  docs).

- **L5** — 2026-12-17, selección del owner por `question`: **P1 crítico + gate** (#1–#9; #10
  firma/release queda fuera). Ejecutado en rama `fix/pre-release-hardening` con registro en
  `odd/tasks/pre-release-hardening.md`: T1+T7 `dbe7eb6`, T2 `c2559fe`, T3 `3c08f14`, T4 `3cb4e31`,
  T5 `8c64fe0`, T6 `88f5cfb`, T8+T9 `5d1ee37`, `8ecfd55`, `ee9c118`, `951dd06`, `5e3b420`.
  Verificación independiente `gentle-ai-verify`: S1–S7/S9 PASS, S8 con 1 blocker documental
  corregido en `5e3b420`, advisory HEIC udta/uuid corregido en `951dd06`; recheck en `24a23fc`
  **0 blockers** y advisory funcional de `qa-acceptance --include-large` corregido en `eae0ef0`.
  Checks observados: `just check`, `just test`, `just qa`, `just coverage` (core 89/80, data-iso
  90/81) y `ruff`/`format`/`ty` verdes; `just qa-acceptance` → 6 PASS · 0 FAIL · 2 NO PROBADO
  (criterio 8 diferido a `qa-large`); `just fixtures` generó y verificó
  `top-level-metadata.mp4`. Sin push/PR/tag.
