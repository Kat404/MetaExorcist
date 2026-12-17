# Endurecimiento previo a 0.1.0 — P1 crítico + gate

> Rama `fix/pre-release-hardening` (desde `ce1da79`). Origen: selección del owner el 2026-12-17
> sobre `odd/tasks/pre-release-audit.md` (opción «P1 crítico + gate (Recommended)»). Runner: `just`;
> indexador: CodeGraph. La firma/release (#10) queda fuera de esta unidad.

## Specs

- **S1 (CORRECTNESS-01)** · Los metadatos que no viven dentro de `moov` no sobreviven: los
  `meta`/`udta`/`uuid` de nivel superior y un `uuid` dentro de `moov` se sustituyen por un `free` a
  ceros del **mismo tamaño** (para no mover `stco`/`co64`), en las rutas streaming y seekable, y la
  app no reporta «limpio» si queda un metadato conocido. Pruebas RED→GREEN con cajas construidas y,
  si aplica, fixture/oráculo.
- **S2 (SECURITY-03)** · El XMP de HEIC se reconoce por su tipo de medio (`application/rdf+xml`,
  ignorando parámetros como `; charset=utf-8` y espacios/mayúsculas); un item `mime` desconocido no
  se reporta como limpio (solo se admiten como limpios los ítems de imagen/irrelevantes, o se falla
  cerrado).
- **S3 (SECURITY-02)** · El manifest desactiva backup automático y transferencia (`allowBackup=false`
  + reglas de extracción para API 31+) y `qa-manifest` lo verifica para que no se pierda.
- **S4 (CORRECTNESS-02 + SECURITY-01 + PERF-09)** · `JpegSanitizer.readHeader` sobrevive a lecturas
  de 1 byte y acota la cabecera a un máximo documentado (rechazo de dominio, no OOM); `moov`/`meta`
  materializados en memoria tienen tope y fallan con error de dominio (no OOM); se eliminan copias
  innecesarias de la cabecera JPEG.
- **S5 (TESTS-01/DX-03/DEBT-01/DX-13)** · `test-fresh` y `ci-gate` ejecutan `:app:testDebugUnitTest`,
  `ci-gate` ejecuta `test-sdk`, `test-one` encuentra clases de `app/src/test`, `clean` borra
  `app/build`, y los tests de contrato lo fijan.
- **S6 (TESTS-02/DX-04)** · `qa-acceptance` no ejecuta el criterio 8 (1 GiB) en cada PR: lo reporta
  como diferido a `qa-large` salvo petición explícita; `qa-large` sigue ejecutándolo; contrato y
  registro actualizados.
- **S7 (TESTS-06/DX-01/DEBT-09)** · `generate-fixtures.sh` sale distinto de cero si falla
  `mp4-fixtures.py` o falta `python3`, en vez de avisar y seguir.
- **S8 (DOCS-01/SECURITY-06/DX-09)** · README, SECURITY y AGENTS describen el estado real (pantalla
  SAF, modos, spool, `qa-sei` que falla, SDK de `:app`, coverage/tests actuales, API que `:app`
  consume, comandos reales).
- **S9 (DOCS-07)** · CHANGELOG incluye HEIC/TELEM/pantalla SAF y elimina la afirmación falsa «no
  screen yet»/«no releases» incoherente.
- **S10 (proceso)** · Cada unidad: rama propia, RED antes de GREEN donde haya test ejecutable,
  commits por unidad, `just qa-fast` por commit y `just qa` al cerrar; registro en este documento y
  espejo Engram; sin push/PR/tag sin autorización explícita del owner.

## Tasks

| ID | Tarea | Spec | Ruta | Estado |
|---|---|---|---|---|
| `T1` | Metadatos top-level y `uuid` en ISO-BMFF (ambas rutas) | S1 | inline | ✅ **Hecho 2026-12-17** — `dbe7eb6` + `8ecfd55` (extensión size 0) + `951dd06` (udta/uuid top-level en HEIC); `IsoBmffFileSanitizer`/`IsoHeifFileSanitizer`/`IsoBmffMoovSanitizer`/`IsoBmffZeroedFree`, fixture `top-level-metadata.mp4`, tests de ambas rutas |
| `T2` | MIME XMP HEIC con parámetros / fallo cerrado | S2 | inline | ✅ **Hecho 2026-12-17** — `c2559fe`; `aplicación/rdf+xml; charset=utf-8` y `application/xmp+xml`; `mime` desconocido se rechaza |
| `T3` | Backup desactivado + gate `qa-manifest` | S3 | inline | ✅ **Hecho 2026-12-17** — `3c08f14`; `allowBackup=false`, `dataExtractionRules`, `fullBackupContent`, gate en `qa-manifest` |
| `T4` | Robustez y topes de cabecera JPEG + contenedores | S4 | inline | ✅ **Hecho 2026-12-17** — `3cb4e31` + `ee9c118` (rechazo HEIC alineado) + probes `951dd06`; tope 8 MiB JPEG, 16 MiB cajas, lectura de 1 byte en `readHeader`/`readHead`, menos copias |
| `T5` | Paridad de gate: tests `:app`, `test-sdk`, `test-one`, `clean` | S5 | inline | ✅ **Hecho 2026-12-17** — `8c64fe0`; `JustfileContractTest` 4 pruebas nuevas |
| `T6` | Criterio 8 fuera del gate por PR | S6 | inline | ✅ **Hecho 2026-12-17** — `88f5cfb`; `--include-large`, contrato en `QaLargeWorkflowContractTest`, `qa-large-ci.md` L9 |
| `T7` | Fallo de fixtures derivados propaga | S7 | inline | ✅ **Hecho 2026-12-17** — `dbe7eb6` (junto a T1); `TOTAL_FAILS` y comprobación de los 5 derivados |
| `T8` | Verdad en README/SECURITY/AGENTS | S8 | inline | ✅ **Hecho 2026-12-17** — `5d1ee37`; app real, spool, `qa-sei`, SDK de `:app`, API de `:app`, coverage |
| `T9` | CHANGELOG al día | S9 | inline | ✅ **Hecho 2026-12-17** — `5d1ee37`; HEIC/TELEM/pantalla y fixes bajo Unreleased |
| `T10` | Cierre: `just qa`, verificación independiente Risk 1/6, commit final | S10 | inline | ✅ **Hecho 2026-12-17** — recheck de `gentle-ai-verify` en `24a23fc`: S8 resuelto, HEIC udta/uuid correcto y cubierto, **0 blockers**; advisories restantes: `qa-acceptance --include-large` corregido y tests HEIC spool/unbounded añadidos en `eae0ef0`. `just check`, `just test`, `just qa`, `just qa-acceptance`, `just coverage`, `ruff`/`ty` verdes; espejo Engram guardado |

## Log

- **L1** — 2026-12-17, el owner eligió por `question` **«P1 crítico + gate (Recommended)»** sobre
  `odd/tasks/pre-release-audit.md`: implementar #1–#9 y dejar fuera #10 (firma/release). Sin
  autorización para push, PR, tag ni publicación.

- **L2** — 2026-12-17, implementación con RED observado antes de GREEN en cada unidad con test
  ejecutable:
  - T1: `IsoBmffFileSanitizerTest > TopLevelMetadata` y `IsoBmffSeekableRouteTest` fallaron con
    `XMP-SECRET-TOP-LEVEL`/`TOP-META-SECRET` sobrevivendo; tras el cambio pasan ambas rutas y
    `IsoBmffTopLevelHeaderTest` se actualizó al nuevo contrato del `uuid` top-level (free a ceros).
    Fixture derivado `top-level-metadata.mp4` (4186 B) añadido a `mp4-fixtures.py`; `just fixtures`
    lo generó y verificó (decodifica). `just test-one IsoBmffFileSanitizerTest` y
    `IsoBmffSeekableRouteTest` verdes.
  - T2: `IsoHeifCorrectionTest` falló con `application/rdf+xml; charset=utf-8` y con `mime`
    `text/plain` sin rechazo; tras normalizar a tipo de medio y fallar cerrado, verde.
  - T3: `ManifestBackupContractTest` falló (sin `allowBackup=false`/reglas); tras manifiesto + XML +
    gate `qa-manifest`, verde; `python3 tools/qa-manifest.py` imprime backup desactivado.
  - T4: `JpegSanitizerTest` falló (1-byte → `UnsupportedFormat` por `readHead`; cabecera >8 MiB sin
    rechazo) e `IsoBmffBoxSizeTest` falló con el tope de 16 MiB; tras los cambios verdes.
  - T5: `JustfileContractTest` 4 pruebas fallidas antes de editar `justfile`; verdes después;
    `just test-one BatchFlowTest` ejecutó la suite de `:app`.
  - T6: `QaLargeWorkflowContractTest` falló sin `--include-large`; verde después; `just
    qa-acceptance` → `6 PASS · 0 FAIL · 2 NO PROBADO` sin generar 1 GiB.
  - T7: cambio en `generate-fixtures.sh` (`TOTAL_FAILS` + comprobación de los 5 derivados tras
    `mp4-fixtures.py`); `bash -n` y `just fixtures` verdes (sin test ejecutable aparte del propio
    generador).
  - T8/T9: verdad en README/SECURITY/AGENTS/CHANGELOG; `ruff check/format` y `ty check` verdes.
  - Check global: `just check` ✅ (detekt/ktlint/ABI/Kover), `just test` ✅ (incluye `:app`),
    `just qa` ✅, `just qa-acceptance` ✅, `bash -n tools/generate-fixtures.sh` ✅.

- **L3** — 2026-12-17, commits por unidad: `dbe7eb6` (T1+T7), `c2559fe` (T2), `3c08f14` (T3),
  `3cb4e31` (T4), `8c64fe0` (T5), `88f5cfb` (T6), `5d1ee37` (T8+T9), `8ecfd55` (paridad de `size 0`
  en metadata top-level), `ee9c118` (rechazo de `meta` HEIC sobredimensionado alineado), `951dd06`
  (udta/uuid top-level de HEIC + probes del verificador), `5e3b420` (AGENTS/justfile SDK y coverage).

- **L4** — 2026-12-17, verificación independiente `gentle-ai-verify` sobre `ee9c118`: **S1–S7 y S9
  PASS**; **S8 UNMET** por dos frases obsoletas («suite runs without Android SDK» en AGENTS y
  «no Android SDK required» en justfile, `210-220`), corregidas en `5e3b420`; **advisory** real:
  `udta`/`uuid` top-level de HEIC sobrevivían en ambas rutas, corregido en `951dd06` con test.
  Advisories de cobertura endurecidos en `951dd06` (metadata truncada, caja unbounded >16 MiB,
  todos los dominios de backup, grafías XMP extra, gate de `--include-large`). Observado: `just
  coverage` → `:core` 89 %/80 %, `:data-iso` 90 %/81 %.

- **L5** — 2026-12-17, recheck de `gentle-ai-verify` sobre `24a23fc`: **(a) S8 RESUELTO**;
  **(b) udta/uuid top-level de HEIC correcto en ambas rutas** (probe 5/5: meta+mdat, spool-active,
  unbounded, truncado); **(c) sin blockers nuevos**; (d) solo advisories: `qa-acceptance
  --include-large` fallaba por receta sin args (corregido en `eae0ef0` con `*args`), test HEIC
  omitía spool-active/unbounded (añadidos en `eae0ef0`), espejo Engram pendiente (guardado).
  Cierre observado en `eae0ef0`: `just check` ✅, `just qa` ✅, `ruff`/`format`/`ty` ✅; `just
  qa-acceptance` (sin args) `6 PASS · 0 FAIL · 2 NO PROBADO`; `just --dry-run qa-acceptance
  --include-large` muestra `python3 tools/acceptance.py --include-large`.

- **L6** — 2026-12-17, revisión de CodeRabbit en PR #93 (run `12fa024e-0db1-43fa-ba9d-24d865e2e1e7`,
  commit `833e9de`): 8 inline + 1 architecture finding, todos verificados y corregidos:
  (1) `JpegSanitizer.readHeader` lee como máximo el presupuesto restante y revisa el SOS antes de
  rechazar; (2) conserva 3 bytes de cola para SOS partido en frontera (test >8 MiB); (3)
  `Sanitizer.readHead` traduce fallos de sniff a `ReadFailed`; (4) `ManifestBackupContractTest`:
  manifiesto y reglas declarados como inputs de `:core:test`; (5) `replaceTopLevelMetadata` de
  ISO-BMFF y HEIF traduce `IOException` a `IsoBmffParseException` (tests en ambos); (6)
  `containsBytes` compartido en tests en vez de helper duplicado; (7) aserción de metadata
  unbounded compara bytes (no chars); (8) `test-one` usa `*.{{class}}` con frontera de clase;
  (9) sellado seekable re-checka longitud disponible/tail cambiado antes de publicar
  (tests de encogimiento en MP4 y HEIC). Observado: `just check`, `just qa`, `ruff`/`format`/`ty`
  verdes; `just coverage` → `:core` 89 %/79 %, `:data-iso` 90 %/81 %.
