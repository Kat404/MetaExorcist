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
.gitignore
```

## Tasks

| ID | Tarea | Spec | Ruta | Estado |
|---|---|---|---|---|
| `T1` | El script de instalación: descarga con SHA256, acepta las licencias, instala los tres paquetes, verifica, y **no hace nada** si ya está | S1 | inline | ⬜ |
| `T2` | La receta `just sdk`, que llama al script y **es idempotente** | S1 | inline | ⬜ |
| `T3` | `just doctor` reconoce el SDK que instala la receta y dice **cómo** llegar a él | S1 | inline | ⬜ |
| `T4` | El **zip deja de estar tirado en la raíz**: `.gitignore` lo cubre por nombre y el registro lo dice | S1 | inline | ⬜ |
| `T5` | La evidencia: `just sdk` sobre una ruta de SDK vacía, y `bash tools/gw :app:assembleDebug` después | S1, S3 | inline | ⬜ |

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

_(sin empezar)_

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
