#!/usr/bin/env bash
# Lint de :data-iso con detekt y ktlint. Vive aquí y no en el justfile porque `just` no admite un
# cuerpo multilínea indentado, y porque esta lógica merece leerse sin pelearse con la indentación.
#
# Lo que hace y por qué: detekt deriva `--jvm-target` del JVM que corre Gradle, y su lista de
# objetivos válidos acaba en 22. Si el JVM por defecto es posterior, se le da JDK 21, que está
# instalado y que detekt sí acepta. La detección es dinámica a propósito: cuando el JDK por defecto
# de la máquina se mueva, esto se entera solo en vez de depender de una ruta escrita a mano.
# En la imagen de CI es no-op, porque ahí ya es 21.
set -uo pipefail

cd "$(dirname "$0")/.." || exit 2

# El JDK lo elige tools/gw, que es el único sitio donde vive ese requisito. Aquí solo se informa.
major=$(java -version 2>&1 | head -1 | sed 's/.*version "\([0-9][0-9]*\).*/\1/')
if [ "${major:-0}" -gt 22 ]; then
    echo "  · JVM por defecto es $major; Gradle corre con JDK 21 para el análisis"
fi

rc=0

# Los plugins están declarados pero NO aplicados mientras los hallazgos sigan abiertos: aplicarlos
# mete el lint dentro de `check` y deja `just qa` en rojo, es decir sin gate. Este aviso explica por
# qué, en vez de fingir que no hay nada que ver.
# El nombre de tarea se busca sin prefijo de proyecto: Gradle 9 lista las tareas de un subproyecto por
# su nombre corto, y un patrón que exija 'data-iso:' da negativo sobre una build que sí lo tiene.
if ! bash tools/gw :data-iso:tasks --all --console=plain 2>/dev/null | grep -qE '(^|[[:space:]])detekt([[:space:]]|$)'; then
    echo "  ⚠ detekt y ktlint NO están aplicados en este build."
    echo ""
    echo "  Se aplicaron solo para MEDIR. La ruta B de ktlint y las excepciones de detekt ya están"
    echo "  escritas (.editorconfig y detekt.yml), y con ellas aplicadas se mide:"
    echo "    detekt 42 → 39      ktlint 226 → 58"
    echo "  Aplicados entran en 'check', y con hallazgos abiertos 'just qa' queda rojo. Se cablean"
    echo "  cuando lo que queda esté resuelto o documentado, no antes. El plan está en"
    echo "  odd/tasks/qa-and-ci.md, work unit 2."
    echo ""
    echo "  Para volver a medir: aplica los dos alias en data-iso/build.gradle.kts y corre este script."
    exit 1
fi

echo "── detekt ──"
detekt_out=$(bash tools/gw :data-iso:detekt --console=plain 2>&1)
if [ $? -eq 0 ]; then
    echo "  ✓ sin hallazgos"
else
    # detekt imprime `ClassName.kt:FileName - [RuleId]  el mensaje`. El id de la regla es lo que
    # sirve para decidir; el mensaje es lo que sirve para entender.
    echo "$detekt_out" | rg -o '\[[A-Za-z]+\]' | tr -d '[]' | sort | uniq -c | sort -rn | sed 's/^/  /'
    total=$(echo "$detekt_out" | rg -c '\[[A-Za-z]+\]' || echo 0)
    echo "  $total hallazgos"
    echo ""
    echo "$detekt_out" | rg '\[[A-Za-z]+\]' | sed 's/^/    /'
    rc=1
fi

echo ""
echo "── ktlint ──"
# Both modules, for the same reason `just test` runs both: a module the lint never reaches
# is a module nothing ever complains about.
ktlint_out=$(bash tools/gw :core:ktlintCheck :data-iso:ktlintCheck --console=plain 2>&1)
if [ $? -eq 0 ]; then
    echo "  ✓ sin hallazgos"
else
    if echo "$ktlint_out" | rg -q 'kotlin-compiler-embeddable'; then
        echo "  ✗ ktlint no pudo resolver sus dependencias (kotlin-compiler-embeddable)."
        echo "    Es un artefacto de ~59 MB; reintenta `just lint`."
    else
        echo "$ktlint_out" | grep -oE '[^ ]+\.kt:[0-9]+:[0-9]+ .*' | sort | uniq -c | sort -rn | sed 's/^/  /'
        n=$(echo "$ktlint_out" | grep -cE '[^ ]+\.kt:[0-9]+:[0-9]+' || echo 0)
        echo "  $n ubicaciones"
    fi
    rc=1
fi

exit $rc