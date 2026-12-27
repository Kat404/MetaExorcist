# Higiene de licencias: allowlist de dependencias, Apache-2.0 histórico y procedencia de fixtures

> Rama `feat/122-licensing-hygiene` (apilada sobre `feat/121-licensing`). Issue: #122 (épico #102).
> Runner: `just`; indexador: CodeGraph.

## Specs

- **S1** · «Add a license allowlist to the dependency-review job, e.g. `allow-licenses: Apache-2.0, MIT, BSD-2-Clause, BSD-3-Clause, ISC, 0BSD, Unlicense, CC0-1.0`. Keep the existing dependency-graph guard: the license check reads the same graph.»
- **S2** · «Rewrite `investigation.md:641-642` and `:962` so Apache-2.0 is only history (the correction table already records the change), not a live recommendation.»
- **S3** · «Add a short "Licensing" note to the README: the project's code is The Unlicense; third-party components keep their own licenses; `gradlew`, `gradlew.bat` and `gradle-wrapper.jar` are Apache-2.0.»
- **S4** · «Write the fixture provenance rule: every real camera file committed must record who took it and under what license it enters the repo; third-party files need a license that allows redistribution. Put it where the fixture work will read it (the header of the fixture scripts or `tools/README`).»
- **S5** · «The dependency-review job has an `allow-licenses` input; a PR that adds a `GPL-3.0-only` dependency would fail it (the SPDX list and its intent are documented in the workflow comment).»
- **S6** · «`grep -n 'Apache-2.0' investigation.md` returns only historical or correction context, with no recommendation.»
- **S7** · «`README.md` has a Licensing section that mentions third-party licenses and the Gradle wrapper files.»
- **S8** · «The provenance rule is written and linked from the fixture scripts.»
- **S9** · «Risk: item 5 (CI/delivery: the allowlist changes which pull requests can merge) — an allowlist that is too narrow blocks legitimate dependencies; review it when a new license appears.»

## Tasks

| ID | Tarea | Spec | Ruta | Estado |
|---|---|---|---|---|
| `T1` | `allow-licenses` en `dependency-review.yml` + comentario de intención | S1, S5 | inline | ✅ **Hecho** — lista SPDX permissive; comentario explica el intento y que GPL-3.0-only falla |
| `T2` | `investigation.md` Apache-2.0 solo histórico/corrección | S2, S6 | inline | ✅ **Hecho** — recomendación marcada histórica/superada y fila de roadmap corregida |
| `T3` | Sección Licensing en README + regla de procedencia en `tools/FIXTURES.md` enlazada desde los 3 scripts | S3, S4, S7, S8 | inline | ✅ **Hecho** |
| `T4` | Verificación estructural y gates | S5-S9 | inline | ✅ **Hecho** — `CiContractTest` nuevo sobre allow-licenses/guarda/pin; `just qa` y `just qa-tools` verdes; verificación independiente PASS |

## Log

- **L1** — Issue #122: *licensing: add a dependency license gate, remove the stale Apache-2.0 claims, and set a fixture provenance rule* (https://github.com/Kat404/MetaExorcist/issues/122), parte del épico #102. Base `feat/121-licensing` (`2fc36b6`).
- **L2** — Decisión: allowlist `Apache-2.0, MIT, BSD-2-Clause, BSD-3-Clause, ISC, 0BSD, Unlicense, CC0-1.0`; Apache-2.0 en `investigation.md` queda como histórico/corrección; regla de procedencia en `tools/FIXTURES.md` enlazada desde `generate-fixtures.sh`, `mp4-fixtures.py` y `heic-fixtures.py`.
- **L3** — 2026-12-27, verificación observada:
  - `grep -n 'Apache-2.0' investigation.md` → solo contexto histórico/corrección (ebml4j/`exif-interface-extended`/okio son hechos de terceros; #5 marcada superada; fila 2 marcada histórica).
  - `just qa-tools` ✅ (ruff/format/ty sobre scripts; solo comentarios cambiados).
  - `just check` ✅ (sin cambios de código); workflow parseado por inspección de YAML y comparado con la acción fijada por SHA.
  - **Verificación independiente (`gentle-ai-verify`):** PASS, sin blockers; S1–S9 cumplidos con evidencia; límite declarado: la ejecución real del gate de licencias contra un PR que añada `GPL-3.0-only` no se puede probar aquí (requiere el grafo de dependencias de GitHub). Añadido test de contrato `CiContractTest` que fija la allowlist, la ausencia de copyleft y la guarda `steps.graph.outputs.available == 'true'`.
  - **Risk:** item 5 — la allowlist puede bloquear una dependencia legítima con licencia nueva; se documenta que la lista se revisa al aparecer una licencia nueva.
