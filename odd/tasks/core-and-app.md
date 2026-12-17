# Núcleo y app — cerrar una vertical de punta a punta

> Rama `feat/iso-bmff-engine`. Documento **hermano** de `iso-bmff-engine.md` (motor ISO-BMFF) e
> `iso-1-9-sei.md` (cirugía SEI). Este documento manda sobre lo que viene ahora.
>
> **Verificado por última vez el 2026-12-17.** Las filas marcadas «Hecho» están comprobadas contra
> una corrida; las que siguen marcadas como pendientes siguen pendientes. Desde entonces `:core`
> entró bajo detekt, el gate corre en GitHub Actions y el endurecimiento P1 quedó mergeado en PR #93
> (`odd/tasks/pre-release-hardening.md`).
>
> **Origen de la especificación:** medición sobre los fixtures reales y gate completo en verde, más dos
> respuestas del owner el 2026-10-14. Ninguna afirmación técnica sin cifra o sin comando que la sostenga.

## Objetivo

Que exista **un camino completo**: un fichero entra, sale limpio, y hay una prueba de que el medio no
ha cambiado. Todo lo demás es construir encima de ese camino.

Hoy el repo tiene cinco capas de motor y **cero camino**. No hay forma de entregar un fichero a
nadie, porque no existe la fachada ni la aplicación. Eso es lo que este documento arregla.

## Por qué el motor se considera terminado

`:data-iso` es un módulo Kotlin/JVM sin dependencias de Android, y eso es una decisión, no una
casualidad: la suite corre sin SDK, el CI es una imagen sin Android, y un fallo rojo significa que
el parser está mal, nunca que a la máquina le falta algo. Añadir `ExifInterface` al núcleo rompería
las tres cosas, así que la mitad JPEG se hace con **parser propio**.

## Decisiones tomadas (owner, 2026-10-14)

| Decisión | Elección | Consecuencia asumida |
|---|---|---|
| Motor JPEG | **Parser propio, núcleo JVM puro** | Más trabajo y riesgo que usar ExifInterface, a cambio de que la suite siga sin SDK y el núcleo sea reutilizable fuera del móvil |
| Primera vertical | **MP4 primero** | El motor ISO-BMFF ya está completo y probado; solo falta la fachada, y se valida la arquitectura antes de invertir en otra cosa |
| Modos de guardado | **Dos**: copia (por defecto) y replacement | El owner propuso tres y se leían iguales; el tercero era el segundo. Se conservan sus tres textos verbatim abajo |
| Modal de confirmación | **Una por tanda**, omisible en ajustes | Cincuenta fotos no son cincuenta modales: un usuario que las apaga sin leer deja de consentir del todo |
| Sufijo del fichero copiado | **`-cleaned`** | Owner entre siete opciones; el sin vocales era más de marca pero no se entiende a la primera |
| Fichero no escribible en replacement | **Se salta y se informa** | SAF no garantiza escritura. Caer solo a copia daría una impresión falsa; bloquear el lote dejaría a 49 ficheros sin limpiar por culpa de uno |

## Specs

- **S1** · La fachada decide el formato leyendo los **primeros bytes**, no la extensión: `FF D8 FF`
  para JPEG, un tipo `ftyp` en el offset 4 para ISO-BMFF y HEIF. Un fichero cuyo tipo no se reconoce
  se **rechaza con un mensaje que lo diga**, nunca se copia en silencio como si estuviera limpio.
- **S2** · La fachada escribe a un **fichero temporal y lo mueve al destino solo si todo ha ido bien**.
  Un fallo a mitad deja el fichero original intacto. Esto lo pone la fachada porque la app no puede
  hacerlo por su cuenta.
- **S3** · El motor nunca ve rutas: entra por un `Source` y sale por un `Sink`. La app usa
  `ContentResolver`; el escritorio usaría un fichero. Ninguno de los dos puede quedar amarrado.
- **S4** · Todo error que sale de la fachada es un **tipo del dominio**, traducible a un mensaje en
  español, sin okio ni `IndexOutOfBoundsException` ni `OutOfMemoryError` llegándose al usuario.
- **S5** · La memoria está **acotada por `moov`**, nunca por el fichero. Con un vídeo de 1 GB el pico
  no crece. Esto ya está escrito en el código y **medido desde el 2026-10-16**: es el criterio 8, y
  está en PASS —1.06 GiB con heap de 64 MB y los frames idénticos (`N4` más abajo).
- **S6** · La app se declara **cero permisos en runtime**. El acceso a ficheros va por el Storage
  Access Framework, así que el usuario elige y la app nunca pide `READ_EXTERNAL_STORAGE`.
- **S7** · Hay **dos modos de guardado**, y el owner los redujo de tres a dos el 2026-10-14 porque los
  tres que propuso se leían iguales. Textos verbatim del owner:

  > - Se eliminan los metadatos y se guardan en formato
  >   <nombre-de-la-foto>-cleaned/exrcsd-.<extension> SIN borrar ni modificar el archivo original
  > - Se eliminan los metadatos y se guarda en el formato anterior ELIMINANDO el archivo original
  > - Se eliminan los metadatos, se elimina el archivo original y se guarda el nombre exactamente a
  >   como estaba el archivo original (mismo comportamiento que mat2 --inplace)

  El tercer texto es el segundo. Quedan por tanto:

  | Modo | Qué escribe | Qué hace con el original |
  |---|---|---|
  | **copia** | `<nombre>-cleaned.<ext>` | **No lo toca.** Es el valor por defecto |
  | **replacement** | el nombre exacto del original, formato exacto | **Lo borra**, igual que `mat2 --inplace` |

  El sufijo es **`-cleaned`**, elegido por el owner entre siete opciones el 2026-10-14 (las
  alternativas eran `-exorcsd`, `-cleaned`, `-cleansed`, `-exorcised`, `-purged`, `-anonymised` y
  `.cleaned` con punto). Se descartó el sufijo sin vocales porque un usuario que no conozca la app no
  lo entiende a la primera, y el punto de mat2 porque el guion evita la doble extensión que algunos
  exploradoresLei mal. Si ya existe un `-cleaned`, se numera en vez de sobrescribir el fichero de otra
  ejecución.
- **S8** · **No se puede cancelar a la mitad.** Verbatim del owner:

  > No será posible cancelar a la mitad, a cambio daremos modales de confirmación para evitar que el
  > usuario limpia metadatos sin su consentimiento exclusivo. Esto se aplicará para cualquier tipo de
  > archivo. El usuario podrá omitir esta modal en las configuraciones de la app

  Y el owner aclaró el alcance el mismo día: **una modal por tanda**, no por fichero. Con cincuenta
  fotos seleccionadas aparece una que dice qué va a pasar y cuántas, se contesta una vez y adelante.
  La omisión se guarda en ajustes y es persistente.

  **Cancelar en la modal es un no-op real.** Nada se abre, nada se lee, nada se escribe, y el usuario
  vuelve a donde estaba. Concretamente: el motor no se instancia, no se pide permiso de escritura, no
  se crea el temporal y no se toca el original. Es la única salida que hay antes de empezar, así que su
  efecto tiene que ser completo: no puede quedar un fichero a medio escribir ni un temporal huérfano.
- **S11** · SAF **no tiene API de borrado**. El modo replacement se implementa **sobrescribiendo el
  contenido del documento a través del Uri escribible**, que deja el mismo nombre en el mismo sitio y
  el contenido original sustituido: el mismo resultado observable que `mat2 --inplace`. No se pide
  `MANAGE_EXTERNAL_STORAGE` ni se recorre la galería.
  El proveedor puede denegar la escritura —algunos servicios en la nube y ciertos medios solo dan
  lectura—. Cuando pasa, **ese fichero se salta y se informa al final, con su motivo**. No cae solo a
  modo copia, porque el usuario creería que tuvo replacement y no lo tuvo; y no se bloquea el lote
  entero, porque entonces un solo fichero de solo lectura impediría limpiar los otros cuarenta y nueve.
- **S9** · La omisión de la modal **solo existe para el modo copia**. En modo replacement se borra el
  fichero original, y un consentimiento que el usuario ya dio en el pasado no vale para borrar una
  foto nueva. Es lo que significa "sin su consentimiento exclusivo".
- **S10** · El modo replacement **solo se ofrece sobre el destino que el usuario eligió**, nunca
  barriendo una carpeta. Una app FOSS que borra ficheros de galería sin que se lo hayan pedido es
  exactamente el software que la gente no instala.

## Fuera de alcance (explícitamente)

- **HEIC**: familia de cajas nueva, item-based. Quedó fuera de la vertical 1 y se implementó como
  vertical 3 (`ISO-1.7`) en [`heic-iso-1-7.md`](./heic-iso-1-7.md).
- **TELEM** (excise de pistas `gpmd`/`djmd`): el mecanismo está probado, la implementación es una
  unidad aparte. No bloquea la fachada.
- **`ISO-1.6` fMP4**: medido y **descartado por ahora**. En un fichero fragmentado no hay `stsz`,
  `stco` ni `stsc`; los offsets viven en `tfhd`/`trun` dentro de cada `moof`, y no hay `moov` que
  rellenar para preservar la geometría. El registro lo daba por "el mismo motor sobre más cajas" y
  eso es falso.
- **`ISO-1.9` SEI**: el parser de mensajes está escrito y probado (`IsoBmffSeiSanitizer`), pero
  **no se cablea**. Ver `iso-1-9-sei.md` work unit 3: ningún codificador de consumo escribe GPS en un
  SEI, así que el coste (cirugía de `mdat`, dos pasadas, cambio de firma pública) no se paga.

## Superficie de edición autorizada

```
odd/tasks/core-and-app.md
odd/tasks/iso-bmff-engine.md          (solo la fila ISO-1.9 y "Próximo paso")
odd/tasks/iso-1-9-sei.md              (solo la decisión de no cablear)
data-iso/src/main/kotlin/com/metaexorcist/data/iso/**
data-iso/src/test/kotlin/com/metaexorcist/data/iso/**
core/src/main/kotlin/**
core/src/test/kotlin/**
app/src/main/**
app/build.gradle.kts
settings.gradle.kts
justfile
tools/**
```

## Tasks

| ID | Tarea | Spec | Ruta | Estado |
|---|---|---|---|---|
| `N1` | Detección de formato por bytes mágicos, con rechazo explícito | S1 | inline | ✅ **Hecho 2026-10-14** — módulo `:core`, `FormatDetector`, 10/10 |
| `N2` | Fachada `sanitize(source, sink)` que despacha y **escribe atómicamente** | S1, S2, S3 | inline | ✅ **Hecho 2026-10-14** — `Sanitizer`, 11/11 |
| `N3` | Contrato de errores de dominio, sin okio ni excepciones crudas | S4 | inline | ✅ **Hecho 2026-10-14** — `SanitizationException`, 4 casos |
| `V1` | **Vertical MP4 cerrada**: fichero → `sanitize` → fichero limpio, `framemd5` idéntico | S1-S4 | inline | ✅ **Hecho 2026-10-14** — el probe de QA llama a `Sanitizer`, los 6 fixtures con `framemd5` idéntico |
| `N4` | Criterio 8: fixture de 1 GB y pico de memoria medido | S5 | inline | ✅ **Hecho 2026-10-16** — 1.06 GiB con heap de 64 MB, 350 frames idénticos. Criterio 8 en PASS |
| `A1` | Módulo `:app`: plugin de Android, manifest, sin permisos | S6 | inline | ✅ **Hecho 2026-12-10** — el módulo está en el árbol, compila un APK de 3.2 MB y el manifest declara **cero** permisos, con puerta que lo ejecuta → [`app-module.md`](./app-module.md) |
| `A1b` | El **vocabulario** de la app en español, verificado **sin teléfono**, y las pruebas de la app dentro de la puerta | S4 | inline | ✅ **Hecho 2026-12-12** — `UserMessage`, 6 tests, y `:app:testDebugUnitTest` entra en `just test` |
| `A2` | Acceso por SAF y **los dos modos de guardado**, con el original intacto en modo copia | S3, S6, S7 | inline | ✅ **Hecho 2026-12-14** — cubierto por `A2a` (SAF/pantalla), `A3`/`A5` (tanda/cancelar) y `A4`/`A6` (replacement/no escribible); mergeado en `main` vía PRs #80, #81 y #83 |
| `A2a` | **SAF y la pantalla mínima** (issue #20 parte 2): selector, progreso, resultado y llamada a `:core`, sin teléfono | S1, S3, S4, S6, S7 | inline | ✅ **Hecho 2026-12-14** — `MainActivity`, pruebas JVM de la app, `just qa` verde → [`app-saf-screen.md`](./app-saf-screen.md) |
| `A3` | Modal de confirmación **por tanda**, con omisión persistente en ajustes | S8, S9 | inline | ✅ **Hecho 2026-12-14** — `BatchFlow`, modal única, omisión solo copia → [`app-batch-consent.md`](./app-batch-consent.md) |
| `A4` | El replacement solo sobre el destino elegido, nunca barriendo carpeta | S10 | inline | ✅ **Hecho 2026-12-14** — selector de modos, `replaceBatch` sin carpeta/barrido → [`app-replacement.md`](./app-replacement.md) |
| `A5` | Cancelar en la modal = **no-op absoluto**: ni motor, ni permiso, ni temporal | S8 | inline | ✅ **Hecho 2026-12-14** — `BatchFlow.cancelled()` → `Idle`, sin carpeta ni engine → [`app-batch-consent.md`](./app-batch-consent.md) |
| `A6` | Fichero no escribible en replacement: se salta, se informa con su motivo | S11 | inline | ✅ **Hecho 2026-12-14** — `Skipped` con motivo y el lote sigue, sin fallback a copia → [`app-replacement.md`](./app-replacement.md) |
| `J1` | Parser de segmentos JPEG: `SOI`, `APP1`, `SOS`, `EOI` | — | inline | ✅ **Hecho 2026-10-16** — `JpegSegments`, 3 tests |
| `J2` | Parser de IFD: endianness, offsets anidados, cadenas | — | inline | ✅ **Hecho 2026-10-16** — `ExifTiff`, ambos órdenes de bytes, 4 tests |
| `J3` | Borrado del GPS IFD y del `IFD1` embebido → cierra **V1 del plan viejo** | — | inline | ✅ **Hecho 2026-12-09** — `JpegSanitizer`, y `just qa-image` pasa de medidor a **puerta** |
| `T1` | Excise de `trak` de telemetría (`gpmd`, `djmd`, `mett`, `subt`) | — | inline | ✅ **Hecho 2026-12-15** — `trak`→`free` a ceros y muestras de `mdat` a ceros; 8 pruebas + fixture → [`telem-excise.md`](./telem-excise.md) |

**Orden obligatorio:** N1 → N2 → N3 → V1 → A1 → A2 → A3 → A5 → A4 → A6. Cada uno desbloquea el siguiente;
V1 sin A2 es una biblioteca, A2 sin V1 es una pantalla vacía.

## Próximo paso

El motor ISO-BMFF está terminado, el motor de JPEG también, el módulo `:app` está en el árbol con
su pantalla SAF y compila, y la vertical de `:app` (`A1`–`A6`), TELEM (`T1`), `ISO-1.7` (HEIC) y el
endurecimiento P1 del PR #93 han quedado mergeados en `main` (PRs #76, #80, #81, #83, #85 y #93).
La fila `A2` está cubierta por `A2a` + `A3`/`A5` + `A4`/`A6`; los criterios de #20 verificables sin
teléfono están medidos y los que exigen teléfono/emulador siguen en #21.

Sigue abierto, sin nueva unidad elegida todavía:

1. **#21** — verificación en dispositivo (JPEG/V1, SAF real, errores en logcat); requiere
   teléfono/emulador.
2. **#28** — preparar la release 0.1.0 (firma, workflow, APK+SHA256, notas) y **#30** — metadatos
   de F-Droid al llegar a 1.0. **#29** (criterio 8 en CI) y **#48** (tooling F5) están cerrados
   desde el 2026-12-16/17 (`qa-large-ci.md`, `f5-verification-tooling.md`).
3. **`ISO-1.7`** (HEIC, vertical 3) quedó implementado el 2026-12-17 en
   [`heic-iso-1-7.md`](./heic-iso-1-7.md); los P2/P3 restantes viven en
   [`pre-release-audit.md`](./pre-release-audit.md).

**Lo que ya no está pendiente, para que no se vuelva a proponer:** `V1` (hecha el 2026-10-14), `N4`
—el criterio 8, medido con 1.06 GiB y heap de 64 MB el 2026-10-16—, `J1`–`J3` (2026-10-16 y
2026-12-09), `A1` (2026-12-10), `A2a`–`A6` (2026-12-14), `T1` TELEM (2026-12-15, mergeado
2026-12-17) e `ISO-1.7` HEIC (2026-12-17, en [`heic-iso-1-7.md`](./heic-iso-1-7.md)). El criterio 2
es PASS desde el 2026-12-09 y la puerta de imágenes lo mide con `exiftool`.

**Lo que NO se va a hacer, y por qué, para que no se reabra el debate cada semana:**

| No | Por qué |
|---|---|
| Cablear `ISO-1.9` (SEI) | Ninguna cámara de consumo escribe GPS ahí; el coste es cirugía de `mdat` con dos pasadas y cambio de firma pública |
| `ISO-1.6` (fMP4) | Medido: sin tabla de muestras. Los offsets están en `tfhd`/`trun` por cada `moof`. Es otro problema |
| Meter `ExifInterface` en el núcleo | Rompe la suite sin SDK, el CI sin Android y la independencia de `:data-iso`. Decisión del owner: parser propio |

## Checks aplicables

```bash
just test-one <Clase>     # TDD, una clase cada vez
just test-fresh           # sin caché, antes de cerrar unidad
just qa-playback          # framemd5: el medio no puede cambiar
just qa-oracle            # mat2 -s campo a campo
just qa-acceptance        # la matriz de 8 criterios
just coverage             # la cobertura del motor
just lint                 # detekt + ktlint, ya dentro de check
ruff check tools/ && ruff format --check tools/ && ty check tools/
just qa                   # gate completo, antes de cerrar la unidad
```

## Progreso

_(se completa al cerrar cada unidad)_

### Work unit — A1b: el vocabulario de la app, verificado sin teléfono (2026-12-12)

**Qué**: la app tiene ya **palabras** ✓ —`UserMessage` ✓— y la puerta las ejecuta ✓.

**Por qué así** ✓: la spec **S4** ✓ dice que los fallos del dominio tienen que ser *"traducibles a
un mensaje en español"* ✓, y el motor habla inglés ✓ (el código y sus mensajes son ingleses ✓, como
todo el repositorio ✓). Traducir es trabajo de la app ✓, no del motor ✓: el motor no sabe quién lee ✓.

**Lo que la app decide, y lo que no** ✓:
- Los **cuatro** fallos del dominio ✓ tienen **cuatro** mensajes distintos ✓ —un fichero que no es
  nuestro ✓, un formato que todavía no se puede limpiar ✓, un fichero mal formado ✓ y una tubería
  rota ✓ se leen de manera muy distinta a alguien que decide si confiar en la herramienta ✓.
- Cada uno dice que **no se ha cambiado nada** ✓: el original sigue como estaba ✓.
- Un fallo **fuera** del dominio no enseña su rastro al usuario ✓ —ni el nombre de la excepción ✓— y
  `isDomain` dice si es de los nuestros ✓, para que la pantalla lo **registre** ✓: el motor avisa
  de que esconderlo *"costaría el informe que lo dice"* ✓, y esconderlo lo perdería ✓.

**Medido** ✓:
- **6 pruebas** ✓ de la app ✓, en el JVM ✓, sin teléfono ✓: `just test` las corre ✓ y el APK sigue
  construyéndose ✓.
- **Las pruebas de la app entró en la puerta** ✓: `:app:testDebugUnitTest` ✓ entra en `just test` ✓,
  que es lo que `qa-fast` ✓ y `qa` ✓ ejecutan ✓. Una prueba que nadie corre es una lista de deseos ✓.

**Un fallo que salió por el camino** ✓ y que habría pasado desapercibido ✓: el plugin de Android
ejecuta las pruebas unitarias en **JUnit 4** por defecto ✓, así que una prueba JUnit 5 **no se
descubre** ✓ —y en silencio ✓. Sólo lo delató que la tarea **falla cuando no descubre ninguna**
✓. El módulo de la app dice `useJUnitPlatform()` ✓ como los otros dos ✓.

**Lo que NO es de esta unidad** ✓: el SAF ✓, la pantalla ✓ y los dos modos de guardado ✓ (A2 ✓),
que necesitan un teléfono para verificarse ✓ → issue #21 ✓.

## Log

- **L1** — 2026-10-14, verbatim del owner:

  > - Me gustaría que nos aseguramos que las primeras capas esenciales que es el núcleo de nuestro app
  >   para a partir de ahí poder seguir construyendo con app y demás
  > - Planea de manera ODD qué es lo pendiente que tenemos que realizar, además de actualiza @odd/ con
  >   todo lo que ya hemos realizado
  > - Si ocupas tu aprobación o preguntarme algo hazlo mediante la tool de question

- **L2** — 2026-10-14, decisiones del owner respondidas por `question`:

  > Motor JPEG: **Parser propio, núcleo JVM puro (Recomendado)**
  > Primera vertical: **MP4 primero (Recomendado)**

- **L3** — 2026-10-14, estado heredado al abrir este documento, con lo commits que lo traían:

  | Hecho | Commit |
  |---|---|
  | `:data-iso` hasta ISO-1.5b: el motor produce un MP4 limpio | hasta `915f2e2` |
  | `ISO-0.2` cerrado: SDK como devDependency local, sin tocar el PATH | `470a4a0` |
  | `IsoBmffSeiSanitizer`: cirugía SEI a nivel de mensaje, 14 pruebas | `33d3b5b` |
  | Fixture `sei-multichunk.mp4` desbloqueado; el bloqueo de `stsc` era nuestro bug | `343eeb4` |
  | `ruff` y `ty` a cero sobre los scripts de Python, y regla en el `AGENTS.md` | `ad33530`, `f8c5705` |

  Y las tres cosas medidas que cambiaron la dirección, registradas aquí para que no se pierdan:

  1. El GPS que escriben Android e iPhone está **ya quitado** desde ISO-1.4. Medido: dos copias de
     `©xyz` y dos `ilst` en el fichero original, cero en la salida.
  2. **Ninguna cámara de consumo escribe GPS en un SEI de H.264**, y el fixture hubo que inyectarlo a
     mano. exiftool 13.55 tampoco lo lee. Por eso `ISO-1.9` no se cablea.
  3. El excise de una pista de telemetría se midió aquí: fichero delta 0 bytes, vídeo bit a bit
     idéntico. mat2 y exiftool **no** pueden hacerlo. Es la única capacidad donde somos superiores.

- **L4** — 2026-10-14, corrección al registro: `ISO-1.6` (fMP4) **no** es "el mismo motor sobre más
  tipos de caja". Medido sobre un `ffmpeg -movflags frag_keyframe+empty_moov`: `stsz`, `stco`, `co64`
  y `stsc` **no existen**; los offsets están en `tfhd`/`trun` dentro de cada `traf`, y no hay `moov`
  que rellenar. Es otro problema y cuesta más.

- **L5** — 2026-10-14, verbatim del owner sobre guardado y consentimiento:

  > - No será posible cancelar a la mitad, a cambio daremos modales de confirmación para evitar que
  >   el usuario limpia metadatos sin su consentimiento exclusivo. Esto se aplicará para cualquier
  >   tipo de archivo. El usuario podrá omitir esta modal en las configuraciones de la app
  > - Se eliminan los metadatos y se guardan en formato
  >   <nombre-de-la-foto>-cleaned/exrcsd-.<extension> SIN borrar ni modificar el archivo original
  > - Se eliminan los metadatos y se guarda en el formato anterior ELIMINANDO el archivo original
  > - Se eliminan los metadatos, se elimina el archivo original y se guarda el nombre exactamente a
  >   como estaba el archivo original (mismo comportamiento que mat2 --inplace)

  Preguntado por `question` el mismo día: los modos son **dos**, no tres, porque el segundo y el
  tercero dicen lo mismo. Y la modal es **una por tanda**, no una por fichero.

- **L6** — 2026-10-14, `just odd` tenía dos lectores frágiles y ya no los tiene. El checklist usaba
  `^\| \`ISO-`, invisible para cualquier plan que no empiece sus IDs con `ISO-`; ahora matchea
  `(ISO-[0-9.]+|[A-Z]+[0-9]+|TELEM)` con el cierre del backtick, lo que alcanza `N1` y `A4` sin
  colarse con `R3-001` ni con las filas de API. Y el "Próximo paso" se imprimía con un único `awk`
  sobre todos los documentos, de modo que un párrafo obsoleto en cualquiera de ellos se leía como si
  fuera el plan vigente: ahora cada sección va etiquetada con su fichero.
---

## J3 · por qué estaba a medias, y cómo se cerró

**Medido el 2026-10-16. `J1` y `J2` estaban hechas y verdes; `J3` no entraba en el árbol.**

### El hallazgo que cambia el criterio de aceptación

El plan decía que `V1` se comprobaría con `grep -c "GPS"` sobre el fichero de salida. **Medido: la
cadena `GPS` no aparece ni en los dos fixtures originales.** El IFD GPS guarda racionales numéricos y
etiquetas, nunca la palabra. Ese chequeo **no puede fallar sobre ningún fichero, tampoco sobre el
original sin tocar**, así que habría dado verde sin comprobar nada: la misma clase de test que R3-003.

El oráculo real es `exiftool`, que lee **13 campos GPS** en `gps-ifd0.jpg` y **7** en
`gps-ifd1-thumbnail.jpg`. El criterio 2 se reescribió con esa medida, y la puerta mide exactamente eso.

### Lo que sí estaba hecho

`JpegSegments` (marcha de segmentos, para en el SOS, 3 tests) y `ExifTiff` (TIFF con los dos órdenes
de bytes, IFD0 e IFD1, 4 tests). Ambos verdes y con comprobaciones sobre ficheros reales.

### El fallo que bloqueaba `J3`

**Un valor inline y un valor por offset se leen en el mismo sitio pero significan cosas distintas.**
Una entrada guarda `valueOffset`, y ese campo significa:

- si el valor cabe en 4 bytes → **dónde está** el valor;
- si no → **el offset** donde vive el valor.

Una sola lectura en `valueOffset` da el valor en los dos casos, y eso ya está escrito. El problema que
quedaba es el inverso y es de escritura: **al borrar una entrada hay que poner a cero sus bytes de valor,
y hay que saber cuáles son** — cuatro bytes dentro de la entrada, o `count × type.size` bytes fuera. Con
eso mal se pone a cero media cabecera.

El fallo que se vio por el camino, ya corregido y con regresión: un puntero a directorio es un `LONG`
con un valor, o sea **inline**, así que su `valueOffset` es la posición del número y no el número. leerlo
como si fuera el offset del directorio señalaba una posición arbitraria y `fill` se salía de rango con
`fromIndex: 2490374`.

### Cómo se cierra, sin pasar por ese fallo

**Cerrado el 2026-12-09.** El bloqueo era de *reescritura*: borrar bytes sueltos de un bloque Exif
exige saber exactamente cuáles son, y ese es el error que casi corrompe una cabecera.

El saneador **no reescribe el bloque: lo cambia entero**. El `APP1` de Exif sale, y en su lugar entra
un `APP1` nuevo con **sólo la orientación**. Con esa forma:

- no hay que poner a cero los bytes de ningún valor — no queda ningún valor viejo en pie;
- el `IFD1` (el thumbnail, que trae su propio GPS) se va con el bloque, sin entrar en él;
- y la orientación sobrevive, que es lo único que de verdad había que salvar: **borrar el Exif entero
  deja la foto girada en el 90 % de los visores**, porque los píxeles no se giraron nunca — lo dijo la
  etiqueta.

La orientación se lee antes de que el bloque se vaya, y para leerla hizo falta un acceso que el
`ExifTiff` no tenía: `shortValueOf`. El motivo está en el propio `valueOf`: **lee cuatro bytes**, que
es la respuesta correcta para un `LONG` y la equivocada para un `SHORT`, porque los dos bytes de
sobra son relleno y en un bloque big-endian quedan *encima* del valor — el número salía desplazado
dieciséis bits a la izquierda.

### La lección que sí se lleva

No se commitea a medias. `J1` y `J2` se quedan porque están verdes y verificadas; `J3` sale del árbol
hasta que sea correcta, porque un saneador de imágenes que corrompe una cabecera Exif es peor que uno
que no hace nada.

Y una lección más, que salió de cerrarlo: **el bloqueo estaba en el método, no en el problema.** El
fallo de inline-vs-offset era real, pero sólo importaba porque la solución primera —reescribir el
bloque en su sitio— era la que exigía saber qué bytes eran. Cambiando de forma —sustituir en vez de
reescribir— el fallo deja de tener a dónde morder. `shortValueOf` sigue siendo la respuesta correcta
a la pregunta que `valueOf` no respondía bien.

- **L7 — 2026-12-12, la pieza elegida por el owner** (verbatim de la `question`): "#20 partida — SAF
  + la pantalla". Los otros eran "#48 fase 6 — la capa de seguridad de la CI" ✓, "#29" ✓ y "#28" ✓.
  **Se parte** ✓ porque los criterios de la issue #20 que necesitan un teléfono ✓ —un MP4 real
  elegido por SAF ✓, el error de dominio en el logcat ✓— se pasan a la #21 ✓, que sigue bloqueada
  por el dispositivo ✓. **Esta unidad** ✓ es la parte que **sí** se puede verificar sin él ✓: el
  vocabulario ✓ (S4 ✓) y las pruebas de la app dentro de la puerta ✓.
  **El riesgo de la unidad**: ninguno nuevo ✓ —toca un fichero nuevo ✓ y el `justfile` ✓, y no
  cambia el comportamiento de nada que ya corriera ✓.

- **L8** — 2026-12-14, el owner eligió por `question` la pieza siguiente, verbatim:

  > #20 parte 2 — SAF + pantalla (Recommended)

  La parte 1 (A1b, vocabulario) ya estaba en `main` vía PR #76. La unidad vive en
  [`app-saf-screen.md`](./app-saf-screen.md): SAF con `OpenDocument`/`CreateDocument`, pantalla
  mínima elegir → progreso → resultado, modo copia con sufijo `-cleaned` y el original intacto; los
  criterios que exigen teléfono siguen en #21.

- **L9** — 2026-12-14, el owner eligió por `question` la pieza siguiente sobre `feat/app-saf-screen`,
  verbatim:

  > A3 + A5 completas: tanda y carpeta SAF (Recommended)

  La unidad vive en [`app-batch-consent.md`](./app-batch-consent.md): selección múltiple
  (`OpenMultipleDocuments`), una modal por tanda, omisión persistente en ajustes solo para modo copia
  (S9), cancelar = no-op absoluto (A5) y carpeta SAF (`OpenDocumentTree`) como destino con nombres
  `<nombre>-cleaned.<ext>` numerados. `A4` (replacement) y `A6` (no escribible) siguen fuera.

- **L10** — 2026-12-14, el owner eligió por `question` la pieza siguiente sobre
  `feat/app-batch-consent`, verbatim:

  > A4 + A6 — modo replacement completo (Recommended)

  La unidad vive en [`app-replacement.md`](./app-replacement.md): selector de modo en la UI,
  replacement solo sobre los Uri elegidos (sin carpeta ni barrido, S10), modal siempre obligatoria en
  replacement (S9), sobrescritura del contenido vía Uri escribible (S11) y fichero no escribible se
  salta y se informa con su motivo (A6).

- **L11** — 2026-12-15, el owner eligió por `question` **TELEM — excise de pista de telemetría**,
  pidiendo verificar documentación con Context7 y web, usar CodeGraph como buscador principal y
  aguardar la revisión de CodeRabbit en el PR. La unidad vive en
  [`telem-excise.md`](./telem-excise.md): detección de pistas `gpmd`/`djmd`/`mett`/`subt` por
  handler/sample entry, `trak` → `free` a ceros del mismo tamaño, muestras de `mdat` a ceros por
  tablas `stbl` y paridad de las dos rutas (spool temporal en streaming si `mdat` precede a `moov`).

- **L12** — 2026-12-15, TELEM (PR #85) cerró los bloqueadores de la verificación independiente antes de pedir revisión a CodeRabbit: `stsz`/`stz2` ausente se rechaza, `stsz` constante absurdo no provoca `OutOfMemoryError`, dos `moov` con telemetría se rechazan igual en ambas rutas y `qa-oracle-fields`/`qa-acceptance` quedan verdes con la fixture `telemetry-gpmd.mp4`. Evidencia en [`telem-excise.md`](./telem-excise.md) §Correcciones.

- **L13** — 2026-12-17, cierre de la entrega de `:app` y del motor: PR #85 (TELEM) mergeado en
  `main` (`c50d11b`) y PR #86 (SDK 24) mergeado en `main` (`8d269b4`), con CI/CodeQL/analyze/gate
  verdes y la imagen GHCR publicada con SDK 24.0. La fila `A2` queda cubierta por `A2a` + `A3`/`A5`
  + `A4`/`A6`; los criterios de #20 verificables sin teléfono (`:app:assembleDebug`, `aapt dump
  permissions` sin permisos y original intacto en modo copia con pruebas JVM) están medidos, y los
  que exigen teléfono/emulador siguen en #21.
