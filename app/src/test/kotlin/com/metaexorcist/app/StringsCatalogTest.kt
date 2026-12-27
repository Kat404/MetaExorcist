package com.metaexorcist.app

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.File

/**
 * The strings live in `values/strings.xml` and `values-es/strings.xml`, not in Kotlin. This test
 * keeps both catalogues complete and catches a user-facing literal that slips back into the source.
 */
class StringsCatalogTest {
    private val resDir: File = requireNotNull(requireNotNull(XmlStrings.findSpanishFile().parentFile).parentFile)
    private val mainDir: File = requireNotNull(resDir.parentFile)
    private val english = XmlStrings.loadFile(File(resDir, "values/strings.xml"))
    private val spanish = XmlStrings.loadFile(File(resDir, "values-es/strings.xml"))

    @Test
    fun `both catalogues carry the same non-blank keys`() {
        assertEquals(english.keys, spanish.keys)
        assertTrue(english.values.all { it.isNotBlank() }, "English strings must not be blank")
        assertTrue(spanish.values.all { it.isNotBlank() }, "Spanish strings must not be blank")
        assertTrue(
            english.keys.containsAll(
                listOf("app_name", "prompt", "confirm_copy", "confirm_replace", "summary_no_files"),
            ),
        )
    }

    @Test
    fun `every string key referenced from Kotlin or layouts exists in both catalogues`() {
        val kotlinText = kotlinSources().joinToString("\n") { it.readText() }
        val layoutText = File(resDir, "layout").listFiles().orEmpty().joinToString("\n") { it.readText() }
        val keys =
            Regex("""AppText\.text\(\s*"([a-z0-9_]+)""")
                .findAll(kotlinText)
                .map { it.groupValues[1] }
                .toSet() +
                Regex("""R\.string\.([a-z0-9_]+)""").findAll(kotlinText).map { it.groupValues[1] }.toSet() +
                Regex("""@string/([a-z0-9_]+)""").findAll(layoutText).map { it.groupValues[1] }.toSet()

        assertTrue(keys.isNotEmpty(), "the scan must find at least one string reference")
        assertEquals(emptySet<String>(), keys - english.keys, "missing from values/strings.xml")
        assertEquals(emptySet<String>(), keys - spanish.keys, "missing from values-es/strings.xml")
    }

    @Test
    fun `no user facing string literal remains in Kotlin`() {
        val source = kotlinSources().joinToString("\n") { it.readText() }
        val forbidden =
            listOf(
                "\"Se ",
                "\"No se ",
                "\"El formato",
                "\"Este archivo",
                "\"Algo ha fallado",
                "\"La aplicación",
                "\"Copia limpia",
                "\"Reemplazar el original",
                "\"Elegir archivos",
                "\"Ajustes:",
                "\"¿Limpiar",
                "\"Limpiando",
                "\"archivo\"",
                "\"Clean copy",
                "\"Choose files",
                "\"Cleaned metadata",
                "\"The metadata will",
                "\"No file was selected",
                "\"The format ",
                "\"This file ",
                "\"Something failed",
                "\"The file provider",
                "\"The photo metadata",
                "\"The app closed",
                "\"The recovery record",
                "\"The output file",
            )
        for (literal in forbidden) {
            assertFalse(source.contains(literal), "user-facing literal remains in Kotlin: $literal")
        }
    }

    @Test
    fun `the apk declares icon theme and localized label`() {
        val manifest = File(mainDir, "AndroidManifest.xml").readText()
        assertTrue(manifest.contains("android:icon=\"@mipmap/ic_launcher\""))
        assertTrue(manifest.contains("android:roundIcon=\"@mipmap/ic_launcher_round\""))
        assertTrue(manifest.contains("android:label=\"@string/app_name\""))
        assertTrue(manifest.contains("android:theme=\"@style/Theme.MetaExorcist\""))
        val adaptive = File(resDir, "mipmap-anydpi-v26/ic_launcher.xml").readText()
        assertTrue(adaptive.contains("<monochrome"), "adaptive icon needs its monochrome layer")
        assertTrue(File(resDir, "layout/activity_main.xml").isFile)
        assertTrue(File(resDir, "layout/view_batch_report.xml").isFile)
        assertTrue(File(resDir, "values/themes.xml").isFile)
    }

    private fun kotlinSources(): List<File> =
        File(mainDir, "kotlin").walkTopDown().filter { it.isFile && it.extension == "kt" }.toList()
}
