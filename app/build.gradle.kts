import org.gradle.api.tasks.testing.Test
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    // No version here: the root `plugins { }` block declares it. Applying a plugin with its own
    // version would put the Kotlin plugin on a second classloader, and the cast that decides
    // whether `:app` can be configured at all would fail on a class that is there.
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    alias(libs.plugins.ktlint)
    alias(libs.plugins.detekt)
    alias(libs.plugins.aboutlibraries)
}

aboutLibraries {
    offlineMode = true
    collect {
        configPath = file("../config")
        fetchRemoteLicense = false
        fetchRemoteFunding = false
        filterVariants.addAll("release")
        includePlatform = false
    }
    export {
        variant = "release"
        outputFile = layout.projectDirectory.file("src/main/res/raw/aboutlibraries.json")
    }
}

android {
    namespace = "com.metaexorcist.app"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.metaexorcist.app"
        minSdk = 29
        targetSdk = 36
        versionCode = 1
        versionName = "0.1.0"
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

dependencies {
    // The facade, and nothing else. `:core` carries the engine behind it, so the app never sees a
    // box, a segment or an Exif tag.
    implementation(project(":core"))
    // The screen, the SAF pickers and the ViewModel that survives rotations. `ComponentActivity`,
    // `ActivityResultContracts` and `ViewModel`/`viewModels()` come from `activity-ktx`; no Material,
    // no Compose, and no extra lifecycle dependency to keep in sync.
    implementation(libs.androidx.activity)
    // okio because the facade speaks it: a `ContentResolver` stream is a `Source` and a
    // `ParcelFileDescriptor` is a `Sink`, and neither can become a path without losing the promise
    // that the engine never sees file names.
    implementation(libs.okio)

    // The app's own tests. They run on the JVM, without a phone: what the user is told is verified
    // here, and only the SAF plumbing waits for a device (issue #21).
    testImplementation(platform(libs.junit.bom))
    testImplementation(libs.junit.jupiter)
    testRuntimeOnly(libs.junit.platform.launcher)
}

// The Android plugin's unit tests run on JUnit 4 by default, and a JUnit 5 test is then silently
// NOT discovered — and a task that discovers no tests fails the build, which is the only reason this
// was noticed. The two JVM modules say the same thing in their own `tasks.test` block.
tasks.withType<Test>().configureEach {
    useJUnitPlatform()
}

detekt {
    buildUponDefaultConfig = true
    config.setFrom(files("$rootDir/detekt.yml"))
}
