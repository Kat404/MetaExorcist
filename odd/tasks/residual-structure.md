# MP4: estructura residual — colr ICC, pistas text/sbtl/clcp, free/skip, ID3 y hdlr.name

> Rama `feat/111-residual-structure` (apilada sobre `feat/103-qa-oracle-ee`). Issue: #111 (épico
> #102). Runner: `just`; indexador: CodeGraph.

## Specs

- **S1** · «A table of what at least five real devices write in `hdlr.name` is recorded in `odd/tasks/`, with the decision it justifies.»
- **S2** · «`HandlerDescription` is either removed from the allowlist or justified by that measurement.»
- **S3** · «An MP4 with a `text`/`sbtl`/`clcp` track and one with an ICC `colr` in a sample entry behave as decided; `ffprobe -show_streams -show_chapters` before/after matches.»
- **S4** · «`framemd5` stays identical.»
- **S5** · Risk: item 3 (removing a track or a colour box changes playback or rendering) — each case needs its own decision.

## Decision (recorded before implementation)

| Estructura | Decisión | Motivo |
|---|---|---|
| `hdlr.name` (`HandlerDescription`) | **Borrar en sitio** (payload desde offset 24 a ceros, mismo tamaño). Mover `HandlerDescription` de allowlist estructural a esperado-eliminado. | La medición de ≥5 dispositivos reales no está disponible en este entorno; en vez de justificar el texto como no identificador, se elimina siempre y se conserva el `handler_type`. |
| Pistas `text` / `sbtl` / `clcp` | **Conservar** (contenido de usuario: subtítulos/CC). | No son telemetría; `subt` sigue siendo la única pista de subtítulos tratada como telemetría. |
| `colr` con ICC (`prof` / `rICC`) dentro de VisualSampleEntry | **Reemplazar por `free` a ceros del mismo tamaño**. `nclc` / `nclx` se conservan. | El ICC lleva `ProfileDescription`/copyright del editor; `nclx`/`nclc` son representación de color necesaria para reproducir. |
| `free` / `skip` dentro de `moov` (incluidos hijos de VisualSampleEntry) | **Ceros en el payload**, mismo tipo y tamaño. | exiftool documenta metadatos de dispositivo en `free`/`skip` (Kodak, Pittasoft, DJI, Canon, 70mai, DuDuBell, LigoGPS). |
| `free` / `skip` / `ID3 ` / `id3 ` de nivel superior | **Sustituir por `free` a ceros del mismo tamaño**. | Pueden retener metadatos; el desplazamiento del resto del fichero no cambia. |

Consecuencia de renderizado aceptada: quitar un perfil ICC `prof`/`rICC` puede cambiar la gestión
de color en un visor que dependiera de él; se conserva `nclx`/`nclc` y se documenta en README.

## Tasks

| ID | Tarea | Spec | Ruta | Estado |
|---|---|---|---|---|
| `T1` | Tests RED: hdlr.name a ceros; free/skip en moov y top-level; ID3 top-level; colr ICC→free y nclx conservado; pistas text/sbtl/clcp conservadas; fixture residual | S2-S5 | inline | ✅ **Hecho** — `IsoBmffResidualStructureTest` (8 tests): 6 de los 7 iniciales en RED; 1 pista conservada pasó desde el inicio; 8.º test de free/skip en VisualSampleEntry añadido tras la verificación |
| `T2` | Implementar en `IsoBmffMoovSanitizer` (hdlr, free/skip, stsd colr) y `IsoBmffFileSanitizer` (free/skip/ID3 top-level) | S2, S3, S5 | inline | ✅ **Hecho** |
| `T3` | Fixtures `subtitle-sbtl/text/clcp.mp4` y `residual-structure.mp4`; clasificar campos nuevos en `tools/qa-oracle.py` | S2-S4 | inline | ✅ **Hecho** — `just fixtures` ✅; `qa-oracle.py` mueve `HandlerDescription` a `MAT2_EXPECTED`, ignora valores vacíos con `exiftool -ee` (test nuevo), clasifica `FontTable`/`OtherFormat`/`NullMediaHeader`/`Text`/`SampleTime`/`SampleDuration`/`Unknown_btrt`/`Warning` |
| `T4` | Gates/evidencia; tabla real de hdlr.name declarada no medida | S1-S5 | inline | ✅ **Hecho** — `just qa` y `qa-acceptance` verdes; S1 no medido (sin ficheros reales de ≥5 dispositivos) |

## Log

- **L1** — Issue #111: *mp4: residual structure — colr ICC in sample entries, text/sbtl/clcp tracks, free/skip boxes, top-level ID3, and the hdlr name* (https://github.com/Kat404/MetaExorcist/issues/111), parte del épico #102. Base `feat/103-qa-oracle-ee` (`78c8986`).
- **L2** — Decisión registrada antes de implementar (2026-12-27): tabla de arriba.

- **L3** — 2026-12-27, evidencia observada:
  - **RED:** `bash tools/gw :data-iso:test --tests IsoBmffResidualStructureTest` → 6 de 7 fallaban (hdlr.name, free/skip moov, top-level free/skip/ID3, colr ICC, fixture residual, handlers de subtítulo); la pista `text/sbtl/clcp` conservada pasaba.
  - **GREEN:** `bash tools/gw :data-iso:test :data-iso:detekt :data-iso:ktlintCheck` ✅; `just qa` ✅ (incluye `test`, `qa-tools`, `qa-oracle-fields`, `qa-oracle`, `qa-image`, `qa-sei`, `qa-playback`/`framemd5`, `build`, `qa-manifest`); `just qa-acceptance` ✅ (6 PASS / 2 NO PROBADO, sin regresión).
  - **Evidencia ffprobe** (`orig-` vs `clean-` de `build/qa`, `-show_streams -show_chapters`): en `subtitle-sbtl/text/clcp.mp4` los streams (h264/tx3g) y capítulos coinciden; solo desaparecen `handler_name` (política hdlr.name) y `encoder` (compressorname ya existente). En `residual-structure.mp4` desaparecen `handler_name=SM-G991B-DEV`, `encoder` y el `side_data_list: ICC Profile`; el resto de campos de stream (códec, dimensiones, duración, idioma) coincide. `framemd5` idéntico en todos los fixtures (S4).
  - **Evidencia exiftool** (`-G1 -a -s -u`): en `orig-residual-structure.mp4` aparecen `Unknown_free: DASH-FREE-SECRET`, `Unknown_skip: DASH-SKIP-SECRET`, `Unknown_ID3x20`, `HandlerDescription: SM-G991B-DEV`, `ColorProfiles: prof`; en clean esos campos quedan vacíos/ausentes (los `free`/`skip` quedan a ceros, `Unknown_free`/`Unknown_skip` sin valor, sin `HandlerDescription` ni ID3 ni ICC).
  - **S1 (no medido):** no hay ficheros de ≥5 dispositivos reales en este entorno; no se pudo tabular `hdlr.name` real. En lugar de justificar el valor como no identificador, la decisión es borrarlo siempre y sacarlo de la allowlist (principalmente `MAT2_STRUCTURAL` → `MAT2_EXPECTED`; `EXIFTOOL_STRUCTURAL` sin `HandlerDescription`). Queda para el mantenedor con dispositivos reales.
  - **Verificación independiente (`gentle-ai-verify`):** sin blocker; S2–S5 cumplidos, S1 no medido (sin ficheros reales de ≥5 dispositivos). Probes independientes 5/5 (hdlr 0/10/24/25 bytes; free/skip vacíos y con secreto; colr nclc/nclx/desconocido/mínimo/malformado; entrada visual de 180 KB y audio `mp4a`; `id3 ` minúscula, free intermedio y final sin límite; ambas rutas idénticas y longitud preservada). Advisory resuelto: `free`/`skip` dentro de VisualSampleEntry también a ceros (test nuevo). Advisory evaluado y acotado: `ColorProfiles` se queda estructural porque el campo es el mismo que reporta `nclx`/`nclc` (que se conservan; medido en `heic-metadata.heic`); un ICC superviviente sigue detectándose por `ProfileDescription`/copyright en exiftool y por el test unitario, pero el oráculo por nombres no distingue `prof` de `nclx`. Advisory restante: el oráculo no distingue el contenido de un `free` de nivel superior (limitación preexistente; los tests unitarios cubren el secreto).
  - **Risk:** item 3 — quitar el ICC `colr` y `hdlr.name` cambia gestión de color/nombres de pista; decisión registrada y documentada en README/ODD; `nclx`/`nclc` y payload de `mdat` verificados por test; `framemd5` idéntico; verificación independiente PASS con S1 pendiente de dispositivos reales.
