# Endurecimiento previo a 0.1.0 — P2/P3 lote 2

> Rama `fix/pre-release-p2-batch2` (desde `main` `f700fbe`). Origen: selección del owner el
> 2026-12-18 sobre `odd/tasks/pre-release-audit.md` tras mergear PR #94. Sin autorización de
> push/PR todavía.

## Specs / alcance

- **S1 (CORRECTNESS-05 + B1 del review externo)** · El modo copia **mantiene staging → copia**
  (un fallo del motor nunca deja un documento parcial que parezca limpio): la transacción se
  extrae a `CopyFile` puro con `CopyGateway` y tests JVM que cubren fallo del motor, borrado
  fallido, cancelación antes de crear y antes de copiar; se conservan los checks de cancelación
  añadidos. La optimización directa de PERF-01 se revierte por el trade-off de B1 y no se mide
  ahorro (se sacrifica por la garantía de fallo; registrado).
- **S2 (TESTS-03 + A1/A2 del review externo)** · Property tests de `sanitizeFile` y de ficheros
  estructurados con `ftyp` + una a tres cajas top-level aleatorias (`moov`/`mdat`/`free`/`trak`,
  con tamaños a veces mentidos); la aserción de dominio enumera las cuatro clases selladas.
- **S3 (DX-07 + B2 del review externo)** · `acceptance.py` clasifica los resultados de Gradle:
  fallo no-zero sin líneas de test = `NO PROBADO` con cola de salida; tests que corrieron y
  fallaron = `FAIL`; éxito = `PASS`.
- **S4 (diferido explícito en este lote)** · Extracción completa de `MainViewModel` a runner puro
  (TESTS-04/DEBT-07), reruns de CI (PERF-02/DX-05), tests negativos de scripts de gate (TESTS-05),
  micro-optimizaciones de parseo (PERF-03/06/08), dedupe streaming/ABI/soporte de test (DEBT-02/05/10),
  lint `:app`/shell/YAML (DX-10, herramientas ausentes en este host) y SAF seekable/concurrencia
  (PERF-04/05). A3: se mantiene el mensaje genérico de `ReadFailed` para cancelación porque el
  dominio es un conjunto cerrado; queda anotado aquí.

## Tasks

| ID | Tarea | Spec | Ruta | Estado |
|---|---|---|---|---|
| `T1` | `CopyFile` puro con staging → copia y checks de cancelación (B1 revertido) | S1 | inline | ✅ **Hecho 2026-12-18** — `CopyFile.kt` + `CopyFileTest` (5 pruebas); `MainViewModel` delega en `CopyFile` + `ResolverCopyGateway`; app tests verdes |
| `T2` | Property tests `sanitizeFile` + HEIC/MP4 estructurados | S2 | inline | ✅ **Hecho 2026-12-18** — 4 propiedades jqwik; cajas top-level aleatorias + aserción de las 4 clases |
| `T3` | `acceptance.py` clasifica `PASS`/`FAIL`/`NO PROBADO` por salida y `returncode` | S3 | inline | ✅ **Hecho 2026-12-18** — criterios 1 y 7; probado con casos sintéticos |
| `T4` | Comprobaciones de cierre y registro | — | inline | ✅ **Hecho 2026-12-18** — espejo Engram guardado |

## Log

- **L1** — 2026-12-18, el owner eligió por `question` **«P2/P3 lote 2»** tras mergear PR #94
  (`main` `f700fbe`). Se implementan los ítems pequeños/seguros con tests; los estructurales quedan
  listados en S4 y siguen abiertos (sin fingir cobertura). Sin push/PR/tag.

- **L2** — 2026-12-18, evidencia: `just check` ✅; `just test-one SanitizerProperties` ✅; app
  tests `:app:testDebugUnitTest` ✅; `just qa` ✅; `just qa-acceptance` → `6 PASS · 0 FAIL · 2 NO
  PROBADO`; `just coverage` → `:core` 91 %/80 %, `:data-iso` 90 %/81 % (actualizado en AGENTS);
  `ruff`/`format`/`ty` ✅. El núcleo de copia ya tiene `CopyFileTest` en L3; el adaptador Android
  de `MainViewModel` sigue sin test de dispositivo (#21) y la extracción completa queda en S4.

- **L3** — 2026-12-18, auditoría externa en PR #95 (2 blockers + 4 advisories) verificada y
  corregida: **B1** revertida la escritura directa a staging → copia, transacción `CopyFile` pura
  con `CopyGateway` y 5 tests JVM (fallo del motor, borrado fallido, cancelación antes de crear y
  antes de copiar, éxito); **B2** `classify_gradle_test` en `acceptance.py` (`NO PROBADO` si
  Gradle falla sin tests, `FAIL` si corren y fallan, `PASS` si pasan), probado con casos
  sintéticos; **A1/A2** `ftypFile` añade 1–3 cajas top-level aleatorias y `assertDomainException`
  enumera las cuatro clases selladas; **A3/A4** notas en este registro. Checks observados:
  `:app:testDebugUnitTest` ✅, `just test-one SanitizerProperties` ✅, `just check` ✅, `just qa` ✅,
  `just qa-acceptance` → `6 PASS · 0 FAIL · 2 NO PROBADO`, `ruff`/`format`/`ty` ✅.
