# Núcleo y app — cerrar una vertical de punta a punta

> Rama `feat/iso-bmff-engine`. Documento **hermano** de `iso-bmff-engine.md` (motor ISO-BMFF) e
> `iso-1-9-sei.md` (cirugía SEI). Este documento manda sobre lo que viene ahora.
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
  no crece. Esto ya está escrito en el código y **todavía no está medido**: es el criterio 8.
- **S6** · La app se declara **cero permisos en runtime**. El acceso a ficheros va por el Storage
  Access Framework, así que el usuario elige y la app nunca pide `READ_EXTERNAL_STORAGE`.
- **S7** · La app **no borra el original**: escribe una copia limpia al destino que el usuario elige.
  Perder el original de una foto es irreversible, y una herramienta cuyo peor resultado es borrar
  la foto del usuario no debería existir.

## Fuera de alcance (explícitamente)

- **HEIC**: familia de cajas nueva, item-based. Es la vertical 3, no la 1.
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
| **N1** | Detección de formato por bytes mágicos, con rechazo explícito | S1 | inline | ⬜ |
| **N2** | Fachada `sanitize(source, sink)` que despacha y **escribe atómicamente** | S1, S2, S3 | inline | ⬜ |
| **N3** | Contrato de errores de dominio, sin okio ni excepciones crudas | S4 | inline | ⬜ |
| **V1** | **Vertical MP4 cerrada**: fichero → `sanitize` → fichero limpio, `framemd5` idéntico | S1-S4 | inline | ⬜ |
| **N4** | Criterio 8: fixture de 1 GB y pico de memoria medido | S5 | inline | ⬜ |
| **A1** | Módulo `:app`: plugin de Android, manifest, sin permisos | S6 | inline | ⬜ |
| **A2** | Acceso por SAF, escritura al destino elegido, **el original no se toca** | S6, S7 | inline | ⬜ |
| **J1** | Parser de segmentos JPEG: `SOI`, `APP1`, `SOS`, `EOI` | — | inline | ⬜ |
| **J2** | Parser de IFD: endianness, offsets anidados, cadenas | — | inline | ⬜ |
| **J3** | Borrado del GPS IFD y del `IFD1` embebido → cierra **V1 del plan viejo** | — | inline | ⬜ |
| **T1** | Excise de `trak` de telemetría (`gpmd`, `djmd`, `mett`, `subt`) | — | inline | ⬜ |

**Orden obligatorio:** N1 → N2 → N3 → V1 → A1 → A2. Cada uno desbloquea el siguiente; V1 sin A2 es
una biblioteca, A2 sin V1 es una pantalla vacía.

## Próximo paso

El motor ISO-BMFF está terminado. Esto no es otra capa: es el camino que falta.

1. **`N1` + `N2` + `N3`** — la fachada. Hoy `IsoBmffFileSanitizer` habla `BufferedSource` y asume que
   el fichero es ISO-BMFF. La app no sabe nada de okio, recibe un `ContentResolver` y necesita saber
   qué formato le ha llegado. Falta **detección por bytes**, **despacho**, **escritura atómica** y un
   **contrato de errores propio**. Es una unidad pequeña y es lo que desbloquea todo lo demás.
2. **`V1`** — cerrar la vertical MP4: fichero → `sanitize` → fichero limpio con `framemd5` idéntico.
   Sin esto es una biblioteca; con esto hay un camino.
3. **`A1` + `A2`** — módulo `:app`, manifest sin permisos, SAF para leer y escribir. **A2 sin `V1` es
   una pantalla vacía**, por eso el orden importa y no es negociable.
4. **`N4`** — criterio 8: fixture de 1 GB y pico de memoria medido. Barato, y en un móvil es la
   diferencia entre funcionar y reventar.
5. Después, en este orden: **`J1`–`J3`** (parser JPEG propio, cierra el criterio 2), **`T1`**
   (telemetría, el único sitio donde somos superiores), y **`ISO-1.7`** (HEIC, vertical 3).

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