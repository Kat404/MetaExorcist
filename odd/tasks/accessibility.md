# App: accesibilidad (TalkBack, 48dp, 200% font scale)

> Rama `feat/115-accessibility` (apilada sobre `feat/114-app-resources`). Issue: #115 (épico #102).
> Runner: `just`; indexador: CodeGraph.

## Specs

- **S1** · «Every control has a label TalkBack reads, including the confirmation modal and the batch report.»
- **S2** · «Touch targets are at least 48dp.»
- **S3** · «The screen is usable at 200% font scale without clipping the controls.»
- **S4** · «The evidence (what was tried, on what) is written in `odd/tasks/`.»
- **S5** · Risk: none.

## Decision

- Etiquetas: los controles con texto visible (RadioButton, Button, CheckBox) usan su texto como
  etiqueta TalkBack; `ProgressBar` recibe `contentDescription` de `message_cleaning`; el informe del
  lote (`batchReport`) queda con `accessibilityLiveRegion="polite"` para que TalkBack anuncie cada
  cambio y lea su texto real (no se sobreescribe con una descripción fija); el diálogo usa
  título/mensaje/botones con texto.
- 48dp: `minHeight`/`minWidth` de 48dp en los cuatro controles interactivos del layout y en los
  botones del `AlertDialog` vía `applyTouchTarget` en tiempo de ejecución.
- 200%: la pantalla entera pasa a `ScrollView` + `LinearLayout`; el informe es un `TextView`
  `wrap_content` dentro del scroll (antes era un `ScrollView` interno con `layout_weight`), y los
  RadioButton/CheckBox ocupan `match_parent` para que el texto haga wrap en vez de recortarse.
- Límite declarado: no hay emulador/dispositivo ni TalkBack en este entorno; la verificación manual
  de S3 (200% y TalkBack real) queda como deuda del mantenedor. La evidencia estructural es el test
  JVM `AccessibilityContractTest` y `just qa`/`:app:testDebugUnitTest`.

## Tasks

| ID | Tarea | Spec | Ruta | Estado |
|---|---|---|---|---|
| `T1` | Test estructural RED (`AccessibilityContractTest`) | S1-S3 | inline | ✅ **Hecho** — 3 tests RED antes de implementar |
| `T2` | Layouts: ScrollView, min 48dp, labels, liveRegion, wrap | S1-S3 | inline | ✅ **Hecho** — `activity_main.xml` con ScrollView raíz, 48dp en los 4 controles, `contentDescription` en ProgressBar, `match_parent` en radios/check; `view_batch_report.xml` TextView con `accessibilityLiveRegion` |
| `T3` | `MainActivity`: 48dp en botones del diálogo | S2 | inline | ✅ **Hecho** — `applyTouchTarget` en controles y botones positivo/negativo del AlertDialog |
| `T4` | Gates y evidencia manual declarada | S4 | inline | ✅ **Hecho** — `just qa` ✅; S3 manual declarada no ejecutada (sin dispositivo/emulador/TalkBack) |

## Log

- **L1** — Issue #115: *app: accessibility pass — TalkBack labels, 48dp targets, 200% font scale* (https://github.com/Kat404/MetaExorcist/issues/115), parte del épico #102. Base `feat/114-app-resources` (`7082031`).
- **L2** — Decisión (2026-12-27): etiquetas por texto + `contentDescription` solo en ProgressBar, `liveRegion` en el informe, 48dp en layout y diálogo, `ScrollView` raíz con `TextView` wrap y controles `match_parent`; S3 manual declarada no ejecutada.
- **L3** — 2026-12-27, evidencia observada:
  - **RED:** `bash tools/gw :app:testDebugUnitTest --tests AccessibilityContractTest` → 3 de 3 fallaban (48dp, etiquetas/liveRegion/diálogo, scroll/wrap).
  - **GREEN:** `bash tools/gw :app:testDebugUnitTest --tests AccessibilityContractTest :app:detekt :app:ktlintCheck` → BUILD SUCCESSFUL; `just qa` → exit 0 (suite `:app` completa, build, manifest, playback/oracle/etc.).
  - **S1:** `AccessibilityContractTest` verifica texto/`contentDescription` de los controles, `contentDescription` del ProgressBar y `accessibilityLiveRegion="polite"` en el informe; el diálogo conserva título/mensaje/botones con texto y sus botones pasan por `applyTouchTarget`.
  - **S2:** `minHeight`/`minWidth` 48dp en `modeCopy`, `modeReplace`, `chooseFiles`, `skipConfirmation` (layout) y `minimumHeight`/`minimumWidth` 48dp en runtime vía `applyTouchTarget` (incluidos `BUTTON_POSITIVE`/`BUTTON_NEGATIVE` del `AlertDialog`).
  - **S3 (no ejecutado en dispositivo):** `activity_main.xml` es `ScrollView` raíz con `LinearLayout` `wrap_content`; el informe es `TextView` `wrap_content`; radios/check/button `match_parent` para wrap a 200%. En este entorno no hay dispositivo ni paquete de emulador (`adb devices` vacío; sin `emulator`), así que TalkBack real y escala 200% quedan sin probar y se declaran como deuda manual del mantenedor.
  - **Risk:** none — cambios de layout/etiquetas y mínimos de toque; sin lógica de datos ni de formato.
