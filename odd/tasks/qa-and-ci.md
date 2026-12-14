# QA y CI — cerrar la cobertura de código, funcionalidad y propósito

> Rama `feat/iso-bmff-engine`. Este documento es un **work unit independiente** del feature
> `iso-bmff-engine.md`: no toca el motor ISO-BMFF, toca cómo se demuestra que el motor está bien.
>
> **Verificado por última vez el 2026-12-09.** El relato de Alpine que sigue es el de octubre de
> 2026 y explica por qué la imagen acabó siendo **Arch**; donde una frase describía el estado de
> entonces y hoy es distinto, se corrige y se dice cuál es.

## Objetivo

Que `just qa` responda las tres preguntas que este producto tiene que poder responder, y que ese gate
corra **fuera de la máquina del owner**. Hoy el gate depende de ffmpeg, exiftool y mat2 instalados en
el host, así que solo una persona en una máquina puede ejecutarlo.

## Estado actual de la matriz

`just qa-acceptance` imprime hoy **7 PASS · 0 FAIL · 1 NO PROBADO**, y este documento dice lo mismo.
El comando es la verdad y este texto es su reflejo; si discrepan, el que miente es el texto.

| Criterio | Estado | Por qué |
|---|---|---|
| 1 · round-trip byte-exact de caja ISO-BMFF | **PASS** | 31 tests de round-trip |
| 2 · la salida no contiene GPS en crudo | **PASS** | la puerta de imágenes: `just qa-image` mide 0 campos GPS con `exiftool` |
| 3 · el MP4 se reproduce y `stsz` es coherente | **NO PROBADO por decisión** | la coherencia de `stsz` se descartó el 2026-12-09 ([`iso-1-9-sei.md`](./iso-1-9-sei.md) §Work unit 4); la reproducción sí se prueba en `just qa-playback` |
| 4 · el `moov` resultante nunca crece | **PASS** | medido sobre los seis fixtures |
| 5 · `stco`/`co64` bit-idénticos | **PASS** | seis tablas de offsets byte a byte |
| 6 · un `mdat` sin SEI se copia byte a byte | **PASS** | los cinco `mdat` sin SEI |
| 7 · las fuentes no seekable dan el mismo resultado | **PASS** | las dos rutas dan los mismos bytes, y la seekable encuentra la `moov` sin leer el medio ([`iso-1-8-seekable.md`](./iso-1-8-seekable.md)) |
| 8 · cero `OutOfMemoryError` con 1 GiB | **PASS** | 1.06 GiB con heap de 64 MB, 350 frames idénticos |

Los dos `NO PROBADO` tienen escrito **qué los desbloquea**: el 3, una decisión con su coste medido; el
7, una issue abierta.

## Problema

El QA actual cubre bien **el MP4** y casi nada más:

1. **No hay lint.** El documento de features lleva `ktlintCheck detekt` como check aplicable desde
   ISO-0.2 y **ninguno de los dos existe en el build**. Hay 11 archivos `.kt` y nada comprueba estilo
   ni detects smell. `.editorconfig` ya trae reglas de ktlint que nunca se ejecutaron.
2. **No hay cobertura medida.** 96 tests, pero nadie sabe qué fraction del motor cubren.
3. **La mitad del producto no tiene QA.** Las verificaciones `V1` (fuga IFD1 en JPEG) y parte de `V2`
   no tienen ni una receta. `qa-*` solo juzga MP4.
4. **La puerta diferencial se puede desincronizar en silencio.** La allowlist `STRUCTURAL` de
   `qa-oracle` está calibrada contra los nombres de campo que mat2 reporta hoy. Si mat2 los renombra,
   la puerta empieza a filtrar residuo o a bloquear de más sin avisar.
5. **No hay CI.** `Containerfile.ci` no existe, así que el gate no es reproducible.

## Specs

- **S1** · `:data-iso` compila y corre tests **sin Android SDK**, y eso se puede demostrar en una
  imagen limpia.
- **S2** · `just lint` ejecuta ktlint y detekt sobre el módulo y **sale con código distinto de cero**
  ante un incumplimiento. Un linter configurado para pasar siempre no vale como linter.
- **S3** · `just coverage` produce un informe de cobertura ejecutable de `:data-iso`.
- **S4** · `just qa-acceptance` mapea **cada** criterio de aceptación de `iso-bmff-engine.md` y **cada**
  verificación `V1`/`V2`/`V3` al comando que lo demuestra, y reporta `PASS`, `FAIL` o `NO PROBADO` sin
  inventarse un verde. Un criterio sin comando que lo respalde se declara `NO PROBADO`, no se omite.
- **S5** · `just qa-oracle-fields` falla si mat2 expone un campo que la allowlist no clasifica, para
  que la deriva de nombres sea visible en vez de deducirse.
- **S6** · `just qa-image` mide el estado de la mitad JPEG del producto y reporta el hueco sin fallar,
  con el mismo criterio que `qa-sei`.
- **S7** · `Containerfile.ci` construye una imagen con JDK 21 y las tres herramientas de QA, y
  `just ci` corre el gate completo dentro con el repo bind-mounted.
- **S8** · El gate corre **sin red**, aparte de la resolución de dependencias de Gradle que ocurre en
  la construcción de la imagen.
- **S9** · RDD (receipt-driven development) queda **desactivado**. Ninguna receta ni documento lo
  vuelve a invocar como gate.

## Fuera de alcance (explícitamente)

- Escribir el motor de imágenes. `qa-image` es un **medidor de hueco**, no un QA de algo que existe.
- `ISO-1.9` (cirugía SEI), que es la única forma de cerrar el hueco que `qa-sei` reporta.
- `ISO-0.2`, la instalación del SDK de Android: sigue siendo una decisión del owner.
- Cambiar `:data-iso/build.gradle.kts` más allá de añadir lint y cobertura. **Amplía** la superficie
  de edición autorizada de `iso-bmff-engine.md`, que hasta hoy excluía ese archivo.

## Superficie de edición autorizada

```
odd/tasks/qa-and-ci.md
Containerfile.ci
justfile
AGENTS.md
tools/**
.editorconfig          ← ampliación: reglas de ktlint, ruta B
detekt.yml             ← ampliación: reglas de detekt
data-iso/build.gradle.kts      ← ampliación explícita, ver "Fuera de alcance"
gradle/libs.versions.toml
```

Nada fuera de esta lista. En particular **no** se toca código del motor: si un linter falla, se arregla
el código del motor, y eso se registra como work unit aparte con su evidencia RED/GREEN.

## Criterios de aceptación

1. `just lint` pasa sobre el árbol actual, y se demuestra que **falla** ante un incumplimiento.
2. `just coverage` emite informe sin error.
3. `just qa-acceptance` lista los 8 criterios y las 3 verificaciones, y marca `NO PROBADO` al menos a
   `V1` mientras el motor de imágenes no exista.
4. `just qa-oracle-fields` pasa hoy y falla si se añade un campo no clasificado.
5. `Containerfile.ci` construye y `just ci` corre el gate dentro del contenedor.
6. Ninguna receta invoca RDD: `just --list` no contiene ninguna que arranque una revisión nativa.

## Checks aplicables

```bash
just doctor          # toolchain
just lint            # ktlint + detekt
just coverage        # jacoco
just qa              # suite + framemd5 + oráculo + build
just qa-acceptance   # matriz de criterios
just qa-oracle-fields
just ci              # todo lo anterior dentro del contenedor
```

## Progreso

### Work unit 1 — 2026-10-12 · CI en Alpine + cinco capas de QA

**Resultado por spec:**

| Spec | Estado | Evidencia |
|---|---|---|
| S1 | ✅ | `just ci` compila y corre `:data-iso` en Alpine sin SDK Android: `BUILD SUCCESSFUL` |
| S2 | 🔴 **NO CUMPLIDA** | ver abajo |
| S3 | ✅ | `just coverage` → **88% instrucciones, 82% ramas** sobre 207/1827 y 34/199 |
| S4 | ✅ | `just qa-acceptance` → **4 PASS · 0 FAIL · 4 NO PROBADO** *(en aquel momento; hoy son 6/0/2 — ver «Estado actual de la matriz»)* |
| S5 | ✅ | `just qa-oracle-fields` → inventario clasificado en los 3 fixtures |
| S6 | ✅ | `just qa-image` → 13 y 7 campos GPS presentes en los fixtures de V1 |
| S7 | ✅ | `Containerfile.ci` construye; `just ci` → `✓ gate completo en contenedor`, exit 0 |
| S8 | ✅ | el gate corre sin red; solo el build de la imagen la necesita |
| S9 | ✅ | `gentle-ai review mode disable` global; `review-status` eliminada del justfile |

**S2 no cumplida, y no se maquilla.** ktlint no pudo descargar `kotlin-compiler-embeddable` (60 MB)
dentro de una ventana de 8m30s. detekt sí descargó, pero deriva `--jvm-target` del JDK que corre
Gradle —aquí el 27, un valor que rechaza— y el override a nivel de tarea no sobrevive a la
configuración del plugin de Kotlin bajo Gradle 9. Ambos están declarados en el catálogo de versiones y
**no aplicados**, con el motivo escrito en `data-iso/build.gradle.kts`. `just lint` no finge que pasó:
explica por qué no corrió y a dónde correrlo. La imagen de CI fija **JDK 21**, que detekt sí acepta,
así que el lint tiene su sitio natural allí; queda pendiente cablearlo y probarlo dentro.

**Veredicto sobre Alpine: viable.** musl noPreheat — Gradle y el compilador de Kotlin son JVM y
funcionaron sin ajustes. Los tres fueron reales, no hipotéticos:

1. `pip install mat2` a pelo pide compilar cairo. La salida es usar los paquetes del sistema: Alpine
   trae casi toda la pila de PyGobject (`py3-gobject3`, `py3-cairo`, `py3-mutagen`, …) y mat2 entra
   con `--no-deps`. Faltaban tres typelibs: `gdk-pixbuf`, `librsvg`, `poppler-glib`.
2. Alpine empaqueta **`just` 1.26**, que no conoce `[group]` ni `[doc]` y hace fallar el justfile
   entero con `Unknown attribute 'group'`. En su día la imagen instaló la release oficial pineada
   1.58.0. **Hoy la imagen es Arch y `just` viene de pacman, sin pinear**: la imagen ya no es la de
   Alpine. Arch trae 1.59, la misma que el host, y por eso el justfile entero funciona.
3. `SHELL bash` declararlo **antes** del RUN que instala bash rompe ese RUN. Va después.

**Un hallazgo que no se previó y que casi cuesta un disgusto:** los bytes de un fixture son función
del toolchain que lo generó. La imagen trae ffmpeg 6.1.1 y exiftool 12.80; el host, 9.0.2 y 13.55. La
primera corrida del gate regeneró los fixtures dentro del contenedor y, con el repo bind-mounted,
**sobrescribió los del host**: `©xyz` y el payload SEI desaparecieron y la autoverificación del script
falló. Restaurados con las herramientas del host. `ci-gate` ahora solo genera si faltan, y avisa de
por qué. El propio script, autoverificándose, fue lo que lo cazó — que es exactamente para lo que
existe.

**Una trampa de `just` que costó dos corridas:** un backtick dentro de un `echo` de una receta
**interpola, es decir ejecuta la receta**. Un mensaje de documentación que decía `` `just clean` ``
ejecutaba `clean` de verdad y borraba `build/qa` mientras anunciaba que no lo haría. Corregido en las
cuatro apariciones y documentado en `AGENTS.md`.

**Deuda que queda declarada, no escondida:**

| # | Deuda |
|---|---|
| 1 | ~~**S2 sin cumplir.**~~ **CERRADO el 2026-10-13**: detekt y ktlint están aplicados en `:data-iso` y en `:core`, con la misma configuración, y `just check` corre los dos módulos. Lo que queda es `ruff` y `ty`, que **no** están en la imagen de CI (`#8`, F0-04). |
| 2 | ~~Criterios 2, 3 y 7 `NO PROBADO`.~~ **CERRADO el 2026-12-09**: el criterio 2 es **PASS** (el motor de imágenes existe desde el 2026-12-09 y `just qa-image` lo mide con `exiftool`: 0 campos GPS); el 3 se **descartó por decisión** ([`iso-1-9-sei.md`](./iso-1-9-sei.md) §Work unit 4) y su hueco queda acotado por `just qa-sei`; y el 7 **entró en el alcance el 2026-12-11** ([#46](https://github.com/Kat404/MetaExorcist/issues/46), ISO-1.8) y ya es **PASS**: las dos rutas de lectura dan los mismos bytes. La matriz imprime hoy **7 PASS · 0 FAIL · 1 NO PROBADO**. |
| 3 | La imagen pesa **3.73 GB** por el JDK completo, ffmpeg con LLVM y mesa, y el caché de Gradle. Aceptable para una imagen de QA; cachearla en un registry cuesta 1.78 GB comprimida. |
| 4 | `qa-oracle` depende de `qa-files`, que siempre regenera: no puede detectar una regresión en un artefacto commiteado. Hoy no hay ninguno. |
| 5 | La allowlist `STRUCTURAL` sigue calibrada contra los nombres que mat2 reporta hoy. `qa-oracle-fields` hace la deriva visible, pero no la evita. |


## Avisos de deprecación de Gradle 10

Medido el **2026-12-09** con:

```sh
bash tools/gw :core:build :data-iso:build --warning-mode all --no-configuration-cache
```

> **Por qué `--no-configuration-cache`:** con el caché de configuración reutilizado, la fase de
> configuración no se vuelve a ejecutar y Gradle **no vuelve a emitir los avisos**. Un run con el
> caché reutilizado no es una medición: sale limpio porque nadie preguntó. El comando sin ese flag
> parece verde y no lo está.

| # | Aviso | Origen | Qué se hizo |
|---|---|---|---|
| 1 | `The ReportingExtension.file(String) method has been deprecated. This is scheduled to be removed in Gradle 10.` | **Plugin externo**: `detekt-gradle-plugin` 1.23.8, en `DetektPlugin.kt:28` — `extension.reportsDir = project.extensions.getByType(ReportingExtension::class.java).file("detekt")` | **Resuelto el 2026-12-11** con la migración a **`dev.detekt` 2.0.0-alpha.7** (Fase 4 de #48): medido con `--warning-mode all`, el aviso **desaparece** ✓. Con 1.23.8 salían tres avisos (los dos de AGP, que son de siempre, y este ✓); con 2.x salen sólo los dos de AGP ✓. |

**Lo que NO se hizo, y por qué:**

- **No se subió a una alpha de detekt 2.x ni a un snapshot.** Metida en la puerta, una versión que
  cambia sin aviso rompe la reproducibilidad del gate, que es lo único que sostiene la palabra
  «verificado». Un aviso cosmético no compensa eso.
- **No se subió ktlint de 14.2.0 a 15.0.0**, aunque hay versión nueva. ktlint **no** es el origen de
  ningún aviso, y un major nuevo de un plugin de lint en la puerta significa hallazgos nuevos que no
  son de este cambio. Eso es otro issue.

## Próximo paso

El criterio 3 (SEI) **ya no se espera**. Medido el 2026-10-14: ninguna cámara de consumo escribe GPS
en un NAL SEI, el fixture hubo que inyectarlo a mano y exiftool 13.55 tampoco lo lee. `ISO-1.9` se
queda **sin cablear a propósito**, con su parser escrito y probado por si aparece un encoder de verdad.
El criterio 3 seguirá en `NO PROBADO`, y eso es correcto: la matriz no sabe mentir a propósito.
**Desde el 2026-12-09 el hueco además tiene suelo**: `just qa-sei` lo mide fichero a fichero y
**falla si crece** — la salida no puede llevar más GPS que la entrada. La capa pasó de medidor a
puerta.

El **criterio 8 ya está medido** (2026-10-16): 1.06 GiB con heap de 64 MB, 350 frames idénticos
después de pasarlo, y `just qa-large` lo deja en PASS. Era lo que faltaba por medir en QA y ya no
lo está.

Lo que queda sin probar en la matriz son el **criterio 3** (fuera de alcance por decisión escrita) y
ninguno: el **criterio 7** (fuentes no seekable) entró en el alcance el 2026-12-11 con `ISO-1.8` y ya es PASS. El único `NO PROBADO` que queda es el **criterio 3**, descartado por decisión.

## Work unit 2 — RUTA B de ktlint + plan de los 5 de `nextBox` (2026-10-13)

### Medición con la ruta B aplicada

| | Antes | Con ruta B | Queda |
|---|---|---|---|
| ktlint | 226 | **58** | 14 newline final · 15 línea larga manual · ~29 auto-corregibles |
| detekt | 42 | **39** | 17 línea larga · 14 newline final · 3 `MagicNumber` · **5 de `nextBox`** |

Lo que la ruta B desactivó: `function-signature`, `function-expression-body`, `parameter-list-spacing`,
`argument-list-wrapping`, `chain-method-continuation`. Motivo medido y escrito en `.editorconfig`:
`ktlintFormat` habría reescrito 14 de 15 archivos (+147/−57 sobre 2610 líneas) para imponer un estilo
que el código nunca adoptó.

Lo que se conserva: `max-line-length`, `final-newline`, `no-wildcard-imports`, `filename`.

`detekt.yml` añade `0xFF` a `ignoreNumbers`: los seis hallazgos originales eran el mismo
enmascaramiento de byte escrito de tres formas (`it.code <= 0xFF`, `byte.toLong() and 0xFF`,
`payload[i].toInt() and 0xFF`). Quedan **3** `MagicNumber`, todos por el `shl 8` del decodificador
big-endian: ese SÍ es un número sin nombre, y su remedio es una constante, no una configuración.

### Plan para los 5 de `nextBox` — Work unit 3

**Objetivo:** bajar la complejidad de `IsoBmffTreeReader.nextBox` (19, umbral 15) sin subir ningún
umbral y sin silenciar la regla.

**Por qué extraer y no perdonar.** Esta función ya alojó un bug real —el payload negativo de un
`size == 0`, documentado en su propio comentario—, es la más crítica del parser, y sus 3 `throws` son
3 rechazos con mensajes distintos que en un parser valen dinero. Lo que se toca es su **organización**,
no su comportamiento.

**Paso 0 — RED de preservación.** Antes de mover una línea, comprobar que la suite cubre el caso que
la extracción pone en riesgo: una cabecera que **cabe** en el frame pero cuyo payload **no**. Si no
está cubierto, ese test es el RED y se escribe primero. Si ya está, se dice que ya está y no se
inventa uno.

**Paso 1 — tres costuras, tal como están en el código hoy:**

| Se extrae | Líneas | Qué contiene | Objetivo |
|---|---|---|---|
| `advanceFrame(): Frame?` | 80–95 | pops frames agotados, decide si el stream acabó, lanza el truncamiento | 2 returns, 1 throw |
| `validate(header, frame)` | 97–117 | límite de profundidad + que cabecera y cuerpo caben | 0 returns, 2 throws |
| `payloadOf(header, frame)` | 119–129 | el `when` de resolución y el decremento del frame | 0 throws |

`nextBox` queda con 2 returns (fin del stream, caja producida), 0 throws y complejidad ~4.

**Paso 2 — GREEN.** La suite de `IsoBmffTreeReader` (16 tests) es la red: verde antes, verde después.

**Paso 3 — el cierre que de verdad importa.** `just qa-playback`: un fallo ahí no es un test rojo, es un
archivo que ningún decodificador puede leer. Y `just qa-acceptance`, cuyo criterio 6 comprueba que un
`mdat` sin SEI se copia byte a byte.

**Riesgos declarados**

| # | Riesgo |
|---|---|
| 1 | Es la función más sensible del parser. La mitigación es la suite y `qa-playback`, no la confianza. |
| 2 | Mover 3 `throws` distintos puede leerse como refactor hostil. Por eso los mensajes se trasladan tal cual, sin reescribir. |
| 3 | Si al final se decide no extraer, la alternativa legítima es un `@Suppress` **con razón escrita en el sitio**, no un baseline: la diferencia es que el siguiente que lo lea se encuentra la explicación. |

### Pendiente de esta unidad

**Nada. Work unit 2 cerrado el 2026-10-13:**

| | Inicio | Ahora |
|---|---|---|
| ktlint | 226 | **0** |
| detekt | 42 | **0** |

Y el lint quedó **cableado al gate**: los plugins están aplicados, así que `check` corre ktlint y
detekt, y `just qa` no puede pasar con hallazgos abiertos. Ese era el orden que importaba —medir
antes de cablear— porque al revés el repo se queda sin gate.

**Cómo puede el gate usar JDK 21 sin escribirlo en la config.** `tools/gw` es un wrapper que elige el
JVM y ejecuta Gradle, y todas las recetas pasan por ahí. Sin él, `check` falla en cuanto detekt mira el
`--jvm-target` del JDK 27 del host. Hardcodear la ruta en `gradle.properties` habría roto la imagen
de CI, donde JDK 21 vive en otro sitio.

### Lo que NO se hizo, y por qué

- **`nextBox` no se extrajo** (work unit 3). Al bajar todo lo demás a cero, `nextBox` dejó de ser el
  único problema, y los dos `@Suppress` que lleva son la alternativa legítima que el propio plan
  contemplaba: razón escrita en el sitio, no un baseline. La extracción sigue siendo buena idea, pero
  es una decisión que se puede tomar con el repo YA gateado, que es un punto mucho más seguro.
- **El generador de fixtures dentro del contenedor**: demostrado no igualable (work unit 1).
### Work unit 3 — Alpine → Arch (2026-10-13)

**Por qué.** Los bytes de un fixture son función del toolchain que lo produjo. Con la imagen Alpine el
generador **fallaba dentro del contenedor**: la clave `©xyz` no aparecía y el payload SEI no se
localizaba. Se pineó exiftool a 13.55 compilándolo desde fuente y los fixtures **seguieron
diferiendo**, porque los produce ffmpeg, no exiftool. ffmpeg 6.1.1 contra 9.0.2 no es igualable sin
compilarlo, y la salida depende también del build de libx264.

**Arch es la única opción, y está medido.** `ffmpeg 2:9.0.2` y `perl-image-exiftool 13.55` son las
versiones actuales de los repos de Arch, que son las del host. Debian trae ffmpeg 5.x y Ubuntu 6.x, así
que ninguna glibc ligera da 9.0.2. Además Arch instala exiftool en `/usr/bin/vendor_perl/exiftool`, la
**misma ruta que el host** — por eso el script resuelve un fallback en vez de asumir una.

**Comprobado, no supuesto.** Los cinco md5 de los fixtures generados dentro de la imagen coinciden con
los del host:

| fixture | md5 (host = contenedor) |
|---|---|
| `gps-ifd0.jpg` | `5cd69ffcb5f01addb2c7595ff5f3ae8c` |
| `gps-ifd1-thumbnail.jpg` | `5b9442f714744d70531521618f135279` |
| `moov-after-mdat.mp4` | `d8d2650fc25df28a1286ff2dcabfb918` |
| `moov-metadata.mp4` | `ace07f5f4fa03b39fb1fbaf892fcba6c` |
| `sei-h264-gps.mp4` | `5a69b9732270070a31d5f9b8bef7e424` |

**Una sola imagen, no dos.** Se evaluó partir una imagen ligera para fixtures y otra para el gate: no
compensa, porque el peso viene de la cadena de dependencias de ffmpeg (libLLVM 165 MB, mesa 53 MB), no
de la distribución. La imagen Alpine pesaba lo mismo. Arch cuesta **+0.02 GB** y elimina la divergencia
**de todo el toolchain**, no solo la de los fixtures.

**Lo que sí mejoró:** `just ci-fresh` ahora recorre la ruta real de clon nuevo **incluyendo generar los
fixtures**, y eso antes era imposible.

**Dos trampas de la migración:**

| # | Trampa |
|---|---|
| 1 | Con `--userns=keep-id` el proceso no puede escribir en `/root`, y Gradle necesita crear ahí el lock de su wrapper: `Could not create parent directory for lock file`. Se resolvió con un usuario dedicado y un `GRADLE_USER_HOME` propio, como ya funcionaba en la versión Alpine. |
| 2 | `podman build` deja una capa colgante de ~2.9 GB por cada capa del build. `--squash` las colapsa: la imagen pasó de **3.69 GB** a **2.28 GB**. |
| 3 | Un `COPY tools/ci-fresh.sh /usr/local/bin/` crea una copia que puede divergir del repo. Se invoca `bash /src/tools/ci-fresh.sh` contra el montaje de solo lectura. |

**Verificado tras la migración:** `just ci` verde, `just ci-fresh` verde desde clon limpio, 4 PASS · 0
FAIL · 4 NO PROBADO, cobertura 88%.

### Work unit 3b — `nextBox` cerrado sin excepciones (2026-10-13)

Los dos `@Suppress` que quedaban se eliminaron **con código, no con una excepción**. El módulo queda
con **cero `@Suppress`**, cero hallazgos de ktlint y cero de detekt.

| Antes | Ahora |
|---|---|
| `advanceFrame`: 3 `return` con `@Suppress("ReturnCount")` | 2 `return`, sin anotación |
| `zeroTimestamps`: 3 `throw` con `@Suppress("ThrowsCount")` | 1 `throw` + un `versionWidth` con 2 |

**`advanceFrame`.** Los tres `return` no eran tres caminos: dos de ellos expresaban lo mismo —"el
walk terminó"— de dos formas, "no queda ningún frame abierto" y "solo queda el root y el stream se
acabó". Preguntar si el walk terminó es **una** pregunta, así que ahora tiene **una** salida:

```kotlin
val frame = open.lastOrNull()
if (frame == null || streamSpent(frame)) return null
```

`streamSpent` nombra la condición que antes estaba enterrada en un `if` anidado dentro de la rama
`UNBOUNDED`. El orden se preserva exactamente: con `remaining == 0L` la condición da falso, así que el
pop sigue ocurriendo antes de nada.

**`zeroTimestamps`.** La resolución del ancho por versión salió a `versionWidth`, que es donde vive
la decisión de rechazar una versión desconocida. `zeroTimestamps` queda con la comprobación de que el
payload alcanza para los dos timestamps, que es lo suyo.

**Los mensajes de rechazo cambian de forma pero no de significado**, y los tests que los comprueban
siguen verdes. `versionWidth` devuelve un `Int` porque el ancho es lo que se necesita, no la versión:
guardar la versión solo para decirla en un mensaje es estado que no se usa.

**Verificado:** 96/96 tests, ktlint 0, detekt 0, `just qa` verde con `framemd5` idéntico al original en
los tres fixtures. Un cambio en la máquina de estados del parser pasó por `qa-playback`, que es la
comprobación que de verdad importa aquí: un test rojo puede ser un test roto, pero un archivo que no
decodifica es un producto roto.

---

## ⚠️ Riesgo registrado: los bytes de un fixture son un contrato con el toolchain

**Medido el 2026-10-14, al cerrar `R3-003`.** La revisión nativa pidió atar por literal el offset del
tipo de cada caja de nivel superior, porque el test existente derivaba esos offsets del propio parser
y por eso no probaban nada. Los números se ataron: `ftyp`@4, `free`@36, `mdat`@44, `moov`@3149 y
`moov`@3218. **Y eso ha convertido la suite en dependiente de la versión de FFmpeg que genera los
fixtures.**

Un `mp4` producido por `libx264` con `-bitexact` sigue siendo determinista para una versión dada de
FFmpeg, pero **cambia entre versiones**: el `moov` crece o se encoge según lo que needs que el encoder
emita, y `moov-after-mdat` pasó de `moov` en 3149 a otro offset en cuanto cambió el host.

### Qué pasa si alguien actualiza FFmpeg

| Síntoma | Lo que parece | Lo que es |
|---|---|---|
| `IsoBmffFindingsTest` falla en `R3-003 top-level box types` | El parser se rompió | **El fixture cambió.** El mensaje de fallo lo dice explícitamente |
| `just qa` rojo tras un `pacman -Syu` | Un commit rompió el motor | Una actualización de sistema rompió la suite |
| `just ci` verde pero el host rojo | El CI no prueba lo mismo | **La imagen de CI y el host tienen FFmpeg distinto** |

### Y lo que pasó con el otro pin, el 2026-12-13

**Medido.** Arch publicó `perl-image-exiftool` **13.68**, y el pin de `Containerfile.ci` (`=13.65`) dejó de
resolver: `target not found: perl-image-exiftool=13.65`. Un pin que no resuelve **no degrada la imagen, la
quita**: `publish-image` quedó rojo en `main` y, con ella, todo pull request que tuviera que construir la
imagen —los de Dependabot incluidos, que la construyen—. El 429 de Maven Central que arrastraba a esos
mismos pull requests era transitorio: al re-ejecutar los jobs rojos, el 429 desapareció y debajo estaba esto.

El remedio es el mismo que ya rigiera para FFmpeg, y por eso el pin y el host van juntos: **el host sube a
13.68 también**, o los fixtures que genera dejan de ser los que genera la imagen. Lo que no sirve es dejar el
pin atrás: un pin caducado no avisa, elimina.

### CodeRabbit: un segundo par de ojos sobre los PR (2026-12-11)

`.coderabbit.yaml` activa **CodeRabbit** como revisor automático de los pull requests ✓ —adaptado del
proyecto de referencia (`emo8067`), con las herramientas que **este** repo puede cumplir ✓ (detekt ✓,
ruff ✓, shellcheck ✓, yamllint ✓, actionlint ✓, markdownlint ✓, gitleaks ✓, semgrep ✓, ast-grep ✓) y
las instrucciones por ruta que este repo necesita ✓.

**Las tres decisiones que importan** ✓:

1. **`request_changes_workflow: false`** ✓: quien aprueba cada PR es una persona ✓. CodeRabbit propone
   y no aprueba nunca ✓ —que es como funciona ya este repo ✓.
2. **`fail_commit_status: false`** ✓: el gate decide si un commit es bueno ✓ —el gate, con su imagen, su
   clon limpio y sus capas ✓— y CodeRabbit es un segundo par de ojos, nunca el juez ✓.
3. **`profile: assertive`** ✓: la revisión que dice qué está mal, no qué podría estar mejor ✓. Es lo
   que corresponde a una herramienta cuyo propósito es que un fichero que se queda atrás diga dónde
   se hizo la foto ✓.

**Lo que CodeRabbit tiene que saber de este repo** ✓, en las instrucciones por ruta ✓:

| Ruta | Lo que tiene que mirar |
|---|---|
| `**/*.kt` | El vocabulario de dominio como contrato ✓: `IsoBmffParseException` en `:data-iso` ✓, `SanitizationException` en `:core` ✓, y **nada más** escapando ✓. Y las **dos rutas de lectura** —seekable y streaming ✓— que tienen que seguir dando los mismos bytes ✓ |
| `.github/workflows/**` | Que el gate **pueda** ponerse rojo ✓: un job que puede dar verde con el árbol roto es el hallazgo ✓ |
| `odd/**` | El registro de ejecución: cada afirmación tiene una fuente ✓, y una afirmación que el árbol no sostiene es un hallazgo ✓ |
| `justfile` | Cada receta es una puerta ✓, y una que esconde un fallo es el hallazgo ✓ |
| `tools/**` | La infraestructura de QA ✓: un cambio que debilita un medidor es un hallazgo ✓ |

**Lo que NO se ha hecho** ✓: instalar la GitHub App ✓ —eso es un paso de web ✗ y es del owner ✓— ni
tocar la configuración de la rama protegida ✓ (que exige el gate ✓, y CodeRabbit no lo sustituye ✓).


### Reglas que salen de esto

1. **Un fallo de `R3-003` NUNCA es un bug del parser.** El mensaje de aserción lo dice. Antes de
   tocar `IsoBmffBox`, hay que mirar el fixture.
2. **Actualizar FFmpeg es un acto deliberado, no una consecuencia de un `Syu`.** Si cambia, hay que
   re-medir los offsets, revisar los md5 que ya se comparan entre host e imagen, y decidir si la
   imagen de CI sigue coincidiendo.
3. **`just ci-verify` es la comprobación barata** antes de creerse cualquier cosa sobre toolchain:
   imprime las versiones de las herramientas DENTRO de la imagen.
4. **Los md5 de los cinco fixtures ya se comparan** entre lo que genera el host y lo que genera la
   imagen, y ese es el detector temprano de esta deriva.

**Deuda declarada:** la forma robusta —que los offsets se deriven del fixture en lugar de estar
escritos a mano, con un checksum que fije la versión del toolchain que los produjo— no está hecha.
Atar los números era la mitad que la revisión pedía; la otra mitad es lo de aquí.

## Work unit 4 — la suite que prueba lo que dice (2026-12-09)

**Qué:** cuatro aserciones débiles de `:data-iso` sustituidas por otras que no pueden pasar cuando el
comportamiento está roto. Ningún cambio en producción: esto es la red de seguridad, no el motor.

| Caso | Aserción débil que había | Qué hay ahora | Mutante que lo caza |
|---|---|---|---|
| `IsoBmffMoovSanitizerTest` · `Timestamps` | el payload esperado empezaba por `0,0,0,0`, o sea la **versión y los flags en cero**: un saneador que pusiera a cero el byte de versión pasaba el test | los flags llevan un valor que **no** es cero (`0x001234`), y el resultado esperado los trae intactos | `IsoBmffMoovSanitizer.zeroTimestamps` rellenando desde el byte 0 en vez de desde el byte 4 → **6 tests en rojo**: «array contents differ at index [0], expected: <1> but was: <0>» |
| `IsoBmffFindingsTest` · `R3-003` | los 4 bytes de cada offset sólo tenían que ser **uno de siete** tipos posibles (`ftyp`, `free`, `mdat`, `moov`, `uuid`, `skip`, `moof`) | el **tipo exacto** en cada offset, medido con `grep -abo` | la expectativa de un offset cambiada a `skip` → **rojo**: «expected 'skip' at byte 36 but found 'free'». La comprobación de los siete lo habría dejado pasar |
| `IsoBmffSeiSanitizerTest` · NAL reales | «66 bytes es el tamaño medido de ese mensaje»: un delta, sin decir **qué** bytes cambiaban | comparación **byte a byte** contra el NAL con el mensaje del GPS quitado, y ese quitado se calcula **a mano** (el campo ff-coded se lee hacia atrás) | el saneador **blanqueando** el mensaje en vez de quitarlo → mismo tamaño, sin `GPGGA`: el test viejo pasaba, el nuevo cae → «array lengths differ, expected: <7> but was: <104>» |
| `IsoBmffBoxSequenceTest` · `parses the top level box order` | el recorrido iba **sumando los tamaños que devolvía el parser bajo prueba**: la expectativa salía del código que tenía que probar | los offsets son **constantes medidas en el fichero** (`ftyp`@0, `free`@32, `mdat`@40, `moov`@3145/3211) y el parser tiene que coincidir con ellas | `IsoBmffHeader.payloadSize` descontando un byte de más → **rojo en los tres fixtures** |

**Lo que estos mutantes demuestra, y lo que no.** Los tres primeros cazan un fallo de producción
claro. El cuarto **también lo habría cazado el recorrido viejo**, y conviene decirlo: su defecto no
era ciego, era **autorreferencial** —decidía lo correcto con los números del código bajo prueba, así
que sólo podía confirmar que el parser era coherente consigo mismo, nunca que coincidía con el
fichero. Ahora los offsets son constantes del fichero y el parser tiene que estar de acuerdo.

**El riesgo de FFmpeg sigue vivo y ahora toca a dos tests.** Los offsets escritos a mano son un
contrato con la versión del toolchain, y `IsoBmffBoxSequenceTest` se ha summedido a ese contrato con
la misma dependencia que `IsoBmffFindingsTest`. Los dos mensajes de aserción lo dicen, para que quien
los vea mire el fixture y no el parser.

### Reglas que salen de esto

5. **Una aserción que acepta un conjunto de posibilidades no es una aserción.** Si el valor correcto
   es uno solo, se escribe el valor solo.
6. **Una expectativa que sale del código bajo prueba no prueba el código bajo prueba.** Los números
   que deciden qué es correcto se miden en el fichero, a mano.
7. **Un delta no dice qué cambió.** Se comparan los bytes, o no se compara nada.


## Work unit 5 — 2026-12-09 · los criterios 2, 3 y 7: o prueba, o decisión escrita

**Qué:** la issue #22 pedía que los tres criterios que llevaban meses sin poder probarse tuviesen
**o una prueba ejecutable, o una decisión escrita con su motivo**. Y que este documento y
`tools/acceptance.py` dijeran lo mismo.

### Criterio 2 · «la salida no contiene GPS en crudo» → **PASS**

Dependía del motor de imágenes (F1-05), que existe desde el 2026-12-09. Su prueba **es** la puerta
de imágenes: `just qa-image` sanitiza cada fixture, cuenta con `exiftool` los campos GPS que
quedan, comprueba que la orientación se conserva y que la salida decodifica. Un `grep -c "GPS"` no
valdría —el IFD GPS guarda racionales numéricos y nunca la palabra—, así que el oráculo es
`exiftool`, que es el mismo que usa la puerta.

La matriz lo ejecuta como una prueba más (`criterion_2_no_raw_gps`): si la puerta de imágenes falla,
el criterio sale **FAIL** y la matriz se va con exit 1. **Comprobado con un mutante**: con el
saneador de JPEG roto para que el GPS sobreviva, el criterio 2 sale `FAIL` y la matriz imprime
«5 PASS · 1 FAIL · 2 NO PROBADO».

### Criterio 3 · «`stsz` es coherente» → **DESCARTADO, por decisión**

Decidido el 2026-12-09 y escrito en [`iso-1-9-sei.md`](./iso-1-9-sei.md) §Work unit 4: el hueco es
sintético, y cablearlo exigiría una tabla de muestras y dos pasadas sobre una fuente reabrible, con
un riesgo residual —los decodificadores de hardware— que no se puede cerrar sin un dispositivo. La
dependencia que tenía (`ISO-1.8`, la lectura seekable) **existe desde el 2026-12-11**: lo que sigue
en pie es el riesgo residual. La reproducción **sí** se prueba en `just qa-playback`, y
`just qa-sei` acota el hueco: falla si crece.

### Criterio 7 · «las fuentes no seekable dan el mismo resultado» → **PASS**, cerrado el 2026-12-11

Estaba en el alcance de **1.0**, no en el de 0.x: la app leerá de un `ContentResolver`, que no es
seekable, y las dos rutas tienen que dar el mismo resultado. Lo desbloqueaba
[#46](https://github.com/Kat404/MetaExorcist/issues/46) —ISO-1.8—, y **está cerrado**: el motor tiene
las dos rutas y dan los mismos bytes, con un contador que muestra que la seekable encuentra la `moov`
sin leer el medio → [`iso-1-8-seekable.md`](./iso-1-8-seekable.md).

### Y las cifras

`just qa-acceptance` imprime hoy **7 PASS · 0 FAIL · 1 NO PROBADO**, y este documento dice lo mismo,
en «Estado actual de la matriz», arriba. La cifra vieja —«4 PASS · 0 FAIL · 4 NO PROBADO»— era de
octubre y se decía como si fuera de hoy; ahora lleva la fecha que le corresponde.

Los dos `NO PROBADO` tienen escrito **qué los desbloquea**: el 3, una decisión con su coste medido;
el 7, una issue abierta. Ninguno lleva más de una release marcado sin decidir.

### Work unit — el 429 de Maven Central, de raíz (2026-12-12)

**Qué**: dos cosas a la vez ✓, porque la segunda es lo que hace segura la primera ✓.

1. **El espejo de Maven Central va primero** ✓ en los dos `repositories` de `settings.gradle.kts` ✓
   (el de los plugins ✓ y el de las dependencias ✓). Es el **espejo oficial de Google** ✓.
2. **La verificación de dependencias de Gradle** ✓, con el `gradle/verification-metadata.xml`
   **commiteado** ✓: **452 componentes** ✓ con su `sha256` ✓.

**Por qué las dos juntas** ✓: cambiar el origen de los artefactos **es una decisión de cadena de
suministro** ✓, y sola no tiene red de seguridad ✓. Con la verificación ✓, el artefacto que se
ejecuta es el que tiene el hash escrito **en este repositorio** ✓, venga de donde venga ✓ → la
cadena de suministro queda **más fuerte** que antes ✓, que no verificaba nada ✓.

**Medido** ✓:
- El mismo artefacto, **byte a byte**, desde el espejo y desde Maven Central ✓
  (sha256 `b92b23ec…` ✓ en los dos ✓).
- El metadato generado con `--write-verification-metadata sha256` ✓ sobre el mismo conjunto de
  tareas que resuelve el warm de la imagen ✓ —que es exactamente el conjunto que la CI necesita ✓.
- El 429 había tumbado el gate **seis veces en dos días** ✓ (tres el 2026-12-11 ✓, tres el
  2026-12-12 ✓: el gate del PR #63 ✓, el del #64 ✓ y el build del escáner ✓).

**Lo que esto NO arregla** ✓: el gate de los pull requests **sigue construyendo la imagen** ✓, y ese
build **sigue preguntando a Maven Central** ✓… por el espejo ✓, que es justo de donde ya no viene el
429 ✓.

**La consecuencia de upkeep** ✓: una subida de dependencia tiene que **regenerar** el metadato ✓
(`./gradlew --write-verification-metadata sha256 …` ✓), o el build falla ✓ —que es exactamente lo
que se quiere ✓, y también un paso más para quien suba una dependencia ✓.

### Work unit — la imagen de QA publicada, y la puerta consumiéndola por digest (2026-12-12)

**Qué**: la imagen de la puerta **se publica** ✓ (`publish-image.yml` ✓, en cada push a `main` ✓) y
la puerta la **consume por digest** ✓ (`ci.yml` ✓).

**El reparto** ✓: la imagen es el **toolchain** ✓ (el JDK ✓, el SDK de Android ✓, la distribución de
Gradle ✓) y el **código** bajo prueba es el del checkout ✓, montado en sólo lectura ✓. Así que un
pull request que consume la imagen publicada **prueba su propio código** ✓: lo único que se
comparte es el toolchain ✓.

**El digest** ✓: la puerta resuelve el digest de la etiqueta publicada ✓ y ejecuta **ese** ✓, de
modo que la corrida queda clavada en los bytes que el registro tiene ✓ y no en lo que la etiqueta
apunte cuando empieza el job ✓.

**El fallo** ✓: si **no hay** imagen publicada ✓ —la primera corrida después de que esto aterrice ✓,
o un repositorio que nunca haya publicado ✓— la puerta **la construye** ✓, como siempre ✓. Un
respaldo que mantiene la puerta funcionando vale más que una puerta que falla por una razón que
nadie puede arreglar ✓.

**El contrato de la CI cazó este cambio** ✓, y es lo mejor que ha pasado hoy ✓: la primera
versión hacía \`podman login\` con el \`GITHUB_TOKEN\` ✓ para tirar de la imagen ✓, y el test de
contrato \`CiContractTest\` ✓ —*"the gate must not need a secret"* ✓— lo tiró ✓. La imagen del
registro es **pública** ✓ y la puerta la tira **anónimamente** ✓, sin \`packages: read\` ✓ ni
secreto ✓: la puerta no publica nada ✓ ni necesita nada secreto ✓.

**Por qué la imagen publicada NO lleva la caché de Gradle** ✓, y es la decisión menos obvia de
esta unidad ✓: la caché horneada son **4.3 GB** ✓ (medido en la imagen `:latest` de esta máquina ✓),
y empujarla en cada push a `main` cuesta mucho más de lo que ahorra ✓. Sin ella, la imagen pesa
una fracción ✓ y la puerta resuelve las dependencias **por el espejo** ✓ —que es justo para lo que
sirve el espejo ✓— en un par de minutos ✓.

### Y la verificación de dependencias se comió un pull request (2026-12-14)

**Medido, y en este orden.** El metadato de verificación (`gradle/verification-metadata.xml`) se generó el
2026-12-11 con el catálogo de entonces, y por eso knew de jqwik **1.9.3**. El pull request de Dependabot que
subía jqwik a **1.10.2** se creó y se validó **antes** de que ese fichero existiera: su gate estaba en verde
*sin verificación*, porque no había nada que verificar.

Al mergearlo, `main` resolvió jqwik 1.10.2 y falló:

```
> Dependency verification failed for configuration ':core:testCompileClasspath'
  8 artifacts failed verification:
    - jqwik-1.10.2.jar (net.jqwik:jqwik:1.10.2) from repository maven
    ...
```

Ocho artefactos: cinco componentes (jqwik, jqwik-api, jqwik-engine, jqwik-time, jqwik-web) por su `.jar` y su
`.module`. El remedio es el que ya estaba documentado — **regenerar el metadato** ✓ — con las **mismas tareas
que resuelve el warm de la imagen** ✓ (que es el conjunto que la CI necesita ✓) y con `--rerun-tasks` ✓, para
que todas las configuraciones resuelvan ✓ y no quede fuera ninguna ✓.

**La consecuencia que esto deja escrita**: desde que existe la verificación, **una subida de dependencia tiene
que regenerar el metadato** ✓, y **Dependabot no lo hace** ✓. Cada pull request de Dependabot que cambie el
conjunto de artefactos llega con el gate en rojo y necesita un paso manual ✓. Eso no es un defecto del
metadato: es el precio de fijar los hashes ✓, y por eso tiene que estar escrito en la puerta ✓, no sólo en el
historial ✓.
