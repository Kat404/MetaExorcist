package com.metaexorcist.app

import android.content.Context
import android.content.SharedPreferences

/** Persists the copy-mode confirmation preference in the app's private SharedPreferences. */
class PreferenceConsentSettings(
    context: Context,
) : ConsentSettings {
    private val preferences: SharedPreferences =
        context.getSharedPreferences("metaexorcist-settings", Context.MODE_PRIVATE)

    override fun isSkipConfirmationEnabled(): Boolean = preferences.getBoolean(SKIP_KEY, false)

    override fun setSkipConfirmationEnabled(skip: Boolean) {
        preferences.edit().putBoolean(SKIP_KEY, skip).apply()
    }

    private companion object {
        const val SKIP_KEY = "skip-copy-confirmation"
    }
}
