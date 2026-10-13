#!/usr/bin/env bash
# El gate desde un árbol limpio, con los fixtures que trae el host.
#
# QUÉ CUBRE Y QUÉ NO, medido y no supuesto:
#
# `just ci` monta el árbol de trabajo y encuentra los fixtures ya generados, lo cual es lo correcto:
# los bytes de un fixture son función del toolchain COMPLETO que lo produjo, y el de la imagen
# (ffmpeg 6.1.1, exiftool 12.80) no es el del host (ffmpeg 9.0.2, exiftool 13.55). Se comprobó: con
# exiftool pineado a 13.55 los fixtures seguían difiriendo, porque los produce ffmpeg. Igualar eso
# exigiría compilar ffmpeg 9.0.2 con un libx264 idéntico, y eso no es reproducibilidad honesta: la
# salida depende también del build de la biblioteca. El generador NO se ejecuta aquí, a propósito.
#
# Lo que sí queda probado: el gate entero corre sobre un árbol sin `build/`, sin `.gradle/` y sin
# estado de la corrida anterior, con el repo montado de SOLO LECTURA. Que es el escenario real de
# quien acaba de clonar y ya tiene los fixtures.
#
# Lo que NO queda probado: generar fixtures desde cero dentro del contenedor. Eso pide pinear el
# toolchain del generador a una versión, y es trabajo aparte.
set -euo pipefail

if [ ! -f /src/justfile ]; then
    echo "✗ /src no parece el repo: monta el repo en /src"
    exit 2
fi

# Se trabaja DENTRO de /work y no sobre /work: quitar el propio /work exige escritura en `/`, que
# es de root, y el contenedor corre como `builder`. /work sí es del usuario, y sus hijos también.
WORK=/work/repo

echo "── árbol limpio ──"
rm -rf "$WORK"
cp -a /src "$WORK"
cd "$WORK" || exit 2

# Todo lo que una corrida anterior deja detrás y un clon no trae. Los fixtures NO se borran: son la
# entrada del suite y el contenedor no puede reconstruirlos, como explica la cabecera.
rm -rf build .gradle data-iso/build
echo "  · fixtures heredados del host: $(ls data-iso/src/test/resources/generated 2>/dev/null | wc -l)"
echo "  · artefactos de build: $(ls -d build .gradle data-iso/build 2>/dev/null | wc -l) (esperado 0)"

echo ""
echo "── y a partir de ahí, el gate entero ──"
just ci-gate

echo ""
echo "✓ gate completo desde un árbol limpio, sin tocar el host"