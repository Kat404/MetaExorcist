# `:app` — SAF y la pantalla mínima (issue #20, parte 2)

> Objetivo: el primer camino que un usuario puede recorrer en la app —elegir un fichero por SAF,
> limpiarlo con `:core` y recibir el resultado en un documento nuevo— sin tocar el original, sin
> permisos y verificado sin teléfono. Rama `feat/app-saf-screen`; una unidad revisable, un commit;
> runner `just qa`.
>
> **Origen de la especificación:** issue #20 del repositorio, texto verbatim abajo; specs S4, S6 y S7
> de [`core-and-app.md`](./core-and-app.md); y la respuesta del owner por `question` el 2026-12-14.

## Specs

- **S1** · Del owner, respuesta a la `question` del 2026-12-14, verbatim:

  > #20 parte 2 — SAF + pantalla (Recommended)

  Y la descripción con la que se ofreció:

  > Lo que queda del corte vertical de :app tras el vocabulario (PR #76): Activity con selector SAF
  > (OpenDocument/CreateDocument), pantalla mínima elegir → progreso → resultado, llamada a
  > Exorcist.sanitize con streams de ContentResolver, copia a documento nuevo sin tocar el original;
  > pruebas JVM del ViewModel, assembleDebug y qa-manifest. Los criterios que exigen teléfono siguen
  > en #21.

- **S2** · De la issue #20, «Qué hay que hacer», verbatim:

  > 1. Crear `:app` con `AndroidManifest.xml`, una `Activity` y **cero permisos**.
  > 2. Selector de ficheros con SAF (`ActivityResultContracts.OpenDocument` / `CreateDocument`).
  > 3. Llamar a `Sanitizer.sanitize` con `ContentResolver.openInputStream` / `openOutputStream`.
  > 4. Una pantalla mínima: fichero elegido → progreso → resultado (formato manejado o error de dominio).
  > 5. Manejo de errores con el vocabulario de `SanitizationException` (`UnsupportedFormat`, `FormatNotYetSupported`, `MalformedFile`, `ReadFailed`), sin filtrar excepciones crudas al usuario.

- **S3** · De la issue #20, «Criterios de aceptación», los que se pueden verificar sin teléfono:

  > - [ ] `:app:assembleDebug` produce un APK instalable.
  > - [ ] `aapt dump permissions` sobre el APK no muestra **ningún** permiso.
  > - [ ] El fichero original **no** se modifica: la salida va a un documento nuevo.

- **S4** · De `core-and-app.md` §S6, verbatim:

  > La app se declara **cero permisos en runtime**. El acceso a ficheros va por el Storage Access
  > Framework, así que el usuario elige y la app nunca pide `READ_EXTERNAL_STORAGE`.

  Ejecutado por `just qa-manifest`.

- **S5** · De `core-and-app.md` §S7 (modo copia), verbatim:

  > Se eliminan los metadatos y se guardan en formato `<nombre-de-la-foto>-cleaned/exrcsd-.<extension>`
  > SIN borrar ni modificar el archivo original

  y el sufijo elegido por el owner:

  > El sufijo es **`-cleaned`** […] Si ya existe un `-cleaned`, se numera en vez de sobrescribir el
  > fichero de otra ejecución.

- **S6** · De `core-and-app.md` §S4, verbatim:

  > Todo error que sale de la fachada es un **tipo del dominio**, traducible a un mensaje en español,
  > sin okio ni `IndexOutOfBoundsException` ni `OutOfMemoryError` llegándose al usuario.

  La traducción ya existe en `UserMessage` (A1b). Esta unidad la usa y registra lo que no es dominio.

- **S7** · **Asunción** (el código manda sobre la issue, 2026-12-14): la issue #20 se escribió el
  2026-12-08 y decía que un JPEG mostraría «todavía no soportado». El saneador JPEG se cerró el
  2026-12-09 (`J3`), así que hoy JPEG e ISO-BMFF se limpian y el único `FormatNotYetSupported` es
  HEIF (`ISO-1.7`). Los criterios que exigen un teléfono viven en la issue #21 y no se tocan aquí.

## Fuera de alcance (explícitamente)

| No | Por qué |
|---|---|
| Modal por tanda y omisión persistente (`A3`) | Su unidad; aquí no hay consentimiento que pedir todavía |
| Los dos modos y el replacement (`A4`, `A6`) | Riesgo de datos y SAF escribible; van después de la modal (`A3`) |
| Cancelar en la modal (`A5`) | No hay modal en esta unidad |
| Verificación en dispositivo (#21) | Requiere teléfono/emulador: #20 lo parte y deja aquí lo verificable en JVM |

## Superficie de edición autorizada

```
odd/tasks/app-saf-screen.md
odd/tasks/core-and-app.md
app/src/main/**
app/src/test/**
app/build.gradle.kts
app/src/main/AndroidManifest.xml
gradle.properties
gradle/libs.versions.toml
gradle/verification-metadata.xml
tools/qa-manifest.py
```

## Tasks

| ID | Tarea | Spec | Ruta | Estado |
|---|---|---|---|---|
| `T1` | `OutputName` y `CleanFile` en Kotlin puro: nombre `-cleaned`, estados del resultado, cierre de streams y traducción de errores, con pruebas JVM (RED antes que GREEN) | S2, S5, S6 | inline | ✅ **Hecho 2026-12-14** — 10 pruebas propias + 8 probes del verificador (`CleanFileProbesTest`) |
| `T2` | `MainActivity`: SAF con `OpenDocument`/`CreateDocument`, pantalla mínima elegir → progreso → resultado, streams de `ContentResolver` hacia `Exorcist.sanitize` | S1, S2, S3, S4 | inline | ✅ **Hecho 2026-12-14** — `MainActivity`, manifest con launcher y cero permisos |
| `T3` | Dependencia `androidx.activity:activity-ktx` + `gradle/verification-metadata.xml` regenerado con `--refresh-dependencies` | S1, S3 | inline | ✅ **Hecho 2026-12-14** — metadata +279 líneas; `android.useAndroidX=true` |
| `T4` | Checks: `just test`, `just build`, `just qa-manifest`, `just qa`; verificación independiente por ser riesgo alto | S3, S4 | inline | ✅ **Hecho 2026-12-14** — `just qa` verde; aapt sin permisos |

**Declaración de ruta**: inline. La unidad la escribe el orquestador (un solo flujo, sin unidades
paralelas). La verificación independiente se dispara por la línea `Risk:` (items 1 y 2).

## Risk

Risk: item 1 (datos del usuario: el original no se modifica, la salida va a documento nuevo) y
item 2 (seguridad: SAF, permisos, ficheros del usuario).

## Checks aplicables

```bash
just test                # incluye :app:testDebugUnitTest
just build               # :app:assembleDebug
just qa-manifest         # cero permisos
just qa                  # gate completo antes de cerrar la unidad
```

## Progreso

### Work unit — #20 parte 2: SAF y la pantalla mínima (2026-12-14)

**Qué**: la app ya tiene el primer camino completo sin teléfono: `MainActivity` elige un fichero con
`OpenDocument`, sugiere `<nombre>-cleaned.<ext>` en `CreateDocument`, corre `CleanFile` sobre los
streams de `ContentResolver` y enseña progreso y resultado. El original se abre sólo para leer; la
salida va a un documento nuevo.

**Medido**:
- **RED antes que GREEN**: `:app:compileDebugUnitTestKotlin` falló por `OutputName` y `CleanFile`
  inexistentes; tras implementarlos, `:app:testDebugUnitTest --rerun-tasks` corre **24 pruebas**
  (`CleanFileTest` 6, `CleanFileProbesTest` 8, `OutputNameTest` 4, `UserMessageTest` 6), 0 fallos.
- `just qa` completo **en verde**: suite, `qa-playback`, `qa-tools`, `test-sdk`, `qa-oracle`,
  `qa-image`, `qa-sei`, `qa-manifest` y `build`.
- `just qa-manifest`: ✓ cero permisos en runtime.
- `aapt dump permissions app-debug.apk`: sólo `package: com.metaexorcist.app`, sin permisos.
- El APK debug pesa 6.5 MB y `:app:assembleDebug` queda verde.

**Dos hallazgos del camino**:
1. `androidx.core` fusiona en el manifest su permiso propio de firma
   `com.metaexorcist.app.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION`. No es un permiso del sistema,
   pero `aapt dump permissions` lo cuenta y el criterio de #20 dice *ningún permiso*. Se retira del
   manifest fusionado con `tools:node="remove"` en el manifest de la app; la app no registra
   receptores. Si una unidad futura usa `ContextCompat.registerReceiver` con
   `RECEIVER_NOT_EXPORTED`, hay que revisitar esa retirada.
2. `tools/qa-manifest.py` contaba esa directiva `tools:node="remove"` como una declaración; ahora
   ignora un nodo marcado para eliminar. `ruff check`, `ruff format --check` y `ty check` limpios.

**No es de esta unidad**: la modal por tanda (`A3`), el modo replacement y su sobrescritura (`A4`,
`A6`) y la verificación en dispositivo (#21). `pendingInput` vive en la Activity y no sobrevive a
muerte de proceso (comentado con `shortcut:`); se moverá cuando `A3` necesite persistir la tanda.

**Verificación independiente (2026-12-14, `gentle-ai-verify`)**: **sin bloqueadores**; S1–S7 en
PASS. Repruebas propias en scratch: 42/42 PASS en casos borde de `CleanFile`/`OutputName`, y
`qa-manifest` falla contra declaraciones reales (`uses-permission`, `uses-permission-sdk-23`,
`tools:node="replace"`, `tools:node="merge"`) e ignora sólo `tools:node="remove"`. Sus 8 probes se
añadieron como `CleanFileProbesTest`. De sus avisos menores: (1) `displayName` ahora envuelve
`ContentResolver.query` con `runCatching` y cae al último segmento del URI si el proveedor falla;
(2)-(5) se aceptan y quedan registrados (numeración de un sufijo desbordado, número de copias
resuelto por el proveedor SAF, `openInput`/`openOutput` como plumbing, y rotación/muerte de proceso
en `shortcut:`). Queda sin ejecutar teléfono/emulador y un `just ci` en frío (fuera de alcance,
#21).

### Correcciones de CodeRabbit al PR #80 (2026-12-15)

**Inline y arquitectura, todos atendidos**:
- `MainActivity`: la entrada elegida se guarda en `onSaveInstanceState` y se restaura en `onCreate`;
  `CleanViewModel` (retenido por rotación) posee el worker, la pasada y el resultado, así que rotar
  mientras el picker o la limpieza están abiertos no pierde la selección, no lanza una segunda
  pasada y no descarta el resultado. Si el proveedor rechaza la escritura y `CreateDocument` ya creó
  el destino, el fallo intenta `DocumentsContract.deleteDocument`; si no puede, nombra el archivo
  que queda.
- `OutputName`: el sufijo se parsea con `BigInteger`; `2147483647` pasa a `2147483648` en vez de
  desbordar a negativo o reiniciar a 2 (prueba en `OutputNameTest`).
- **Recuperación tras muerte de proceso** (hallazgos de las re-revisiones): `RecoveryTracker` guarda
  un registro durable (`commit()`, off-main) **por identidad** (URI de salida → nombre) antes de
  limpiar; el aviso no consume el registro hasta que el usuario empieza trabajo nuevo; las
  actualizaciones se serializan y cada borrado usa la identidad, así que una copia con el mismo
  nombre en otra carpeta no borra el aviso de otra. Si la escritura durable falla, no se limpia.
  `RecoveryTest` cubre identidad, durabilidad, no-consumo temprano y limpieza selectiva.
- **Bytes rechazados nunca llegan al proveedor**: la limpieza de un archivo se hace primero a un
  temporal privado y sólo si la fachada aceptó el veredicto se copia al documento del proveedor;
  un rechazo (p. ej. fMP4) deja el documento vacío, que se intenta borrar.
- **Puerta de permisos**: comprueba los manifests fusionados **debug y release** (el release puede
  añadir `INTERNET`); `just qa-manifest` genera ambos antes de comprobarlos.
- `tools/qa-manifest.py`: sólo ignora `tools:node="remove"` sin `tools:selector` (un remove con
  selector no prueba ausencia porque otra librería puede re-añadir el permiso; sondeado: remove sin
  selector → `[]`, remove con selector → falla, declaración real → falla). Además comprueba el
  **manifest fusionado** del APK; `just qa` construye antes de ejecutar la puerta.
- `data-iso` + `:core`: `IsoBmffFileSanitizer` gana `sanitizeReporting`/`sanitizeSeekableReporting`
  (devuelven si hubo `moov` y no hubo `moof`) y la fachada rechaza ISO-BMFF sin `moov` o con
  `moof` top-level con `FormatNotYetSupported(ISO_BMFF)` en vez de reportar como limpia una copia
  intacta. `FragmentRefusalTest` cubre las dos rutas; `data-iso/api/data-iso.api` actualizado con
  las dos firmas nuevas (`just api`).

**Medido**: `:core:test` 96 pruebas (3 nuevas; 99 con los probes del verificador), `:app:testDebugUnitTest`
28 (una nueva + 3 de recuperación), `just qa` completo en verde, `just qa-manifest` ✓ sobre fuente y
manifest fusionado, y `just ci-gate` también ejecuta `qa-manifest` tras `build`.

## Log

- **L1** — 2026-12-14, el owner eligió por `question` la pieza siguiente: **#20 parte 2 — SAF +
  pantalla**; la parte 1 (vocabulario `UserMessage`) ya estaba en `main` vía PR #76.
