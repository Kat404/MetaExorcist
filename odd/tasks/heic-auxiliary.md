# HEIC: ítems auxiliares (depth, gain map, thumbnail)

> Rama `feat/108-heic-auxiliary` (desde `main` `8446f60`). Issue: #108 (épico #102). Runner:
> `just`; indexador: CodeGraph.

## Specs

- **S1** · «Enumerate every item in `meta` and classify it.»
- **S2** · «Decide per class (depth, gain map, thumbnail, secondary video) whether it is stripped, kept or refused.»
- **S3** · «Never report clean for a file with an unclassified item.»
- **S4** · «Keep the primary image item byte-identical, as today.»
- **S5** · «A real iPhone Portrait HEIC and a real iPhone HDR HEIC are sanitized; `exiftool -v3` / `heif-info` before/after show the decided items gone or explicitly kept.»
- **S6** · «The primary image item is byte-identical after sanitization.»
- **S7** · «`meta` is padded so the file size and every remaining item offset stay where they were, as today.»
- **S8** · «An unrecognised item makes the engine refuse, not report clean.»
- **S9** · «Risk: item 1 (removing a depth map or a gain map changes how the photo renders in some viewers) — needs an explicit decision per class.»

## Decision (recorded before implementation)

- Strip:
  - `Exif` items and XMP `mime` items (existing behavior, unrecognized `mime` still refused).
  - Any item referenced by `auxl` (auxiliary image: depth map, HDR gain map) or `thmb` (thumbnail),
    including its entry in `iinf`/`iloc`/`iref` and its bytes in `mdat`/`idat` (zeroed in place).
- Keep: image items of known types (`hvc1`, `hev1`, `av01`, `grid`, `iovl`, `iden`, `vvc1`) not
  referenced as auxiliary/thumbnail; the primary image item stays byte-identical.
- Refuse: any item whose type is not classified, a `mime` item that is not XMP, or a file with no
  retained image item left after classification.
- Rendering trade-off: removing depth/gain-map/thumbnail items is the accepted policy (they are
  alternate renderings/geometry of the same scene); recorded here for review.

## Tasks

| ID | Tarea | Spec | Ruta | Estado |
|---|---|---|---|---|
| `T1` | Tests RED: irefHeic con `auxl`/`thmb` se eliminan; item desconocido se rechaza; primario intacto | S1-S4, S8 | inline | ✅ **Hecho** — 2 tests RED en `IsoHeifSanitizerTest`; `IsoHeifCorrectionTest` retarget a `cdsc` para conservar cobertura de iref v1 32-bit |
| `T2` | `HeifMetaSanitizer`: clasificar, incluir auxIds en stripIds, rechazar no clasificados | S1-S3, S7-S8 | inline | ✅ **Hecho** — `auxl`/`thmb` añadidos a `stripIds`; tipos conocidos `hvc1/hev1/av01/grid/iovl/iden/vvc1`; `tmap` y sin imagen retenida se rechazan |
| `T3` | Gates/evidencia; límite real iPhone declarado | S5, S9 | inline | ✅ **Hecho** — `just qa`/`qa-acceptance` verdes; sin iPhone Portrait/HDR real (declarado) |

## Log

- **L1** — Issue #108: *heic: auxiliary items (depth, gain map, thumbnail) survive — only Exif and XMP mime items are removed* (https://github.com/Kat404/MetaExorcist/issues/108), parte del épico #102. Base `main` `8446f60`.
- **L2** — Decisión registrada antes de implementar (2026-12-27): strip de auxiliares (`auxl`/`thmb`) y metadatos; conservar imagen primaria; rechazar tipos no clasificados; limitación de renderizado documentada.

- **L3** — 2026-12-27, implementación y evidencia observada:
  - **RED:** `IsoHeifSanitizerTest` falló en `auxiliary and thumbnail items are stripped...` (id3 y sus iref sobrevivían) y en `an unrecognised item type is refused...`; tras implementar, `IsoHeifSanitizerTest` + `IsoHeifCorrectionTest` verdes (`:data-iso:test` con `detekt`/`ktlint` ✅).
  - **Implementación:** `HeifMetaSanitizer` clasifica cada item: metadatos (`Exif`, XMP `mime`), auxiliares referenciados por `auxl`/`thmb` (se añaden a `stripIds`), imagen retenida de tipo conocido (`hvc1`,`hev1`,`av01`,`grid`,`iovl`,`iden`,`vvc1`), y rechaza tipo no reconocido o ausencia de imagen retenida. `HeifMetadataRanges` zeroa sus bytes en `mdat`/`idat`; `HeifMetaRewriter` los quita de `iinf`/`iloc`/`iref` y rellena `meta` con `free` del mismo tamaño.
  - **Evidencia:** test `auxiliary...` comprueba `iloc` resultante `[1]`, `iref` eliminado, bytes de la imagen primaria `MAIN-IMAGE-BYTES` idénticos, thumbnail zeroed y tamaño del fichero igual; `just qa` ✅; `just qa-acceptance` ✅ (criterios 2,3,5,6,7 sin regresión; HEIC fixture sigue saliendo sin Exif/XMP).
  - **Límite declarado (S5):** no hay HEIC real de iPhone Portrait/HDR en el entorno; la evidencia es el layout sintético `irefHeic` con `auxl`/`thmb` y el fixture real `heic-metadata.heic` (Exif/XMP), no un dispositivo.
  - **Verificación independiente (`gentle-ai-verify`):** encontró 1 blocker grave: la dirección de `auxl`/`thmb` estaba invertida (`toItemIds` en vez de `fromItemId`), por lo que en HEIC reales (libheif: `auxl from 2 to 1`, `thmb from 3 to 1`) se borraba la imagen primaria y se conservaban los auxiliares; corregido usando `fromItemId`. Añadidos `HeifAuxiliaryProbeTest` (3 probes: dirección real en mdat, auxiliar en idat, HEIC sin imagen retenida rechazado) y `tmap` (item HDR tone-mapped de iPhone 15/16) a tipos de imagen conocidos; el tipo desconocido del test pasa a `zzzz`. README menciona también el rechazo sin imagen retenida. `just qa` ✅ tras la corrección.
  - **Risk:** item 1 — eliminar depth/gain map/thumbnail cambia renderizado alternativo; decisión registrada y documentada en README/ODD; imagen primaria byte a byte por test; blocker de dirección corregido y cubierto por probes.
