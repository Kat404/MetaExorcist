# F5 — el tooling de verificación, al siguiente nivel

> Objetivo: que las puertas del repo **vean** lo que hoy no ven, y que las cifras no dependan de
> scraping. Es la fase que abre [#48](https://github.com/Kat404/MetaExorcist/issues/48), con seis
> fases ordenadas de menor riesgo a mayor coste. Rama `feat/f5-lint-con-tipos`, entrega en un PR por
> fase. Runner: `just qa` (suite + medio intacto + oráculo diferencial + puerta de imágenes + techo del
> SEI + puerta de permisos + build) y `just lint`.

## Specs

La especificación completa, con las seis fases y sus criterios, está en la issue
[#48](https://github.com/Kat404/MetaExorcist/issues/48). Aquí va la de la **Fase 1**, verbatim:

### Fase 1 — Lint que ve (riesgo nulo, valor inmediato)

Activar la resolución de tipos: `:core:detektMain :core:detektTest :data-iso:detektMain :data-iso:detektTest`
en vez de `:core:detekt :data-iso:detekt` (que es la tarea que corre **sin** resolución de tipos).

- [ ] `tools/lint.sh` y `check` lanzan las cuatro tareas con resolución de tipos.
- [ ] `just qa` sigue verde (verificado: hoy no aparece ni un hallazgo nuevo).
- [ ] `AGENTS.md` explica por qué se usan `detektMain`/`detektTest` y no `detekt`.

## Superficie de edición autorizada

```
core/build.gradle.kts
data-iso/build.gradle.kts
tools/lint.sh
justfile
AGENTS.md
odd/tasks/f5-verification-tooling.md
```

## Tasks

| ID | Tarea | Spec | Ruta | Estado |
|---|---|---|---|---|
| `F1` | **Lint que ve**: las cuatro tareas con resolución de tipos, y la ciega desactivada | Fase 1 | inline | ✅ **Hecho 2026-12-11** |
| `F2` | Cobertura sin scraping: **Kover 0.9.11** en vez de raspar el HTML de JaCoCo | Fase 2 | inline | ⬜ |
| `F3` | API estable: `abiValidation` del KGP, con un `apiDump` revisado a mano | Fase 3 | inline | ⬜ |
| `F4` | detekt 2.x, después de F1 (sin resolución de tipos la migración **pierde** reglas) | Fase 4 | inline | ⬜ |
| `F5` | Pruebas basadas en propiedades con **jqwik**, una por parser | Fase 5 | inline | ⬜ |
| `F6` | CI: `dependabot`, `dependency-review`, CodeQL y la imagen en GHCR por digest | Fase 6 | inline | ⬜ |

**Declaración de ruta**: todo inline, y en este orden. `F2` y `F4` tocan `tools/` y el build, así que
van detrás de `F1` ✓. `F4` **no** puede empezar hasta que `F1` esté mergeada: sin resolución de
tipos, la migración a 2.x pierde reglas en silencio ✓ (dice la issue). `F6` es independiente y puede
ir en paralelo ✓.

## Checks aplicables

```bash
just lint                       # detekt con tipos + ktlint
just check                      # el check de Gradle, que ahora incluye detektMain/detektTest
just test                       # la suite JVM, sin SDK
just qa-playback                # framemd5: el medio no puede cambiar
just qa-oracle                  # mat2 -s campo a campo
just qa-acceptance              # la matriz de 8 criterios
ruff check tools/ && ruff format --check tools/ && ty check tools/
just qa                         # gate completo, antes de cerrar la unidad
```

## Progreso

### Work unit 1 — F1: el lint que ve (2026-12-11)

**Qué**: la puerta de lint corre `detektMain` y `detektTest` de cada módulo, y la `detekt` del plugin
—que analiza todos los conjuntos de fuentes **sin resolver tipos**— queda **desactivada**, con `check`
dependiendo de las dos tareas que sí ven.

**Por qué la ciega se desactiva y no se deja**: si se dejara, el mismo código se reportaría dos
veces, y con la mitad ciega. La ciega además produce **falsos positivos** en las reglas que dependen
de los tipos.

**Medido, con un fichero sonda** (un `value?.length` sobre un `String` no nulo, un `let` y un `when`
sobre un booleano):

| Tarea | Qué reportó |
|---|---|
| `:core:detekt` (sin tipos) | **nada** |
| `:core:detektMain` (con tipos) | `UnnecessarySafeCall` y `UnreachableCode` |

**Medido, sobre el código real**: las cuatro tareas dan **0 hallazgos** ✓ —el riesgo nulo que decía
la issue— y `just lint` sale verde ✓.

**Medido, el cableado**: `:core:check --dry-run` lista `detektMain` y `detektTest` en el grafo ✓, y
`:core:detekt` sale **SKIPPED** ✓ (desactivada) ✓.

## Log

- **L1 — 2026-12-11, la pieza elegida por el owner** (verbatim de la `question`): "#48 Fase 1 — lint
  con tipos". Los otros candidatos eran **#20** (SAF + una pantalla, bloqueada por el dispositivo),
  **#19 (resto)** (la receta `just sdk`) y **la CI contra el 429** de Maven Central.
- **L2 — 2026-12-11, por qué esta fase es la primera**: la issue la pone la primera porque es la de
  **riesgo nulo y valor inmediato** ✓, y porque las Fases 2 y 4 tocan los mismos ficheros que esta ✓:
  hacerlas antes pisaría el trabajo. Y la Fase 4 depende de ésta —sin resolución de tipos, la
  migración a detekt 2.x **pierde reglas en silencio** ✓.
- **L3 — 2026-12-11, lo que la issue daba por hecho y resultó ser cierto**: «verificado: hoy no
  aparece ni un hallazgo nuevo» ✓ — medido: **0 hallazgos** en las cuatro tareas ✓. Y la diferencia
  entre la tarea ciega y la que ve **no** es de configuración: se midió con un fichero sonda ✓ (§
  Work unit 1).
