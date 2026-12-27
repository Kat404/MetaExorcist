package com.metaexorcist.app

import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.File

/**
 * The licenses shipped in the APK and the committed notices must agree, and no Play Services or
 * Firebase dependency may sneak in through the license tooling.
 */
class LicensesCatalogTest {
    private val resDir: File = requireNotNull(requireNotNull(XmlStrings.findSpanishFile().parentFile).parentFile)
    private val mainDir: File = requireNotNull(resDir.parentFile)
    private val repoRoot: File =
        generateSequence(mainDir) { it.parentFile }.first { File(it, "gradlew").isFile }

    @Test
    fun `generated licenses json names the required components with the apache text`() {
        val json = File(resDir, "raw/aboutlibraries.json").readText()
        listOf(
            "org.jetbrains.kotlin:kotlin-stdlib",
            "com.squareup.okio:okio-jvm",
            "androidx.activity:activity-ktx",
            "Apache-2.0",
            "Apache License",
            "END OF TERMS AND CONDITIONS",
        ).forEach { needle ->
            assertTrue(json.contains(needle), "aboutlibraries.json must contain $needle")
        }
        val listed = Regex("\"uniqueId\"").findAll(json).count()
        assertTrue(listed >= 34, "aboutlibraries.json must list the runtime libraries, got $listed")
    }

    @Test
    fun `the committed notice names every required component and keeps the wrapper headers`() {
        val notice = File(repoRoot, "THIRD_PARTY_LICENSES.md").readText()
        listOf(
            "kotlin-stdlib",
            "okio",
            "activity-ktx",
            "Gradle wrapper",
            "gradlew",
            "gradle-wrapper.jar",
            "Apache License 2.0",
        ).forEach { needle ->
            assertTrue(notice.contains(needle), "THIRD_PARTY_LICENSES.md must name $needle")
        }
        assertTrue(notice.contains("Copyright © 2015 the original authors."), "gradlew copyright line")
        assertTrue(notice.contains("Copyright 2015 the original author or authors."), "gradlew.bat copyright line")
        val gradlew = File(repoRoot, "gradlew").readText()
        val gradlewBat = File(repoRoot, "gradlew.bat").readText()
        assertTrue(gradlew.contains("SPDX-License-Identifier: Apache-2.0"), "gradlew header untouched")
        assertTrue(gradlewBat.contains("SPDX-License-Identifier: Apache-2.0"), "gradlew.bat header untouched")
    }

    @Test
    fun `no play services or firebase dependency is declared`() {
        val catalog = File(repoRoot, "gradle/libs.versions.toml").readText().lowercase()
        assertFalse(catalog.contains("play-services"), "Play Services is forbidden")
        assertFalse(catalog.contains("firebase"), "Firebase is forbidden")
        val manifest = File(mainDir, "AndroidManifest.xml").readText()
        assertTrue(manifest.contains(".LicensesActivity"), "the licenses screen is declared")
        assertTrue(File(resDir, "layout/activity_licenses.xml").isFile)
    }
}
