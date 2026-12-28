package com.metaexorcist.app

/** One cleaned file's record for the tap-to-reveal report. */
data class BatchDetail(
    val name: String,
    val removed: List<String>,
    val surviving: List<String>,
)

/**
 * Turns the engine's report codes into the localized text of the reveal dialog. Every line comes
 * from the [com.metaexorcist.core.SanitizationReport] of that run; an unknown code is shown raw
 * rather than silently dropped.
 */
object ReportText {
    fun details(details: List<BatchDetail>): String {
        if (details.isEmpty()) return AppText.text("report_no_details")
        return details.joinToString("\n\n") { detail ->
            buildString {
                append(AppText.text("report_file_header", detail.name))
                append('\n')
                append(AppText.text("report_removed_header"))
                if (detail.removed.isEmpty()) {
                    append('\n').append(AppText.text("report_item", AppText.text("report_nothing_removed")))
                } else {
                    detail.removed.forEach { code ->
                        append('\n').append(AppText.text("report_item", label(code)))
                    }
                }
                append('\n').append(AppText.text("report_survives_header"))
                detail.surviving.forEach { code ->
                    append('\n').append(AppText.text("report_item", label(code)))
                }
            }
        }
    }

    private fun label(code: String): String =
        removedLabel(code) ?: survivingLabel(code) ?: code

    private fun removedLabel(code: String): String? =
        when (code) {
            "jpeg.exif" -> AppText.text("report_removed_jpeg_exif")
            "jpeg.xmp" -> AppText.text("report_removed_jpeg_xmp")
            "mp4.meta" -> AppText.text("report_removed_mp4_meta")
            "mp4.udta" -> AppText.text("report_removed_mp4_udta")
            "mp4.uuid" -> AppText.text("report_removed_mp4_uuid")
            "mp4.timestamps" -> AppText.text("report_removed_mp4_timestamps")
            "mp4.encoder_name" -> AppText.text("report_removed_mp4_encoder_name")
            "mp4.telemetry_track" -> AppText.text("report_removed_mp4_telemetry_track")
            "mp4.top_level_metadata" -> AppText.text("report_removed_mp4_top_level_metadata")
            "heic.exif" -> AppText.text("report_removed_heic_exif")
            "heic.xmp" -> AppText.text("report_removed_heic_xmp")
            "heic.top_level_metadata" -> AppText.text("report_removed_heic_top_level_metadata")
            else -> null
        }

    private fun survivingLabel(code: String): String? =
        when (code) {
            "jpeg.scan_payload" -> AppText.text("report_survives_jpeg_scan_payload")
            "jpeg.other_segments" -> AppText.text("report_survives_jpeg_other_segments")
            "mp4.media_payload" -> AppText.text("report_survives_mp4_media_payload")
            "mp4.sei_gps" -> AppText.text("report_survives_mp4_sei_gps")
            "mp4.other_boxes" -> AppText.text("report_survives_mp4_other_boxes")
            "heic.image_items" -> AppText.text("report_survives_heic_image_items")
            else -> null
        }
}
