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

### Fase 2 — Cobertura sin scraping

`tools/coverage.py` hace regex sobre el `<tfoot>` del HTML de JaCoCo y devuelve 1 si baja del 70 %.
Si JaCoCo cambia el formato, la medición se convierte en un error de parseo en vez de un número.
Mientras tanto, `jacocoTestCoverageVerification` existe en el build y está sin configurar.

- [ ] Sustituir el scraping por **Kover 0.9.11** (`koverXmlReport` + regla
  `verify { rule { minBound(70) } }`), o bien configurar `jacocoTestCoverageVerification` y leer el
  XML de JaCoCo.
- [ ] **No usar Kover < 0.9.11**: verificado que 0.9.4 rompe con Kotlin 2.4 (`compileKotlinTask`).
- [ ] `just coverage` deja de depender del HTML y el suelo del 70 % lo impone el build, no un script.

### Fase 4 — detekt 2.x

Sólo después de la Fase 1, porque sin resolución de tipos la migración **pierde** reglas.

- [ ] Spike en rama: id `io.gitlab.arturbosch.detekt` → `dev.detekt`, versión `2.0.0-alpha.7`.
- [ ] Migrar `detekt.yml`: quitar `build: maxIssues`, renombrar los dos `threshold`.
- [ ] **Auditar los defaults que se han aflojado**: `MagicNumber.ignoreLocalVariableDeclaration`
  (ahora `true`), `LongParameterList` (ahora exige resolución de tipos), y cualquier otro
  `threshold` renombrado.
- [ ] Conteo de hallazgos antes/después con la misma config; si el número de reglas activas baja, se
  documenta por qué se acepta.
- [ ] La puerta sigue en 1.23.8 hasta que el spike esté verde.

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
| `F2` | Cobertura sin scraping: **Kover 0.9.11** en vez de raspar el HTML de JaCoCo | Fase 2 | inline | ✅ **Hecho 2026-12-11** |
| `F3` | API estable: `abiValidation` del KGP, con un `apiDump` revisado a mano | Fase 3 | inline | ⬜ |
| `F4` | detekt 2.x, después de F1 (sin resolución de tipos la migración **pierde** reglas) | Fase 4 | inline | ✅ **Hecho 2026-12-11** |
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

### Work unit 2 — F2: la cobertura sin scraping (2026-12-11)

**Qué**: JaCoCo fuera, Kover 0.9.11 dentro. El plugin de Kover aplica el agente, escribe un
**XML** y verifica el suelo en `koverVerify`, dentro de `check`. `tools/coverage.py` ya no raspa
nada: **lee el XML** y sólo informa ✓.

**Lo que cambia en el build**: `id("jacoco")` sale de los dos módulos ✓ y entra
`id("org.jetbrains.kotlinx.kover")` ✓ — sin versión, que la hereda de la raíz ✓ (un plugin con versión
en dos sitios son dos versiones esperando a discrepar) ✓.

**La regla del suelo**, por módulo:

```kotlin
bound {
    minValue.set(70)
    coverageUnits.set(CoverageUnit.INSTRUCTION)
    aggregationForGroup.set(AggregationType.COVERED_PERCENTAGE)
}
```

**Medido — el suelo muerde (RED → GREEN)**: con el suelo puesto en 99, `koverVerify` falla con

> Rule violated: instructions covered percentage is 89.055200, but expected minimum is 99

y con el suelo en 70 sale **BUILD SUCCESSFUL** ✓. O sea: el 70 % lo impone el build ✓, que es
justo lo que pedía la fase ✓.

**Medido — las cifras se movieron**, y hay que decirlo en voz alta porque es lo que más engaña:

| Módulo | JaCoCo | Kover |
|---|---|---|
| `:core` · instrucciones | 88 % | **89 %** |
| `:core` · ramas | 79 % | **78 %** |
| `:data-iso` · instrucciones | 92 % | **95 %** |
| `:data-iso` · ramas | 84 % | **84 %** |

**No es que el código esté mejor cubierto**: es que **Kover cuenta unidades distintas** ✓. Y el número
de clases **no es comparable**: JaCoCo contaba 38 clases en `:core` y Kover cuenta 18 ✓ — porque
Kover nombra las clases con fichero de origen y JaCoCo contaba también las sintéticas de los
lambdas ✓. Por eso el suelo se escribe como un **número fijo** —70 %— y no como «lo que haya medido
hoy» ✓: el suelo es un contrato ✓ y la medición es una medida ✓.

**Una trampa que costó un rato**: la documentación de Kover muestra `bound { metric = ...;
aggregation = ... }`, y en **0.9.11** esas propiedades **no existen** ✗ (el bloque `bound` tiene
`coverageUnits` y `aggregationForGroup` ✓). La API real se leyó del jar del plugin ✓, no de la
documentación ✗ — que es la versión que la issue citaba, de la 0.7 ✓.

### Work unit 3 — F4: detekt 2.x (2026-12-11)

**Qué**: el plugin pasa de `io.gitlab.arturbosch.detekt` 1.23.8 a **`dev.detekt` 2.0.0-alpha.7** ✓, y
`detekt.yml` se migra: fuera el bloque `build` (la `maxIssues` que en 1.x ponía a cero ya no existe ✓)
y los dos `threshold` renombrados a `allowedComplexity` y `allowedConditions` ✓ — las tres
propiedades que la issue nombraba ✓, y que el propio detekt 2.x enumera en su mensaje de error ✓.

**La puerta no se relajó**: `maxIssues: 0` en 1.x significaba «falla ante cualquier hallazgo» ✓, y
en 2.x **es el comportamiento por defecto** ✓ — medido: con 6 hallazgos y sin `maxIssues`, el build
falla igual ✓. Quitar la línea no aflojó nada ✓.

**El conteo de hallazgos, con la misma config**:

| | 1.23.8 | 2.0.0-alpha.7 |
|---|---|---|
| `:core` | 0 | 0 |
| `:data-iso` | 0 | 0 |
| sobre la **sonda** | 2 (`LongParameterList`, `MagicNumber`) | 1 (`LongParameterList`) |

**La auditoría de los defaults que se han aflojado**, que es el punto de la fase ✓:

| Regla | 1.23.8 | 2.0.0-alpha.7 | Qué se acepta |
|---|---|---|---|
| `MagicNumber.ignoreLocalVariableDeclaration` | `false` | **`true`** | Una declaración local con número mágico **ya no se señala**. Aceptado: las declaraciones locales son el sitio donde un número con nombre es una constante de verdad |
| `MagicNumber.ignorePropertyDeclaration` | `false` | **`true`** | Ídem, para propiedades |
| `LongParameterList` | dispara | **exige resolución de tipos** | No se pierde: **F1 ya da resolución de tipos** ✓, y está medido ✓ — la sonda la dispara en las dos versiones ✓ |

**Y una regla NUEVA que 2.x sí tiene y 1.23.8 no**: `UnnecessaryApply` ✗ — «apply expression can be
omitted» ✓. Encontró **3** sitios en el test de las dos rutas ✓ (un `Buffer().apply { ... }` cuyo
resultado se tira ✓) y se **arreglaron** ✓, no se configuraron ✓.

**Un beneficio que no estaba en el plan**: la deprecación de Gradle 10 que la registry documentaba
(`The ReportingExtension.file(String) method has been deprecated`) **desaparece** ✓ — medido con
`--warning-mode all`: con 1.23.8 salen tres avisos (los dos de AGP, que son de siempre ✓, y el de
detekt ✓); con 2.x salen sólo los dos de AGP ✓.

**Dos pruebas de que la config se sigue aplicando**, porque un linter que se ignora a sí mismo es
peor que no tener linter:

1. Una sonda con `0xFF` —que está en nuestro `ignoreNumbers` pero **no** en el de por defecto, que
   ignora `['-1','0','1','2']`— no salió como `MagicNumber` ✓.
2. `ExifTiff.kt` tiene 19 `return` ✓ y `ReturnCount` está activo con `max: 2` ✓: sin nuestro
   `excludes` habría saltado ✓. El lint está verde ✓ → la exclusión se aplica ✓.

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
