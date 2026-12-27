# Avisos Apache-2.0: `THIRD_PARTY_LICENSES.md` y pantalla de licencias

> Rama `feat/121-licensing` (apilada sobre `feat/114-app-resources`, que aporta `values/` y
> `values-es/`). Issue: #121 (épico #102). Runner: `just`; indexador: CodeGraph.

## Specs

- **S1** · «Add `THIRD_PARTY_LICENSES.md` (or `NOTICE`) at the root with every third-party component shipped in the APK or committed to the repo: kotlin-stdlib, okio, activity-ktx, the Gradle wrapper scripts and `gradle-wrapper.jar`. Copy the copyright and notice lines from each artifact; do not invent them.»
- **S2** · «Add an in-app licenses screen that displays those notices. Use AboutLibraries (`com.mikepenz.aboutlibraries.plugin`); do **not** use `play-services-oss-licenses` — it pulls Google Play Services in, which is the F-Droid inclusion policy forbids (#30).»
- **S3** · «Keep the Apache-2.0 headers of `gradlew` and `gradlew.bat` untouched.»
- **S4** · «`NOTICE` or `THIRD_PARTY_LICENSES.md` exists at the root and names kotlin-stdlib, okio, activity-ktx and the Gradle wrapper.»
- **S5** · «The app opens a licenses screen that lists those components and shows their license text (screenshot or UI test in the PR).»
- **S6** · «`gradle :app:assembleDebug` still succeeds.»
- **S7** · «The zero-permission gate (`qa-manifest`) still passes, and no new runtime dependency is a Play Services or Firebase library.»
- **S8** · «`gradlew` and `gradlew.bat` keep their Apache-2.0 headers.»
- **S9** · «Risk: item 5 (delivery: the APK is the distributed artifact) and item 6 (the build stays green while the notice is missing) — the failure is silent: nothing in the current gate would catch it.»

## Tasks

| ID | Tarea | Spec | Ruta | Estado |
|---|---|---|---|---|
| `T1` | Añadir plugin AboutLibraries y generar `res/raw/aboutlibraries.json` con textos de licencia | S2 | inline | ✅ **Hecho** — plugin `com.mikepenz.aboutlibraries.plugin` 13.1.0; config `config/licenses/apache-2.0.json`; JSON release de 34 librerías con texto Apache-2.0; metadata de verificación actualizada |
| `T2` | `THIRD_PARTY_LICENSES.md` en la raíz con componentes, avisos y texto Apache-2.0 | S1, S4, S8 | inline | ✅ **Hecho** — líneas de copyright/notice copiadas de POM/AAR/manifest/headers; `gradlew`/`gradlew.bat` intactos |
| `T3` | Pantalla de licencias in-app y botón en la pantalla principal | S2, S5 | inline | ✅ **Hecho** — `LicensesActivity` + `activity_licenses.xml` leen `R.raw.aboutlibraries`; botón `licenses` en `activity_main.xml`; manifest declara la activity |
| `T4` | Tests y gates | S4-S9 | inline | ✅ **Hecho** — `LicensesCatalogTest` (raw JSON con los 3 componentes + Apache, notice/con headers, manifiesto/activity/layout, sin Play Services/Firebase); `just qa` ✅; `qa-manifest` ✅ |

## Log

- **L1** — Issue #121: *licensing: the APK ships Apache-2.0 code without its notices — add NOTICE and an in-app licenses screen* (https://github.com/Kat404/MetaExorcist/issues/121), parte del épico #102. Base `main` `8446f60`; `feat/114-app-resources` (`7082031`) aporta recursos/strings.

- **L2** — 2026-12-27, implementación y evidencia observada:
  - **Plugin AboutLibraries 13.1.0** (`com.mikepenz.aboutlibraries.plugin`) en raíz (`apply false`) y `:app`; `offlineMode = true`, `filterVariants = release`, `includePlatform = false`; `config/licenses/apache-2.0.json` aporta el texto completo de Apache-2.0 (copiado de `gradle-wrapper.jar!/META-INF/LICENSE`); `:app:exportLibraryDefinitions` generó `app/src/main/res/raw/aboutlibraries.json` con 34 librerías de runtime, todas `Apache-2.0`, y el texto de la licencia (10 174 chars). `gradle/verification-metadata.xml` regenerado con el comando exacto de AGENTS (`--write-verification-metadata sha256 --rerun-tasks --refresh-dependencies` + set de tasks); +144 líneas, todas del plugin; sin nuevas dependencias de runtime.
  - **`THIRD_PARTY_LICENSES.md`** en raíz: componente directo por componente (kotlin-stdlib, okio, activity-ktx, scripts `gradlew`/`gradlew.bat`, `gradle-wrapper.jar`) con las líneas de copyright/notice presentes en los artefactos (y explícitamente «none embedded» donde el jar/POM no las trae), tabla de las 34 librerías de runtime y texto completo de Apache-2.0. `gradlew`/`gradlew.bat` sin tocar (headers SPDX verificados por test).
  - **Pantalla de licencias:** `LicensesActivity` + `activity_licenses.xml` leen `R.raw.aboutlibraries`, listan nombre/versión/licencias y muestran el texto de cada licencia; botón `Licenses`/`Licencias` en `activity_main.xml`; activity declarada `exported=false`; strings nuevas en ambos catálogos. **S5 (screenshot/UI test):** no hay emulador/dispositivo en este entorno; se verificó estructuralmente (layout+activity+manifest+raw JSON con contenido y test JVM), no hay captura de pantalla real. Se deja constancia para revisión.
  - **Tests:** `LicensesCatalogTest` (3 tests) y `StringsCatalogTest` (claves nuevas) pasan; `just qa` ✅; `:app:testDebugUnitTest` 105 tests (102 previos + 3 nuevos) ✅; `just build` y `just qa-manifest` ✅.
  - **Verificación independiente (`gentle-ai-verify`):** PASS con **S5 no verificado** (sin captura/UI test real: no hay emulador/dispositivo en este entorno); S1–S4, S6–S9 cumplidos. Confirmó 105 tests de app con `--rerun-tasks`, `just build`, `just qa-manifest` (cero permisos), `just qa-tools`, metadata de verificación solo con los 21 componentes nuevos del plugin y hashes generados por Gradle, texto Apache-2.0 byte a byte igual a `gradle-wrapper.jar!/META-INF/LICENSE`, y que no hay `LICENSE` nuevo ni cambios en `UNLICENSE`/`gradlew`/`gradlew.bat`. Advisories: aserción débil en `LicensesCatalogTest` (reforzada con conteo de ≥34 librerías y `END OF TERMS AND CONDITIONS`); el texto Apache del wrapper omitía el apéndice (es fiel al artefacto).
  - **Risk:** items 5 y 6 — el APK es el artefacto distribuido y el fallo era silencioso; `LicensesCatalogTest` en el gate cubre la presencia de componentes/texto y la ausencia de Play Services/Firebase, y `qa-manifest` sigue en cero permisos. S5 (captura/UI test real) queda sin verificar por falta de dispositivo; verificación independiente hecha.
