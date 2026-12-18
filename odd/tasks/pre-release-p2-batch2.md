# Endurecimiento previo a 0.1.0 — P2/P3 lote 2

> Rama `fix/pre-release-p2-batch2` (desde `main` `f700fbe`). Origen: selección del owner el
> 2026-12-18 sobre `odd/tasks/pre-release-audit.md` tras mergear PR #94. Sin autorización de
> push/PR todavía.

## Specs / alcance

- **S1 (CORRECTNESS-05 + PERF-01)** · En modo copia, `MainViewModel` escribe el resultado limpio
  directamente al documento de salida en vez de staging → copia; comprueba cancelación antes de
  abrir la escritura al proveedor y limpia el documento ante fallo/cancelación.
- **S2 (TESTS-03)** · Property tests de la fachada de fichero (`sanitizeFile`) y de entradas
  estructuradas con marca `ftyp` HEIC/MP4: solo el vocabulario de dominio escapa.
- **S3 (DX-07 parcial)** · `acceptance.py` usa el código de salida de Gradle además de la salida
  para decidir PASS/FAIL.
- **S4 (diferido explícito en este lote)** · Extracción completa de `MainViewModel` a runner puro
  (TESTS-04/DEBT-07), reruns de CI (PERF-02/DX-05), tests negativos de scripts de gate (TESTS-05),
  micro-optimizaciones de parseo (PERF-03/06/08), dedupe streaming/ABI/soporte de test (DEBT-02/05/10),
  lint `:app`/shell/YAML (DX-10, herramientas ausentes en este host) y SAF seekable/concurrencia
  (PERF-04/05).

## Tasks

| ID | Tarea | Spec | Ruta | Estado |
|---|---|---|---|---|
| `T1` | Modo copia directo al documento SAF + check de cancelación | S1 | inline | ✅ **Hecho 2026-12-18** — `MainViewModel.cleanInto` sin staging/copia; `copyToDocument` eliminado; app tests verdes |
| `T2` | Property tests `sanitizeFile` + HEIC/MP4 estructurados | S2 | inline | ✅ **Hecho 2026-12-18** — 3 propiedades jqwik (100/300/300 intentos) |
| `T3` | `acceptance.py` decide también por `returncode` | S3 | inline | ✅ **Hecho 2026-12-18** — criterios 1 y 7 |
| `T4` | Comprobaciones de cierre y registro | — | inline | ✅ **Hecho 2026-12-18** — pendiente commit final/espejo |

## Log

- **L1** — 2026-12-18, el owner eligió por `question` **«P2/P3 lote 2»** tras mergear PR #94
  (`main` `f700fbe`). Se implementan los ítems pequeños/seguros con tests; los estructurales quedan
  listados en S4 y siguen abiertos (sin fingir cobertura). Sin push/PR/tag.

- **L2** — 2026-12-18, evidencia: `just check` ✅; `just test-one SanitizerProperties` ✅; app
  tests `:app:testDebugUnitTest` ✅; `just qa` ✅; `just qa-acceptance` → `6 PASS · 0 FAIL · 2 NO
  PROBADO`; `just coverage` → `:core` 91 %/80 %, `:data-iso` 90 %/81 % (actualizado en AGENTS);
  `ruff`/`format`/`ty` ✅. `MainViewModel` sigue sin test JVM propio (la extracción pura queda en
  S4); esta unidad se validó por compilación y suite de app existente, no por test de dispositivo
  (#21).
