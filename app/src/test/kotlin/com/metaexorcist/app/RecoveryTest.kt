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
        var names: Set<String> = emptySet(),
    ) : PendingRecords {
        override fun read(): Set<String> = names

        override fun write(names: Set<String>) {
            this.names = names
        }
    }

    @Test
    fun `no pending record means no notice`() {
        val tracker = RecoveryTracker(MemoryRecords())

        assertNull(tracker.initialNotice())
    }

    @Test
    fun `a process that died mid-clean leaves a notice naming the file and consumes it once`() {
        val records = MemoryRecords()
        val crashed = RecoveryTracker(records)
        crashed.markPending("foto-cleaned.jpg")
        crashed.markPending("video-cleaned.mp4")

        val restarted = RecoveryTracker(records)
        val notice = requireNotNull(restarted.initialNotice())

        assertTrue(notice.contains("foto-cleaned.jpg") && notice.contains("video-cleaned.mp4"), notice)
        assertTrue(notice.contains("incompleto") || notice.contains("sin limpiar"), notice)
        assertNull(RecoveryTracker(records).initialNotice(), "el aviso se consume una sola vez")
    }

    @Test
    fun `finishing a file clears its pending record`() {
        val records = MemoryRecords()
        val tracker = RecoveryTracker(records)
        tracker.markPending("foto-cleaned.jpg")
        tracker.markPending("video-cleaned.mp4")

        tracker.clear("foto-cleaned.jpg")

        assertEquals(setOf("video-cleaned.mp4"), records.names)
        val notice = requireNotNull(RecoveryTracker(records).initialNotice())
        assertTrue(notice.contains("video-cleaned.mp4"), notice)
        assertFalse(notice.contains("foto-cleaned.jpg"), notice)
    }
}
