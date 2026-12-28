# App: informe antes/después (F6)

> Rama `feat/116-metadata-report` (apilada sobre `feat/114-app-resources`). Issue: #116 (épico
> #102). Runner: `just`; indexador: CodeGraph.

## Specs

- **S1** · «After a batch, the user can reveal a per-file list of what was removed.»
- **S2** · «The report states what survives (for example any carrier the engine does not examine) instead of implying the file is clean.»
- **S3** · «The report is derived from the engine's own record of the run.»
- **S4** · Risk: item 6 (a wrong claim in the report would be worse than no report) — the report must come from the engine's record, not from a template.

## Decision

- El motor (`:data-iso` + `:core`) devuelve `SanitizationRecord`/`SanitizationReport` con códigos
  concretos de lo que **realmente** se quitó en esa pasada (solo si el contenedor/campo estaba
  presente) y la lista explícita de lo que **no se examinó o permanece** (scan JPEG y otros
  segmentos; `mdat`/SEI GPS/cajas desconocidas MP4; ítems de imagen HEIC).
- `Sanitizer.sanitizeWithReport` y `Sanitizer.sanitizeFileWithReport` son la API pública; las
  funciones antiguas delegan en ellas. Las dos rutas (streaming y seekable) producen el mismo
  `removed` (verificado por test).
- La app guarda el informe en `CleanResult.Cleaned.report`, lo propaga por `CopyFile`/`ReplaceFile`
  y los lotes, y muestra un botón «Ver qué se quitó» tras el lote que abre un diálogo con el desglose
  por fichero (quitado / permanece o no examinado) generado por `ReportText`.
- Límite declarado: el diálogo se verifica en el JVM (contenido/mapping), no con captura de pantalla
  en dispositivo/emulador; el informe de esta rama es el del motor base (#114), sin los códigos de
  los PRs apilados #104/#105/#107/#108/#111/#112 (se añadirán al integrarse).

## Tasks

| ID | Tarea | Spec | Ruta | Estado |
|---|---|---|---|---|
| `T1` | Registro real en motor MP4/HEIF/JPEG y API con informe (`SanitizationRecord`/`SanitizationReport`) | S2, S3 | inline | ✅ **Hecho** — `just api` actualiza dumps; tests `SanitizationReportTest` (6) |
| `T2` | Propagación en app (`Exorcist`, `CleanFile`, `CopyFile`, `ReplaceFile`, lotes) y `BatchSummary.details` | S1, S3 | inline | ✅ **Hecho** |
| `T3` | Botón/diálogo de revelado, strings EN/ES y `ReportText` | S1-S2 | inline | ✅ **Hecho** — `ReportTextTest` (4) |
| `T4` | Gates/evidencia y límite manual declarado | S1-S4 | inline | ✅ **Hecho** — `just qa` ✅; UI en dispositivo no verificada |

## Log

- **L1** — Issue #116: *app: the before/after metadata report (decision F6) is designed and not implemented* (https://github.com/Kat404/MetaExorcist/issues/116), parte del épico #102. Base `feat/114-app-resources` (`7082031`).
- **L2** — Decisión (2026-12-27): registro real por formato en el motor, códigos estables, API `sanitizeWithReport`/`sanitizeFileWithReport`, propagación por `CleanResult.Cleaned.report`, botón tras el lote y diálogo por fichero; el texto de permanencia se emite siempre (no implica fichero limpio del todo).
- **L3** — 2026-12-27, evidencia observada:
  - `bash tools/gw :core:test --tests SanitizationReportTest` → 6 tests; informes JPEG/MP4/HEIC por streaming y fichero coinciden en `removed`; un segundo pase JPEG reporta solo el bloque de orientación que reescribe; un fichero malformado no deja destino.
  - `bash tools/gw :app:testDebugUnitTest --tests ReportTextTest` → 4 tests (texto con códigos, aviso de nada quitado + permanencia, `BatchSummary.details` solo limpios con informe, `CleanFile` propaga el informe).
  - `just api` → dumps de `:core` y `:data-iso` actualizados (revisados: `SanitizationReport`, `SanitizationRecord`, `sanitizeWithReport`, `sanitizeFileWithReport`, métodos `*WithRecord`).
  - `just qa` ✅ (`test`, `qa-tools`, `qa-oracle*`, `build`, `qa-manifest`, API check).
  - **S1/S2:** botón `showReport` visible en `MainState.Done` con detalles; `ReportText.details` incluye por fichero «Quitado» y «Lo que permanece / no se examinó»; `BatchSummary.details` solo incluye `CleanResult.Cleaned` con informe del motor.
  - **S3:** los códigos de `removed` se emiten en el punto donde el sanitizador elimina/reescribe de verdad (`IsoBmffMoovSanitizer`, `IsoBmffFileSanitizer`, `IsoHeifFileSanitizer`, `HeifMetaSanitizer`, `JpegSanitizer`); tests comparan rutas y segundo pase.
  - **S4:** el riesgo de reportar de más se ataca con códigos observados y lista explícita de permanencia; UI en dispositivo/emulador no verificada (sin emulador; `adb devices` vacío).
  - **Verificación independiente (`gentle-ai-verify`):** PASS, sin blockers; S1–S4 cumplidos. Probes independientes sobre los 12 fixtures: streaming == file en bytes y en `removed`/`surviving`; `telemetry-gpmd` reporta `mp4.telemetry_track`; `top-level-metadata` reporta `mp4.top_level_metadata`; `heic-metadata` reporta `heic.exif`/`heic.xmp` y segundo pase vacío; JPEG solo-XMP reporta `jpeg.xmp`, JPEG limpio `removed=[]`; sellos `mvhd` no nulos reportan `mp4.timestamps`; malformado no deja destino. Advisorys corregidos: etiqueta Exif neutral para el bloque de orientación, `reportDialog` retenido y cerrado en `onDestroy`, `lastItems` solo se asigna en lote no cancelado; tests nuevos de telemetría/timestamps/código desconocido. Queda pendiente la verificación visual en dispositivo.
  - **Risk:** item 6 — un informe mal generado sería peor que nada; mitigado con códigos observados en el motor y tests de contenido; verificación independiente PASS, UI en dispositivo pendiente.
