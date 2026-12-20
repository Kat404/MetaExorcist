# S4 diferido — cierre de deuda/PERF y verificación de app

> Rama `fix/pre-release-s4-deferred` (desde `main` `1320c41`). Origen: selección del owner el
> 2026-12-19 por `question`: «Terminar el S4 diferido (T4)». Runner: `just`; indexador: CodeGraph.

## Specs

- **S1 (DEBT-05, audit #28)** · La ABI pública de `:core` y `:data-iso` deja de exponer parsers
  internos que `:app` no consume: `:core` conserva `Sanitizer`, `FileFormat`,
  `SanitizationException`; `:data-iso` conserva lo que `:core` usa (`FileSeekableInput`,
  `IsoBmffSeekableInput`, `IsoBmffFileSanitizer`, `IsoHeifFileSanitizer`,
  `IsoBmffParseException`). Clases internas pasan a `internal`, se regeneran los dumps con
  `just api` y se revisa el diff; documentación al día.
- **S2 (DEBT-10, audit #30)** · Un solo `SyntheticFixtures` de test para `:core` y `:data-iso`
  (sin copias divergentes) y `QaHeicProbe` fuera de `core/src/test` permanente (vive en `tools/` y
  `qa-image` lo copia junto a `QaImageProbe`, retirándolo al terminar).
- **S3 (PERF-03/06/08, audit #26)** · Menos amplificación de parseo/copias en tablas de muestras,
  `moov`/padder y HEIF/telemetría, conservando byte a byte ambas rutas y todos los rechazos de
  dominio. Al menos: almacenamiento primitivo de tamaños/offsets en `IsoBmffSampleTables` y evitar
  reparseo/copia evitable en `IsoBmffMoovPadder` y lecturas de `HeifByteReader`.
- **S4 (DEBT-02, audit #27)** · Deduplicar el pase streaming ISO-BMFF/HEIF y corregir la deriva de
  `writtenBytes`/drenado de spool en HEIF (debe usar el mismo `Spool.drainTo` que ISO); la paridad
  streaming/seekable sigue medida por los tests existentes.
- **S5 (PERF-02/DX-05, audit #16)** · Reducir ejecuciones Gradle repetidas en el gate (`coverage`
  y `ci-gate`) sin perder tests frescos ni el contrato de `test-fresh` con `:app`.
- **S6 (TESTS-04/DEBT-07, audit #18)** · Extraer a runners Kotlin/JVM puros la lógica restante de
  `MainViewModel` (lote de reemplazo y de copia, decisión de estado/restauración) con tests JVM;
  `MainViewModel` queda como adaptador Android. No cambia el comportamiento de rollback,
  recuperación ni cancelación.
- **S7 (DX-10, audit #29)** · Lint de `:app` con detekt/ktlint si la configuración del proyecto lo
  permite; si shell/YAML no tienen herramientas en host/imagen, no se inventa un gate: se documenta
  el limite y se mantiene `qa-tools` igual.
- **S8 (PERF-04/05, P3)** · Evaluar la ruta seekable SAF y la concurrencia de lote; implementar
  solo lo que no rompa ABI congelada ni decisiones de producto, o dejar la decisión diferida
  explícitamente con evidencia.
- **S9 (cierre)** · `just check`, `just qa`, `just coverage`, `ruff`/`ty` verdes; verificación
  independiente por riesgo de contrato (S1); registro y espejo Engram actualizados; sin push/PR sin
  autorización explícita del owner.

## Tasks

| ID | Tarea | Spec | Ruta | Estado |
|---|---|---|---|---|
| `T1` | Minimizar ABI pública (`internal` + `just api`) | S1 | inline | ✅ **Hecho 2026-12-19** — `core.api` y `data-iso.api` reducidos a la superficie consumida; docs al día |
| `T2` | Dedupe `SyntheticFixtures` + `QaHeicProbe` a `tools/` | S2 | inline | ✅ **Hecho 2026-12-19** — `shared-test/.../SyntheticFixtures.kt`; `tools/qa-heic-probe.kt` copiado por `qa-image` |
| `T3` | Optimizar tablas/moov/HEIF sin cambiar bytes | S3 | inline | ✅ **Hecho 2026-12-19** — `LongArray`/`u64` directo, padder sin reparseo, `blankEncoderNames`/timestamps sin copia si no cambian, `HeifByteReader` sin arrays por campo |
| `T4` | Dedupe pase streaming ISO/HEIF + spool HEIF | S4 | inline | ✅ **Hecho 2026-12-19** — `StreamingCopyState` compartido; HEIF suma `writtenBytes` y drena con `Spool.drainTo` |
| `T5` | Consolidar reruns Gradle de gate | S5 | inline | ✅ **Hecho 2026-12-19** — `coverage` combina verify; `ci-coverage` corre suites frescas + app + coverage en una invocación; `ci-gate` lo usa |
| `T6` | Extraer runners puros de `MainViewModel` + tests JVM | S6 | delegado | ✅ **Hecho 2026-12-19** — `ReplaceBatch`, `CopyBatch`, `BatchRestore`, `DisplayName` + 16 tests JVM; `:app:testDebugUnitTest` verde |
| `T7` | Lint `:app`/límite shell-YAML | S7 | inline | ✅ **Hecho 2026-12-19** — `:app:detekt` + `:app:ktlintCheck` en `check`/`build`/`lint` (`detekt.yml` con exclusiones razonadas); shell/YAML siguen sin herramientas en host/imagen |
| `T8` | Evaluar SAF seekable/concurrencia | S8 | inline | ✅ **Hecho 2026-12-19** — se mantienen diferidos por diseño: `PERF-05` exigiría ampliar la ABI congelada de `:core` (o un fd seekable no garantizado en SAF); `PERF-04` multiplica disco/memoria temporal y compite por la reserva de nombres; evidencia en `pre-release-audit.md` (#15/#18/PERF-04/05) |
| `T9` | Cierre: gates, verificación independiente S1, mirror | S9 | inline | ✅ **Hecho 2026-12-19** — verificador independiente: sin blockers; 1 advisory aceptado en L3; gates verdes; mirror Engram guardado |

## Log

- **L1** — 2026-12-19, el owner eligió por `question` **«Terminar el S4 diferido (T4)»** tras
  mergear PR #96 y #98 (`main` `1320c41`). Alcance heredado de `odd/tasks/pre-release-s4.md` y
  `odd/tasks/pre-release-audit.md` (#16, #18, #26–#30; PERF-04/05). Sin push/PR/tag.

- **L2** — 2026-12-19, implementación y evidencia observada:
  - T1: `just api` → `core/api/core.api` pasa de 113 líneas a `Sanitizer`/`FileFormat`/
    `SanitizationException`; `data-iso.api` conserva solo la fachada y `IsoBmffSeekableInput`/
    `FileSeekableInput`/`IsoBmffParseException`. `just check` ✅.
  - T2: `SyntheticFixtures` único en `shared-test` incluido por los source sets de test; 15 tests
    actualizados; `QaHeicProbe` movido a `tools/qa-heic-probe.kt` y copiado/limpiado por
    `qa-image`. `just check` y `just qa-image` ✅.
  - T3: `IsoBmffSampleTables` con `LongArray`/`u64`; `IsoBmffMoovPadder` concatena el `free` sin
    reparsear; `IsoBmffMoovSanitizer` no reconstruye subárboles sin cambios y evita copias si los
    timestamps/compressorname ya están limpios; `HeifByteReader.u16/u32/u64` sin arrays por campo y
    `readBoundedBoxes` sin slice intermedio. `just check` (tests + property tests 300 tries) ✅.
  - T4: `StreamingCopyState` compartido por ISO y HEIF; HEIF suma `writtenBytes` en `copyToSpool` y
    drena con `Spool.drainTo`. `just check` ✅; paridad streaming/seekable de HEIF e ISO medida por
    sus suites ✅.
  - T5: `coverage` combina test+report+verify en una invocación; `ci-coverage` añade
    `:app:testDebugUnitTest`; `ci-gate` usa `ci-coverage` en lugar de `test-fresh`+`coverage`.
    `just ci-coverage` ✅ (`:core` 91 %/80 %, `:data-iso` 91 %/82 %).
  - T6: worker entregó `ReplaceBatch`, `CopyBatch`, `BatchRestore`, `DisplayName`, tests JVM y
    `RecoveryTracker.recordFailure`; `bash tools/gw :app:testDebugUnitTest --rerun-tasks
    --console=plain` ✅.
  - T7: `:app:detekt` + `:app:ktlintCheck` aplicados, 0 hallazgos con `detekt.yml` razonado; `just
    lint` ✅ (detekt y ktlint). `tools/lint.sh` incluye `:app`; `:app:detekt` no expone tareas por
    source set con tipos mediante el plugin de Android, límite anotado. Shell/YAML sin
    shellcheck/yamllint/actionlint en host ni en `Containerfile.ci`: no se inventa gate.
  - T8: PERF-04/05 se mantienen diferidos con la evidencia del audit; no se cambia la ABI ni el
    orden de trabajo del lote.
  - Gates observados: `just check` ✅; `just qa` ✅ (suite, playback, oracle, imagen, SEI, manifest);
    `just ci-coverage` ✅; `just lint` ✅; `just qa-tools` (10 tests) ✅.

- **L3** — 2026-12-19, verificación independiente (`gentle-ai-verify`) sobre `git diff 1320c41`:
  S1–S8 verificados sin blockers (`core:check`, `data-iso:check`, `app:detekt`, `app:ktlintCheck`,
  ABI fresco, suites streaming/seekable, 16 tests de app, contrato de `justfile` estático).
  **Advisory aceptado**: `IsoBmffMoovPadder.pad` ya no revalida el payload saneado con
  `IsoBmffBoxSequence.readAll`; es interno y su único camino de producción ya pasa por
  `IsoBmffMoovSanitizer`, que rechaza hijos `size == 0`/truncados antes de rellenar. Se acepta el
  trade-off por la eliminación del reparseo y se anota aquí. Sin más hallazgos.

- **L4** — 2026-12-19, commits de la rama `fix/pre-release-s4-deferred` (locales, sin push/PR/tag):
  - `6c8bdfa` — T1 (ABI mínima), T3 (PERF tablas/moov/HEIF), T4 (streaming dedupe + spool HEIF)
    y `shared-test`/`SyntheticFixtures`.
  - `e97bdb8` — T6 (runners puros de `MainViewModel` + 16 tests JVM) y T7 (detekt/ktlint de
    `:app`, `detekt.yml` y `tools/lint.sh`).
  - `13b244b` — T2 (probe HEIC a `tools/`), T5 (`ci-coverage`/`ci-gate`/`coverage`), T7
    (justfile `check`/`build`) y contratos/docs.
  Nota: los commits locales se crearon sin firma GPG porque el pinentry no pudo pedir la frase de
  paso sin TTY; re-firmar al publicar si la política del remoto lo exige.

- **L5** — 2026-12-19, revisión de PR #101: CI (`gate`, `analyze`, `CodeQL`, `review`) verde;
  CodeRabbit (revisión manual) reportó un bloqueo de imagen — `Containerfile.ci` no copiaba
  `shared-test/`, por lo que el warm de `:core`/`:data-iso` fallaría al construir la imagen. Se
  copió `shared-test/` al warm, se añadió smoke guard y se fijó en `CiContractTest` (RED→GREEN);
  commit `c680c81`. Los 5 avisos menores restantes de CodeRabbit son de mantenibilidad
  (`Low value`) y quedan documentados sin bloquear.
