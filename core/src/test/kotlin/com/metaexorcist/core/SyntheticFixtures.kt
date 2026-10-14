package com.metaexorcist.core

import java.io.File

/**
 * Where the generated fixtures live, without asking where the JVM happens to be running.
 *
 * ## The hole this closes
 *
 * The tests used to build their path out of the working directory, on the strength of Gradle running
 * tests with the module directory as cwd. That holds for `./gradlew` and for `just`, and stops being
 * true the moment somebody runs a test from an IDE, from a different module, or from a container
 * that mounted the repository somewhere else. The failure it produces is the worst kind available:
 * a red suite, on a clean checkout, for no reason connected to the code.
 *
 * ## Why a system property and not the classpath
 *
 * The classpath would be tidier, but the fixtures are generated into `src/test/resources/generated`
 * and are gitignored, so at the moment a test task resolves its classpath they are usually not there
 * yet. A property set by the build, together with `inputs.dir` on the same directory, is the version
 * that also makes Gradle **notice** when the fixtures change. Without that declaration a test task
 * stays UP-TO-DATE after the fixtures are deleted and reports a green run that checked nothing —
 * measured on 2026-10-14, not hypothesised.
 *
 * The module-relative path survives as a fallback so that a developer running a single test from an
 * IDE still finds them, but it is the fallback and not the answer.
 */
object SyntheticFixtures {
    /** Set by `tasks.test` in this module's build file. */
    const val PROPERTY: String = "metaexorcist.fixtures"

    /** Where the build says they are. */
    fun directory(): File {
        val declared = System.getProperty(PROPERTY)?.takeIf { it.isNotBlank() }
        val directory = declared?.let(::File) ?: File("../data-iso/src/test/resources/generated")
        check(directory.isDirectory) {
            "No fixtures at ${directory.absolutePath}. Run `just fixtures`, or `just fixtures-check` " +
                "to see whether they are missing or merely misplaced."
        }
        return directory
    }

    fun path(name: String): File = File(directory(), name)

    fun bytes(name: String): ByteArray = path(name).readBytes()
}
