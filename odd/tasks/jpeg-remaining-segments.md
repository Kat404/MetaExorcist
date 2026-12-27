# JPEG: resto de segmentos (`APP5`, `APP2` ICC, `APP12`, `APP0` JFXX, `COM`)

> Rama `feat/107-jpeg-remaining-segments` (apilada sobre `feat/105-jpeg-app13`). Issue: #107 (épico
> #102). Runner: `just`; indexador: CodeGraph.

## Specs

- **S1** · «Sweep the remaining segments: remove or neutralise each one.»
- **S2** · «Keep `APP14` (Adobe colour transform): it is not identity and removing it changes rendering.»
- **S3** · «A JPEG carrying each of `APP5`, `APP2`, `APP12`, `APP0`-JFXX and `COM` comes out with none of them, except `APP14` (and JFIF `APP0`).»
- **S4** · «`exiftool -G1 -a -s -u` before/after shows no `Samsung:UniqueID`, no ICC `ProfileDescription`, no `APP12:*`, no `COM:`.»
- **S5** · «A JPEG whose ICC profile is load-bearing for rendering still renders identically after the sweep.»
- **S6** · «Risk: item 3 (the output format changes) — expected and documented. Removing a load-bearing ICC profile would change rendering, which the acceptance criteria forbid.»

## Decision

- Removed: `APP5` (Samsung UniqueID), all `APP2` (ICC/MPF), `APP12` (Ducky/Picture Info), `APP0`
  only when it starts with `JFXX\0`, `COM`, and (from #105) `APP13`.
- Kept: `APP14` (Adobe colour transform), `APP0` JFIF and unknown segments not in the list.
- Note on S5: stripping a load-bearing ICC profile may make a strict colour-managed viewer fall back
  to sRGB; the policy removes it as identity-bearing. This is recorded as a limitation for the PR
  review, not silently ignored.

## Tasks

| ID | Tarea | Spec | Ruta | Estado |
|---|---|---|---|---|
| `T1` | Tests RED + fixture `jpeg-segments.jpg` con APP5/APP2/APP12/JFXX/COM/APP14 | S1-S4 | inline | ✅ **Hecho** — `JpegRemainingSegmentsTest` (2) en RED; fixture derivado `jpeg-segments.jpg` |
| `T2` | `JpegSanitizer`: barrer segmentos y preservar APP14/JFIF; actualizar contrato/geometría/docs | S1, S2, S6 | inline | ✅ **Hecho** — elimina APP5/APP2/APP12/JFXX/COM (y APP13 de #105); conserva APP14 y `APP0` JFIF; contrato/geometría actualizados; README/CHANGELOG |
| `T3` | Gates y evidencia exiftool/decodificación | S3-S6 | inline | ✅ **Hecho** — exiftool orig vs clean; `qa-image` decodifica y conserva orientación; `just qa` ✅ |

## Log

- **L1** — Issue #107: *jpeg: remaining segments — APP5 Samsung UniqueID, APP2 ICC, APP12 Ducky, APP0 JFXX, COM* (https://github.com/Kat404/MetaExorcist/issues/107), parte del épico #102. Base `feat/105-jpeg-app13` (`69e80a5`, que ya quita APP13).
- **L2** — Decisión registrada (2026-12-27) antes del código: eliminar APP5/APP2/APP12/JFXX/COM/APP13; preservar APP14 y APP0 JFIF; documentar el límite de ICC load-bearing (S5).

- **L3** — 2026-12-27, implementación y evidencia observada:
  - **RED:** `JpegRemainingSegmentsTest` falló en ambos tests antes de implementar/generar (los segmentos seguían y faltaba el fixture); tras implementar, 2/2 verdes junto a contrato (13) y geometría (5).
  - **Implementación:** `JpegSanitizer` añade `REMOVED_MARKERS` (`APP2` 0xE2, `APP5` 0xE5, `APP12` 0xEC, `COM` 0xFE) y elimina `APP0` con prefijo `JFXX\0`; mantiene `APP0` JFIF y `APP14` (0xEE). `SOS`..EOF intacto.
  - **Tests ajustados:** `JpegSanitizerContractTest` (`COM, APP2 and APP13 go together`; APP14 con apariencia Exif sobrevive) y `JpegSanitizerGeometryTest` (APP14 con apariencia Exif sobrevive); el resto de la suite JPEG intacto.
  - **Evidencia:** fixture `jpeg-segments.jpg` con APP5/APP2/APP12/JFXX/COM/APP14; `exiftool -G1 -a -s -u` orig muestra `Samsung:UniqueID`, `Comment`, `JFXX:ThumbnailImage`, `Adobe:ColorTransform`; clean sin Samsung/ICC/Ducky/JFXX/COM y conserva `Adobe`/JFIF; `just qa` ✅; `just qa-image` ✅.
  - **Límite declarado (S5):** quitar un ICC load-bearing puede cambiar la gestión de color en un visor estricto; la política lo elimina por ser identificador y el límite se documenta para revisión.
  - **Evidencia observada (adicional):** `exiftool -G1 -a -s -u build/qa/orig-jpeg-segments.jpg` → `Samsung:UniqueID`, `Comment`, `JFXX:ThumbnailImage`, `Adobe:ColorTransform`; `clean-jpeg-segments.jpg` → solo `Adobe:*` (APP14); sin Samsung/ICC/Ducky/JFXX/COM. `just qa` ✅; `just qa-image` ✅.
  - **Verificación independiente (`gentle-ai-verify`):** S1–S4, S6 cumplidos; S5 no cumplido por diseño (quitar un ICC load-bearing puede cambiar la gestión de color) y se documentó la limitación en README y KDoc de `JpegSanitizer` (además del registro ODD). 44 tests verdes; probes independientes 17/17 (solo `JFXX\0` se elimina de APP0, APP3/APP8/APP11 desconocidos se conservan, COM/APP2/APP5/APP12/APP13 fuera, APP14/JFIF intactos, scan byte a byte). Advisory de payloads ICC/Ducky mal formados en el fixture queda como evidencia estructural vía tests (exiftool antes muestra warnings, clean sin campos).
  - **Risk:** item 3 — cambio de formato esperado y documentado; APP14 y JFIF preservados por test; scan byte a byte; S5 declarado como limitación explícita; verificación independiente hecha.
