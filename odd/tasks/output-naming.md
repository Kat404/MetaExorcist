# Non-file: nombre de salida y lo que la herramienta no toca

> Rama `feat/113-output-naming` (desde `main` `8446f60`). Issue: #113 (épico #102). Runner: `just`;
> indexador: CodeGraph.

## Specs

- **S1** · «The naming policy is decided and recorded; if it stays `<stem>-cleaned`, `README.md` states that the filename still carries the capture date and time.»
- **S2** · «`README.md` has a "what this tool does not touch" section covering sidecars, mtime, MediaStore and the Live Photo pair.»
- **S3** · «If the policy changes, the output name is still unique within a folder and the batch report names the mapping.»
- **S4** · Risk: item 1 (renaming output files changes what a user expects) — a decision, not a silent change.

## Decision

- **Se mantiene `<stem>-cleaned`** (`OutputName.suggest` / `available` no cambian). El nombre de
  salida puede seguir llevando fecha/hora/secuencia de captura si el original la llevaba; el README
  lo dice explícitamente en "What this tool does not touch". No hay cambio de nombre silencioso ni
  cambio de código; S3 no aplica.
- El README documenta también lo que no es el fichero: sidecars (`.xmp`, `.aae`, `.dop`, Google
  Takeout `.json` con `geoData`/`geoDataExif`/`photoTakenTime`), mtime, la fila de MediaStore
  (`DATE_TAKEN` sobrevive; `LATITUDE`/`LONGITUDE` obsoletos y nulos desde API 29, pero filas
  anteriores pueden tenerlos) y el compañero `.mov`/`.livp` de Live Photo.

## Tasks

| ID | Tarea | Spec | Ruta | Estado |
|---|---|---|---|---|
| `T1` | Decidir política (mantener `-cleaned`) y documentarla en README | S1, S4 | inline | ✅ **Hecho** |
| `T2` | Sección "What this tool does not touch" (sidecars, mtime, MediaStore, Live Photo) | S2 | inline | ✅ **Hecho** |
| `T3` | Verificación estructural (grep/lectura) y gate | S1-S4 | inline | ✅ **Hecho** — `just qa` ✅ |

## Log

- **L1** — Issue #113: *non-file: the output filename keeps the capture date and time, and sidecars / MediaStore are untouched* (https://github.com/Kat404/MetaExorcist/issues/113), parte del épico #102. Base `main` `8446f60`.
- **L2** — Decisión (2026-12-27): mantener `<stem>-cleaned` (sin cambio de código), documentar la limitación del nombre y las fugas no-file en README. `OutputName.kt` verificado sin cambios.
- **L3** — 2026-12-27, verificación observada:
  - `git diff --stat` solo toca `README.md` y este documento; no hay cambios en `app/src/main/kotlin/com/metaexorcist/app/OutputName.kt` (la política de unicidad existente sigue cubierta por sus tests).
  - `rg -n "What this tool does not touch|sidecars|mtime|MediaStore|Live Photo|capture date" README.md` muestra la sección y sus cuatro temas; `just qa` ✅.
  - **Risk:** none — solo documentación; no se renombran ficheros ni se cambia comportamiento.
