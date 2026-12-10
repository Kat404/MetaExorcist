# `:app`: el módulo Android en el árbol, y el SDK en la imagen de CI

> Objetivo: que el módulo `:app` exista de verdad en el repositorio y se construya en el gate, que hoy
> no lo construye porque el SDK de Android no está en la imagen de QA. Rama `feat/app-module`, entrega
> en un PR con dos commits (una unidad revisable cada uno). Runner: `just qa` (suite + medio intacto +
> oráculo diferencial + puerta de imágenes + techo del SEI + build), que es lo que corre la CI.

## Specs

- **S1** · El módulo `:app` **existe en el árbol y se construye**. Del owner, el 2026-12-09, verbatim:

  > A1 + #19 — el módulo `:app` de verdad en el repo, junto con el SDK de Android en la imagen de CI
  > para que la puerta lo construya.

  Y el bloque que faltaba, medido el 2026-12-09 y verificado otra vez en esta unidad:

  > La pareja que funciona es **AGP 8.13.2 + Kotlin 2.4.21 + Gradle 9.5.1** —el toolchain del repo, sin
  > tocar una versión— SI Y SOLO SI los plugins se declaran en el `plugins { }` de la RAÍZ
  > (`id("com.android.application") version "8.13.2" apply false`) y se aplican en el módulo SIN versión
  > (`id("com.android.application")`).

  Con esa forma, **no se toca una versión del toolchain** y el wrapper de Gradle sigue en 9.5.1.

- **S2** · La app se declara **cero permisos en runtime**, y está **probado por una puerta**, no
  afirmado por un documento. De `core-and-app.md` §S6, verbatim:

  > La app se declara **cero permisos en runtime**. El acceso a ficheros va por el Storage Access
  > Framework, así que el usuario elige y la app nunca pide `READ_EXTERNAL_STORAGE`.

  Un `<uses-permission>` en el manifest es el mismo tipo de fallo que un metadato que sobrevive: decir
  que se limpió y no haberlo limpiado. Por eso el criterio se ejecuta, no se escribe.

- **S3** · El **SDK de Android está en la imagen de QA** y el gate compila el módulo dentro. De la
  issue #19, verbatim:

  > [F2] Automatizar el Android SDK: hoy es la dependencia "informativa" que bloquea todo el producto

  La imagen es **Arch**, no Alpine, y el SDK se instala con las command-line-tools oficiales —el
  mismo camino que el host— para que la puerta construya lo mismo que construye el host.

- **S4** · **`just build` cubre `:app`**. De `app-blocker.md`, verbatim:

  > `just build` está acotado a `:core:build :data-iso:build`: si no se amplía, nadie se entera de que
  > la app está rota.

- **S5** · **`:core` y `:data-iso` siguen sin necesitar el SDK.** Es la razón de que el motor viva en
  dos módulos JVM puros (decisión D3b), y esta unidad no la toca: la suite JVM sigue corriendo entera
  sin un SDK Android presente, que es lo que hace que la CI pueda tener el motor sin la app.

- **S6** · El módulo **no nace con más de lo que se le pidió**. La unidad es el módulo, el manifest, un
  fichero Kotlin y la llamada a `:core`. La pantalla, el SAF y los dos modos de guardado son `A2`–`A6`,
  y cada uno tiene su issue.

## Fuera de alcance (explícitamente)

| No | Por qué |
|---|---|
| `A2`–`A6` (SAF, modal por tanda, replacement, no-op del cancel) | Cada una tiene su issue y su propia unidad; meterlas aquí las mezcla con el módulo |
| Una `Activity` o cualquier UI | No hay pantalla en esta unidad: `A2` es la que la trae, y sin SAF no hay a qué llamar |
| `androidx` (core-ktx, activity) | Sin UI no hay nada que las use. Se añaden cuando las use quien las use |
| Lint (detekt/ktlint) sobre `:app` | `just check` cubre los dos módulos JVM; aplicar el lint al módulo Android es otra unidad, con su propia configuración |
| Reescribir el historial para arreglar el mensaje de un commit | El owner decidió el 2026-12-09 que el historial no se reescribe |

## Superficie de edición autorizada

```
build.gradle.kts
settings.gradle.kts
app/build.gradle.kts
app/src/main/AndroidManifest.xml
app/src/main/kotlin/com/metaexorcist/app/Exorcist.kt
justfile
Containerfile.ci
tools/qa-manifest.py
tools/ci-fresh.sh
gradle/libs.versions.toml
odd/tasks/app-module.md
odd/tasks/app-blocker.md
odd/tasks/core-and-app.md
AGENTS.md
```

## Tasks

| ID | Tarea | Spec | Ruta | Estado |
|---|---|---|---|---|
| `T1` | **#19**: el SDK de Android en la imagen de QA, y el gate que compila el módulo dentro | S3 | inline | ✅ **Hecho 2026-12-10** |
| `T2` | **A1**: el módulo `:app` en el árbol — plugins de la raíz, `include(":app")`, `build.gradle.kts`, manifest, el fichero Kotlin que llama a `:core` | S1, S6 | inline | ✅ **Hecho 2026-12-10** |
| `T3` | La **puerta de permisos**: el manifest se ejecuta, no se lee | S2 | inline | ✅ **Hecho 2026-12-10** |
| `T4` | `just build` cubre `:app`, y `just doctor` sabe que el SDK ya no es informativo | S4, S5 | inline | ✅ **Hecho 2026-12-10** |

**Declaración de ruta**: todo inline. `T1` va antes que `T2` porque el warm de la imagen tiene que
compilar `:app`, y no puede compilar lo que no existe. `T3` va después de `T2` porque la puerta
necesita el manifest que `T2` escribe. `T4` va al final porque `just build` debe cubrir un módulo
que ya compila.

**Los cuatro task salen en UN commit, y es a propósito.** Partirlos dejaría un commit que instala
350 MB de SDK en la imagen sin que nada lo use, y otro que mete un módulo Android que la imagen no
compila — que es exactamente el fallo que `app-blocker.md` le reprochaba a `just build`: un módulo
que el gate no ve. La unidad de comportamiento es una: **el módulo existe y el gate lo construye**.

## Checks aplicables

```bash
just doctor              # el SDK ahora es dependencia dura de :app
just test                # la suite JVM, SIN el SDK — S5
just test-fresh          # sin caché, antes de cerrar unidad
just qa-playback         # framemd5: el medio no puede cambiar
just qa-oracle           # mat2 -s campo a campo
just qa-manifest         # la puerta de permisos — S2
just qa-acceptance       # la matriz de 8 criterios
just coverage            # la cobertura de los dos módulos JVM
ruff check tools/ && ruff format --check tools/ && ty check tools/
just qa                  # gate completo, antes de cerrar la unidad
just ci-fresh            # el gate entero dentro de la imagen, desde un clon limpio
```

## Progreso

_(se completa al cerrar cada unidad)_

### Work unit 1 — #19: el SDK de Android en la imagen de QA (2026-12-10)

**Qué**: la imagen de QA instala el SDK de Android con las command-line-tools oficiales —el mismo
zip que el host, build `15859902`, que es la 22.0— y comprueba su SHA256 antes de instalarlo. Los
paquetes son los del host: `platforms;android-36`, `build-tools;36.0.0` y `platform-tools`. El SDK
vive en `/opt/android-sdk` y llega al build por `ANDROID_HOME`/`ANDROID_SDK_ROOT`, que es lo que
`just doctor` ya sabía leer.

**Medido**:
- `sha256sum -c` del zip: **OK** — `4e4c464f145a7512b57d088ac6c278c03c9eea610886b35a5e0804e74eedf583`.
- `sdkmanager` instalado: `platform-tools`, `platforms;android-36`, `build-tools;36.0.0`.
- El humo del build comprueba las tres cosas: sin ellas, **falla el build de la imagen**.
- `just doctor` en la imagen: `✓ sdk cmdline-tools 22.0`.

**Lo que cuesta**: la imagen pasa de **1.4 GB a 3.53 GB**. El SDK son ~350 MB y el resto es el caché
de Gradle del warm, que ahora baja el AGP y las dependencias de `androidx`. Es el precio de que la
puerta construya el módulo Android **dentro** de la imagen y no sólo en la máquina del owner.

**Lo que cuesta en tiempo**: el job de la CI pasa de **3 m 35 s a 6 m 13 s**. La causa es el warm:
ahora compila `:app` también, así que baja el AGP y el Kotlin Android, y la imagen descarga el zip
del SDK. El `timeout-minutes` del workflow son 60, así que hay margen de sobra; pero el doble de
tiempo es el precio de que la puerta construya el módulo **fuera** de la máquina del owner.

**Un aviso que sale y es inocuo**: `SDK processing. This version only understands SDK XML versions up
to 3 but an SDK XML file of version 4 was encountered`. Es el AGP 8.13.2 hablando de un SDK más
nuevo que él. No rompe nada —el APK se empaqueta igual— pero avisa, y un aviso en todos los runs
es ruido que enseña a ignorar los avisos.

**Una decisión que NO es de esta unidad**: el SDK se instala en la imagen, pero `just doctor` lo
sigue tratando como dependencia DURA —antes era informativa porque `:app` no existía. Lo que sigue
siendo cierto es que `:core` y `:data-iso` corren enteros sin él, y eso no lo toca nadie.

### Work unit 2 — A1: el módulo `:app` en el árbol (2026-12-10)

**Qué**: `include(":app")` deja de estar comentado, los plugins de Android se declaran en el
`plugins { }` de la **raíz** con `apply false` y se aplican en el módulo **sin versión**, y el módulo
nace con lo mínimo que la unidad pedía: `build.gradle.kts`, un manifest sin permisos y un fichero
Kotlin que llama a `:core`.

**Medido**:
- `:app:assembleDebug` compila y empaqueta un **APK de 3.2 MB**.
- `aapt2 dump permissions app-debug.apk` → **sólo la línea del paquete**: cero permisos.
- El APK se construye **dentro de la imagen de QA**, que es lo que `#19` pedía.
- La forma del catálogo (`alias(libs.plugins.android.application) apply false`) funciona igual que la
  forma con la versión literal, así que **la versión del AGP sigue teniendo una sola casa**: el
  catálogo. Medido, no supuesto.

**El módulo nace sin `androidx`**: sin UI no hay nada que las use, y `A2` es la unidad que trae la
pantalla. Añadirlas aquí sería una dependencia que nadie usa.

### Work unit 3 — la puerta de permisos (2026-12-10)

**Qué**: `tools/qa-manifest.py` lee `app/src/main/AndroidManifest.xml` y falla si declara un
permiso. Entra en `just qa` por tanto en el gate de pre-push y en la CI. No necesita SDK ni build,
así que corre en todas partes.

**RED → GREEN, observado**: con un `<uses-permission android:name="android.permission.READ_EXTERNAL_STORAGE" />`
plantado en el manifest, la puerta imprime el permiso y sale con **exit 1**. Con el manifest limpio,
imprime `✓ cero permisos en runtime` y sale con **exit 0**.

### Work unit 4 — `just build` cubre `:app` (2026-12-10)

**Qué**: `just build` construye `:core:build :data-iso:build :app:assembleDebug`. `just check` **no**
incluye `:app`: el lint sobre fuentes Android es otra unidad con su propia configuración, y meterla
aquí sin medirla sería exactamente el tipo de puerta que no muerde.

**Medido**: `just qa` entero verde con el módulo en el árbol, y `just doctor` verde con el SDK como
dependencia dura.

### El agujero que encontró esta unidad, y que no era suyo

**El warm de la imagen NO fallaba el build.** El paso que compila los módulos en la imagen no
tenía `set -eux`, y sin él un Gradle que falla **no aborta el shell**: el `;` que sigue al comando
deja el paso con código 0, **la imagen se etiqueta igual**, y el gate de después corre contra un
caché de Gradle frío —que necesita red— sin que nadie se entere.

Medido el 2026-12-10, y de la forma más fea posible: un módulo sin su directorio en la imagen
(`Configuring project ':app' without an existing directory is not allowed`) dejó la imagen
**construida y etiquetada**. Con `set -eux`, ese fallo es el del build de la imagen, que es donde
tiene que estar.

**Lo que este paso NO arregla**: el gate sigue necesitando red para un artefacto —
`junit-platform-launcher`, que es `testRuntimeOnly` y que el warm no baja porque compila, no ejecuta.
La tarea `dependencies` **no** lo baja (resuelve el grafo, no el artefacto); la tarea `test` sí. Se
queda para otra unidad, y está anotado en **L5**.

### El `local.properties` del host, que viajaba al contenedor

El primer `just ci-fresh` en verde falló, y el motivo era del entorno y no del código: **el
`local.properties` del host viajaba al contenedor**. Está gitignorado —un clon no lo trae—, pero
`ci-fresh.sh` copia el árbol entero del host, así que la copia traía `sdk.dir=/home/josel/...`, una
ruta que en el contenedor no existe. El `doctor` leía ese `sdk.dir` a ciegas y declaraba el SDK
**ausente**, cuando el SDK estaba en `/opt/android-sdk`.

Medido, y la lección es de dos partes:

1. **El AGP cae a `ANDROID_HOME` cuando `sdk.dir` no existe.** Con un `sdk.dir` inválido, el build
   **pasa** (exit 0, APK producido) y sólo avisa: `sdk.dir property in local.properties file.
   Problem: Directory does not exist`. Es el AGP who decide, no una suposición.
2. **El `doctor` no puede creerse un `sdk.dir` declarado**: tiene que comprobar que el SDK **existe**
   en algún sitio. Ahora prueba las candidatas en orden —`local.properties`, `ANDROID_SDK_ROOT`,
   `ANDROID_HOME`, `~/.local/share/android-sdk`— y se queda con la primera que **tiene** el
   `sdkmanager`. Un `doctor` que comprueba una ruta declarada pero inexistente es un `doctor` que
   miente.

Y el `ci-fresh.sh` borra el `local.properties` de la copia, porque un clon limpio no lo trae. Sin
eso, el build del contenedor arrastra el aviso del AGP por una ruta que allí no existe.


## Log

- **L1 — 2026-12-09, petición del owner (verbatim)**: "Recupera y verifica el seguimiento y progreso
  del estado del proyecto para proseguir con su construcción. Adicionalmente me gustaría que hicieras
  el @README.md en inglés para mayor compatibilidad a nivel global."
- **L2 — 2026-12-09, decisión del owner respondida por `question` (verbatim)**: "Mergear la pila
  primero (Recomendado)" — con la autorización de mergear `#42`→`#43`→`#44`→`#45`→`#47` en ese orden y
  construir `A1` + `#19` encima de un `main` limpio.
- **L3 — 2026-12-10, el bloqueo de `:app` era de VERSIONES, no de toolchain**: la matriz de
  `app-blocker.md` afirmaba que ninguna AGP 8.x tiene `BaseExtension`. **Falso**: todas de AGP 8.2.2 a
  8.13.2 la tienen. Lo que decidía era la **forma** de declarar los plugins, porque el diagnóstico del
  plugin de Kotlin castea la extensión `"android"` del AGP a `BaseExtension`, y el cast sólo funciona
  si AGP y Kotlin comparten classloader.
  **Remedido en esta unidad**, con la forma exacta que el owner decidió: `:app:assembleDebug` compila
  y empaqueta un APK de 3.2 MB, y `aapt2 dump permissions` no declara **ningún** permiso.
- **L4 — 2026-12-10, la pila de PRs mergeada y con una trampa que no se vio venir**: los cinco PRs
  (#42, #43, #44, #45, #47) eran una cadena lineal, pero **no**: la rama de SEI arrastraba una copia
  **truncada** de las entradas `L13`–`L23` del log de F1, y la de criterios la truncaba todavía más y
  además **volvía a añadir las filas de tarea duplicadas**. La resolución de los dos conflictos fue
  `main` + lo que cada rama aporta: las entradas expandidas se quedan, las filas duplicadas se van,
  y `T6` pasa a hecha.
- **L5 — 2026-12-10, un rojo de la CI que NO era del código**: el gate del PR #47 salió en rojo con un
  **HTTP 429 de Maven Central** (`Could not GET .../junit-platform-launcher-1.14.4.pom`, `Too Many
  Requests`). Medido: el gate **sí necesita red** para un artefacto —`junit-platform-launcher`, que es
  `testRuntimeOnly` y que el paso de warm de la imagen no baja porque compila, no ejecuta—. La tarea
  `dependencies` **no** lo baja (resuelve el grafo, no el artefacto); la tarea `test` sí. El rojo se
  documenta aquí, **no se tapa**: se volvió a correr y pasó. Arreglarlo —que el warm de la imagen
  resuelva también el runtime classpath— es trabajo aparte, y **no** entra en esta unidad.
- **L6 — 2026-12-10, las dos unidades, publicadas**: el README en inglés es el **PR #49** (mergido) y
  esta unidad es el **PR #50** (mergido). Los cinco PRs de la pila —#42, #43, #44, #45 y #47— se
  mergearon antes, en ese orden, con dos conflictos resueltos a mano: ver **L4** en
  `core-and-app.md`.
- **L7 — 2026-12-10, el 429 ha vuelto a morder, y ahora en el BUILD de la imagen**: el gate del PR #51
  salió en rojo en **1 m 34 s** —mucho menos que los 6 m 13 s del PR #50, que pasó—, y el motivo fue
  el mismo de **L5**: un **HTTP 429 de Maven Central**, esta vez resolviendo las dependencias
  transitivas del AGP (`tink`, `flatbuffers`, `tensorflow-lite-metadata`, `grpc`…).

  **Lo que este caso deja ver, y es lo bueno**: el fallo ocurrió en el **warm**, y el warm abortó el
  build de la imagen —«Error: building at STEP ...: exit status 1»— en vez de etiquetar una imagen
  rota. Eso es el `set -eux` de esta unidad funcionando: el mismo 429 que antes habría salido con una
  imagen "construida" y un gate que necesitaba red sin que nadie lo supiera.

  **El riesgo que introduce esta unidad**: la imagen ahora necesita Maven Central en el build, para
  las ~40 dependencias que arrastra el AGP. Maven Central limita por IP, y una ráfaga de jobs lo
  tumba. **El caché de Gradle de la CI lo amortigua**: el warm baja esas dependencias al caché del
  runner, y `actions/cache` las guarda —medido: el caché pasó de **291 MB a 454 MB** con el AGP
  dentro—, así que los runs siguientes las restauran y no las vuelven a pedir. El primer run tras un
  cambio del catálogo de versiones es el que paga.
