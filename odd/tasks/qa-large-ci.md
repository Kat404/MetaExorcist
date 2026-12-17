# Criterio 8 en CI + ajuste CodeRabbit OSS

> Objetivo: llevar `just qa-large` (criterio 8: 1 GiB con heap de 64 MB y `framemd5` idéntico) a
> un workflow de CI nocturno/`workflow_dispatch` con evidencia adjunta al run, y ajustar la
> configuración/documentación de CodeRabbit para el tier OSS bajo 10 estrellas. Rama
> `feat/qa-large-ci`; una entrega en PR; runner `just qa`.

## Specs

- **S1** · Del owner, respuesta a la `question` del 2026-12-17, verbatim:

  > #29 + ajuste CodeRabbit (Recommended)

  Y la descripción con la que se ofreció:

  > Implementar #29: llevar `just qa-large` (1 GiB con heap de 64 MB) a un workflow nocturno/`workflow_dispatch` con reserva de disco/tiempo y evidencia publicada. Incluir en el mismo PR el ajuste menor de `.coderabbit.yaml` (`auto_pause_after_reviewed_commits: 0`) y una nota en AGENTS.md sobre el trigger manual OSS bajo 10 estrellas.

- **S2** · De la issue #29, «Qué hay que hacer», verbatim:

  > 1. Añadir `qa-large` a un job de CI (nocturno o `workflow_dispatch`), no al gate de cada PR.
  > 2. Reservar disco y tiempo: el fichero se genera con ffmpeg y tarda.
  > 3. Publicar el resultado (tiempo, heap, `framemd5`) como artefacto o resumen del job.

- **S3** · De la issue #29, «Criterios de aceptación (verificables)», verbatim:

  > - [ ] Existe un workflow que ejecuta `just qa-large` y falla si el motor no termina o si el `framemd5` difiere.
  > - [ ] El job no agota el disco del runner.
  > - [ ] El resultado queda adjunto al run (resumen o artefacto).

- **S4** · Ajuste CodeRabbit documentado por la investigación del 2026-12-17: el repo es público
  pero tiene 0 estrellas; el tier OSS exige trigger manual con menos de 10 estrellas
  (`@coderabbitai review` / `@coderabbitai full review` o botón «Trigger review»). El pause de
  reviews automáticas se desactiva con `reviews.auto_review.auto_pause_after_reviewed_commits: 0`;
  no elimina el trigger manual bajo 10 estrellas. Nota en `AGENTS.md` para no confundirlo con la
  prueba gratuita.

## Fuera de alcance (explícitamente)

| No | Por qué |
|---|---|
| ~~Quitar la ejecución de `qa-large` dentro de `qa-acceptance`~~ **Reabierto 2026-12-17 (L9)** | El owner eligió sacar el criterio 8 del gate por PR en la auditoría pre-0.1.0: `qa-acceptance` lo reporta NO PROBADO salvo `--include-large`, y `qa-large` (este workflow) sigue midiéndolo |
| Publicar el resultado del run en un servicio externo | Solo `GITHUB_STEP_SUMMARY` y artefacto del propio run |
| Pagar plan CodeRabbit o cambiar la visibilidad del repo | FOSS/public y el tier OSS es gratuito |
| Tag/release o publicación remota | Fuera de esta unidad; requiere autorización aparte |

## Superficie de edición autorizada

```
odd/tasks/qa-large-ci.md
.github/workflows/qa-large.yml
AGENTS.md
.coderabbit.yaml
tools/qa-largefile.py
core/src/test/kotlin/com/metaexorcist/core/QaLargeWorkflowContractTest.kt
```

## Tasks

| ID | Tarea | Spec | Ruta | Estado |
|---|---|---|---|---|
| `T1` | Workflow `.github/workflows/qa-large.yml`: `schedule` nocturno + `workflow_dispatch`, runner fijado, `contents: read`, imagen QA publicada por digest, comprobación de disco, ejecución de `just qa-large` con log, resumen y artefacto | S1, S2, S3 | inline | ✅ **Hecho 2026-12-17** — `.github/workflows/qa-large.yml` |
| `T2` | `tools/qa-largefile.py`: reportar tiempo total y huella `framemd5` comparable en la salida (sin romper `qa-acceptance`) | S2, S3 | inline | ✅ **Hecho 2026-12-17** — `result.txt`, `framemd5-*.txt`, tiempo y sha256 |
| `T3` | Contrato ejecutable del workflow en `QaLargeWorkflowContractTest` (disparadores, permisos, runner, `just qa-large`, disco, resumen/artefacto, digest) | S3 | inline | ✅ **Hecho 2026-12-17** — 5 pruebas |
| `T4` | `.coderabbit.yaml`: `auto_pause_after_reviewed_commits: 0`; `AGENTS.md`: nota del trigger manual OSS bajo 10 estrellas y del pause | S1, S4 | inline | ✅ **Hecho 2026-12-17** — config y nota en AGENTS.md |
| `T5` | Checks: `just test`, `:core:test`, `ruff/ty`, `just qa-fast`/`just qa`; verificación independiente por Risk item 5 | S3, S4 | inline | ✅ **Hecho 2026-12-17** — `just qa` y `qa-acceptance` verdes; `gentle-ai-verify`: 1 blocker corregido y recheck sin bloqueadores |

## Risk

Risk: item 5 (entorno de entrega: workflow de CI, coste/tiempo de runner y reserva de disco).

## Checks aplicables

```bash
just test-one QaLargeWorkflowContractTest
ruff check tools/ && ruff format --check tools/ && ty check tools/
just qa-fast
just qa
```

## Progreso

### Work unit — criterio 8 en CI + ajuste CodeRabbit OSS (2026-12-17)

**Qué**: `.github/workflows/qa-large.yml` ejecuta `just qa-large` en `ubuntu-24.04` nocturno
(`03:41 UTC`) y por `workflow_dispatch`, con `permissions: contents: read`, imagen GHCR por digest,
chequeo de >=6 GiB libres, timeout de 45 min, resumen en `GITHUB_STEP_SUMMARY` y artefacto con log,
`result.txt` y los dos `framemd5`. `tools/qa-largefile.py` emite tiempo total, `sha256` del listado
`framemd5` y escribe `result.txt` + `framemd5-original.txt`/`framemd5-clean.txt`. `.coderabbit.yaml`
pone `auto_pause_after_reviewed_commits: 0` y `AGENTS.md` documenta el trigger manual OSS bajo 10
estrellas.

**Medido**:
- **RED**: `just test-one QaLargeWorkflowContractTest` → 5 pruebas fallidas (`qa-large.yml` no
  existía; script sin tiempo/sha256; config/nota ausentes).
- **GREEN**: `just test-one QaLargeWorkflowContractTest` → 5 PASS.
- `just qa-large` → 1.06 GiB, heap 64m, 350 frames idénticos, `framemd5 sha256
  f5b08c...9890`, tiempo 7.1 s; `build/qa-large/result.txt` y los dos listados creados.
- `just qa-acceptance` → 7 PASS · 0 FAIL · 1 NO PROBADO; criterio 8 muestra tiempo/sha256 y sigue
  en PASS.
- `just qa` verde; `ruff check tools/`, `ruff format --check tools/`, `ty check tools/` verdes;
  YAML parsea con PyYAML.

**Corrección tras verificación independiente (2026-12-17)**:
- **Blocker — clon limpio sin `data-iso/src/test/resources/generated`**: `:core:test` declara ese
  directorio como input aunque `QaLargeProbe` no lea fixtures; `qa-largefile.py` lo crea
  (`GENERATED.mkdir(parents=True, exist_ok=True)`) antes de lanzar el probe y el contrato lo pinea.
  Reprobado moviendo el directorio a un temporal: `just qa-large` → 350 frames idénticos, 8.3 s,
  fixtures restaurados.
- **Advisory — hash del artefacto**: `framemd5_sha256` ahora hashea los bytes exactos escritos en
  `framemd5-original.txt` (con newline final); `sha256sum` del archivo coincide con `result.txt`
  (`8fcec6eb...d777`) y con `framemd5-clean.txt`.
- **Advisory — orden de disco/limpieza**: el chequeo de >=6 GiB va después de `podman pull` y el
  job borra `source.mp4`/`clean.mp4` antes de reportar el disco final; el fallback de imagen si no
  hay GHCR publicada queda fuera (el workflow corre en `main`, donde `publish-image` mantiene `:ci`).

### Revisión de CodeRabbit (PR #88, `2c939c7`, 2026-12-17)

- **Minor — evidencia obsoleta en checkout reutilizado**: `tools/qa-largefile.py` borra
  `result.txt`, `framemd5-original.txt` y `framemd5-clean.txt` al arrancar (`unlink(missing_ok=True)`)
  antes de generar/medir, y escribe el `status=ok` al final; el contrato lo pinea. Un fallo posterior
  ya no deja un `status=ok` viejo junto a listados parciales.
- **Trivial — helper duplicado**: `withoutComments` se movió a
  `core/src/test/kotlin/com/metaexorcist/core/CiContractSupport.kt` y lo usan `CiContractTest` y
  `QaLargeWorkflowContractTest`.
- **Out of Scope Changes (warning)**: pide separar `.coderabbit.yaml` y la nota OSS de `AGENTS.md`
  de #29; se mantiene en el mismo PR porque el owner lo pidió explícitamente en S1 (y CodeRabbit no
  es juez; `request_changes_workflow`/`fail_commit_status` están desactivados).

## Primer run real de `qa-large.yml` (2026-12-17)

- `gh workflow run qa-large.yml --ref main` → run `49966127445`: el paso `Run just qa-large` falló
  con `PermissionError: [Errno 13] Permission denied: '/repo/build'`. Causa: el contenedor corre
  como `builder` (UID 1000) y el checkout del runner pertenece a otro UID; el bind mount read-write
  de `/repo` no era escribible por el contenedor.
- **Corrección**: la misma estrategia probada de `ci-fresh.sh`: montar el checkout read-only en
  `/src`, copiarlo dentro del contenedor a `/work/repo`, ejecutar allí `just qa-large` y copiar
  solo `result.txt`/`framemd5-*.txt` a `$RUNNER_TEMP/qa-large-result` (directorio 777) para el
  artefacto. El contrato pinea `:/src:ro` y `/work/repo`.
- Segundo run (`49967361249`, main `8a90aac`): `just qa-large` **pasó** dentro del contenedor
  (1.06 GiB, heap 64m, 350 frames idénticos, `framemd5 sha256 6faa...819b`, 56.3 s) pero el paso
  falló al final por `chmod -R a+rX /out` (el directorio es del UID del runner, no del contenedor).
  **Corrección**: `install -m 0644` de los tres ficheros a `/out/` sin tocar permisos del
  directorio (PR #90, main `7463c80`).
- Tercer run (`49968872050`, main `7463c80`): **SUCCESS** en 2m16s. `qa-large`: 1.06 GiB, heap
  64m, 350 frames con digests idénticos, `framemd5_sha256 6faa5899512614c9e8d53e91220650ac90e82a37b6af92603d881d097c30819b`,
  tiempo 45.2 s. Artefacto `qa-large-result` descargado: `result.txt`, `qa-large.log`,
  `framemd5-original.txt` y `framemd5-clean.txt`; `sha256sum` de ambos listados coincide con
  `result.txt`. El resumen del run lleva el log y el disco libre tras limpiar el contenedor.

## Log

- **L1** — 2026-12-17, el owner pidió investigar los `skipping` de CodeRabbit y seguir
  construyendo por `question`; eligió `#29 + ajuste CodeRabbit`. Diagnóstico: repo público con 0
  estrellas; el tier OSS exige trigger manual por debajo de 10 estrellas, y el pause por commits
  revisados es un ajuste separado (`auto_pause_after_reviewed_commits`, default 5).

- **L2** — 2026-12-17, implementada la unidad: workflow nocturno/manual de `just qa-large`,
  resultado con tiempo/heap/framemd5 en resumen y artefacto, contrato ejecutable de 5 pruebas y
  ajuste CodeRabbit/AGENTS. Evidencia local en §Progreso; verificación independiente pendiente por
  Risk item 5.

- **L3** — 2026-12-17, verificación independiente (`gentle-ai-verify`): **1 blocker** (clon limpio
  sin directorio `generated` hacía fallar `:core:test` antes del probe) y 2 advisories (hash no
  coincidía con el archivo adjunto; guard de disco antes del pull y sin limpiar medios). Corregidos
  en lote único: `GENERATED.mkdir`, hash de los bytes exactos, guard tras pull + limpieza; recheck
  limitado al blocker solicitado a la misma sesión del verificador.

- **L4** — 2026-12-17, recheck de `gentle-ai-verify`: **blocker resuelto, sin bloqueadores
  restantes**; hash coincide con ambos `framemd5` (`8fcec6eb...d777`) y contrato 5 PASS. `just qa`
  y `just qa-acceptance` (7 PASS · 0 FAIL · 1 NO PROBADO, criterio 8 en 7.3 s) verdes tras la
  corrección.

- **L5** — 2026-12-17, PR #88 abierto y CodeRabbit revisado tras trigger manual
  (`@coderabbitai review` → `pass`, revisión `6384400856`): sin blockers ni majors; 2 avisos
  inline corregidos (invalidación de evidencia previa y helper compartido) y check de «Out of
  Scope» aceptado porque el owner pidió el ajuste CodeRabbit en este PR (S1). Checks locales
  re-ejecutados en secuencia (`CiContractTest`, `QaLargeWorkflowContractTest`, `qa-large`,
  `ruff`/`format`/`ty`) verdes; se pushea el commit de corrección y se espera CI para mergear y
  lanzar el `workflow_dispatch` de `qa-large`.

- **L6** — 2026-12-17, PR #88 mergeado (`3364064`) y `workflow_dispatch` lanzado; el primer run
  real (`49966127445`) falló por `/repo` no escribible desde el contenedor (UID runner ≠ builder).
  Corregido en rama `fix/qa-large-container-run`: `/src` read-only + copia a `/work/repo` + salida
  a `$RUNNER_TEMP/qa-large-result`; contrato actualizado y pendiente PR/re-dispatch.

- **L7** — 2026-12-17, PR #89 mergeado (`8a90aac`) y relanzado el workflow: el segundo run
  (`49967361249`) ya pasó `just qa-large` dentro del contenedor (350 frames idénticos, 56.3 s)
  pero falló en `chmod -R a+rX /out`; corregido con `install -m 0644` en PR #90 (`7463c80`) y el
  tercer run (`49968872050`) quedó **SUCCESS** en 2m16s con artefacto y resumen verificados.

- **L8** — 2026-12-17, auditoría de cierre de #48: se añade a este registro la evidencia del run
  final `49968872050` y el estado real del workflow en `main`.

- **L9** — 2026-12-17, cambio de decisión del owner en `odd/tasks/pre-release-audit.md` (selección
  «P1 crítico + gate»): el criterio 8 sale del gate por PR. `tools/acceptance.py` lo reporta
  `NO PROBADO` con el motivo y lo delega a `qa-large` (workflow nocturno/manual) salvo
  `--include-large`; `QaLargeWorkflowContractTest` fija el opt-in; `just qa-large` sigue
  ejecutándolo. Observado: `just qa-acceptance` → `6 PASS · 0 FAIL · 2 NO PROBADO` sin generar
  1 GiB; `just qa` verde con el fixture `top-level-metadata.mp4`.
