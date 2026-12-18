package com.metaexorcist.app

import com.metaexorcist.core.FileFormat
import com.metaexorcist.core.SanitizationException
import okio.Buffer
import okio.Sink
import okio.Source
import okio.buffer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.File
import java.nio.file.Files
import java.nio.file.Path
import java.util.Comparator

/**
 * The copy-mode transaction, without Android: the engine always writes to staging and only a
 * successful clean is copied to the destination document; failures and cancellation leave the
 * destination deleted (or reported if the provider refuses to delete it).
 */
class CopyFileTest {
    private class MemoryRecords : PendingRecords {
        val entries = mutableMapOf<String, String>()

        override fun all(): Map<String, String> = entries.toMap()

        override fun put(
            id: String,
            name: String,
        ): Boolean {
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

    private class FakeGateway(
        var cancelOnOpen: () -> Unit = {},
        var deleteResult: Boolean = true,
    ) : CopyGateway {
        val deleted = mutableListOf<String>()
        val written = mutableListOf<String>()
        var wrote = false
        var created = false

        override fun mimeType(inputId: String): String = "image/jpeg"

        override fun createOutput(
            mime: String,
            name: String,
        ): String? {
            created = true
            return "content://out/$name"
        }

        override fun openInput(inputId: String): Source {
            cancelOnOpen()
            return Buffer().writeUtf8("original")
        }

        override fun writeOutput(
            outputId: String,
            staging: File,
        ): Boolean {
            wrote = true
            staging.sourceBytes().let(written::add)
            return true
        }

        override fun deleteOutput(outputId: String): Boolean {
            deleted += outputId
            return deleteResult
        }

        override fun displayName(outputId: String): String = outputId.substringAfterLast('/')

        private fun File.sourceBytes(): String = readBytes().toString(Charsets.UTF_8)
    }

    private fun withTempDir(block: (Path) -> Unit) {
        val dir = Files.createTempDirectory("metaexorcist-copy")
        try {
            block(dir)
        } finally {
            Files.walk(dir).use { paths ->
                paths.sorted(Comparator.reverseOrder()).forEach { Files.deleteIfExists(it) }
            }
        }
    }

    private fun transaction(
        dir: Path,
        records: MemoryRecords,
        cancelled: () -> Boolean = { false },
        sanitize: (Source, Sink) -> FileFormat = { input, output ->
            val buffered = output.buffer()
            buffered.writeAll(input)
            buffered.flush()
            FileFormat.JPEG
        },
    ): CopyFile =
        CopyFile(
            cleaner = CleanFile(sanitize = sanitize),
            recovery = RecoveryTracker(records),
            newStagingFile = { Files.createTempFile(dir, "staging-", ".tmp").toFile() },
            isCancelled = cancelled,
        )

    @Test
    fun `a successful clean copies the staged bytes and clears the recovery record`() {
        withTempDir { dir ->
            val records = MemoryRecords()
            val existing = mutableSetOf("foto.jpg")
            val gateway = FakeGateway()

            val outcome =
                transaction(dir, records).run("content://in/foto.jpg", "foto-cleaned.jpg", existing, gateway)

            assertTrue(outcome.result is CleanResult.Cleaned, "${outcome.result}")
            assertTrue(gateway.wrote, "staging bytes must be copied to the document")
            assertEquals("original", gateway.written.single())
            assertTrue(gateway.deleted.isEmpty(), "a success must not delete the output")
            assertTrue(existing.contains("foto-cleaned.jpg"))
            assertTrue(records.entries.isEmpty(), "the recovery record must be cleared on success")
        }
    }

    @Test
    fun `an engine failure after writing to staging deletes the output and never writes it`() {
        withTempDir { dir ->
            val records = MemoryRecords()
            val existing = mutableSetOf("foto.jpg")
            val gateway = FakeGateway()
            val sanitize: (Source, Sink) -> FileFormat = { _, output ->
                output.buffer().writeUtf8("partial")
                throw SanitizationException.MalformedFile(IllegalStateException("truncated"))
            }

            val outcome =
                transaction(dir, records, sanitize = sanitize)
                    .run("content://in/foto.jpg", "foto-cleaned.jpg", existing, gateway)

            assertTrue(outcome.result is CleanResult.Failed)
            assertTrue((outcome.result as CleanResult.Failed).domain, "malformed file is a domain failure")
            assertFalse(gateway.wrote, "a failed clean must never touch the destination document")
            assertEquals(listOf("content://out/foto-cleaned.jpg"), gateway.deleted)
            assertTrue(records.entries.isEmpty())
            assertFalse(existing.contains("foto-cleaned.jpg"))
            assertTrue(dir.toFile().listFiles().orEmpty().isEmpty(), "staging must be deleted")
        }
    }

    @Test
    fun `when the provider refuses to delete the empty output the failure says so and it was never written`() {
        withTempDir { dir ->
            val records = MemoryRecords()
            val existing = mutableSetOf("foto.jpg")
            val gateway = FakeGateway(deleteResult = false)
            val sanitize: (Source, Sink) -> FileFormat = { _, _ ->
                throw SanitizationException.MalformedFile(IllegalStateException("truncated"))
            }

            val outcome =
                transaction(dir, records, sanitize = sanitize)
                    .run("content://in/foto.jpg", "foto-cleaned.jpg", existing, gateway)

            assertTrue(outcome.result is CleanResult.Failed)
            assertFalse(gateway.wrote, "the destination must not look like a cleaned file")
            assertTrue(
                (outcome.result as CleanResult.Failed).message.contains("No se ha podido borrar"),
                outcome.result.message,
            )
        }
    }

    @Test
    fun `cancellation before the copy deletes the output and skips writing it`() {
        withTempDir { dir ->
            var cancelled = false
            val records = MemoryRecords()
            val existing = mutableSetOf("foto.jpg")
            val gateway = FakeGateway(cancelOnOpen = { cancelled = true })

            val outcome =
                transaction(dir, records, cancelled = { cancelled })
                    .run("content://in/foto.jpg", "foto-cleaned.jpg", existing, gateway)

            assertTrue(outcome.result is CleanResult.Failed)
            assertFalse(gateway.wrote, "no provider write may happen after cancellation")
            assertEquals(listOf("content://out/foto-cleaned.jpg"), gateway.deleted)
        }
    }

    @Test
    fun `cancellation before creating a document never calls the provider`() {
        withTempDir { dir ->
            val records = MemoryRecords()
            val existing = mutableSetOf<String>()
            val gateway = FakeGateway()

            val outcome =
                transaction(dir, records, cancelled = { true })
                    .run("content://in/foto.jpg", "foto-cleaned.jpg", existing, gateway)

            assertTrue(outcome.result is CleanResult.Failed)
            assertFalse(gateway.created, "cancelled before create must not create a document")
            assertTrue(gateway.deleted.isEmpty())
        }
    }
}
