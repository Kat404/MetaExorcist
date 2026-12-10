# MetaExorcist

![CI](https://github.com/Kat404/MetaExorcist/actions/workflows/ci.yml/badge.svg)
[![Licencia](https://img.shields.io/badge/licencia-The%20Unlicense-blue.svg)](UNLICENSE)

Herramienta de anonimización de metadatos para vídeo Android. Lee un MP4 o un MOV, le quita
todo lo que dice de dónde y de cuándo se grabó, y deja el vídeo intacto byte a byte.

**Todavía no hay aplicación.** Esto es el motor y su puerta de entrada, medidos y verificados; la
app Android es el final del camino y aún no está. Se explica más abajo, sin adornos.

## Qué hace hoy

**Vídeo (ISO-BMFF: MP4, MOV, 3GP).** Borra de su `moov`:

| Qué borra | Dónde vive |
|---|---|
| GPS | la caja `meta`, con su árbol `©xyz` |
| Dispositivo y software de grabación | los metadatos de la pista |
| Momentos de captura y modificación | las fechas del contenedor y de la pista |
| La caja `meta` y la `udta` enteras | por construcción: no sobrevive nada de lo que no sea vídeo |

Y lo hace sin tocar los fotogramas: el contenido de `mdat` se copia byte a byte, y las tablas de
offsets (`stco`/`co64`) quedan idénticas a las del original. El vídeo que sale se reproduce igual
que el que entró — eso no es una promesa, lo comprueba `framemd5` en cada corrida del gate.

**Fotos (JPEG).** Borra el bloque `APP1` de Exif entero y el de XMP, y devuelve un `APP1` nuevo con
**sólo la orientación**. La foto sale con la cámara, el modelo, el software, la hora y el GPS fuera, y
**sin quedar girada**: los píxeles nunca se giraron, lo dijo la etiqueta, así que borrarla sin más
dejaría la foto sideways en casi todos los visores. El `IFD1` —el thumbnail embebido, que trae su
propio GPS— se va con el bloque.

Lo que **no** toca, y por qué está bien que no toque: los fotogramas, la pista de audio, los
subtítulos y el resto del flujo de medios. MetaExorcist borra identidad, no recodifica.

## Qué NO hace todavía

- **El GPS dentro de un SEI de `mdat`.** Es el único hueco que queda en el vídeo, y está
  **declarado a propósito**. El saneador de SEI está escrito y probado, pero cablearlo exige una
  tabla de muestras que no existe y un saneador de fichero en dos pasadas que depende de ISO-1.8,
  que tampoco está construido. Ninguna cámara de consumo escribe GPS ahí —Android lo pone en
  `moov/udta/©xyz` e iPhone en átomos de info oculta, y los dos se borran hace rato—, así que el
  2026-12-09 se decidió no cablearlo. `just qa-sei` lo mide en cada corrida y **falla si el hueco
  crece**. La evidencia está en [`odd/tasks/iso-1-9-sei.md`](odd/tasks/iso-1-9-sei.md).
- **En una foto, `COM`, `APP13` y `APP2`** —comentarios, bloque de Photoshop y perfil de color— no
  se tocan: el motor quita el `APP1` de Exif y el de XMP, y no barre la cabecera entera.
- **HEIF/HEIC.** Se reconoce y se rechaza con un mensaje que dice lo que es. No se lee.
- **No hay app, ni CLI, ni instalador.** Lo que hay es una librería con una puerta de entrada
  (`Sanitizer.sanitize`) y su fachada en frío.

Estas cosas son trabajo abierto y cada una tiene su issue. La lista completa está en
[`odd/tasks/`](odd/tasks/), que es el registro de ejecución del proyecto.

## Estado real

Los ocho criterios de aceptación del motor, medidos por `just qa-acceptance`:

- **5 PASS · 0 FAIL · 3 NO PROBADO**

Los tres que no están probados son la coherencia de `stsz` tras cirugía dentro de `mdat` —que no se
va a hacer, por decisión—, la lectura de fuentes no seekable, y la verificación V1 de las fotos por
la vía de ExifInterface. **Un NO PROBADO aquí es deuda declarada, no verde disfrazado**: el gate
imprime el motivo al lado de cada uno.

Lo que sí está medido y no se queda en la palabra:

| | Medida |
|---|---|
| Memoria acotada | 1.06 GiB procesados con un heap de **64 MB**, con los 350 frames idénticos |
| Cobertura | 92 % de instrucciones y 85 % de ramas en `:data-iso`; 88 % y 79 % en `:core` |
| Suite | 212 tests, 0 fallos |
| Fixtures | los que genera el contenedor de CI y los del host son **los mismos bytes** |

El bloque `:app` —la app Android— está **bloqueado**, y el motivo está medido y escrito: ninguna
combinación estable de Android Gradle Plugin, Kotlin y Gradle configura el módulo con el toolchain
actual. Está en [`odd/tasks/app-blocker.md`](odd/tasks/app-blocker.md), con la matriz de intentos y
el error literal de cada uno. No se ha tocado el wrapper de Gradle para forzar nada.

## Compilar y probar

Todo pasa por [`just`](https://github.com/casey/just). La lista real de recetas es
`just --list`; `just --help` explica cada una.

```sh
just doctor        # comprueba el toolchain y avisa de lo que falta
just fixtures      # genera los fixtures sintéticos (tarda: ffmpeg y exiftool de verdad)
just test          # la suite JVM de :core y :data-iso
just qa            # el gate completo: suite, medio intacto, oráculo diferencial y build
```

El gate completo **dentro de la imagen de QA**, desde un clon limpio, que es como lo corre la CI:

```sh
just ci-fresh      # contenedor, fixtures generados dentro, el host no se toca
```

Y el lint, que corre detekt y ktlint sobre los dos módulos:

```sh
just check         # :core:check y :data-iso:check
just lint          # detekt y ktlint, con el JDK que el análisis acepta
```

`just fixtures` es una dependencia de `just test`: sin los fixtures, la suite se pone roja por un
motivo que no tiene nada que ver con el código.

## Toolchain

| Herramienta | Versión | Para qué |
|---|---|---|
| JDK | 21 | compilar y ejecutar Gradle |
| Gradle | 9.5.1 (wrapper) | build |
| Kotlin | 2.4.21 | el motor y la fachada |
| ffmpeg | 9.1 | generar los fixtures y medir el playback |
| exiftool | 13.65 | el oráculo de metadatos |
| mat2 | 0.15 | el oráculo diferencial: campo a campo, contra MetaExorcist |
| just | 1.59 | las recetas |
| podman | 6.x | la imagen de QA |

`exiftool` no está en el `PATH` de esta máquina: vive en `/usr/bin/vendor_perl/exiftool`. Todo
Gradle pasa por `tools/gw`, que es el único sitio donde vive el requisito del JDK que el análisis
acepta.

## Cómo se usa, hoy

Como librería. La puerta de entrada es una función y un fichero:

```kotlin
// desde un Source a un Sink — el camino que usará el ContentResolver de Android
val formato = Sanitizer.sanitize(origen, destino)

// o de fichero a fichero, con escritura atómica: el destino no aparece hasta que
// el fichero entero está escrito, y el temporal se borra si algo falla
val formato = Sanitizer.sanitizeFile(entrada, salida)
```

`Sanitizer.sanitize` devuelve la familia que ha tratado y lanza `SanitizationException` con cuatro
casos cerrados: `UnsupportedFormat`, `FormatNotYetSupported`, `MalformedFile` y `ReadFailed`.
Nada más escapa.

## Licencia

[The Unlicense](UNLICENSE). Dominio público: úsalo, cámbialo, no lo mires.

## Contribuir

Hay issues abiertas con los criterios de aceptación y la guía RED/GREEN/PRESERVE de cada una. El
flujo para trabajar una —rama, commits, TDD, gate y dónde dejar la evidencia— está en
[`AGENTS.md`](AGENTS.md), que es la bitácora que el proyecto escribe para sus propios agentes.

## Seguridad

[`SECURITY.md`](SECURITY.md). Los reportes de metadatos que sobreviven a la sanitización son
**críticos** por definición del producto, y el canal es *GitHub Security Advisories*, no un issue
público.

## Documentación interna

- [`odd/tasks/`](odd/tasks/) — el registro de ejecución: qué se decidió, qué se probó y qué falta.
- [`investigation.md`](investigation.md) — la investigación con sus correcciones, incluidas las que
  invalidaron una conclusión.
- [`CHANGELOG.md`](CHANGELOG.md) — qué cambió, con el formato de [Keep a Changelog](https://keepachangelog.com/es-ES/1.1.0/).
