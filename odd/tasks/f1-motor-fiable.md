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
| `T1` | F1-01: la copia de nivel superior valida la cabecera            | S1    | inline | ✅ **Hecho 2026-12-09** |
| `T2` | F1-02: el saneador de `moov` tiene tope de profundidad            | S2    | inline | ✅ **Hecho 2026-12-09** |
| `T3` | F1-06: el `meta` de estilo ISO                                   | S6    | inline | ⬜ |
| `T4` | F1-04: la suite prueba lo que dice                                | S4    | inline | ⬜ |
| `T5` | F1-05: el saneador de JPEG                                       | S5    | inline | ⬜ |
| `T6` | F1-03: la decisión del SEI, con el resto de F1 encima            | S3    | inline | ⬜ |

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
