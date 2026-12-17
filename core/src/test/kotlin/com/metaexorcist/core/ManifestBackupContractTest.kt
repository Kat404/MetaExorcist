package com.metaexorcist.core

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/**
 * The recovery records in SharedPreferences hold SAF URIs and display names. Auto Backup would upload
 * them to the user's cloud backup or carry them to another device, contradicting the product's
 * "nothing leaves the device" promise. This test pins the manifest decision that stops it.
 */
class ManifestBackupContractTest {
    private val androidNs = "http://schemas.android.com/apk/res/android"
    private val appDir = File("../app/src/main")

    private fun applicationElement() =
        DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }.newDocumentBuilder()
            .parse(File(appDir, "AndroidManifest.xml"))
            .getElementsByTagName("application")
            .item(0) as org.w3c.dom.Element

    @Test
    fun `backup is disabled in the manifest and the extraction rules exclude everything`() {
        val application = applicationElement()

        assertEquals(
            "false",
            application.getAttributeNS(androidNs, "allowBackup"),
            "android:allowBackup must be false so recovery URIs are not uploaded to a cloud backup",
        )
        val extractionRules = application.getAttributeNS(androidNs, "dataExtractionRules")
        val legacyRules = application.getAttributeNS(androidNs, "fullBackupContent")
        assertEquals("@xml/data_extraction_rules", extractionRules)
        assertEquals("@xml/backup_rules", legacyRules)
        for (name in listOf("data_extraction_rules.xml", "backup_rules.xml")) {
            val file = File(appDir, "res/xml/$name")
            assertTrue(file.isFile, "missing backup rules file: ${file.path}")
            val text = file.readText()
            assertTrue(text.contains("<exclude"), "$name must exclude app data")
        }
    }
}
