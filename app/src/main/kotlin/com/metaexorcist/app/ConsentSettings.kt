package com.metaexorcist.app

/**
 * The user's saved preference to skip the copy-mode confirmation modal (spec S8).
 *
 * The interface is Android-free so the consent policy can be tested on the JVM; the Activity backs
 * it with SharedPreferences.
 */
interface ConsentSettings {
    /** Whether the modal is omitted for copy batches. */
    fun isSkipConfirmationEnabled(): Boolean

    /** Persists the user's choice. */
    fun setSkipConfirmationEnabled(skip: Boolean)
}
