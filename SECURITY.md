# Política de Seguridad — MetaExorcist

## Alcance

MetaExorcist procesa archivos multimedia que pueden contener datos personales
sensibles: ubicación GPS, dispositivo, momento de captura y técnica de software.

Vulnerabilidades de privacidad tienen mayor severidad que las de otro tipo de
software: un fallo que exponga metadatos en logs, en caché o en un archivo
intermedio **es el fallo principal del producto**, no un bug colateral.

## Qué reportar

| Severidad | Ejemplo | Plazo de respuesta |
|---|---|---|
| **Crítica** | Metadatos sobreviven a la sanitización y sean visibles | 48 h |
| **Crítica** | La app abre red sin permiso, o declara `INTERNET` | 48 h |
| **Alta** | La app escribe fuera de su sandbox, o deja temporales legibles | 7 días |
| **Alta** | Pérdida o corrupción del archivo original | 7 días |
| Media | Un formato no soportado se procesa a medias sin avisar | 30 días |
| Baja | Regresión visual o de accesibilidad | 60 días |

Un archivo que sale de MetaExorcist **todavía** conteniendo GPS es un bug crítico,
aunque el usuario lo haya elegido compartir. Ese es el contrato del producto.

## Qué NO aceptamos por diseño

Estos no son bugs; son decisiones registradas:

- Contenedores DRM (`cenc`, `piff`, `sinf`) se rechazan explícitamente.
- RAW (CR2/NEF/ARW) es de solo lectura; no se escribe.
- Archivos no seekable se procesan vía temporal; el temporal se limpia en `finally`.

## Cómo reportar

**GitHub Security Advisories** (pestaña *Security* → *Report a vulnerability*), no un issue
público.

Ese canal sigue siendo válido en un repositorio público, y es el único que vale: un issue público
sobre un leak de metadatos es el propio leak, publicado. Los avisos privados de GitHub dan un
enlace privado que se puede compartir con quien deba verlo sin que exista para el resto.

Incluí:

1. Formato del archivo y su tamaño.
2. Versión de MetaExorcist y de Android.
3. **Los bytes exactos** que la sanitización eliminó, si puedes compartirlos.
4. Qué esperabas y qué obtuviste.

Un reporte con los bytes del leak vale más que cualquier descripción. Si el
fixture es sintético y lo generaste con `tools/generate-fixtures.sh`, compártelo
en el reporte.

## En la app

El reporte de metadatos **antes/después** requiere interacción explícita del
usuario (`tap-to-reveal`, decisión F6). Mostrarlo de entrada sería un leak vía
captura de pantalla.