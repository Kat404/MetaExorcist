// Root build script: plugin versions only. No Android plugin here on purpose —
// the ISO-BMFF engine is pure Kotlin/JVM (decision D3) and must build without
// an Android SDK present.
//
// The Android plugins ARE declared here, with `apply false`, and that is not decoration. The Kotlin
// plugin's `AgpWithBuiltInKotlinAppliedCheck` casts the AGP "android" extension to
// `com.android.build.gradle.BaseExtension` without a guard, and the cast only works when AGP and
// Kotlin land on the same classloader. Declaring both at the root and applying them per module
// without a version is what puts them there. See odd/tasks/app-blocker.md for the measurement.
plugins {
    alias(libs.plugins.kotlin.jvm) apply false
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.kotlin.android) apply false
    // Kover is declared here, with its version, so the submodules inherit it: a plugin declared with
    // a version in two places is two versions waiting to disagree.
    alias(libs.plugins.kover) apply false
    // Build-time license metadata for the in-app licenses screen (#121). It is not a runtime
    // dependency; the generated JSON is committed under app/src/main/res/raw.
    alias(libs.plugins.aboutlibraries) apply false
}

// Resolve the test runtime classpath of every module, so the QA image's cache holds everything the
// gate's tests need.
//
// The gate runs the tests with `--rerun-tasks`, which re-resolves the runtime classpath. Two of its
// artifacts are **runtime-only** --`junit-platform-launcher` and the Kover agent-- and the warm step
// only COMPILED the tests, so neither was ever in the image's cache: the gate went to Maven Central
// on every single run, and a 429 there turned the gate red. Measured on 2026-12-11.
//
// Resolving the classpath is what downloads them, and it needs no fixtures.
subprojects {
    tasks.register("resolveTestRuntimeClasspath") {
        notCompatibleWithConfigurationCache("It resolves a configuration at execution time")
        // Captured here, not inside `doLast`: reaching the project from the task at execution time
        // is what the configuration cache refuses to serialise.
        val runtime = configurations.named("testRuntimeClasspath")
        // The Kover agent is attached to the test JVM and not to the classpath, so it lives in a
        // configuration of its own. Resolving it here is what puts it in the image's cache — and NOT
        // running `koverGenerateArtifactJvm`, which drags the whole test task in and with it the
        // fixtures, which do not exist while the image is being built.
        val agent = configurations.findByName("koverJvmAgent")
        doLast {
            runtime.get().resolve()
            agent?.resolve()
        }
    }
}
