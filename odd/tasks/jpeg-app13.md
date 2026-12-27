# JPEG `APP13` Photoshop IRB / IPTC

> Rama `feat/105-jpeg-app13` (desde `main` `8446f60`). Issue: #105 (épico #102). Runner: `just`;
> indexador: CodeGraph.

## Specs

- **S1** · «Remove the `APP13` segment.»
- **S2** · «Keep the picture bytes from `SOS` onward untouched, as today.»
- **S3** · «Decide whether the Photoshop thumbnail goes with it (it does, by construction) and say so.»
- **S4** · «A JPEG with an `APP13` block comes out with no `IPTC:*` and no `Photoshop:PhotoshopThumbnail`.»
- **S5** · «`exiftool -G1 -a -s` before/after shows the block gone and nothing else changed beyond the Exif/XMP handling that already exists.»
- **S6** · «A JPEG without `APP13` is unchanged by this work.»
- **S7** · «Risk: item 3 (the output format changes for files carrying `APP13`) — expected and documented.»

## Decision

The whole `APP13` segment is removed, so the Photoshop IRB and any thumbnail it carries
(`PhotoshopThumbnail`) go with it by construction. `SOS` onward is untouched.

## Tasks

| ID | Tarea | Spec | Ruta | Estado |
|---|---|---|---|---|
| `T1` | Test RED + fixture `app13-iptc.jpg` con IPTC/Photoshop | S1-S5 | inline | ✅ **Hecho** — `JpegApp13Test` (2); fixture derivado `app13-iptc.jpg` con IPTC byline/ciudad; `JpegSanitizerContractTest` actualizado (APP13 ya no sobrevive) |
| `T2` | `JpegSanitizer`: quitar `APP13`; actualizar contrato/KDoc/docs | S1-S3, S6 | inline | ✅ **Hecho** — segmento `APP13` completo eliminado; KDoc/README/CHANGELOG actualizados |
| `T3` | Gates y evidencia exiftool/decodificación | S4-S7 | inline | ✅ **Hecho** — limpieza exiftool sin IPTC:By-line/City/Photoshop; `qa-image` decodifica y conserva orientación; `just qa` ✅ |

## Log

- **L1** — Issue #105: *jpeg: APP13 Photoshop IRB / IPTC survives sanitization* (https://github.com/Kat404/MetaExorcist/issues/105), parte del épico #102. Base `main` `8446f60`.
- **L2** — Decisión registrada (2026-12-27): se elimina el segmento `APP13` completo; el thumbnail Photoshop desaparece con él.

- **L3** — 2026-12-27, implementación y evidencia observada:
  - **RED:** `JpegApp13Test` falló (APP13 y fixture ausentes) antes de implementar/generar; tras implementar, `JpegApp13Test` (2), `JpegSanitizerContractTest` (13) y `JpegSanitizerTest` (22) verdes.
  - **Implementación:** `JpegSanitizer` descarta cualquier segmento `APP13` (0xED) antes del scan; `SOS`..EOF intacto; thumbnail Photoshop cae con el segmento por construcción.
  - **Evidencia:** `exiftool -G1 -a -s -u` del limpio `clean-app13-iptc.jpg` sin `IPTC:By-line`, `IPTC:City` ni `Photoshop:*`; `qa-image` 13 GPS→0, orientación preservada, decodifica; `just qa` ✅; `just qa-tools` ✅.
  - **Ajuste de tests existentes:** `JpegSanitizerContractTest` (`COM, APP13 and APP2 survive untouched` → `COM and APP2 survive untouched while APP13 goes`) y `JpegSanitizerGeometryTest` (`a Photoshop block ... left alone` → `a Photoshop block goes even when it looks like Exif`) reflejan la nueva política; el resto de la suite JPEG no cambia. `JpegSanitizer` mantiene el scan intacto.
  - **Verificación independiente (`gentle-ai-verify`):** PASS sin blockers; S1–S7 cumplidos, 42 tests verdes con `--rerun-tasks`, `qa-image` 13 fixtures OK, `clean-app13-iptc.jpg` byte a byte igual a `clean-gps-ifd0.jpg`, APP13/IRB/thumbnail desaparecen y COM/APP2/APP12/APP14/scan quedan intactos; único advisory aplicado (KDoc de `JpegSegments.APP1` actualizado).
  - **Risk:** item 3 — `APP13` desaparece (cambio esperado y documentado); sin `APP13`, el test de contrato confirma que COM/APP2/scan no cambian; verificación independiente hecha.
