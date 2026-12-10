#!/usr/bin/env bash
# El gate entero desde un clon limpio, INCLUYENDO la generación de los fixtures.
#
# Esto antes no se podía probar, y no era culpa del script: la imagen era Alpine con ffmpeg 6.1.1 y el
# host tiene 9.0.2, así que el generador fallaba dentro del contenedor. Con la imagen en Arch el
# toolchain es el mismo y la ruta de clon nuevo se recorre de verdad, que es el escenario real de
# quien acaba de clonar.
#
# El repo entra de SOLO LECTURA en /src y se copia a /work. El host no se toca: ni fixtures, ni
# build/, ni el caché de Gradle.
set -euo pipefail

if [ ! -f /src/justfile ]; then
    echo "✗ /src no parece el repo: monta el repo en /src"
    exit 2
fi

# Se trabaja DENTRO de /work y no sobre /work: quitar el propio /work exigiría escritura en `/`, y con
# `--userns=keep-id` el contenedor corre como el usuario del host.
WORK=/work/repo

echo "── clon limpio ──"
rm -rf "$WORK"
cp -a /src "$WORK"
cd "$WORK" || exit 2

# Todo lo que una corrida anterior deja detrás y un clon no trae. Los fixtures SÍ se borran: es
# justo lo que hay que regenerar aquí para probar la ruta completa.
#
# `local.properties` también se borra, y es el mismo caso: está gitignorado, así que un clon no lo
# trae, y el que hay en el host apunta al SDK **de la máquina del owner** —una ruta que en el
# contenedor no existe—. El SDK del contenedor lo da `ANDROID_HOME`, y el AGP cae a él cuando
# `sdk.dir` no existe: medido, con `sdk.dir` inválido el build sigue, con un aviso.
rm -rf data-iso/src/test/resources/generated build .gradle core/build data-iso/build app/build
rm -f local.properties
echo "  · fixtures: $(ls data-iso/src/test/resources/generated 2>/dev/null | wc -l) (esperado 0)"
echo "  · artefactos de build: $(ls -d build .gradle core/build data-iso/build app/build 2>/dev/null | wc -l) (esperado 0)"
echo "  · local.properties: $([ -f local.properties ] && echo presente || echo ausente) (esperado ausente)"

echo ""
echo "── el generador tiene que producir los MISMOS bytes que el host ──"
./tools/generate-fixtures.sh

echo ""
echo "── y a partir de ahí, el gate entero ──"
just ci-gate

echo ""
echo "✓ gate completo desde un clon limpio, sin tocar el host"