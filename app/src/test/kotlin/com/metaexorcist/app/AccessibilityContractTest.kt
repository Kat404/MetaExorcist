package com.metaexorcist.app

import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.File

/**
 * Structural accessibility contract for #115: every interactive control is at least 48dp, every
 * control has a TalkBack label, the batch report is announced, and the screen scrolls so 200% font
 * scale cannot clip the controls.
 */
class AccessibilityContractTest {
    private val resDir: File = requireNotNull(requireNotNull(XmlStrings.findSpanishFile().parentFile).parentFile)
    private val mainDir: File = requireNotNull(resDir.parentFile)
    private val mainLayout = File(resDir, "layout/activity_main.xml").readText()
    private val reportLayout = File(resDir, "layout/view_batch_report.xml").readText()
    private val activity = File(mainDir, "kotlin/com/metaexorcist/app/MainActivity.kt").readText()

    @Test
    fun `interactive controls enforce 48dp touch targets`() {
        for (id in listOf("modeCopy", "modeReplace", "chooseFiles", "skipConfirmation")) {
            val block = elementBlock(mainLayout, id)
            assertTrue(block.contains("android:minHeight=\"48dp\""), "$id must have minHeight 48dp")
            assertTrue(block.contains("android:minWidth=\"48dp\""), "$id must have minWidth 48dp")
        }
    }

    @Test
    fun `every control has a TalkBack label and the report is announced`() {
        for (id in listOf("modeCopy", "modeReplace", "chooseFiles", "skipConfirmation")) {
            val block = elementBlock(mainLayout, id)
            assertTrue(
                block.contains("android:text=\"@string/") || block.contains("android:contentDescription=\"@string/"),
                "$id needs a TalkBack label",
            )
        }
        val progress = elementBlock(mainLayout, "progress")
        assertTrue(progress.contains("android:contentDescription=\"@string/"), "progress needs a label")
        assertTrue(
            reportLayout.contains("android:accessibilityLiveRegion=\"polite\""),
            "the batch report must be announced",
        )
        for (button in listOf("BUTTON_POSITIVE", "BUTTON_NEGATIVE")) {
            assertTrue(activity.contains(button), "dialog button $button must be handled")
        }
        assertTrue(activity.contains("applyTouchTarget"), "dialog buttons need the 48dp touch target")
    }

    @Test
    fun `the screen scrolls and controls wrap at large font scale`() {
        assertTrue(mainLayout.trimStart().contains("<ScrollView"), "activity_main must scroll")
        for (id in listOf("modeCopy", "modeReplace", "skipConfirmation")) {
            val block = elementBlock(mainLayout, id)
            assertTrue(block.contains("android:layout_width=\"match_parent\""), "$id must wrap instead of clip")
        }
        assertTrue(reportLayout.trimStart().contains("<TextView"), "the report must be a TextView in the parent scroll")
        assertTrue(reportLayout.contains("android:layout_height=\"wrap_content\""), "report height must wrap")
    }

    private fun elementBlock(
        xml: String,
        id: String,
    ): String {
        val marker = "android:id=\"@+id/$id\""
        val at = xml.indexOf(marker)
        assertTrue(at >= 0, "missing element $id")
        val start = xml.lastIndexOf('<', at)
        val end = xml.indexOf('>', at)
        return xml.substring(start, end)
    }
}
