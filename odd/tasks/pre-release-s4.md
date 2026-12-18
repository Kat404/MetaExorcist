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
| `T4` | Resto de S4 | S4 | inline | ⏳ diferido (listado en S4) |
| `T5` | 4R sobre el diff | S5 | inline | ⏳ en curso |

## Log

- **L1** — 2026-12-18, el owner eligió por `question` **«S4 lote 2 + higiene de ramas,
  inmediatamente que termines el trabajo pasa las 4R»** tras mergear PR #95 (`main` `8266a36`).
  Higiene ejecutada antes de abrir rama: eliminadas `fix/pre-release-hardening`,
  `fix/pre-release-p2-hardening` y `fix/pre-release-p2-batch2` en local y `origin`.

- **L2** — 2026-12-18, evidencia: `python3 -m unittest discover -s tools -p 'test_*.py'` → 8 OK;
  `just test-one IsoBmffTelemetryStructuresTest` ✅; `just test-one IsoBmffTelemetryTest` ✅;
  `ruff check/format`, `ty check` ✅; pendiente `just check`/`just qa` tras el lote y las 4R.
