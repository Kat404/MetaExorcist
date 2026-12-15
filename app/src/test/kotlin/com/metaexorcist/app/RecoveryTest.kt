package com.metaexorcist.app

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * The recovery record left when the process dies mid-cleaning: a file the app created or opened
 * for writing may be empty, partial or unverified, and the next start has to say which one it was.
 */
class RecoveryTest {
    private class MemoryRecords(
        var entries: MutableMap<String, String> = mutableMapOf(),
        var failWrites: Boolean = false,
    ) : PendingRecords {
        override fun all(): Map<String, String> = entries.toMap()

        override fun put(
            id: String,
            name: String,
        ): Boolean {
            if (failWrites) return false
            entries[id] = name
            return true
        }

        override fun remove(id: String) {
            entries.remove(id)
        }

        override fun clear() {
            entries.clear()
        }
    }

    @Test
    fun `no pending record means no notice`() {
        val tracker = RecoveryTracker(MemoryRecords())

        assertNull(tracker.initialNotice())
    }

    @Test
    fun `a notice names every pending file and does not consume them before the user starts work`() {
        val records = MemoryRecords()
        val crashed = RecoveryTracker(records)
        assertTrue(crashed.markPending("id-foto", "foto-cleaned.jpg"))
        assertTrue(crashed.markPending("id-video", "video-cleaned.mp4"))

        val restarted = RecoveryTracker(records)
        val notice = requireNotNull(restarted.initialNotice())

        assertTrue(notice.contains("foto-cleaned.jpg") && notice.contains("video-cleaned.mp4"), notice)
        assertTrue(notice.contains("incompleto") || notice.contains("sin limpiar"), notice)
        assertTrue(requireNotNull(RecoveryTracker(records).initialNotice()).isNotBlank(), "no se consume al construir")
        restarted.beginWork()
        assertNull(RecoveryTracker(records).initialNotice(), "al empezar trabajo nuevo se olvida lo avisado")
    }

    @Test
    fun `clearing by identity keeps another document with the same display name`() {
        val records = MemoryRecords()
        val tracker = RecoveryTracker(records)
        tracker.markPending("id-a", "foto.jpg")
        tracker.markPending("id-b", "foto.jpg")

        tracker.clear("id-a")

        assertEquals(mapOf("id-b" to "foto.jpg"), records.entries)
        val notice = requireNotNull(RecoveryTracker(records).initialNotice())
        assertTrue(notice.contains("foto.jpg"), notice)
    }

    @Test
    fun `beginWork clears only the identities the notice actually reported`() {
        val records = MemoryRecords()
        val tracker = RecoveryTracker(records)
        tracker.markPending("id-old", "viejo.jpg")
        requireNotNull(tracker.initialNotice())
        tracker.markPending("id-new", "nuevo.jpg")

        tracker.beginWork()

        assertEquals(mapOf("id-new" to "nuevo.jpg"), records.entries)
    }

    @Test
    fun `a failed durable write is reported so cleaning does not proceed without a record`() {
        val tracker = RecoveryTracker(MemoryRecords(failWrites = true))

        assertFalse(tracker.markPending("id", "foto.jpg"))
        assertTrue(tracker.initialNotice() == null)
    }
}
