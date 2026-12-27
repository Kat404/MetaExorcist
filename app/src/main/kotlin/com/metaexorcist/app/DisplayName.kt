package com.metaexorcist.app

/**
 * The name shown for a chosen document: the provider's display name when it is usable, otherwise
 * the last segment of the URI, otherwise the localized fallback string.
 */
object DisplayName {
    fun resolve(
        providerName: String?,
        lastPathSegment: String?,
    ): String =
        providerName?.takeIf { it.isNotBlank() }
            ?: lastPathSegment?.substringAfterLast('/')?.takeIf { it.isNotBlank() }
            ?: AppText.text("display_name_fallback")
}
