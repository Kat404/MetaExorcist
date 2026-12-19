package com.metaexorcist.app

import com.metaexorcist.core.FileFormat
import okio.Buffer
import okio.Sink
import okio.Source
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.nio.file.Files
import java.nio.file.Path
import java.util.Comparator

/**
 * The replacement batch loop, without Android: each chosen document is overwritten through
 * [ReplaceFile] while a recovery record is held only for the write in flight, a record that cannot
 * be saved skips the file, and cancellation stops the loop without reporting a done summary.
 */
class ReplaceBatchTest {
    private class MemoryRecords(
        val entries: MutableMap<String, String> = mutableMapOf(),
        var failWrites: Boolean = false,
    ) : PendingRecords {
        val puts = mutableListOf<Pair<String, String>>()
        val removed = mutableListOf<String>()

        override fun all(): Map<String, String> = entries.toMap()

        override fun put(
            id: String,
            name: String,
        ): Boolean {
            if (failWrites) return false
            entries[id] = name
            puts += id to name
            return true
        }

        override fun remove(id: String) {
            entries.remove(id)
            removed += id
        }

        override fun clear() {
            entries.clear()
        }
    }

    private class FakeGateway(
        private val names: Map<String, String>,
        private val inputs: Map<String, String> = emptyMap(),
        var onDisplayName: (String) -> Unit = {},
        var onOpenOutput: (String) -> Unit = {},
    ) : ReplaceGateway {
        val displayed = mutableListOf<String>()
        val openedInputs = mutableListOf<String>()
        val openedOutputs = mutableListOf<String>()
        val outputs = mutableMapOf<String, Buffer>()

        override fun displayName(inputId: String): String {
            displayed += inputId
            onDisplayName(inputId)
            return names.getValue(inputId)
        }

        override fun openInput(inputId: String): Source {
            openedInputs += inputId
            return Buffer().writeUtf8(inputs.getValue(inputId))
        }

        override fun openOutput(inputId: String): Sink {
            openedOutputs += inputId
            onOpenOutput(inputId)
            return Buffer().also { outputs[inputId] = it }
        }
    }

    private val successfulSanitize: (Source, Sink) -> FileFormat = { input, output ->
        val original = Buffer().also { it.writeAll(input) }.readUtf8()
        val clean = Buffer().writeUtf8("clean-$original")
        output.write(clean, clean.size)
        FileFormat.JPEG
    }

    private fun withTempDir(block: (Path) -> Unit) {
        val dir = Files.createTempDirectory("metaexorcist-replace-batch")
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
        sanitize: (Source, Sink) -> FileFormat = successfulSanitize,
        cancelled: () -> Boolean = { false },
    ): ReplaceBatch =
        ReplaceBatch(
            replacer = ReplaceFile(sanitize = sanitize),
            recovery = RecoveryTracker(records),
            newStagingFile = { Staging.newFile(dir.toFile()) },
            isCancelled = cancelled,
        )

    @Test
    fun `a recovery record that cannot be saved fails the item without touching the file`() {
        withTempDir { dir ->
            val id = "content://in/a.jpg"
            val records = MemoryRecords(failWrites = true)
            val gateway = FakeGateway(names = mapOf(id to "foto.jpg"), inputs = mapOf(id to "original"))

            val summary = batch(dir, records).run(listOf(id), gateway)

            assertTrue(summary != null, "the batch reports the failed item")
            assertTrue(summary!!.contains(RecoveryTracker.recordFailure().message), summary)
            assertEquals(listOf(id), gateway.displayed, "the item is named before the record write")
            assertTrue(gateway.openedInputs.isEmpty(), "without a recovery record the input must not be read")
            assertTrue(gateway.openedOutputs.isEmpty(), "the original must not be opened for writing")
            assertTrue(records.entries.isEmpty(), "a failed durable write leaves no record behind")
        }
    }

    @Test
    fun `cancellation before the batch publishes nothing and still acknowledges the old notice`() {
        withTempDir { dir ->
            val records = MemoryRecords(entries = mutableMapOf("old" to "viejo.jpg"))
            val tracker = RecoveryTracker(records)
            requireNotNull(tracker.initialNotice())
            val id = "content://in/a.jpg"
            val gateway = FakeGateway(names = mapOf(id to "foto.jpg"))

            val summary =
                ReplaceBatch(
                    replacer = ReplaceFile(sanitize = successfulSanitize),
                    recovery = tracker,
                    newStagingFile = { Staging.newFile(dir.toFile()) },
                    isCancelled = { true },
                ).run(listOf(id), gateway)

            assertNull(summary, "a cancelled batch publishes no Done summary")
            assertTrue(gateway.displayed.isEmpty(), "no item starts after cancellation")
            assertTrue(records.entries.isEmpty(), "beginWork forgets only the notice that was reported")
        }
    }

    @Test
    fun `cancellation between items stops before the next and publishes nothing`() {
        withTempDir { dir ->
            var cancelled = false
            val first = "content://in/a.jpg"
            val second = "content://in/b.jpg"
            val records = MemoryRecords()
            val gateway =
                FakeGateway(
                    names = mapOf(first to "a.jpg", second to "b.jpg"),
                    inputs = mapOf(first to "original-a", second to "original-b"),
                    onOpenOutput = { cancelled = true },
                )

            val summary = batch(dir, records, cancelled = { cancelled }).run(listOf(first, second), gateway)

            assertNull(summary, "a cancelled batch publishes no Done summary")
            assertEquals(listOf(first), gateway.displayed, "the second item is never started")
            assertEquals(listOf(first), gateway.openedOutputs)
            assertTrue(records.entries.isEmpty(), "every started record is cleared")
        }
    }

    @Test
    fun `cancellation after marking pending clears the record and breaks before replacing`() {
        withTempDir { dir ->
            var cancelled = false
            val id = "content://in/a.jpg"
            val records = MemoryRecords()
            val gateway =
                FakeGateway(
                    names = mapOf(id to "foto.jpg"),
                    inputs = mapOf(id to "original"),
                    onDisplayName = { cancelled = true },
                )

            val summary = batch(dir, records, cancelled = { cancelled }).run(listOf(id), gateway)

            assertNull(summary)
            assertTrue(gateway.openedInputs.isEmpty(), "cancelled before the replacer opens the input")
            assertTrue(gateway.openedOutputs.isEmpty(), "and before it opens the original for writing")
            assertTrue(records.entries.isEmpty(), "the pending record added for this item is cleared")
            assertEquals(listOf(id), records.removed)
        }
    }

    @Test
    fun `successful replacement accumulates the batch and clears every recovery record`() {
        withTempDir { dir ->
            val first = "content://in/a.jpg"
            val second = "content://in/b.jpg"
            val names = mapOf(first to "a.jpg", second to "b.jpg")
            val inputs = mapOf(first to "original-a", second to "original-b")
            val records = MemoryRecords()
            val gateway = FakeGateway(names = names, inputs = inputs)

            val summary = batch(dir, records).run(listOf(first, second), gateway)

            assertEquals("Se han limpiado los metadatos de 2 archivos.", summary)
            assertEquals(listOf(first, second), gateway.displayed)
            assertEquals(listOf(first, second), records.puts.map { it.first })
            assertEquals(listOf("a.jpg", "b.jpg"), records.puts.map { it.second })
            assertEquals(listOf(first, second), records.removed, "each record is cleared once its item ends")
            assertTrue(records.entries.isEmpty())
            assertEquals("clean-original-a", gateway.outputs.getValue(first).readUtf8())
            assertEquals("clean-original-b", gateway.outputs.getValue(second).readUtf8())
            assertTrue(dir.toFile().listFiles().orEmpty().isEmpty(), "no staging file survives the batch")
        }
    }
}
