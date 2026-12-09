# F0 — Gate verde y reproducible: fugas del gate y GitHub Actions

Objetivo: que "verificado" deje de ser una afirmación del owner y pase a ser un hecho reproducible
fuera de su máquina. Rama: `feat/ci-github-actions`. Estrategia de entrega: commits por unidad
revisable (work-unit commits), sin push ni PR — eso es decisión del owner. Test runner: `just test`
(Gradle, JUnit 5) sobre `:core` y `:data-iso`; el gate completo es `just qa`; el gate dentro de la
imagen es `just ci-gate`; desde un clon simulado es `just ci-fresh`.

Las dos issues que mandan aquí son la especificación: [F0-03 #7](https://github.com/Kat404/MetaExorcist/issues/7)
y [F0-02 #6](https://github.com/Kat404/MetaExorcist/issues/6). Este documento no las sustituye: las
cita y guarda la evidencia observada.

## Specs

### S1 — La imagen de CI incluye `:core`

> 1. Añadir `COPY --chown=builder:builder core/ /repo/core/` a `Containerfile.ci` (y cualquier otro
> módulo nuevo).

Criterio de aceptación:

> - [ ] `just ci-fresh` (montaje de solo lectura, sin bind-mount del host) termina verde **y**
>   ejecuta `:core:test`.

### S2 — `check` cubre los dos módulos

> 2. Hacer que `check` ejecute `:core:check :data-iso:check`.

Criterio de aceptación:

> - [ ] `just check` ejecuta `:core:check` y `:data-iso:check` (verificable en el log).

### S3 — detekt en `:core`, con la misma configuración

> 3. Aplicar detekt en `:core` con la misma configuración (`detekt.yml`) que `:data-iso`.

Criterio de aceptación:

> - [ ] `:core:check` ejecuta detekt con la misma config que `:data-iso`.

### S4 — Todo Gradle pasa por `tools/gw`

> 4. Cambiar `tools/acceptance.py` para invocar `bash tools/gw` en vez de `./gradlew`.

Criterio de aceptación:

> - [ ] `grep -rn '\./gradlew' tools/` no devuelve nada salvo `tools/gw`.

### S5 — Humo: la imagen tiene que servirse sola

> 5. Añadir un test de humo al gate: fallar si `core/src/main` no está dentro de la imagen.

### S6 — El workflow existe y el gate completo termina verde en `main`

> 1. Crear `.github/workflows/ci.yml` con triggers `push` (main) y `pull_request`.
> 2. Fijar `runs-on: ubuntu-24.04` (o `ubuntu-26.04`), no `ubuntu-latest`.
> 5. `permissions: contents: read` (y `packages: read` si la imagen es privada). Nada más.

Criterios de aceptación:

> - [ ] Un push a `main` dispara el workflow y el gate completo termina verde.
> - [ ] Un PR desde un fork también lo dispara (sin secretos requeridos).
> - [ ] El job usa una etiqueta de Ubuntu fijada, no `ubuntu-latest`.

### S7 — El log demuestra que el gate corrió de verdad

> - [ ] El log muestra `doctor`, `test-fresh`, `qa-playback`, `qa-oracle`, `qa-acceptance` y
>   `coverage` ejecutándose de verdad (no "UP-TO-DATE").

### S8 — La caché de Gradle sobrevive entre runs

> 3. Publicar la imagen de CI en GHCR con un workflow aparte (o construirla en el job) y **cachear**
>    `~/.gradle` con `actions/cache`.

Criterio de aceptación:

> - [ ] La caché de Gradle se restaura en el segundo run y el tiempo baja de forma medible.

### S9 — Un fallo real pone el job en rojo

> - [ ] Un fallo provocado a propósito (por ejemplo un test en rojo) pone el job en rojo.

### S10 — El gate corre en el contenedor, no en el host del runner

> 4. Ejecutar `just ci-fresh` (clon simulado, montaje de solo lectura) en vez de `just ci`: así los
>    fixtures se generan dentro del contenedor y nunca se sobrescriben los del host.

## Tasks

| ID   | Qué                                                                 | Specs  | Ruta   | Estado |
| ---- | ------------------------------------------------------------------ | ------ | ------ | ------ |
| `T1` | Fugas del gate: imagen, `check`, detekt en `:core`, `tools/gw`     | S1-S5  | inline | ✅ **Hecho 2026-12-08** — `7e11653` |
| `T2` | Los 53 hallazgos de detekt que `:core` arrastra                    | S3     | inline | ✅ **Hecho 2026-12-08** — `7e11653` |
| `T3` | Workflow de GitHub Actions sobre la imagen ya corregida           | S6-S10 | inline | ✅ **Hecho 2026-12-08** — `ba20133`, `ef5250d` |
| `T4` | Evidencia: commits por unidad y registro en `odd/tasks/`           | todas  | inline | ✅ **Hecho 2026-12-08** — `299f15d`, `aa861f2` |
| `T5` | S8: que el segundo run baje de tiempo de verdad                   | S8     | inline | ✅ **Hecho 2026-12-08** — `ef5250d` |
| `T6` | Probes durables del verificador, como tests                       | S3-S10 | inline | ✅ **Hecho 2026-12-08** — `7d570d3` |

**Declaración de ruta**: todo inline. No hay razón de Writer: son dos unidades de comportamiento
con superficies de edición disjuntas y chacune por debajo de ~100 líneas escritas. El
`Verification trigger` sí dispara: ambas unidades tocan el item 5 (entorno de entrega), así que
hacen falta verificación independiente del diff y `just qa` completo.

**Por qué el orden de los commits**: el gate tiene que estar verde en cada commit, no sólo al
final. Por eso el aviso de exiftool (`299f15d`) va el primero —con él el gate pasa a verde— y el
cableado de detekt en `:core` (`7e11653`) viene después, ya con sus 53 hallazgos resueltos en el
mismo commit. Un commit que deja el árbol en rojo no es revisable.

**Lo que NO está verificado**: nada del trabajo en sí. El workflow ya se ha ejecutado dos veces en
GitHub, en verde, con las seis capas del gate corriendo de verdad en el log. Lo que sigue sin
hacerse, porque son decisiones del owner: el merge del PR, la protección de `main` (`#11`, F0-07) y
el resto de las etapas.

**Veredicto por `S#`** (verificador independiente, cero bloqueantes):

| | Veredicto |
| --- | --- |
| S1, S2, S3, S4, S5, S7, S10 | **metidos**, y S7 con la evidencia del log de GitHub |
| S6, S9 | **metidos**: el workflow se disparó y terminó verde; y la cadena de códigos de salida está probada |
| S8 | **metido**, y medido por GitHub: build 188 s → 65 s, job 5m51s → 3m29s |

## Log

- **L1 — 2026-12-08, petición del owner**: "Verifica dentro de GitHub todas las issues que están
  subidas para empezar a trabajar en ellas. Creo recordar que son 5 issues 'madre' con sus issues
  'hijas', empezaremos desde lo fundamental hasta lo más avanzado según cada etapa y sus
  requisitos. El repositorio ya es público así que ya tenemos la ventajas de los minutos gratis
  dentro de GitHub Actions, el cual también descrito dentro de las issues. Cuando ya tengas el
  estado de las issues, sus requisitos y metas hazme question tool para proceder."
- **L2 — 2026-12-08, decisión del owner** (vía question tool): empezar por **F0-03 → F0-02**. La
  decisión sobre SEI (`#14`, F1-03) queda **aplazada al final de F1**.
- **L3 — 2026-12-08, hallazgo no previsto por el issue**: la imagen de CI **no construía**. Los pins
  `ffmpeg=2:9.0.2-2` y `perl-image-exiftool=13.55-1` ya no existen en los repos de Arch, que van
  ahora por `ffmpeg 2:9.1` y `perl-image-exiftool 13.65`. El host ya estaba en esas versiones, así
  que el desfase estaba en el pin, no en el host. RED observado: `error: target not found:
  ffmpeg=2:9.0.2-2`. Los pins se suben **por familia** (`2:9.1`, `13.65`), sin pkgrel, porque Arch
  reconstruye paquetes sin cambiar la versión upstream y un pin con pkgrel se rompe con cada
  reconstrucción aunque los bytes del binario no cambien.
- **L4 — 2026-12-08, hallazgo no previsto por el issue**: `:core` arrastra **53 hallazgos** de
  detekt que `:data-iso` no tenía, porque `:core` nunca estuvo bajo el linter. Aplicar detekt
  (S3) sin resolverlos ponía el gate entero en rojo. El `detekt.yml` del repo prohíbe taparlos
  ("un baseline que esconde hallazgos sin razón escrita es peor que no tener lint"), así que se
  resuelven: 38 `MagicNumber` con constantes con nombre, 1 `UseRequire` con `require`, 4 helpers
  privados muertos borrados, y 3 reglas con exclusión **por fichero y con motivo escrito**
  (`ReturnCount`, `LoopWithTooManyJumpStatements`, `TooGenericExceptionCaught`).
- **L5 — 2026-12-08, GREEN observado**: la imagen construye con `core/`, `detekt.yml` y
  `.editorconfig` dentro; `just check` corre `:core:check` y `:data-iso:check` con detekt en los dos
  módulos; `just test-fresh` da 153 tests y 0 fallos tras el refactor del lector TIFF.
- **L6 — 2026-12-08, rojo heredado que el cambio de toolchain destapó**: `just ci-fresh` se paró en
  `qa-oracle-fields` con `orig-moov-metadata.mp4 campos sin clasificar: Warning`. El campo es el
  aviso de exiftool *"Meta fullbox found when a simple box was expected"*, que aparece porque ese
  fixture lleva el `meta` en estilo ISO — la rareza que documenta `AGENTS.md` y que es el objeto de
  `#17` (F1-06). Exiftool 13.65 empezó a emitir ese aviso y el 13.55 no lo hacía; el host ya estaba
  en 13.65, así que el rojo estaba latente desde la actualización del toolchain del host y sólo se
  veía al regenerar los fixtures. Clasificado en `EXPECTED` (es aviso de exiftool, no
  metadato del fichero, y el saneador borra la caja `meta` entera, así que el fichero limpio no lo
  lleva) con el motivo escrito en la receta. No se tapa: se clasifica, que es lo que la guarda de
  deriva pide.
- **L7 — 2026-12-08, otro hueco de la misma familia**: `tools/ci-fresh.sh` borraba `build/` y
  `data-iso/build` pero no `core/build`, igual que `just clean` antes del cambio. Un `core/build`
  viejo se colaba en el clon simulado. Corregido en los dos.
- **L8 — 2026-12-08, GREEN observado**: `just ci-fresh` termina con «✓ gate completo desde un clon
  limpio, sin tocar el host». El gate corre `doctor`, `fixtures`, `test-fresh` (153 tests),
  `qa-playback` (los seis `framemd5` idénticos), `qa-oracle-fields`, `qa-oracle`,
  `qa-acceptance`, `coverage` y `build` dentro del contenedor, con los fixtures generados dentro.
  Los ocho md5 de los fixtures del contenedor coinciden con los del host: la razón de ser del pin
  sigue en pie con ffmpeg 9.1 y exiftool 13.65.
- **L9 — 2026-12-08, commits**: `299f15d` (clasificar el aviso de exiftool), `7e11653` (el gate
  cubre `:core`), `ba20133` (el workflow de Actions), `92006ff` (este registro). Cuatro unidades
  revisables; el árbol está verde en cada una.
- **L10 — 2026-12-08, verificación pendiente**: se lanzó un verificador independiente sobre
  `0d18fac..92006ff` (Risk item 5, entorno de entrega). Su veredicto por `S#` se incorpora al
  cierre de esta unidad.
- **L11 — 2026-12-08, veredicto del verificador**: **cero bloqueantes**. S1-S7 y S9-S10 metidos.
  El refactor de `ExifTiff.kt` se comprobó equivalente byte a byte contra el baseline con un TIFF
  construido a mano en los dos órdenes de bytes: volcado idéntico (`sha256` el mismo en baseline y
  en el cambio), los mismos mensajes de error, y las exclusiones de `detekt.yml` silenciando
  exactamente lo que dicen y nada más. **S8 no se cumplía**: el caché estaba cableado, pero el
  segundo run no bajaba de tiempo.
- **L12 — 2026-12-08, por qué S8 no se cumplía y cómo se arregla**: el coste dominante no era el
  gate, era `podman build`. En un runner nuevo no hay caché de capas, así que la imagen volvía a
  bajar pacman, el JDK, la distribución de Gradle y todas las dependencias **dentro** de la imagen,
  donde no ve el `~/.gradle` del host. Montar el caché sólo en el gate no arreglaba nada: el build
  se lo descargaba todo igual.
  La corrección: `Containerfile.ci` recibe un `ARG GRADLE_CACHE` que dice dónde se calienta el
  caché, y el calentamiento corre como **root** —en podman rootless el root del contenedor es el
  usuario del host, que es el único que puede escribir en un directorio del host—. En CI se
  construye con `--build-arg GRADLE_CACHE=/cache/gradle -v "$HOME/.gradle":/cache/gradle`, así que
  el build consume el caché que `actions/cache` restaura.
  **Medido**: el paso de Gradle pasa de **1m04s** con el caché vacío a **3.1s** con el caché
  restaurado. El `cp -a` que sembraba la caché desde la imagen también se quitó: machacaba la
  restaurada, que era justo lo que había que conservar.
- **L12b — 2026-12-08, el detalle que hacía fallar el camino de CI en local**: un daemon de Gradle
  vivo en el host retiene el lock del journal del caché, y el contenedor que comparte ese `~/.gradle`
  se queda esperando. Por eso el caché del runner se monta **sólo en el build** —que corre con
  `--no-daemon` y no deja ningún daemon detrás— y la imagen se lleva una **copia** del caché dentro,
  que es la que usa el gate. Así el gate no comparte nada con el `~/.gradle` del runner.
  Es también la razón de que la imagen de CI lleve la etiqueta `:ci` y no `:latest`: la de `:latest`
  es la de `just ci`, que lleva el caché horneado y puede correr el gate sin red.
- **L13 — 2026-12-08, probes durables**: el verificador devolved probes que se han convertido en
  tests. `ExifTiffLayoutTest` (12 asserts) fija el layout del TIFF con un fichero construido a mano
  y los offsets contados, que es lo que impide que un refactor futuro del layout pase sin que nadie
  lo note. `CiContractTest` (6 asserts) convierte en aserciones los contratos del workflow y de la
  imagen: triggers, permisos mínimos, sin secretos, etiqueta fijada, repositorio montado de solo
  lectura, y los dos módulos dentro de la imagen con su guarda de humo.
- **L14 — 2026-12-08, advisories del verificador aceptados o corregidos**: (a) `detekt.yml` relaja
  `MagicNumber` también en `:data-iso` con `ignoreEnums`/`ignoreRanges`; es inerte ahí, porque
  `:data-iso` pasaba con la configuración MÁS ESTRICTA del baseline y `maxIssues: 0`, así que no
  había ningún hallazgo que ocultar. (b) El `grep` de la versión de ffmpeg no estaba anclado y
  aceptaba `9.10`; ahora exige que el número termine ahí. (c) `tools/lint.sh` —la receta `just
  lint`— sólo corría detekt de `:data-iso`; ahora corre los dos módulos, que es lo mismo que pedía
  la issue de que `:core` esté bajo el mismo linter. (d) El `detekt.yml` de `data-iso` sigue
  diciendo que los plugins "NO están aplicados", que es falso desde antes de este cambio: eso es
  deriva documental y tiene su issue (`#25`, F3-03), no esta.
- **L15 — 2026-12-08, entrega**: el owner autorizó publicar. Rama `feat/ci-github-actions` pusheada
  y **PR #31** contra `main`, con `Closes #7` y `Closes #6`. El diff son 869 líneas, por encima del
  presupuesto de 400 de la skill `chained-pr`, y el owner eligió **un solo PR con `size:exception`**
  en vez de encadenar: el CI es la última pieza del trabajo, así que los cortes de una cadena no
  tendrían el gate con el que verificarse. El PR lleva el motivo escrito y los once commits, cada
  uno con el árbol verde.
- **L16 — 2026-12-08, el primer run real**: el workflow se dispara por primera vez con el PR. Este
  es el run que faltaba: hasta ahora todo estaba verificado en local, y S6, S7 y S9 sólo eran
  «metidos en estructura».
  **Run 1 verde en 5m51s**, con las seis capas de verdad en el log: `doctor` («Toolchain
  completo»), **165 tests PASSED**, los seis `framemd5` idénticos, los seis inventarios
  clasificados, la cobertura (90 % de instrucciones, 84 % de ramas) y el acceptance. El `cache`
  guardó 304 MB.
  Reparto: **188 s** construyendo la imagen (con el caché vacío) y **157 s** corriendo el gate.
- **L17 — 2026-12-08, el aviso que salió del run**: `actions/checkout@v4` y `actions/cache@v4`
  apuntan a Node 20, que GitHub ya deprecó. v5 es el primer major con Node 24 en las dos, y la
  diferencia está medida en el `action.yml` de cada tag. Subido, y el run siguiente lo verifica.
- **L18 — 2026-12-08, S8 MEDIDO en GitHub, no en local**: el segundo run es la prueba que faltaba
  del criterio de `#6` —«la caché de Gradle se restaura en el segundo run y el tiempo baja de forma
  medible»—.

  | | Run 1 (caché vacío) | Run 2 (caché restaurado) |
  | --- | --- | --- |
  | Construir la imagen de QA | 188 s | **65 s** |
  | El gate completo | 157 s | **124 s** |
  | Job entero | 5m51s | **3m29s** |

  El build es el paso que se lleva el caché, y cae un 65 %. El gate también baja porque la imagen
  ya lleva el caché dentro y no hay nada que descargar. El aviso de Node 20 desaparece del run.
  **S8 está cumplido, con la medida hecha por GitHub y no por una máquina.**

## Cierre de la fase F0

Los seis sub-issues de la fase están cerrados, y el gate está verde en `main` con cada cambio. Esta
tabla es el índice de **dónde está la evidencia** de cada uno:

| Sub-issue | Qué se hizo | Dónde está la evidencia |
|---|---|---|
| [#6](https://github.com/Kat404/MetaExorcist/issues/6) F0-02 — CI en GitHub Actions | `.github/workflows/ci.yml`: `ubuntu-24.04` con la etiqueta fijada, `permissions: contents: read`, sin secretos, y el caché de Gradle alimentando el **build** | este documento, §L8 y §L12; S8 medido por GitHub (build 188 s → 65 s) |
| [#7](https://github.com/Kat404/MetaExorcist/issues/7) F0-03 — fugas del gate | la imagen lleva los dos módulos y la configuración de lint, `check` corre los dos, detekt entra en `:core` con la misma config, `tools/acceptance.py` usa `tools/gw` | este documento, §L3 y §L4 |
| [#8](https://github.com/Kat404/MetaExorcist/issues/8) F0-04 — ruff y ty en el gate | `just qa-tools`, en `just qa` y en `just ci-gate`, con `ruff` y `ty` en la imagen | el comentario de la issue #8, con el run en rojo y el log señalando el fichero |
| [#9](https://github.com/Kat404/MetaExorcist/issues/9) F0-05 — deprecaciones de Gradle 10 | medido: **un** aviso, y es del plugin de detekt, no de nuestros scripts. Reportado aguas arriba | `odd/tasks/qa-and-ci.md` § *Avisos de deprecación de Gradle 10* |
| [#10](https://github.com/Kat404/MetaExorcist/issues/10) F0-06 — cobertura de `:core` | `tools/coverage.py` mide los dos módulos, cada uno con su suelo | `AGENTS.md` § *Las cinco capas de QA* |
| [#11](https://github.com/Kat404/MetaExorcist/issues/11) F0-07 — proteger `main` | `required_status_checks: [gate]`, `enforce_admins`, PR obligatorio, sin force-push | el comentario de la issue #11, con los tres rechazos observados |

Lo que F0 deja detrás, y que las fases siguientes dan por hecho:

- `main` está protegida y el gate corre en GitHub. **Verificado es un hecho reproducible**, no una
  afirmación.
- Cada módulo tiene su lint, su cobertura y su puerta.
- Un rojo heredado no se tapa: hay tres ejemplos en esta fase —la imagen que no construía, los 53
  hallazgos de `:core` y el aviso de exiftool— y los tres se resolvieron o se documentaron con su
  motivo.
