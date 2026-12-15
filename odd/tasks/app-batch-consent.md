# `:app` — modal por tanda, omisión persistente y cancelar no-op (A3 + A5)

> Objetivo: una tanda de ficheros se elige de una vez, se confirma **una vez** con una modal que dice
> qué va a pasar y cuántos, la omisión se guarda en ajustes **sólo para modo copia**, y cancelar no
> hace absolutamente nada. Tras aceptar, el usuario elige una carpeta SAF y cada salida se crea como
> `<nombre>-cleaned.<ext>`, numerada si ya existe. Rama `feat/app-batch-consent`, apilada sobre
> `feat/app-saf-screen` (PR #80); un commit; runner `just qa`.
>
> **Origen de la especificación:** S8, S9 y S7 de [`core-and-app.md`](./core-and-app.md); y la
> respuesta del owner por `question` el 2026-12-14.

## Specs

- **S1** · Del owner, respuesta a la `question` del 2026-12-14, verbatim:

  > A3 + A5 completas: tanda y carpeta SAF (Recommended)

  Y la descripción con la que se ofreció:

  > Multi-selección de entradas con OpenMultipleDocuments, una modal por tanda que dice qué pasará y
  > cuántas, "omitir" persistente en ajustes solo para modo copia (S9), cancelar = no-op absoluto
  > (A5). Tras aceptar, el usuario elige una carpeta con OpenDocumentTree y cada salida se crea como
  > <nombre>-cleaned.<ext>, numerada si ya existe. Lógica pura con pruebas JVM; lo que toca SAF/árbol
  > se verifica en #21. Rama nueva apilada sobre feat/app-saf-screen.

- **S2** · De `core-and-app.md` §S8, verbatim:

  > No será posible cancelar a la mitad, a cambio daremos modales de confirmación para evitar que el
  > usuario limpia metadatos sin su consentimiento exclusivo. Esto se aplicará para cualquier tipo de
  > archivo. El usuario podrá omitir esta modal en las configuraciones de la app

  Y el alcance aclarado por el owner el mismo día:

  > Y el owner aclaró el alcance el mismo día: **una modal por tanda**, no por fichero. Con cincuenta
  > fotos seleccionadas aparece una que dice qué va a pasar y cuántas, se contesta una vez y adelante.
  > La omisión se guarda en ajustes y es persistente.

- **S3** · De `core-and-app.md` §S8, verbatim, cancelar:

  > **Cancelar en la modal es un no-op real.** Nada se abre, nada se lee, nada se escribe, y el usuario
  > vuelve a donde estaba. Concretamente: el motor no se instancia, no se pide permiso de escritura, no
  > se crea el temporal y no se toca el original. Es la única salida que hay antes de empezar, así que su
  > efecto tiene que ser completo: no puede quedar un fichero a medio escribir ni un temporal huérfano.

- **S4** · De `core-and-app.md` §S9, verbatim:

  > La omisión de la modal **solo existe para el modo copia**. En modo replacement se borra el
  > fichero original, y un consentimiento que el usuario ya dio en el pasado no vale para borrar una
  > foto nueva. Es lo que significa "sin su consentimiento exclusivo".

- **S5** · De `core-and-app.md` §S7, verbatim, sufijo y numeración:

  > Se eliminan los metadatos y se guardan en formato `<nombre-de-la-foto>-cleaned/exrcsd-.<extension>`
  > SIN borrar ni modificar el archivo original

  > El sufijo es **`-cleaned`** […] Si ya existe un `-cleaned`, se numera en vez de sobrescribir el
  > fichero de otra ejecución.

- **S6** · **Asunción** (owner eligió el mecanismo al aprobar S1): el destino de la tanda es una
  carpeta SAF elegida con `OpenDocumentTree`; la app lista los nombres existentes, numera los
  conflictos y crea cada documento con `DocumentsContract.createDocument`. Los ajustes son una casilla
  persistente (SharedPreferences) en la pantalla principal. Lo que toca SAF/árbol se verifica en
  dispositivo (#21); la lógica de consentimiento, flujo, nombres y resumen se verifica en JVM.

## Fuera de alcance (explícitamente)

| No | Por qué |
|---|---|
| Implementar el modo replacement (`A4`) | Su unidad; aquí `SaveMode.REPLACEMENT` existe sólo para la política de consentimiento (S4) |
| Fichero no escribible en replacement (`A6`) | Su unidad |
| Verificación en dispositivo (#21) | Requiere teléfono/emulador |
| Pantalla de ajustes completa | La omisión vive en una casilla persistente de la pantalla principal |

## Superficie de edición autorizada

```
odd/tasks/app-batch-consent.md
odd/tasks/core-and-app.md
app/src/main/kotlin/com/metaexorcist/app/**
app/src/test/kotlin/com/metaexorcist/app/**
app/src/main/AndroidManifest.xml
```

## Tasks

| ID | Tarea | Spec | Ruta | Estado |
|---|---|---|---|---|
| `T1` | Lógica pura: `SaveMode`, `ConsentSettings`, `BatchFlow` (pide/omite/cancelar) y `OutputName.available` con numeración contra nombres existentes, con pruebas JVM (RED antes que GREEN) | S2, S3, S4, S5 | inline | ✅ **Hecho 2026-12-14** — `BatchFlowTest` 7 + `OutputNameTest` 6 |
| `T2` | `BatchSummary` y `BatchItem`: resumen por tanda sin filtrar excepciones crudas, con pruebas JVM | S2 | inline | ✅ **Hecho 2026-12-14** — `BatchSummaryTest` 5 |
| `T3` | `MainActivity`: `OpenMultipleDocuments`, modal única por tanda, casilla de ajustes persistente, cancelar no-op, `OpenDocumentTree` y creación de documentos numerados | S1, S2, S3, S4, S5, S6 | inline | ✅ **Hecho 2026-12-14** — `MainActivity` + `PreferenceConsentSettings` |
| `T4` | Checks: `just test`, `just build`, `just qa-manifest`, `just qa`; verificación independiente por riesgo alto | S1, S2 | inline | ✅ **Hecho 2026-12-14** — `just qa` verde; 43 pruebas de app; verificador sin bloqueadores |

**Declaración de ruta**: inline. Un solo flujo; sin unidades paralelas. Verificación independiente
por la línea `Risk:`.

## Risk

Risk: item 1 (datos del usuario: copias sin tocar el original, numeración sin sobrescribir) y item 2
(seguridad: SAF, permisos, consentimiento persistente y ficheros del usuario).

## Checks aplicables

```bash
just test                # incluye :app:testDebugUnitTest
just build               # :app:assembleDebug
just qa-manifest         # cero permisos
just qa                  # gate completo antes de cerrar la unidad
```

## Progreso

### Work unit — A3 + A5: modal por tanda, omisión persistente y cancelar no-op (2026-12-14)

**Qué**: la app selecciona varios ficheros con `OpenMultipleDocuments`, hace **una** modal por tanda
(salvo que la omisión esté guardada en ajustes y el modo sea copia), pide una carpeta con
`OpenDocumentTree` y crea cada salida como `<nombre>-cleaned.<ext>` numerada contra los nombres que ya
hay en la carpeta. Cancelar la modal (botón, atrás o tocar fuera) olvida la tanda y no pide carpeta
ni abre nada.

**Medido**:
- **RED antes que GREEN**: `:app:compileDebugUnitTestKotlin` falló por `ConsentSettings`, `BatchFlow`,
  `BatchStep`, `SaveMode`, `BatchSummary` y `OutputName.available` inexistentes; después
  `:app:testDebugUnitTest` corre **43 pruebas** (`BatchFlowTest` 7, `BatchSummaryTest` 5,
  `CleanFileProbesTest` 8, `CleanFileTest` 6, `OutputNameTest` 6, `UserMessageTest` 6,
  `VerifyProbesTest` 5), 0 fallos.
- `just qa` completo **en verde**.
- `just qa-manifest`: ✓ cero permisos en runtime; `aapt dump permissions`: sólo `package`.
- `:app:assembleDebug` verde.

**Decisiones de diseño**:
- `BatchFlow` es Kotlin puro con `SaveMode` y `ConsentSettings` inyectables: el test prueba que una
  omisión guardada **no** salta la modal en `REPLACEMENT` (S9) y que cancelar devuelve `Idle` sin
  dejar nada que limpiar (A5). La Activity sólo ejecuta comandos SAF.
- `OutputName.available` numera contra los nombres existentes (`-2`, `-3`…) sin sobrescribir; un
  documento creado antes de que falle la limpieza se añade al conjunto para no reutilizar su nombre.
- `PreferenceConsentSettings` guarda la omisión en SharedPreferences privadas; la casilla está en la
  pantalla principal bajo «Ajustes». La omisión sólo se ofrece para copia.
- Lo que toca SAF/árbol/rotación no se puede verificar en JVM y queda para #21; el estado de la
  tanda/diálogo no sobrevive a rotación (comentado con `shortcut:`).

**Verificación independiente (2026-12-14, `gentle-ai-verify`)**: **sin bloqueadores**; S1–S6
cumplidos (S4/S5/S9/A5 con probes propios: 5/5). Sus 5 probes quedan como `VerifyProbesTest` y se
endureció `BatchFlow.accepted()` para devolver `Idle` si no queda tanda tras cancelar. Avisos
menores registrados: ciclo de vida del `AlertDialog` en rotación (en `shortcut:`, #21), fallo de
creación/`getType` reportado como `ReadFailed` sin log, documento vacío si la limpieza falla después
de crearlo (pre-existente de A2a), redacción de la modal para replacement (cuando llegue A4) y el
desbordamiento de numeración patológica ya registrado en A2a. Sin teléfono/emulador y sin `just ci`
en frío (fuera de alcance).

### Correcciones de CodeRabbit al PR #81 (2026-12-15)

- **Informe desplazable**: el resumen vive en un `ScrollView` con peso 1; los controles (botón y
  ajustes) quedan fuera y siguen alcanzables con cientos de fallos.
- **Propiedad de la tanda entre recreaciones**: `MainViewModel` (`AndroidViewModel`) posee el
  `BatchFlow`, los Uri pendientes, el worker único y los resultados. Rotar con la modal, el selector
  de carpeta o el lote abiertos conserva la tanda y re-muestra la modal; no se crea un segundo worker
  que pudiera duplicar documentos con una instantánea vieja de nombres. `onCleared` marca
  `cancelled` y para el worker (no crea más documentos tras salir); atrás queda bloqueado mientras
  se limpia porque S8 prohíbe cancelar a mitad. Muertes de proceso/rotación de diálogo quedan para
  #21.
- **Nombres de display duplicados**: `BatchItem` lleva también `outputName`; `BatchSummary` numera
  cada línea de fallo y muestra `entrada -> salida` cuando difieren, distinguiendo dos entradas con
  el mismo nombre.
- **Salida fallida**: si la limpieza de copia falla tras `CreateDocument`, se intenta
  `DocumentsContract.deleteDocument`; si se borra se libera el nombre para la siguiente, y si no se
  puede borrar el mensaje nombra el archivo que queda.
- **Overflow**: `OutputName.available` también usa `BigInteger`; `VerifyProbesTest` actualizado al
  comportamiento nuevo.
- **Recuperación tras muerte de proceso**: el `MainViewModel` de la tanda usa `RecoveryTracker`
  durable por identidad (del PR #80) con un marcador de operación antes de crear el documento; al
  crearlo lee el **nombre real** que devuelve el proveedor y registra ese URI/nombre para la reserva,
  el resumen y el aviso (`RecoveryTest`). La tanda pendiente (ids, modo, fase de carpeta) se guarda y
  restaura con el estado de instancia (`saveState`/`restoreState`), así que una recreación de proceso
  con el selector de carpeta abierto aún completa la tanda; cancelar la modal olvida la tanda.
- **Sin bytes rechazados en el proveedor**: la copia limpia primero a un temporal privado y sólo si
  la fachada aceptó se copia al documento; el corte de cancelación se comprueba justo antes de
  `createDocument`.
- **Medido**: `:app:testDebugUnitTest` pruebas en verde (incluye `CleanViewModel` eliminado y
  `MainViewModel` en su lugar); `just qa` completo en verde; `just qa-manifest` ✓ sobre fuente y
  manifest fusionado.

### Avisos menores de CodeRabbit (2026-12-15, rama `fix/coderabbit-minors`)

- **Staging**: los temporales de limpieza viven en `noBackupFilesDir` (`Staging.newFile`), no en
  `cacheDir` (que Android puede evacuar), y `Staging.cleanOrphans` borra al arrancar sólo los
  `metaexorcist-*.tmp` de más de 24 h (nunca los activos ni otros ficheros; `StagingTest`).
- **Cierre de streams**: el sink del proveedor se abre dentro de su `use` antes de abrir la fuente
  temporal, en `MainViewModel.copyToDocument` y en `ReplaceFile`, para que ambos se cierren aunque
  la apertura de la fuente falle.
- **Recuperación selectiva**: `RecoveryTracker.beginWork()` borra únicamente las identidades que
  `initialNotice()` reportó, preservando registros añadidos después (`RecoveryTest`).
- **Fallo al registrar el documento real**: si `markPending(actual)` no se confirma, se reserva el
  nombre real y se usa `finishFailure` (borra la salida o informa del resto con su nombre); la
  marca provisional no se borra hasta resolver la limpieza.
- **Aviso conservado al restaurar**: `restoreState` ya no sustituye el aviso de recuperación por
  `Idle`/modal; lo muestra en `Done` o como prefijo de la confirmación, y `beginWork` sólo lo
  consume tras mostrarse.
- **Limitación conocida (trivial)**: `OpenDocumentTree` no permite elegir la raíz de Descargas en
  Android 11+ con `targetSdk 36`; el usuario elige una carpeta/subcarpeta o mueve la copia.
- **Aviso obsoleto**: `recoveryNotice` se limpia al comenzar trabajo nuevo (`beginWork`), así que
  una rotación posterior no vuelve a mostrar el aviso de una limpieza ya reconocida.
- **Medido**: 75 pruebas de app en verde (incluye `StagingTest` 3, `RecoveryTest` 5 y
  `ReplaceFileTest` 8 con el cierre de sink), `just qa` completo en verde, `qa-manifest` ✓ debug+release.

## Log

- **L1** — 2026-12-14, el owner eligió por `question` **A3 + A5 completas: tanda y carpeta SAF**;
  selección múltiple, modal única, omisión persistente solo en copia, cancelar no-op, y carpeta SAF
  como destino de la tanda.
