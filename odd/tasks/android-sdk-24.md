# Android SDK Command-line Tools 24.0 — migración del pin del host y la imagen

> Objetivo: actualizar el SDK de Android del host y de la imagen CI de cmdline-tools 22.0 (build
> 15859902) a **24.0** (build **17093898**), conservando la paridad host/CI, el SHA256 verificado y la
> propiedad del instalador de no escribir fuera del SDK; adaptar el doctor al nuevo `sdkmanager`
> (que delega en Android CLI) y verificar instalación/upgrade. Rama `feat/android-sdk-24`; entrega
> en PR aparte del de TELEM; runner `just qa` + `just test-sdk`.

## Specs

- **S1** · Del owner, verbatim:

  > Acabo de descargar la última versión de Android SDK CLI Tools en /home/josel/Descargas/commandlinetools-linux_latest.zip así que si quieres puedes borrar /home/josel/Proyectos/MetaExorcist/commandlinetools-linux-15859902_latest.zip y reemplazarlo con el nuevo, desconozco qué cambios, mejoras, sugerencias o fallos puedan surgir por mejorar el Android SDK Tools pero me gustaría que lo vieras debido ya que la versión que tenemos es de Octubre.

  y, respondida la `question` del 2026-12-15, eligió: **Migrar a 24.0 en unidad aparte**.

- **S2** · Pin verificado del zip: `commandlinetools-linux-17093898_latest.zip`, `Pkg.Revision=24.0`,
  SHA1 oficial `004febf4fc1c08a429c3a8bb9811ce5b48c69652` (coincide con el descargado),
  SHA256 `c71a5ad028f8cd0ed744b0876beb0007f93d082a7ba3e215685bb2b6420da9d3`, publicación
  2026-12-04 (~172 MB / 165 MiB). El zip local del repo se reemplaza por el nuevo con su nombre
  canónico (gitignorado).

- **S3** · `tools/install-android-sdk.sh` y `Containerfile.ci` fijan build 17093898, revisión 24.0,
  URL y SHA256 nuevos. El instalador detecta que las command-line-tools instaladas no son la
  revisión fijada y las actualiza (aunque los tres paquetes ya existan), conservando los paquetes.
  Las invocaciones a `sdkmanager` usan un `HOME` temporal dentro del directorio de trabajo del
  propio SDK para que Android CLI (que 24.0 descarga al primer comando delegado) no escriba en
  `~/.android`; `cleanup` borra ese temporal.

- **S4** · `just doctor` reporta la revisión de cmdline-tools leyendo `source.properties` en vez de
  ejecutar `sdkmanager --version` (en 24.0 eso delega en Android CLI, descarga ~184 MB en `$HOME` y
  responde la versión de Android CLI `1.1...`, no `24.0`).

- **S5** · `tools/test-install-android-sdk.sh` actualiza el stub (build/nombre del zip, revisión
  24.0 en `source.properties`) y añade caso que prueba que una revisión vieja no se considera
  "already installed"; `README.md`, `Containerfile.ci`, `CHANGELOG.md` y este registro reflejan
  24.0.

- **S6** · Verificación: `just test-sdk` (stub, sin red), `just doctor` sin ejecutar Android CLI,
  `just sdk` sobre SDK temporal con el zip nuevo (instalación/upgrade), `bash tools/gw
  :app:assembleDebug` y `just qa` siguen verdes.

## Fuera de alcance

| No | Por qué |
|---|---|
| Reemplazar `sdkmanager` por invocaciones directas a `android` en todo el repo | El wrapper de 24.0 sigue funcionando; el objetivo es fijar la versión y aislar su descarga |
| Fijar el binario Android CLI que 24.0 descarga desde la red | No viene en el zip ni tiene hash en el pin; se documenta como riesgo residual |
| Cambiar platform/build-tools | Se conservan `platforms;android-36`, `build-tools;36.0.0`, `platform-tools` |

## Superficie de edición autorizada

```
tools/install-android-sdk.sh
tools/test-install-android-sdk.sh
justfile
Containerfile.ci
.github/workflows/ci.yml
core/src/test/kotlin/com/metaexorcist/core/CiContractTest.kt
README.md
CHANGELOG.md
odd/tasks/android-sdk-24.md
```

## Tasks

| ID | Tarea | Spec | Ruta | Estado |
|---|---|---|---|---|
| `T1` | Reemplazar el zip local por el canónico de 17093898 y actualizar constantes/URL/SHA256 de instalador y Containerfile | S2, S3 | inline | ✅ **Hecho 2026-12-15** |
| `T2` | Añadir upgrade de cmdline-tools por revisión y aislar `HOME` temporal en instalador/Containerfile | S3 | inline | ✅ **Hecho 2026-12-15** |
| `T3` | Cambiar el doctor a `source.properties` y actualizar el contrato `test-install-android-sdk.sh` + docs | S4, S5 | inline | ✅ **Hecho 2026-12-15** |
| `T4` | Verificar stub, doctor, instalación/upgrade aislada y build/qa | S6 | inline | ✅ **Hecho 2026-12-15** |

## Risk

Risk: item 5 (entorno/entrega: instalador del SDK, imagen CI, dependencias/red).

## Log

- **L1** — 2026-12-15, el owner trajo `commandlinetools-linux_latest.zip` (24.0/build 17093898) y
  pidió revisarlo; tras el análisis de cambios (sdkmanager→Android CLI, descarga no fijada en
  `~/.android`, `--licenses` no-op, versión reportada distinta) eligió migrar en unidad aparte.

## Progreso

### Work unit — Android SDK Command-line Tools 24.0 (2026-12-15)

**Qué**: el pin del host y de la imagen pasa de `cmdline-tools` 22.0 (build `15859902`) a 24.0
(build `17093898`, SHA256 `c71a5ad0…`). El zip local se reemplazó por
`commandlinetools-linux-17093898_latest.zip` (canónico, gitignorado). El instalador ahora lee la
revisión instalada desde `source.properties`, actualiza las command-line-tools aunque los paquetes
ya existan, y ejecuta `sdkmanager` con `HOME` temporal dentro de `$work` para que el Android CLI que
24.0 descarga en el primer comando delegado no escriba en `~/.android`; `cleanup` borra el temporal.
`just doctor` lee `Pkg.Revision` de `source.properties` en vez de invocar `sdkmanager --version`;
`Containerfile.ci` usa `HOME=/tmp/android-cli-home` durante la instalación y lo borra antes de cerrar
la capa. `tools/test-install-android-sdk.sh` prueba también la actualización desde una revisión vieja.

**Medido**:
- Zip nuevo: SHA1 oficial `004febf4…` = descargado; SHA256 `c71a5ad0…`; `Pkg.Revision=24.0`.
- `just test-sdk`: ✓ contrato completo (incluye `upgrading command-line tools from 22.0 to 24.0` y
  el doctor leyendo `cmdline-tools 24.0`).
- Instalación limpia aislada (`ANDROID_SDK_ROOT` temporal, repo temporal): `✓ the Android SDK is ready`;
  `cmdline-tools/latest` 24.0, `platforms/android-36` rev 2 API 36, `build-tools/36.0.0`,
  `platform-tools` 37.0.3; `$HOME` temporal sin `~/.android` residual y sin `.install-*`.
- Upgrade real del host por `just sdk`: `upgrading command-line tools from 22.0 to 24.0`; host queda
  en 24.0 y `platform-tools` 37.0.1 → 37.0.3; `~/.android` sin binarios nuevos; `local.properties`
  sin cambios.
- `just sdk` segunda ejecución: `already installed … nothing to do`.
- `just doctor`: `✓ sdk cmdline-tools 24.0 at .local/share/android-sdk`.
- `just qa` completo en verde tras regenerar fixtures desde `main` (nota: al cambiar de rama quedaba
  la fixture de TELEM de la rama anterior; `just clean-fixtures && just fixtures` la limpió; no es
  fallo de esta unidad).
- `bash tools/gw :app:assembleDebug` verde; `ruff`/`ty` verdes.

**Riesgo residual**: el binario/bundle de Android CLI que 24.0 descarga no está incluido en el zip ni
cubierto por el SHA256 fijado; la primera instalación requiere red y la versión de Android CLI puede
moverse dentro de la misma 24.0. Se documentó en `Containerfile.ci`/instalador; si se quiere pin
estricto de Android CLI habría que fijarlo como artefacto aparte.

## Revisión de CodeRabbit (PR #86, 2026-12-15)

- **Doctor sin invocar sdkmanager**: `tools/test-install-android-sdk.sh` comprueba además que el SDK
  temporal no tiene `sdkmanager.log`, de modo que una regresión a `sdkmanager --version` falla.
- **Upgrade recuperable**: las tools 24.0 se ejecutan desde el staging (`$work/unpacked/cmdline-tools`)
  con `--sdk_root="$SDK_ROOT"` mientras el `latest` anterior sigue activo; el swap de `latest` solo
  ocurre tras el éxito de los paquetes, y un fallo posterior restaura el `latest` anterior desde el
  backup del workdir antes de limpiar. Un fallo de paquetes deja la revisión 22.0 activa y reintentable.
- **Gate de CI coherente con el pin**: `.github/workflows/ci.yml` lee `Pkg.Revision` del SDK de la
  imagen publicada y lo compara con `CMDLINE_TOOLS_REVISION` del checkout; si no coinciden (por
  ejemplo, imagen publicada 22.0 frente a pin 24.0) construye la imagen desde el checkout en vez de
  usarla. `CiContractTest` pinea la comprobación.
- **Pruebas**: `just test-sdk` verde (incluye doctor sin log y upgrade viejo rechazado/aceptado);
  simulación con zip falso: fallo de paquetes deja `latest` 22.0 y sin work dirs; fallo posterior al
  swap (local.properties ilegible) restaura `latest` 22.0; éxito deja `latest` 24.0 sin residuos;
  `just qa` completo sigue verde.

## Segunda revisión de CodeRabbit (PR #86, `292e30b`)

- **Rollback de paquetes**: el instalador calcula `missing_packages` y solo instala los que faltan;
  una actualización de tools con los tres paquetes presentes ya no invoca el gestor de paquetes ni
  modifica paquetes existentes. Los directorios creados por una instalación fallida se registran en
  `new_packages` y `cleanup` los borra; el rollback restaura exactamente el estado previo.
- **Backup que es symlink**: `cleanup` y el swap reconocen `-L` además de `-d`; un `latest -> 22.0`
  relativo movido al workdir se restaura tras un fallo posterior (`readlink latest` = 22.0 en la
  prueba con zip falso; paquetes OLD intactos y sin workdirs).
- **Aislamiento de Android CLI**: ambas llamadas a `sdkmanager` (licencias y paquetes) y las de
  `Containerfile.ci` exportan `ANDROID_USER_HOME` apuntando al `.android` temporal junto con `HOME`.
- **Selección de imagen testeada**: la lógica del paso de CI se extrajo a `tools/ci-image.sh`; el
  workflow lo invoca y `CiContractTest` prueba con un `podman` simulado que revisión coincidente reutiliza
  la imagen por digest, revisión distinta dispara `podman build` y un build fallido falla el paso.
- **Evidencia**: `just test-sdk` ✓, `CiContractTest` ✓, `just qa` ✓.

## Tercera revisión de CodeRabbit (PR #86, `7a7895d`)

- **La selección de imagen no ejecuta un script del checkout** (Major): se eliminó `tools/ci-image.sh`
  y la lógica volvió dentro del `run:` inline de `.github/workflows/ci.yml` (el workflow de base no lo
  controla el PR); `CiContractTest` extrae ese bloque del YAML y lo ejecuta con `podman` simulado para
  probar revisión coincidente, mismatch y build fallido.
- **Caché de Gradle sin escritura desde el build** (Minor): el fallback monta `~/.gradle` como
  `:/cache/gradle:ro` y pasa `GRADLE_RO_CACHE=/cache/gradle`; `Containerfile.ci` copia esa caché de
  solo lectura a `/home/builder/.gradle` antes del warm, de modo que el build del checkout no puede
  modificar la caché restaurada del runner.
- **Directorios incompletos preservados** (Minor): solo las rutas que no existían antes se registran
  en `new_packages` para limpiarse en fallo; un paquete preexistente sin `source.properties` se mueve
  a un backup en `$work` y `cleanup` lo restaura si falla la licencia o la instalación. Probado con
  un fallo de licencia: `existing-file` y `latest` 22.0 quedan restaurados, sin workdirs.

## Cuarta revisión de CodeRabbit (PR #86, `8ceb965`)

- **Caché del warm exportada**: tras `podman build` el workflow crea un contenedor de la imagen,
  copia `/home/builder/.gradle/.` a `$HOME/.gradle/` y lo elimina, para que el `actions/cache` guarde
  las dependencias descargadas durante el warm sin montar la caché de escritura.
- **Paquetes incompletos preservados en sitio**: ya no se mueven a backups numerados (que una
  interrupción dura podía dejar huérfanos); solo las rutas ausentes se registran para limpieza en
  fallo, y un directorio preexistente sin `source.properties` se deja en su sitio para que
  `sdkmanager` lo repare o lo conserve si falla la licencia.
- **Riesgo arquitectónico aceptado**: el fallback que construye la imagen desde el checkout cuando el
  pin difiere es necesario para validar cambios de toolchain en el PR; un PR que cambia
  `Containerfile.ci` controla el entorno de la puerta, riesgo inherente que se documenta y no se
  resuelve moviendo el build a un workflow separado en esta unidad.
- **Namespace de caché separado**: `ci.yml` usa `gradle-gate-` en la clave y restore-key de
  `actions/cache`, mientras CodeQL conserva `gradle-`; así la caché exportada por una imagen
  construida desde el checkout no llega al build runner-side de CodeQL. `CiContractTest` lo pinea.

## Log

- **L2** — 2026-12-15, migración a 24.0 implementada y verificada (stub, instalación limpia aislada,
  upgrade del host 22.0→24.0, idempotencia, doctor, `:app:assembleDebug` y `just qa`). Cambios locales
  en la rama `feat/android-sdk-24`; sin push/PR hasta autorización del owner.
- **L3** — 2026-12-15, PR #86 abierto; CI/CodeQL/Dependency review y CodeRabbit revisan `bf48ba7`.
  Se atienden los hallazgos menores: test del doctor sin invocación de `sdkmanager`, staging/rollback
  del upgrade y comprobación de la revisión SDK de la imagen publicada en `ci.yml`.
- **L4** — 2026-12-15, segunda revisión de CodeRabbit sobre `292e30b`: se instala solo lo que falta para
  no mutar paquetes en un rollback, se reconocen backups symlink, se fija `ANDROID_USER_HOME` temporal
  y se prueba la selección de imagen con podman simulado en `CiContractTest`.
- **L5** — 2026-12-15, tercera revisión sobre `7a7895d`: selector de imagen inline en el workflow
  (sin script del checkout), caché de Gradle montada de solo lectura y copiada dentro de la imagen, y
  backup/restauración de paquetes incompletos preexistentes en `cleanup`.

- **L6** — 2026-12-17, PR #86 mergeado en `main` (`8d269b4`) tras pushear el doc de progreso local
  `543542c`; CI/CodeQL/Dependency review/analyze/gate verdes en `543542c`. `Publish the QA image` de
  `main` (`49957415303`) terminó en success y publicó
  `ghcr.io/Kat404/MetaExorcist@sha256:4e2cb36d9a5c3185505c1927945112e11afeecd806ad8c37870a2d1ca64291ef`;
  el log del build confirma `SDK instalado: Pkg.Revision=24.0`. La CI de `main` (`8d269b4`) quedó
  verde; en ese run el selector vio todavía la imagen publicada 22.0 (carrera con el workflow de
  publicación) y usó el fallback documentado construyendo la imagen del checkout. CodeQL de `main`
  al día y ramas `feat/*` eliminadas.

## Estado final (2026-12-17)

- **PR #86** (`feat/android-sdk-24`): **mergeado** en `main` (`8d269b4`); rama local y remota
  eliminada. No hay builds pendientes.
- Imagen GHCR publicada con SDK `Pkg.Revision=24.0` y digest
  `sha256:4e2cb36d9a5c3185505c1927945112e11afeecd806ad8c37870a2d1ca64291ef`.
- Host: SDK 24.0 instalado (`platform-tools` 37.0.3); solo queda la rama `main`.
- Nota: los fixtures generados en `main` incluyen `telemetry-gpmd.mp4`; si se limpian, regenerar con
  `just clean-fixtures && just fixtures`.
