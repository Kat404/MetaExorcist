# qa-oracle: embedded carriers (-ee) y comparación no solo contra mat2

> Rama `feat/103-qa-oracle-ee` (desde `main` `8446f60`). Issue: #103 (épico #102). Runner: `just`;
> indexador: CodeGraph.

## Specs

- **S1** · «Add an embedded pass to the oracle: compare both sides with `exiftool -ee -G1 -a -s -u`, not only against mat2's field list.»
- **S2** · «Make the gate print which comparison mode ran, and fail when the embedded pass did not run.»
- **S3** · «Document in the recipe comment that default mat2 re-encodes JPEG and remuxes MP4, so a mat2-only diff is not proof.»
- **S4** · «Extend `qa-oracle-fields` (or add a sibling guard) so a field that only appears with `-ee` is classified, not silently ignored.»
- **S5** · «A fixture carrying an embedded carrier (MPF index, gain map, Motion Photo tail or an `rtmd` track) makes the new mode **fail** while the current oracle passes it — RED observed before the fix.»
- **S6** · «After the fix, the same fixture passes.»
- **S7** · «The gate prints the comparison mode and fails when the embedded pass is skipped.»
- **S8** · «A field that appears only under `-ee` is classified by the drift guard.»
- **S9** · «Every case the oracle fails today still fails.»
- **S10** · «Risk: item 6 (a regression in what the gate catches would be caught by no test) — the acceptance criteria require that today's failures keep failing.»

## Tasks

| ID | Tarea | Spec | Ruta | Estado |
|---|---|---|---|---|
| `T1` | Script `tools/qa-oracle.py` (mat2 + `exiftool -ee`, guard de campos, modos impresos, fallo si falta el pase incrustado) | S1-S4, S7 | inline | ✅ **Hecho** — `tools/qa-oracle.py`; `MAT2_STRUCTURAL`/`MAT2_EXPECTED` movidos al script sin cambios; `EXIFTOOL_STRUCTURAL` y `EMBEDDED_ONLY_EXPECTED` clasifican el pase incrustado |
| `T2` | Tests RED/GREEN en `tools/test_gate_scripts.py` con fixture de portador incrustado (cola Motion Photo) | S5, S6, S8, S9 | inline | ✅ **Hecho** — 7 tests nuevos en `QaOracleTest`; RED observado (módulo ausente) y GREEN (17 tests) |
| `T3` | `justfile`: `qa-oracle` y `qa-oracle-fields` llaman al script; comentario de mat2 con pérdida | S3, S7 | inline | ✅ **Hecho** — recetas simplificadas; comentario advierte que mat2 por defecto re-codifica JPEG y re-muxea MP4 |
| `T4` | Gates y evidencia | S9, S10 | inline | ✅ **Hecho** — `just qa-tools`, `just qa-oracle-fields`, `just qa-oracle`, `just qa` verdes |

## Log

- **L1** — Issue #103: *qa-oracle: make the differential oracle see embedded carriers (-ee) and stop trusting a lossy mat2 diff* (https://github.com/Kat404/MetaExorcist/issues/103), parte del épico #102. Base `main` `8446f60`; `just qa-fast` y `just qa` verdes antes de tocar nada.

- **L2** — 2026-12-27, implementación y evidencia observada:
  - `tools/qa-oracle.py`: dos modos (`mat2 -s` para MP4 y `exiftool -ee -G1 -a -s -u` para cada par orig/clean), imprime `comparison modes: mat2 -s (mp4) + exiftool -ee (embedded)` y falla si exiftool falta, si el pase incrustado no corre sobre ningún fichero o si un campo sobrevive. Los allowlists viven en un solo sitio y los tests los cubren.
  - RED/GREEN del portador incrustado (cola Motion Photo: JPEG real de 16x16 + `ftyp` tras `EOI`): con el portador en ambos lados,
    `python3 tools/qa-oracle.py /tmp/opencode/qa-oracle-demo` imprime
    `✗ motion.jpg [mat2 -s: n/a] [exiftool -ee: still exposes: EmbeddedVideo]` y sale 1 (el oráculo mat2-only no mira JPEG y no lo ve); con `clean-*.jpg` sin la cola, la misma pareja imprime `✓ fixed.jpg ... [exiftool -ee: clean]` y sale 0.
  - Pase incrustado omitido: `EXIFTOOL=/nonexistent python3 tools/qa-oracle.py ...` imprime `✗ exiftool is missing: the embedded pass cannot run` y sale 1.
  - Guard de deriva: `python3 tools/qa-oracle.py --drift-guard /tmp/opencode/qa-oracle-demo` clasifica `EmbeddedVideo` (`ee-only: EmbeddedVideo`) y sale 0; `classify_embedded_only({"UnknownEmbeddedTag"}) == ["UnknownEmbeddedTag"]` en el test.
  - `just qa-tools` ✅ (ruff check/format, ty, 17 tests); `just qa-oracle-fields` ✅ (8 MP4 + 3 imágenes clasificados; `SampleDuration`/`SampleTime` como únicos ee-only); `just qa-oracle` ✅ (11 pares, ambos modos clean); `just qa` ✅.
  - **Interpretación de S5/S6 (honesta):** el motor todavía no elimina la cola Motion Photo (es #104) ni reconoce `rtmd` (#109), así que el fixture portador no se añade al set del gate verde: el RED se observa con el fixture de test y el GREEN cuando el lado `clean` no lleva el portador. El oráculo queda listo para fallar en cuanto uno sobreviva. `rtmd` se probó aparte y el oráculo mat2 actual ya fallaba por `OtherFormat`, por eso el fixture RED elegido es la cola Motion Photo (mat2-only lo ignora por completo).
  - Verificación independiente (`gentle-ai-verify`): **VERIFIED, sin blockers**; S1–S5, S7–S10 pass, S6 parcial documentada arriba. Advisory aplicado: `FileCreateDate` y `Warning` añadidos a `EXIFTOOL_STRUCTURAL`, `embedded_part = "skipped"` muerto eliminado, y test end-to-end del guard con stub de exiftool (18 tests).
  - **Risk:** item 6 (una regresión en lo que el gate detecta no la vería ningún test) — cubierto por los 8 tests nuevos y porque el allowlist mat2 se preservó byte a byte (`mat2_residue` idéntico).
