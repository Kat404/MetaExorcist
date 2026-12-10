# F1 — Motor fiable: que el motor no mienta

Objetivo: que ningún fichero corrupto salga como si estuviera limpio, y que el hueco de privacidad
conocido quede cerrado. Rama: `feat/f1-motor-fiable` (apila sobre `main`). Estrategia de entrega: un
commit por sub-issue, y un PR por grupo. Test runner: `just test` sobre `:core` y `:data-iso`, con
`just qa` antes de cerrar.

Las seis issues que mandan aquí son la especificación: [F1-01 #12](https://github.com/Kat404/MetaExorcist/issues/12),
[F1-02 #13](https://github.com/Kat404/MetaExorcist/issues/13), [F1-03 #14](https://github.com/Kat404/MetaExorcist/issues/14),
[F1-04 #15](https://github.com/Kat404/MetaExorcist/issues/15), [F1-05 #16](https://github.com/Kat404/MetaExorcist/issues/16) y
[F1-06 #17](https://github.com/Kat404/MetaExorcist/issues/17).

## Specs

### S1 — La copia de nivel superior valida la cabecera

> 1. Enrutar la cabecera de nivel superior por `IsoBmffHeader` antes de copiar, o rechazar explícitamente
>    `declared < 8` y `largesize < 16` con `IsoBmffParseException`.
> 2. Añadir los tests de regresión de abajo **antes** de tocar el código (RED).
> 3. Si la validación cambia el comportamiento de algún fichero válido, documentarlo en el test de
>    PRESERVE.

> - [ ] `just test` termina verde (`:core:test` + `:data-iso:test`).
> - [ ] Test nuevo: caja de nivel superior con `size = 4` → `IsoBmffParseException` **y** el sink de
>   salida no recibe bytes (`output.size == 0`).
> - [ ] Test nuevo: `largesize` con valor < 16 → mismo resultado.
> - [ ] Test nuevo: una caja válida de 8 bytes sigue pasando y la salida mide exactamente lo que la
>   entrada.
> - [ ] `just qa-playback` sigue verde sobre los fixtures generados.

### S2 — El saneador de `moov` tiene tope de profundidad

> 1. Extraer el tope de profundidad a una constante compartida por lector y saneador (una sola fuente
>    de verdad, como pide `AGENTS.md` para `CONTAINER_TYPES`).
> 2. Al superar el tope, lanzar `IsoBmffParseException` con un mensaje que nombre la profundidad.
> 3. Tests de regresión antes del cambio.

> - [ ] `just test` verde.
> - [ ] Test nuevo: 10 000 contenedores anidados → `IsoBmffParseException` (no `StackOverflowError`), y
>   la salida queda vacía.
> - [ ] Test nuevo: anidamiento legítimo (por ejemplo 8 niveles) sigue pasando y produce salida del
>   mismo tamaño.
> - [ ] `Sanitizer.sanitize` sobre ese fichero lanza `SanitizationException.MalformedFile`, no
>   `ReadFailed`.

### S3 — SEI: decidir si se cablea

> 1. Implementar la tabla de muestras (`IsoBmffSampleTable`).
> 2. Convertir `IsoBmffFileSanitizer` en dos pasadas.
> 3. Conectar `IsoBmffSeiSanitizer` en ese camino.
> 4. Convertir `just qa-sei` de medidor a **gate**.

**Decisión del owner, 2026-12-08**: aplazada al final de F1. La issue dice que el GPS dentro de un
SEI es «el único punto donde la herramienta afirma limpiar y no limpia» y que bloquea cualquier
afirmación pública; el registro ODD dice lo contrario: que no se va a cablear porque ninguna cámara
de consumo escribe GPS ahí y el coste es cirugía de `mdat` en dos pasadas. Se decide con el resto de
F1 encima de la mesa.

### S4 — La suite prueba lo que dice

> 1. Por cada aserción débil, escribir el test que falla si el comportamiento se rompe (un mutante a
>    mano basta: cambiar la línea de producción y ver el test en rojo).
> 2. Sustituir los deltas mágicos por comparación byte a byte de las regiones esperadas.
> 3. Sustituir el recorrido autorreferencial por offsets esperados calculados de forma independiente.
> 4. Documentar en el propio test qué mutante detecta.

### S5 — El saneador de JPEG existe

> 1. Implementar `JpegSanitizer` sobre `JpegSegments` + `ExifTiff`.
> 2. Tratar la trampa de la orientación.
> 3. Cubrir IFD1.
> 4. Convertir `just qa-image` de medidor a **gate**.
> 5. Renombrar o documentar `JpegSanitizerTest`.

### S6 — El `meta` de estilo ISO no se traga sus hijos en silencio

> 1. Decidir el comportamiento correcto del lector.
> 2. Escribir el test con un `meta` de estilo ISO **antes** de tocar el código.
> 3. Si el comportamiento elegido afecta a `IsoBmffFindings` o a la QA, ajustar la expectativa en el
>   mismo commit.

## Tasks

| ID   | Qué                                                              | Specs | Ruta   | Estado |
| ---- | ---------------------------------------------------------------- | ----- | ------ | ------ |
| `T1` | F1-01: la copia de nivel superior valida la cabecera            | S1    | inline | ✅ **Hecho 2026-12-09** — PR #41 |
| `T2` | F1-02: el saneador de `moov` tiene tope de profundidad            | S2    | inline | ✅ **Hecho 2026-12-09** — PR #41 |
| `T3` | F1-06: el `meta` de estilo ISO                                   | S6    | inline | ✅ **Hecho 2026-12-09** — `8e45121` |
| `T4` | F1-04: la suite prueba lo que dice                                | S4    | inline | ✅ **Hecho 2026-12-09** — `adc1528` |
| `T5` | F1-05: el saneador de JPEG                                       | S5    | inline | ✅ **Hecho 2026-12-09** — `ea2b560` |
| `T5` | F1-05: el saneador de JPEG                                       | S5    | inline | ⬜ |
| `T6` | F1-03: la decisión del SEI, con el resto de F1 encima            | S3    | inline | ⬜ |
| `T6` | F1-03: la decisión del SEI, con el resto de F1 encima            | S3    | inline | ✅ **Hecho 2026-12-09** — no se cablea; el hueco queda declarado y acotado |

**Declaración de ruta**: todo inline. `T1` y `T2` van en el mismo corte porque tocan la misma zona
de código —el paso que reescribe `moov` y el que lo copia— y la issue #13 lo pide así.

## Log

- **L1 — 2026-12-09, el orden**: el owner aplazó la decisión de SEI (#14) al final de F1, así que la
  fase se recorre en el orden del épico salvo ese.
- **L2 — 2026-12-09, T1, lo que la issue no anticipaba**: al pasar la cabecera por
  `IsoBmffHeader` apareció un segundo fallo que la issue no mencionaba: **una caja `largesize`
  válida al final del fichero se rechazaba**. La causa era el `peek`: la cabecera se pedía en dos
  tramos y el segundo pedía 16 bytes de más, así que el fichero se quedaba corto y salía un
  «Truncated box» que no era cierto. Un `mdat` grande al final de un fichero es exactamente esa
  forma, así que esto no era un caso de laboratorio: era un vídeo grande rechazado.
  El arreglo —pedir la cabecera en una sola vez, con su tamaño máximo— es la misma corrección que
  hace posible usar `IsoBmffHeader` como única fuente de verdad.
- **L3 — 2026-12-09, T2, por qué el `StackOverflowError` era peor de lo que parecía**: el tope del
  lector y el del saneador eran dos números distintos en dos ficheros, y el del saneador no era un
  número: no había tope. El `Error` escapaba como `ReadFailed`, que dice «no lo pude leer» de un
  fichero que se lee perfectamente y que es estructuralmente imposible.
- **L4 — 2026-12-09, veredicto del verificador independiente**: **cero bloqueantes** en el diseño,
  pero dos bloqueantes en el código y un aviso. Los tres eran agujeros de privacidad —la herramienta
  decía «he limpiado el fichero» y el GPS seguía dentro—:

  | | Qué era | Cómo se cerró |
  |---|---|---|
  | **B1** | Un `largesize` de cero se aceptaba como «hasta el final». La forma legal de «hasta el final» es el `size` de 32 bits a cero; un `largesize` de cero significa que la caja es más pequeña que su cabecera. Un fichero con `size == 1` y `largesize == 0` se copiaba **verbatim, metadatos incluidos**. | `extendsToEnd` se deriva del campo de 32 bits, que es el que lleva esa forma. |
  | **B2** | El tope del saneador quedaba **un nivel** por debajo del del lector: el lector comprueba la profundidad de la caja que lee, el saneador la de los hijos que va a leer. Un contenedor en el nivel 32 sin hijos lo rechazaba uno y lo aceptaba el otro. | Con un `payload` vacío no hay nada que leer, así que no hay profundidad que exceder. |
  | **A1** | Un `moov` de nivel superior con `size == 0` —un `moov` que *es* el fichero entero— se copiaba verbatim y salía como saneado. | Se rechaza con un mensaje que dice por qué. Negarse a un fichero es mejor que devolver uno que parece limpio y no lo está. |

  Los tests del verificador son superconjuntos de los míos —cazan B1 y B2, que los míos no cazaban—,
  así que **los míos se retiraron** y los suyos entraron: `IsoBmffTopLevelHeaderTest` (7) e
  `IsoBmffDepthAgreementTest` (3). El segundo es el que mejor documenta el acuerdo entre las dos
  pasadas: **el lector y el saneador tienen que rechazar exactamente la misma profundidad**, porque
  un límite que sólo aplica a una de las dos no es un límite.

- **L5 — 2026-12-09, lo que el verificador dejó como aviso y no como fallo**: el lector rechaza un
  anidamiento profundo dentro de un `udta`/`meta` que el saneador **borra** (§A2 del informe). Las
  dos pasadas discrepan, pero en el sentido que no molesta: el lector dice «no lo leo» y el saneador
  lo borra y sigue ✓. Queda escrito en el KDoc del saneador, que antes afirmaba algo más fuerte de
  lo cierto.
- **L6 — 2026-12-09, recheck**: acotado a los dos bloqueantes y al aviso, como manda el contrato de
  correcciones — una tanda, un recheck, y ni un barrido más. Los tres cerrados, sin regresiones: 176
  tests verdes, `qa-playback` con los seis `framemd5` idénticos, `qa-oracle` con los seis ficheros
  sin campo identificativo, y los fixtures reales con el mismo tamaño y el `stco` byte a byte
  idéntico. El `mdat` con `largesize` al final del fichero se sigue copiando entero ✓ y la forma
  legal de «hasta el final» (`size == 0` de 32 bits) se sigue aceptando ✓.
  Y un dato que cambia la lectura de A1: **el agujero estaba en el estado ya publicado**, no sólo en
  la rama. Un `moov` de nivel superior con `size == 0` salía copiado verbatim, con los metadatos
  dentro, y la herramienta informaba de que lo había saneado.
- **L7 — 2026-12-09, T3, la decisión**: el lector **detecta** los 4 bytes de versión/flags y los
  salta; no se niega a descender en `meta`. El motivo es que los dos estilos no se confunden: la
  cabecera de un FullBox de versión 0 son cuatro ceros, y el `size` de una caja hija nunca es cero
  (un `size == 0` dentro de un contenedor no es una hija válida). La alternativa —negarse a descender—
  habría perdido de vista `hdlr`, `keys` e `ilst` en el fichero de prueba del propio repo, y para una
  herramienta cuyo oficio es ver metadatos, no verlos es perder justo lo que existe para ver.
- **L8 — 2026-12-09, T3, lo que la issue no anticipaba**: el wart **no era de laboratorio**. El
  fixture `moov-metadata.mp4` lleva un `meta` **de estilo ISO** —4 bytes `00 00 00 00` delante de
  `hdlr`—, escrito por la herramienta que genera el fixture. El lector leía ahí un `size` de cero y
  se tragaba el resto del `meta`: sus tres hijos no se veían. Y el lector de árbol **no tiene ningún
  llamador de producción** (medido: `walk()` sólo aparece en los tests; el saneador va por
  `IsoBmffBoxSequence`), así que este cambio **no mueve ni un byte** de lo que la herramienta sanea:
  cambia lo que el módulo `:data-iso` informa.
- **L9 — 2026-12-09, T3, la evidencia**: RED con `just test-one IsoBmffTreeReaderTest` **antes** de
  tocar producción: 2 de 19 en rojo —`expected: <[moov, meta, hdlr, ilst]> but was:
  <[moov, meta, ????]>` y `the meta at depth 2 must yield its children, not swallow them ==> expected:
  <true> but was: <false>`—, y el test de estilo QuickTime en verde, que es lo que prueba que el
  cambio no toca el otro estilo. GREEN después: los 19 verdes. `just qa` entero verde (suite,
  `qa-playback` con los seis `framemd5` idénticos, `qa-oracle` con los seis ficheros sin campo
  identificativo, lint y build) y `just qa-acceptance` sin cambios: 5 PASS, 0 FAIL, 3 NO PROBADO,
  los mismos tres de siempre.
- **L10 — 2026-12-09, T3, el riesgo**: `Risk: none`. El cambio no toca ninguna firma pública, ni
  `CONTAINER_TYPES`, ni la lógica del saneador, ni el layout de un `SampleEntry`; lo único que
  cambia es lo que el lector informa de un `meta`, y eso es exactamente lo que pedía la issue. El
  umbral del subagente de auditoría de `AGENTS.md` no lo alcanza (no toca el saneador, no añade un
  tipo a `CONTAINER_TYPES`, no pasa de ~400 líneas escritas), así que no se lanzó.
- **L11 — 2026-12-09, T3, la revisión del PR lo encontró**: la heurística que decidía «estos cuatro
  bytes son version/flags» **confundía un hijo de QuickTime que declara `size == 0`** con el campo de
  versión: el lector se tragaba el resto del `meta` y **rechazaba un fichero que antes leía**. Ese
  `size == 0` dentro de un contenedor no es un hijo inválido: es lo que el propio KDoc del lector
  documenta y resuelve contra el resto del contenedor.
  El discriminador ahora son **ocho bytes**: los cuatro primeros tienen que ser una cabecera de
  FullBox —versión 0 o 1 y flags a cero— **y los cuatro siguientes tienen que ser el tamaño del
  primer hijo**, un número que quepa en el contenedor. En el estilo QuickTime, esos cuatro son el
  **tipo** del hijo, que no es un tamaño plausible.
  Con eso caen los dos avisos de la misma revisión: un `meta` que declara **versión 1** se lee bien
  —antes se leía como si fuera QuickTime— y un `meta` **vacío** ya no deja un resto negativo, porque
  el guard comprueba el tamaño del payload antes de restar.
  RED con el código viejo: caen los tres tests nuevos —el de la versión 1, el del hijo con `size == 0`
  y el del payload vacío—. Con el arreglo, los 22 verdes.
- **L12 — 2026-12-09, T4, las cuatro aserciones débiles**: todas con la misma forma —el test pasaba
- **L13 — 2026-12-09, T4, los cuatro mutantes**: cada aserción nueva se comprobó con un mutante a
- **L14 — 2026-12-09, T4, la evidencia**: `just qa` verde entero. `just coverage` **sube**:
- **L15 — 2026-12-09, T4, la revisión del PR lo encontró**: los offsets que estos tests fijan son
  un contrato con el toolchain que hizo el fixture, y el rojo tenía que decirlo. Ahora el mensaje de
  fallo lleva las versiones con las que se generaron los fixtures —las lee del manifiesto que
  escribe el generador— y dice qué hacer: regenerar con ese toolchain o actualizar los offsets.
  Antes decía «esto es deriva, no un bug del parser» sin decir cómo salir de ahí.
  Y el test que comprueba el orden de las cajas de nivel superior pasa a cubrir **los seis**
  fixtures, no tres: los que faltaban son los multi-chunk (`sei-mixed-sei`, `sei-multichunk`,
  `sei-stz2`), que son los que más formas tienen de desincronizarse y los que más se benefician de
  una expectativa de offsets independiente.
- **L16 — 2026-12-09, T5, la decisión que desbloqueaba `J3`**: el `APP1` de Exif **se sustituye
- **L17 — 2026-12-09, T5, la trampa de la orientación**: la orientación se lee **antes** de que el
- **L18 — 2026-12-09, T5, el `valueOf` que mentía**: `ExifTiff.valueOf` leía **cuatro bytes**
- **L19 — 2026-12-09, T5, la evidencia**: RED con `just test-one JpegSanitizerTest` antes de tocar
- **L20 — 2026-12-09, T5, el riesgo y lo que queda fuera**: `Risk: item 1` (reescritura de bytes de
- **L21 — 2026-12-09, T5, el verificador independiente**: **cero bloqueantes**, los siete criterios
  de aceptación de la issue **MET**, y `S5` **MET** en sus cinco puntos. La foto que sale está bien:
  el `APP1` reinyectado es byte a byte el esperado, la imagen del `SOS` en adelante es idéntica, y
  de las ventanas del Exif original **ninguna** reaparece en la salida salvo las del bloque nuevo.
  En la base, sus nueve sondas fallaban 9 de 9 (RED ✓) y un `SHORT` big-endian valía **393216** en
  vez de 6.
  Los cinco avisos que dejó son reales, y están cerrados **en una sola tanda**:
  1. **El corte de Exif/XMP no se limitaba a `APP1`**: cualquier segmento que empezara por las
     palabras de Exif se borraba en silencio, incluidos los que el KDoc dice que no toca. Ahora sólo
     se inspecciona un `APP1`.
  2. **Un Exif con offsets imposibles escapaba como `ReadFailed`**: el corte de rango del lector de
     TIFF se desborda con un offset enorme, y el `IndexOutOfBoundsException` que sale de ahí no lo
     cazaba el saneador. El corte se escribe del revés —para que no desborde— y el saneador caza
     también los errores de índice.
  3. **La marcha de segmentos perdía el `SOS` con bytes de relleno**: `FF FF E1` es legal, y la
     geometría del segmento no contaba el relleno, así que el fichero entero se rechazaba como si
     no tuviera imagen. Ahora el segmento cuenta los bytes de relleno, y los marcadores sueltos
     (`SOI`, `EOI`, `TEM`) ya no se cuentan como si llevaran carga.
  4. **El diagnóstico de `qa-image` era código muerto**: con `set -e` la receta abortaba en la
     asignación del probe antes de llegar a la rama que explicaba el fallo. La puerta fallaba con un
     «recipe failed» y sin una línea de explicación.
  5. **`just qa` no incluía la puerta de imágenes**: la puerta de pre-push que nombra `AGENTS.md`
     cubría el vídeo y no las fotos. Ahora `qa` incluye `qa-image`.
  Y los **tests del verificador**, que no los escribió el implementador: nueve sondas de contrato de
  salida (el `APP1` reinyectado byte a byte, el orden little-endian, un `SHORT` fuera de la entrada,
  el `SOS` sin desplazamiento, un JPEG sin Exif, un Exif sin orientación, un Exif corrupto, los
  límites del KDoc y el fixture real) y cuatro del `valueOf`. Los tres ficheros que el verificador
  dejó no compilaban juntos —el segundo esperaba un `JpegTestData` más rico— y se reconciliaron
  antes de entrar.
- **L22 — 2026-12-09, T5, el recheck acotado**: los cinco avisos **cerrados**, comprobados con las
  sondas **originales** del verificador y sin buscar nada nuevo:
  - un `APP2`, un `APP0`, un `COM` y un `APP13` que empiecen por las palabras de Exif **sobreviven**;
  - un Exif con el offset de IFD0 desbordado **se descarta y la imagen sobrevive**;
  - los bytes de relleno y el marcador suelto `FF 01` **dejan el `SOS` en su sitio**, y la imagen sale
    byte a byte idéntica, sin un solo byte huérfano;
  - el diagnóstico de `qa-image` **imprime el test que falla**, el mensaje y la traza;
  - y `just qa` corre la puerta de imágenes **una sola vez**.
  Y el verificador encontró dos huecos reales en los tests ya comprometidos: nada fijaba el
  **desbordamiento** del offset de IFD0 —el test de Exif corrupto corrompía el *magic*, no el offset—,
  y el **marcador suelto** no estaba probado, sólo los bytes de relleno. Con sus siete tests nuevos
  —cinco de geometría y dos del `justfile`— el hueco queda cerrado: en la base fallan **7 de 7**.
- **L23 — 2026-12-09, T5, la revisión del PR encontró dos blockers**: el **XMP extendido** —
  `http://ns.adobe.com/xmp/extension/`, su propio `APP1` y el mismo GPS dentro— sobrevivía porque
  el prefijo no coincidía, y el README decía que el XMP se borra. Ahora es un segundo prefijo en la
  misma rama, con su test. Y la **lectura del valor de la orientación** estaba fuera del `try`: una
  entrada corrupta abortaba el saneado entero, en contra de lo que promete el KDoc. Ahora la lectura
  también está dentro, y hay un test que fija el contrato: un bloque corrupto → la foto sale limpia.
  Los seis avisos, cerrados:
  - **A1** · `valueOf` suma `base` en las entradas que no son inline. La rama `else` leía en el índice
    del payload en vez de en el del bloque TIFF, y el KDoc nuevo decía «whatever shape it takes».
  - **A2** · el probe ya no supone que la salida mengüe: un JPEG sin metadatos sale del mismo tamaño,
    y el tamaño no es un contrato. Lo que el fichero tiene que cumplir lo mide la capa de abajo.
  - **A3** · la puerta mira también `Make`/`Model`/`Software`/`DateTimeOriginal`, que es lo que el
    README promete y lo que ninguna puerta comprobaba.
  - **A4** · un probe huérfano ya no pone la suite entera en rojo: sin `QA_DIR` el test se salta, y la
    receta que lo usa sigue exigiendo sus ficheros.
  - **A5** · la cabecera ya no se recorre entera en cada trozo, sólo cuando el trozo puede traer el
    marcador. Era un coste cuadrático con un perfil ICC de varios megabytes.
  - **A6** · el `payloadStart` de un marcador standalone cuenta también los bytes de relleno, que la
    geometría de `payloadEnd` ya contaba.
- **L24 — 2026-12-09, T6, la decisión del SEI**: **no se cablea**, y el hueco queda **declarado y
  acotado**. El motivo es que el hueco es **sintético**: ninguna cámara de consumo escribe GPS en un
  SEI de H.264 —Android lo pone en `moov/udta/©xyz` e iPhone en átomos de info oculta, y los dos se
  borran desde ISO-1.4—, el fixture hubo que **inyectarlo a mano** con el filtro `h264_metadata` de
  FFmpeg, y `exiftool` 13.55 ni siquiera lo lee.
  Y el coste de cerrarlo es una unidad grande: `IsoBmffSampleTable` (que no existe, con los **tres
  anchos de `stz2`**), el parche de `moov`, y `IsoBmffFileSanitizer` en **dos pasadas** —porque los
  cinco fixtures ponen `mdat` antes que `moov`, medido— con **cambio de firma pública** y una
  dependencia con **ISO-1.8**, que sigue sin construir. Y el riesgo residual no se puede cerrar: los
  decodificadores de hardware de Android 15/16 no se verifican sin un dispositivo.
  El detalle completo, con las medidas, está en [`iso-1-9-sei.md`](./iso-1-9-sei.md) §Work unit 4.
- **L25 — 2026-12-09, T6, lo que se hizo con la decisión**: `just qa-sei` pasa de **medidor** a
  **puerta con techo**: mide el hueco fichero a fichero y **falla si crece** —la salida no puede
  llevar más GPS del que llevaba la entrada—. El techo se comprobó con una salida alterada a mano:
  «✗ moov-metadata.mp4: el hueco ha CRECIDO — 0 GPGGA en la entrada, 1 en la salida». La matriz de
  aceptación dice «NO PROBADO **por decisión**» en el criterio 3, con el motivo y el puntero; el
  criterio 2 ya no dice que el motor de imágenes no existe (existe desde el 2026-12-09 y
  `just qa-image` lo mide); y el README declara el hueco en «Qué NO hace todavía», con la fecha y el
  motivo.
  `IsoBmffSeiSanitizer` se queda escrito, con sus 14 tests y **sin un solo llamador de producción**:
  es la prueba de que el camino existe.
- **L26 — 2026-12-09, T6, la revisión del PR afiló el techo**: la puerta medía **una** sentencia
  NMEA —`GPGGA`— y el hueco declarado es «GPS dentro de un SEI». Un `GPRMC`, un `GNRMC` o una
  codificación binaria del mismo dato pasaban el techo sin que nadie se enterase. Ahora mide el
  patrón entero —`G[PN][A-Z]{3},`—, que cubre el `GP` del GPS y el `GN` del GNSS.
  Con un matiz que la sonda no dice y que conviene escribir: el fixture inyecta el GPS **sin** el
  prefijo `$` del NMEA estándar, así que el patrón que propone la revisión (`\$GP(GGA|RMC|…)`)
  habría medido **cero** en todos los ficheros y el techo no habría medido nada.
  Y el techo **entra en el gate de pre-push**: `just qa` incluye ahora `qa-sei`, porque un techo
  que sólo se mira en `qa-all` está a medio camino de ser un informe.
- **L11 — 2026-12-09, T4, las cuatro aserciones débiles**: todas con la misma forma —el test pasaba
  aunque el comportamiento estuviera roto— y todas en `:data-iso`:
  1. **El test de marcas de tiempo daba por bueno un prefijo `0,0,0,0`**, que es la versión y los
     flags en cero —y la producción los **preserva**—, así que un saneador que pusiera a cero el
     byte de versión pasaba. Ahora los flags llevan `0x001234`, que es la única forma de distinguir
     «preservado» de «puesto a cero».
  2. **El test de los offsets del fixture aceptaba uno de siete tipos** en cada posición (`ftyp`,
     `free`, `mdat`, `moov`, `uuid`, `skip`, `moof`). Si el tipo correcto es uno solo, se escribe
     el tipo solo.
  3. **El test del SEI afirmaba un delta de «66 bytes»** sin decir qué bytes cambiaban. Ahora
     compara byte a byte contra el NAL con el mensaje del GPS quitado, y ese quitado se calcula a
     mano: el campo ff-coded se lee hacia atrás, a partir de donde empieza la carga útil.
  4. **El recorrido de las cajas de nivel superior sumaba los tamaños que devolvía el parser bajo
     prueba**: la expectativa salía del código que tenía que probar. Los offsets ahora son
     constantes medidas en el fichero con `grep -abo`.
- **L12 — 2026-12-09, T4, los cuatro mutantes**: cada aserción nueva se comprobó con un mutante a
  mano, aplicado y revertido:

  | Caso | Mutante | Observado |
  |---|---|---|
  | marcas de tiempo | `zeroTimestamps` rellena desde el byte 0 | 6 tests en rojo: «array contents differ at index [0], expected: <1> but was: <0>» |
  | offsets del fixture | la expectativa de un offset a `skip` | rojo: «expected 'skip' at byte 36 but found 'free'»; la comprobación de los siete lo habría dejado pasar |
  | SEI | el saneador **blanca** el mensaje en vez de quitarlo | mismo tamaño y sin `GPGGA`: el test viejo pasaba, el nuevo cae: «array lengths differ, expected: <7> but was: <104>» |
  | recorrido | `payloadSize` descuenta un byte de más | rojo en los tres fixtures |

  Y una honestidad que toca escribir: **el cuarto mutante también lo habría cazado el recorrido
  viejo**. Su defecto no era ciego, era **autorreferencial** —decidía lo correcto con los números
  del código bajo prueba, así que sólo podía confirmar que el parser era coherente consigo mismo,
  nunca que coincidía con el fichero.
- **L13 — 2026-12-09, T4, la evidencia**: `just qa` verde entero. `just coverage` **sube**:
  `:data-iso` de 90 %/84 % a **92 %/85 %**, `:core` igual en 85 %/68 %. Y un riesgo que hereda esta
  unidad: los offsets escritos a mano son un contrato con la versión de FFmpeg, así que
  `IsoBmffBoxSequenceTest` se ha summedido a ese contrato con la misma dependencia que
  `IsoBmffFindingsTest`. Los dos mensajes de aserción lo dicen, para que quien los vea mire el
  fixture y no el parser.
  `Risk: none`: la unidad no toca producción —es la red de seguridad, no el motor—, así que no
  cambia el comportamiento de nada; y los cuatro mutantes, aplicados y revertidos, son la prueba
  de que la red nueva muerde.
- **L14 — 2026-12-09, T5, la decisión que desbloqueaba `J3`**: el `APP1` de Exif **se sustituye
  entero**, no se reescribe. El bloqueo que `J3` llevaba desde el 2026-10-16 era de *reescritura*:
  borrar bytes sueltos de un Exif exige saber exactamente cuáles son —cuatro dentro de la entrada,
  o `count × type.size` fuera—, y ese es el error que casi corrompe una cabecera. Sustituyendo el
  bloque, la pregunta no llega a plantearse. Y con el bloque sale el `IFD1` —el thumbnail, que trae
  su propio GPS— sin entrar en él.
- **L15 — 2026-12-09, T5, la trampa de la orientación**: la orientación se lee **antes** de que el
  bloque se vaya, y vuelve sola en un `APP1` nuevo de 34 bytes. El bloque se escribe **big-endian**
  siempre: cada bloque Exif lleva su propio orden de bytes, así que un lector lo lee bien, y un
  solo camino es una sola cosa que se puede equivocar. Lo que **no** se hace —y es lo que hace
  `mat2`— es guardar el Exif entero con el GPS dentro borrado: eso conserva la cámara, el modelo,
  el software y la hora, que también son identidad.
- **L16 — 2026-12-09, T5, el `valueOf` que mentía**: `ExifTiff.valueOf` leía **cuatro bytes**
  siempre. Para un `SHORT` —que es como viaja la orientación— eso devuelve el valor **desplazado
  dieciséis bits a la izquierda** en un bloque big-endian: un número que parece plausible y no lo
  es. Ahora lee dos bytes cuando el tipo es SHORT. El método cambió sin cambiar la firma, y no
  tenía **un solo llamador**: la puerta lo llama ahora.
- **L17 — 2026-12-09, T5, la evidencia**: RED con `just test-one JpegSanitizerTest` antes de tocar
  producción: «JPEG is recognised, but cleaning it is not implemented yet». GREEN: 18 tests.
  La capa `just qa-image`, con el saneador roto a propósito para que el GPS sobreviva: **«13 campos
  GPS sobreviven en la salida»** y **«7 campos GPS sobreviven en la salida»**, exit 1 — la puerta
  muerde y no sólo informa. `just qa` y `just qa-all` verdes, y `just coverage` sube `:core` de
  85 %/68 % a **87 %/73 %**.
- **L18 — 2026-12-09, T5, el riesgo y lo que queda fuera**: `Risk: item 1` (reescritura de bytes de
  un fichero real: una foto corrupta o girada es un fallo visible para el usuario) e `item 3`
  (contrato de salida), los dos que dice la issue #16. Por eso la unidad lleva **verificación
  independiente** del diff y `just qa-image` como puerta.
  Y lo que **queda fuera**, declarado y no escondido: el motor quita el `APP1` de Exif y el de XMP,
  y **no** toca `COM` (comentarios), `APP13` (bloque de Photoshop, que puede llevar IPTC y GPS) ni
  `APP2` (perfil de color). Tampoco hay lectura de `HEIC`. Está escrito en el KDoc del saneador: es
  una lista de lo que la herramienta cubre, no una promesa de que barre el formato.
- **L19 — 2026-12-09, T5, el verificador independiente**: **cero bloqueantes**, los siete criterios
  de aceptación de la issue **MET**, y `S5` **MET** en sus cinco puntos. La foto que sale está bien:
  el `APP1` reinyectado es byte a byte el esperado, la imagen del `SOS` en adelante es idéntica, y
  de las ventanas del Exif original **ninguna** reaparece en la salida salvo las del bloque nuevo.
  En la base, sus nueve sondas fallaban 9 de 9 (RED ✓) y un `SHORT` big-endian valía **393216** en
  vez de 6.
  Los cinco avisos que dejó son reales, y están cerrados **en una sola tanda**:
  1. **El corte de Exif/XMP no se limitaba a `APP1`**: cualquier segmento que empezara por las
     palabras de Exif se borraba en silencio, incluidos los que el KDoc dice que no toca. Ahora sólo
     se inspecciona un `APP1`.
  2. **Un Exif con offsets imposibles escapaba como `ReadFailed`**: el corte de rango del lector de
     TIFF se desborda con un offset enorme, y el `IndexOutOfBoundsException` que sale de ahí no lo
     cazaba el saneador. El corte se escribe del revés —para que no desborde— y el saneador caza
     también los errores de índice.
  3. **La marcha de segmentos perdía el `SOS` con bytes de relleno**: `FF FF E1` es legal, y la
     geometría del segmento no contaba el relleno, así que el fichero entero se rechazaba como si
     no tuviera imagen. Ahora el segmento cuenta los bytes de relleno, y los marcadores sueltos
     (`SOI`, `EOI`, `TEM`) ya no se cuentan como si llevaran carga.
  4. **El diagnóstico de `qa-image` era código muerto**: con `set -e` la receta abortaba en la
     asignación del probe antes de llegar a la rama que explicaba el fallo. La puerta fallaba con un
     «recipe failed» y sin una línea de explicación.
  5. **`just qa` no incluía la puerta de imágenes**: la puerta de pre-push que nombra `AGENTS.md`
     cubría el vídeo y no las fotos. Ahora `qa` incluye `qa-image`.
  Y los **tests del verificador**, que no los escribió el implementador: nueve sondas de contrato de
  salida (el `APP1` reinyectado byte a byte, el orden little-endian, un `SHORT` fuera de la entrada,
  el `SOS` sin desplazamiento, un JPEG sin Exif, un Exif sin orientación, un Exif corrupto, los
  límites del KDoc y el fixture real) y cuatro del `valueOf`. Los tres ficheros que el verificador
  dejó no compilaban juntos —el segundo esperaba un `JpegTestData` más rico— y se reconciliaron
  antes de entrar.
- **L20 — 2026-12-09, T5, el recheck acotado**: los cinco avisos **cerrados**, comprobados con las
  sondas **originales** del verificador y sin buscar nada nuevo:
  - un `APP2`, un `APP0`, un `COM` y un `APP13` que empiecen por las palabras de Exif **sobreviven**;
  - un Exif con el offset de IFD0 desbordado **se descarta y la imagen sobrevive**;
  - los bytes de relleno y el marcador suelto `FF 01` **dejan el `SOS` en su sitio**, y la imagen sale
    byte a byte idéntica, sin un solo byte huérfano;
  - el diagnóstico de `qa-image` **imprime el test que falla**, el mensaje y la traza;
  - y `just qa` corre la puerta de imágenes **una sola vez**.
  Y el verificador encontró dos huecos reales en los tests ya comprometidos: nada fijaba el
  **desbordamiento** del offset de IFD0 —el test de Exif corrupto corrompía el *magic*, no el offset—,
  y el **marcador suelto** no estaba probado, sólo los bytes de relleno. Con sus siete tests nuevos
  —cinco de geometría y dos del `justfile`— el hueco queda cerrado: en la base fallan **7 de 7**.
- **L21 — 2026-12-09, T6, la decisión del SEI**: **no se cablea**, y el hueco queda **declarado y
  acotado**. El motivo es que el hueco es **sintético**: ninguna cámara de consumo escribe GPS en un
  SEI de H.264 —Android lo pone en `moov/udta/©xyz` e iPhone en átomos de info oculta, y los dos se
  borran desde ISO-1.4—, el fixture hubo que **inyectarlo a mano** con el filtro `h264_metadata` de
  FFmpeg, y `exiftool` 13.55 ni siquiera lo lee.
  Y el coste de cerrarlo es una unidad grande: `IsoBmffSampleTable` (que no existe, con los **tres
  anchos de `stz2`**), el parche de `moov`, y `IsoBmffFileSanitizer` en **dos pasadas** —porque los
  cinco fixtures ponen `mdat` antes que `moov`, medido— con **cambio de firma pública** y una
  dependencia con **ISO-1.8**, que sigue sin construir. Y el riesgo residual no se puede cerrar: los
  decodificadores de hardware de Android 15/16 no se verifican sin un dispositivo.
  El detalle completo, con las medidas, está en [`iso-1-9-sei.md`](./iso-1-9-sei.md) §Work unit 4.
- **L22 — 2026-12-09, T6, lo que se hizo con la decisión**: `just qa-sei` pasa de **medidor** a
  **puerta con techo**: mide el hueco fichero a fichero y **falla si crece** —la salida no puede
  llevar más GPS del que llevaba la entrada—. El techo se comprobó con una salida alterada a mano:
  «✗ moov-metadata.mp4: el hueco ha CRECIDO — 0 GPGGA en la entrada, 1 en la salida». La matriz de
  aceptación dice «NO PROBADO **por decisión**» en el criterio 3, con el motivo y el puntero; el
  criterio 2 ya no dice que el motor de imágenes no existe (existe desde el 2026-12-09 y
  `just qa-image` lo mide); y el README declara el hueco en «Qué NO hace todavía», con la fecha y el
  motivo.
  `IsoBmffSeiSanitizer` se queda escrito, con sus 14 tests y **sin un solo llamador de producción**:
  es la prueba de que el camino existe.
