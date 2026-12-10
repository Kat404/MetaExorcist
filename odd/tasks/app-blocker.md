# `A1`: el bloqueo de versiones está RESUELTO (2026-12-09)

> **RESUELTO el 2026-12-09.** Este documento narraba un bloqueo que **ya no existe**. El módulo
> `:app` sigue **sin estar en el árbol**, pero no por incompatibilidad de versiones: la pareja
> **AGP 8.13.2 + Kotlin 2.4.21 + Gradle 9.5.1** —el toolchain del repo, sin tocar una versión—
> **configura y construye**. Lo que faltaba era la **forma de declarar los plugins**. Ver
> [§ El bloqueo resuelto](#el-bloqueo-resuelto) al final.
>
> Lo que sigue aquí es el registro de lo que se midió para llegar ahí: la matriz de intentos, el
> error literal de cada uno y la causa. **El registro afirmaba que NINGUNA AGP 8.x tiene
> `BaseExtension`: falso.** Todas de 8.2.2 a 8.13.2 la tienen, y la diferencia la marcaba la forma
> de declarar los plugins, no la versión.
>
> **Revisado el 2026-12-09.** El Gradle del wrapper bajó a **9.5.1** por decisión del owner, con el
> gate entero verde verificado, así que la combinación que se probó contra 9.8.1 ya no es la del repo.
> La matriz de intentos y la razón de cada fracaso siguen siendo válidas; lo que hay que volver a
> medir es contra 9.5.1.
>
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
---

## Segundo bloqueo: Gradle bajado a 9.5.1 y `:app` sigue sin configurar

**Decisión del owner 2026-10-16: bajar Gradle a 9.5.1.** Hecho, y verificado de punta a punta:
`test`, `test-fresh`, `lint`, `qa` y `coverage` verdes. La cobertura **subió** de 88/82 a
**90 % de instrucciones y 84 % de ramas**, así que el descenso no costó nada medible.

Eso resuelve la mitad del problema: AGP 9.4.1 queda descartado para siempre, porque con Gradle 9.5.1
tampoco configura. Pero aparece el segundo, y es distinto.

### La causa exacta, con traza

Kotlin 2.4.21 ejecuta, al aplicar el plugin de Android, un diagnóstico llamado
`AgpWithBuiltInKotlinAppliedCheck`, que comprueba si la versión de AGP tiene Kotlin integrado. Para
hacerlo carga la clase **`com.android.build.gradle.BaseExtension` sin protegerla**:

```
java.lang.NoClassDefFoundError: com/android/build/gradle/BaseExtension
    at org.jetbrains.kotlin.gradle.internal.diagnostics.AgpWithBuiltInKotlinAppliedCheck$checkIfNewDslIsUsed$1$1.execute(AgpWithBuiltInKotlinAppliedCheck.kt:72)
Caused by: java.lang.ClassNotFoundException: com.android.build.gradle.BaseExtension
```

Lo que se midió, trying una AGP tras otra:

| AGP | Gradle | Resultado |
|---|---|---|
| 8.13.2 | 9.8.1 | `InternalProblems`, API interna que Gradle 9.6 borró |
| 8.13.2 | 9.5.1 | `BaseExtension` ausente |
| 8.11.2 | 9.5.1 | `BaseExtension` ausente |
| 8.10.1 | 9.5.1 | `BaseExtension` ausente |
| 8.9.2 | 9.5.1 | `BaseExtension` ausente |
| 8.8.2 | 9.5.1 | `BaseExtension` ausente |
| 9.4.1 | 9.8.1 **y** 9.5.1 | `BaseVariant`, clase que AGP 9 él mismo borró |

`BaseExtension` no está en ninguna AGP 8 reciente. El diagnóstico de Kotlin la carga igual.

### Lo que esto deja descartado

- **Kotlin 2.4.21 con cualquier AGP 8 estable.** Es un fallo del plugin, no una combinación mala.
- **AGP 9 con cualquier Kotlin disponible**, estable o beta: su Kotlin integrado se apoya en una clase
  que AGP 9 eliminó.

Entre las dos queda un hueco, y no es de este repositorio.

### Opciones que quedan, y ninguna es gratis

| Opción | Comentario |
|---|---|
| Kotlin anterior a 2.4 (2.3.x) con AGP 8.13 | La matriz oficial dice que Kotlin 2.3 pide AGP 8.2.2–8.13. **Es lo único que no se ha probado y es la primera coisa que hay que probar.** |
| Esperar a AGP 9.5+ o Kotlin 2.5 estable | Sin fecha, y mientras tanto el motor sigue sin consumidor |
| Un AGP anterior a la retirada de `BaseExtension` | Habría que ver cuándo se retiró; 8.8.2 ya no la tiene, así que la ventana es anterior |

**Lo que no se va a hacer:** bajar Kotlin en `:data-iso` y `:core` para salvar `:app`. El motor está
verificado con 2.4.21 y su suite entera; rebajarlo por un módulo que aún no existe cambia lo que sí
funciona para arreglar lo que no.

---

## El bloqueo resuelto

**Medido el 2026-12-09.** Todo lo de arriba era cierto, y todo lo de arriba estaba malinterpretado.

### La forma que funciona

```kotlin
// settings.gradle.kts — el bloque de plugins TIENE que estar en un `plugins { }`
plugins {
    id("com.android.application") version "8.13.2" apply false
    id("org.jetbrains.kotlin.android") version "2.4.21" apply false
}
```

```kotlin
// app/build.gradle.kts — y se aplican SIN versión
plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}
```

Con esa forma, **AGP 8.13.2 + Kotlin 2.4.21 + Gradle 9.5.1** configuran, compilan un APK real de
2.6 MB, y la suite del motor sigue verde. **Sin tocar una versión del toolchain.**

### Por qué esa forma lo cambia todo

El diagnóstico del plugin de Kotlin (`AgpWithBuiltInKotlinAppliedCheck`) ** castea la extensión
`"android"` del AGP a `com.android.build.gradle.BaseExtension`**. Con el AGP y el KGP en
*classloaders* distintos, el cast falla y el error sale como «class not found» — un error que parece
de versión y no lo es. La forma de declararlos es lo que decide si comparten classloader.

### Lo que este documento tenía mal

| Se afirmaba | Realidad |
|---|---|
| «Ninguna AGP 8.x tiene `BaseExtension`» | **Falso.** Todas de AGP 8.2.2 a 8.13.2 la tienen. |
| «Kotlin 2.4.21 con cualquier AGP 8 estable es un fallo del plugin» | El fallo era la declaración, no la pareja de versiones |
| «Hay que bajar Kotlin a 2.3.x» | No hace falta: 2.4.21 funciona |

### Lo que queda por hacer

El módulo `:app` **sigue sin estar en el árbol**, y esa es la siguiente unidad (decidida por el owner
el 2026-12-09, junto con `#19`):

| Pieza | Qué |
|---|---|
| `A1` | `plugins { }` en la raíz, `include(":app")`, `app/build.gradle.kts`, `AndroidManifest.xml` sin permisos, un fichero Kotlin que llama a `:core`, y `just build` que cubra `:app` |
| `#19` | El SDK de Android en la imagen de CI (la imagen es **Arch**, no Alpine), para que la puerta se construya también fuera de la máquina del owner |

**El wrapper de Gradle no se toca para forzar nada**, y `:core` y `:data-iso` no se tocan: el motor
está verificado con 2.4.21 y su suite entera.

### Una trampa que costó una medición

Al medir referencias a clases dentro de los jars del plugin de Kotlin, la variante `-gradle82.jar`
**no existe** para KGP 2.5.0 y devuelve un 404 de 554 bytes. Medir eso da un **falso negativo de
«0 referencias»**. La conclusión correcta salió de la variante que sí existe.
