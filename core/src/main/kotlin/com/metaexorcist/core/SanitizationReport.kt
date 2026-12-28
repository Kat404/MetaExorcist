package com.metaexorcist.core

/**
 * What one sanitization pass actually removed, and what it explicitly did not examine or left in
 * place. [removed] only contains items the engine observed in this file; [surviving] states the
 * limits so the report never implies a file is completely clean.
 */
data class SanitizationReport(
    val format: FileFormat,
    val removed: List<String>,
    val surviving: List<String>,
)
