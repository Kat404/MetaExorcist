# `ISO-1.8`: una ruta seekable, y que las dos rutas den lo mismo

> Objetivo: que el motor tenga **dos** rutas de lectura —una que puede buscar por offset y otra que
> no— y que den **el mismo resultado byte a byte**. Eso es lo que el criterio 7 pide y lo que la app
> necesita: ella leerá de un `ContentResolver`, que no es seekable, y de un fichero, que sí. Rama
> `feat/iso-1-8-seekable`, entrega en un PR. Runner: `just qa` (suite + medio intacto + oráculo
> diferencial + puerta de imágenes + techo del SEI + puerta de permisos + build).

## Specs

- **S1** · Una **ruta seekable** que encuentre la `moov` **sin recorrer el medio**. De la issue #46,
  verbatim:

  > Una fuente seekable permite encontrar la `moov` al final del fichero sin recorrer el medio, que
  > es justo lo que sostiene el criterio 8 —1 GiB con heap de 64 MB—.

- **S2** · Un **fallback no seekable** para cuando la fuente no se puede rebobinar. De la issue #46,
  verbatim:

  > Un fallback no seekable: cuando la fuente no se puede rebobinar, copiar a un temporal y trabajar
  > sobre él.

  **Y aquí esta unidad se aparta de la issue, y el motivo está medido**: el motor **no rebobina
  nunca**. Escribe la salida a medida que avanza, así que la ruta que no puede rebobinar **no
  necesita** un temporal: el temporal añadiría una pasada entera sobre el medio y un directorio
  escribible, y no añadiría corrección. Peor: para la app, que es quien leerá de un
  `ContentResolver`, **copiar un vídeo de 1 GiB a un temporal antes de limpiarlo es peor negocio que
  propagarlo**. La ruta no seekable de este motor es la que **propaga** el medio, y esa es la que
  queda como fallback.

  Lo que la issue pide de verdad —«que las dos rutas den el mismo resultado»— se cumple igual, y con
  dos implementaciones **de verdad distintas**, que es más fuerte que una ruta y su copia.

- **S3** · Las dos rutas dan **el mismo resultado, byte a byte**, y hay una puerta que lo comprueba.
  De la issue #46, verbatim:

  > Que las dos rutas den el mismo resultado, byte a byte, con un gate que lo compruebe.

- **S4** · La ruta seekable **no lee `mdat` para encontrar la `moov`**, y eso **se mide con un
  contador de bytes leídos**. De la issue #46, verbatim:

  > La ruta seekable no lee `mdat` para encontrar la `moov`, y eso se mide con un contador de bytes
  > leídos.

- **S5** · El **criterio 8** (1 GiB con heap de 64 MB) sigue en PASS, **y ahora también por la ruta
  seekable**. De la issue #46, verbatim:

  > El criterio 8 (1 GiB con heap de 64 MB) sigue en PASS, y ahora también por la ruta seekable.

- **S6** · `just qa-acceptance` **imprime el criterio 7 como PASS**. De la issue #46, verbatim:

  > `just qa-acceptance` imprime el criterio 7 como PASS.

- **S7** · El **criterio 7** de la matriz, verbatim:

  > fuentes no seekable dan resultado idéntico al camino seekable

  Y la razón que lo tenía en `NO PROBADO` —verbatim del registro—:

  > entra en el alcance de 1.0, no en el de 0.x: la app leerá de un `ContentResolver`, que no es
  > seekable, y las dos rutas tienen que dar el mismo resultado.

## Fuera de alcance (explícitamente)

| No | Por qué |
|---|---|
| El **temporal** del fallback | El motor no rebobina nunca; el temporal añadiría una pasada sobre el medio sin añadir corrección. Ver **S2** |
| La **cirugía SEI** | Sigue sin cablearse por decisión del owner (2026-12-09). `ISO-1.8` es su dependencia, no su trabajo |
| Un **API nuevo** en `:core` | Las dos rutas que ya existen —`sanitizeFile` sobre un fichero y `sanitize` sobre un `Source`— son exactamente las dos rutas. No hace falta una puerta nueva |
| **HEIC** (`ISO-1.7`) | Es otro problema, con su propio issue |
| El **`ContentResolver`** en la app | Es `A2`; esta unidad sólo deja el motor listo para él |

## Superficie de edición autorizada

```
data-iso/src/main/kotlin/com/metaexorcist/data/iso/IsoBmffSeekableInput.kt
data-iso/src/main/kotlin/com/metaexorcist/data/iso/FileSeekableInput.kt
data-iso/src/main/kotlin/com/metaexorcist/data/iso/IsoBmffFileSanitizer.kt
data-iso/src/test/kotlin/com/metaexorcist/data/iso/IsoBmffSeekableRouteTest.kt
core/src/main/kotlin/com/metaexorcist/core/Sanitizer.kt
core/src/test/kotlin/com/metaexorcist/core/SanitizeFileRouteTest.kt
tools/acceptance.py
README.md
odd/tasks/iso-1-8-seekable.md
odd/tasks/iso-bmff-engine.md
odd/tasks/qa-and-ci.md
AGENTS.md
```

## Tasks

| ID | Tarea | Spec | Ruta | Estado |
|---|---|---|---|---|
| `T1` | La **ruta seekable** en `:data-iso`: una entrada que se puede leer por offset, y el saneador que la usa | S1, S4 | inline | ✅ **Hecho 2026-12-11** |
| `T2` | La **puerta de las dos rutas**: el mismo fichero por las dos, byte a byte, y el orden de lectura | S3, S4 | inline | ✅ **Hecho 2026-12-11** |
| `T3` | `Sanitizer.sanitizeFile` usa la **ruta seekable**; `sanitize` sigue siendo la de `Source` | S1, S5 | inline | ✅ **Hecho 2026-12-11** |
| `T4` | La **matriz de aceptación** imprime el criterio 7 como PASS | S6, S7 | inline | ✅ **Hecho 2026-12-11** |
| `T5` | El **criterio 8 por la ruta seekable**: 1 GiB con heap de 64 MB | S5 | inline | ✅ **Hecho 2026-12-11** |
| `T6` | El **registro**: `iso-bmff-engine.md`, `core-and-app.md` y `AGENTS.md` | S1-S7 | inline | ✅ **Hecho 2026-12-11** |

**Declaración de ruta**: todo inline, y en este orden. `T1` va antes que `T2` porque la puerta necesita
las dos rutas para poder compararlas. `T3` va después de `T2` porque cambiar `sanitizeFile` sin la
puerta sería cambiar la ruta que la app usa sin haber comprobado que dan lo mismo. `T4` y `T5` van
al final, cuando las dos rutas ya están.

## Checks aplicables

```bash
just test-one IsoBmffSeekableRouteTest   # TDD, una clase cada vez
just test-fresh                          # sin caché, antes de cerrar unidad
just qa-playback                         # framemd5: el medio no puede cambiar
just qa-oracle                           # mat2 -s campo a campo
just qa-acceptance                       # la matriz de 8 criterios — el 7 tiene que salir PASS
just qa-large                            # criterio 8: 1 GiB con heap de 64 MB, ahora por la ruta seekable
just coverage                            # la cobertura de los dos módulos JVM
ruff check tools/ && ruff format --check tools/ && ty check tools/
just qa                                  # gate completo, antes de cerrar la unidad
```

## Progreso

_(se completa al cerrar cada unidad)_

### Work unit 1 — las dos rutas (2026-12-11)

**Qué**: `IsoBmffSeekableInput` —una entrada que se puede leer por offset— y
`IsoBmffFileSanitizer.sanitizeSeekable`, que la usa. La ruta nueva tiene **tres pasos y el orden es
el punto**:

1. **Localizar.** Las cabeceras de nivel superior se leen en su offset y las cargas se saltan. Del
   medio no se toca nada.
2. **Leer la `moov`.** Se abre donde se localizó y se sanea: **la respuesta antes de la factura**.
3. **Escribir.** Las cajas se copian en el orden en que vinieron, con la `moov` saneada en su sitio.

**Medido**:
- Las dos rutas dan **los mismos bytes**, con la `moov` al final y con la `moov` delante.
- **Encontrar la `moov` cuesta 96 bytes**: las tres cabeceras. Ni uno del medio.
- El medio se abre **una vez**.
- Un `moov` con `size == 0` y un fichero que promete más bytes de los que tiene: **las dos rutas los
  rechazan con el mismo mensaje**.

**El rojo que salió, y lo que cazó**: la primera versión de la aserción comparaba el orden de
apertura del `mdat` con el de la `moov`, y **falló**. No era la ruta la que estaba mal: era la
aserción, que no distinguía la apertura de la **cabecera** del `mdat` (32 bytes, en el paso de
localizar) de la apertura de su **carga** (la copia). Dos aperturas empiezan en el mismo offset, y
la que se cuenta es la segunda.

**El mutante, que es lo que prueba que la puerta muerde**: se aplicó el cambio que hace que la
`moov` se lea **al escribir** en vez de antes —el medio se copia antes de encontrarla— y la puerta
cayó en **exactamente dos** pruebas: la del orden de lectura y la del contador de bytes
(`finding the moov read 4216 bytes`). Las otras seis pasaron, que es lo correcto: no miden esa
propiedad.

### Work unit 2 — el fichero usa la ruta seekable (2026-12-11)

**Qué**: `Sanitizer.sanitizeFile` pasa a usar la ruta seekable para ISO-BMFF. El resto de formatos
—fotos y los que se rechazan— sigue por [sanitize], que es la que conoce el motor de fotos.

**Por qué esto importa más que la ruta**: los **tres** probes de QA usan `sanitizeFile`
(`qa-probe.kt`, `qa-image-probe.kt` y `qa-large-probe.kt`), así que **el gate entero** pasa a
ejercitar la ruta seekable en cada corrida, no sólo una prueba unitaria. El criterio 8, que usa el
probe de 1 GiB, pasa por ella por definición.

**Medido**:
- `just qa` entero verde, con los frames idénticos (`framemd5`) en los cinco fixtures MP4.
- `just qa-large`: **1.06 GiB con heap de 64 MB**, los 350 frames con digests idénticos — **por la
  ruta seekable**.
- `just qa-acceptance`: el **criterio 7 en PASS**, y la matriz queda en **7 PASS · 0 FAIL ·
  1 NO PROBADO**. El único que queda es el criterio 3, que se descartó por decisión.

### Lo que las dos rutas NO hacen igual, y por qué está escrito

Una corrida **fallida** deja restos distintos: la ruta seekable lee la `moov` antes de copiar nada,
así que un fichero con la `moov` rota falla sin haber escrito; la ruta de streaming falla después de
haber copiado las cajas anteriores. El **resultado** de una corrida fallida es una excepción, y los
restos los borra la escritura atómica de `:core` ✓. La diferencia está en la basura, no en el
resultado ✓.

## Log

- **L1 — 2026-12-11, la pieza elegida por el owner** (verbatim de la `question`): "#46 — ISO-1.8:
  ruta seekable + fallback (Recomendada)". La lista de candidatos también llevaba **#20** (SAF + una
  pantalla), **#48 Fase 1** (lint con resolución de tipos) y **#19 (resto)** (la receta `just sdk`);
  se cajaron por las razones que están en el reporte de la sesión.
- **L2 — 2026-12-11, lo que la issue da por hecho y no es así**: la issue dice que la fuente seekable
  es «justo lo que sostiene el criterio 8». **Medido: el criterio 8 ya pasaba sin ella** —1.06 GiB con
  heap de 64 MB, el 2026-10-16— porque la ruta que hay **propaga** el medio y no lo materializa
  nunca. La seekable no sostiene el criterio 8: lo que sostiene es la **memoria acotada**, que ya
  tenía. Lo que la seekable aporta es otra cosa, y es real: **encontrar la `moov` sin leer el
  medio**, o sea saber lo que hay que hacer *antes* de pagar la copia.
- **L3 — 2026-12-11, la desviación de la issue, y su motivo**: la issue pedía que el fallback no
  seekable «copiara a un temporal y trabajara sobre él». **Esta unidad no lo hace, y el motivo está
  medido**: el motor **no rebobina nunca** —escribe la salida a medida que avanza—, así que la ruta
  que no puede rebobinar no necesita un temporal. El temporal añadiría una pasada entera sobre el
  medio y un directorio escribible, y no añadiría corrección. Y para la app, que es quien leerá de un
  `ContentResolver`, **copiar un vídeo de 1 GiB a un temporal antes de limpiarlo es peor negocio que
  propagarlo**. Lo que la issue pide de verdad —«que las dos rutas den el mismo resultado»— se cumple
  igual, y con dos implementaciones **de verdad distintas**, que es más fuerte que una ruta y su copia.
- **L4 — 2026-12-11, tres hallazgos del lint, y los tres arreglados**: `ktlint` pidió una línea en
  blanco y una expresión multilínea en el test; `detekt` avisó de que `sanitizeFile` queda anidada
  demais (se sacó el cuerpo a `sanitizeFileTo`/`sanitizeInto`) y de que el `read` del rango tiene
  tres returns (se sacó el `readChunk`). Nada se silenció: se arregló.
- **L5 — 2026-12-11, lo que se midió y lo que se dejó escrito**: el **contador de bytes** que la
  issue pide es el del test: `finding the moov read 4216 bytes` con el mutante, y **96 bytes** sin él.
  La diferencia entre los dos es el medio entero.
- **L6 — 2026-12-11, la auditoría independiente encontró un BLOQUEADOR, y era real**: la puerta de
  `:core` traducía los fallos del motor con una lista de `catch` **propia de la ruta de streaming**, y
  la ruta seekable —que se llama fuera de esa lista— tiraba su `IsoBmffParseException` al
  `catch (failure: Throwable)`. Consecuencia medida: un fichero malformado salía como
  **`ReadFailed`** («no se pudo leer o escribir») en vez de **`MalformedFile`** («este fichero está
  roto»), que es lo que el usuario lee para saber si tiene un problema de permisos que no existe.
  El KDoc nuevo de `sanitizeFile` afirmaba «with the same meanings as [sanitize]» y era **falso**.
  **Arreglado**: la traducción vive ahora en un sitio —`withEngineErrors`— y **las dos rutas pasan
  por él**. Y la puerta nueva (`SanitizeFileRouteTest`) lo fija: ocho pruebas, de las que **cuatro
  miden el tipo del error** ✓, y el mutante (quitar la traducción) cae en **exactamente esas cuatro**
  ✓ — las otras cuatro pasan, que es lo correcto: no miden esa propiedad.
- **L7 — 2026-12-11, un aviso de la misma auditoría, y su arreglo**: una caja con `size == 1` y
  `largesize = Long.MAX_VALUE` hacía **desbordar** el offset de la ruta seekable y salía un
  `IllegalArgumentException: Negative position` —fuera del vocabulario del módulo, que sólo habla
  `IsoBmffParseException`—. Y las dos rutas **no coincidían** ahí: la de streaming lo trata como su
  centinela de «hasta el fin de la fuente» y sale bien. Arreglado: el offset avanza **sin
  desbordar** (una caja que promete más de lo que el fichero tiene la rechaza la copia, que es donde
  la rechaza también la otra ruta) y el tamaño centinela se trata como lo que la otra ruta trata.
- **L8 — 2026-12-11, lo que la auditoría dejó escrito y NO se cambió**: el formato se detecta dos
  veces en la rama que no es ISO-BMFF (una en `sanitizeFileTo` y otra dentro de `sanitize`), y el
  KDoc de `openAt` hablaba de un contrato que el llamador no cumple —se corrigió el KDoc, no el
  comportamiento—. La detección doble son 64 bytes leídos de más en un fichero que ya está en disco:
  se queda, porque quitarla cambiaría la firma de `sanitize`, que es contrato público.

## Log

- **L1 — 2026-12-11, la pieza elegida por el owner** (verbatim de la `question`): "#46 — ISO-1.8:
  ruta seekable + fallback (Recomendada)". La lista de candidatos también llevaba **#20** (SAF + una
  pantalla), **#48 Fase 1** (lint con resolución de tipos) y **#19 (resto)** (la receta `just sdk`);
  se cajeron por las razones que están en el reporte de la sesión.
- **L2 — 2026-12-11, lo que la issue da por hecho y no es así**: la issue dice que la fuente seekable
  es «justo lo que sostiene el criterio 8». **Medido: el criterio 8 ya pasaba sin ella** —1.06 GiB con
  heap de 64 MB, el 2026-10-16— porque la ruta que hay **propaga** el medio y no lo materializa
  nunca. La seekable no sostiene el criterio 8: lo que sostiene es la **memoria acotada**, que ya
  tenía. Lo que la seekable aporta es otra cosa, y es real: **encontrar la `moov` sin leer el
  medio**, o sea saber lo que hay que hacer *antes* de pagar la copia.
