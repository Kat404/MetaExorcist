package com.metaexorcist.app

import com.metaexorcist.core.FileFormat
import com.metaexorcist.core.SanitizationException
import okio.Buffer
import okio.Sink
import okio.Source
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.File
import java.nio.file.Files
import java.nio.file.Path
import java.util.Comparator

/**
 * The copy batch loop, without Android: the existing-name snapshot makes [OutputName.available]
 * number colliding copies, cancellation stops between inputs without a done summary, and the batch
 * summary names outputs that differ from their input.
 */
class CopyBatchTest {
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

    private class FakeCopyGateway(
        private val inputBytes: String,
        private val created: MutableList<String>,
        private val deleted: MutableList<String>,
        private val written: MutableMap<String, String>,
        private val onOpenInput: () -> Unit,
        private val onWrite: () -> Unit,
    ) : CopyGateway {
        override fun mimeType(inputId: String): String = "image/jpeg"

        override fun createOutput(
            mime: String,
            name: String,
        ): String? {
            created += name
            return "content://out/$name"
        }

        override fun openInput(inputId: String): Source {
            onOpenInput()
            return Buffer().writeUtf8(inputBytes)
        }

        override fun writeOutput(
            outputId: String,
            staging: File,
        ): Boolean {
            written[outputId] = staging.readBytes().toString(Charsets.UTF_8)
            onWrite()
            return true
        }

        override fun deleteOutput(outputId: String): Boolean {
            deleted += outputId
            return true
        }

        override fun displayName(outputId: String): String = outputId.substringAfterLast('/')
    }

    private class FakeBatchGateway(
        private val names: Map<String, String>,
        private val inputs: Map<String, String>,
        val created: MutableList<String> = mutableListOf(),
        val deleted: MutableList<String> = mutableListOf(),
        val written: MutableMap<String, String> = mutableMapOf(),
        val displayed: MutableList<String> = mutableListOf(),
        var onDisplayName: (String) -> Unit = {},
        var onOpenInput: (String) -> Unit = {},
        var onWrite: (String) -> Unit = {},
    ) : CopyBatchGateway {
        override fun displayName(inputId: String): String {
            displayed += inputId
            onDisplayName(inputId)
            return names.getValue(inputId)
        }

        override fun gateway(inputId: String): CopyGateway =
            FakeCopyGateway(
                inputBytes = inputs.getValue(inputId),
                created = created,
                deleted = deleted,
                written = written,
                onOpenInput = { onOpenInput(inputId) },
                onWrite = { onWrite(inputId) },
            )
    }

    private val successSanitize: (Source, Sink) -> FileFormat = { input, output ->
        val original = Buffer().also { it.writeAll(input) }.readUtf8()
        if (original == "broken") {
            throw SanitizationException.MalformedFile(IllegalStateException("truncated"))
        }
        val clean = Buffer().writeUtf8("clean-$original")
        output.write(clean, clean.size)
        FileFormat.JPEG
    }

    private fun withTempDir(block: (Path) -> Unit) {
        val dir = Files.createTempDirectory("metaexorcist-copy-batch")
        try {
            block(dir)
        } finally {
            Files.walk(dir).use { paths ->
                paths.sorted(Comparator.reverseOrder()).forEach { Files.deleteIfExists(it) }
            }
        }
    }

    private fun batch(
        dir: Path,
        records: MemoryRecords,
        cancelled: () -> Boolean = { false },
        sanitize: (Source, Sink) -> FileFormat = successSanitize,
    ): CopyBatch {
        val tracker = RecoveryTracker(records)
        return CopyBatch(
            copyFile =
                CopyFile(
                    cleaner = CleanFile(sanitize = sanitize),
                    recovery = tracker,
                    newStagingFile = { Staging.newFile(dir.toFile()) },
                    isCancelled = cancelled,
                ),
            isCancelled = cancelled,
        )
    }

    @Test
    fun `existing and per-batch copies progress the available name without collisions`() {
        withTempDir { dir ->
            val first = "content://in/a"
            val second = "content://in/b"
            val records = MemoryRecords()
            val existing = mutableSetOf("foto-cleaned.jpg")
            val gateway =
                FakeBatchGateway(
                    names = mapOf(first to "foto.jpg", second to "foto.jpg"),
                    inputs = mapOf(first to "original-a", second to "original-b"),
                )

            val summary = batch(dir, records).run(listOf(first, second), existing, gateway)

            assertEquals("Se han limpiado los metadatos de 2 archivos.", summary)
            assertEquals(
                listOf("foto-cleaned-2.jpg", "foto-cleaned-3.jpg"),
                gateway.created,
                "each copy numbers past the folder and earlier copies in the batch",
            )
            assertEquals(
                setOf("foto-cleaned.jpg", "foto-cleaned-2.jpg", "foto-cleaned-3.jpg"),
                existing,
            )
            assertEquals(
                mapOf(
                    "content://out/foto-cleaned-2.jpg" to "clean-original-a",
                    "content://out/foto-cleaned-3.jpg" to "clean-original-b",
                ),
                gateway.written,
            )
            assertTrue(gateway.deleted.isEmpty(), "a successful copy deletes nothing")
            assertTrue(records.entries.isEmpty(), "every recovery record is cleared")
        }
    }

    @Test
    fun `cancellation between inputs stops the loop without publishing Done`() {
        withTempDir { dir ->
            var cancelled = false
            val first = "content://in/a"
            val second = "content://in/b"
            val records = MemoryRecords()
            val existing = mutableSetOf<String>()
            val gateway =
                FakeBatchGateway(
                    names = mapOf(first to "a.jpg", second to "b.jpg"),
                    inputs = mapOf(first to "original-a", second to "original-b"),
                    onWrite = { cancelled = true },
                )

            val summary = batch(dir, records, cancelled = { cancelled }).run(listOf(first, second), existing, gateway)

            assertNull(summary, "a cancelled batch publishes no Done summary")
            assertEquals(listOf(first), gateway.displayed, "the second input is never started")
            assertEquals(listOf("a-cleaned.jpg"), gateway.created)
            assertTrue(records.entries.isEmpty(), "the first item's recovery record is cleared")
        }
    }

    @Test
    fun `a failed copy is named in the summary with its output document`() {
        withTempDir { dir ->
            val first = "content://in/a"
            val second = "content://in/b"
            val records = MemoryRecords()
            val existing = mutableSetOf<String>()
            val gateway =
                FakeBatchGateway(
                    names = mapOf(first to "foto.jpg", second to "foto.jpg"),
                    inputs = mapOf(first to "original-a", second to "broken"),
                )

            val summary = batch(dir, records).run(listOf(first, second), existing, gateway)

            requireNotNull(summary)
            val malformed = UserMessage.of(SanitizationException.MalformedFile(IllegalStateException("x")))
            assertTrue(summary.contains("Se han limpiado 1 de 2 archivos."), summary)
            assertTrue(summary.contains("2. foto.jpg -> foto-cleaned-2.jpg: $malformed"), summary)
            assertEquals(listOf("content://out/foto-cleaned-2.jpg"), gateway.deleted)
            assertFalse(existing.contains("foto-cleaned-2.jpg"), "the failed output is not left as an occupied name")
            assertTrue(existing.contains("foto-cleaned.jpg"), "the successful copy stays in the name snapshot")
        }
    }
}
