# ISO-1.9 — Cirugía SEI en `mdat` con recálculo de `stsz`/`stz2`

> Rama `feat/iso-bmff-engine`. Work unit **derivado** de `iso-bmff-engine.md` (fila `ISO-1.9`), que
> queda como índice. Este documento es el que manda.
>
> **Decidido el 2026-12-09: NO se cablea.** La cirugía sigue sin cablearse, a propósito: `mdat` se
> copia verbatim y el hueco del GPS dentro de un SEI sigue abierto y **declarado**, con su techo
> medido en cada corrida (`just qa-sei` falla si el hueco crece). La decisión, su evidencia y su
> coste están en «Work unit 4 — la decisión», al final de este documento.
>
> **Origen de la especificación:** investigación del 2026-10-13 contra la salida real de FFmpeg sobre
> los fixtures del proyecto, no contra documentación. Cada afirmación medida lleva su cifra.

## Objetivo

Que el GPS que viaja **dentro del medio**, y no en una caja de metadatos, desaparezca del archivo
sin re-encodificar y sin romper la reproducción.

Hoy `just qa-sei` lo declara: el `GPGGA` de `sei-h264-gps.mp4` sobrevive, porque `mdat` se copia
verbatim a propósito. Ese hueco es el único que separa "borra metadatos" de "borra metadatos,
incluidos los escondidos en el vídeo".

## Por qué no se puede re-encodificar

Un vídeo de 1 GB tardaría horas y perdería calidad: la re-encodificación es exactamente lo que este
producto no puede permitirse (restricción D6). Además, `mdat` puede ser gigabytes y la memoria está
acotada a `moov` (criterio de aceptación 8).

## Lo que la investigación cambió

### 1. `filter_units=remove_types=6` funciona, y es oráculo — pero de bytes no

```
4029 → 3315 bytes · GPGGA 1 → 0 · 5 frames · decodifica sin errores
```

Sirve como **oráculo semántico**: "el GPS desapareció y el archivo reproduce". **No** como oráculo de
bytes, porque FFmpeg **re-muxea**: reordenó las cajas, `stco` pasó de 48 a 902 y `moov` quedó antes de
`mdat`. Nuestra edición es in situ y dejaría `stco` en 48. Comparar bytes con FFmpeg daría un fallo
falso.

### 2. Qué hay que actualizar, medido

`sei-h264-gps.mp4`, antes y después de quitar el NAL SEI:

| caja | antes | después | ¿cambia? |
|---|---|---|---|
| `stsz` | `[2296, 210, 249, 236, 172]` | `[1546, 210, 249, 236, 172]` | **solo la muestra editada** |
| `stco` | `[48]` | `[48]` | no, con un solo chunk |
| `stts` · `stsc` · `stss` | — | — | nunca |

La cantidad retirada es **750 = 4 (prefijo AVCC) + 746 (NAL)**. Confirma la corrección **B4**:
`stsz` es obligatorio y `stco`/`co64` por sí solo no basta.

**Regla que se desprende y que la investigación NO pudo ejercitar:** `stco` solo cambia si el NAL
editado está en una muestra **posterior a la primera del chunk**, porque los chunks siguientes se
desplazan. Con un solo chunk nunca se mueve; por eso la medición dio `stco` idéntico.

### 3. El hallazgo que define el diseño

**`remove_types=6` borra el NAL SEI entero, no el mensaje que lleva el GPS.**

Medido con un fixture al que se le inyectó un `pic_timing` real:

```
con pic_timing        NALs = [6, 6, 5, 1, 1, 1, 1]
tras remove_types=6   NALs = [5, 1, 1, 1, 1]     ← el pic_timing también se fue
```

Y `pic_timing` no es decorativo: lleva `pic_struct`, `cpb_removal_delay`, `dpb_removal_delay` y hasta
tres timecodes SMPTE. El propio decoder de FFmpeg mantiene estado entre mensajes
(`H264SEITimeCode`, *"we have to reference the previous timecode received"*), es decir espera
continuidad.

**Esto actualiza B4.** Su conclusión de "paridad, no superioridad" era correcta a nivel de NAL. La
cirugía a nivel de **mensaje** —quitar el `user_data_unregistered` culpable y conservar el
`pic_timing` que convive con él— es algo que `filter_units` no puede expresar. Ahí sí hay superioridad,
y es defendible.

### 4. El estado de A.2

> **A.2:** *«Eliminar SEI no altera la sincronización ni la decodificación»*, con el riesgo declarado de
> que ciertos decodificadores hardware requieran NALs SEI concretos.

**No queda refutado; queda estrecho.** El archivo con `pic_timing` decodifica con cero errores en
software y `ffprobe` reporta 5 frames y duración 1.0.

El riesgo residual es exactamente el que `investigation.md` §H ya declaraba sin probar: **decodificadores
hardware en Android 15/16**. "No se rompió con FFmpeg" no es "no se rompe", y esta unidad no puede
cerrar ese punto sin hardware. Lo que sí puede es no hacerlo peor que hoy.

### 5. Puntos ciegos de los fixtures actuales

| # | Hueco | Consecuencia |
|---|---|---|
| 1 | **Ningún fixture tiene `pic_timing`.** | `qa-sei` no podría detectar la destrucción de timing. Probar ISO-1.9 sin esto es probar en vacío. |
| 2 | **Ningún fixture usa `stz2`.** | El requisito de B4 de "actualizar `stz2`" queda **sin probar por construcción**, y `stz2` tiene tres anchos de campo (4, 8, 16 bits). |
| 3 | **Los tres fixtures tienen un solo chunk** (`stsc` 1 entrada, `stco` 1 chunk). | La regla de "los chunks posteriores se desplazan" no se ejercita jamás. **Cerrado** por `sei-multichunk.mp4`. |

**Los tres huecos se cierran ANTES de escribir código de producción**, porque un fixture que falta
convierte un test verde en decoración.

## Specs

- **S1** · Dentro de una muestra, los NAL son **long-prefixed (AVCC)**, con longitud de 4 bytes desde
  `lengthSizeMinusOne` en `avcC`. El NAL SEI es `nal_unit_type == 6`.
- **S2** · El payload de un NAL SEI es **EBSP**: hay que deshacer los `0x03` de protección de emulación
  antes de leer los mensajes y re-caplarlos al escribir.
- **S3** · Cada mensaje SEI es `payloadType` y `payloadSize` en **ff-coded** (`0xFF` de continuación
  hasta un byte `< 0x80`), seguidos de `payloadSize` bytes.
- **S4** · Se elimina **solo** el mensaje cuyo `payloadType == 5` (`user_data_unregistered`) y cuyo
  payload (UUID de 16 bytes + datos) contenga la firma que buscamos. Los demás mensajes del mismo NAL
  **se conservan byte a byte**.
- **S5** · Si tras quitar mensajes el NAL SEI queda sin ninguno, **el NAL entero se elimina**, y con
  él sus 4 bytes de prefijo de longitud.
- **S6** · La reducción de tamaño de la muestra se descuenta de su entrada en `stsz`. Con `stsz` de
  tamaño global (un único `sample_size` para todas) **no se puede** aplicar el cambio: se rechaza,
  porqueAdjustarlo alteraría todas las muestras.
- **S7** · Si el NAL editado no es el primero de su muestra, **todos los `stco`/`co64` posteriores al
  chunk afectado se desplazan** en la misma cantidad, en el orden inverso al recorrido.
- **S8** · `stts`, `stsc`, `stss`, `ctts` y `sdtp` **no se tocan**: ni el número de muestras ni su
  tiempo cambian.
- **S9** · Con `stz2` se actualiza la entrada de la muestra con el ancho que el campo declare, y solo
  si el nuevo tamaño sigue cabiendo en ese ancho; si no cabe, se rechaza el archivo.
- **S10** · HEVC usa `nal_unit_type` 39 y 40 para `PREFIX_SEI`/`SUFFIX_SEI`. **Fuera de alcance aquí**
  (`ISO-1.7`), pero el código debe dejar un sitio donde encajar, no una pared.
- **S11** · El `mdat` se reescribe **por bloques acotados**, nunca materializado. Si `mdat` está
  después de `moov`, `moov` se desplaza; si está antes, `mdat` se acorta y `moov` no se mueve.
- **S12** · El tamaño de `moov` **no puede cambiar** al entrar en esta unidad: `ISO-1.5b` lo rellena con
  `free` hasta su longitud original precisamente para que el relleno siga sirviendo.

## Fuera de alcance (explícitamente)

- **Re-encodificar** cualquier cosa.
- **HEVC/VVC**: tipos 39/40 y 10/11 quedan para `ISO-1.7`.
- **Borrar el SEI entero cuando contiene algo además del GPS**: se conserva, y se registra como
  medidor en `qa-sei`.
- **Audio**: los SEI de audio (in Sonic/Opus) no se tocan en esta unidad.
- **Modificar `avcC`**: describe los parameter sets, no las muestras, y no le afecta.

## Superficie de edición autorizada

```
odd/tasks/iso-1-9-sei.md
odd/tasks/iso-bmff-engine.md      (solo la fila ISO-1.9)
tools/generate-fixtures.sh
tools/**
data-iso/src/main/kotlin/com/metaexorcist/data/iso/**
data-iso/src/test/kotlin/com/metaexorcist/data/iso/**
```

## Criterios de aceptación

1. El `GPGGA` **desaparece** del `mdat` de salida y el archivo **decodifica con exit 0**, con
   `framemd5` idéntico al del original en los frames.
2. El **`pic_timing` sobrevive**: tras la cirugía, el NAL SEI que lo contiene sigue ahí, con sus
   bytes intactos. Si desaparece, la prueba falla aunque el vídeo reproduzca.
3. `stsz` queda **coherente**: la suma de los tamaños de muestra más sus prefijos es exactamente el
   tamaño de `mdat`.
4. Con el NAL editado en una muestra **posterior a la primera**, `stco`/`co64` desplazados son
   **correctos**: el archivo reproduce con `framemd5` idéntico.
5. Con un fixture `stz2`, la entrada de la muestra queda actualizada con el ancho que el campo
   declara, y el archivo reproduce.
6. Un `stsz` de **tamaño global** con el SEI en una muestra cualquiera se **rechaza** con un mensaje
   que lo diga, en vez de corrupterse.
7. El `mdat` no se materializa: un `mdat` grande se procesa con memoria acotada.
8. Un SEI que **no** contiene la firma buscada se deja **intacto**, byte a byte.

## Checks aplicables

```bash
just fixtures                # incluye los fixtures nuevos, autoverificados
just test-one IsoBmffSeiSanitizerTest
just test-fresh
just qa-playback             # framemd5: el medio no cambió
just qa-acceptance           # criterio 3 de V2 deja de ser PARCIAL
just qa-sei                   # el medidor de hueco debe reportar cerrado
just qa                      # gate completo, con lint dentro de check
```

## Progreso

_(se completa al cerrar cada unidad)_

### Work unit 1 — 2026-10-14 · fixtures que cierran los puntos ciegos: **3 de 3**

> Cerrado con el work unit 2, que resolvió el bloqueo de `sei-multichunk.mp4`.

`tools/mp4-fixtures.py`, invocado desde `tools/generate-fixtures.sh`. La codificación sigue siendo de
FFmpeg, bit a bit reproducible; el script solo hace cirugía de cajas sobre su salida y se autoverifica
con `ffmpeg -f null -`. Determinismo comprobado: dos corridas completas dan los mismos md5.

| Fixture | Qué cierra | Estado |
|---|---|---|
| `sei-mixed-sei.mp4` (4 032 B) | `pic_timing` **y** GPS en el MISMO NAL SEI | ✅ decodifica |
| `sei-stz2.mp4` (4 019 B) | `stz2` de 16 bits, que FFmpeg nunca escribe | ✅ decodifica |
| `sei-multichunk.mp4` (4 045 B) | varios chunks, único caso donde `stco` se desplaza | ✅ decodifica |

**Por qué el mixto obliga a reescribir el NAL y no a borrarlo.** Con `pic_timing` y el GPS en el mismo
NAL, un borrador que borrase el NAL entero reprobaría los frames y perdería el timing, y nada lo
detectaría. El fixture convierte esa pérdida en un fallo visible.

### El bloqueo de `stsc`: resuelto, y no era un layout exótico

El work unit anterior dejó este tercer fixture bloqueado con esta hipótesis: «`stsc` tiene un layout
que el spec no describe, 4 bytes obligatorios que FFmpeg escribe y la especificación no». **Es
falso, y lo resolved midiendo los bytes en vez de leyendo `mov_read_stsc`.**

El `stsc` del fixture original mide 28 bytes, y su payload son 20:

```
+00  00000000  version/flags
+04  00000001  entry_count = 1
+08  00000001  first_chunk            = 1
+12  00000005  samples_per_chunk     = 5
+16  00000001  sample_description_id = 1     ← los "4 bytes de más"
```

8 de cabecera + 20 de payload = 28. **Es exactamente lo que dice ISO/IEC 14496-12**: la lectura
anterior contaba «8 de entrada + 4 de más» porque nuncaGgnamedó el tercer campo.

El defecto real estaba en el generador, `tools/mp4-fixtures.py`, que escribía la entrada con
`struct.pack(">II", ...)`, **dos** uint32 en vez de tres. Con dos entradas eso deja la caja 4 bytes
por entrada más corta; el demuxer lee la segunda entrada 4 bytes tarde y se le mete dentro de la caja
vecina. De ahí el `id=40` del error que se había registrado: `0x28` son 40, y son el campo `size` de
la caja `stsz` siguiente. No era un cuarto campo misterioso — era el vecino.

Medido después del arreglo: `stsc` de 40 bytes con las entradas `(1,2,1)` y `(2,3,1)`, `stco` con los
chunks 48 y 2554, y el NAL SEI cayendo en `[52, 798)`, dentro del chunk 1 `[48, 2554)`. Esa última
comprobación es la que hace que el fixture sirva: al encoger el SEI, el segundo chunk se desplaza y
`stco` está obligado a corregirlo. Sin ella el archivo decodificaría pero no ejercitaría S7.

**Consecuencia sobre la spec: S7 deja de estar sin poder probarse.** Y el riesgo sobre el código de
producción que escribiera `stsc` era infundado: el layout es el del spec.

### Lo que este work unit cambió en el diseño

- El parser de ISO-1.9 tiene que ser consciente de que una cadena de mensajes SEI puede no parsear
  limpiamente. En el NAL de nuestro fixture, el primer mensaje (del encoder x264) tiene un
  `payloadSize` que **no decodifica como ff-coded**: medido da 34 359 242 885 bytes. Un parser que
  confíe en ese tamaño sin validarlo corrompería el archivo. Regla: si una cadena de mensajes no
  cuadra, **fallar con mensaje claro**, nunca reescribir a ciegas.
- `stz2` **encoge** respecto de `stsz` (2 bytes por entrada en vez de 4). Encoger `moov` solo es inocuo
  si `moov` es la última caja de nivel superior; el generador lo comprueba en vez de suponerlo.
- En cirugía de cajas hay tres trampas medidas, todas cometidas aquí antes de encontrarlas: un offset
  de caja calculado **antes** de un splice que desplaza lo que viene después (era `stsz`, que vive en
  `moov`, detrás de `mdat`); ajustar una caja hija **sin corregir sus contenedores**; y buscar una caja
  por el string de su tipo en vez de parsear la jerarquía.
- Una cuarta, y la más cara: **contar bytes de un hexdump sin nombrar los campos**. Leídos a ojo, 20
  bytes de payload se cuentan como «8 de entrada y 4 de más», y ese «de más» se convierte en un layout
  inexistente que bloquea trabajo entero. Nombrar cada campo contra el spec cuesta un minuto y es lo
  que distingue un bloqueo real de un error de lectura.

### Work unit 2 — 2026-10-14 · `sei-multichunk.mp4` desbloqueado, y el bloqueo era nuestro

Solo `tools/mp4-fixtures.py` y este documento. Sin tocar ISO-1.9 ni el SDK de Android.

**Verificado en esta corrida:**

| Comprobación | Resultado |
|---|---|
| `stsc` del fixture original, payload byte a byte | 20 B: `ver/flags`, `entry_count=1`, `(1, 5, 1)` — los 3 campos del spec |
| RED: `make_multichunk` con `>II` | 4 037 B, `stsc` de 32 B, `ffmpeg` → `error reading header` |
| GREEN: entrada con `>III` | 4 045 B, `stsc` de 40 B, entradas `[(1,2,1), (2,3,1)]` |
| `stco` resultante | 2 chunks: 48 y 2554 (= 48 + 2296 + 210) |
| NAL SEI dentro del chunk 1 | `[52, 798)` ⊂ `[48, 2554)` |
| Decodificación | 5 frames, sin errores |
| Determinismo | dos corridas, mismos md5 |
| `ruff check` · `ruff format` · `ty check` sobre `tools/*.py` | 0 · 3 formateados · sin errores |

Los tres checks que el generador hace ahora sobre el fixture nuevo no son decorativos: el segundo
comprueba que `stco` quedó partido de verdad, y el tercero que el SEI cae en el **primer** chunk. Un
fixture multi-chunk donde el SEI estuviera en el segundo decodificaría igual y dejaría S7 sin probar.

**Lint de Python, que hasta ahora no existía en el gate:** `ruff` y `ty` estaban disponibles en el
PATH pero nadie los corría. `ruff` encontró 11 hallazgos y los 11 están corregidos: cuatro imports
muertos en `tools/acceptance.py`, `re.S` → `re.DOTALL` en `tools/coverage.py`, `check=False`
explícito en dos `subprocess.run`, y cuatro variables sin usar en `tools/mp4-fixtures.py`. `ty` pasó
limpio la primera vez.

**Lo que este work unit NO hizo, a propósito:** la rama de producción de S7. El fixture ya existe y
decodifica; escribir el código que encoge el SEI y corrige `stco` es ISO-1.9, que sigue entero.

### Work unit 3 — 2026-10-14 · cirugía SEI a nivel de mensaje: **hecha y commiteada**

`IsoBmffSeiSanitizer`, commit `33d3b5b`, 14 pruebas con RED observado antes en los dos fixtures
reales. Elimina solo el mensaje `user_data_unregistered` que lleva la firma y conserva el resto del
NAL byte a byte.

**El hallazgo que define el parser, medido y no previsto por el plan:**

> x264 escribe un `payloadSize` que **no decodifica como ff-coded**, y lo hace en **cualquier** encode
> suyo, con o sin SEI inyectado. Medido sobre `sei-h264-gps.mp4`: un NAL de 746 B donde el tamaño
> declarado vale **18 755 906 655**. Y un `libx264` limpio, sin el filtro `h264_metadata`, muestra el
> mismo campo roto (`ff ff a8 dc`): no es un artefacto del fixture.

El plan lo sospechaba ("34 359 242 885" y "el primer mensaje del encoder x264") pero lo daba por rareza
del fixture. **Es la norma.** Nada en el mundo lo denuncia porque un decodificador H.264 **nunca
parsea el payload de un SEI**: solo recorre los límites NAL que le da el prefijo de longitud. La
cadena de mensajes no la lee nadie.

Consecuencia de diseño: un parser que avanza por el tamaño declarado se detiene seco en casi cualquier
fichero real de x264. `IsoBmffSeiSanitizer` **resincroniza**: un mensaje cuyo tamaño no encaja en lo que
queda se salta de uno en uno, y una vez marcada la cadena como rota **nada se vuelve a saltar entero**,
de modo que un tamaño basura no puede pisar por encima del mensaje real.

**Otros tres puntos medidos que la implementación necesita y que el plan daba por supuestos:**

| # | Medición | Consecuencia |
|---|---|---|
| 1 | El mensaje GPS mide **66 B exactos** en los dos fixtures (`payloadType` 1 + tamaño 1 + payload 64). | El delta de `stsz` no se estima: se mide. |
| 2 | El UUID `e9 bd…` de x264 empieza en el payload del mensaje, y el mensaje va **al final** del NAL, tras `rbsp_trailing_bits`. | Quitarlo no toca lo que hay antes, así que `pic_timing` sobrevive intacto. |
| 3 | En `moov/trak/mdia/minf/stbl/stsd`, el `avcC` empieza en el **offset 78 del payload** de la entrada visual `avc1`, no en 82. | `lengthSizeMinusOne` está en el byte 4 del payload de `avcC`; medido `0xFF` → prefijo de 4 bytes. |

**Lo que queda, y por qué no está hecho:**

La capa de la tabla de muestras (`IsoBmffSampleTable`) se empezó y se retiró porque `stz2` tiene un layout
propio —`version/flags`(4) + `reserved`(24 bits) + `field_size`(1) + `sample_count`(4), y luego
entradas de 4, 8 o 16 bits— que el lector de `stsz` no cubre, y S9 exige Supported los tres anchos.
Dejarla a medias significaba una suite roja en el árbol.

El orden que sigue, ya con las piezas de arriba medidas:

1. `IsoBmffSampleTable`: lectura de `stsz`/`stz2`, `stco`/`co64`, `stsc` y `avcC`, con los **tres
   anchos de `stz2`** y rechazo con mensaje claro cuando el tamaño nuevo no cabe en el ancho declarado.
2. Aplicación del parche a `moov` (`stsz`/`stz2` + desplazamiento de `stco`/`co64`).
3. `IsoBmffFileSanitizer` en **dos pasadas** (ver abajo).

**El punto de arquitectura que hay que decidir antes de seguir:** los cinco fixtures de este repo
ponen **`mdat` antes que `moov`**, medido. El plan asumía en S11 que al llegar a `mdat` ya se tenía la
tabla, lo cual es falso: una única pasada hacia delante no puede tener las dos cosas. Y `mdat` no se
puede materializar (S11, criterio 8). Por tanto hacen falta **dos pasadas sobre una fuente reabrible**:
la primera extrae `moov` sin tocar `mdat`, la segunda reescribe. Eso cambia la firma pública de
`IsoBmffFileSanitizer`, y encaja con `ISO-1.8` (lectura seekable), que está **hecho desde el
2026-12-11** (`odd/tasks/iso-1-8-seekable.md`); la decisión de no cablear el SEI sigue en pie.
---

## Work unit 4 — la decisión (2026-12-09)

**Decidido: NO se cablea.** Y el hueco queda **declarado y acotado**, no escondido.

### Por qué

El hueco es **sintético**. Medido, no supuesto:

| Hecho | Dónde está medido |
|---|---|
| Android pone el GPS en `moov/udta/©xyz`, e iPhone en átomos de info oculta — los dos se borran desde ISO-1.4 | §1 de este documento y `qa-oracle` |
| Ninguna cámara de consumo escribe GPS dentro de un SEI de H.264 | el fixture hubo que **inyectarlo a mano** con el filtro `h264_metadata` de FFmpeg |
| `exiftool` 13.55 **ni siquiera lo lee** | el oráculo habitual es ciego a este hueco |
| `mat2` es ciego a esto a propósito | `AGENTS.md` |

### Y el coste de cerrarlo, medido

No es «un sanitizador más». Cerrarlo exige, en este orden:

1. **`IsoBmffSampleTable`**, que **no existe**: tiene que leer `stsz` y `stz2` —con los **tres
   anchos de campo**—, `stco`/`co64`, `stsc` y `avcC`, y rechazar con un mensaje claro cuando el
   tamaño nuevo no cabe en el ancho declarado.
2. **El parche de `moov`**: `stsz`/`stz2` con el tamaño nuevo, y el desplazamiento de `stco`/`co64`
   de los chunks siguientes.
3. **`IsoBmffFileSanitizer` en dos pasadas**, porque los cinco fixtures de este repo ponen `mdat`
   **antes** que `moov` —medido— y una pasada hacia delante no puede tener las dos cosas. Eso cambia
   la **firma pública** del saneador de fichero y depende de **ISO-1.8** (lectura seekable), que
   **está hecho desde el 2026-12-11**; la decisión de no cablear sigue vigente.

Y el riesgo residual **no se puede cerrar**: los decodificadores de hardware de Android 15/16 no se
verifican sin un dispositivo (§4). Una unidad que no puede cerrar su propio riesgo no es una puerta.

### Qué se hace, entonces

1. **`just qa-sei` pasa de medidor a puerta con techo.** Mide el hueco fichero a fichero y **falla si
   crece**: la salida no puede llevar más GPS del que llevaba la entrada. Una capa que sólo informa
   es un informe; esta tiene suelo, y el suelo es el hueco medido.
   - El seuil se comprobó con un fichero de salida alterado a mano: «✗ moov-metadata.mp4: el hueco ha
     CRECIDO — 0 GPGGA en la entrada, 1 en la salida».
2. **La issue #14 se cierra como decisión documentada**, no como «hecho»: los criterios de aceptación
   que pedían el cableado **no se cumplen, y se dice por qué**.
3. **El README declara el hueco** en «Qué NO hace todavía», con la fecha y el motivo.
4. **La matriz de aceptación** dice «NO PROBADO por decisión» en el criterio 3, con el motivo y el
   puntero a este documento.
5. **`IsoBmffSeiSanitizer` se queda**: escrito, con sus 14 tests, y sin un solo llamador de
   producción. Es la prueba de que el camino existe, y queda listo por si el coste del punto 1-3
   cambia algún día.

### Lo que NO se decide aquí

Que el hueco **no se cablee hoy** no es que no se pueda. Si algún día cambia la ecuación —una cámara
que escriba GPS en un SEI, o ISO-1.8 construido por otra razón—, las tres piezas de arriba están
medidas y el orden está escrito. Lo que se decide es el **coste de hoy**: una unidad grande que abre
una dependencia con otra fase entera, a cambio de un hueco que ningún consumidor real produce.
