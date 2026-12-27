package com.metaexorcist.app

import android.os.Bundle
import android.widget.TextView
import androidx.activity.ComponentActivity
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException

/** Shows the third-party components shipped in the APK and their license text. */
class LicensesActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_licenses)
        findViewById<TextView>(R.id.licensesText).text = renderLicenses()
    }

    private fun renderLicenses(): String =
        try {
            val raw =
                resources.openRawResource(R.raw.aboutlibraries).use {
                    it.readBytes().toString(Charsets.UTF_8)
                }
            format(raw)
        } catch (_: IOException) {
            getString(R.string.licenses_load_error)
        } catch (_: JSONException) {
            getString(R.string.licenses_load_error)
        }

    private fun format(raw: String): String {
        val root = JSONObject(raw)
        val licenses = root.getJSONObject("licenses")
        val libraries = root.getJSONArray("libraries")
        val output = StringBuilder(getString(R.string.licenses_intro))
        val used = linkedSetOf<String>()
        for (index in 0 until libraries.length()) {
            val library = libraries.getJSONObject(index)
            val name = library.optString("name", library.optString("uniqueId"))
            val version = library.optString("artifactVersion")
            val ids = licenseIds(library)
            used.addAll(ids)
            output
                .append("\n\n")
                .append(getString(R.string.licenses_component, name, version, ids.joinToString(", ")))
        }
        for (id in used) {
            val content = licenses.optJSONObject(id)?.optString("content").orEmpty().trim()
            output.append("\n\n").append(getString(R.string.licenses_license_heading, id))
            if (content.isNotEmpty()) output.append("\n\n").append(content)
        }
        return output.toString()
    }

    private fun licenseIds(library: JSONObject): List<String> {
        val licenses = library.optJSONArray("licenses") ?: return emptyList()
        return (0 until licenses.length()).map { licenses.getString(it) }
    }
}
