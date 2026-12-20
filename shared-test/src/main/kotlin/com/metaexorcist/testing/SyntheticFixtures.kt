package com.metaexorcist.testing

import java.io.File

/**
 * Where the generated fixtures live, without asking where the JVM happens to be running.
 *
 * Shared by `:core` and `:data-iso` test source sets so the location rules cannot drift between the
 * two modules. The tests used to build their path out of the working directory, on the strength of
 * Gradle running tests with the module directory as cwd. That holds for `./gradlew` and for `just`,
 * and stops being true the moment somebody runs a test from an IDE, from a different module, or
 * from a container that mounted the repository somewhere else. The failure it produces is the worst
 * kind available: a red suite, on a clean checkout, for no reason connected to the code.
 *
 * The system property set by the build together with `inputs.dir` on the same directory is the
 * version that also makes Gradle **notice** when the fixtures change. Without that declaration a
 * test task stays UP-TO-DATE after the fixtures are deleted and reports a green run that checked
 * nothing — measured on 2026-10-14, not hypothesised. The relative fallbacks exist so a single test
 * run from an IDE still finds them.
 */
object SyntheticFixtures {
    /** Set by `tasks.test` in each module's build file. */
    const val PROPERTY: String = "metaexorcist.fixtures"

    /** Where the build says they are, or the module-relative fallback for IDE runs. */
    fun directory(): File {
        val declared = System.getProperty(PROPERTY)?.takeIf { it.isNotBlank() }?.let(::File)
        val fallbacks =
            listOf(
                File("../data-iso/src/test/resources/generated"),
                File("data-iso/src/test/resources/generated"),
            )
        val directory = declared ?: fallbacks.firstOrNull(File::isDirectory) ?: fallbacks.first()
        check(directory.isDirectory) {
            "No fixtures at ${directory.absolutePath}. Run `just fixtures`, or `just fixtures-check` " +
                "to see whether they are missing or merely misplaced."
        }
        return directory
    }

    fun path(name: String): File = File(directory(), name)

    fun bytes(name: String): ByteArray = path(name).readBytes()

    /**
     * The toolchain that generated the fixtures, as the manifest records it.
     *
     * The bytes of a fixture are a function of the ffmpeg and the exiftool that made them, so a
     * test that pins an offset goes red when either changes. This is what a red test has to say, so
     * the person reading it knows that the fixture moved and not the parser.
     */
    fun toolchain(): String {
        val manifest = File(directory(), "MANIFEST.md")
        if (!manifest.isFile) return "the manifest that says which toolchain made the fixtures is missing"
        val line = manifest.readLines().firstOrNull { it.startsWith("exiftool ") }?.trim()
        return line?.replace("`", "") ?: "unknown"
    }
}
