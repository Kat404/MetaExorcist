# `A1` bloqueado: ninguna AGP estable construye con Gradle 9.8.1

> Medido el 2026-10-16 contra Gradle 9.8.1, la última versión publicada de Gradle, y AGP 9.4.1, la
> última estable. **No hay combinación de versiones estables que funcione hoy.** El módulo `:app`
> existe en el papel, compila de cabeza, y no se puede construir. Por eso no está en el árbol.

## Qué se probó, y cómo

Cada intento se comprobó leyendo el error real, no suponiendo.

| Configuración | Resultado |
|---|---|
| AGP 9.4.1 + KGP 2.4.21 | `Could not generate a decorated class for type KotlinAndroidTarget` → `com/android/build/gradle/api/BaseVariant` |
| AGP 9.4.1 + KGP 2.5.0-Beta1 | **el mismo error**, tras 1 m 57 s de descarga |
| AGP 9.4.1 sin los módulos JVM | **el mismo error** — no es coexistencia de plugins |
| AGP 9.4.1 con solo `com.android.application` declarado | **el mismo error** |
| AGP 8.13.2 + KGP 2.4.21 | `relies on 'org.gradle.api.problems.internal.InternalProblems', a Gradle internal API that was removed in Gradle 9.6.0` |

## La causa, medida

**AGP 9.4.1 y Gradle 9.8.1 son incompatibles entre sí**, y no por Kotlin.

La clase que falta, `com.android.build.gradle.api.BaseVariant`, es **de AGP**, no de Kotlin. AGP 9 la
eliminó, y su propio Kotlin integrado sigue alcanzándola. Que la configuración más limpia posible —un
único plugin, sin módulos JVM, sin Kotlin Android declarado— produzca el mismo error lo confirma: no
es una combinación que se pueda ajustar, es AGP 9.4.1 contra Gradle 9.8.1.

Por el otro lado, AGP 8.13.2 sí funciona con Kotlin 2.4.21, pero usa APIs internas de Gradle que
**Gradle 9.6.0 eliminó**. El propio mensaje de Gradle lo dice: *"Update the plugin to a version that no
longer uses Gradle internal APIs, **or use Gradle 9.5**"*.

## El crossroads

| Opción | Qué cuesta | Qué arriesga |
|---|---|---|
| **Bajar Gradle a 9.5** | Toca el wrapper, que es la base de todo el toolchain | `:data-iso` y `:core` están sobre 9.8.1 y verificados; hay que re-verificar el gate entero |
| **Esperar a AGP 9.5+** | Nada hoy | El bloqueo se alarga sin fecha; no hay nada que construir mientras tanto |
| **Construir `:app` con otro Gradle** (build compuesto) | Complejidad de build permanente | `:app` deja de compilarse con `just`, que es justo lo que hace el producto |
| **Dejar `:app` para después** | Nada | La app no avanza; el motor sigue sin consumidor |

## Por qué no está en el árbol

Un módulo que no compila en la rama es peor que un módulo que no existe:

- `just qa` seguiría en verde porque `just build` está acotado a `:core:build :data-iso:build`, lo que
  significa que **nadie se enteraría de que está roto** hasta que alguien intentara construir la app.
- Un `include(":app")` comentado es ruido en `settings.gradle.kts` sin explicación; por eso hay una
  línea comentada que apunta aquí.

## Lo que sí está hecho y no se pierde

- `settings.gradle.kts` ya tiene `pluginManagement` con `google()`, que es lo que hace falta para
  resolver AGP cuando se destrabe.
- El catálogo tiene `agp`, `androidx-core-ktx` y `androidx-activity` fijados.
- `just build` ahora cubre `:core:build` además de `:data-iso:build`, que era un olvido anterior.
- El SDK está instalado y `just doctor` lo verifica, así que cuando haya versión compatible el módulo
  se escribe en minutos.

## Specs que esto bloquea

Ninguno de `A2` a `A6` puede empezar: todos necesitan un módulo que construya. Y `S6` —cero permisos en
runtime— no se puede ni comprobar mientras no haya manifiesto que compilar.