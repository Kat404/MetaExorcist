package com.metaexorcist.app

import android.content.Context

/** Durable storage for recovery records, keyed by a document or operation identity. */
interface PendingRecords {
    fun all(): Map<String, String>

    /** Persists one record durably; false means the write was not acknowledged. */
    fun put(
        id: String,
        name: String,
    ): Boolean

    fun remove(id: String)

    fun clear()
}

/**
 * Keeps a recovery record while a file is being created or overwritten, keyed by the document or
 * operation identity so a later pass with the same display name can never clear an older warning.
 * The record is reported on the next start until the user starts new work.
 */
class RecoveryTracker(
    private val records: PendingRecords,
) {
    /** Identities reported by [initialNotice]; only these are acknowledged by [beginWork]. */
    private var reported: Set<String> = emptySet()

    /** Returns a notice naming any file left unverified by an interrupted run, without consuming it. */
    fun initialNotice(): String? =
        synchronized(LOCK) {
            val pending = records.all()
            reported = pending.keys
            if (pending.isEmpty()) {
                null
            } else {
                val list = pending.values.distinct().sorted().joinToString(", ") { "«$it»" }
                "La aplicación se cerró durante una limpieza anterior: comprueba $list; " +
                    "puede estar incompleto o sin limpiar."
            }
        }

    /** Acknowledges only the records this tracker reported; records added later are preserved. */
    fun beginWork() {
        synchronized(LOCK) {
            reported.forEach(records::remove)
            reported = emptySet()
        }
    }

    /** Persists a pending record for [id] with the document [name] durably. */
    fun markPending(
        id: String,
        name: String,
    ): Boolean = synchronized(LOCK) { records.put(id, name) }

    fun clear(id: String) {
        synchronized(LOCK) { records.remove(id) }
    }

    companion object {
        /** Serializes read-modify-write across model instances in this process. */
        private val LOCK = Any()

        /** The failure shown when the recovery record could not be saved, so nothing was changed. */
        fun recordFailure(): CleanResult.Failed =
            CleanResult.Failed(
                "No se ha podido guardar el registro de recuperación, así que no se ha limpiado nada.",
                domain = true,
            )
    }
}

/** App-private SharedPreferences backing of [PendingRecords], one key per identity. */
class PreferencesPendingRecords(
    context: Context,
) : PendingRecords {
    private val preferences = context.getSharedPreferences("metaexorcist-recovery", Context.MODE_PRIVATE)

    override fun all(): Map<String, String> =
        preferences.all
            .mapNotNull { (key, value) ->
                if (key.startsWith(PREFIX) && value is String) key.removePrefix(PREFIX) to value else null
            }.toMap()

    override fun put(
        id: String,
        name: String,
    ): Boolean = preferences.edit().putString(PREFIX + id, name).commit()

    override fun remove(id: String) {
        preferences.edit().remove(PREFIX + id).commit()
    }

    override fun clear() {
        val editor = preferences.edit()
        preferences.all.keys.filter { it.startsWith(PREFIX) }.forEach(editor::remove)
        editor.commit()
    }

    private companion object {
        const val PREFIX = "pending:"
    }
}
