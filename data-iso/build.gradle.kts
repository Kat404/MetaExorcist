import kotlinx.kover.gradle.plugin.dsl.AggregationType
import kotlinx.kover.gradle.plugin.dsl.CoverageUnit
import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.jetbrains.kotlin.gradle.dsl.abi.ExperimentalAbiValidation

plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.ktlint)
    alias(libs.plugins.detekt)
    // detekt y ktlint están APLICADOS, y por eso el `check` de este módulo incluye el lint. Se
    // aplicaron el 2026-10-13, cuando la ruta B de ktlint en .editorconfig y las excepciones de
    // detekt en detekt.yml dejaron los hallazgos en cero; la medición de entonces era
    // detekt 42 → 39 y ktlint 226 → 58.
    //
    // El bloque detekt { ... } va ACOMPAÑANDO al plugin, porque sin el alias aplicado el accessor no
    // resuelve y el build script no compila.
    //
    // El mismo plugin está aplicado en `:core`, con este mismo fichero de configuración, desde el
    // 2026-12-08.
    //
    // La versión de Kover la hereda de la raíz; declararla con versión en dos sitios son dos
    // versiones esperando a discrepar.
    id("org.jetbrains.kotlinx.kover")
}

dependencies {
    implementation(libs.kotlin.stdlib)
    api(libs.okio)

    testImplementation(platform(libs.junit.bom))
    // Las pruebas basadas en propiedades: los parsers reciben entrada hostil y una suite de
    // fixtures hechos a mano no la cubre. Es una dependencia SOLO de test.
    testImplementation(libs.jqwik)
    testImplementation(libs.junit.jupiter)
    testRuntimeOnly(libs.junit.platform.launcher)
}

// Decision B1: jvmTarget 17 — Android's official ceiling for APP modules.
// The build JVM is JDK 21, but every artifact must run on a Java 17 runtime.
kotlin {
    sourceSets {
        named("test") {
            kotlin.srcDir(rootProject.layout.projectDirectory.dir("shared-test/src/main/kotlin"))
        }
    }
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }

    // The engine's public API is FROZEN, and the freeze is executed by the build.
    //
    // `:core` consumes the engine through the sanitizer facade and `IsoBmffSeekableInput`, so a
    // change in those signatures is a change in the contract between the two modules — and no test
    // can fail over it: a signature is not a behaviour. The ABI dump is that missing test: the
    // committed dump is the record of what the consumer sees, and `check` compares the code against
    // it.
    //
    // The dump is committed (`data-iso/api/data-iso.api`) and reviewed by hand like code.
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
    // The fixtures are generated into a gitignored directory and read through a system property
    // rather than through the working directory. Declaring the same directory as an input is what
    // makes the task re-run when the fixtures appear, change or vanish: without it a deleted
    // fixture still reports UP-TO-DATE, which reads as a green run that checked nothing.
    val generated = layout.projectDirectory.dir("src/test/resources/generated")
    systemProperty("metaexorcist.fixtures", generated.asFile.absolutePath)
    inputs.dir(generated).withPathSensitivity(PathSensitivity.RELATIVE)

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
