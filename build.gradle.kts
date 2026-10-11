// Root build script: plugin versions only. No Android plugin here on purpose —
// the ISO-BMFF engine is pure Kotlin/JVM (decision D3) and must build without
// an Android SDK present.
plugins {
    alias(libs.plugins.kotlin.jvm) apply false
}
