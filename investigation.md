# MetaExorcist — Informe de Investigación Técnica

> **Estado:** verificado contra fuentes primarias y formateado el 2026-10-10.
> **Origen:** Deep Research, a partir del brief ODD de `init.md` —hoy en `docs/historia/init.md`, **superado**: no lo sigas—.
> 📌 **Convenciones de ingeniería y decisiones del owner: [§ Registro de decisiones](#-registro-de-decisiones-del-owner).** Actualizado 2026-10-10.
> ⚠️ **9 afirmaciones del informe original resultaron incorrectas, desactualizadas o contradictorias.** Leé la [Revisión Crítica](#revisión-crítica) antes de ejecutar la Fase 1. Dos de ellas invalidan trabajo que el informe daba por hecho.
>
> ## Estado a 2026-12
>
> Este documento es un **registro de investigación con sus correcciones**, no una descripción del
> proyecto. Lo que aquí se escriba puede haber sido corregido más abajo, y casi todo lo ha sido: la
> Revisión Crítica de la primera parte es el ejemplo. Para el estado real del proyecto están
> [`README.md`](README.md) y [`odd/tasks/`](odd/tasks/).
>
> Lo que cambió desde el 2026-10-10 y que este documento no recogía:
>
> | Tema | Lo que decía aquí | Lo que es |
> |---|---|---|
> | Arquitectura | `:domain` / `:data` / `:ui`, FFmpeg por NDK, `ExifInterface` | Motor ISO-BMFF en Kotlin/JVM puro, `:data-iso` + `:core`, parser de Exif propio (decisión **D3b**) |
> | Toolchain | AGP 9.4.1, Gradle 9.6-9.8.1, Kotlin 2.4.20 | AGP 8.13.2, **Gradle 9.5.1**, Kotlin 2.4.21 — ver la matriz y `odd/tasks/app-blocker.md` |
> | `minSdk` | «ÚNICO ABIERTO» | **29**, decidido el 2026-10-14 |
> | IFD1 (B9) | «NO VERIFICADO» | **CONFIRMADO**: el thumbnail embebido lleva su propio GPS IFD. Ver arriba |
> | Licencia | Apache-2.0 | **The Unlicense**, con el fichero `UNLICENSE` en la raíz |
> | Distribución | `metaexorcist.com` | `github.com/Kat404/MetaExorcist`, **público** desde el 2026-12 |
> | CI | imagen Alpine | imagen **Arch**, y el gate **también** corre en GitHub Actions |
> | Lint | detekt y ktlint «NO aplicados» | aplicados en los dos módulos, con la misma configuración |
| B3/B4 Compose y Material 3 | «Kotlin + Compose Compiler plugin», Material 3 Expressive | No hay Compose ni Material en `:app` (solo `activity-ktx` y vistas Android); las filas B3/B4 son decisión registrada, no implementación actual |
| D5/D6 errores y progreso | `sealed SanitizationError` y `Flow<SanitizationProgress>` | `SanitizationException` sellado y texto de progreso; el modelo de D5/D6 no existe tal cual |
| E3/E5 harness de tests | Robolectric y Konsist | Sin Robolectric ni Konsist; tests JVM de app y verificación instrumentada pendiente en #21 |
| G3 idiomas | `values/` inglés + `values-es/` | Sin `res/values`; textos en español en `UserMessage`/`MainActivity` |
| F6 reporte | Tap-to-reveal | Decisión F6 tomada; el informe antes/después no está implementado |

---

## Revisión Crítica

### 🔴 B1 — `saveAttributes()` NO descarta ICC ni APP13 (la afirmación load-bearing es falsa)

**Afirmación original (H3.a):** *«la implementación estándar de androidx.exifinterface descarta o corrompe otros marcadores: APP2 (descarta perfiles de color ICC), APP13 (Photoshop IRB), y APP1 adicionales (ignora ExtendedXMP)».*

**Realidad:** `saveJpegAttributes()` recorre cada marcador y solo reescribe **dos**: el APP1 cuyo identificador es `"Exif\0\0"` y el APP1 del identificador XMP. **Todos los demás caen en `default: // Copy JPEG segment`**, que copia el segmento byte a byte.

| Consecuencia | Impacto |
|---|---|
| APP2 / ICC preservado | ✅ |
| APP13 / Photoshop IRB preservado | ✅ |
| APP0/JFIF, DQT, DHT, SOF, COM preservados | ✅ |
| Datos de píxel bit-exact (sin re-encode) | ✅ |
| ExtendedXMP preservado verbatim, **nunca parseado** | ⚠️ |

**Por qué importa:** la justificación del informe para escribir parsers propios de PNG y WebP **colapsa**. `saveAttributes()` sí sirve como stripper selectivo para JPEG, PNG y WebP.

**Caveat real y más estrecho:** si hacés `setAttribute(TAG_XMP, …)` sobre un archivo con ExtendedXMP, el XMP nuevo entra en el APP1 estándar mientras los bloques ExtendedXMP quedan **stale**. Los lectores que prefieren ExtendedXMP verán datos viejos. Solución: nunca escribir XMP, solo borrarlo.

**Fuente:** `androidx/exifinterface/media/ExifInterface.java`, rama `androidx-main`, función `saveJpegAttributes()`.

---

### 🔴 B2 — Matriz de escritura de `exifinterface` incorrecta; versión desactualizada

**Afirmación original (H3.c):** versión estable `1.3.7`; PNG «limitado / no soportado»; WebP «limitado / no soportado»; AVIF «no soportado».

**Realidad:** versión estable actual **1.4.2** (2025-12-03). Javadoc de la clase, textual:

> *Supported for reading: JPEG, PNG, WebP, HEIC (on API 28+), DNG, CR2, NEF, NRW, ARW, RW2, ORF, PEF, SRW, RAF, AVIF (on API 31+). **Supported for writing: JPEG, PNG, and WebP.***

| Formato | Lectura | Escritura (`saveAttributes()`) | Nota |
|---|---|---|---|
| JPEG | Sí | **Sí** | Reescribe solo APP1 Exif/XMP |
| PNG | Sí | **Sí** | Chunk `eXIf`; XMP en `iTXt` corregido en 1.4.0-beta01 |
| WebP | Sí | **Sí** | Chunk RIFF `EXIF`; corrupción >8191px corregida en 1.3.0 |
| HEIF/HEIC | Sí (API 28+) | **No** | Solo lectura |
| DNG/RAW | Sí | **No** | Solo lectura |
| AVIF | Sí (API 31+) | **No** | Soporte añadido en 1.4.0-alpha01 |

`saveAttributes()` lanza `IOException` para cualquier formato fuera de JPEG/PNG/WebP.

**Por qué importa:** el motor unificado ISO-BMFF para HEIC **sigue siendo necesario** (HEIC no se puede escribir con ExifInterface), pero por el motivo correcto: *falta soporte de escritura*, no porque ExifInterface corrompa datos. Los parsers propios de PNG y WebP **se cancelan**.

---

### 🔴 B3 — F-Droid NO rechaza binarios precompilados; SÍ soporta NDK (mi brief contaminó la investigación)

**Afirmación original (H5.b):** *«fdroiddata rechaza cualquier repositorio Git que contenga librerías nativas .so precompiladas»* y *«se prohíbe rotundamente incluir archivos .so, .jar o .aar precompilados»*.

**Realidad — ambas partes falsas:**

| Claim | Realidad |
|---|---|
| Prohíbe `.jar`/`.aar` | ❌ Falso. *«All binary dependencies including JAR files must originate either from source compilation or Debian repository downloads.»* Maven Central, Google Maven, OSS Sonatype, JitPack y Clojars están explícitamente autorizados. |
| Prohíbe `.so` | ❌ Falso. La regla real es de **licencia/procedencia**, no de extensión. `fdroid build` escanea el árbol y usa `scanignore`/`scandelete` para excluir binarios. Un `.so` de fuente confiable se acepta; uno propietario o no-libre se rechaza. |
| No soporta NDK | ❌ Falso. Campos de metadata `ndk: <version>` (*«NDK r10e or later is supported»*) y `buildjni: yes\|<dirs>`. Precedente vivo: `org.scrib.transcriber` compilando con NDK 27.2 en `monitor.f-droid.org`. |

**Autocrítica:** este error lo sembré yo. Mi brief (H5.b) afirmó que F-Droid rechazaría binarios, así que la investigación confirmó mi premisa en vez de verificarla. **F-Droid no es un bloqueo para FFmpeg+NDK.** Los bloqueos reales son otros: obligaciones de relicenciamiento LGPL-2.1 §6 al enlazar estáticamente dentro del APK, y tiempo de build.

**Conclusión revisada de H5:** eliminar FFmpeg sigue siendo la decisión correcta, pero por **licencia + complejidad + tamaño**, no por F-Droid.

---

### 🔴 B4 — El filtro de FFmpeg citado es el equivocado, y falta `stsz` en el diseño

**Afirmación original (H1.b):** *«`-map_metadata -1` con `-c copy` no elimina SEI… salvo que se invoque `-bsf:v h264_metadata=delete_filler=1`»*.

`h264_metadata` con `delete_filler` elimina **NAL units de tipo filler (tipo 12)**, no SEI (tipo 6). El bsf correcto es:

```
-bsf:v "filter_units=remove_types=6"          # H.264: elimina SEI
-bsf:v "filter_units=remove_types=39|40"      # HEVC: elimina PREFIX_SEI / SUFFIX_SEI
```

**Error más grave, no detectado por la investigación:** al eliminar NAL units SEI, **cambia el tamaño en bytes de la muestra**, y el informe **nunca menciona `stsz`/`stz2`** (Sample Size Box). Sin actualizar `stsz`, los reproductores leen longitudes erróneas y el vídeo se corrompe. `stco`/`co64` no basta.

**Y la conclusión del informe está al revés:** *«un analizador en Kotlin puro … superará en precisión a la ejecución por defecto de FFmpeg»*. Falso: FFmpeg por defecto **tampoco** elimina SEI. La paridad es paridad, no superioridad.

---

### 🟡 B5 — El informe se contradice sobre SEI, y sobreescribe `okio` en `domain/`

- **Contradicción:** la Fase 3 del plan ordenado dice *«Escáner de flujo de bits para identificar y mitigar cargas NAL SEI»*, pero H5.d dice que solo se **notifica al usuario** y no se limpia. No puede ser ambas. **Decisión requerida del owner** (ver [Open Questions](#f--open-questions-for-the-owner)).
- **Arquitectura:** H2.d recomienda usar `okio` *dentro del paquete `domain/`* por si mañana se migra a KMP. Eso mete E/S en la capa de dominio. **Okio va en `data/`**; el valor de KMP se conserva igual porque el parser binario no necesita nada del SDK.

---

### 🟡 B6 — EBML: descripción VINT corrupta y licencia de ebml4j mal caracterizada

- *«VINT con todos los bits de datos establecidos en 1 (byte `0xFF`)»* y *«manteniendo una máscara `0x01FFFFFFFFFFFFFF`»*: el VINT de tamaño desconocido es un patrón concreto, no un 0xFF genérico, y una máscara de 8 bytes no existe en ese formato. **Regla correcta:** conservar el ancho del campo de tamaño en bytes, limpiar los bits de valor, no tocar el bit marcador inicial.
- *«ebml4j es un proyecto descontinuado, distribuido bajo licencias restrictivas»*: **falso**, ebml4j es Apache-2.0. Último release anticuado (~2019), eso sí es real. La conclusión (parser propio) sigue siendo defendible; la justificación estaba mal.

---

### 🟡 B7 — Allowlist EXIF incompleta: ignora XMP por completo

La lista de H4.b es un buen allowlist por default, pero **omite las fugas reales**:

| Fuga omitida | Dónde |
|---|---|
| **XMP completo** | `exif:GPSLatitude`, `exif:GPSLongitude`, `tiff:Make/Model`, `photoshop:*` |
| `GPSAreaInformation`, `GPSDifferential` | GPS IFD — vector de fuga documentado |
| `ImageDescription`, `Artist`, `Copyright` | IFD0 |
| `SubSecTime*`, `GPSSpeed*`, `GPSImgDirection*`, `GPSSatellites` | GPS IFD |

**Decisión de diseño a añadir:** ¿se borra XMP wholesale o se filtra por clave? Borrar wholesale es más simple y no pierde nada útil para un usuario que va a compartir. **Recomendación: borrar el bloque XMP completo**, igual que EXIF.

---

### ⚠️ B8 — Material 3 Expressive: el informe va ~2 años atrasado

**Afirmación original (H6.b/H6.c):** *«material3 1.3.1 estable / 1.4.0-alpha», «los componentes avanzados requieren opt-in»*.

| Dato | Valor real (2026-10-10) |
|---|---|
| material3 estable actual | **1.4.0** (2025-09-24) |
| Última versión overall | **1.5.0-beta01** (2026-10-07) |
| Artefacto separado para Expressive | **No**, vive en `androidx.compose.material3:material3` |
| Ya **estables** (sin opt-in) | `MaterialExpressiveTheme`, `MotionScheme` (+`expressive()`/`standard()`), `ButtonGroup`, `FloatingToolbar`/`Horizontal`/`Vertical`, `SplitButtonLayout`, `expressiveLightColorScheme` |
| Still `@ExperimentalMaterial3ExpressiveApi` | `MaterialShapes`, `LoadingIndicator`/`ContainedLoadingIndicator`, helpers `RoundedPolygon.toPath/toShape`, `LoadingIndicator` de `PullToRefresh` |

Nota de la release 1.5.0-alpha19 (2026-05-06): *«Revert MaterialShapes and LoadingIndicator promotions to stable»* — fueron degradados a experimentales otra vez.

**Trampa operativa:** la línea 1.4.0-beta01 **removió** todas las APIs etiquetadas como expressive. Para usar Expressive estable hoy necesitás **1.5.0-beta01**, no el estable 1.4.0. F-Droid compila desde fuente con versiones pineadas, así que una beta es aceptable.

**Deprecación del resto de la matriz de H6.b:** AGP 8.6/8.7, Kotlin 2.0.20, Compose BOM 2024.09 y material3 1.3.1 están todos vencidos. Re-resolver contra las release notes actuales antes de escribir `libs.versions.toml`.

---

### ✅ B9 — CONFIRMADO: IFD1 es un contenedor de metadata autónomo

**Estado original:** plausible pero NO verificado. Es la única afirmación del informe que no podía darse por cierta sin un test empírico.

**Estado actual (2026-10-12): CONFIRMADO.** Fixture `gps-ifd1-thumbnail.jpg`, verificado extrayendo el thumbnail y corredores sobre el archivo extraído:

```
$E -b -ThumbnailImage gps-ifd1-thumbnail.jpg > thumb.jpg   # 3.573 bytes, JPEG válido
$E -s3 -n -GPSLatitude -GPSLongitude -Make -Model -Orientation thumb.jpg
  48.8566        ← París
  2.3522
  MetaExorcistInner
  IFD1-Leak
  6
```

El thumbnail embebido en IFD1 es **un contenedor de metadata completo y autónomo con su propio GPS IFD**, su propio IFD0, su propio Make/Model y su propio Orientation. No es un blob pasivo.

**Por qué el outer usa coordenadas distintas:** el JPEG exterior lleva `19.0760 / -99.4172` (CDMX) y el interior `48.8566 / 2.3522` (París). Así, tras limpiar IFD0, cualquier coordenada remanente solo puede provenir de IFD1. Sin esa separación el test no distingue "leak del thumbnail" de "fallo del stripper".

**Mecanismo:** `exiftool -ThumbnailImage<=archivo.jpg` incrusta el JPEG origen **verbatim**, con su bloque EXIF incluido.

**Verificación:** exiftool **no puede leer metadata dentro de un thumbnail**. Hay que extraerlo con `-b -ThumbnailImage` y correr exiftool sobre el archivo extraído. Intentar verificarlo in situ da un falso negativo.

**Consecuencia de diseño:** `ExifInterface` limpiando IFD0 deja el leak intacto. El motor de imágenes debe tratar IFD1 explícitamente.

**Lo que sigue pendiente:** el fixture existe y está verificado, pero la prueba de que **`ExifInterface` efectivamente deja el leak** requiere el SDK de Android y el módulo `:app`. Hasta entonces está confirmado que *el archivo contiene el leak*, no que *nuestra stripper loroduzca*.

---
---

# Informe original (Deep Research)

> ⚠️ Sección a continuación tal como fue entregada, con correcciones marcadas con 🔴/🟡 y referencias a los hallazgos de arriba.

## Section A — Verdict Table

| ID | Verdict | Confidence | Basis |
|---|---|---|---|
| H1 | PARTIAL | High | Pure box rewriting handles container atoms, but fails if privacy metadata resides in bitstream H.264/HEVC SEI NAL units inside `mdat`. |
| H2 | CONFIRMED | High | Matroska/WebM EBML structure is deterministic; stripping `Tags` and resetting header fields requires a lightweight pure-Kotlin parser without FFmpeg. |
| H3 | CONFIRMED | High | `ExifInterface` lacks a global purge method, drops unknown APP markers, and can leak GPS inside IFD1 embedded JPEG thumbnails. **🔴 "drops unknown APP markers" es FALSO (B1). B2: versión y matriz incorrectas.** |
| H4 | CONFIRMED | High | Selective stripping while preserving `TAG_ORIENTATION` avoids sideways rendering without physical DCT image rotation. |
| H5 | CONFIRMED | High | FFmpeg+NDK introduces licensing overhead, APK bloat, and F-Droid build rejection risks. **🔴 "F-Droid rejection" es FALSO (B3).** |
| H6 | CONFIRMED | High | Multi-module Gradle is premature; single `:app` package isolation enforced via Konsist static tests provides sufficient boundaries. |
| H7 | CONFIRMED | High | `CreateDocument` cannot loop programmatically; MediaStore batch creation with `IS_PENDING` or SAF directory trees are required. |
| T.1 | CONFIRMED | High | ExifEraser uses `exif-interface-extended` for image formats and lacks any video metadata processing engine. |
| T.2 | CONFIRMED | High | ExifEraser is MIT licensed; `exif-interface-extended` is Apache-2.0. Both F-Droid compatible. |
| T.3 | CONFIRMED | High | Known limitations: no video support, no HEIC/RAW parsing, reliance on temp storage files. |
| T.4 | CONFIRMED | High | Supports JPEG, PNG, WebP; explicitly missing HEIC, MP4, MKV, WebM, RAW. |
| T.5 | CONFIRMED | High | Single-module architecture with View-based UI; marker-stripping logic valuable, lack of video support a major gap. |
| T.6 | CONFIRMED | High | Includes a Material 3 Expressive UI overhaul in recent releases along with a before/after metadata dialog. |

### Justificación del veredicto PARTIAL (H1)

El análisis refuta H1 como solución autosuficiente de reescritura de contenedor pura. El reescritor ISO-BMFF elimina eficazmente `moov/meta`, `moov/udta` y `moov/ilst`, pero no puede acceder a datos incrustados en unidades NAL SEI (Supplemental Enhancement Information) de H.264/HEVC dentro de `mdat`. Para garantizar limpieza completa sin re-codificación, el motor debe incorporar un filtro de flujo elemental a nivel de bits.

> **🔴 Corrección (B4):** el filtro de stream no es un "bitstream parser a nivel de bits" completo, sino cirugía de long-prefixed NALs dentro de cada muestra. Y obliga a actualizar `stsz`/`stz2`, que el informe omite por completo.

---

## Section B — Answers to H1.a … H7.d

### H1 — Reescritura de contenedores e ISO-BMFF (MP4/MOV)

#### H1.a — Supervivencia de metadatos fuera de `moov` y unidades NAL SEI

Los metadatos sensibles pueden sobrevivir fuera de `moov`. En H.264 (AVC) y HEVC (H.265), los metadatos de ubicación GPS, marcas de tiempo de captura y parámetros del dispositivo se almacenan en estructuras alojadas en `mdat`. Las unidades NAL de tipo SEI (tipo 6 en H.264, tipo 39/40 en HEVC) contienen mensajes `user_data_unregistered`.

Un reescritor de cajas pasa por alto `mdat` para evitar copiar la carga útil de gigabytes byte por byte, por lo que no puede eliminar SEI por simple eliminación de átomos.

**Fuentes:** ITU-T H.264 / ISO/IEC 14496-10, ITU-T H.274 (VSEI), FFmpeg Bitstream Filters.

**🔴 Corrección (B4):** la过滤器 de NAL puede hacerse **sin re-encodificar**: se elimina el NAL SEI y se ajustan los prefijos de longitud de los NAL restantes dentro de la misma muestra. Pero cambia el tamaño de la muestra → **`stsz`/`stz2` debe actualizarse** o el archivo se corrompe.

```
REGLA DE ORO — MP4 bitstream surgery
  1. Eliminar NAL SEI dentro de mdat (no re-encode)
  2. Recalcular sample_size de cada muestra afectada   → stsz / stz2  ← EL INFORME NO LO MENCIONA
  3. Desplazar los chunk offsets subsiguientes          → stco / co64
  4. Bajar el tamaño total de la muestra y recalcular  → stsz / stz2
  5. Actualizar sizes de moov/mvhd y tkhd (box sizes)
  Si el nuevo moov <= moov original: rellenar con `free` y NO tocar stco/co64  ← OPCIÓN PREFERIDA
```

#### H1.b — Comparación entre `-map_metadata -1` y el reescritor de cajas

`-map_metadata -1` elimina entradas global y de stream asignadas a nivel de contenedor (`moov/meta`, `moov/udta`, `ilst`, comentarios de encabezado).

> **🔴 Corrección (B4):** el bsf citado es incorrecto. `h264_metadata=delete_filler=1` elimina NAL units *filler* (tipo 12), no SEI. El correcto es `filter_units=remove_types=6` (H.264) / `remove_types=39|40` (HEVC). Y **FFmpeg por defecto tampoco elimina SEI** — hay paridad, no superioridad del parser Kotlin.

#### H1.c — MP4 Fragmentado (fMP4)

En archivos fragmentados, la estructura de metadatos no reside exclusivamente en un `moov` inicial. La información se distribuye mediante átomos `moof`, dentro de `moof/udta`, `moof/traf/tfhd`, y el índice `mfra` al final del archivo. El reescritor debe recorrer recursivamente la totalidad del archivo.

**Fuente:** ISO/IEC 14496-12.

**Implicación:** navegación iterativa de cajas de nivel superior (`moov`, `moof`, `mdat`, `mfra`).

#### H1.c2 — Invalidación de offsets por eliminación de cajas

`mdat` se indexa desde `moov` mediante tablas de offsets absolutos. Eliminar una caja de N bytes antes de `mdat` invalida todo lo registrado en:

| Box | Ubicación | Qué contiene |
|---|---|---|
| `stco` | `moov/trak/mdia/minf/stbl/stco` | Chunk offsets 32-bit |
| `co64` | `moov/trak/mdia/minf/stbl/co64` | Chunk offsets 64-bit |
| `sidx` | nivel superior (fMP4) | referencias de segmento |
| `trun` | `moof/traf/trun` | campo `data_offset` |
| **`stsz` / `stz2`** | `moov/…/stbl` | **tamaño por muestra — solo si cambia el bitstream** |

**Fuente:** ISO/IEC 14496-12 §8.7.5; Go-MP4 (offset recalculation).

> **Corrección de diseño:** el informe ofrece "restar Δ a `stco`/`co64`" **o** "rellenar con `free`" como alternativas sin decidir. **Elegí `free`.** Eliminar cajas de `moov` siempre lo deja más chico, así que el padding conserva todos los offsets y elimina una clase entera de aritmética. La opción de restar Δ solo es necesaria si alguna vez hay que *agrandar*.

#### H1.d — Entradas no buscables y SAF

`ContentResolver.openFileDescriptor(uri, "r")` devuelve un `ParcelFileDescriptor`. Según el proveedor (Google Drive, MTP, streams en vivo) el descriptor puede no soportar `lseek`/`FileChannel.position()`. MediaStore y la memoria interna sí son direccionables.

**Implicación:** el motor debe verificar si el canal admite navegación; si no, copiar la entrada a un temporal en `cacheDir`, procesar y volcar al destino.

#### H1.e — Parcheo in situ

Si el `moov` reescrito es ≤ al original, se puede sobrescribir y rellenar con `free`. **Se quiebra** en: grabaciones móviles (el `moov` se escribe al final, después de `mdat`), fMP4 con múltiples `moof`, y descriptores de solo lectura vía `ACTION_SEND`.

**Implicación adoptada:** **enfoque puramente no destructivo**, siempre leer de la fuente y escribir en destino nuevo. Esta decisión se mantiene y es correcta.

---

### H2 — Procesamiento de Matroska y WebM (MKV/WebM)

#### H2.a — Reescritura de prefijos de tamaño EBML

Los elementos EBML tienen ID + longitud variable (VINT). Al eliminar `Segment > Info > Tags` del final del `Segment`, el tamaño declarado en el VINT raíz debe actualizarse.

En archivos Matroska de grabación directa, el elemento `Segment` usa frecuentemente tamaño **"unknown"**, y en ese caso la eliminación de descendientes es completamente transparente.

> **🔴 Corrección (B6):** la descripción del VINT está corrupta. No es "todos los bits de datos en 1 (byte `0xFF`)" ni una máscara `0x01FFFFFFFFFFFFFF`. **Regla correcta:** el VINT codifica ancho en el bit marcador inicial y valor en los bits restantes; hay que *conservar el ancho en bytes del campo de tamaño* y recargar el valor, sin cambiar el ancho (o promover a un VINT más ancho si el valor no entra).

#### H2.b — Invalidación de SeekHead, Cues y ChapterTranslate

- `SeekHead > Seek > SeekPosition`: offset relativo al inicio de los datos del `Segment`.
- `Cues > CuePoint > CueTrackPositions > CueClusterPosition`: offset de los `Cluster`, también relativo al inicio de los datos del `Segment`.

Si `Tags` está al final del archivo, **las posiciones en `Cues` no se alteran**. Si los elementos a eliminar están **antes** de los `Cluster`, hay que restar la diferencia a todas las entradas.

> **✅ Esta es la mejor respuesta de todo el informe.** La regla correcta: **reescribir los elementos eliminados insertando un EBML `Void` (ID `0xEC`) del mismo tamaño**; si están al final, truncar. Sin aritmética de punteros.

#### H2.c — Fugas de privacidad en `Info` y `Title`

| Elemento | ID | Fuga |
|---|---|---|
| `Title` | `0x7BA9` | nombre del proyecto / editor |
| `MuxingApp` | `0x4D80` | versión exacta de muxer y SO |
| `WritingApp` | `0x5741` | versión exacta de encoder y SO |
| `DateUTC` | `0x4461` | timestamp de creación en ns desde 2001 |
| `SegmentUID` | `0x73A4` | UUID v4, correlacionable entre archivos |

Todos deben eliminarse o neutralizarse.

#### H2.d — Librería EBML para Kotlin/JVM

> **🔴 Corrección (B6):** *«ebml4j … distribuido bajo licencias restrictivas»* es **falso** — es Apache-2.0. Lo que sí es cierto es que está abandonado (~2019) yoriented a Java antiguo con alta sobrecarga de asignación. Las implementaciones en Rust (`oxideav-mkv`) requieren JNI/NDK.

**Conclusión (se mantiene):** parser propio en Kotlin puro, ~350 LOC, usando primitivas de streaming, **omitiendo nodos no deseados de forma directa sin construir árboles de objetos pesados**.

> **🟡 Corrección (B5):** el parser EBML usa okio, pero **`okio` va en `data/`, no en `domain/`**. El argumento de KMP sigue siendo válido igual.

---

### H3 — Capacidades y limitaciones de `androidx.exifinterface`

#### H3.a — Comportamiento interno de `saveAttributes()`

> **🔴 INCOMPLETO (B1).** El original afirma que descarta APP2/ICC, APP13 y ExtendedXMP. **Falso: los copia byte a byte.** Ver tabla completa en [B1](#b1--saveattributes-no-descarta-icc-ni-app13-la-afirmación-load-bearing-es-falsa).

Lo que sí es correcto: `saveAttributes()` **no** re-codifica la matriz de píxeles. Copia el stream a un temporal, parsea los marcadores JPEG (`0xFFD8`, APP `0xFFE0`–`0xFFEF`, SOS `0xFFDA`), reemplaza el APP1 con EXIF/TIFF mutado, y transmite el resto de los bloques comprimidos directamente. **Píxeles bit-exact.**

**Caveat real:** con ExtendedXMP presente, un `setAttribute(TAG_XMP, …)` deja los bloques extendidos **stale**.

#### H3.b — Fuga silenciosa por miniatura IFD1

Los JPEG de cámaras frequently contienen IFD0 (imagen principal) e IFD1 (vista previa). El informe afirma que IFD1 contiene un bloque TIFF/EXIF completo e independiente con GPS, y que `setAttribute(TAG_GPS_LATITUDE, null)` solo limpia IFD0.

> **⚠️ NO VERIFICADO (B9).** En EXIF estándar el thumbnail de IFD1 es un JPEG comprimido vía `JPEGInterchangeFormat`; que lleve EXIF anidado varía por fabricante. **Test empírico obligatorio antes de asumir esta fuga.**

```
TEST B9 — fixture real
  1. JPEG de cámara real con GPS en IFD0
  2. Correr el stripper
  3. grep -c "GPS" sobre el archivo de SALIDA en crudo
  4. Si > 0 → el leak es real, IFD1 es el culpable
```

#### H3.c — Matriz de compatibilidad (corregida)

> **🔴 INCOMPLETO (B2).** El original da versión `1.3.7` y dice que PNG/WebP no soportan escritura. **Ambos falsos.** Ver tabla completa en [B2](#b2--matriz-de-escritura-de-exifinterface-incorrecta-versión-desactualizada).

**Consecuencia revisada:** no hacen falta módulos propios de PNG ni WebP. **ExifInterface cubre los tres.** Solo queda el motor ISO-BMFF para HEIC (sin soporte de escritura) y MP4/MOV.

#### H3.d — Unificación de motor ISO-BMFF para HEIC y MP4

HEIC/HEIF usa la misma especificación ISO-BMFF que MP4/MOV: `meta` con `iinf`, `iloc`, `iref`; los datos Exif residen en un item tipo `Exif`; XMP en un item `mime`.

**Fuente:** ISO/IEC 23008-12 (HEIF), ISO/IEC 14496-12.

**Consecuencia — sigue siendo la mayor ganancia del informe:** un único motor ISO-BMFF en Kotlin procesa **HEIC y MP4/MOV**. Unifica dos engines en uno.

---

### H4 — Tratamiento de la orientación EXIF y eliminación selectiva

#### H4.a — Convención de cámaras sobre orientación

Los sensores están montados de forma fija. En captura vertical, el hardware almacena los píxeles según la disposición nativa (landscape) y agrega `TAG_ORIENTATION` con valores 1–8 (ej. 6 = 90° CW, 8 = 270° CW). Si se purga el bloque EXIF completo, se pierde la etiqueta y la foto se ve lateral.

**Fuentes:** CIPA DC-008 Exif Specification, ExifTool FAQ.

**Implicación adoptada:** nunca purgar EXIF a ciegas. Extraer y re-inyectar `TAG_ORIENTATION`.

#### H4.b — Política de filtrado de etiquetas

**CONSERVAR** (renderizado y estructura):
`TAG_ORIENTATION`, `TAG_IMAGE_WIDTH`, `TAG_IMAGE_LENGTH`, `TAG_BITS_PER_SAMPLE`, `TAG_PHOTOMETRIC_INTERPRETATION`

**ELIMINAR — GPS:**
`TAG_GPS_LATITUDE`, `TAG_GPS_LONGITUDE`, `TAG_GPS_ALTITUDE`, `TAG_GPS_TIMESTAMP`, `TAG_GPS_PROCESSING_METHOD` y sub-etiquetas

**ELIMINAR — timestamps:**
`TAG_DATETIME`, `TAG_DATETIME_ORIGINAL`, `TAG_DATETIME_DIGITIZED`, `TAG_OFFSET_TIME`, `TAG_OFFSET_TIME_ORIGINAL`

**ELIMINAR — hardware:**
`TAG_MAKE`, `TAG_MODEL`, `TAG_SOFTWARE`, `TAG_BODY_SERIAL_NUMBER`, `TAG_LENS_MAKE`, `TAG_LENS_MODEL`, `TAG_LENS_SERIAL_NUMBER`

**ELIMINAR — usuario:**
`TAG_USER_COMMENT`, `TAG_IMAGE_UNIQUE_ID`, `TAG_DOCUMENT_NAME`, `TAG_HOST_COMPUTER`

**ELIMINAR — fabricante:**
`TAG_MAKER_NOTE`

**Fuente:** CIPA DC-008 Exif Standard. **Política:** allowlist en el dominio; todo lo no explícitamente autorizado se descarta.

> **🟡 INCOMPLETO (B7).** La lista **omite XMP entero** (que contiene `exif:GPSLatitude`, `tiff:Make/Model`, `photoshop:*`), y omite `GPSAreaInformation`, `GPSDifferential`, `ImageDescription`, `Artist`, `Copyright`, `SubSecTime*`, `GPSSpeed*`, `GPSImgDirection*`.
>
> **Recomendación añadida: borrar el bloque XMP completo.** No se pierde nada útil para un usuario que va a compartir, y elimina toda una clase de leaks no estandarizados.

#### H4.c — Seguridad de la eliminación de MakerNote

Eliminar `TAG_MAKER_NOTE` es seguro para JPEG/PNG/WebP. En RAW (CR2/CR3) puede impedir que los reveladores lean perfiles de color internos.

**Fuente:** ExifTool Tag Names Repository. RAW queda **fuera de alcance primario**.

#### H4.d — ¿Rotación física sin pérdida?

**NO necesaria.** Preservar `TAG_ORIENTATION` es técnicamente suficiente: Android, iOS, Windows, macOS y todas las plataformas de mensajería renderizan correctamente con el tag.

**Esto elimina el subsistema de rotación por completo** y con él la necesidad de libjpeg-turbo en C++.

> **Este es el hallazgo más valioso de H4 y debería haber subido a la tabla de veredictos de impacto.**

#### H4.e — Fragmentos `eXIf` en PNG y `EXIF`/`XMP ` en WebP

La especificación PNG define el chunk `eXIf`; WebP usa chunks RIFF `EXIF` y `XMP `.

> **🔴 OBSOLETO (B2).** `saveAttributes()` soporta escritura en **ambos** formatos desde la 1.2.0. No hacen falta parsers propios de chunks de 4 bytes. El riesgo real es el inverso: **WebP >8191px tenía corrupción de datos**, corregida en 1.3.0 — usar 1.4.2 lo cubre.

---

### H5 — Inviabilidad de FFmpeg + NDK en apps de privacidad FOSS

#### H5.a — Obligaciones de licenciamiento

- **LGPL-2.1:** el enlace estático dentro del APK obliga a proporcionar los `.o` o un `.so` re-vinculable, para permitir el relicenciamiento bajo §6.
- **GPL** (`--enable-gpl`, libx264/libx265): todo el paquete binario distribuido queda sujeto a GPL-2.0/3.0.

**Fuentes:** texto oficial LGPL-2.1, FFmpeg `LEGAL.md`.

> **Nota:** para un remuxer `-c copy` basta con demuxers/muxers, sin codecs de codificación → configuración LGPL viable. El coste real es la obligación de relicenciamiento, no la licencia en sí.

#### H5.b — Políticas de construcción en F-Droid

> **🔴 INCOMPLETO (B3).** Ambas afirmaciones del original son **falsas**. Ver tabla y fuentes en [B3](#b3--f-droid-no-rechaza-binarios-precompilados-sí-soporta-ndk-mi-brief-contaminó-la-investigación).

**Restricción real:** F-Droid compila desde fuente pública con toolchain Debian 100% FLOSS y prohíbe libraries proprietarias de tracking/ads, Google Play Services, Firebase y Crashlytics. Nada de eso aplica a un FFmpeg LGPL.

#### H5.c — Consecuencias de eliminar FFmpeg

- Elimina NDK, CMake y JNI.
- APK de ~30 MB (3 ABIs con `.so`) → **2–4 MB**.
- Un único APK universal, sin ABI splits.

> **Ajustes:** el "~30 MB" asume 3 ABIs. El delta real depende del tamaño de la app, pero la dirección y el orden de magnitud son correctos.

#### H5.d — Disparador de fallback

El único caso donde un reescritor puro no puede limpiar todo es SEI dentro de `mdat`.

> **🔴 Contradice el plan (B5).** H5.d dice "notificar al usuario, no limpiar". La Fase 3 del plan dice "implementar el scanner". **Incoherente. Requiere decisión del owner.**
>
> **Corrección técnica:** la cirugía NAL **sí** es posible sin re-encode (ver [B4](#b4--el-filtro-de-ffmpeg-citado-es-el-equivocado-y-falta-stsz-en-el-diseño)). La alternativa honesta si se decide no hacerlo: **declararlo explícitamente como limitación conocida en la UI**, no como error silencioso.

---

### H6 — Estructura del proyecto y matriz de dependencias

#### H6.a — Mecanismo de aislamiento dentro de un módulo único

Se puede garantizar la separación ("sin `android.*` en `domain/`") en un solo `:app` mediante **Konsist**, un analizador estático nativo de Kotlin que corre como tests JUnit.

**Estructura:** un módulo `:app` con paquetes `com.metaexorcist.domain`, `com.metaexorcist.data`, `com.metaexorcist.ui`, más tests Konsist que verifiquen la regla.

> **⚠️ Riesgo asumido por el informe (A.4):** un dev puede no correr los tests y dejar entrar violaciones de arquitectura. Mitigación barata: `check` de Gradle atado a `pre-commit` y a CI.

#### H6.b — Matriz de dependencias

> **🔴 OBSOLETA (B8).** Toda la tabla (AGP 8.6/8.7, Kotlin 2.0.20, Compose BOM 2024.09, material3 1.3.1, exifinterface 1.3.7) está vencida a 2026-10. **Re-resolver contra las release notes actuales** antes de escribir `libs.versions.toml`.

Valores confirmados por el fact-check:

| Componente | Versión | Nota |
|---|---|---|
| `androidx.exifinterface` | **1.4.2** | ✅ verificado |
| `androidx.compose.material3` | **1.4.0** estable / **1.5.0-beta01** última | ⚠️ Expressive estable requiere la beta |

#### H6.c — Estado de Material 3 Expressive

> **🔴 OBSOLETA (B8).** El original dice que Expressive requiere `1.4.0-alpha` + opt-in. En realidad la línea 1.4.0 **removió** las APIs expressive. Ver tabla de APIs estables vs experimentales en [B8](#%EF%B8%8F-b8--material-3-expressive-el-informe-va-2-años-atrasado).

---

### H7 — Gestión de salida por lotes y permisos

#### H7.a — Incompatibilidad de `CreateDocument` en lotes

`ActivityResultContracts.CreateDocument` requiere confirmación explícita del usuario vía SAF por cada llamada. **Imposible en un bucle programático.**

**Fuente:** documentación oficial de SAF.

#### H7.b — Comparativa de estrategias de salida

| Criterio | (i) SAF Tree (`OPEN_DOCUMENT_TREE`) | (ii) MediaStore directo (`IS_PENDING`) |
|---|---|---|
| UX | Obliga a elegir carpeta | Transparente; guarda en `Pictures/MetaExorcist` |
| Permisos | Cero en manifiesto; depende del grant del árbol | Cero permisos de escritura en API 29+ |
| Persistencia | Requiere `takePersistableUriPermission()` | Nativa del sistema, sin revocación |
| Complejidad | Elevada; navegar `DocumentFile`, resolver colisiones de nombres | Mínima; transacciones SQL con `ContentResolver` |

**Fuente:** documentación de almacenamiento de Android (Scoped Storage).

**Recomendación del informe:** estrategia (ii). **Correcta.** ⚠️ Contra-argumento a considerar: guardar en la galería hace el archivo limpio **descubrible por el media scanner** y visible en otras apps. Es un tradeoff de privacidad menor pero real para una app cuyo propósito es privacidad.

#### H7.c — Almacenamiento temporal y foreground services

`cacheDir` no garantiza persistencia; el SO puede evacuar archivos si la app pasa a background.

Para trabajo >1GB o en background:
- API 34+: `ForegroundService` con `android:foregroundServiceType="mediaProcessing"`
- permiso `FOREGROUND_SERVICE_MEDIA_PROCESSING`
- limpieza de temporales en `try-finally`

**Fuente:** guía oficial de Android 14 Foreground Service Types.

> **Riesgo no cuantificado (ver Section H):** capas OEM (MIUI/HyperOS, ColorOS) imponen límites de tiempo más agresivos no documentados en la spec.

#### H7.d — Acceso sin permisos en API 33+

`PickVisualMedia`, `ACTION_OPEN_DOCUMENT` y `ACTION_SEND`/`ACTION_SEND_MULTIPLE` otorgan acceso directo a las URIs seleccionadas. **No** se requieren `READ_MEDIA_IMAGES`/`READ_MEDIA_VIDEO` en API 33+.

**Fuente:** documentación de Android Photo Picker y Scoped Storage.

---

## Section C — Reference Project Teardown

**T.1 — Motores internos.** ExifEraser no usa ExifTool, binarios nativos ni shell-out. Su motor se basa en `exif-interface-extended` (del mismo autor, Tom Geiselmann), que extiende `androidx.exifinterface` con rutinas de inspección de marcadores JPEG, PNG y WebP. **No tiene motor de video en absoluto.**

**T.2 — Licencia.** App MIT. `exif-interface-extended` Apache-2.0. Ambas compatibles con F-Droid.

**T.3 — Limitaciones.** Sin video, sin HEIC/HEIF/AVIF/RAW, y los temporales pueden dejar residuos si se interrumpe un batch masivo.

**T.4 — Cobertura.**

| Formato | Categoría | Estado | Qué elimina |
|---|---|---|---|
| JPEG | Imagen | ✅ Soportado | EXIF, ICC, Photoshop IRB, XMP |
| PNG | Imagen | ✅ Soportado | EXIF, ICC, XMP |
| WebP | Imagen | ✅ Soportado | EXIF, ICC, XMP |
| HEIC/HEIF | Imagen | ❌ Ignorado | — |
| MP4/MOV | Video | ❌ Ignorado | — |
| MKV/WebM | Video | ❌ Ignorado | — |

**T.5 — Arquitectura.** Módulo Gradle único, MVVM (ViewModel, Repository, UseCases) + Hilt. Lo más valioso para reutilizar: las rutinas de análisis de marcadores binarios de `exif-interface-extended`. Lo peor: UI legacy basada en Views (XML) y cero soporte de video.

**T.6 — UI.** Incorporó Material 3 Expressive en v6.4.0, con diálogo de inspección antes/después que informa qué atributos se detectaron. **Es la referencia directa para nuestro BottomSheet de metadatos.**

> **🟡 A validar:** el informe original的酒说过 que ExifEraser elimina ICC en JPEG/PNG/WebP. Dado el hallazgo [B1] (ExifInterface preserva APP2), **eso sería una pérdida de color deliberada**, no un descuido. Vale la pena leer su código antes de copiar la decisión.

---

## Section D — Invalidated Plan

### Componentes invalidados de `init.md`

| Componente | Estado |
|---|---|
| Binario FFmpeg vía NDK (~3.5 MB) | **Invalidado** — licencias LGPL/GPL + complejidad. Reemplazar por reescritor ISO-BMFF en Kotlin puro. *(motivo revisado en B3)* |
| ExifInterface como desinfectador universal | **Parcialmente invalidado** — sí sirve para JPEG/PNG/WebP; **no** para HEIC (sin escritura). *(corregido en B1/B2)* |
| Parsers propios de PNG y WebP | **Invalidado** — ExifInterface escribe ambos formatos. Este trabajo no existe. |
| Asunción de limpieza pura en contenedor para MP4 | **Invalidado** — no cubre SEI en `mdat`. |
| Parcheo in situ | **Invalidado** — riesgo de corrupción no justificable. Adoptado no destructivo. |
| Mult módulo Gradle | **Invalidado** — un solo `:app` con Konsist. |

### Componentes rescatados de `init.md`

- Cero permisos de red (`INTERNET`) y cero telemetría.
- Preservar `TAG_ORIENTATION` en imágenes.
- MediaStore `IS_PENDING` para salidas por lotes sin permisos masivos.

### Orden de tareas corregido

| Fase | Contenido |
|---|---|
| **Fase 0** *(añadida)* | **Spike de validación**: reescritor ISO-BMFF mínimo sobre MP4 real + test empírico B9 (IFD1) + test empírico SEI. Medir. Decide si las Fases 1–3 son reales. |
| **Fase 1** | Motor Core ISO-BMFF en Kotlin puro (MP4/MOV/HEIC) — lectura/escritura de cajas, purga de `meta`/`udta`/`ilst`, `stco`/`co64`/`stsz`, padding con `free`. |
| **Fase 2** | Motor EBML en Kotlin puro (MKV/WebM) — VINT, `Tags` → `Void`, purga de `Info`. Parser HEIC `meta`/`iinf`/`iloc`. |
| **Fase 3** | *(decisión pendiente B5)* — Cirugía NAL SEI en `mdat` con actualización de `stsz`, **o** detección + aviso explícito al usuario. |
| **Fase 4** | Motor de imágenes vía `ExifInterface` 1.4.2 (allowlist H4.b + borrado de XMP) + pipeline MediaStore `IS_PENDING` + foreground service `mediaProcessing`. |
| **Fase 5** | UI Compose con Material 3 Expressive (1.5.0-beta01) + tests Konsist. |

> **El orden original era correcto en intuición pero la Fase 4Debía ir antes de la 3:** las imágenes son el 90% del uso real y el motor más simple. Empezar por MP4 maximiza el riesgo de herramienta.

---

## Section E — Hardening & Distribution

**D.1 — Requisitos de F-Droid.**
Pin-ear AGP y Kotlin explícitamente, sin sintaxis flotante (`+`). `versionCode` monotónico incremental.

> **🔴 Corregido (B3):** *«se prohíbe rotundamente incluir .so, .jar o .aar precompilados»* es **falso**. Dependencias de Maven Central y Google Maven están explícitamente autorizadas. El control real es de licencia/procedencia, más reproducibilidad. MetaExorcist no usa ninguna de las libs prohibidas (Play Services, Firebase, Crashlytics), así que el riesgo de inclusión es bajo.

**D.2 — Checklist de privacidad.**
`android:allowBackup="false"` · sin `INTERNET` · `FileProvider` + `FLAG_GRANT_READ_URI_PERMISSION` para compartir · `android:exported="false"` en todos los componentes salvo la actividad principal · cleanup de `IS_PENDING=1` huérfanos en `onDestroy` y en el service · sin `Log` en release vía reglas R8 · R8 `-keepnames` para clases de dominio usadas por reflexión.

**D.3 — Compartir.** `intent-filter` para `ACTION_SEND` y `ACTION_SEND_MULTIPLE` con `image/*` y `video/*`. Leer `EXTRA_STREAM` o iterar `clipData`. Con arranque en frío desde share intent, `contentResolver.openInputStream(uri)` funciona directamente por el grant.

**D.4 — Rendimiento realista.**

| Operación | Rango típico (UFS 3.1–4.0, gama media-alta 2024/2025) |
|---|---|
| Lectura secuencial | 300–800 MB/s |
| Escritura secuencial | 200–500 MB/s |

Para un MP4 de 1 GB, la reescritura con copia de `mdat` vía `FileChannel.transferTo` tarda **1.5–3.0 s**. Criterios que prometan **<500 ms para >1 GB son físicamente irrealizables**. *(Coincide con la corrección de `init.md` en Fase 3.3.)*

---

## F — Open Questions for the Owner

**1. ¿Se limpia SEI o solo se avisa?**
*Por qué importa:* define si existe la Fase 3 (cirugía NAL con actualización de `stsz`) o si es un aviso en la UI. Es la decisión de mayor blast radius.
*Opciones:* (a) cirugía NAL completa — más trabajo, cobertura real; (b) detectar y avisar — gratis, pero el leak persiste.
*Recomendación:* **(a)**, con (b) como degradación honesta si el fixture test falla. Declarar la limitación en la UI si se elige (b).

**2. Nivel de API mínimo (minSdk).**
*Opciones:* 26 (Android 8, ~95% cobertura) vs 29 (Android 10, Scoped Storage nativo).
*Recomendación:* **26**, con ramificaciones `Build.VERSION` simples.

**3. Extracción a Kotlin Multiplatform.**
*Opciones:* mantener `java.io`/`android.net` vs usar primitivas de E/S puras de Kotlin.
*Recomendación:* **parser binario con okio, en `data/`** (no en `domain/` — corrección B5). Preserva la opción KMP sin meter E/S en el dominio.

**4. In-place vs copia no destructiva.**
*Recomendación:* **copia no destructiva exclusivamente.** Previene pérdida irreversible de datos ante corte de luz.

**5. Licencia de MetaExorcist (histórico; corregido en #24).**
*Opciones evaluadas entonces:* Apache-2.0 vs GPL-3.0 vs MPL-2.0.
*Recomendación histórica, superada:* Apache-2.0, compatible con `exif-interface-extended`.
*Corrección:* la licencia decidida en #24 es **The Unlicense** (`UNLICENSE` en la raíz); Apache-2.0
solo se aplica a las dependencias de terceros.

**6. Visibilidad de la inspección antes/después.**
*Opciones:* siempre visible vs oculta por defecto con tap-to-reveal.
*Recomendación:* **tap-to-reveal.** La app muestra en pantalla los datos que pretende borrar; eso es un leak vía captura de pantalla.

**7. Contenedores DRM (`cenc`).**
*Opciones:* procesar átomos no cifrados vs declarar fuera de alcance.
*Recomendación:* **fuera de alcance.** Detectar `piff`/`sinf` y abortar notificando al usuario.

---

## G — Assumptions Register

| # | Supuesto | Riesgo si es incorrecto |
|---|---|---|
| A.1 | Las apps receptoras aceptan URIs de MediaStore sin exigir rutas físicas | Apps externas antiguas podrían fallar al leer `content://` abstractos |
| A.2 | Eliminar SEI no altera la sincronización ni la decodificación | Ciertos decodificadores por hardware podrían requerir NALs SEI específicos |
| A.3 | Los usuarios prefieren la copia limpia en colecciones estándar | Duplicación perceived como consumo innecesario de espacio |
| A.4 | Konsist basta para reemplazar la separación física de módulos | Un dev puede no correr los tests y dejar entrar violaciones de arquitectura |
| A.5 | *(añadida)* ExifInterface 1.4.2 preserva ICC en JPEG/PNG/WebP al strippear | Si fallara, se pierde fidelidad de color → escribir APP2 a mano |

---

## H — What Could Not Be Verified

- **Estructuras SEI propietarias** de fabricantes específicos (telemetría de drones, action cams con MP4 no estandarizado). Formato no público.
- **Comportamiento de decodificadores hardware en Android 15/16** al eliminar `MuxingApp`/`WritingApp` en Matroska — sin test en hardware real (TVs, automotores).
- **Límites de tiempo de foreground services en capas OEM** (MIUI/HyperOS, ColorOS): la spec de Android 15 define un límite acumulativo para `mediaProcessing`, pero los OEM imponen restricciones no documentadas.
- **🔴 IFD1 (B9):** la afirmación más grave del informe — que el thumbnail embebido retiene GPS — **no está verificada contra AOSP ni con fixture real**. Es el único punto que **no** debe darse por cierto sin test.

---

## Fuentes de verificación (fact-check independiente)

| # | Fuente |
|---|---|
| 1 | https://developer.android.com/jetpack/androidx/releases/exifinterface |
| 2 | `androidx/exifinterface/media/ExifInterface.java` @ `androidx-main` — `saveJpegAttributes()`, `isSupportedFormatForSavingAttributes()` |
| 3 | https://developer.android.com/jetpack/androidx/releases/compose-material3 |
| 4 | `compose/material3/material3/api/current.txt` @ `androidx-compose-material3-release` |
| 5 | https://f-droid.org/docs/Inclusion_Policy/ |
| 6 | https://f-droid.org/docs/Build_Metadata_Reference/ — campos `ndk`, `buildjni`, `scanignore`, `scandelete` |
| 7 | https://monitor.f-droid.org/builds/log/org.scrib.transcriber/20 — build NDK 27.2 en vivo |

---
---

# 📌 Registro de decisiones del Owner

> Registro vivo. Fuente de verdad para convenciones de ingeniería.
> Última actualización: **2026-10-10**. Ítem de grill → decisión → estado.

## Tablero de decisiones

| Ítem | Pregunta | Decisión | Estado |
|---|---|---|---|
| A1 | Application ID | **`com.metaexorcist`** — antes `com.metaghost`, renombrado 2026-10-12 | ✅ Cerrado |
| A2 | Custodia de la clave de firma | **Clave propia para GitHub Releases + Obtainium.** F-Droid compila y firma con su propia clave. | ✅ Cerrado |
| A3 | Canales de distribución | **Ambos, escalonados**: GitHub Releases desde pre-v1 · F-Droid al llegar a v1 | ✅ Cerrado |
| B1 | JDK de build | **JDK 21 (LTS)** · `jvmTarget` / `sourceCompatibility` **17** | ✅ Cerrado (premisa corregida) |
| B2 | Gradle wrapper pineado | Sin `+`, wrapper fijado | ✅ Cerrado — obligatorio antes de F-Droid |
| B3 | Kotlin + Compose | **Kotlin 2.x con Compose Compiler plugin** | ✅ Cerrado |
| B4 | Material 3 Expressive | **Expressive estable** → `material3 1.5.0-beta01` | ✅ Cerrado |
| B5 | Gestión de dependencias | **Manual** + audit profundo de agente + QA completo | ✅ Cerrado |
| C1 | Formateador / linter | **ktlint + detekt**, ejecutados vía **Podman CI local** | ✅ Cerrado |
| C2 | `.editorconfig` | **Sí, commiteado** | ✅ Cerrado |
| C3 | Indentación | **4 espacios** | ✅ Cerrado |
| C4 | `.gitattributes` | **Sí** (`* text=auto eol=lf`) | ✅ Cerrado · pendiente de aprender detalles |
| C5 | Política de KDoc | API pública del dominio + **todo parser binario** | ✅ Cerrado |
| D1 | Tipo opaco del dominio | **`MediaRef`** — valor opaco, no sabe resolverse | ✅ Cerrado |
| D2 | Vocabulario | spook en **strings**, **identificadores neutros** | ✅ Cerrado |
| D3 | Estructura de paquetes en `:app` | Por **capa**: `domain/` `data/` `ui/` | ✅ Cerrado |
| **D3b** | **Módulos Gradle** | **`:data-iso` es un módulo JVM puro SEPARADO.** Extensión de D3 aprobada el 2026-10-11 para desbloquear TDD sin Android SDK. Efecto: importar `android.*` en el parser deja de depender de Konsist y pasa a ser **estructuralmente imposible**. `:app` lo consumirá con `implementation(project(":data-iso"))`. | ✅ Cerrado |
| D4 | Lectura binaria | **okio** (Apache-2.0) | ✅ Cerrado |
| D5 | Modelo de errores | **sealed `SanitizationError`** en dominio, `when` exhaustivo sin `else` | ✅ Cerrado |
| D6 | Modelo de progreso | `Flow<SanitizationProgress(bytesProcessed, totalBytes)>` | ✅ Cerrado |
| E1 | Fixtures de test y su licencia | **Sintéticos, generados por un script commiteado** | ✅ Cerrado |
| E2 | Test runner | **JUnit 5** | ✅ Cerrado |
| E3 | Harness de tests | **Robolectric**; emulador solo para SAF/MediaStore | ✅ Cerrado |
| E4 | Alcance de TDD | **Estricto en `data/iso` y `data/ebml`**; test-after en `ui/` | ✅ Cerrado · default aplicado |
| E5 | Reglas de Konsist | **Fallan el build** | ✅ Cerrado |
| E6 | Umbral de cobertura | **Ninguno** | ✅ Cerrado |
| F1 | Test de cero-INTERNET | Lee el **manifiesto mergeado de release** | ✅ Cerrado |
| F2 | Analytics / crash reporting | Cero · en CONTRIBUTING.md + check en CI | ✅ Cerrado |
| F3 | Backup | `allowBackup="false"` + `dataExtractionRules` | ✅ Cerrado · default aplicado |
| F4 | Ubicación de temporales | **`noBackupFilesDir`** + `finally` + barrido >24 h | ✅ Cerrado |
| F5 | Logging | Sin librería · `BuildConfig.DEBUG` + R8 `-assumenosideeffects` | ✅ Cerrado |
| F6 | Visibilidad del reporte | **Tap-to-reveal** | ✅ Cerrado |
| G1 | Dynamic color | **Sí** | ✅ Cerrado |
| G2 | Temas | Claro y oscuro | ✅ Cerrado |
| G3 | Idioma base | **`values/` en inglés**, español en `values-es/` | ✅ Cerrado |
| G4 | Accesibilidad | TalkBack en la lista + targets 48dp | ✅ Cerrado · default aplicado |
| H1 | CONTRIBUTING | Sí, **sin CLA** | ✅ Cerrado |
| H2 | CHANGELOG | A mano, formato Keep a Changelog | ✅ Cerrado · default aplicado |
| H3 | Versioning | SemVer `0.x` · `versionCode` monotónico | ✅ Cerrado |
| H4 | Branch protection / CODEOWNERS | Ninguna (proyecto unipersonal) | ✅ Cerrado |
| H5 | changelogs de F-Droid | **Diferidos a v1** (ver A3) | ⏸ Diferido |
| H6 | UNLICENSE · README · SECURITY.md | Los tres, **The Unlicense** | ✅ Cerrado |
| `minSdk` | Nivel de API mínimo | **29**, decidido el 2026-10-14 (un solo camino de escritura, cero permisos de runtime) | ✅ Cerrado |

---

## Decisiones en detalle

### ✅ A1 — Application ID: `com.metaexorcist`

**Renombrado el 2026-10-12 desde `com.metaghost`.** Tres rondas de cribado de nombre:

| Candidata | Motivo del descarte |
|---|---|
| `Metaghost` | Marca USPTO viva (serial 97292820, Class 009) + `metaghost.io` es un producto comercial vivo que compite en búsquedas de metadata-cleaning + `hackops-academy/MetaGhost` con el mismo nombre y propósito |
| `Sigil` desnudo | `Sigil-Ebook/Sigil` 6.986★ activo, `sigil.com` desde 2004, los cuatro registries ocupados, y un crypt suite Android del mismo nombre |
| `Sigilskin` | `.com` libre pero no convence al owner; además `sigiskin.com` (sin la i) es una empresa viva |
| Genéricos (`Metadata Cleaner`, `EXIF Remover`, `Photo Cleaner`…) | Saturados. `Metadata Remover` está **en F-Droid y Play** con el mismo propósito |
| `Exuvia` | Recomendación de un subagente, **desmentida con RDAP**: `exuvia.com` registrado y con DNS resolviendo |
| `Exif Exorcist` | `exifexorcist.com` es una herramienta web viva que hace exactamente este trabajo, más `crispi62/EXIF_Exorcist` en GitHub |
| **`MetaExorcist`** | **Elegida.** Cero colisión verificable en Play, F-Droid, GitHub, npm, crates.io y Maven. `metaexorcist.com` libre (RDAP 404). Verificado por el owner con RDAP |

**`metaexorcist.com` está libre y queda pendiente de registrar** (el owner lo adquiere). `.org`, `.app` y `.dev` están registrados pero sin tráfico.

**Coste aceptado conscientemente:** el nombre **no contiene "EXIF" ni "metadata"**, así que sin descriptor la app es invisible a esas búsquedas en F-Droid. Se compensa con el campo `summary` de F-Droid, que debe ir desde v1:

> Exorcise GPS, EXIF and metadata from photos and videos. Fully offline, no network permission.

**Excepción consciente a la regla D2:** `exorcist` es una palabra de **acción** en el set D2, y la regla decía que el nombre del producto no debería serlo. Se rompe a propósito para ganar descubribilidad, y por eso el `summary` se apoya en la voz ocultista ("Exorcise") en vez de "Strip".

**Sin Play Store no hay riesgo de *squatting* de paquete.** Un ID genérico como `com.metaghost` habría sido reclamable por otro en Play en el futuro; `com.metaexorcist` es menos predecible.

### ✅ A2 — Firma propia para GitHub Releases, F-Droid firma aparte

El razonamiento es correcto: son **dos identidades de firma independientes**, una por canal.

```
REQUISITOS QUE NO SE MENCIONABAN — todos obligatorios
  1. MISMA clave en todos los releases.
     Android rechaza un update firmado con clave distinta
     → el usuario debe DESINSTALAR y perder su configuración.

  2. versionCode estrictamente creciente en cada release.
     Obtanium actualiza in-place; sin esto no hay update.

  3. Backup de la clave FUERA del equipo — ahora, no en el release.
     Password manager + copia offline cifrada.
     Perdida = cada instalación existente debe reinstalar.

  4. La clave NUNCA al repositorio.
     keystore.properties gitignored, o variables de entorno
     leídas desde ~/.gradle/gradle.properties.
```

> ⚠️ La clave de firma es lo único de toda esta lista que **no se repara con un commit**.

### ✅ A3 — Ambos canales, escalonados

El `>` significaba prioridad temporal, no exclusión. La política queda:

| Fase | Canal | Firma |
|---|---|---|
| Pre-v1 (ahora) | **GitHub Releases + Obtainium** | Clave propia |
| v1 en adelante | **+ F-Droid** | F-Droid firma por su cuenta |

**Consecuencias practices:**

- **B2 se resuelve ahora, no después.** Pinear el wrapper sin `+` cuesta una línea hoy y evita un `why does my build differ` en el momento de enviar a F-Droid. No era urgente, pero tampoco es gratis.
- **H5 (changelogs de F-Droid) queda diferido** a v1. `fastlane/metadata/android/*/changelogs/<versionCode>.txt` — un archivo de texto por `versionCode`.
- **`main` siempre publicable** sigue siendo la restricción real: cuando llegue F-Droid, compila desde la punta de la rama por defecto. Retirada: hoy no es una restricción, porque no hay build server que la imponga.
- **Los usuarios de Obtainium y los de F-Droid son distintos** y no se pisan. El `>` era una prioridad de canal, no una competencia.

---

### ✅ Defaults de arquitectura y proceso (aceptados 2026-10-11)

Detalle completo en la tabla del tablero. Solo los **porqués no obvios**, que son los que no se releen del código:

**E1 — fixtures sintéticos.** La regla operativa: *al repo solo entran binarios minúsculos hechos a mano; lo demás lo genera un script commiteado.* **El script es el fixture, no el archivo.** Así ningún binario de terceros implica publicar fotos de terceros, y el fixture es reproducible en cualquier máquina.

**E4 — TDD estricto solo en los parsers.** `data/iso` y `data/ebml` admiten round-trip verificable byte a byte: escribís una caja, la parseás, assertás igualdad. Es el único sitio del proyecto donde el TDD da confianza real. En `ui/` y `data/storage` el test-after es correcto porque el valor está en la integración, no en la unidad.

**D4 — okio, no `java.io.InputStream`.** No por estética. `InputStream.skip()` sobre un stream de `ContentResolver` es poco fiable, y el parser necesita saltar `mdat` de gigabytes sin copiar. okio lo resuelve en una línea.

**D5 — sealed class, no `Result`.** `Result` transporta `Throwable` y no obliga a nada. Un `sealed SanitizationError` en el dominio hace que la UI resuelva con `when` **sin `else`**: si mañana agregás un caso de error y no lo manejás, no compila. Eso convierte una decisión de producto en una de compilador.

**F1 — el test más valioso del proyecto.** Un test que lee el **manifiesto mergeado de release** y asserta que `android.permission.INTERNET` no está. Sin él, una dependencia transitiva que arrastre `okhttp` rompe la promesa central de la app en silencio, y nadie se entera hasta que alguien audita el APK.

**F4 — `noBackupFilesDir`, no `cacheDir`.** El SO puede borrar `cacheDir` en medio de un job de 1 GB y matarlo sin error. `noBackupFilesDir` persiste y nunca se respalda. Complemento obligatorio: cleanup en `finally` **y** barrido al arrancar de temporales huérfanos con más de 24 h.

**D2 — el glosario spook va en un solo lado.**

```
STRINGS (flavor permitido)          IDENTIFICADORES (precisión obligatoria)
  "Los metadatos han sido             MetadataStripper    no  GhostExorcist
   exorcizados"                       CaptureTimestampTag no  PhantomMoment
  "Se detectó una firma de cámara"    IsoBmffRewriter     no  WraithBox
                                      EmlVint             no  SpecterVint
```

Razón operativa: `Ghost` / `Phantom` / `Specter` / `Wraith` como nombre de clase hace que un grep por el dominio del problema tarde más. Y los mensajes de error técnicos tienen que ser precisos, no creativos.

Glosario inicial (8 términos): **Exorcism** (la limpieza) · **Veil** (bloqueo de la URI) · **Sigil** (firma revelada) · **Relic** (archivo original) · **Séance** (inspección) · **Wraith** (metadato borrado) · **Ritual** (el proceso) · **Haunting** (fuga pendiente de resolver).

---

## 🔴 B1 — JDK 21 para build, `jvmTarget` 17 (premisa corregida)

La premisa original era que un JDK mayor mejoraría **memoria y rendimiento**. Es falsa.

> *«The JVM is not used on Android devices or emulators.»* — developer.android.com/build/jdks

El dispositivo corre **ART sobre DEX**. El JDK de la máquina de build no toca el teléfono. **Cero efecto en runtime.**

| Determina el rendimiento en dispositivo | Determina la reproducibilidad del build |
|---|---|
| `minSdk` / `targetSdk` | Versión del JDK de build |
| Versión de ART en el dispositivo | Toolchain pineado explícitamente |
| Flags de dex / R8 | — |
| Desugaring | — |
| Librerías y sus artefactos | — |

**Techo oficial de Java para apps Android: 17** (developer.android.com/build/jdks, tabla nivel API → Java). Compilar en JDK 25 no habilita nada usable en el dispositivo.

Google advierte además: *«the results of your build can differ if different JDK versions are used»* → por eso el toolchain se pinea explícito, no se deriva.

### ⏸ B2 — Gradle wrapper

Sin `+`, versión fijada. **Se resuelve solo cuando A3 esté cerrado.**

### ✅ B3 — Kotlin 2.x con Compose Compiler plugin

Correcto. Es el mecanismo actual; `composeOptions` quedó obsoleto.

### ✅ B4 — Material 3 Expressive estable

> ⚠️ **Trampa de versión:** Expressive **estable** no está en material3 1.4.0. La línea 1.4.0-beta01 **removió** todas las APIs etiquetadas como expressive. Para usar las APIs estables de Expressive hoy hace falta **`material3 1.5.0-beta01`**.

Stable sin opt-in en 1.5.0-beta01: `MaterialExpressiveTheme`, `MotionScheme` (+`expressive()`/`standard()`), `ButtonGroup`, `FloatingToolbar`/`Horizontal`/`Vertical`, `SplitButtonLayout`, `expressiveLightColorScheme`.

### ✅ B5 — Dependencias manuales con audit de agente

Política válida para una dependencia pineada a beta. Sugerencia no bloqueante: un recordatorio automático en modo *«solo avisar, no abrir PR»*, para no olvidarse de reevaluar la beta.

### ✅ C1 — ktlint + detekt vía Podman CI local

Dos correcciones necesarias para que la combinación funcione:

```
⚠️  ktlint y detekt AMBOS traen reglas de formato → se pelean.
    → Desactivar las formatting rules de detekt.
      ktlint formatea.  detekt vigila complejidad y corrección.
      Separación estricta de responsabilidades.

⚠️  Podman rootless NO está documentado por Google.
    Es práctica de comunidad, no vendor-supported. Para reproducibilidad:
      · imagen pineada por DIGEST, no por tag
      · GRADLE_USER_HOME en bind mount
        (si no, caché fría en cada run)
      · dimensionar org.gradle.jvmargs Y kotlin.daemon.jvmargs juntos
        — son 2 JVMs y revientan el cgroup del contenedor
      · subir fs.inotify.max_user_watches o usar --no-watch-fs
```

### ✅ C2 / C3 / C4 — `.editorconfig` con 4 espacios, `.gitattributes` con `eol=lf`

Confirmados. `ktlint` lee `.editorconfig`, así que es la fuente de verdad del formato.

### ⚠️ D2 — Vocabulario spook: la regla de partición

La personalidad sobrenatural es buena, pero **va en las strings, no en los identificadores**.

```
STRINGS (flavor permitido)
  "Los metadatos han sido exorcizados"
  "Se encontró una fecha de captura"
  "Se detectó una firma de cámara"

IDENTIFICADORES (precisión obligatoria)
  MetadataStripper        no  GhostExorcist
  CaptureTimestampTag     no  PhantomMoment
  IsoBmffRewriter         no  WraithBox
  EmlVint                 no  SpecterVint
```

**Por qué:** `Ghost` / `Phantom` / `Specter` / `Wraith` como nombre de clase hace que un grep por el dominio del problema tarde más, y los mensajes de error técnicos tienen que ser precisos, no creativos.

**Pendiente:** armar el **glosario de 6–8 términos sobrenaturales** y fijar la regla de qué entra en string y qué entra en identificador.

---

## Matriz de toolchain verificada (2026-10-10)

Reemplaza la tabla obsoleta de [H6.b](#h6b--matriz-de-dependencias).

| Componente | Versión verificada | Nota |
|---|---|---|
| Android Gradle Plugin | **8.13.2** | La única que se ha probado **configurando** con el toolchain actual. AGP 9.4.1 exige Gradle ≥ 9.6 y ni siquiera configura: su Kotlin integrado busca `BaseVariant`, que AGP 9 borró. Ver `odd/tasks/app-blocker.md`. |
| Gradle | **9.5.1** | Bajado desde 9.8.1 por decisión del owner el 2026-10-16, con el gate entero verde verificado. 9.5 es el último Gradle que AGP 8 acepta. |
| Kotlin | **2.4.21** | Con AGP 8 **no** funciona: `AgpWithBuiltInKotlinAppliedCheck` carga `BaseExtension`, que AGP 8 borró. Medido, no supuesto. |
| JDK de build | **21 (LTS)** | Dentro de todas las bandas soportadas |
| `jvmTarget` / Java level | **17** | Techo oficial Android |
| material3 | **1.5.0-beta01** | Requerido para Expressive estable |
| exifinterface | **1.4.2** | Escribe JPEG, PNG, WebP |

| JDK | Veredicto |
|---|---|
| 21 (LTS) | ✅ **Elegido** |
| 25 | Funciona (fix en AGP 9.5.0-alpha09) pero no aporta nada en el dispositivo |
| 26 | Dentro del rango de Gradle; no aporta nada en el dispositivo |
| 27 | ❌ Gradle 9.8.0 lo soporta, **AGP 9.4 no lo ha testeado** |

**No verificado:** `jdksupport.dev` no resolvió desde este entorno. No se usó nada de esa fuente.

---

## Orden de ejecución al cerrar la ronda pendiente

**Estado:** 36 de 37 ítems cerrados. Queda **uno solo abierto**.

| # | Paso | Bloqueado por |
|---|---|---|
| 1 | **`minSdk`: 26 o 29** — recomendación 26 | owner |
| 2 | Crear repo, `LICENSE` (Apache-2.0; histórico, corregido en #24 a The Unlicense), `.editorconfig`, `.gitattributes`, `gradle/libs.versions.toml` | #1 |
| 3 | **`odd/tasks/iso-bmff-engine.md`** — feature doc ODD, antes del primer write | #1 |
| 4 | **Fase 0 / spike**: parser ISO-BMFF mínimo + los 3 tests empíricos (B9 IFD1, SEI, round-trip de caja) | #3 |
| 5 | Escribir `CONTRIBUTING.md` con la política de cero-analytics y el glosario spook | #4 |
| 6 | Release v0.x en GitHub Releases · metadata de F-Droid al llegar a v1 | — |

### Tests empíricos del spike (Fase 0) — no negociables

```
T1 · B9 IFD1
     JPEG de cámara sintético con GPS en IFD0 → correr el stripper
     → grep -c "GPS" sobre el ARCHIVO DE SALIDA en crudo
     → si > 0, el leak del thumbnail embebido es real

T2 · SEI en mdat
     MP4 con NAL SEI inyectado + stsz coherente
     → eliminarlo quirúrgicamente → reproducir con ffprobe y con el decoder de Android
     → si A.2 se rompe, cae la Fase 3 entera (ver B5)

T3 · Round-trip de caja
     escribir una caja ISO-BMFF → releerla → igualdad byte a byte
     es el test que habilita TDD estricto en data/iso (decisión E4)
```

### Nota de cierre de la ronda del 2026-10-11

**E4** (alcance de TDD) y **H2** (CHANGELOG) no figuraron en la lista explícita del owner; se aplicó el default propuesto en ambos casos. Ambos son reversibles con una línea.

**Artículo 8:** las 9 correcciones de la [Revisión Crítica](#revisión-crítica) estánettled y son parte del contrato de diseño. `stsz`/`stz2` (B4) entra al alcance de la Fase 1 aunque el informe original no lo mencionara.