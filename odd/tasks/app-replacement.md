# `:app` — modo replacement sobre el destino elegido y no escribible se salta (A4 + A6)

> Objetivo: el usuario puede elegir reemplazar el contenido del original en vez de crear una copia
> limpia; el replacement actúa **solo** sobre los ficheros que eligió (nunca barre una carpeta) y su
> consentimiento siempre se pide (S9); si el proveedor no permite escribir, **ese fichero se salta y
> se informa al final con su motivo** (S11). Rama `feat/app-replacement`, apilada sobre
> `feat/app-batch-consent` (PR #81); un commit; runner `just qa`.
>
> **Origen de la especificación:** S7, S9, S10 y S11 de [`core-and-app.md`](./core-and-app.md); y la
> respuesta del owner por `question` el 2026-12-14.

## Specs

- **S1** · Del owner, respuesta a la `question` del 2026-12-14, verbatim:

  > A4 + A6 — modo replacement completo (Recommended)

  Y la descripción con la que se ofreció:

  > Siguiente en el plan tras A3/A5: implementa el modo replacement (S10: solo sobre los destinos
  > elegidos, nunca barriendo carpeta) y A6 (S11: fichero no escribible se salta y se informa con su
  > motivo). Incluye selector de modo en la UI, consentimiento siempre obligatorio en replacement
  > (S9), resumen por tanda y pruebas JVM. Rama nueva apilada sobre feat/app-batch-consent.

- **S2** · De `core-and-app.md` §S7, verbatim (replacement):

  > Se eliminan los metadatos, se elimina el archivo original y se guarda el nombre exactamente a
  > como estaba el archivo original (mismo comportamiento que mat2 --inplace)

  Y la tabla de modos:

  > | **replacement** | el nombre exacto del original, formato exacto | **Lo borra**, igual que `mat2 --inplace` |

- **S3** · De `core-and-app.md` §S9, verbatim:

  > La omisión de la modal **solo existe para el modo copia**. En modo replacement se borra el
  > fichero original, y un consentimiento que el usuario ya dio en el pasado no vale para borrar una
  > foto nueva. Es lo que significa "sin su consentimiento exclusivo".

- **S4** · De `core-and-app.md` §S10, verbatim:

  > El modo replacement **solo se ofrece sobre el destino que el usuario eligió**, nunca barriendo una
  > carpeta. Una app FOSS que borra ficheros de galería sin que se lo hayan pedido es exactamente el
  > software que la gente no instala.

- **S5** · De `core-and-app.md` §S11, verbatim:

  > SAF **no tiene API de borrado**. El modo replacement se implementa **sobrescribiendo el contenido
  > del documento a través del Uri escribible**, que deja el mismo nombre en el mismo sitio y el
  > contenido original sustituido: el mismo resultado observable que `mat2 --inplace`. No se pide
  > `MANAGE_EXTERNAL_STORAGE` ni se recorre la galería. El proveedor puede denegar la escritura
  > —algunos servicios en la nube y ciertos medios solo dan lectura—. Cuando pasa, **ese fichero se
  > salta y se informa al final, con su motivo**. No cae solo a modo copia, porque el usuario creería
  > que tuvo replacement y no lo tuvo; y no se bloquea el lote entero, porque entonces un solo fichero
  > de solo lectura impediría limpiar los otros cuarenta y nueve.

- **S6** · **Asunción de implementación**: el replacement limpia primero a un temporal privado
  (`noBackupFilesDir` vía `Staging`) y solo entonces abre el Uri original en escritura (`"wt"`), de modo que un fallo de
  saneado deja el original intacto; si el proveedor deniega abrir la escritura, el resultado es
  `CleanResult.Skipped` con su motivo y el fichero no se toca. La modal en replacement dice que el
  original se reemplaza y que no se puede deshacer. La verificación en dispositivo (SAF real y
  permisos de proveedor) queda en #21.

## Fuera de alcance (explícitamente)

| No | Por qué |
|---|---|
| Verificación en dispositivo (#21) | Requiere teléfono/emulador |
| Verificar escritura sin escribir / borrar documentos vía SAF | SAF no tiene API de borrado confiable; S11 manda sobrescribir |
| Barrido de carpeta o `MANAGE_EXTERNAL_STORAGE` | Prohibido por S4/S5 |
| Copia como fallback silencioso del replacement | Prohibido por S5: sería mentir al usuario |

## Superficie de edición autorizada

```
odd/tasks/app-replacement.md
odd/tasks/core-and-app.md
app/src/main/kotlin/com/metaexorcist/app/**
app/src/test/kotlin/com/metaexorcist/app/**
```

## Tasks

| ID | Tarea | Spec | Ruta | Estado |
|---|---|---|---|---|
| `T1` | `CleanResult.Skipped`, `UserMessage.notWritable()` y `ReplaceFile` (temporal privado → sobrescritura del Uri; no escribible = `Skipped`) con pruebas JVM (RED antes que GREEN) | S2, S5, S6 | inline | ✅ **Hecho 2026-12-14** — `ReplaceFileTest` 7 |
| `T2` | `BatchFlow`/`SaveMode`: redacción de la modal por modo, `SaveMode.asksForFolder`, y `BatchSummary` informa los saltados con su motivo; pruebas JVM | S3, S4, S5 | inline | ✅ **Hecho 2026-12-14** — `BatchFlowTest` 9, `BatchSummaryTest` 6, `UserMessageTest` 7 |
| `T3` | `MainActivity`: selector de modo (copia/replacement), replacement sólo sobre los Uri elegidos (sin carpeta ni barrido), resumen con saltados | S1, S2, S4, S5 | inline | ✅ **Hecho 2026-12-14** — radios copia/replacement + `replaceBatch` |
| `T4` | Checks: `just test`, `just build`, `just qa-manifest`, `just qa`; verificación independiente por riesgo alto | S1, S4 | inline | ✅ **Hecho 2026-12-14** — `just qa` verde; pruebas de app en verde; verificador sin bloqueadores |

**Declaración de ruta**: inline. Un solo flujo. Verificación independiente por la línea `Risk:`.

## Risk

Risk: item 1 (datos del usuario: replacement sobrescribe el original y nunca barre carpeta; el
original queda intacto si el saneado falla) y item 2 (seguridad: SAF, permisos, ficheros del usuario).

## Checks aplicables

```bash
just test                # incluye :app:testDebugUnitTest
just build               # :app:assembleDebug
just qa-manifest         # cero permisos
just qa                  # gate completo antes de cerrar la unidad
```

## Progreso

### Work unit — A4 + A6: replacement sobre el destino elegido y no escribible se salta (2026-12-14)

**Qué**: la pantalla ofrece dos modos (copia por defecto, replacement opcional). En replacement la
modal siempre se pide (S9), dice que el original se reemplaza y que no se puede deshacer, y tras
aceptar se limpia cada Uri elegido a un temporal privado y sólo entonces se sobrescribe el documento
por el Uri escribible. No se pide carpeta ni se recorre ninguna (S10). Si el proveedor niega la
escritura, ese fichero queda `Skipped` con su motivo y el lote sigue (S11/A6); nunca cae en copia.

**Medido**:
- **RED antes que GREEN**: falló la compilación por `SaveMode.asksForFolder`, `CleanResult.Skipped`,
  `UserMessage.notWritable` y `ReplaceFile` inexistentes; después `:app:testDebugUnitTest` corre **62
  pruebas** (`BatchFlowTest` 9, `BatchSummaryTest` 6, `CleanFileProbesTest` 8, `CleanFileTest` 6,
  `OutputNameTest` 6, `ReplaceFileTest` 7, `ReplacementVerifyProbesTest` 8, `UserMessageTest` 7,
  `VerifyProbesTest` 5), 0 fallos.
- `just qa` completo **en verde**; `:app:assembleDebug` verde; `just qa-manifest` ✓; `aapt dump
  permissions`: sólo `package`.

**Decisiones de diseño**:
- `ReplaceFile` reutiliza `CleanFile` hacia un temporal privado (`noBackupFilesDir` vía `Staging`
  tras los avisos de CodeRabbit) y sólo abre el destino en escritura cuando la copia limpia
  completa existe; el temporal se borra siempre (`finally`).
- Un fallo al abrir la escritura (`IOException`/`SecurityException`/`IllegalArgumentException` o
  stream nulo) es `Skipped` con `UserMessage.notWritable`; un fallo de copia a mitad es `Failed`
  `ReadFailed`; un fallo inesperado se registra y recibe el mensaje genérico.
- `BatchSummary` cuenta los limpiados y lista fallidos y saltados con su motivo; los saltados no se
  cuentan como limpiados.
- Lo que toca SAF real/permisos de proveedor/rotación queda para #21. Tras la fusión de las
  correcciones del PR #81, la tanda, el selector de modo, el worker y los resultados viven en
  `MainViewModel` y sobreviven a la rotación; muerte de proceso, permisos de proveedor y SAF real
  siguen en #21.

**Verificación independiente (2026-12-14, `gentle-ai-verify`)**: **sin bloqueadores**; S1–S6
cumplidos (8/8 probes propios, añadidos como `ReplacementVerifyProbesTest`). Avisos/riesgo residual
registrados: un proveedor que deniegue con otra runtime (p. ej. `UnsupportedOperationException`) cae
en `Failed` genérico en lugar de `Skipped` (revisar en #21); un fallo de escritura a mitad de copia
tras abrir el Uri puede dejar el original truncado aunque el mensaje diga «no se ha cambiado nada»
—inherente a la sobrescritura SAF sin reemplazo atómico— (nota para #21); permisos reales de
proveedor y rotación sin verificar en dispositivo (#21). Sin `just ci` en frío (fuera de alcance).

**Integración de las correcciones del PR #81 (2026-12-15)**: esta rama fusiona las correcciones de
`#80` y `#81` (ViewModel retenido, informe desplazable, resumen numerado con `entrada -> salida`,
borrado de salida fallida, rechazo de ISO-BMFF sin `moov`/`moof`, puerta de permisos sobre manifest
fusionado y `ci-gate`). El modo replacement se adapta a `MainViewModel` y conserva su
`ReplacementVerifyProbesTest`; los 66 tests de app quedan en verde.

## Log

- **L1** — 2026-12-14, el owner eligió por `question` **A4 + A6 — modo replacement completo**:
  selector de modo, replacement solo sobre los destinos elegidos, consentimiento siempre obligatorio
  en replacement, fichero no escribible se salta y se informa con su motivo.
