# Endurecimiento previo a 0.1.0 — P2/P3 (lote 1)

> Rama `fix/pre-release-p2-hardening` (desde `main` `d2e1f5e`). Origen: selección del owner el
> 2026-12-17 sobre `odd/tasks/pre-release-audit.md`: «P2/P3 de la auditoría». Sin autorización de
> push/PR todavía. Runner: `just`; indexador: CodeGraph.

## Specs / alcance de este lote

- **S1 (CORRECTNESS-03 + B1 PR #94)** · Un `moov` legal con forma `largesize` de 64 bits (incluso
  uno diminuto) se preserva con esa forma al rellenar; solo falla con `IsoBmffParseException` si el
  relleno real no cabe en memoria; el mensaje nunca miente sobre el tamaño. Test de fachada: el
  `moov` de 16 bytes en forma 64-bit se sanea y conserva; uno realmente sobredimensionado sigue
  siendo `MalformedFile` con el motivo real.
- **S2 (CORRECTNESS-04 + A2/A3 PR #94)** · Si borrar el temporal de `Sanitizer.sanitizeFile` falla,
  el error de dominio que sale lleva el fallo de limpieza como `suppressed` (en ambas ramas), no un
  `IOException`/`SecurityException` crudo; seam interno de limpieza y tests a través de
  `sanitizeFile` con `AccessDeniedException`, sin temporales sin borrar.
- **S3 (DEBT-04)** · Eliminar `UnsupportedMediaException` (muerta) y actualizar `core.api`.
- **S4 (DEBT-03/06/08)** · Quitar `androidx-core-ktx` sin usar; consolidar la traducción de fallos
  de la app en `UserMessage`; elevar `STRUCTURAL` a una sola definición en el justfile.
- **S5 (DX-06)** · El justfile no pierde diagnósticos capturados cuando Gradle falla (`bash -e`) y
  entrecomilla las rutas con espacios; `coverage` no manda todo a `/dev/null`.
- **S6 (DX-08)** · `just doctor` comprueba `python3`, `ruff` y `ty`; `podman` se informa como
  requisito solo de `just ci*` (no rompe el doctor local de tests); `just ci-verify`/doctor leen
  las versiones del `Containerfile.ci` donde aplique.
- **S7 (SECURITY-04/05 + DX-12)** · Acciones de GitHub fijadas por SHA completo con comentario de
  versión; `gradle-wrapper.properties` con `distributionSha256Sum`; token/repositorio pasan por
  `env:` en `run:`; `publish-image.yml` con `concurrency`; `Containerfile.ci` documenta/usa la
  base fijada por digest o deja el pin explícito (si es viable sin romper el build).
- **S8 (DOCS-06 + DOCS-08 + PERF-07)** · Registros ODD desfasados corregidos (core-and-app,
  iso-bmff-engine V1/next, iso-1-9-sei ISO-1.8, AGENTS/justfile qa-sei ya hechos) y tablero de
  `investigation.md` con estado real (Compose/Material, Robolectric, Konsist, values-es, D5/D6);
  comentario de caché de `publish-image.yml` coherente con `Containerfile.ci`.

### Diferido a lote 2 (no se aborda en este lote)

- **CORRECTNESS-05 + TESTS-04/DEBT-07 + PERF-01**: extraer el runner puro de `MainViewModel`
  (cancelación antes de `copyToDocument`, rollback/recovery, eliminar staging doble en modo copia).
- **PERF-02/DX-05 + TESTS-05/DX-07**: reruns de CI y tests negativos de scripts de gate / contratos
  por comportamiento.
- **TESTS-03**: property tests sobre `sanitizeFile` y entradas estructuradas HEIC/MP4.
- **PERF-03/06/08**: amplificación de parseo/copias en moov/HEIF/telemetría/tablas.
- **DEBT-02 / DEBT-05 / DEBT-10 / DX-10**: dedupe del pase streaming, ABI mínima, soporte de test
  compartido, lint de `:app`/shell/YAML.
- **PERF-04 / PERF-05**: concurrencia de lote y ruta seekable SAF (L; diferidos por diseño).

## Tasks

| ID | Tarea | Spec | Ruta | Estado |
|---|---|---|---|---|
| `T1` | `largesize` del padder como `IsoBmffParseException` + test | S1 | inline | ✅ **Hecho 2026-12-17** — `refuseLargesize` en `IsoBmffMoovPadder`; tests en `IsoBmffMoovPadderTest` y `SanitizerTest` (`MalformedFile`) |
| `T2` | Limpieza del temporal no tapa el error de dominio + test | S2 | inline | ✅ **Hecho 2026-12-17** — `deleteStagingQuietly` con `addSuppressed`; test con directorio no vacío |
| `T3` | Borrar `UnsupportedMediaException` + `just api` | S3 | inline | ✅ **Hecho 2026-12-17** — clase eliminada y `core/api/core.api` regenerado con `just api` |
| `T4` | Lean: `androidx-core-ktx`, traducción de fallos, `STRUCTURAL` | S4 | inline | ✅ **Hecho 2026-12-17** — catálogo sin `androidx-core-ktx`; `UserMessage.failed` usado por `CleanFile`/`ReplaceFile`/`MainViewModel`; `export STRUCTURAL` en justfile |
| `T5` | Diagnósticos y comillas del justfile | S5 | inline | ✅ **Hecho 2026-12-17** — `out=... || { echo "$out"; exit 1; }` en `qa-files`/`coverage`; rutas `$FIXTURES`/`$QA_DIR` y `basename` entrecomilladas |
| `T6` | `just doctor` con python3/ruff/ty y nota de podman | S6 | inline | ✅ **Hecho 2026-12-17** — sección «Gate tools»; `just doctor` verde |
| `T7` | Cadena de suministro: SHAs, wrapper checksum, env, concurrency | S7 | inline | ✅ **Hecho 2026-12-17** — acciones por SHA con comentario de versión, `distributionSha256Sum`, `env:` para token/repo/imagen, `concurrency` en `publish-image`, base Arch documentada |
| `T8` | Registros ODD, `investigation.md` y comentario publish-image | S8 | inline | ✅ **Hecho 2026-12-17** — core-and-app/iso-bmff-engine/iso-1-9-sei/justfile qa-sei y tablero de `investigation.md` al día |
| `T9` | Cierre: `just check`, `just qa`, `ruff`/`ty`, log y espejo Engram | — | inline | ✅ **Hecho 2026-12-17** — commits `0f24e42`, `c7d9690`, `fdd3dfe`, `81d3af2`, `5a9025f`; `just check`, `just qa`, `just doctor`, `ruff`/`format`/`ty` y YAML verdes; espejo Engram guardado |

## Log

- **L1** — 2026-12-17, el owner eligió por `question` **«P2/P3 de la auditoría»** tras mergear el
  PR #93 (`main` en `d2e1f5e`). Este lote aborda P2 pequeños y de bajo riesgo; los estructurales
  quedan listados arriba para el lote 2. Sin push/PR/tag/release.

- **L2** — 2026-12-17, lote 1 implementado: `IsoBmffMoovPadder` lanza `IsoBmffParseException` para
  `largesize`; `deleteStagingQuietly` adjunta fallos de limpieza como `suppressed`; eliminada
  `UnsupportedMediaException` y regenerado `core.api`; `UserMessage.failed` centraliza la
  normalización/clasificación/log de fallos en app; `STRUCTURAL` único en justfile; diagnósticos
  capturados y comillas en `qa-files`/`coverage`/loops; `just doctor` cubre python3/ruff/ty/podman;
  acciones de CI por SHA, wrapper con `distributionSha256Sum` (bafc141b…f7b031f), `env:` para
  token/repo/imagen, `concurrency` en publish-image; registros ODD y `investigation.md` al día.
  Observado: `just check` ✅, `just qa` ✅, `just doctor` ✅, `ruff`/`format`/`ty` ✅, YAML válido
  (`yaml.safe_load`), `just --dry-run` de recetas revisadas. Diferidos del lote 2 listados arriba.

- **L3** — 2026-12-17, antes de publicar: `just coverage` re-medido → `:core` 89 % instrucciones /
  79 % ramas, `:data-iso` 90 % / 81 % (coincide con `AGENTS.md`); `just qa` ✅; `just
  qa-acceptance` → `6 PASS · 0 FAIL · 2 NO PROBADO`. Rama `fix/pre-release-p2-hardening` publicada
  como PR y CodeRabbit triggeado con autorización explícita del owner.

- **L4** — 2026-12-17, auditoría externa en PR #94 (2 blockers, 6 advisories) verificada y
  corregida: B1 `IsoBmffMoovPadder` preserva la forma `largesize` legal y solo falla si el relleno
  no cabe en memoria; B2 `UserMessage.failed` clasifica `SecurityException`/`IllegalArgumentException`/
  `UnsupportedOperationException` como dominio (`ReadFailed`) sin loguearlos, con tests en
  `UserMessageTest`; A2/A3 `sanitizeFile` tiene un seam interno de limpieza, los tests cubren la
  wiring por `sanitizeFile` (ambas ramas) con `AccessDeniedException` suprimida en la excepción que
  escapa y limpian sus temporales; A4 `WorkflowPinningContractTest` exige SHA40 en todos los
  workflows; A5 `deleteStagingQuietly` es miembro privado de `Sanitizer`; A6 `ruff`/`ty` pasan a nota
  en `doctor` (no rompen un host que solo quiere `just test`). **A1**: decisión registrada — no se
  fija digest de `archlinux:latest` porque Arch es rolling y los bytes del toolchain los fijan los
  paquetes pineados/verificados en el build; la base queda documentada en `Containerfile.ci` y aquí.
  **A6.1**: el comentario de `publish-image.yml` ya declara que la imagen lleva el caché warm (~4 GB)
  y se publica en cada push a `main`; coste conocido, no medido en este host (sin imagen local).
