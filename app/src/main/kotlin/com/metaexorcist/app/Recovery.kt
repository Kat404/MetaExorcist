package com.metaexorcist.app

import android.content.Context

/** Where the names of possibly-interrupted outputs are stored. */
interface PendingRecords {
    fun read(): Set<String>

    fun write(names: Set<String>)
}

/**
 * Keeps a small recovery record while a file is being created or overwritten, so a process death
 * mid-run does not leave an empty, partial or unverified copy with no trace for the next start.
 */
class RecoveryTracker(
    private val records: PendingRecords,
) {
    /** Returns a one-time notice naming any file left unverified by an interrupted run. */
    fun initialNotice(): String? {
        val pending = records.read()
        if (pending.isEmpty()) return null
        records.write(emptySet())
        val list = pending.sorted().joinToString(", ") { "«$it»" }
        return "La aplicación se cerró durante una limpieza anterior: comprueba $list; " +
            "puede estar incompleto o sin limpiar."
    }

    fun markPending(name: String) {
        records.write(records.read() + name)
    }

    fun clear(name: String) {
        records.write(records.read() - name)
    }
}

/** App-private SharedPreferences backing of [PendingRecords]. */
class PreferencesPendingRecords(
    context: Context,
) : PendingRecords {
    private val preferences = context.getSharedPreferences("metaexorcist-recovery", Context.MODE_PRIVATE)

    override fun read(): Set<String> = preferences.getStringSet(KEY, emptySet())?.toSet() ?: emptySet()

    override fun write(names: Set<String>) {
        preferences.edit().putStringSet(KEY, names).apply()
    }

    private companion object {
        const val KEY = "pending"
    }
}
