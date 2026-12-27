# Recursos de la app: icono, tema, layouts y strings EN/ES

> Rama `feat/114-app-resources` (desde `main` `8446f60`). Issue: #114 (épico #102). Runner: `just`;
> indexador: CodeGraph.

## Specs

- **S1** · «Add a launcher icon (adaptive, with the monochrome layer), a theme, and layouts for the screen and the batch report.»
- **S2** · «Move every user-facing string into `values/strings.xml` with **English as the base** and `values-es/` for Spanish — which is what G3 already says.»
- **S3** · «Keep the behaviour identical: this is a presentation change.»
- **S4** · «The APK has a launcher icon and a themed screen; no user-facing string literal remains in Kotlin.»
- **S5** · «`values/strings.xml` (English) and `values-es/strings.xml` (Spanish) exist and cover every user-facing string.»
- **S6** · «The existing JVM tests pass unchanged.»
- **S7** · «The zero-permission gate (`qa-manifest`) still passes.»
- **S8** · «Risk: item 6 (a regression in what the app shows would be caught by no test) — the existing tests cover the logic, not the strings.»

## Tasks

| ID | Tarea | Spec | Ruta | Estado |
|---|---|---|---|---|
| `T1` | Icono adaptativo con capa monochrome, tema y layouts (`activity_main`, reporte) | S1 | inline | ✅ **Hecho** — `mipmap-anydpi-v26/ic_launcher{,_round}.xml` con `<monochrome>`, `values/themes.xml`, `values/colors.xml`, `layout/activity_main.xml` + `layout/view_batch_report.xml`; manifest con icono/tema/label |
| `T2` | `strings.xml` EN + `values-es/` ES y proveedor de textos para JVM/Android | S2, S5 | inline | ✅ **Hecho** — `values/strings.xml` (EN base) y `values-es/strings.xml` (ES, textos actuales exactos); `AppText`/`AndroidStringsProvider`/`XmlStrings` (JVM lee `values-es/strings.xml`) |
| `T3` | Mover literales de UI y mensajes de `MainActivity`/`MainViewModel`/`BatchFlow`/`BatchSummary`/`UserMessage`/`Recovery`/`CopyFile`/`DisplayName` | S2, S4 | inline | ✅ **Hecho** — todos los textos visibles salen de `AppText`/`Resources`; `MainActivity` infla el layout |
| `T4` | Test de catálogo de strings y gates (`test`, `qa-manifest`, `build`) | S4-S8 | inline | ✅ **Hecho** — `StringsCatalogTest` (paridad EN/ES, claves usadas, literales prohibidos, manifest/icon/layouts); suites JVM existentes sin cambios; `just build`, `just qa-manifest`, `just qa` verdes |

## Log

- **L1** — Issue #114: *app: there are no resources — no icon, no strings.xml, no theme, no layouts* (https://github.com/Kat404/MetaExorcist/issues/114), parte del épico #102. Base `main` `8446f60`; `just qa-fast` y `just qa` verdes antes de tocar nada.

- **L2** — 2026-12-27, implementación y evidencia observada:
  - **Sin RED:** es trabajo de presentación; `StringsCatalogTest` (nuevo, 4 tests) es el check proporcional. Los tests JVM existentes no se editaron y pasan (`:app:testDebugUnitTest --rerun-tasks` ✅; `BatchFlowTest` 9/0, `StringsCatalogTest` 4/0).
  - Icono adaptativo con capa `<monochrome>` en `mipmap-anydpi-v26/ic_launcher{,_round}.xml`; vector foreground/monochrome; tema `Theme.MetaExorcist` padre `Theme.DeviceDefault.DayNight`; layouts `activity_main.xml` + `view_batch_report.xml`; `MainActivity` los infla y enlaza vistas por id.
  - `values/strings.xml` (inglés base) y `values-es/strings.xml` (español, con los textos exactos que esperan los tests existentes) cubren todas las claves usadas por `AppText`, `R.string` y layouts; `StringsCatalogTest` falla si falta una clave o vuelve un literal de UI en Kotlin.
  - Decisión de compatibilidad: `AppText.provider` es `AndroidStringsProvider` en el dispositivo (lo fija `MainViewModel` desde `Application` antes de cualquier mensaje) y `XmlStrings` en JVM (lee `values-es/strings.xml`), por eso los tests existentes, que no se tocan, siguen viendo sus mensajes en español.
  - **Gates:** `just build` ✅; `just qa-manifest` ✅ (cero permisos, backup off); `just qa` ✅; `aapt2 dump badging` del APK: `application-label:'MetaExorcist'`, recursos `mipmap/ic_launcher`, `string/prompt`, `string/confirm_copy`, `style/Theme.MetaExorcist` presentes.
  - **Verificación independiente (`gentle-ai-verify`):** PASS sin blockers. Observó 102 tests de app (98 existentes + 4 nuevos) con `--rerun-tasks`, `just build`, `just qa-manifest` (solo `package: com.metaexorcist.app`), `just qa-tools`, y con `aapt2 dump xmltree/resources` confirmó `icon`, `roundIcon`, `label`, `theme`, capa `monochrome` y strings EN/ES. Advisories: la búsqueda de claves dinámicas de `BatchFlow` era un punto ciego (se añadió aserción explícita de `confirm_copy`/`confirm_replace`), el blacklist de literales es por prefijo, `getIdentifier` tiene reflection (sin shrinker activo), renderizado real sin dispositivo (no verificable aquí).
  - **Risk:** item 6 (una regresión de lo que la app muestra no la vería ningún test) — cubierto por `StringsCatalogTest` (paridad de catálogos, claves usadas, literales prohibidos, manifest/icon/layouts) y los tests JVM existentes; verificación independiente hecha.
