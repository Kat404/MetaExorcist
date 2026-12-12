# `just sdk`: que una máquina limpia llegue a `assembleDebug` con un comando

> Objetivo: que el SDK de Android se instale **con una receta**, en el host, igual que la imagen de CI
> lo instala en el contenedor. Rama por crear, entrega en un PR. Runner: `just qa` (suite + medio
> intacto + oráculo diferencial + puerta de imágenes + techo del SEI + puerta de permisos + build).

## Specs

La especificación es la issue [#19](https://github.com/Kat404/MetaExorcist/issues/19), verbatim:

> - [ ] `just sdk` deja el SDK listo desde cero en una máquina limpia, sin prompts.
> - [ ] `just doctor` (o `doctor-app`) falla con un mensaje accionable cuando el SDK falta y se pide
>   `:app`.
> - [ ] `bash tools/gw :app:assembleDebug` compila en una máquina recién provisionada.
> - [ ] La ruta del SDK no está hardcodeada en `gradle.properties` (la imagen de CI y el host deben
>   poder diferir).

**Lo que ya está hecho y esta unidad sólo tiene que leveraged:**

- ✅ El criterio 2 (`just doctor` falla con un mensaje accionable) — medido el 2026-12-11 ✓.
- ✅ El criterio 4 (la ruta del SDK no está hardcodeada) — llega por `ANDROID_HOME` /
  `ANDROID_SDK_ROOT` o por `local.properties`, que está gitignorado ✓.
- ⬜ El criterio 1: la receta `just sdk` ✗.
- ⬜ El criterio 3, que es la consecuencia del 1 ✗.

**La decisión que hay que tomar al implementarla**, y que ya está tomada por el owner el 2026-12-11 ✓:
la receta instala **el mismo SDK que la imagen de CI** ✓ —el mismo zip de command-line-tools
(build `15859902`, que es la 22.0 ✓), **el mismo SHA256 comprobado** ✓
(`4e4c464f145a7512b57d088ac6c278c03c9eea610886b35a5e0804e74eedf583` ✓) y los mismos paquetes ✓
(`platform-tools`, `platforms;android-36`, `build-tools;36.0.0` ✓). El host y la imagen instalan
**lo mismo**, que es la mitad del motivo por el que la imagen existe ✓.

**Y las propiedades que la receta tiene que tener**, porque la issue las pide y porque el repo las
exige en todas partes ✓:

| Propiedad | Por qué |
|---|---|
| **Sin prompts** | `sdkmanager` pregunta por las licencias si no están aceptadas ✓; la receta las acepta antes de instalar ✓ |
| **Idempotente** | Si el SDK ya está, no hace nada ✓ — como `just fixtures` ✓, que regenera lo que falta y sólo lo que falta ✓ |
| **No toca nada fuera de su directorio** | El SDK va a `~/.local/share/android-sdk` ✓ (que es donde el host ya lo tiene ✓), y **nada más** ✓ |
| **Verifica lo que instala** | El SHA256 del zip **antes** de descomprimirlo ✓, y las versiones de los paquetes después ✓ — como hace la imagen ✓ |
| **Deja `local.properties` apuntando al SDK** | Es lo que leen el Gradle y `just doctor` ✓, y está gitignorado ✓ |

**El detalle que hay que resolver**: el zip de las command-line-tools **está hoy tirado en la raíz del
repo** (`commandlinetools-linux-15859902_latest.zip` ✓, gitignorado ✓). La receta debería
**descargarlo** ✓ (con su SHA256 ✓) en vez de depender de que alguien lo deje ahí ✓. Si el zip ya está,
se puede usar ✓ — pero la descarga es la que hace que la receta sirva en una máquina limpia ✓.

## Fuera de alcance (explícitamente)

| No | Por qué |
|---|---|
| Instalar el **emulador** o una imagen de sistema | No lo pide la issue ✓ y son ~1.5 GB ✓; es la vía para desbloquear #20 y #21 ✓, que es otra unidad ✓ |
| Un **gradle plugin** que descargue el SDK | La receta es un script ✓, como `tools/gw` y `tools/lint.sh` ✓ — y el repo no usa plugins para lo que puede hacer un script ✓ |
| **Mover** el SDK del host | La ruta actual (`~/.local/share/android-sdk` ✓) ya es la que `just doctor` lee ✓ y la que el zip del repo sugiere ✓; cambiarla sería movimiento por movimiento ✓ |

## Superficie de edición autorizada

```
justfile
tools/install-android-sdk.sh
odd/tasks/app-sdk-recipe.md
odd/tasks/docs-and-publication.md
AGENTS.md
CHANGELOG.md
.gitignore
```

`CHANGELOG.md` se añadió el 2026-12-11, al implementar: el changelog es un documento público que
lista **todo** lo añadido, y omitir la receta ahí es exactamente la deriva documental que la propia
fase F3 (`docs-and-publication.md`, S3) prohíbe. `.gitignore` sigue en la lista porque es donde se
declara que el zip no se versiona, aunque **no ha hecho falta tocarlo**: ya cubría el zip por nombre.

## Tasks

| ID | Tarea | Spec | Ruta | Estado |
|---|---|---|---|---|
| `T1` | El script de instalación: descarga con SHA256, acepta las licencias, instala los tres paquetes, verifica, y **no hace nada** si ya está | S1 | inline | ✅ **Hecho 2026-12-11** |
| `T2` | La receta `just sdk`, que llama al script y **es idempotente** | S1 | inline | ✅ **Hecho 2026-12-11** |
| `T3` | `just doctor` reconoce el SDK que instala la receta y dice **cómo** llegar a él | S1 | inline | ✅ **Hecho 2026-12-11** |
| `T4` | El **zip deja de estar tirado en la raíz**: `.gitignore` lo cubre por nombre y el registro lo dice | S1 | inline | ✅ **Hecho 2026-12-11** |
| `T5` | La evidencia: `just sdk` sobre una ruta de SDK vacía, y `bash tools/gw :app:assembleDebug` después | S1, S3 | inline | ✅ **Hecho 2026-12-11** |

**Declaración de ruta**: todo inline, y en este orden. `T1` antes que `T2` ✓ (la receta es la
envoltura ✓). `T3` después ✓ (el doctor tiene que conocer el mensaje de la receta ✓). `T4` puede ir en
cualquier momento ✓. `T5` al final ✓, porque es la prueba ✓.

## Checks aplicables

```bash
just sdk                   # la receta, sobre una ruta de SDK vacía
just doctor                # el doctor ve el SDK y dice cuál
bash tools/gw :app:assembleDebug
just qa                    # gate completo antes de cerrar la unidad
```

## Progreso

### Lo que se escribió

| Fichero | Qué hace |
|---|---|
| `tools/install-android-sdk.sh` | El instalador. Idempotente, sin prompts, y **verifica** lo que instala ✓ |
| `justfile` | La receta `just sdk` ✓, y el `doctor` que ahora dice **cómo** llegar al SDK ✓ |
| `AGENTS.md` | `just sdk` en la tabla de recetas ✓, y por qué el host tiene que instalar el mismo SDK que la imagen ✓ |
| `CHANGELOG.md` | La receta, en `### Added` ✓ |

### Lo que se midió

**El RED, antes de escribir** ✓ (2026-12-11):

```console
$ just sdk
error: justfile does not contain recipe `sdk`
Did you mean `odd`?

$ just doctor          # con el SDK ausente
  ✗ sdk        MISSING — MISSING — it blocks :app and the V1 verification; install it with
               cmdline-tools and point local.properties -> sdk.dir
```

El mensaje era **inaccionable**: decía qué faltaba, no **cómo** llegar a ello, y con el SDK presente
no decía que existiera una receta que lo instalara ✓.

**El GREEN, con la receta** ✓:

```console
$ just doctor          # con el SDK ausente
  ✗ sdk        MISSING — it blocks :app and the V1 verification; run 'just sdk' to install it

$ just doctor          # con el SDK presente
  ✓ sdk        cmdline-tools 22.0 at .local/share/android-sdk
  ✓ platforms-android-36 installed
  ✓ build-tools-36.0.0 installed
  ✓ platform-tools installed
  · if you move the SDK, update sdk.dir in local.properties (it is gitignored)
  · 'just sdk' installs the same SDK the CI image installs
```

**La máquina limpia** ✓ — una ruta de SDK **vacía**, con el zip **apartado** del repo para que la
receta no lo pudiera usar:

```console
$ ANDROID_SDK_ROOT=/tmp/opencode/sdk-test/sdk just sdk
── Android SDK ──
  downloading https://dl.google.com/android/repository/commandlinetools-linux-15859902_latest.zip
  checking the SHA256
  unpacking the command-line tools
  accepting the licenses
  installing: platform-tools platforms;android-36 build-tools;36.0.0
  cmdline-tools/latest — revision 22.0
  platforms/android-36 — revision 2, API 36
  build-tools/36.0.0 — revision 36.0.0
  platform-tools — revision 37.0.3
  local.properties -> sdk.dir=/tmp/opencode/sdk-test/sdk
✓ the Android SDK is ready: bash tools/gw :app:assembleDebug
```

**La idempotencia** ✓ — la segunda corrida sobre la misma ruta:

```console
$ ANDROID_SDK_ROOT=/tmp/opencode/sdk-test/sdk just sdk
  already installed at /tmp/opencode/sdk-test/sdk — nothing to do
```

**El criterio 3, compilando contra ese SDK** ✓ — con `local.properties` apuntando al SDK recién
provisionado, y **sin caché de build**, para que la compilación sea real y no un `from-cache`:

```console
$ bash tools/gw :app:assembleDebug --rerun-tasks --no-build-cache
BUILD SUCCESSFUL in 2s
39 actionable tasks: 39 executed
$ ls -la app/build/outputs/apk/debug/app-debug.apk
-rw-r--r-- 1 josel josel 3234560 app-debug.apk
```

**El gate** ✓: `just qa` → `exit=0` ✓ — suite, medio intacto, oráculo diferencial, puerta de
imágenes, techo del SEI, puerta de permisos y build ✓.

### Lo que la corrida dejó dicho

- **Los paquetes se fijan por NOMBRE, no por revisión** ✓. La instalación limpia trajo
  `platform-tools 37.0.3` y el host tenía `37.0.1`: `sdkmanager` instala **la última** de cada
  paquete. La imagen de CI hace exactamente lo mismo ✓, así que **host e imagen pueden divergir en
  la revisión** si se instalaron en días distintos ✓. El zip de las command-line-tools **sí** está
  fijado, por SHA256 ✓ — que es la parte que decide qué SDK es.
- **`sdkmanager` avisa de que está en desuso** ✓ (`The SDK Manager CLI tool (sdkmanager) is
  deprecated. Use Android CLI instead.`). La receta **lo sigue usando** a propósito ✓: la imagen
  de CI lo usa ✓, y cambiar las dos a la vez es otra unidad ✓.
- **`yes | sdkmanager --licenses` y `pipefail`** ✓: `yes` muere de SIGPIPE en cuanto `sdkmanager`
  deja de leer, y con `pipefail` ese SIGPIPE parecería un fallo del paso de licencias ✓. El script
  desactiva `pipefail` **sólo** para ese comando ✓, de modo que el código que cuenta —el de
  `sdkmanager`— es el que se comprueba ✓.
- **El zip de la raíz ya no es un requisito** ✓: `.gitignore` lo cubría por nombre desde antes ✓
  (línea 37 ✓) y la receta **lo descarga** cuando no está ✓. Si está, lo usa ✓ — son 181 MB que ya
  están en el disco ✓ — pero una máquina limpia no lo tiene ✓ y no lo necesita ✓.

### La verificación independiente, y lo que encontró

El riesgo de la unidad es **item 5** ✓ (un instalador ✓) e **item 6** ✓ (ningún test automático lo
vigila ✓), así que la verificación la hizo **otro** agente ✓, de sólo lectura ✓, sobre el diff
completo ✓. Encontró **cuatro bloqueadores** ✓, y todos eran reales ✓.

| ID | Lo que encontró | Por qué importa | Cómo se corrigió |
|---|---|---|---|
| `B1` | La aceptación de licencias estaba **dentro** de la rama de descarga fresca ✓: con las command-line-tools ya puestas y un paquete que falta, las licencias nunca se aceptaban ✓, `sdkmanager` leía EOF ✓, **no instalaba nada** ✓ y salía con **código 0** ✓ — el fallo lo detectaba el bucle de verificación ✓, no el instalador ✓ | La receta se quedaba **sin salida** en un estado que el propio documento declara soportado ✓ | La aceptación de licencias sale de la rama de descarga ✓ y cubre **las dos** ✓ |
| `B2` | La receta y el `doctor` resolvían el SDK con **reglas distintas** ✓: el doctor lee `local.properties` ✓ y la receta no ✓, de modo que la receta instalaba en un sitio ✓ y **sobrescribía el `sdk.dir`** que el doctor acababa de validar ✓ | El desarrollador perdía **su** SDK ✓, y el `local.properties` —justo lo que la issue manda proteger ✓— quedaba reescrito ✓ | La receta lee **la misma lista de candidatos que el doctor** ✓, en el mismo orden ✓, y gana el primero que ya tiene un SDK ✓ |
| `B3` | La escritura de `local.properties` **no era atómica** ✓ (el `mktemp` caía en otro dispositivo ✓, así que `mv` era copiar+borrar ✓) y el `grep … \|\| true` **enmascaraba** el error de lectura ✓: con el fichero ilegible, el resultado era un `local.properties` con **una sola clave** ✓ | Se perdían las claves del desarrollador ✓, y un corte a mitad dejaba el fichero **truncado** ✓ | El temporal se crea **en el mismo directorio** ✓ (entonces `mv` es un *rename* ✓) y el error de lectura **se propaga** ✓ en vez de enmascararse ✓ |
| `B4` | `rm -rf "$SDK_ROOT/cmdline-tools/latest"` ✓, con un componente de la ruta controlado por el entorno ✓ | Un `rm -rf` sobre una ruta del entorno es un `rm -rf` sobre una ruta del entorno ✓ | **El script ya no borra nada** ✓: las command-line-tools viejas se **mueven aside** ✓ y se **restauran** si las nuevas no caben ✓ |

Y los que no eran bloqueadores ✓, que también se corrigieron ✓ porque estaban en las mismas líneas ✓:
`N1` ✓ —`local.properties` se reescribía aunque no cambiara nada ✓, ahora **sólo** si el valor cambia ✓—,
`N5` ✓ —la cifra del tamaño del SDK ✓— y `N6` ✓ —un `sdk.dir` con espacios dejaba la clave duplicada ✓—,
`N7` ✓ —el zip de 181 MB se copiaba al `TMPDIR` ✓, ahora se usa **en su sitio** ✓.
`N2` ✓, `N3` ✓ y `N4` ✓ se verificaron como correctos ✓ o como preexistentes ✓ (`N4` ✓ —el
`.knownPackages` que escribe `sdkmanager --version` ✓ — viene del `doctor` ✓, no de este commit ✓).

**Los conos de regresión que el verificador devolvió**, ejecutados y **verdes** ✓:

| Cono | Qué prueba | Resultado |
|---|---|---|
| 1 | command-line-tools puestas, **sin** `licenses/`: tiene que terminar con los tres paquetes y `licenses/` poblado ✓ | ✓ exit 0 ✓ |
| 2 | `local.properties` apuntando a otro SDK: no se cambia el `sdk.dir` ✓ ni se instala en otro sitio ✓ | ✓ exit 0 ✓ |
| 3 | `local.properties` ilegible: tiene que **fallar** sin modificarlo ✓ | ✓ exit 1 ✓, intacto ✓ |
| 4 | SDK ya instalado: `local.properties` **intacto byte a byte** ✓ | ✓ exit 0 ✓ |
| 5 | `sdk.dir` con espacios alrededor del `=`: una sola clave ✓, las ajenas intactas ✓ | ✓ exit 0 ✓ |

### La revisión nativa (RDD), y los dos hallazgos que corroboró

La revisión nativa corrió **tres lentes** ✓ (`review-risk` ✓, `review-resilience` ✓,
`review-reliability` ✓) y después un **refutador** ✓. El refutador **corroboró dos** ✓ y
**refutó uno** ✓ como bloqueador ✓:

| ID | Qué dice | Estado |
|---|---|---|
| `R3-2` | Un SDK instalado **en cualquier otro layout** ✓ —un `cmdline-tools/<versión>` ✓, que es lo que deja el zip descomprimido a mano ✓— contaba como ausente ✓, así que la receta descargaba un segundo SDK y **repuntaba** el `sdk.dir` ✓ | ✅ **corroborado** ✓ |
| `R4` | Un `sdk.dir` configurado por el desarrollador **se descartaba** ✓ y se sustituía por otra ruta ✓, y **el valor antiguo no salía nunca** ✓ en la salida ✓ | ✅ **corroborado** ✓ |
| `R3-1` | No hay test automático que vigile el instalador ✓ | ⛔ **refutado como bloqueador** ✓ — está **documentado** ✓ en el registro ✓ y **mitigado** ✓ por la verificación independiente con conos ejecutados ✓ |

**La corrección, una sola tanda** ✓ — y lo que arregla:

1. **Un SDK instalado se reconoce en cualquier layout estándar** ✓: el `cmdline-tools/latest` canónico ✓
   que usa la imagen ✓ y el `cmdline-tools/<versión>` ✓. La receta **no vuelve a descargar** ✓.
2. **La raíz del SDK es el primer candidato cuyo DIRECTORIO EXISTE** ✓, no el primero que tenga un
   SDK ✓: el puntero del desarrollador **manda** ✓, el SDK se instala **dentro** de su directorio ✓, y el
   `sdk.dir` **no se repunta** ✓ nunca por sorpresa ✓.
3. **Cuando el puntero sí cambia, se imprime el valor antiguo** ✓: una sustitución que el operador no
   ve es una sustitución que no puede deshacer ✓.
4. **Y de paso** ✓, lo que las otras lentes marcaron ✓ y que estaba en las mismas líneas ✓: el trabajo
   temporal **dentro** del SDK ✓ (las mudanzas son renombrados ✓, atómicos ✓, y un `TMPDIR` pequeño
   ya no rompe ✓), la descarga con **reintento y tiempo máximo** ✓, la **comprobación de
   requisitos previos** con mensaje accionable ✓, el paquete se comprueba por su
   `source.properties` ✓ y no por el directorio ✓, el **modo** de `local.properties` se conserva ✓, y
   la **paridad con `Containerfile.ci`** se comprueba en vez de afirmarse ✓.

**Los diez conos** ✓ —los cinco del verificador ✓ y cinco nuevos ✓— **verdes** ✓, y `just qa` en
verde ✓.

### La segunda vuelta de la revisión nativa, y lo que corrigió

Los tres lentes volvieron a correr ✓ sobre el candidato corregido ✓, y el estado volvió a pedir
**una corrección acotada** ✓. Los dos hallazgos **corroborados** ✓ eran de la propia corrección
anterior ✓, que es exactamente lo que una revisión serves para ✓:

| ID | Qué dice | Por qué la corrección anterior lo había empeorado |
|---|---|---|
| `R3-1` | La raíz era **el primer directorio que existe** ✓, no el primero que **tiene** un SDK ✓: un `sdk.dir` vacío ganaba sobre un SDK que sí funcionaba ✓, y el doctor pasaba de «presente» a «ausente» ✓ en una máquina que antes pasaba ✓ | La regla nueva priorizaba la existencia del directorio ✓ sobre el SDK que el build realmente usa ✓ |
| `R3-2` | El lector del puntero aceptaba **sólo** `sdk.dir=` ✓, pero el escritor borraba **cualquier** variante ✓ —`sdk.dir = <ruta>` ✓, `sdk.dir : <ruta>` ✓—: en esas formas el puntero era **invisible** al lector ✓ y se sustituía **sin avisar** ✓ | El lector y el escritor hablaban de cosas distintas ✓ |

**La regla final**, que satisface las dos rondas ✓:

1. **El puntero se lee como lo lee Gradle** ✓ —un fichero de propiedades Java ✓, con espacios ✓,
   `:` como separador ✓— y **el lector y el escritor usan el mismo patrón** ✓ ✓.
2. **La raíz es el primer candidato que TIENE un SDK** ✓ —en cualquier layout ✓—: el SDK que el
   build va a usar ✓ manda ✓, y no se descarga un segundo ✓.
3. **Y si no hay ningún SDK en la máquina** ✓, el puntero del desarrollador manda ✓ si su directorio
   existe ✓: se instala **dentro** ✓ y **no se repunta** ✓.
4. **Cuando el puntero cambia, se imprime el valor antiguo** ✓ —con los caracteres de control
   filtrados ✓—: una sustitución que no se ve es una sustitución que no se deshace ✓.

**Y de paso** ✓: la paridad con la imagen se lee **de la línea del zip** ✓ y no del primer SHA256 del
fichero ✓, el Java se comprueba **antes de descargar** ✓, la escritura respeta un `local.properties`
que sea un **enlace simbólico** ✓, la ruta se escapa para el formato de propiedades ✓, el SDK
**apagado** se avisa ✓ antes de perderlo ✓, y una raíz **sin permiso de escritura** lo dice con un
mensaje ✓ en vez de un error crudo ✓.

**Once conos** ✓ ejecutados y verdes ✓, y `just qa` en verde ✓.

### La tercera vuelta: el validador pidió un test, y hay test

El **validador dirigido** ✓ rechazó la corrección ✓ —no por lo que estaba mal ✓, sino por lo que
**no estaba** ✓: `R3-3` ✓, que ningún **test automático** vigila el instalador ✓. Es el riesgo que
la propia unidad declaraba ✓ (item 6 ✓) y que el refutador había dejado pasar ✓ en la vuelta
anterior ✓; esta vez pesó ✓.

**`tools/test-install-android-sdk.sh`** ✓ — el contrato del instalador ✓, ejecutado ✓ contra un
**stub** de las command-line-tools ✓: **sin red** ✓, **sin SDK real** ✓, y **sin tocar los ficheros
del desarrollador** ✓ (el instalador se ejecuta sobre una **copia** ✓, en un directorio temporal ✓).

| Lo que el test vigila | Por qué |
|---|---|
| Las licencias se aceptan **antes** de instalar ✓, también en la ruta de reutilización ✓ | El bug más grave que se encontró ✓: `sdkmanager` no instalaba nada y salía con **código 0** ✓ |
| Un SDK en layout **versionado** ✓, apuntado con un puntero **con espacios** ✓, es el SDK ✓ | Los dos hallazgos corroborados ✓ de la vuelta anterior ✓ |
| Un puntero que cambia se **anuncia con su valor antiguo** ✓ | Una sustitución que no se ve no se deshace ✓ |
| Un `local.properties` **ilegible** es un fallo ✓ y no se modifica ✓ | Perder las claves del desarrollador ✓ |
| Un zip con **SHA distinto** se rechaza ✓ y no se descomprime ✓ | La puerta del checksum ✓ |
| El **doctor** y la receta ven **el mismo** SDK ✓ | Los dos tienen que usar la misma regla ✓ |

Y los **cinco seguimientos** ✓ del validador ✓: el puntero se lee con la **última** clave ✓ —como un
fichero de propiedades Java ✓—, `timeout` se comprueba ✓ como el resto de requisitos ✓, el doctor
vuelve a **nombrar el directorio** sin sdkmanager ✓, y `printable()` filtra también el **CR** ✓.

### La cuarta vuelta: el test era hermético en su casa y no en la imagen

El test **nacía** con un fallo que sólo se ve en la imagen de CI ✓: **no limpiaba**
`ANDROID_HOME` ✓ ni `ANDROID_SDK_ROOT` ✓, y la lista de candidatos del instalador los lee **antes**
que el HOME ✓. En la imagen ✓ —donde `ANDROID_HOME` apunta al SDK completo ✓— el caso del **SHA256**
nunca llegaba al SHA256 ✓, el test **fallaba** ✓, y `just qa` —que ahora depende de `test-sdk` ✓—
se ponía **rojo en la imagen** ✓. Los dos lentes lo encontraron ✓ y el refutador lo **corroboró** ✓.

Lo corregido ✓:

| Qué | Cómo |
|---|---|
| El test **no hereda** el SDK ambiente ✓ | `unset ANDROID_SDK_ROOT ANDROID_HOME` ✓ al empezar ✓ |
| El caso del puntero ilegible **no depende del uid** ✓ | Se **salta** si el proceso es root ✓ —root lee un fichero en modo 000 ✓— |
| El puntero acepta **el separador de Java** ✓ | `=`, `:` **o espacio** ✓, y el escritor usa el mismo patrón ✓ |
| La paridad con la imagen **no falla en silencio** ✓ | Si el SHA256 no se puede leer ✓, se **avisa** ✓ de que la paridad **no** está comprobada ✓ |
| Un fallo de instalación **lo dice** ✓ | El mensaje dice que el SDK puede estar **a medias** ✓ y que **repetir** lo arregla ✓ |
| El `.gitignore` **casa** con el temporal ✓ | El temporal se llama `.local.properties.XXXXXX` ✓ y el patrón ahora es **ese** ✓ |

Y un caso más ✓ en el test ✓: el **`sdkmanager` que instala nada y sale con código 0** ✓ —el modo
de fallo que empezó todo esto ✓— tiene que hacer **fallar** al instalador ✓.

**El test se ejecuta con un SDK ambiente completo** ✓ —la condición de la imagen ✓— y sigue
verde ✓ ✓.

### El veredicto

La revisión nativa **aprobó** el candidato ✓ (`gentle-ai.review-acknowledged/v1` ✓, autoridad
**quemada** ✓) ✓, y el validador dirigido dio **los dos criterios en verde** ✓ —el original ✓ y el
de regresión ✓— con la evidencia leída del árbol congelado ✓.

**Lo que queda abierto, y es trabajo aparte** ✓ (el veredicto los marca como informativos ✓: no
abren una corrección ✓ y no reabren esta revisión ✓):

| Seguimiento | Qué es |
|---|---|
| `ci-gate` **no** depende de `test-sdk` ✓ | La imagen **no** ejecuta el test ✓ —justo el entorno que el test corrige ✓—: la puerta del contenedor no lo ve ✓ |
| El caso del puntero ilegible **se salta como root** ✓ | En una imagen que corre como root ✓, ese contrato **no** está verificado ✓ |
| La rama del **SDK ambiente** no tiene cobertura ✓ | El test limpia `ANDROID_HOME` ✓, así que la rama que el instalador pone **delante** del HOME por diseño ✓ no se ejercita ✓ |

## Log

- **L1 — 2026-12-11, el estado al retomar, y las decisiones de la sesión que dejó esta unidad
  elegida.** Owner, por `question` ✓:

  > Publicar el PR de los números
  > #19 — la receta `just sdk` (Recomendada)

  **Lo que quedó mergeado** ✓ (`main` = `9a7223f` ✓): las cuatro fases de #48 —F1 el lint con tipos
  ✓, F2 la cobertura con Kover ✓, F4 detekt 2.x ✓, F5 las pruebas de propiedades ✓—, el módulo
  `:app` con el SDK en la imagen ✓, la ruta seekable ✓ (criterio 7 en PASS ✓), los tres documentos
  públicos y el `justfile` en inglés ✓, CodeRabbit como segundo par de ojos ✓, y los dos arreglos de
  la CI contra el 429 de Maven Central ✓.

  **Lo que quedó abierto** ✓:
  - El **PR de los números** (dos líneas: 223 → 249 tests ✓, las ramas de `:core` 78 % → 80 % ✓),
    publicado y **pendiente de su gate** ✓.
  - La **fase 6 de #48** (dependabot ✓, dependency-review ✓, CodeQL ✓, la imagen en GHCR ✓) ✗.
  - La **fase 3 de #48** (`abiValidation` ✓) ✗.
  - **#20** (SAF + una pantalla ✓) y **#21** (verificación en dispositivo ✓), **bloqueadas por el
    dispositivo** ✗: no hay móvil conectado ✓.
  - **#29** (llevar el criterio 8 a la CI ✓) ✗.

  **Lo que esta unidad tiene que tener en cuenta** ✓, y son las cosas que costaron sangre ✓:
  - El SDK del host **ya está** en `~/.local/share/android-sdk` ✓ y el zip **ya está** en la raíz del
    repo ✓: la receta tiene que ser **idempotente** ✓ y no puede asumir que la máquina está en
    blanco ✓.
  - La imagen de CI **ya instala el SDK** ✓ (`Containerfile.ci` ✓): la receta del host tiene que
    instalar **lo mismo** ✓, con el mismo SHA256 ✓, o el host y la imagen divergen sin que nadie lo note
    ✓.
  - `just doctor` **ya sabe** leer el SDK de tres sitios ✓ (`local.properties` ✓, `ANDROID_SDK_ROOT` ✓,
    `ANDROID_HOME` ✓) y **comprueba que el sdkmanager existe** ✓ antes de darlo por bueno ✓.
  - El `isEnabled` de `detekt` está **desactivado a propósito** ✓ en los dos módulos ✓, porque la
    tarea `detekt` del plugin no resuelve tipos ✓: no se toca.

- **L2 — 2026-12-11, la unidad implementada y medida.** Rama `feat/sdk-recipe` ✓, sobre
  `docs/measured-numbers` ✓ (que es donde vive este documento ✓).

  **El RED primero** ✓, en las dos vías ✓: `just sdk` no existía ✓ (`error: justfile does not
  contain recipe 'sdk'` ✓) y el doctor daba un mensaje que **no se podía ejecutar** ✓
  (`install it with cmdline-tools and point local.properties -> sdk.dir` ✓).

  **El GREEN después** ✓: la receta instala desde cero ✓ —descarga, SHA256, licencias, tres
  paquetes, verificación ✓—, es idempotente ✓, `just doctor` dice **`just sdk`** ✓, y
  `:app:assembleDebug` compila contra el SDK recién provisionado ✓ **sin caché de build** ✓
  (39/39 tareas ejecutadas ✓).

  **Dos decisiones que no estaban en el documento** ✓:
  1. La receta **reutiliza** las command-line-tools que ya están cuando lo que falta es un paquete
     ✓: volver a bajar 181 MB para arreglar un paquete que falta sería absurdo ✓.
  2. `local.properties` **conserva sus otras claves** ✓: una receta que borra el fichero del
     desarrollador es una receta que rompe su máquina ✓.

  **Lo que se añadió a la superficie** ✓: `CHANGELOG.md` ✓, porque el changelog lista todo lo
  añadido ✓ y omitir la receta ahí es la deriva documental que la fase F3 prohíbe ✓.

  **El riesgo de la unidad** ✓: **item 5** ✓ — un instalador ✓ — y **item 6** ✓ — ningún test
  automático lo vigila ✓. Por eso la verificación es **independiente** ✓ y no la del autor ✓.

- **L3 — 2026-12-11, la verificación independiente, y los cuatro bloqueadores que encontró.** Un
  agente de sólo lectura revisó el diff completo ✓ y encontró **cuatro** bloqueadores ✓, todos
  reales ✓. **El más grave era un bug mío** ✓: la aceptación de licencias estaba dentro de la
  rama de descarga fresca ✓, así que con las command-line-tools ya puestas y un paquete que faltaba
  ✓, `sdkmanager` no instalaba nada ✓ y salía con **código 0** ✓ — el fallo lo detectaba el bucle
  de verificación ✓, no el instalador ✓.

  **La corrección, en una sola tanda** ✓, y **un solo recheck** ✓ de los conos devueltos ✓: las
  licencias salen de la rama de descarga ✓, la receta resuelve el SDK **como el doctor** ✓, el
  temporal de `local.properties` se crea en el mismo directorio ✓ y su error de lectura se propaga ✓,
  y el script **ya no borra nada** ✓ — mueve las command-line-tools aside ✓ y las restaura si las
  nuevas no caben ✓.

  **Lo que la verificación NO encontró** ✓, y merece decirse ✓: el SHA256 comprobado **antes** de
  desempaquetar ✓ —con un zip corrupto, el script aborta **sin crear nada** ✓—, la paridad con
  `Containerfile.ci` ✓ —mismo build, mismo SHA256, mismos tres paquetes, licencias aceptadas antes
  de instalar ✓—, la instalación fresca de punta a punta ✓, la idempotencia ✓, y el `doctor`
  accionable ✓. El núcleo de la unidad **era correcto** ✓; los defectos estaban en las ramas de
  borde ✓ y en la escritura del fichero ✓.

  **Lo que el verificador no pudo comprobar** ✓ —porque no le tocaba—: la instalación real contra
  la red ✓ y el gate entero ✓. Los dos están medidos **aquí** ✓: la instalación desde cero con el
  zip apartado del repo ✓ (§Progreso ✓) y `just qa` en verde ✓.
