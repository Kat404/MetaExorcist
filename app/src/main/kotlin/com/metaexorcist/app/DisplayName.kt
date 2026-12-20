package com.metaexorcist.app

/**
 * The name shown for a chosen document: the provider's display name when it is usable, otherwise
 * the last segment of the URI, otherwise [FALLBACK].
 */
object DisplayName {
    const val FALLBACK = "archivo"

    fun resolve(
        providerName: String?,
        lastPathSegment: String?,
    ): String =
        providerName?.takeIf { it.isNotBlank() }
            ?: lastPathSegment?.substringAfterLast('/')?.takeIf { it.isNotBlank() }
            ?: FALLBACK
}
