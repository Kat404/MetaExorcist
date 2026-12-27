package com.metaexorcist.app

import android.content.Context
import org.w3c.dom.Element
import java.io.File
import java.util.Locale
import javax.xml.parsers.DocumentBuilderFactory

/** Where the user-facing strings come from: Android resources on a device, XML on the JVM. */
internal interface StringsProvider {
    fun text(
        key: String,
        vararg args: Any,
    ): String
}

/**
 * The one door to every user-facing string.
 *
 * The app sets [AndroidStringsProvider] from `MainViewModel`, so a device uses `values/` or
 * `values-es/` according to the system language. The JVM tests, with no Android resources, fall
 * back to [XmlStrings] which reads the Spanish catalogue from `values-es/strings.xml`, keeping the
 * existing message contracts observable without duplicating the strings in Kotlin.
 */
internal object AppText {
    @Volatile
    var provider: StringsProvider = XmlStrings

    fun text(
        key: String,
        vararg args: Any,
    ): String = provider.text(key, *args)
}

/** Android resources lookup by string name, so callers can stay free of `R.string` ids. */
internal class AndroidStringsProvider(
    private val context: Context,
) : StringsProvider {
    override fun text(
        key: String,
        vararg args: Any,
    ): String {
        val id = context.resources.getIdentifier(key, "string", context.packageName)
        check(id != 0) { "missing string resource: $key" }
        return context.getString(id, *args)
    }
}

/** JVM fallback that parses `values-es/strings.xml`, the same catalogue Android ships in `values-es/`. */
internal object XmlStrings : StringsProvider {
    private val values: Map<String, String> by lazy { loadFile(findSpanishFile()) }

    override fun text(
        key: String,
        vararg args: Any,
    ): String {
        val template = values[key] ?: error("missing string resource: $key")
        return if (args.isEmpty()) template else String.format(Locale.ROOT, template, *args)
    }

    internal fun loadFile(file: File): Map<String, String> {
        val factory = DocumentBuilderFactory.newInstance()
        val document = factory.newDocumentBuilder().parse(file)
        val nodes = document.getElementsByTagName("string")
        val loaded = linkedMapOf<String, String>()
        for (index in 0 until nodes.length) {
            val element = nodes.item(index) as? Element ?: continue
            val name = element.getAttribute("name")
            if (name.isNotEmpty()) loaded[name] = decodeEscapes(element.textContent)
        }
        return loaded
    }

    internal fun findSpanishFile(): File {
        var directory: File? = File(System.getProperty("user.dir") ?: ".").absoluteFile
        while (directory != null) {
            val direct = File(directory, "src/main/res/values-es/strings.xml")
            if (direct.isFile) return direct
            val nested = File(directory, "app/src/main/res/values-es/strings.xml")
            if (nested.isFile) return nested
            directory = directory.parentFile
        }
        error("values-es/strings.xml not found from ${System.getProperty("user.dir")}")
    }

    private fun decodeEscapes(value: String): String =
        value
            .replace("\\n", "\n")
            .replace("\\t", "\t")
            .replace("\\'", "'")
            .replace("\\\"", "\"")
}
