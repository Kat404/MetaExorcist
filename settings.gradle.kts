pluginManagement {
    repositories {
        // The Android Gradle plugin is published to Google's maven, not to the plugin portal, so the
        // portal alone cannot resolve it. Without this line `:app` fails at configuration time with
        // a message about a missing plugin that does not name the real cause.
        google()
        gradlePluginPortal()
        mavenCentral()
    }
    // `:data-iso` and `:core` use the Kotlin JVM plugin and `:app` uses the Android one, at the same
    // version. Applied per module, the second resolution fails with "the plugin is already on the
    // classpath with an unknown version". Declaring them here puts each on the root classpath once,
    // with a version, which is what makes the per-module `alias` calls resolve.
    // Declarados pero sin aplicar: `:app` está bloqueado por incompatibilidad de toolchain, y su
    // historia medida está en odd/tasks/app-blocker.md. Gradle se bajó a 9.5.1 y el gate entero sigue
    // verde; lo que falta es una pareja AGP + Kotlin que se pueda configurar.
    // id("com.android.application") version "8.13.2" apply false
    // id("org.jetbrains.kotlin.android") version "2.4.21" apply false
}

dependencyResolutionManagement {
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "MetaExorcist"

include(":core")
include(":data-iso")
// include(":app")  A1 BLOQUEADO — ver odd/tasks/app-blocker.md