package com.metaexorcist.app

import com.metaexorcist.core.FileFormat
import com.metaexorcist.core.SanitizationReport
import okio.Buffer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * #116: the reveal dialog is built from the engine's report codes, never from a static template.
 */
class ReportTextTest {
    @Test
    fun `details names the file, every removed code and what was not examined`() {
        val text =
            ReportText.details(
                listOf(
                    BatchDetail(
                        name = "foto.jpg",
                        removed = listOf("jpeg.exif", "jpeg.xmp"),
                        surviving = listOf("jpeg.scan_payload", "jpeg.other_segments"),
                    ),
                ),
            )

        assertTrue(text.startsWith(AppText.text("report_file_header", "foto.jpg")), text)
        assertTrue(text.contains(AppText.text("report_removed_jpeg_exif")), text)
        assertTrue(text.contains(AppText.text("report_removed_jpeg_xmp")), text)
        assertTrue(text.contains(AppText.text("report_survives_jpeg_scan_payload")), text)
        assertTrue(text.contains(AppText.text("report_survives_jpeg_other_segments")), text)
    }

    @Test
    fun `an empty removal list says so instead of implying complete cleanliness`() {
        val text =
            ReportText.details(
                listOf(BatchDetail("clip.mp4", emptyList(), listOf("mp4.media_payload", "mp4.sei_gps"))),
            )

        assertTrue(text.contains(AppText.text("report_nothing_removed")), text)
        assertTrue(text.contains(AppText.text("report_survives_mp4_sei_gps")), text)
        assertEquals(AppText.text("report_no_details"), ReportText.details(emptyList()))
    }

    @Test
    fun `BatchSummary only includes cleaned files that carry an engine report`() {
        val report = SanitizationReport(FileFormat.JPEG, listOf("jpeg.exif"), listOf("jpeg.scan_payload"))
        val items =
            listOf(
                BatchItem("a.jpg", CleanResult.Cleaned("ok", report)),
                BatchItem("b.jpg", CleanResult.Failed("bad", domain = true)),
                BatchItem("c.jpg", CleanResult.Cleaned("ok")),
                BatchItem("d.mp4", CleanResult.Skipped("read-only")),
            )

        val details = BatchSummary.details(items)

        assertEquals(
            listOf(BatchDetail("a.jpg", listOf("jpeg.exif"), listOf("jpeg.scan_payload"))),
            details,
        )
    }

    @Test
    fun `an unknown engine code is shown raw instead of dropped`() {
        val text =
            ReportText.details(
                listOf(BatchDetail("x", listOf("future.removed"), listOf("future.survives"))),
            )

        assertTrue(text.contains("future.removed"), text)
        assertTrue(text.contains("future.survives"), text)
    }

    @Test
    fun `CleanFile keeps the engine report in the cleaned result`() {
        val report = SanitizationReport(FileFormat.HEIF, listOf("heic.exif"), listOf("heic.image_items"))

        val result =
            CleanFile(reporting = { _, _ -> report }).run(
                openInput = { Buffer() },
                openOutput = { Buffer() },
            )

        assertEquals(CleanResult.Cleaned(UserMessage.of(FileFormat.HEIF), report), result)
    }
}
