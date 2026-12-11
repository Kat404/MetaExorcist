# AGENTS.md — Bitácora de Ejecución

## Contexto

Repositorio todo-en-uno **MetaExorcist**: herramienta FOSS de anonimización de metadatos para Android,
cero permisos en runtime. Un solo mantenedor; los agentes no deben adivinar el tooling ni el alcance.

**Stack:** Kotlin 2.4.21 · Gradle 9.5.1 · okio · JUnit 5 · **módulos `:data-iso` y `:core` en
Kotlin/JVM puro** (`minSdk 29`, JDK 21 con `jvmTarget` 17) · fixtures sintéticos generados por script ·
Codegraph · revisión nativa gentle-ai (RDD) · registro ODD en `odd/tasks/`.

**El motor tiene dos rutas de lectura, y dan lo mismo.** Un fichero se puede leer por offset —la
**ruta seekable**— y un `ContentResolver` no, que es la **ruta de streaming**. Las dos dan **los
mismos bytes**, y eso lo mide `IsoBmffSeekableRouteTest`, no la prosa: un criterio que nadie ejecuta
es una lista de deseos. La diferencia real es que la ruta seekable **encuentra la `moov` sin leer el
medio** —96 bytes, tres cabeceras—, y por eso `Sanitizer.sanitizeFile` la usa y **el gate entero** la
ejercita en cada corrida. Si tocas una de las dos rutas, la otra tiene que seguir dando lo mismo.

**El hecho arquitectónico que decide todo lo demás:** `:data-iso` es un módulo JVM **separado**, no un
paquete dentro de `:app` (decisión D3b). Por eso la suite corre sin Android SDK. Cuando la suite se
pone roja, el parser está mal — no le falta algo a la máquina. `:app` **existe desde el 2026-12-10**
(`odd/tasks/app-module.md`): es un módulo Android de verdad, y `just build` lo compila — lo que
significa que **`just build` y `just qa` necesitan el SDK de Android**, aunque `just test` y
`just qa-fast` sigan sin él. La app aún **no tiene pantalla**: SAF, modal y los dos modos de guardado
son las unidades `A2`–`A6`, y ninguna receta puede asumir que existen.

## Búsqueda e indexado de código

- **Codegraph es el método principal.** Una llamada devuelve el código fuente con el camino de llamada
  y el radio de impacto entre los símbolos, algo que un `grep` + `Read` no da. Úsalo antes de leer.
- **Al empezar, `just codegraph`.** Si el aviso dice que el índice lo construyó una versión anterior
  del motor, pide autorización al owner para reindexar (`codegraph index`, o `codegraph sync` si el
  propio aviso lo sugiere) y **espera su respuesta**. La indexación es suya.
- **Un resultado vacío no significa que el código no exista.** El índice de este repo estuvo vacío
  hasta el 2026-10-12, con `.codegraph/` presente y cero símbolos. Si una consulta no devuelve nada,
  comprueba `just codegraph` antes de concluir nada sobre el código.
- Para búsquedas estrechas y de alcance acotado, `rg`. Como último recurso, `grep`.
- **Un símbolo del que no estés seguro no se sustituye con otro parecido.** Si una búsqueda falla con
  una sugerencia de "did you mean", usa el nombre que sugiera.

### Puntos donde este repo miente si lees mal

- `IsoBmffTreeReader.CONTAINER_TYPES` es la **única** fuente de verdad sobre qué cajas contienen
  subcajas, y **incluye `meta` y `udta`**. Añadir un tipo ahí es un acto deliberado, no un descuido:
  meterse en algo que no lo es significa parsear bytes opacos como cabeceras.
- `meta` tiene una rareza conocida del formato: QuickTime escribe sus hijos directamente y
  ISO/IEC 14496-12 escribe antes 4 bytes de versión/flags. **El lector de árbol los distingue y salta
  los 4 bytes** (`IsoBmffTreeReader.startsWithVersionFlags`): la cabecera de un FullBox de versión 0
  son cuatro ceros, y el `size` de una caja hija nunca es cero, así que los dos estilos no se confunden.
  El sanitizador es seguro **solo** porque comprueba `REMOVED_TYPES` antes que `CONTAINER_TYPES` y
  nunca recursa en un `meta`. Reordenar esas dos ramas rompe la garantía en silencio.
- `IsoBmffHeader` es `internal`: visible desde `main` y desde los tests (módulo asociado), no desde
  fuera. `IsoBmffBox.HEADER_SIZE` sí es público; para el marcador `largesize` hace falta una constante
  local con su comentario, no alcanzar lo interno.

## Cómo se trabaja un issue

El orden de lectura es: **este fichero → `odd/tasks/<feature>.md` → la issue**. Este dice cómo se
trabaja; el documento de feature dice qué se está construyendo y con qué criterios; la issue dice
qué tiene que estar cumplido. Si algo de los tres se contradice, gana el más cercano al código, y
eso se arregla en el issue, no de memoria.

### El bucle

1. **Lee la issue entera.** Sus criterios de aceptación y su línea de `Riesgo` son la
   especificación, y son ejecutables: casi todos son un comando o un grep. Cuando la issue se cierre,
   la palabra clave va **en inglés**: `Closes #12`. En español GitHub no la reconoce y la issue se
   queda abierta aunque el trabajo esté hecho.
2. **Si el trabajo es grande, el documento de feature va antes del primer write.** Vive en
   `odd/tasks/<feature>.md`, con la especificación, las tareas y un log. Nada escrito ahí que no lo
   haya visto una corrida.
3. **Rama propia, nunca `main`.** El nombre describe la unidad: `feat/<qué>`, `fix/<qué>`.
4. **RED antes de GREEN.** Cuando hay una prueba ejecutable y el resultado esperado es claro, se ve
   el rojo **antes** de tocar producción. Un test que ya pasa no prueba el cambio: un test que
   empieza en rojo sí.
5. **Un commit por unidad revisable.** Un commit es una unidad de comportamiento con su código, sus
   tests y sus docs. El mensaje dice **qué** cambió y **por qué**, no qué ficheros se tocaron.
6. **El gate.** `just qa-fast` es el mínimo de cada commit; `just qa` antes de dar algo por
   terminado. Añade la capa que toque lo que cambiaste: si tocaste qué sale del archivo,
   `qa-playback`; si tocaste qué metadato se quita, `qa-oracle`.
7. **La evidencia, en `odd/tasks/`.** El resultado observado, con el comando que lo produjo.

### La regla de oro

**Un rojo heredado no se tapa.** Se documenta o se arregla en su issue. Un gate que se pone verde
porque alguien silenció el hallazgo no es un gate: es una mentira que el siguiente agente va a
creer. Si un rojo viene de antes de tu cambio, dilo en el reporte, con el comando que lo reproduce en
el base, y déjalo escrito donde se vea.

### Qué agentes existen

- `gentle-ai-explore` — mapeo de sólo lectura, para entender una zona antes de tocarla.
- `gentle-ai-verify` — verificación técnica de sólo lectura, para revisar un diff de forma
  independiente.

Se lanzan por el mecanismo de delegación del runtime, como subagente con instrucción explícita de
que **no escribe**: el resultado es un informe con archivo y línea, y el diff lo sigue tocando quien
lo lanzó.

Los launches de revisión nativa (`review-risk`, `review-resilience`, `review-readability`,
`review-reliability`) **no los lances tú**: los emite y decide la revisión nativa según el estado de
RDD. Y el umbral para lanzar el subagente de auditoría está más abajo, en
[§ Umbral del subagente de auditoría](#umbral-del-subagente-de-auditoría).

## Comandos: usa los que existen

Todo se ejecuta por `just`; `just --list` es la lista real. Una receta que no aparece ahí no existe y
no la debes inventar en un reporte. `just --show <receta>` muestra el cuerpo y el `[doc]` completo.

| Receta | Qué hace |
| --- | --- |
| `just doctor` | Verifica toolchain y oráculos. Falla fuerte si falta algo duro; el SDK de Android ya es duro, porque `:app` lo necesita. |
| `just fixtures` | Genera los fixtures sintéticos. Determinista y autoverificado. Cuesta tiempo real. |
| `just fixtures-check` | Second tall: falla ruidosamente si no hay fixtures. Dependencia de `test`. |
| `just test` | La suite JVM de `:core` y `:data-iso`. Sin SDK Android. |
| `just test-fresh` | La misma con `--rerun-tasks`, sin caché. |
| `just test-one <Clase>` | Una sola clase de test, re-ejecutada. |
| `just qa-files` | Escribe `orig-*` y `clean-*` en `build/qa` para las capas externas. |
| `just qa-playback` | **Compara `framemd5` de orig vs clean.** El medio debe salir bit a bit idéntico. |
| `just qa-metadata` | Vista de `exiftool` sobre la salida: qué campos de identidad desaparecieron. |
| `just qa-oracle` | **Oráculo diferencial `mat2 -s`** campo a campo. La puerta que encuentra huecos. |
| `just qa-sei` | Medidor de hueco: ¿sobrevive el GPS dentro de un SEI de `mdat`? Reporta, no falla. |
| `just qa-image` | Medidor de hueco de la mitad JPEG: ¿los fixtures de V1 siguen trayendo su GPS? |
| `just qa-acceptance` | Matriz de los 8 criterios: `PASS`, `FAIL` o `NO PROBADO` con su motivo. |
| `just qa-oracle-fields` | Falla si mat2 expone un campo que la allowlist no clasifica. |
| `just qa-manifest` | **Falla si el manifest de la app declara un permiso.** Cero permisos en runtime, comprobado. |
| `just coverage` | Cobertura de `:data-iso` por clase y total. |
| `just lint` | detekt + ktlint. **Ya van también dentro de `check`**, así que `just qa` los corre. |
| `just qa-fast` | `test` + `qa-playback`. El gate de pre-commit. |
| `just qa` | Lo anterior + `qa-oracle` + `build`. El gate de pre-push. |
| `just qa-all` | `qa` + los dos medidores de hueco. |
| `just qa-large` | Criterio 8: un GiB con heap de 64 MB, y los frames comparados. |
| `just odd` | Checklist y próximo paso del registro ODD. |
| `just codegraph` | Estado del índice. |
| `just build` | Compila `:core`, `:data-iso` y `:app`. El SDK de Android es necesario para el último. |
| `just check` | detekt + ktlint de los dos módulos JVM. `:app` todavía no entra: el lint sobre fuentes Android es otra unidad. |
| `just clean` | Artefactos de build. **No toca los fixtures.** |
| `just clean-fixtures` | Borra los fixtures; `test` se pone rojo hasta `just fixtures`. |
| `just ci` | Construye la imagen y corre **el gate entero dentro**. |
| `just ci-build` | Construye la imagen y nada más. |
| `just ci-gate` | El gate que corre la imagen, sin red. |
| `just ci-fresh` | El gate entero **desde un clon simulado**: los fixtures se generan dentro y el host no se toca. |
| `just ci-fresh-shell` | Shell en el mismo escenario de clon limpio, para depurar. |
| `just ci-verify` | Versiones de las herramientas dentro de la imagen. |
| `just ci-shell` | Shell dentro de la imagen, para depurar. |
| `just ci-clean` | Borra la imagen de QA. |
| `just push` | Solo informa del remoto e imprime el comando. **Nunca publica por su cuenta.** |

> ⚠ **Nunca pongas backticks dentro de un `echo` de una receta.** En `just`, un backtick dentro del
> cuerpo **interpola, es decir ejecuta la receta**. Un mensaje de documentación que decía
> `just clean` ejecutaba `clean` de verdad y borraba `build/qa` mientras anunciaba lo contrario.
> Usa comillas.

## Las seis capas de QA no se sustituyen entre sí

Cada capa responde una pregunta distinta. Una verde no dice nada sobre las otras:

1. **`test`** — ¿el código concuerda consigo mismo? Un round-trip pasa igual de contento sobre un
   archivo que ningún decodificador puede leer.
2. **`qa-playback`** — ¿el medio quedó intacto? `framemd5` es una implementación independiente: si
   nuestra salida hashea a los mismos digests por frame, el vídeo no cambió ni un bit.
3. **`qa-oracle`** — ¿qué nos dejamos? Solo el diff campo a campo contra `mat2` lo responde. Encontró
   el defecto de `CompressorName`, y ningún test propio lo había visto.
4. **`qa-acceptance`** — ¿qué criterios están **realmente** probados? Los que no, se imprimen
   `NO PROBADO` con su motivo. Una lista de aceptación que no puede decir "no probado" es una lista
   de deseos. Su código de salida solo es distinto de cero ante un `FAIL` real.
5. **`coverage`** — ¿cuánto ejercitan los tests cada módulo? `just coverage` mide **los dos** y
   nombra cada uno, con su suelo del 70 % de instrucciones aplicado por módulo:

   | Módulo | Instrucciones | Ramas |
   |---|---|---|
   | `:core` | 89 % | 78 % |
   | `:data-iso` | 95 % | 84 % |

   Antes esto sólo abría el informe de `:data-iso`, así que la cifra que se citaba era **la del
   motor, no la del proyecto**. Si lees un porcentaje de cobertura en cualquier sitio, mira de qué
   módulo es: son dos números y no uno.

   **El suelo lo impone el build, no un script.** Kover verifica el 70 % en `koverVerify`, dentro de
   `check`; `tools/coverage.py` sólo **informa** y lee el XML de Kover. Antes se raspaba el `<tfoot>`
   del HTML de JaCoCo con una regex, y eso ataba la medición al formato de una página HTML que nadie
   controla: si JaCoCo lo cambiaba, la medición se volvía un error de parseo en vez de un número.

   **Las cifras se movieron al cambiar de motor** (JaCoCo decía 88 % y 92 % de instrucciones). No es
   que el código esté mejor cubierto: es que Kover cuenta unidades distintas. Por eso el suelo se
   escribe como un **número fijo** —70 %— y no como «lo que haya medido hoy»: el suelo es un
   contrato, y la medición es una medida.
6. **`qa-manifest`** — ¿la app pide algo al sistema? La app se declara **cero permisos en runtime**, y
   esa promesa se **ejecuta**: la capa lee `app/src/main/AndroidManifest.xml` y falla al primer
   permiso que encuentra. Una promesa que nadie ejecuta es un comentario, y un permiso pedido por
   descuido es el mismo tipo de fallo que un metadato que sobrevive.

`qa-sei` y `qa-image` no son capas: son **medidores de hueco conocido**, y por eso reportan en vez de
fallar. Los gates son `qa-oracle` y `qa-acceptance`.

**RDD está desactivado** (global). Ninguna receta lo invoca como gate. Reactivarlo es una decisión
del owner, no una reparación que haga un agente.

## Todo Python pasa por `ruff` y `ty`

`ruff` y `ty` **ya están en el PATH**: no los instales y no asumas que faltan. Úsalos tal cual.

| Herramienta | Qué responde |
| --- | --- |
| `ruff check tools/` | estilo e imports muertos |
| `ruff format --check tools/` | que el archivo esté formateado |
| `ty check tools/` | errores de tipos |

Córrelos **siempre que vayas a tocar un `.py` de `tools/`** — al empezar, no solo al cerrar. Los tres
tienen que responder limpios antes de dar el cambio por terminado, y volver a pasarlos **después** de
la edición que verifique que el script sigue haciendo su trabajo.

Ojo con dos cosas que se aprenden usando:

- `ruff` marca como *unsafe* los arreglos que pueden alterar comportamiento. No apliques
  `--unsafe-fixes` a ciegas: revisa ese diff a mano.
- Cuando una corrección toque un `.py` que participa en el pipeline de QA, hay que **reejecutar la
  QA real**, no solo el linter. El lint dice que el código es válido; la QA dice que el fixture sigue
  generándose y decodificando.

**Esto ya está en el gate**: `just qa-tools` corre los tres y falla ante un hallazgo, y `just qa` y
`just ci-gate` la incluyen. La imagen de CI los trae también (`ruff` y `ty` de los repos de Arch),
así que la puerta es la misma en el host y en el runner.

El día que la regla se añadió a mano, `ruff` encontró 11 hallazgos vivos en `tools/`. Se observó, no
se previó: y por eso la calidad de `tools/` ya no depende de que alguien se acuerde.

Los dos ficheros de `tools/` que más se tocan son `generate-fixtures.sh` y `acceptance.py`: si un
cambio pasa el lint pero rompe el pipeline, el lint no lo va a decir. `just qa` sí.

## Todo Gradle pasa por `tools/gw`

`just` no llama a `./gradlew` directamente: llama a `bash tools/gw`, que **elige el JVM** y ejecuta
Gradle. No es decoración. detekt deriva `--jvm-target` del JVM que corre Gradle y su lista de
objetivos válidos acaba en 22; el JDK por defecto de esta máquina es 27. Sin el wrapper, `check` falla
en cuanto detekt entra, y el lint que debería proteger el código se convierte en el motivo por el que
el código no compila. Hardcodear la ruta en `gradle.properties` habría roto la imagen de CI, donde
JDK 21 vive en otro sitio. Si añades una receta que.gradle, que pase por el wrapper.

## Los parsers tienen pruebas de propiedades, no sólo fixtures

Los parsers leen lo que un fichero traiga, y un fichero puede venir de una descarga a medias, de una
cámara que se quedó sin batería o de alguien que quiere romperlo. Una suite de **fixtures hechos a
mano** sólo cubre las formas que alguien pensó; los cuatro defectos de la última revisión son
exactamente la clase que un **generador** encuentra y un fixture no.

Hay por eso dos clases de pruebas con `jqwik` (`IsoBmffParserProperties` y `SanitizerProperties`), y
la propiedad es siempre la misma: **ninguna entrada aleatoria deja escapar una excepción que no sea
del dominio** —`IsoBmffParseException` en el motor, `SanitizationException` en la puerta—. Cada una
corre **300 intentos** ✓.

Si alguna vez falla, jqwik imprime la **semilla** del ejemplo ✓: esa semilla es el test de
regresión, y se fija en la clase. Por eso las clases explican en su KDoc cómo se fija una.

## El lint corre con tipos, y por eso son cuatro tareas

El lint **no** corre `detekt`, sino `detektMain` y `detektTest` de cada módulo. No es una manía: la
tarea `detekt` que crea el plugin analiza **todos** los conjuntos de fuentes **sin resolver tipos**,
y hay reglas que sin tipos **no pueden dispararse** —`UnnecessarySafeCall` no puede saber que el
receptor no es nulo sin el tipo—.

**Medido el 2026-12-11**, con un fichero sonda: `:core:detekt` no reportó **nada** y
`:core:detektMain` sí reportó `UnnecessarySafeCall` y `UnreachableCode`. La diferencia es ceguera
real, no de configuración.

Por eso la `detekt` del plugin está **desactivada** en los dos módulos (`enabled = false`) y `check`
depende de las dos tareas que sí ven. Si se dejara, el mismo código se reportaría dos veces, y con
la mitad ciega.

Hoy el código está limpio con las cuatro: **0 hallazgos**. Cuando eso cambie, el hallazgo nuevo lo
verá una puerta que ve.

## Verifica contra otros antes de creer que estás bien

- Una herramienta de anonimización que no sobrevive a una comparación campo a campo con otra no tiene
  negocio diciendo que anonimiza. `mat2 -s` lee sin modificar; el residuo en **nuestra** salida es lo
  que exponemos.
- **Un oráculo al que le faltan dependencias sigue respondiendo, solo que sobre mucho menos de lo que
  aparenta.** Por eso `just qa-oracle` corre `mat2 --check-dependencies` y falla si perdió el backend
  de Exiftool, y por eso `just doctor` verifica el toolchain antes que nada.
- `exiftool` **no está en PATH** en esta máquina: vive en `/usr/bin/vendor_perl/exiftool`. Escribe la
  ruta; no la supongas.
- `mat2` es ciego a una cosa a propósito: el GPS dentro de un NAL SEI en `mdat`. No lo reporta ni en
  el original, así que **no puede ser el oráculo de `ISO-1.9`**. Ahí el oráculo es `grep` y `qa-sei`.
- Nunca corras `mat2 --inplace` sobre los fixtures: son la entrada del suite, y son gitignored.

## Verifica el layout antes de escribir código que lo toque

`ISO/IEC 14496-12` es de pago, así que el archivo real es la única fuente primaria disponible. Se usa
así:

1. Parsea el fixture **por offset absoluto** y decodifica el campo a campo.
2. **Cruza el layout con una herramienta independiente.** El layout de `VisualSampleEntry` predice
   `width` 160 y `height` 120; `ffprobe` reporta 160×120. Eso es verificación. Un layout que solo
   encaja con lo que ya esperábamos no lo es.
3. Los fixtures se generan con `-bitexact`, que ya pone `creation_time` y `modification_time` en cero:
   **no pueden demostrar el borrado de tiempos**. Eso va con cajas construidas a mano. Los fixtures
   sí sirven para demostrar la eliminación de cajas.
4. Cuando un offsetdepende del **tipo** de caja, verifícalo con un caso negativo que fije el no-borrado.
   Una entrada `mp4a` nunca tiene `compressorname`, y poner ceros donde lo tendría la rompe.

## CI: el gate fuera de esta máquina

`just ci` construye `Containerfile.ci` y corre **el gate entero** dentro de un contenedor Arch,
con el repo bind-mounted. Es lo que hace que el gate valga para alguien más y en otro host.

Cosas que solo se aprenden corriendo la imagen:

- **La imagen es Arch, no Alpine, y por una razón medida.** Alpine empaquetaba `just` 1.26, que no
  conoce `[group]` ni `[doc]` y hace fallar el justfile entero con `Unknown attribute 'group'`. Arch
  trae `just` 1.59, que es la misma versión que corre en la máquina del owner.
- **Los bytes de un fixture son función del toolchain que lo generó.** Por eso la imagen fija
  `ffmpeg=2:9.1` y `perl-image-exiftool=13.65` —los mismos que el host— y **verifica esas versiones
  en el build**, para que una imagen que se llamara igual pero trajera otro ffmpeg no pase. Los pins
  van **por familia y sin pkgrel**: Arch reconstruye paquetes sin cambiar la versión upstream, y un
  pin con pkgrel se rompe en cada reconstrucción aunque los bytes no cambien.
- **Los `COPY` van con rutas absolutas.** Si el destino depende del `WORKDIR`, un cambio de orden
  deja todo en `/` y aparece un `./gradlew: No such file or directory` con el fichero delante de tus
  ojos.

Y una más, que salió de medirlo en serio:

- **La imagen tiene que llevar los dos módulos y su configuración de lint.** `settings.gradle.kts`
  incluye `:core`, así que sin su directorio Gradle aborta en la configuración; y detekt y ktlint leen
  `detekt.yml` y `.editorconfig` de la raíz. Sin esos dos ficheros dentro, el `check` falla dentro de
  la imagen con un error que no dice "te falta un fichero de configuración".

El gate **también** corre en GitHub Actions, en `.github/workflows/ci.yml`: `ubuntu-24.04` con la
etiqueta fijada, `permissions: contents: read` y sin ningún secreto. El repositorio ya es público, así
que los runners de GitHub no consumen cuota.

`just ci-verify` imprime las versiones de las herramientas dentro de la imagen. Correrlo es la forma
barata de comprobar que los oráculos del gate son los que el gate cree.

## Prohibido lo remoto

El repositorio **ya tiene remoto** (`origin` → `github.com/Kat404/MetaExorcist`) y **ya es público**.
Empujar una rama a un repositorio público **publica código**, así que pide autorización explícita del
owner **cada vez**. Una autorización de una corrida anterior no autoriza la siguiente, y "el plan lo
pedía" tampoco.

`just push` informa del remoto e imprime el comando; **nunca publica por su cuenta**. Y `gh` está
autenticado como `Kat404`, así que también puede abrir issues y pull requests: eso es publicar
texto, y también es del owner.

## Actualización & seguimiento

- Cualquier cambio de código pasa por `just qa-fast` como mínimo, y por `just qa` antes de dar algo
  por terminado. Añade la capa que toque lo que cambiaste: si tocaste qué sale del archivo, `qa-playback`;
  si tocaste qué metadato se quita, `qa-oracle`.
- Si hay un plan ODD para lo que ejecutaste, actualiza `odd/tasks/` con la evidencia observada. Nada
  escrito en ese documento que no lo haya visto una corrida.
- Guarda o actualiza en memoria Engram lo anterior. Este paso es obligatorio haya o no plan ODD.

## Umbral del subagente de auditoría

Lánzalo **después** de que `qa-fast` y las capas que toquen lo cambiado estén verdes, y solo cuando el
diff toque la lógica del sanitizador (`IsoBmffMoovSanitizer`, `IsoBmffFileSanitizer`,
`IsoBmffMoovPadder`), cambie el layout de un `SampleEntry`, añada un tipo a `CONTAINER_TYPES`, o
abarque más de ~400 líneas escritas. El resto no lo amerita.

Los agentes que existen y sirven para eso están en
[§ Qué agentes existen](#qué-agentes-existen). Y las lentes `review-risk` / `review-resilience` /
`review-readability` / `review-reliability` **no las lances tú**: las emite y decide la revisión nativa
según el estado de RDD.

La auditoría debe producir hallazgos con archivo y línea, por qué importa cada uno, y qué se rompió o
no se rompió con evidencia — no un "se ve bien".

**Si el lanzamiento es denegado por permisos, dilo.** No sigas trabajando en línea como si no hubiera
pasado: el tier de verificación queda degradado a auto-verificación, y eso es un dato que el reporte
tiene que llevar, no un detalle que se omite.

## Disclaimer

Ver `README.md` para el propósito del proyecto. `investigation.md` es el registro de investigación con
sus correcciones; `odd/tasks/` es el estado de ejecución. No son intercambiables: uno dice qué se
sabía, el otro qué se hizo.