> ## ⚠️ SUPERSEDED — documento histórico
>
> Este es el plan original del proyecto, de octubre de 2026. **No lo sigas.** Describe una
> arquitectura de tres módulos (`:domain` / `:data` / `:ui`), FFmpeg por NDK y `ExifInterface`
> para leer Exif: las tres cosas se **descartaron** después, con la razón medida, y hoy el
> proyecto es un motor ISO-BMFF en Kotlin/JVM puro con un parser de Exif propio.
>
> Lo que sí se conserva de este documento son las decisiones de entonces que siguen en pie; lo
> que se cambió está escrito en [`investigation.md`](../../investigation.md) y en
> [`odd/tasks/iso-bmff-engine.md`](../../odd/tasks/iso-bmff-engine.md) §D3b.
>
> Para el estado real: [`README.md`](../../README.md) y [`odd/tasks/`](../../odd/tasks/).

### 1. Autorización y Alcance

- **Tipo de trabajo:** Propuesta técnica y diseño de arquitectura (Read-only / Planning).
- **Alcance autorizado:** Definición de especificación de software, arquitectura de capas, estrategia de IO/NDK y plan de ejecución modular bajo la metodología **ODD (Organic Driven Development)**.

---

### 2. Clasificación ODD

El trabajo se clasifica como **Substancial**: abarca múltiples componentes de arquitectura (Core NDK, Scoped Storage SAF, MVI en Compose, pipelines CI/CD). Se establece una sección formal de planificación antes de cualquier artefacto de código o scaffolding.

---

### 3. Análisis Crítico e Incertidumbres Técnicas

Antes de trazar módulos, es necesario desmontar dos supuestos comunes en el desarrollo de herramientas de privacidad en Android que suelen provocar bugs en producción:

1. **El mito de "borrar metadatos en memoria" para vídeos:**
   No es viable pasar un stream de vídeo de 2 GB enteramente en memoria RAM sin disparar un `OutOfMemoryError` en el JVM/ART. La sanitización de contenedores MP4/MKV exige trabajar con archivos temporales en `context.cacheDir` usando descriptores POSIX de bajo nivel (`FileDescriptor`), permitiendo que el binario C/C++ de FFmpeg ejecute I/O directo.
2. **La trampa de la rotación EXIF:**
   Si la app se limita a hacer un "wipe" total del bloque EXIF en un JPEG, la imagen perderá el tag `ExifInterface.TAG_ORIENTATION`. Una foto tomada en vertical se renderizará echada en un 90% de los visores externos. La arquitectura debe **extraer la orientación previa, rotar la matriz de píxeles sin pérdida (lossless transform) o reinyectar únicamente el tag de orientación neutra (`ORIENTATION_NORMAL`)**.

---

### 4. Arquitectura del Sistema (Clean Architecture + MVI)

La aplicación adoptará un enfoque de **Clean Architecture** estricto acoplado a **MVI (Model-View-Intent)** en la capa de presentación.

```
┌────────────────────────────────────────────────────────┐
│                   UI / Presentation                    │
│   (Jetpack Compose + M3 Expressive + StateFlow)        │
└───────────────────────────┬────────────────────────────┘
                            │ (MVI Intents / UI States)
                            ▼
┌────────────────────────────────────────────────────────┐
│                      Domain Layer                      │
│   (Use Cases, Contract Interfaces, Data Models)        │
└───────────────────────────┬────────────────────────────┘
                            │ (Inversión de Dependencias)
                            ▼
┌────────────────────────────────────────────────────────┐
│                       Data Layer                       │
│  ├── ExifImageSanitizer   (androidx.exifinterface)     │
│  ├── FFmpegVideoSanitizer (NDK / C-Engine)            │
│  └── SafStorageRepository (ContentResolver / SAF)      │
└────────────────────────────────────────────────────────┘

```

#### A. Capa de Dominio (`:domain`)

Sin dependencias del SDK de Android. Lenguaje Kotlin puro.

- **Modelos:** `MediaItem` (URI, MimeType, Size), `MetadataReport` (Tags detectados: GPS, Camera, Timestamp), `SanitizationResult` (Success, Error, Progress).
- **Contratos:** `ImageSanitizerEngine`, `VideoSanitizerEngine`, `StorageRepository`.
- **Casos de Uso:**
- `SanitizeSingleMediaUseCase`: Identifica MIME Type y delega al motor correspondiente.
- `SanitizeBatchUseCase`: Ejecuta la sanitización concurrente de múltiples archivos controlando el paralelismo con `Coroutines` (`Semaphore` de N hilos para evitar estrangular I/O).

#### B. Capa de Datos (`:data`)

- **Módulo de Imágenes:** Implementa `androidx.exifinterface:exifinterface`. Extrae metadatos XMP/EXIF para auditoría y reescribe el buffer omitiendo bloques APP1/XMP.
- **Módulo de Vídeos (Engine C/NDK):** Envoltorio sobre un binario compilado de FFmpeg optimizado.
- **Comando interno:** `ffmpeg -y -i input.mp4 -map_metadata -1 -map_chapters -1 -c copy output.mp4`
- **Optimización NDK:** Se compila FFmpeg mediante el NDK de Android deshabilitando todos los decodificadores/codificadores pesados de vídeo/audio. Solo se compilan los _muxers/demuxers_ de `mov`, `mp4`, `matroska` y `avi`. Esto reduce el binario NDK de ~40 MB a **~3.5 MB**.

- **Módulo de Almacenamiento (SAF / Scoped Storage):**
- Lee mediante `ContentResolver.openInputStream(uri)`.
- Genera el archivo limpio usando `ActivityResultContracts.CreateDocument` o guardándolo en el directorio de `Media Provider` (Pictures/Cleaned) sin requerir permisos invasivos (`READ_EXTERNAL_STORAGE` / `MANAGE_EXTERNAL_STORAGE`).

#### C. Capa de Presentación (`:app` / `:ui`)

- **Material 3 Expressive:**
- Componentes `androidx.compose.material3` utilizando físicas de movimiento (_Spring Physics_).
- Soporte de _Dynamic Color_ (Monet) ligado al tema del sistema.
- BottomSheet expansible para visualización interactiva de metadatos antes y después de la limpieza.

- **MVI Workflow:**
- `SanitizerIntent`: `SelectMedia`, `SanitizeRequested`, `ShareCleaned`, `ToggleMetadataView`.
- `SanitizerUiState`: `Idle`, `Analyzing`, `Processing(progress: Float)`, `Success(cleanedUri: Uri)`, `Error(reason: Throwable)`.

---

### 5. Plan de Ejecución ODD (Task Checklist)

## Plan de Desarrollo

- [ ] **Fase 1: Módulos Core & Contratos de Dominio**
- [ ] Task 1.1: Configurar proyecto Gradle multimódulo (`:domain`, `:data`, `:ui`).
- [ ] Task 1.2: Definir entidades inmutables y contratos `ImageSanitizerEngine` y `VideoSanitizerEngine`.
- [ ] Task 1.3: Implementar `SanitizeSingleMediaUseCase` con pruebas unitarias en Kotlin puro (Mocks/Stubs).

- [ ] **Fase 2: Engine de Sanitización de Imágenes**
- [ ] Task 2.1: Implementar `ExifImageSanitizer` mediante `androidx.exifinterface`.
- [ ] Task 2.2: Implementar la lógica de lectura y normalización de `ORIENTATION` para prevenir rotaciones indeseadas.
- [ ] Task 2.3: Pruebas de integración con un banco de imágenes JPEG/PNG/WebP con metadatos GPS dummy.

- [ ] **Fase 3: Engine NDK de Vídeo (FFmpeg)**
- [ ] Task 3.1: Configurar script de compilación NDK / CMake para FFmpeg ligero (`arm64-v8a`, `x86_64`).
- [ ] Task 3.2: Implementar wrapper C++/JNI o ejecutar binario NDK seguro pasándole `FileDescriptor` de entrada y salida.
- [ ] Task 3.3: Pruebas de rendimiento en archivos MP4/MKV de >1 GB verificando que la copia del stream tarde <500ms.

- [ ] **Fase 4: Capa de Presentación Material 3 Expressive & SAF**
- [ ] Task 4.1: Implementar `SanitizerViewModel` con flujo MVI (`StateFlow`).
- [ ] Task 4.2: Crear UI con Jetpack Compose usando Material 3 Expressive (Motion, Spring Animations, BottomSheets).
- [ ] Task 4.3: Configurar `intent-filter` en `AndroidManifest.xml` para interceptar la acción de compartir (`ACTION_SEND` y `ACTION_SEND_MULTIPLE`).

- [ ] **Fase 5: i18n, CI/CD y Hardening**
- [ ] Task 5.1: Estructurar `strings.xml` para soporte de traducción y automatización con Weblate.
- [ ] Task 5.2: Configurar reglas R8/ProGuard y compilar APKs divididos por ABI (ABI Splitting) para distribución FOSS en F-Droid/GitHub Releases.

---

### 6. Cierre y Próximo Paso

- **Resultado del diseño:** Arquitectura limpia de 3 capas, soporte para imágenes vía `ExifInterface` y vídeos vía `FFmpeg NDK` comprimido, cumplimiento estricto de Scoped Storage y UI moderna bajo M3 Expressive.
- **Siguiente paso:** Iniciar la **Fase 1** estructurando la configuración de Gradle multimódulo y los contratos de dominio en Kotlin.

¿Te parece bien arrancar con la estructura del módulo `:domain` e interfaces del motor, o prefieres afinar la configuración de la compilación NDK de FFmpeg para el manejo de vídeo primero?
