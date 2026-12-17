# ISO-BMFF Engine — Fases 0 y 1

> **Feature doc ODD.** Creado antes del primer write de código.
> Fuente de requisitos: `init.md` (propuesta, hoy en `docs/historia/init.md` — superada),
> `investigation.md` (investigación + registro de decisiones).
> Última actualización: **2026-10-11**. **Verificado por última vez el 2026-12-09.**

---

## Objetivo

Construir el motor ISO-BMFF en Kotlin puro que reescribe contenedores MP4/MOV/HEIC eliminando metadata de privacidad **sin re-encodificar**, y validar empíricamente las tres suposiciones que sostienen el diseño antes de comprometer la arquitectura.

## Problema

Una app que borra metadatos de vídeo no puede hacerlo con un parser de cajas si la información viaja dentro de `mdat`. Si la única forma de limpiarla es re-encodificar, el producto es inservible: un archivo de 1 GB tardaría horas y perdería calidad. `init.md` resolvía esto con un binario FFmpeg vía NDK, ruta que la investigación descartó por licencias LGPL-2.1 §6 y complejidad de build.

## Por qué

Es el **motor de mayor riesgo del proyecto** y el que decide si las Fases 2 y 3 existen. Los otros motores (EBML, ExifInterface) son mucho más acotados. Si el ISO-BMFF no funciona, se rediseña el producto entero; por eso se ejecuta como spike con TDD antes que como implementación.

## Alcance

### Dentro

- Lectura/escritura del árbol de cajas ISO-BMFF (`Box` con `size` + `type` + payload, `uuid`, y contenedores).
- Purga de metadata en `moov`: `meta`, `udta`, y las entradas de `ilst` cuandoQedan colgando.
- Cero de `creation_time` / `modification_time` en `mvhd`, `tkhd`, `mdhd`.
- **Preservación de offsets** por padding con `free` (no por aritmética sobre `stco`/`co64`).
- Recorrido iterativo de MP4 fragmentado (`moof`, `mfra`).
-/items de metadata HEIC vía `meta`/`iinf`/`iloc`/`iref`.
- Detección y stripping de NAL units SEI en `mdat`, **con actualización coherente de `stsz`/`stz2`**.
- Lectura desde `ParcelFileDescriptor` seekable con fallback a temporal para fuentes no seekable.

### Fuera (explícitamente)

- Contenedores DRM (`cenc`, `piff`, `sinf`) → abortar con aviso, no procesar.
- Formato RAW (CR2/NEF/ARW) → solo lectura, sin escritura.
- EBML/Matroska → feature doc separado, `iso-bmff-engine` no lo toca.
- Rotación física de píxeles → no necesaria; se preserva `TAG_ORIENTATION` (decisión H4.d).
- Cualquier dependencia nativa (NDK/CMake/JNI) → descartada.

## Restricciones

| Restricción | Origen |
|---|---|
| `minSdk = 29` | Decisión del owner, 2026-10-11 |
| Cero código nativo | B3/H5 — F-Droid no era el bloqueo, la licencia sí |
| Cero `INTERNET` | F1 — verificado por test sobre el manifiesto mergeado |
| Kotlin puro, sin SDK en `data/iso` | D3 + regla Konsist |
| TDD estricto en este módulo | E4 |
| Fixtures sintéticos generados por script | E1 — cero binarios de terceros en el repo |
| Cero-copy del payload de `mdat` salvo que la cirugía SEI lo exija | D6 — el I/O es el cuello de botella |

## Superficie de edición autorizada

```
odd/tasks/iso-bmff-engine.md
gradle/libs.versions.toml
settings.gradle.kts
build.gradle.kts
gradle.properties
data-iso/src/main/kotlin/com/metaexorcist/data/iso/**
data-iso/src/test/kotlin/com/metaexorcist/data/iso/**
tools/generate-fixtures.sh
tools/
```

Nada fuera de esta lista. Cualquier escritura adicional requiere autorización explícita.

---

## Checklist

### Work unit 0 — Cimientos y spike

| ID | Tarea | Estado |
|---|---|---|
| `ISO-0.1` | Repo, `UNLICENSE` (The Unlicense), `.editorconfig` (4 espacios), `.gitattributes`, `.gitignore`, `SECURITY.md`, `CHANGELOG.md` | ✅ Hecho 2026-10-11 |
| `ISO-0.2` | **Toolchain**: JDK 21, Gradle wrapper, Android SDK | ✅ **Hecho 2026-10-14** — SDK en devDependency local, `local.properties` → `sdk.dir`, cero cambios en el PATH |
| `ISO-0.3` | Fixture generator (`tools/generate-fixtures.sh`) con exiftool + ffmpeg | ✅ **Hecho 2026-10-12 — 5 fixtures, auto-verificados** |
| `ISO-0.4` | Bootstrap del build Gradle verificable (`:data-iso` verde, JVM 21) | ✅ Hecho 2026-10-11 |

### Verificaciones empíricas del spike — no negociables

Ninguna de las tres se puede asumir. Cada una puede matar una fase del plan.

| ID | Verificación | Si falla |
|---|---|---|
| **`V1`** | **IFD1**: JPEG sintético con GPS en IFD0 → stripper → `grep -c "GPS"` sobre el **archivo de salida** en crudo | 🟡 Fixture construido y **B9 CONFIRMADO**. Falta la mitad con `ExifInterface`, que necesita el SDK |
| **`V2`** | **SEI**: MP4 con NAL SEI inyectado y `stsz` coherente → eliminarlo → reproducir con `ffprobe` **y** con el decoder de Android | El supuesto A.2 se rompe → **cae la Fase 3** |
| **`V3`** | **Round-trip**: escribir una caja → releerla → igualdad byte a byte | Sin esto no hay TDD en `data/iso` (E4 queda sin fundamento) |

### Work unit 1 — Motor

| ID | Tarea | Depende |
|---|---|---|
| `ISO-1.1` | `IsoBmffBox`: header de 8 bytes + `largesize` (64-bit) + variante `uuid` | ✅ **Hecho 2026-10-11 — 21/21 verde** |
| `ISO-1.2` | Lector de árbol: nivel superior iterativo + recursión en contenedores | ✅ **Hecho 2026-10-11 — 37/37 verde** |
| `ISO-1.3` | Escritor + prueba de round-trip byte-exact | ✅ **Hecho 2026-10-12 — 47/47 verde** |
| `ISO-1.4` | `moov` sanitizer: `meta`/`udta` fuera, tiempos a cero | ✅ **Hecho 2026-10-12 — 67/67 verde** |
| `ISO-1.4b` | Regla de `stsd`: borrar el `compressorname` del SampleEntry visual (huello a mat2) | ✅ **Hecho 2026-10-12 — 96/96 verde** |
| `ISO-1.5` | Padding con `free` y preservación de `stco`/`co64` | ✅ **Hecho 2026-10-12 — 80/80 verde** |
| `ISO-1.5b` | **Ensamblador de archivo**: escribir el MP4 de salida copiando `mdat` sin materializarlo | ✅ **Hecho 2026-10-12 — 90/90 verde** |
| `ISO-1.6` | fMP4: `moof`/`traf`/`mfra` | ❌ **DESCARTADO por ahora** — medido: sin `stsz`/`stco`/`stsc`, los offsets viven en `tfhd`/`trun` por `moof`, y no hay `moov` que rellenar. Otro problema, no el mismo motor. Ver `core-and-app.md` L4 |
| `ISO-1.7` | HEIC: `meta`/`iinf`/`iloc`/`iref`, items `Exif` y `mime` | ✅ **Hecho 2026-12-17** — `IsoHeifFileSanitizer` en ambas rutas, `Exif`/XMP fuera, `meta` con `free`, fixture real `heic-metadata.heic` → [`heic-iso-1-7.md`](./heic-iso-1-7.md) |
| `ISO-1.8` | Lectura seekable + fallback a temporal no seekable | `ISO-1.5` | ✅ **Hecho 2026-12-11** — dos rutas de lectura que dan los mismos bytes; el criterio 7 pasa a PASS → [`iso-1-8-seekable.md`](./iso-1-8-seekable.md) |
| `ISO-1.9` | Cirugía SEI en `mdat` con recálculo de `stsz`/`stz2` | 🟡 **PARCIAL 2026-10-14** — `IsoBmffSeiSanitizer` commiteado y probado (14 tests), **sin cablear a propósito**: ninguna cámara de consumo escribe GPS en un SEI y el coste es cirugía de `mdat` con dos pasadas y cambio de firma pública. → [`iso-1-9-sei.md`](./iso-1-9-sei.md) |
| `TELEM` | Excise de `trak` de telemetría (`gpmd`/`djmd`/`mett`/`subt`) | ✅ **Hecho 2026-12-15** — `trak` a `free` a ceros, muestras de `mdat` a ceros, fixture `telemetry-gpmd.mp4` → [`telem-excise.md`](./telem-excise.md) |

---

## Criterios de aceptación

1. **`V3` pasa**: escribir → leer una caja ISO-BMFF da igualdad byte a byte.
2. **`V1` pasa**: el archivo de salida no contiene la cadena `GPS` en crudo.
3. **`V2` pasa**: el MP4 resultante se reproduce y `stsz` es coherente con los bytes reales.
4. `moov` resultante nunca **más grande** que el original (garantía de que el padding `free` alcanza).
5. `stco`/`co64` del archivo de salida son **bit-idénticos** al del original.
6. Un `mdat` sin SEI se copia **byte a byte** — verifiable por hash del segmento.
7. Fuentes no seekable producen resultado idéntico al camino seekable.
8. Cero `OutOfMemoryError` con archivo de 1 GB (memoria acotada al tamaño de `moov`).

## Checks aplicables

```bash
# Test suite (TDD estricto — ISO-1.x)
./gradlew :data-iso:test --tests 'com.metaexorcist.data.iso.*'

# Lint + formato
./gradlew ktlintCheck detekt

# Las tres verificaciones empíricas, por separado
./tools/generate-fixtures.sh
./gradlew :data-iso:test --tests 'com.metaexorcist.data.iso.Ifd1LeakSpec'
./gradlew :data-iso:test --tests 'com.metaexorcist.data.iso.SeiRemovalSpec'
./gradlew :data-iso:test --tests 'com.metaexorcist.data.iso.IsoBmffBoxSequenceTest'
```

> ⚠️ **POLÍTICA TDD — no negociable**
> Nada en `data/iso` se escribe sin haber observado **RED** antes.
> No se puede declarar evidencia RED/GREEN hasta que `ISO-0.2` provea un runner.
> **En este estado del proyecto no existe runner. No hay evidencia RED/GREEN que reportar.**

## Estrategia de entrega

| Campo | Valor |
|---|---|
| Pronóstico | ~1.200 líneas authored (parser ~700 + tests ~500) |
| Heurística de slice | ~400 líneas → **el pronóstico la excede 3×** |
| Ejecutado real | **2 782 líneas authored acumuladas** en `cf5e6d5..2b6e12c` (2 735 altas + 47 bajas, 27 archivos). Ya se superó el pronóstico. |
| Estrategia | **`ask-on-risk` — BLOQUEADA, no pendiente de preferencia** |
| Por qué está bloqueada | **No hay remoto.** `git remote -v` está vacío, así que no hay dónde empujar ni dónde abrir PR. Una cadena de PRs apilados exige un repositorio remoto que hoy no existe. `gh` sí está autenticado como `Kat404`, así que la precondición está a una decisión de distancia: crear el remoto y empujar. Eso es una acción de publicación y requiere autorización explícita del owner; el agente no la toma por su cuenta. |
| Corte natural | Por **work unit**: (0) cimientos+fixtures, (1.1–1.3) parser en verde, (1.4–1.5) sanitizer+padding, (1.6–1.9) fMP4, HEIC, seekable, SEI. Los tres primeros cortes ya existen como commits. |
| Riesgo de delivery | Con un solo APK y sin ABI splits, cortar por work unit mantiene cada revisión enfocada. Mientras no haya remoto, esto es theory: nada sale de esta máquina. |

## Decisiones aplicadas en este feature

| Decisión | Aplicación concreta |
|---|---|
| B1 — JDK 21, `jvmTarget` 17 | Compila JVM puro, pero el SDK de Android fija el techo en 17 |
| D3 — paquetes por capa | Todo el código vive en `data/iso/` |
| D4 — okio | Toda lectura pasa por `BufferedSource`, nunca `InputStream` |
| D5 — `sealed SanitizationError` | El parser **lanza excepciones técnicas**; el mapeo a error de dominio ocurre en el use case, nunca aquí |
| E1 — fixtures sintéticos | `tools/generate-fixtures.sh` genera todo; ningún binario de terceros en el repo |
| E4 — TDD estricto | Aplica a `ISO-1.1` … `ISO-1.9` sin excepción |
| `minSdk = 29` | MediaStore `RELATIVE_PATH`/`IS_PENDING` sin ramas |
| B4 — FIXME | `stsz`/`stz2` entra al alcance de `ISO-1.9` aunque el informe original no lo mencionara (corrección B4) |
| **D3b — módulo JVM puro** | `:data-iso` es un módulo Gradle **separado**, no un paquete dentro de `:app`. Extensión de D3 aprobada por el owner el 2026-10-11 para desbloquear TDD sin Android SDK. Consecuencia: importar `android.*` en el parser deja de depender de Konsist y es **estructuralmente imposible**. |
| **ISO-8859-1, no US-ASCII** | El `type` de una caja se decodifica en ISO-8859-1. Las claves iTunes de `ilst` llevan prefijo de copyright (`0xA9` + `nam`); US-ASCII las corrompe en silencio y eso rompería la purga de metadata, que es el producto. Cubierto por un test. |
| **`mdat` nunca se desciende** | No está en `CONTAINER_TYPES` y su payload nunca se lee. Puede ser de varios gigabytes; cargarlo es la diferencia entre una herramienta que funciona y un `OutOfMemoryError` con un vídeo de 1 GB. Test dedicado con payload señuelo que es una cabecera válida. |
| **`size == 0` resuelve contra el contenedor, nunca contra el stream** | Errorneo, una caja `size==0` se traga a sus hermanos. Tiene test dedicado. El frame raíz necesita `source.exhausted()` explícito. |
| **Límite de profundidad 32** | Un archivo malicioso puede anidar contenedores sin fin y reventar la pila. Falla con `IsoBmffParseException`. |

## Progreso

### Work unit 0 — 2026-10-11

**Hecho:** `ISO-0.1` completo.

`ISO-0.2` **cerrado el 2026-10-14.** JDK 21 y Gradle 9.8.1 ya operaban; el Android SDK venía roto por un paquete AUR de 2018 cuyo `sdkmanager` no arranca sin `javax.xml/bind`, eliminado del JDK en Java 11. Resuelto instalando las command-line-tools oficiales del propio Android (cmdline-tools 22.0) en una devDependency local, apuntada desde `local.properties`, que Gradle lee y git ignora. **Sin tocar el PATH.** `just doctor` lo verifica y lo reporta como informativo, igual que antes.

### Work unit 1 — 2026-10-12 · `ISO-1.3` completada

**RED:** `compileTestKotlin FAILED` · `Unresolved reference 'IsoBmffBoxSequence'`. La primera corrida dio 2 errores del propio helper de test (una función de la clase exterior llamada dentro de `Buffer.apply` no resuelve el receptor); se corrigió y se volvió a correr hasta obtener un RED limpio: 22 errores de compilación, **los 22 derivados del símbolo ausente**, ninguno por otra causa.

**GREEN:** **47/47 `PASSED`** — las 37 de `ISO-1.1` + `ISO-1.2` siguen verdes, 10 nuevas (`RoundTrip` 4 · `Fixtures` 6).

**Brecha cerrada: `V3` contra un archivo real por primera vez.** Los tres MP4 de `data-iso/src/test/resources/generated/` se leen y se reescriben byte a byte con el parser propio: `moov-after-mdat.mp4` (4 070 B), `moov-metadata.mp4` (4 602 B) y `sei-h264-gps.mp4` (4 029 B). Hasta esta unidad solo se habían validado con exiftool y ffprobe. El test comprueba además que el primer box de nivel superior es `ftyp`, que `mdat` va antes que `moov`, y que el archivo se consume entero.

> ⚠️ **Límite honesto de esa aserción (señalado por la revisión nativa como `R3-003`).** El test avanza el cursor sumando los tamaños *declarados que devolvió el propio parser* y luego lee el tipo esperado en esos offsets acumulados. Ambas puntas de la igualdad salen de la misma fuente: eso detecta un `size` mal leído, pero **no ata los offsets absolutos** (tipo de `mdat` en 44, tipo de `moov` en 3149 en los dos primeros y 3215 en el tercero). Esos números se verificaron a mano con `grep -abo` al construir el test, **no** con una aserción. Untilar la aserción es deuda pendiente, no evidencia lograda.

**Tipos creados:** `IsoBmffBoxSequence` (`object`, `readAll` / `writeAll`, recorrido plano; cada caja se delega en `IsoBmffBox.read` / `IsoBmffBox.write`). La recursión en contenedores es trabajo de `ISO-1.4`, no de aquí.

**Riesgo residual y límites:**

| # | Observación |
|---|---|
| 1 | `readAll` materializa cada payload en memoria: solo para regiones acotadas (el payload de `moov`) o archivos pequeños, **nunca** para un `mdat` de gigabytes. La restricción D6 y el criterio de aceptación 8 siguen vigentes y sin cubrir por un test de memoria. |
| 2 | Los `.jpg` de la misma carpeta (`gps-ifd0.jpg`, `gps-ifd1-thumbnail.jpg`) **no** son ISO-BMFF: son entrada de la verificación `V1`. Este test no los toca. |
| 3 | La guarda que exige que el fixture exista (falla ruidosamente nombrando `./tools/generate-fixtures.sh`, sin `Assumptions` ni `@Disabled`) **no se ejercitó de forma observable**: los fixtures estaban presentes en disco durante la corrida. Su ruta de fallo no se verificó. |
| 4 | `ktlintCheck` y `detekt` **no existen** en este build (`Task 'ktlintCheck' not found in root project 'MetaExorcist' and its subprojects`). No se añadieron los plugins: quedan fuera de la superficie autorizada de esta unidad. |

**Revisión nativa (RDD):** `gentle-ai review assess` con el árbol sucio devuelve riesgo `high` por `unassessable` —los archivos sin seguimiento exigen declaración explícita—, así que el orden correcto es **commitear antes de revisar**. Con el commit `2b6e12c` ya hecho y `--base-ref 16593cb --committed-only` (el commit padre), el candidato quedó acotado a esta unidad de trabajo y no a la rama entera. Lineage `review-712012b0e7654187`, riesgo `medium`, una sola lente (`review-reliability`): **APROBADA, 0 bloqueos**, y el acknowledgement quemó la autoridad (`gentle-ai.review-acknowledged/v1`, `authority: burned`).

**Deuda que dejó la lente** — los seis hallazgos son informativos y el propio recibo dice que **nunca** deben usarse para re-revisar este candidato:

| ID | Sev | Qué queda pendiente |
|---|---|---|
| `R3-001` | WARNING | ✅ **Cerrado 2026-10-14** — `SyntheticFixtures` resuelve el directorio desde una system property que Gradle declara, con `inputs.dir` para que la tarea se re-ejecute cuando cambian. Verificado corriendo la suite desde `/` con los fixtures ausentes: rojo con el mensaje correcto. | Los 6 casos de fixture no son herméticos: resuelven la ruta con `File` relativo, o sea que dependen del cwd del JVM de test, y los fixtures no están en el manifiesto del candidato. Un checkout sin `./tools/generate-fixtures.sh` se pondría rojo por una razón ambiental. Anclaje por classpath pendiente. |
| `R3-002` | WARNING | El KDoc anuncia dos throws y solo se ejercita la cabecera truncada. Falta un caso con un `size` declarado mayor que los bytes restantes: una regresión ahí pasaría verde. |
| `R3-003` | WARNING | ✅ **Cerrado 2026-10-14** — `IsoBmffFindingsTest` ata el offset del TIPO de cada caja de nivel superior por literal, medido con `grep -abo`, con mensaje que distingue deriva de toolchain de bug del parser. **Riesgo y reglas:** `qa-and-ci.md` §Riesgo registrado. |
| `R3-004` | SUGGESTION | ✅ **Cerrado 2026-10-14** — `IsoBmffBoxSequence.readAll` toma `boundedBy`, y con alcance conocido una caja de `size == 0` se rechaza nombrándola en vez de tragarse a los hermanos. Los dos llamadores que conocen el alcance lo pasan. |
| `R3-005` | SUGGESTION | ✅ **Cerrado 2026-10-14** — el builder escribe las tres formas y hay una corrida que las mezcla, con round-trip byte a byte. `size == 1` vale para cualquier tamaño, así que la variante `largesize` se prueba sin reservar 4 GB. |
| `R3-006` | SUGGESTION | El loop de offsets copia 4 bytes sin acotar el cursor: un `size` desbordado sale como excepción opaca en vez del fallo etiquetado que el código construye a su alrededor. |

### Work unit 1 — 2026-10-11 · `ISO-1.2` completada

**RED:** `compileTestKotlin FAILED` · `Unresolved reference 'IsoBmffTreeReader'` · `Unresolved reference 'IsoBmffBoxNode'` · `Unresolved reference 'IsoBmffHeader'`

**GREEN:** **37/37 `PASSED`** — las 21 de ISO-1.1 siguen verdes, 16 nuevas (`Containers` 3 · `DepthLimit` 2 · `MalformedInput` 6 · `TopLevel` 5).

**Spot check del padre:** `:data-iso:test --rerun-tasks` → 37 PASSED, 0 FAILED · cero imports de Android · superficie tocada = 4 archivos nuevos + 1 modificado, todos autorizados.

**Tipos creados:**

| Tipo | Qué posee |
|---|---|
| `IsoBmffTreeReader` | Pila explícita de contenedores abiertos, `CONTAINER_TYPES` (16 tipos), `DEFAULT_MAX_DEPTH = 32`. `walk(): Iterator<IsoBmffBoxNode>` |
| `IsoBmffBoxNode` | Identidad y posición de una caja. **Nunca contiene payload.** |
| `IsoBmffHeader` (internal) | Decodificado previo al payload. Fuente única de verdad del formato de cabecera |
| `Frame` / `Walk` (privados) | Contenedor abierto · iterador explícito, una caja por llamada |

**Bug latente corregido:** `IsoBmffBox.read` delegaba en `IsoBmffHeader` para que los dos lectores no divergan sobre `largesize` y `uuid`. Al hacerlo apareció un hueco heredado de ISO-1.1: la validación `declaredSize >= headerSize` se omitía cuando `size == 0`, así que una caja `uuid` o `largesize` con tamaño cero dentro de un contenedor corto resolvía a un payload **negativo** y se tragaba en silencio. Ahora `headerSize > remaining` se comprueba aparte. API pública intacta.

**Riesgo residual declarado por el writer (aceptado):** todo se validó contra fixtures sintetizados, **no contra un MP4 real**. La primera prueba con un archivo real debe ser `ISO-0.3` (fixtures) + `V3`/`V2`. Un contenedor top-level con `size == 0` se trata como no acotado, correcto para `mdat` pero sin test dedicado.

### Work unit 1 — 2026-10-11 · `ISO-1.1` completada

**Evidencia TDD (RED → GREEN, verificada por el padre en el worktree):**

| Fase | Observado |
|---|---|
| RED | `compileTestKotlin FAILED` — `Unresolved reference 'IsoBmffBox'` en 30 sitios, `Unresolved reference 'IsoBmffParseException'` |
| GREEN | 21/21 `PASSED`, incluyendo `round trips the size zero form`, `round trips the 64-bit largesize form`, `round trips the uuid variant`, `round trips a copyright-prefixed ilst type` |
| Build | `:data-iso:build` verde con `--rerun-tasks` (sin caché) |
| JVM | `Launcher JVM: 21.0.12.1` · `.class` major version 61 = Java 17 |

**Desviaciones de la política TDD (reportadas por el writer, aceptadas):**

| # | Desviación | Veredicto |
|---|---|---|
| 1 | El test de `©nam` se escribió en GREEN, no en RED | Aceptado. Nació de una decisión de diseño tomada durante la implementación, no de coberturabergada. El resto de los tests sí tuvo RED. |
| 2 | La primera corrida de RED tenía 2 errores del propio helper de test, no del símbolo faltante | Aceptado. Se corrigieron y se re-correjo hasta obtener un RED limpio de símbolo ausente. |
| 3 | `testRuntimeOnly(junit-platform-launcher)` añadido | Necesario. Gradle 9 ya no inyecta el launcher; sin él el executor muere con `TestFrameworkNotAvailableException`. |
| 4 | `import java.io.EOFException` en el parser | Aceptado. `okio.BufferedSource.readByteArray(Long)` lanza `EOFException` en lectura corta; es el hook correcto para convertir truncamiento en error de parseo. No es un camino de E/S por `java.io`. |

**Hallazgo no obvio registrado:** el `type` de una caja debe decodificarse en **ISO-8859-1**, no US-ASCII. Las claves iTunes de `ilst` llevan prefijo `0xA9` (`©`); US-ASCII lo degrada a `?` de forma irreversible, y eso habría roto la purga de metadata — el objetivo entero del producto. El bug sería silencioso y aparecería solo en archivos reales de iPhone.

**Verificación del padre (spot check, no(reportada por el writer):**
build limpio con `--rerun-tasks` → exit 0 · cero referencias a `android.` · único import de `java.io` es `EOFException`, justificado · `git status` solo muestra archivos de la superficie autorizada.

```
DETECTADO EN EL ENTORNO — verificado contra pacman, 2026-10-11
  Host: CachyOS · repos cachyos-znver4 + cachyos-extra-znver4 + extra
  AUR helper: yay (no paru)

  JDK 27            INSTALADO   -> necesitamos 21 (AGP 9.4 no testeo 27)
  Gradle            AUSENTE     -> extra/gradle 9.8.1 disponible
  Android SDK       AUSENTE     -> NO existe en los repos de CachyOS
  exiftool          PRESENTE    -> 13.55 en /usr/bin/vendor_perl/exiftool
                                    NO esta enlazado como `exiftool`
  ffmpeg / ffprobe  PRESENTES   -> suficiente para el fixture de V2
  podman            PRESENTE    -> C1 conforme
  fd / rg / git     PRESENTES
  ktlint / detekt   ausentes    -> se resuelven como plugin Gradle en contenedor
  CodeGraph         .codegraph/ existe pero el INDICE ESTA VACIO

  -- Instalacion (la ejecuta el owner, nunca el agente) --------------------

  # 1. JDK 21 - el JVM del build. Variante znver4 optimizada, no la de extra.
  sudo pacman -S jdk21-openjdk
  # ! CachyOS no trae archlinux-java: no existe `archlinux-java set`.
  #   JAVA_HOME hay que fijarlo a mano (abajo).

  # 2. Gradle - solo para generar el wrapper una vez.
  sudo pacman -S gradle
  gradle wrapper --gradle-version 9.8.1
  # Despues el wrapper baja su propio Gradle; el del sistema es prescindible.

  # 3. Android SDK - no esta en los repos, hay que bajarlo de Google.
  mkdir -p ~/Android/Sdk/cmdline-tools
  # Descargar commandlinetools-linux-*_latest.zip desde
  #   https://developer.android.com/studio#command-tools
  unzip commandlinetools-linux-*_latest.zip -d /tmp/clt
  mv /tmp/clt/cmdline-tools ~/Android/Sdk/cmdline-tools/latest
  export ANDROID_HOME=$HOME/Android/Sdk
  yes | ~/Android/Sdk/cmdline-tools/latest/bin/sdkmanager --licenses
  ~/Android/Sdk/cmdline-tools/latest/bin/sdkmanager \
      "platform-tools" \
      "platforms;android-36" \
      "build-tools;36.0.0"

  # 4. exiftool - YA INSTALADO. Solo falta exponerlo en el PATH.
  sudo ln -s /usr/bin/vendor_perl/exiftool /usr/local/bin/exiftool

  -- Entorno (Nushell -> ~/.config/nushell/config.nu) ----------------------

  $env.JAVA_HOME = "/usr/lib/jvm/java-21-openjdk"
  $env.ANDROID_HOME = ($nu.home-path | path join "Android" "Sdk")
  $env.PATH = ($env.PATH | prepend ($env.ANDROID_HOME | path join "platform-tools"))

  ! AGP corre en el JVM que lanza Gradle. Con JDK 27 como default hay que
    garantizar que JAVA_HOME apunte a 21 al invocar ./gradlew.
    Verificacion de humo: `./gradlew --version` debe reportar JVM 21.
```

### Work unit 1 — 2026-10-12 · `ISO-1.4` completada

> El intento de delegar esta unidad a un subagente fue **denegado por permisos** (`permission.rejected: subagent`). Se ejecutó en línea en el worktree del padre; el RED y el GREEN los observó el propio padre, no un reporte de terceros.

**RED:** `compileTestKotlin FAILED` · `Unresolved reference 'IsoBmffMoovSanitizer'` × 11, más dos errores **propios del test**: `regionMatches` no existe en `ByteArray`, y `HEADER_SIZE + payload.size` es `Int` donde `size` es `Long`. Los tres se corrigieron antes de escribir la implementación. Ninguno de los 11 errores era de otro tipo que el símbolo ausente.

**GREEN:** **67/67 `PASSED`** — las 47 de `ISO-1.1`–`ISO-1.3` siguen verdes, 20 nuevas (`Removal` 5 · `Timestamps` 12 · `Fixtures` 4, nueve de ellas parametrizadas).

**El layout de tiempos se VERIFICÓ contra archivo real antes de escribir una línea.** Se parseó `moov-metadata.mp4` por offset absoluto: `mvhd` en 3153, `version = 0`, y los bytes 4..20 de su payload leen `00 00 00 00 00 00 00 00 00 00 03 e8 00 00 03 e8` — creation y modification en cero, seguidas de un `timescale` de 1000 que la duración del propio fixture confirma. Eso fija la fila de version 0 de la tabla del KDoc con evidencia, no con memoria.

> ⚠️ **La fila de version 1 NO está verificada.** Sale de la especificación y **ningún fixture del repo la tiene**: el generador corre con `-bitexact`. Se implementó con la misma regla uniforme (ancho 8) y hay test, pero ese test codifica una premisa, no una evidencia. Queda como supuesto declarado.

**El fixture no puede demostrar el borrado de tiempos**, porque `-bitexact` ya deja `creation_time` y `modification_time` en cero. Entonces el cero de tiempos se probó con cajas de cabecera **construidas a mano** con valores conocidos (`0x11223344` y `0x55667788`) en anchos 4 y 8, para `mvhd`, `tkhd` y `mdhd`. La eliminación de cajas sí se probó contra archivo real.

**Comportamiento sobre fixture real:**

| Fixture | `moov` antes | Qué se elimina | Resultado |
|---|---|---|---|
| `moov-metadata.mp4` | 1 457 B | `meta` (346 B) + `udta` (354 B) | **700 B más pequeño**; la clave iTunes de GPS `©xyz` (`0xA9 78 79 7A`) no aparece en el payload resultante; `timescale` intacto en 1000 |
| `moov-after-mdat.mp4` | 925 B | `udta` (168 B) | más pequeño, `udta` ausente a cualquier profundidad |

Los tests comprueban además que el fixture **sin sanear** todavía contiene las cajas, para que la aserción no pueda pasar en vacío.

**Tipos creados:** `IsoBmffMoovSanitizer` (`object`, una sola función pública `sanitize(moov): IsoBmffBox`). Eliminación y cero de tiempos **por profundidad**, no por ruta. La recursión solo entra por `IsoBmffTreeReader.CONTAINER_TYPES`, así que `mdat` es estructuralmente inalcanzable desde aquí.

**Rechazos** — todos `IsoBmffParseException` nombrando la caja culpable: hijo con `size == 0` dentro de `moov`, `version > 1`, payload más corto que lo que su versión exige, y payload vacío. El primero es exactamente `R3-004` de la revisión de `ISO-1.3`, resuelto donde de verdad muerde.

**Límites y riesgos:**

| # | Observación |
|---|---|
| 1 | **El resultado es deliberadamente más pequeño, y eso por sí solo no lo hace seguro.** Reinsertarlo en un archivo cuyo `mdat` viene **después** de `moov` desliza todos los bytes siguientes y deja `stco`/`co64` apuntando a muestras equivocadas: corrupción silenciosa, sin error de ningún decoder que se fíe de su índice. El relleno con `free` que lo corrige es `ISO-1.5`. Este objeto no ensambla archivos. |
| 2 | La fila de version 1 de la tabla de tiempos es un supuesto de especificación, sin fixture que la respalde. |
| 3 | `moov` se sostiene entero en memoria: es la región acotada que permiten D6 y el criterio de aceptación 8. `mdat` nunca se lee. |
| 4 | La rama que preserva la forma de cabecera `largesize` al reemitir una caja **no tiene test**: ningún contenedor real usa esa forma. Existe para no cambiar la forma del cable de una caja que nadie pidió cambiar. |

### Work unit 1 — 2026-10-12 · `ISO-1.5` completada

**RED:** `compileTestKotlin FAILED` · `Unresolved reference 'IsoBmffMoovPadder'` × 11. Cero errores propios: los 11 derivan del símbolo ausente.

**GREEN:** **80/80 `PASSED`** — las 67 previas siguen verdes, 13 nuevas (`Padding` 9 · `ChunkOffsets` 4, cuatro de ellas parametrizadas).

**Estructura real verificada antes de escribir una línea.** `moov-after-mdat.mp4` parseado por offset absoluto: `mdat` en 40 (3 105 B), `moov` en 3145 (925 B), `stco` en 3882 (20 B) dentro de `moov/trak/mdia/minf/stbl`, y `moov/udta` en 3902 (168 B) **que contiene un `meta` anidado** de 160 B. Ese anidamiento importa: el sanitizador quita `udta` entero y el `meta` que lleva dentro desaparece con él, sin que ninguna regla tenga que saber que existe.

**Qué hace:** devuelve `moov` con exactamente la longitud con la que llegó, añadiendo **una** caja `free` como última hija que ocupa el déficit completo (168 B = cabecera de 8 + payload de 160).

**Por qué `free` y no aritmética delta.** Reescribir `stco` con los offsets corregidos también funcionaría, pero obliga a reescribir la tabla de offsets, y un error ahí corrompe los **medios**, no solo los metadatos. `free` es la forma que el propio formato reserva para "estos bytes no significan nada", y deja **todos los demás bytes del archivo exactamente donde estaban**.

**Sobre el fixture real:** el payload de `stco` es byte a byte idéntico antes y después del relleno; `moov` recupera sus 925 B exactos; no quedan `udta` ni `meta` a ninguna profundidad; y el `moov` rellenado se relee como una secuencia de cajas normal.

**Rechazos:** déficit de 1 a 7 bytes (una caja `free` necesita su propia cabecera de 8 B), `moov` saneado **más largo** que el original (imposible si de verdad es un saneo: quitar cajas y zerar tiempos solo encoge), y `moov` con `largesize` de 64 bits (supondría más de 4 GB, que este diseño no sostiene en memoria).

**Límites y riesgos:**

| # | Observación |
|---|---|
| 1 | **Todavía no existe un archivo MP4 de salida.** Sanear, rellenar y reemitir `moov` son operaciones sobre cajas en memoria. Nadie copia `mdat` hacia un archivo nuevo ni produce un MP4 limpio de punta a punta. Los criterios de aceptación 5 y 6 se han probado **a nivel de `moov`**, no sobre un archivo. |
| 2 | Por eso nace `ISO-1.5b`. Ensamblar el archivo es lo que convierte "el parser acierta" en "la herramienta funciona", y es lo que falta antes de poder afirmar nada sobre reproducción. |
| 3 | La rama que rechaza `moov` con `largesize` **no tiene test**: el caso es inalcanzable en la práctica, y el rechazo existe para no emitir una cabecera que no sobreviviría el round trip. |

### Work unit 1 — 2026-10-12 · `ISO-1.5b` completada — PRIMER ARCHIVO LIMPIO PRODUCIDO

**RED:** `compileTestKotlin FAILED` · `Unresolved reference 'IsoBmffFileSanitizer'`. Después dos errores míos: `peek.request` y `peek.readByteArray` de okio toman `Long` y no `Int`, y un `skip()` mal encadenado en el test que devolvía `Long` en lugar del source.

**GREEN:** **90/90 `PASSED`** — las 80 previas siguen verdes, 10 nuevas.

**Qué hace:** recorre las cajas de nivel superior y copia **todo verbatim** salvo `moov`, que se sanea y se rellena. Copiar verbatim en vez de decodificar y reemitir preserva también la forma de la cabecera, incluido el `largesize` de 64 bits que usa un `mdat` grande.

**`mdat` se copia en bloques de 64 KiB, nunca materializado.** Con fixtures de 4 KB el atajo de leer el archivo entero pasaría sin quejarse; con un vídeo de 1 GB sería un `OutOfMemoryError`. Hay un test con un `mdat` de 200 KB para que la copia tenga que dar varias vueltas al búfer.

**El invariante, probado en los DOS órdenes.** `moov` antes de `mdat` y `mdat` antes de `moov` dan el mismo resultado, porque el relleno devuelve a `moov` su longitud exacta. Hay un test dedicado al caso `moov`-primero: es el que importa, porque sin relleno ese orden corrompería silenciosamente.

**Verificación end-to-end con herramientas externas — el primer archivo limpio de verdad.** Se generaron los tres MP4 saneados y se juzgaron con `ffprobe`, `ffmpeg` y `exiftool`, que están instalados en la máquina:

| Comprobación | Resultado |
|---|---|
| `ffprobe` sobre el saneado | `h264`, 160×120, `nb_frames=5`, `duration=1.000000` — idéntico al original |
| `ffmpeg -f null -` (decodifica todo) | **exit 0, cero errores** en los tres |
| **md5 de los frames decodificados** | `d9d4abaf…` en original **y** en saneado, en los tres → **el medio no cambió ni un bit** |
| `exiftool -Make -Model` | original `MetaExorcist / FixtureCam X1` → **saneado vacío** |
| clave iTunes `©xyz` (`0xA9 78 79 7A`) | original **2 apariciones** → **saneado 0** |
| Tamaño del archivo | idéntico byte a byte: 4 070 / 4 602 / 4 029 |

**⚠️ LIMITACIÓN QUE DEBE QUEDAR ESCRITA: el GPS dentro de un SEI de `mdat` SOBREVIVE a esta herramienta.** En `sei-h264-gps.mp4` la cadena `GPGGA` aparece **1 vez en el original y 1 vez en el saneado**. No es un fallo del ensamblador: `mdat` se copia verbatim *a propósito*, porque tocar el medio es justo lo que esta herramienta no debe hacer. Pero significa que hoy la herramienta **no borra el GPS de un MP4 que lo lleva dentro de un NAL SEI**, y eso es un agujero real del producto, no una nota al pie. Se cierra con `ISO-1.9` (cirugía SEI + recálculo de `stsz`/`stz2`), que es por eso el siguiente paso y no `ISO-1.6`.

**Límites y riesgos:**

| # | Observación |
|---|---|
| 1 | `sink` recibe bytes según se producen: un fallo a mitad deja un archivo parcial. El KDoc dice que hay que escribir a temporal y mover. No hay aún una API de archivo con semántica atómica. |
| 2 | Un archivo sin `moov` se copia byte a byte. Es correcto y no un atajo: un MP4 solo-`mdat` no tiene nada que limpiar aquí. Pero significa que un fMP4, cuyo metadata vive en `moof`, pasa intacto. |
| 3 | La rama de `largesize` en `peekShape` no tiene test: ningún fixture usa `size == 1`. Existe para que un `mdat` grande con cabecera de 64 bits se copie correctamente en vez de truncarse. |

### Work unit 1 — 2026-10-12 · `ISO-1.4b` completada — hueco encontrado por mat2

**Cómo apareció el defecto.** `mat2 -s` sobre nuestra salida de `ISO-1.5b` reportó `CompressorName: Lavc libx264`, campo que mat2 sí borra y nosotros no. No lo hunted deliberadamente: salió de comparar el campo a campo la salida de dos implementaciones independientes.

**Descriptor verificado contra archivo real antes de escribir código.** `moov/trak/mdia/minf/stbl/stsd` → SampleEntry `avc1`, payload decodificado campo a campo:

| offset de payload | campo | valor leído |
|---|---|---|
| 0..5 | `reserved[6]` | `00 00 00 00 00 00` |
| 6..7 | `data_reference_index` | 1 |
| 8..23 | `pre_defined`, `reserved`, `pre_defined[3]` | ceros |
| 24..25 | `width` | **160** |
| 26..27 | `height` | **120** |
| 28..35 | `horiz`/`vert`resolution | `0x00480000` |
| 36..39 | `reserved` | ceros |
| 40..41 | `frame_count` | 1 |
| **42..73** | **`compressorname[32]`** | `0c` + `"Lavc libx264"` + relleno cero |

**Eso es verificación y no ajuste:** el layout predice `width` 160 y `height` 120, y `ffprobe` reporta 160×120 de forma independiente. Además `mat2` borra los 32 bytes **enteros** (longitud 0 y cadena vacía), que es exactamente el comportamiento implementado.

**Por qué la lista de tipos es cerrada — y esto es lo importante.** `AudioSampleEntry` **no tiene `compressorname`**: sus campos fijos terminan en el byte 20 del payload y todo lo posterior son cajas de extensión. Poner ceros en los bytes 42..73 de una entrada `mp4a` caería dentro de `esds` y destruiría la configuración de audio. Por eso solo se intervene sobre una lista explícita de SampleEntries visuales (`avc1`/`avc2`/`avc3`/`avc4`, `mp4v`, `hev1`/`hvc1`/`hvm1`, `vp08`/`vp09`/`av01`/`av1f`, `dvav`/`dva1`/`dvh1`/`dvhe`, `mvc1`/`mvc2`/`encv`). Un tipo no clasificado se deja intacto, así que **el modo de fallo de una lista incompleta es "no limpiamos un campo", nunca "corrompemos el archivo"**. Hay dos tests que fijan exactamente eso: una entrada `mp4a` y una entrada de tipo desconocido quedan byte a byte iguales.

**RED:** contaminated al principio por un error mío — construí el SampleEntry con campos de 4 bytes donde el spec tiene de 2 (`data_reference_index`, `width`, `height`, `frame_count`), así que la entrada quedó desalineada y los fallos no significaban nada. Corregido el helper, el RED quedó limpio: `array contents differ at index [0], expected: <0> but was: <12>`, donde 12 es el byte de longitud Pascal de `"Lavc libx264"` — es decir, el test encuentra el campo exacto y lo ve sin borrar.

**GREEN:** **96/96 `PASSED`** (90 previas + 6 nuevas).

**Veredicto externo sobre los cuatro archivos:**

| archivo | `CompressorName` | frames decodificados | decode | dimensiones | `stco` |
|---|---|---|---|---|---|
| `moov-metadata.mp4` | **0** | `d9d4abafedbd` = original | exit 0 | 160×120 | idéntico |
| `moov-after-mdat.mp4` | **0** | `d9d4abafedbd` = original | exit 0 | 160×120 | idéntico |
| `sei-h264-gps.mp4` | **0** | `d9d4abafedbd` = original | exit 0 | 160×120 | idéntico |
| `moov-first.mp4` (`moov` antes de `mdat`) | **0** | `d9d4abafedbd` = original | exit 0 | 160×120 | idéntico |

Las dimensiones 160×120 son la prueba de que la SampleEntry no se dañó: los campos que quedan **después** de `compressorname` se leen igual que antes. Filtrando de `mat2 -s` los campos estructurales que el formato exige (`MajorBrand`, `TimeScale`, `TrackID`, dimensiones, resolución…), **no queda ningún campo identificativo en nuestra salida**.

**Límites y riesgos:**

| # | Observación |
|---|---|
| 1 | La lista de tipos visuales es una decisión de diseño, no un exhaustivo. Un códec de video poco común quedará sin limpiar. Preferido a lo contrario: adivinar el offset sobre un tipo no clasificado rompe audio. |
| 2 | No hay fixture con audio en el repo, así que el test de "no tocar `mp4a`" usa una SampleEntry construida a mano. La protección existe y está probada, pero contra un archivo real queda pendiente. |
| 3 | Sigue en pie el hueco de `ISO-1.9`: el GPS dentro de un SEI de `mdat` sobrevive, porque `mdat` se copia verbatim a propósito. `mat2` es ciego a eso y no puede servir de oráculo ahí. |


### Un hueco encontrado al traducir `SECURITY.md` (2026-12-11)

La política de seguridad decía, en modo de decisión registrada: «Contenedores DRM (`cenc`, `piff`,
`sinf`) se rechazan explícitamente». **Eso no es verdad: en el código no hay ningún rechazo de DRM**
—`sinf` sólo aparece en `IsoBmffTreeReader.CONTAINER_TYPES`, como estructura HEIF—. Y lo que el motor
hace es lo contrario: `IsoBmffMoovSanitizer.REMOVED_TYPES` quita `meta` y `udta` **a cualquier
profundidad**, así que el `udta` que algunos DRM usan para guardar sus parámetros **se va**.

O sea: un fichero protegido con DRM puede salir de MetaExorcist sin reproducirse, y la política
prometía lo contrario.

**Lo que se ha hecho en esta unidad**: la traducción dice la verdad —«los contenedores DRM **no** se
rechazan todavía; es un hueco conocido, no una decisión»— en vez de prometer un rechazo que no existe.

**Lo que queda**: decidir si el motor debe **rechazar** los ficheros con DRM en lugar de sanearlos
(es un rechazo, no una limpieza: quitar la información de protección rompe la reproducción y puede
tener consecuencias legales), y si es así, **cuál** es el marcador fiable —`cenc`, `pssh`, `sinf`—,
porque `sinf` aparece además en HEIF ✗. **No se ha implementado nada**: es un cambio de
comportamiento que necesita su propia unidad y su decisión.


## Próximo paso

**Este motor está terminado como motor. Lo que sigue ya no es motor: es cerrar una vertical.**
El plan está en [`core-and-app.md`](./core-and-app.md) y manda sobre el orden de todo lo demás.

1. `ISO-0.2` — **cerrada 2026-10-14**. El SDK venía roto por un paquete AUR de 2018 sin
   `javax.xml/bind`; resuelto con las command-line-tools oficiales como devDependency local apuntada
   desde `local.properties`, **sin tocar el PATH**. `just doctor` lo verifica y lo sigue tratando
   como informativo, porque `:data-iso` es JVM puro y corre entero sin él.
2. `ISO-1.3` a `ISO-1.5b` — completadas el 2026-10-12. El motor produce un MP4 limpio con el medio
   **bit a bit idéntico**, verificado con `ffmpeg`, `ffprobe` y `exiftool`.
3. `ISO-1.9` — **no se cablea**, y es una decisión con evidencia. Ninguna cámara de consumo escribe
   GPS en un SEI de H.264: Android lo pone en `moov/udta/©xyz` e iPhone en átomos de info oculta,
   los dos **ya quitados desde ISO-1.4**. El fixture hubo que inyectarlo a mano con el bitstream
   filter `h264_metadata` de ffmpeg, y exiftool 13.55 tampoco lo lee. El parser de mensajes está
   escrito y probado (`IsoBmffSeiSanitizer`, 14 tests) por si algún día aparece un encoder de verdad.
4. `ISO-1.6` (fMP4) — **descartado por ahora**, contra lo que decía este registro. Medido sobre un
   fichero fragmentado real: no existen `stsz`, `stco`, `co64` ni `stsc`. Los offsets viven en
   `tfhd`/`trun` dentro de cada `traf`, repartidos por varios `moof`, y no hay `moov` que rellenar
   para preservar la geometría. **No es el mismo motor sobre más cajas: es otro problema.**
5. Lo siguiente, en orden: **módulo `:app` con SAF y cero permisos** → `TELEM` (telemetría, el único
   sitio donde somos superiores) → `ISO-1.7` (HEIC). La fachada de formato y la escritura atómica
   están hechas desde el 2026-10-14 (`N1`–`N3`, `V1`), y la mitad JPEG con parser propio desde el
   2026-12-09 (`J1`–`J3`).

## Justificación de cambios aceptados

Ninguno aún. Este documento es el primer write.

### Work unit 0 — 2026-10-12 · `ISO-0.3` completada

**Fixtures generados** en `data-iso/src/test/resources/generated/` (gitignored, verificado con `git check-ignore`):

| Fixture | Bytes | Para qué sirve |
|---|---|---|
| `gps-ifd0.jpg` | 11 262 | Baseline V1 — GPS en IFD0, Orientation 6, sin IFD1 |
| `gps-ifd1-thumbnail.jpg` | 14 800 | **V1 — IFD1 es un contenedor de metadata autónomo** |
| `sei-h264-gps.mp4` | 4 029 | V2 — NAL SEI real con GPGGA dentro de `mdat` |
| `moov-metadata.mp4` | 4 602 | `moov/meta` con `©xyz` GPS + `moov/udta` |
| `moov-after-mdat.mp4` | 4 070 | Layout de cámara real: `moov` después de `mdat` |

**Resultado: B9 CONFIRMADO.** El thumbnail de IFD1 lleva su propio GPS IFD (París), su Make/Model y su Orientation. El outer lleva coordenadas distintas (CDMX) a propósito, para que tras limpiar IFD0 cualquier remanente solo pueda venir de IFD1.

**Resultado: V2 construido.** ffmpeg 9.0.2 **no tiene** bsf `sei`. El camino real es `h264_metadata=sei_user_data`, que exige un UUID de exactamente 32 dígitos hex seguidos de `+`, con cada coma del payload escapada como `\,`. Ni comillas simples ni `\:` funcionan.

**Auto-verificación:** el script verifica cada fixture y sale con código 1 si algo no cuadra. Se comprobó con una prueba negativa: quitar el `-bsf:v` produce `[FAIL] SEI payload located in file`.

**Determinismo:** dos corridas consecutivas dan md5 idéntico, incluso ejecutando desde `/tmp`. Se logra con `-fflags +bitexact -flags:v +bitexact -bitexact`, que además pone `creation_time` en 0 en `mvhd`/`tkhd`/`mdhd`.

**Trampas descubiertas y documentadas en el script:**
- `ffprobe -v trace` usa dos convenciones de offset distintas: absoluta para boxes top-level, relativa al header del padre para anidados, y ninguna de las dos se sostiene bajo `moov > udta > meta`.
- Un `exit` de awk o grep dentro de un pipe bajo `set -o pipefail` mata al productor por SIGPIPE y hace que un helper reporte falsamente que falta un box.
- Promover `meta` a hijo directo de `moov` requiere cirugía de bytes y solo es seguro con `moov` después de `mdat`; con el orden inverso los `stco` quedan desalineados y el archivo se corrompe en silencio. El script aborta con `die` en esa variante.

**Pendiente por verificación cruzada:** los fixtures se validan con exiftool y ffprobe, **no** contra el parser propio de `:data-iso`. El primer test que los consuma debería ser el que cierra esa brecha.
