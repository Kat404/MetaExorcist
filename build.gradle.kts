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
}
