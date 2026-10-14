import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.ktlint)
    id("jacoco")
}

dependencies {
    implementation(libs.kotlin.stdlib)
    implementation(libs.okio)
    // The facade dispatches into the ISO-BMFF engine. `:core` depends on it; the engine never
    // depends back, which is what keeps `:data-iso` testable on its own.
    implementation(project(":data-iso"))

    testImplementation(platform(libs.junit.bom))
    testImplementation(libs.junit.jupiter)
    testRuntimeOnly(libs.junit.platform.launcher)
}

// Decision B1 applies here too: `:app` is an Android module, so anything it consumes has to run on
// a Java 17 runtime. `:core` is where the facade lives, and the facade is what `:app` calls.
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

// `:core` has no lint block on purpose, mirroring `:data-iso`. detekt defaults `--jvm-target` to the
// JVM running Gradle, and this machine's default is 27, which it rejects outright. See the same note
// in `data-iso/build.gradle.kts`.