import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlin.jvm)
    // Coverage: a number nobody had was worse than no number, because it looked like an oversight
    // rather than a decision. JaCoCo ships with Gradle, so this costs no extra dependency to resolve.
    id("jacoco")
    // detekt and ktlint are declared in the version catalog but NOT applied here. detekt derives
    // --jvm-target from the JVM running Gradle, which on this host is 27, a value it rejects outright,
    // and its task-level override does not survive the Kotlin plugin's own configuration under
    // Gradle 9. ktlint additionally failed to fetch kotlin-compiler-embeddable (60 MB) inside a
    // 8m30s window. Both run in the CI image instead, which pins JDK 21 — a target detekt accepts.
}

dependencies {
    implementation(libs.kotlin.stdlib)
    implementation(libs.okio)

    testImplementation(platform(libs.junit.bom))
    testImplementation(libs.junit.jupiter)
    testRuntimeOnly(libs.junit.platform.launcher)
}

// Decision B1: jvmTarget 17 — Android's official ceiling for APP modules.
// The build JVM is JDK 21, but every artifact must run on a Java 17 runtime.
kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

tasks.test {
    useJUnitPlatform()
    testLogging {
        events("passed", "skipped", "failed")
        exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
    }
}

// The CSV is what `just coverage` reads. JaCoCo ships HTML and XML by default, and HTML has no
// stable place to pull a per-class number out of without scraping it.
// `jacocoTestReport` needs --rerun-tasks on the REPORT task, not only on `test`: with a stale exec
// on disk Gradle considers the report up to date and skips it, which reads as "no report" rather
// than "no measurement". `just coverage` therefore re-runs both.

// detekt defaults --jvm-target to the JVM running Gradle. On this machine `java` is JDK 27, which
// detekt rejects outright with "Invalid value (27) passed to --jvm-target". The module compiles at
// 17 (Android's ceiling, decision B1), so the analysis has to be pinned to the same target or it
// analyses a language level nobody ships. See the plugin block: the pinning does not hold under
// Gradle 9 here, so lint lives in the CI image, which pins JDK 21.
