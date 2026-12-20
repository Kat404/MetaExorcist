import kotlinx.kover.gradle.plugin.dsl.AggregationType
import kotlinx.kover.gradle.plugin.dsl.CoverageUnit
import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.jetbrains.kotlin.gradle.dsl.abi.ExperimentalAbiValidation

plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.ktlint)
    alias(libs.plugins.detekt)
    // The version is inherited from the root; a plugin declared with a version in two places is two
    // versions waiting to disagree.
    id("org.jetbrains.kotlinx.kover")
}

dependencies {
    implementation(libs.kotlin.stdlib)
    api(libs.okio)
    // The facade dispatches into the ISO-BMFF engine. `:core` depends on it; the engine never
    // depends back, which is what keeps `:data-iso` testable on its own.
    implementation(project(":data-iso"))

    testImplementation(platform(libs.junit.bom))
    // Las pruebas basadas en propiedades: los parsers reciben entrada hostil y una suite de
    // fixtures hechos a mano no la cubre. Es una dependencia SOLO de test.
    testImplementation(libs.jqwik)
    testImplementation(libs.junit.jupiter)
    testRuntimeOnly(libs.junit.platform.launcher)
}

// Decision B1 applies here too: `:app` is an Android module, so anything it consumes has to run on
// a Java 17 runtime. `:core` is where the facade lives, and the facade is what `:app` calls.
kotlin {
    sourceSets {
        named("test") {
            kotlin.srcDir(rootProject.layout.projectDirectory.dir("shared-test/src/main/kotlin"))
        }
    }
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }

    // The public API of this module is FROZEN, and the freeze is executed by the build.
    //
    // `Sanitizer`, `FileFormat` and `SanitizationException` are what `:app` calls, so a change in
    // their signatures is a change in the product's contract. Nothing in the gate noticed one: in
    // PR #44 the contract of `valueOf` changed and the suite stayed green, because a signature is
    // not a behaviour and no test can fail over it. The ABI dump is that missing test: the committed
    // dump is the record of what the consumers see, and `check` compares the code against it.
    //
    // The dump is committed (`core/api/core.api`) and reviewed by hand like code: it is a diff a
    // human has to read, because "the API changed" is only news when somebody did not mean it.
    //
    // There is no `enabled = true`: in Kotlin 2.4.21 the property was removed and CALLING this block
    // is what turns the validation on. The plugin says so when you get it wrong.
    @OptIn(ExperimentalAbiValidation::class)
    abiValidation {
        // The configuration is empty on purpose: the dump goes where the plugin puts it
        // (`api/<project>.api`) and `check` compares against it.
    }
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

tasks.test {
    // Acceptance criterion 8 is "a 1 GB file with bounded memory". Proving that needs a heap the
    // process cannot quietly grow past, so the ceiling comes from a property the QA recipe sets:
    // `-Pmetaexorcist.testHeap=64m`. Without the override the default is generous and the proof is
    // worthless — a run on a machine with 32 GB proves nothing about boundedness.
    maxHeapSize = (findProperty("metaexorcist.testHeap") as String?) ?: "1g"

    // `:core` has no fixtures of its own; it reads the ones `:data-iso` generates. Declaring that
    // directory as an input is what makes this task re-run when they change instead of reporting the
    // previous result, which is exactly the trap a test reading a path at runtime walks into.
    val generated = rootProject.layout.projectDirectory.dir("data-iso/src/test/resources/generated")
    systemProperty("metaexorcist.fixtures", generated.asFile.absolutePath)
    inputs.dir(generated).withPathSensitivity(PathSensitivity.RELATIVE)
    inputs.file(rootProject.layout.projectDirectory.file("justfile")).withPathSensitivity(PathSensitivity.RELATIVE)
    // ManifestBackupContractTest reads these at runtime; declaring them makes an edit re-run the test.
    val backupPolicyInputs =
        listOf(
            "app/src/main/AndroidManifest.xml",
            "app/src/main/res/xml/data_extraction_rules.xml",
            "app/src/main/res/xml/backup_rules.xml",
        )
    for (path in backupPolicyInputs) {
        inputs.file(rootProject.layout.projectDirectory.file(path)).withPathSensitivity(PathSensitivity.RELATIVE)
    }

    useJUnitPlatform()
    testLogging {
        events("passed", "skipped", "failed")
        exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
    }
}

// La misma configuración que `:data-iso`, leída del mismo fichero de la raíz. Un linter con otra
// configuración no es un linter: dos reglas distintas para el mismo código hacen que "detekt está
// verde" no signifique nada.
//
// detekt defaults --jvm-target to the JVM running Gradle. On this machine `java` is JDK 27, which
// detekt rejects outright with "Invalid value (27) passed to --jvm-target". The module compiles at
// 17 (Android's ceiling, decision B1), so the analysis has to be pinned to the same target or it
// analyses a language level nobody ships. See the same note in `data-iso/build.gradle.kts`.
detekt {
    buildUponDefaultConfig = true
    config.setFrom(files("$rootDir/detekt.yml"))
}

// The coverage floor is enforced BY THE BUILD, not by a script that reads an HTML footer.
//
// The old way scraped the `<tfoot>` of the JaCoCo HTML report with a regex: if JaCoCo changed its
// format, the measurement became a parse error instead of a number, and the number is the thing
// that matters. Kover writes a real XML report and verifies the bound during `check`.
//
// 70 % of instructions, which is the floor this module set for itself. It is NOT the measured
// number: the measurement moves, the floor does not.
kover {
    reports {
        total {
            xml {
                onCheck = false
            }
        }
        verify {
            rule {
                bound {
                    minValue.set(70)
                    coverageUnits.set(CoverageUnit.INSTRUCTION)
                    aggregationForGroup.set(AggregationType.COVERED_PERCENTAGE)
                }
            }
        }
    }
}

// The lint gate runs the PER-SOURCE-SET tasks, which are the only ones that resolve types.
//
// The plugin's own `detekt` task analyses every source set **without** type resolution, and the
// difference is not academic: a rule like `UnnecessarySafeCall` cannot fire without knowing that the
// receiver is non-null. Measured on 2026-12-11, with a probe file: `:detekt` reported **nothing** and
// `:detektMain` reported `UnnecessarySafeCall` and `UnreachableCode`.
//
// So the default task is switched off — running it as well would report the same code twice, and
// with the blind half of it — and `check` depends on the two tasks that see.
tasks.named("detekt") { enabled = false }
tasks.named("check") { dependsOn("detektMain", "detektTest") }
