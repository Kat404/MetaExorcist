pluginManagement {
    repositories {
        // The mirror of Maven Central comes FIRST, and the reason is measured: Maven Central limits
        // by IP, the runners of GitHub Actions share IP, and a 429 took the gate down six times in two
        // days (2026-12-11 and 2026-12-12). The mirror is Google's official copy of Maven Central,
        // and the artifacts are checksum-verified against `gradle/verification-metadata.xml`, so WHERE
        // the bytes come from stops being the thing that decides what runs.
        //
        // Measured 2026-12-12: the same artifact, byte for byte, from the mirror and from Maven
        // Central (sha256 b92b23ec…).
        maven { url = uri("https://maven-central.storage-download.googleapis.com/maven2") }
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
    //
    // The Android plugins are declared in the ROOT `build.gradle.kts`, not here: `pluginManagement`
    // is about WHERE a plugin comes from, and what decides whether `:app` can be configured at all is
    // whether the AGP and the Kotlin plugin share a classloader. See odd/tasks/app-blocker.md.
}

dependencyResolutionManagement {
    repositories {
        // The same mirror as above, for the same reason and with the same verification.
        maven { url = uri("https://maven-central.storage-download.googleapis.com/maven2") }
        google()
        mavenCentral()
    }
}

rootProject.name = "MetaExorcist"

include(":core")
include(":data-iso")
include(":app")