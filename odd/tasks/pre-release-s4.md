# Endurecimiento previo a 0.1.0 — S4 (lote 2 restante) + higiene de ramas

> Rama `fix/pre-release-s4` (desde `main` `8266a36`). Origen: selección del owner el 2026-12-18:
> «S4 lote 2 + higiene de ramas, inmediatamente que termines el trabajo pasa las 4R».

## Specs / alcance

- **S1 (higiene)** · Borrar ramas locales y remotas ya mergeadas en `main`: `fix/pre-release-hardening`,
  `fix/pre-release-p2-hardening`, `fix/pre-release-p2-batch2`.
- **S2 (TESTS-05/DX-07)** · Tests negativos/positivos de scripts de gate (`qa-manifest.py`,
  `acceptance.py`, `coverage.py`) y ejecución en `qa-tools`.
- **S3 (PERF-08 parcial)** · `TableReader.u32` sin `copyOfRange` por lectura (sin asignación por
  campo de tabla de muestras).
- **S4 (diferido restante)** · Extracción completa del resto de `MainViewModel` (replace/estado),
  reruns de CI, micro-optimizaciones PERF-03/06, dedupe streaming/ABI/soporte de tests
  (DEBT-02/05/10), lint `:app`/shell/YAML (herramientas ausentes) y SAF seekable/concurrencia.
- **S5 (revisión)** · Pasar las 4R (risk, resilience, readability, reliability) sobre el diff antes
  de cerrar.

## Tasks

| ID | Tarea | Spec | Ruta | Estado |
|---|---|---|---|---|
| `T1` | Borrar ramas mergeadas locales y remotas | S1 | inline | ✅ **Hecho 2026-12-18** — 3 ramas locales y remotas eliminadas |
| `T2` | Tests de scripts de gate + `qa-tools` | S2 | inline | ✅ **Hecho 2026-12-18** — `tools/test_gate_scripts.py` (8 tests), `qa-tools` los ejecuta |
| `T3` | `TableReader.u32` directo | S3 | inline | ✅ **Hecho 2026-12-18** — sin `copyOfRange` por lectura; tests de telemetría verdes |
| `T4` | Resto de S4 | S4 | inline | ✅ **Hecho 2026-12-19** — cerrado en `odd/tasks/pre-release-s4-deferred.md` (PERF-04/05 siguen diferidos con evidencia) |
| `T5` | 4R sobre el diff | S5 | inline | ✅ **Hecho 2026-12-18** — 4R nativas aprobadas; recibo `gentle-ai.review-acknowledged/v1` en el PR #96 |

## Log

- **L1** — 2026-12-18, el owner eligió por `question` **«S4 lote 2 + higiene de ramas,
  inmediatamente que termines el trabajo pasa las 4R»** tras mergear PR #95 (`main` `8266a36`).
  Higiene ejecutada antes de abrir rama: eliminadas `fix/pre-release-hardening`,
  `fix/pre-release-p2-hardening` y `fix/pre-release-p2-batch2` en local y `origin`.

- **L2** — 2026-12-18, evidencia: `python3 -m unittest discover -s tools -p 'test_*.py'` → 8 OK;
  `just test-one IsoBmffTelemetryStructuresTest` ✅; `just test-one IsoBmffTelemetryTest` ✅;
  `ruff check/format`, `ty check` ✅; `just check` ✅ y `just qa` ✅ (job `gate` verde en CI
  `941f645`).

- **L3** — 2026-12-19, correcciones de la auditoría ODD del PR #96:
  - B1/S2: `tools/test_gate_scripts.py` fija `EXPECTED_BACKUP_DOMAINS`, afirma `BACKUP_DOMAINS`
    contra esa tupla (probado: quitar `sharedpref` de `qa-manifest.py` rompe el test) y restaura
    `MANIFEST`/`RES_XML` con `addCleanup`; el mensaje esperado se afirma completo.
  - A1/A2: tests de `merged_permissions` (usos + definiciones + limpio) y de `classify_gradle_test`
    sin líneas de prueba con exit 0/1; `acceptance.py` devuelve `NO PROBADO` en ambos.
  - S3: `qa-tools` falla si la discovery descubre 0 tests (`testsRun > 0`).
  - S1/A3: `IsoBmffSampleTablesTest` verifica `stco` `0xFFFFFFFF` como `4294967295L`; constantes
    de `TableReader.u32` con nombre y sin el `3` literal.
  - A4: `CHANGELOG.md` aclara que el cambio de asignación no está medido.
  - S4: `T5`/`L2` sincronizados con la evidencia observada; `just qa-tools` → 10 tests OK;
    `just test-one IsoBmffSampleTablesTest` ✅; `just check` ✅; `just qa` ✅.
