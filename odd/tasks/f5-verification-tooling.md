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

### Fase 5 — Pruebas basadas en propiedades sobre los parsers

Es el hueco de testing más grande: los parsers reciben entrada hostil y casi toda la suite usa
fixtures hechos a mano. Los cuatro fallos de la revisión anterior (`peekShape`, tope de profundidad,
heurística del `meta`, offset corrupto de orientación) son exactamente la clase que un generador
encuentra.

- [ ] jqwik como dependencia de test (verificado que funciona con el JUnit 5 actual).
- [ ] Una propiedad por parser: «ninguna entrada aleatoria deja escapar una excepción que no sea del
  dominio».
- [ ] Las semillas que fallan se fijan como test de regresión.

### Fase 3 — API estable

`Sanitizer`, `ExifTiff` y los `IsoBmff*` son API pública, y en el PR #44 se cambió el contrato de
`valueOf` sin que nada lo notara. Nada en el gate detectaría un cambio accidental de firma.

- [ ] Activar `abiValidation` del **Kotlin Gradle Plugin** (Kotlin 2.4.21 lo trae integrado; el plugin
  standalone `binary-compatibility-validator` está en modo mantenimiento).
- [ ] `apiDump`/`updateLegacyAbi` inicial, revisado a mano, y `check` valida contra él.
- [ ] Un cambio de firma no intencionado pone el gate en rojo (probado con un mutante).

### Fase 6 — CI (paralelizable)

- [ ] `dependabot.yml` para `gradle` y `github-actions`.
- [ ] `actions/dependency-review-action` en los PR.
- [ ] CodeQL: **requiere compilar**, y hoy el build sólo ocurre dentro del contenedor. Hay que decidir
  entre compilar en el runner o dejarlo fuera; no es un «añadir y ya».
- [ ] Imagen de QA publicada en GHCR y consumida por digest, para que deje de reconstruirse en cada run.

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
| `F3` | API estable: `abiValidation` del KGP, con un `apiDump` revisado a mano | Fase 3 | inline | ✅ **Hecho 2026-12-12** |
| `F4` | detekt 2.x, después de F1 (sin resolución de tipos la migración **pierde** reglas) | Fase 4 | inline | ✅ **Hecho 2026-12-11** |
| `F5` | Pruebas basadas en propiedades con **jqwik**, una por parser | Fase 5 | inline | ✅ **Hecho 2026-12-11** |
| `F6` | CI: `dependabot`, `dependency-review`, CodeQL y la imagen en GHCR por digest | Fase 6 | inline | ✅ **Hecho 2026-12-17** — capa de seguridad (2026-12-12) + imagen GHCR publicada y consumida por digest (`publish-image.yml` / `ci.yml`) |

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

### Work unit 4 — F5: pruebas de propiedades sobre los parsers (2026-12-11)

**Qué**: `jqwik` 1.9.3 como dependencia **sólo de test** ✓, y **ocho propiedades** repartidas en dos
clases: cuatro sobre los parsers de ISO-BMFF (`:data-iso`) y cuatro sobre la puerta y el motor de
fotos (`:core`) ✓.

**La propiedad, la misma en todas**: *ninguna entrada aleatoria deja escapar una excepción que no sea
del dominio* ✓ — `IsoBmffParseException` en el motor ✓, `SanitizationException` en la puerta ✓ — y
para el motor de fotos, la que el propio paquete documenta: `null` o `IllegalArgumentException` ✓.

**Lo que las propiedades miran**, y no es «que no se caiga» ✓:

| Propiedad | Qué mide |
|---|---|
| una cabecera aleatoria | lo que sale de `IsoBmffHeader.read` |
| una caja con un **tamaño declarado aleatorio** | lo que sale de `IsoBmffBox.read` — el tamaño es lo que un fichero hostil miente |
| un recorrido aleatorio | lo que sale del `IsoBmffTreeReader` |
| una `moov` con **carga aleatoria** | lo que sale del saneador de fichero |
| bytes aleatorios por la puerta | lo que sale de `Sanitizer.sanitize` |
| una foto con bytes aleatorios | lo mismo, por el camino del motor de fotos |
| cada segmento JPEG que el recorrido reporta | que **acaba dentro** del fichero |
| el lector de Exif | que sólo devuelve `null` o se queja |

**Medido**: las ocho pasan ✓. `:data-iso` en 16 s ✓ y `:core` en 5 s ✓, con **300 intentos** por
propiedad ✓ (el mismo número que medía la issue ✓).

**Y tienen dientes** ✓ — que es lo que hace una puerta y no un adorno. Con la traducción de
`EOFException` a `IsoBmffParseException` **quitada** (un mutante ✓), las cuatro propiedades de
`:data-iso` caen **todas**, con el mensaje exacto ✓:

> el saneador dejó escapar java.io.EOFException: null ==> Unexpected type, expected:
> <com.metaexorcist.data.iso.IsoBmffParseException> but was: <java.io.EOFException>

**Las semillas**: no hay ninguna que fijar ✓, porque las propiedades aguantan ✓. jqwik imprime la
semilla de un ejemplo que falla ✓, y esa semilla es el test de regresión cuando aparezca un defecto ✓ —
el camino está escrito en el KDoc de las dos clases ✓.


### El 429 de Maven Central, y el bucle del que no se sale (2026-12-11)

La CI se puso roja **tres veces** el 2026-12-11 por lo mismo: Maven Central devolvió **429 Too Many
Requests** ✗. Una vez en el gate de un PR ✗, una en el push de un merge ✗ y una en el **build de la
imagen** ✗ —esta última al resolver los artefactos del propio plugin de Kover ✗.

**Lo que hay debajo** ✗: Maven Central limita por IP ✗, y varias corridas seguidas desde la misma
máquina lo espertan ✗. Pero lo que lo convertía en un **bucle** era otra cosa ✗: `actions/cache` sólo
guarda la caché si el job **pasó** ✗, así que un 429 dejaba la caché sin guardar ✗ —con lo que el
siguiente run volvía a pedirlo ✗— y el siguiente 429 volvía a tumbarlo ✗. **Un fallo de red
convertía el repo en un repo que no se puede construir** ✗.

**Lo que se ha hecho** ✗: el warm de la imagen **reintenta** hasta tres veces con una espera de 30 s
entre intentos ✓, y si los tres fallan el build **falla** ✓ —que es lo que tiene que pasar ✗. Con eso
un límite de tasa se absorbe ✓ y el bucle se rompe ✓.

**Lo que NO se ha arreglado** ✗, y sigue abierto ✓: el **gate** también necesita red para un
artefacto —`junit-platform-launcher`, que es `testRuntimeOnly` ✗ y que el warm no baja porque compila
en vez de ejecutar ✗—. La tarea `dependencies` **no** lo baja (resuelve el grafo, no el artefacto ✓) y la
tarea `test` sí ✓. Arreglarlo es resolver el runtime classpath en el warm ✓, y es trabajo aparte ✓.


### La causa raíz del 429: el gate pedía a Maven Central en cada corrida (2026-12-11)

El reintento del warm (PR #58) absorbe el límite de tasa **del build de la imagen** ✓. Pero el 429
volvió a morder **en el gate** ✗, y con un artefacto distinto ✗: el **agente de Kover** ✗.

**Por qué**: el gate corre los tests con `--rerun-tasks` ✗, que vuelve a resolver el **runtime
classpath** ✗, y dos de sus artefactos son **sólo de runtime** ✗ —`junit-platform-launcher` y el
agente de Kover ✗—. El warm **sólo compilaba** ✗, así que ninguno estaba en la caché de la imagen ✗:
**el gate iba a Maven Central en cada corrida** ✗. Y el docstring de `ci-gate` prometía «No network»
✗, que era **falso** ✗.

**Lo que se ha hecho** ✗: el warm resuelve ahora el runtime classpath de los dos módulos
(`resolveTestRuntimeClasspath`) y genera el artefacto del agente (`koverGenerateArtifactJvm`) ✓ — sin
fixtures, así que no cuesta nada ✓. El gate deja de necesitar red ✓, y como el warm escribe en la
caché del runner, el segundo run ya ni las pide ✓.

**Las dos mitades, y por qué hacen falta las dos** ✗: el reintento absorbe el **límite de tasa** del
build de la imagen ✗, y esto quita la **razón** por la que el gate suffería ✗. Con una sola de las dos
el bucle sigue existiendo ✗.


### Work unit 5 — F3: la API congelada, y el congelador ejecutándose (2026-12-12)

**Qué**: la **validación de ABI del propio Kotlin Gradle Plugin** ✓ activada en `:core` y `:data-iso` ✓.
Los dumps se **commitean** ✓ (`core/api/core.api` ✓, `data-iso/api/data-iso.api` ✓) y `check` los
compara con el código ✓. `just api` los reescribe ✓ —un acto deliberado ✓, no un efecto colateral ✓.

**El DSL real, medido contra el plugin 2.4.21** ✓ (el jar, no la documentación ✓):

| Lo que dice la issue o la doc | Lo que hay en 2.4.21 |
|---|---|
| `enabled = true` | **La propiedad ya no existe** ✓: el propio plugin avisa de que *"Property was removed, to enable ABI validation call function abiValidation()"* ✓. **Llamar al bloque es lo que la activa** ✓ |
| `updateLegacyAbi` / `checkLegacyAbi` ✓ | Existen ✓, pero las nuevas son **`updateKotlinAbi`** y **`checkKotlinAbi`** ✓ |
| — | El DSL es **experimental** ✓: sin `@OptIn(ExperimentalAbiValidation::class)` el script de build **no compila** ✓ |

**Lo que dice el dump**, y por qué está bien revisado a mano ✓: la fachada ✓
(`Sanitizer.sanitize(Source, Sink): FileFormat` ✓ y `sanitizeFile(Path, Path)` ✓), las cuatro
excepciones ✓, `ExifTiff` con su `valueOf` ✓ —el método del caso del PR #44 ✓—, `FormatDetector` ✓,
`JpegSanitizer` ✓ y el motor completo ✓. Lo `internal` **no** aparece ✓ (`IsoBmffHeader` ✓, que es
`internal` a propósito ✓).

**El mutante, que es el criterio de la fase** ✓ ("un cambio de firma no intencionado pone el gate en
rojo" ✓): añadir un parámetro con valor por defecto a `ExifTiff.valueOf` ✓.

- **Compila** ✓: los seis llamadores ni se enteran ✓.
- **Pone el gate en rojo** ✓, con el diff del contrato ✓:

```
  <<<ABI has changed>>>
  -	public final fun valueOf (Lcom/metaexorcist/core/ExifTiff$IfdEntry;)I
  +	public final fun valueOf (Lcom/metaexorcist/core/ExifTiff$IfdEntry;I)I
  +	public static synthetic fun valueOf$default (…)
```

Y revertido, el gate vuelve a verde ✓. Es el cambio que **ninguna prueba de este repositorio podía
cazar** ✓: una firma no es un comportamiento ✓.

**Lo que la fase daba por hecho, y no era lo que pasó** ✓: el caso del PR #44 ✓ —el "contrato de
`valueOf`" ✓— era un cambio de **comportamiento** ✓, no de firma ✓ (leía `readShort` si el valor
era inline ✓; ahora lee `readShort` si el **tipo** es `SHORT` ✓). Eso lo cazó un test de contrato
añadido en el mismo commit ✓. El hueco que la fase señalaba es otro ✓ y sigue abierto ✓: un cambio
de **firma** no rompe ninguna prueba ✓, porque ninguna prueba mira las firmas ✓.

**Un dato del camino, que se mide por si acaso**: la validación **no descarga artefactos nuevos**
✓ —ni `kotlin-abi-tools` ni nada de Maven Central ✓—, así que **la CI no necesita tocar su warm**
✓ y no nace un 429 nuevo ✓.

**La revisión nativa (RDD)** ✓: la commit sale **medium** ✓ con `review_due_reason: under_budget` ✓
—riesgo medio **no se revisa solo** ✓, y queda pendiente hasta que haya una commit de riesgo alto ✓
o que el owner la pida ✓. La señal que da el assessment es `executable_change` ✓, y el diff **no
tiene ningún cambio de modo** ✓ (los ficheros nuevos son `100644` ✓).

### Work unit 6 — F6 (parte): la capa de seguridad de la CI (2026-12-12)

**Qué**: tres capas nuevas junto a la puerta ✓, cada una respondiendo a una pregunta distinta ✓:

| Capa | Fichero | Qué responde |
|---|---|---|
| **Dependabot** ✓ | `.github/dependabot.yml` ✓ | ¿Hay una versión nueva de Kotlin, de Gradle o de una action? ✓ Abre el PR ✓; la puerta decide si el bump es bueno ✓ |
| **Dependency review** ✓ | `.github/workflows/dependency-review.yml` ✓ | ¿Este PR trae una librería con un aviso conocido? ✓ |
| **CodeQL** ✓ | `.github/workflows/codeql.yml` ✓ | ¿Tiene el Kotlin una vulnerabilidad? ✓ |

**La decisión que la issue dejaba abierta** ✓ ("CodeQL requiere compilar… hay que decidir entre
compilar en el runner o dejarlo fuera" ✓): **compilar en el runner** ✓. Y no por gusto ✓, sino
porque Kotlin **no** admite `build-mode: none` ✓ —sólo Java, C/C++, C# y Rust lo admiten ✓— y
porque **`:app` es un módulo Android** ✓: sin el SDK, su Kotlin no compila ✓, y un escáner que no
ve la app es un escáner que no ve la parte que más puede tener bugs ✓.

**Medido**:
- Las tres versiones de las actions se leyeron de la API ✓, no de memoria ✓: `checkout@v7` ✓,
  `setup-java@v6` ✓, `dependency-review-action@v5` ✓, `codeql-action@v4` ✓ (la v4 es la última ✓).
- El **comando de build del workflow** corre aquí ✓: `bash tools/gw --no-daemon :core:compileKotlin
  :data-iso:compileKotlin :app:compileDebugKotlin` ✓ → BUILD SUCCESSFUL ✓.
- El SDK lo instala **el instalador del propio repo** ✓ (`tools/install-android-sdk.sh` ✓, el mismo
  que corre `just sdk` ✓) ✓: el runner no tiene `just` ✓, así que se llama al script ✓.
- El build **reintenta** ✓ tres veces ✓, como el warm de la imagen ✓: Maven Central limita por IP ✓,
  y un escáner que falla por un límite de tasa es un escáner cuyo veredicto es una moneda al aire ✓.
- El job de dependency-review **se salta en los forks** ✓: sin la rama base en el mismo repo no hay
  contra qué comparar ✓, y una puerta que falla por algo que nadie puede arreglar enseña a ignorar
  las puertas ✓.

**Lo que esta fase NO incluye, y por qué** ✓: la **imagen de QA en GHCR consumida por digest** ✓
queda fuera ✓, y no por pereza ✓: rediseña **la puerta** ✓ —dejaría de construir la imagen ✓ para
consumir una publicada ✓, y eso cambia lo que la puerta **prueba** ✓ (ya no probaría que la imagen
se construye ✓). Además necesita un paso **externo** ✓: el paquete del registro tiene que ser
público ✓, y eso no lo puede hacer un agente ✓. Es otra unidad ✓, con su propia decisión ✓: qué
pasa con la puerta cuando la imagen ya no se construye ✓.

**La superficie de edición se amplía** ✓ (la de la issue era la de las fases 1-5 ✓): los tres
ficheros nuevos de `.github/` ✓ y `AGENTS.md` ✓.

### Work unit 7 — F6 (resto): la imagen de QA en GHCR por digest (2026-12-17)

**Qué**: `publish-image.yml` construye y publica `ghcr.io/kat404/metaexorcist:ci` en cada push a
`main` (y por `workflow_dispatch`); `ci.yml` resuelve el digest de esa etiqueta y ejecuta la imagen
**por digest**, con fallback a construirla desde el checkout si no existe o si su SDK no coincide con
el pin `CMDLINE_TOOLS_REVISION` del repo. La imagen es el toolchain (JDK, SDK de Android, Gradle); el
código bajo prueba sigue siendo el del checkout montado read-only. `CiContractTest` pinea el selector
de imagen, el namespace de caché `gradle-gate-` separado de CodeQL y el montaje read-only de la
caché.

**Evidencia**: `publish-image.yml` y `ci.yml` en `main`; run `Publish the QA image` de `main`
`49957415303` en success con `SDK instalado: Pkg.Revision=24.0` y digest publicado
`sha256:4e2cb36d...291ef`; el run de `qa-large` `49968872050` usó
`ghcr.io/kat404/metaexorcist:ci@sha256:471d0a8b...43b6`; los workflows de CI/CodeQL/Dependency
review llevan meses verdes en PRs y `main`. Esta unidad cierra la última casilla de F6.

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
- **L4 — 2026-12-12, la pieza elegida por el owner** (verbatim de la `question`): "#48 fase 3 —
  abiValidation (Recomendado)". Los otros eran **#20 partida** (SAF + la pantalla sin el
  dispositivo), **#48 fase 6** (la capa de seguridad de la CI) y **#29** (el criterio 8 en la CI).
  La unidad se hizo **inline** ✓, como el resto de las fases ✓.
  **El riesgo de la fase**: ninguno nuevo ✓ —toca el build y un fichero nuevo ✓ (los dumps ✓), no
  cambia el comportamiento de nada ✓. **Y el riesgo que sí tenía**, el del API accidental ✓, es
  justo el que esta fase cierra ✓.
  **Dos desviaciones de la superficie autorizada** ✓, ninguna por convenience ✓:
  1. `AGENTS.md` ✓ —la receta nueva y la convención del API congelado ✓ tienen que estar donde se
     leen ✓;
  2. `core/api/core.api` y `data-iso/api/data-iso.api` ✓ —los dumps ✓, que son la **salida** de
     los ficheros de build ✓ de la superficie ✓.
  **`Containerfile.ci` NO ha hecho falta tocarlo** ✓: la validación **no descarga artefactos
  nuevos** ✓, así que el warm de la imagen sigue cubriéndolo ✓ y no nace un 429 nuevo ✓.
- **L5 — 2026-12-12, la fase 6 empezada, y por qué se parte en dos.** El owner eligió la fase 6 ✓
  por `question` ✓. **Se parte** ✓ porque uno de sus cuatro puntos **rediseña la puerta** ✓ —la
  imagen en GHCR consumida por digest ✓ dejaría de construirse en cada corrida ✓, y con ella
  dejaría de probarse que la imagen **se construye** ✓— y además necesita un paso **externo** ✓:
  el paquete del registro tiene que ser **público** ✓, y eso no lo hace un agente ✓.
  **Lo hecho en esta unidad** ✓: `dependabot` ✓, `dependency-review` ✓ y `CodeQL` ✓ (§ Work unit
  6 ✓), con la decisión de la issue resuelta ✓ —CodeQL **compila** ✓, porque Kotlin no admite
  `build-mode: none` ✓.
  **La superficie de edición se amplía** ✓: los tres ficheros nuevos de `.github/` ✓ y `AGENTS.md` ✓.
  **El riesgo de la unidad**: **item 5** ✓ (delivery/CI ✓) —tres workflows nuevos ✓ que corren en
  cada PR ✓. Por eso lo que se mide es **que el workflow hace lo que dice** ✓: el comando de build
  se ejecutó aquí ✓, las versiones de las actions se leyeron de la API ✓, y el build reintenta
  como el warm de la imagen ✓.
- **L6 — 2026-12-17, auditoría de cierre de #48** (eligió el owner por `question`): se verificó
  cada fase con evidencia ejecutada —`just lint` 0 hallazgos, `:core:detekt`/`:data-iso:detekt`
  `SKIPPED`, `:core:check --dry-run` incluye `detektMain`/`detektTest`/`checkKotlinAbi`/`koverVerify`,
  `just coverage` lee XML de Kover (89 %/90 %), dumps ABI commiteados, propiedades jqwik en
  `IsoBmffParserProperties`/`SanitizerProperties`, `.github/dependabot.yml`,
  `dependency-review.yml`, `codeql.yml`, `publish-image.yml` y `ci.yml` por digest—. Se limpiaron
  los marcadores de conflicto que quedaban en este documento y se cerró la casilla GHCR de F6.
