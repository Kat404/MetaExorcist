package com.metaexorcist.data.iso

/**
 * What one engine pass actually changed, and what it explicitly did not examine.
 *
 * Codes are stable machine keys the app maps to localized text; they are only recorded when the
 * corresponding structure was really present and removed, never from a static list.
 */
data class SanitizationRecord(
    val clean: Boolean,
    val removed: List<String>,
    val notExamined: List<String>,
)
