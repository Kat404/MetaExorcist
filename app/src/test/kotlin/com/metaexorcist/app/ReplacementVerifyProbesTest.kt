package com.metaexorcist.app

import com.metaexorcist.core.FileFormat
import com.metaexorcist.core.SanitizationException
import okio.Buffer
import okio.buffer
import okio.sink
import okio.source
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.nio.file.Files

/** Independent verifier probes for A4 + A6 (S1-S6). */
class ReplacementVerifyProbesTest {
    private class FakeSettings(
        var skip: Boolean,
    ) : ConsentSettings {
        override fun isSkipConfirmationEnabled(): Boolean = skip

        override fun setSkipConfirmationEnabled(skip: Boolean) {
            this.skip = skip
        }
    }

    @Test
    fun `S2 S5 replacement overwrites the same real file with clean bytes and deletes the temp`() {
        val dir = Files.createTempDirectory("verify-replace").toFile()
        val cache = File(dir, "cache").apply { mkdir() }
        val dest = File(dir, "foto.jpg").apply { writeBytes("ORIGINAL-BYTES".toByteArray()) }
        val pathBefore = dest.canonicalPath
        lateinit var created: File
        try {
            val result =
                ReplaceFile(
                    sanitize = { input, sink ->
                        assertEquals("ORIGINAL-BYTES", input.buffer().readUtf8())
                        sink.write(Buffer().writeUtf8("CLEAN-BYTES"), 11)
                        FileFormat.JPEG
                    },
                ).run(
                    newTempFile = { File.createTempFile("metaexorcist-", ".tmp", cache).also { created = it } },
                    openInput = { dest.source() },
                    openOutput = { dest.sink() },
                )

            assertEquals(CleanResult.Cleaned(UserMessage.of(FileFormat.JPEG)), result)
            assertEquals(pathBefore, dest.canonicalPath, "same name and place")
            assertEquals("CLEAN-BYTES", dest.readText(), "destination holds clean bytes")
            assertFalse(created.exists(), "temp deleted on success")
            assertTrue(created.parentFile == cache, "temp lives in the private cacheDir passed by callers")
            assertEquals(listOf("cache", "foto.jpg"), dir.list()!!.sorted(), "no leftover temporary")
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `S6 sanitize failure after writing part of temp leaves original untouched and deletes temp`() {
        val dir = Files.createTempDirectory("verify-replace").toFile()
        val cache = File(dir, "cache").apply { mkdir() }
        val dest = File(dir, "video.mp4").apply { writeBytes("ORIGINAL".toByteArray()) }
        lateinit var created: File
        var openedOutput = false
        try {
            val result =
                ReplaceFile(
                    sanitize = { _, sink ->
                        sink.write(Buffer().writeUtf8("PARTIAL-GARBAGE"), 15)
                        throw SanitizationException.MalformedFile(IllegalStateException("corrupt"))
                    },
                ).run(
                    newTempFile = { File.createTempFile("metaexorcist-", ".tmp", cache).also { created = it } },
                    openInput = { dest.source() },
                    openOutput = {
                        openedOutput = true
                        dest.sink()
                    },
                )

            assertTrue(result is CleanResult.Failed && result.domain)
            assertFalse(openedOutput, "original never opened for writing")
            assertEquals("ORIGINAL", dest.readText(), "original byte-identical")
            assertFalse(created.exists(), "temp deleted after sanitize failure")
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `S11 provider write denials all skip and leave the real original byte-identical`() {
        val dir = Files.createTempDirectory("verify-replace").toFile()
        val cache = File(dir, "cache").apply { mkdir() }
        val denials: List<() -> Unit> =
            listOf(
                { deny(FileNotFoundException("read-only provider")) },
                { deny(SecurityException("denied")) },
                { deny(IllegalArgumentException("mode not supported")) },
            )
        try {
            for ((index, denial) in denials.withIndex()) {
                val dest = File(dir, "foto$index.jpg").apply { writeBytes("ORIGINAL-$index".toByteArray()) }
                val before = dest.readBytes()
                lateinit var created: File
                val result =
                    ReplaceFile(
                        sanitize = { _, sink ->
                            sink.write(Buffer().writeUtf8("clean"), 5)
                            FileFormat.JPEG
                        },
                    ).run(
                        newTempFile = { File.createTempFile("metaexorcist-", ".tmp", cache).also { created = it } },
                        openInput = { dest.source() },
                        openOutput = {
                            denial()
                            dest.sink()
                        },
                    )

                assertEquals(CleanResult.Skipped(UserMessage.notWritable()), result, "denial $index is Skipped")
                assertTrue(before.contentEquals(dest.readBytes()), "original untouched for denial $index")
                assertFalse(created.exists(), "temp deleted for denial $index")
            }
            val nullDest = File(dir, "foto-null.jpg").apply { writeBytes("ORIGINAL-NULL".toByteArray()) }
            val beforeNull = nullDest.readBytes()
            val nullResult =
                ReplaceFile(
                    sanitize = { _, sink ->
                        sink.write(Buffer().writeUtf8("clean"), 5)
                        FileFormat.JPEG
                    },
                ).run(
                    newTempFile = { File.createTempFile("metaexorcist-", ".tmp", cache) },
                    openInput = { nullDest.source() },
                    openOutput = { null },
                )
            assertEquals(CleanResult.Skipped(UserMessage.notWritable()), nullResult, "null stream is Skipped")
            assertTrue(beforeNull.contentEquals(nullDest.readBytes()), "original untouched for null stream")
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `S11 batch continues after a skipped file and summary names it with its reason`() {
        val dir = Files.createTempDirectory("verify-replace").toFile()
        val cache = File(dir, "cache").apply { mkdir() }
        val readOnly = File(dir, "solo-lectura.jpg").apply { writeBytes("READONLY".toByteArray()) }
        val writable = File(dir, "foto.jpg").apply { writeBytes("ORIGINAL".toByteArray()) }
        try {
            val uris = listOf(readOnly, writable)
            val items = mutableListOf<BatchItem>()
            for (file in uris) {
                val result =
                    ReplaceFile(
                        sanitize = { input, sink ->
                            val bytes = input.buffer().readByteArray()
                            sink.write(Buffer().write(bytes), bytes.size.toLong())
                            FileFormat.JPEG
                        },
                    ).run(
                        newTempFile = { File.createTempFile("metaexorcist-", ".tmp", cache) },
                        openInput = { file.source() },
                        openOutput = {
                            if (file == readOnly) throw SecurityException("read-only") else file.sink()
                        },
                    )
                items += BatchItem(file.name, result)
            }
            assertEquals(CleanResult.Skipped(UserMessage.notWritable()), items[0].result)
            assertTrue(items[1].result is CleanResult.Cleaned)
            assertEquals("READONLY", readOnly.readText(), "skipped file unchanged")
            assertEquals("ORIGINAL", writable.readText(), "second file still processed after first skipped")
            val summary = BatchSummary.of(items)
            assertTrue(summary.contains("1 de 2"), summary)
            assertTrue(summary.contains("solo-lectura.jpg"), summary)
            assertTrue(summary.contains(UserMessage.notWritable()), summary)
            assertFalse(summary.contains("Exception"), summary)
            assertTrue(cache.list()!!.isEmpty(), "no temp left after mixed batch")
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `S6 temp is deleted on an unexpected open bug and on a mid-copy write failure`() {
        val dir = Files.createTempDirectory("verify-replace").toFile()
        val cache = File(dir, "cache").apply { mkdir() }
        try {
            lateinit var created: File
            val b1 =
                ReplaceFile(
                    sanitize = { _, sink ->
                        sink.write(Buffer().writeUtf8("clean"), 5)
                        FileFormat.JPEG
                    },
                ).run(
                    newTempFile = { File.createTempFile("metaexorcist-", ".tmp", cache).also { created = it } },
                    openInput = { Buffer().writeUtf8("orig") },
                    openOutput = { throw IllegalStateException("plumbing bug") },
                )
            assertTrue(b1 is CleanResult.Failed && !b1.domain)
            assertFalse(created.exists(), "temp deleted on unexpected open bug")

            lateinit var created2: File
            val broken =
                object : okio.Sink {
                    override fun write(
                        source: Buffer,
                        byteCount: Long,
                    ): Unit = throw IOException("disk full")

                    override fun flush() = Unit

                    override fun timeout(): okio.Timeout = okio.Timeout.NONE

                    override fun close() = Unit
                }
            val b2 =
                ReplaceFile(
                    sanitize = { _, sink ->
                        sink.write(Buffer().writeUtf8("clean"), 5)
                        FileFormat.JPEG
                    },
                ).run(
                    newTempFile = { File.createTempFile("metaexorcist-", ".tmp", cache).also { created2 = it } },
                    openInput = { Buffer().writeUtf8("orig") },
                    openOutput = { broken },
                )
            assertTrue(b2 is CleanResult.Failed && b2.domain)
            assertFalse(created2.exists(), "temp deleted on mid-copy failure")
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `S3 S9 replacement modal wording for 1 and N and skip never bypasses it`() {
        for (skip in listOf(true, false)) {
            for (ids in listOf(listOf("a"), listOf("a", "b", "c"))) {
                val flow = BatchFlow(FakeSettings(skip), SaveMode.REPLACEMENT)
                val step = flow.picked(ids)
                assertTrue(step is BatchStep.AskConfirmation, "skip=$skip must still ask in replacement")
                val message = (step as BatchStep.AskConfirmation).message
                assertTrue(message.contains("reemplazará"), message)
                assertTrue(message.contains("no se puede deshacer"), message)
                assertFalse(message.contains("no se modifican"), message)
                assertFalse(message.contains("copia limpia"), message)
                val count = if (ids.size == 1) "1 archivo" else "${ids.size} archivos"
                assertTrue(message.contains(count), message)
            }
        }
        val copyMessage =
            (BatchFlow(FakeSettings(false), SaveMode.COPY).picked(listOf("a")) as BatchStep.AskConfirmation).message
        assertEquals(
            "Se quitarán los metadatos de 1 archivo y se guardará una copia limpia de cada uno. " +
                "Los originales no se modifican.",
            copyMessage,
            "copy wording unchanged from baseline",
        )
    }

    @Test
    fun `S4 S10 flow carries only picked ids and replacement never asks for a folder`() {
        assertFalse(SaveMode.REPLACEMENT.asksForFolder)
        assertTrue(SaveMode.COPY.asksForFolder)
        val flow = BatchFlow(FakeSettings(true), SaveMode.REPLACEMENT)
        val ids = listOf("content://p/a", "content://p/b")
        val step = flow.picked(ids)
        assertTrue(step is BatchStep.AskConfirmation)
        assertEquals(BatchStep.ChooseDestination(ids), flow.accepted())
        assertEquals(ids, flow.destinationChosen(), "exactly the picked ids, in order, nothing else")
        assertTrue(flow.destinationChosen().isEmpty())

        val cancelledFlow = BatchFlow(FakeSettings(true), SaveMode.REPLACEMENT)
        cancelledFlow.picked(ids)
        assertEquals(BatchStep.Idle, cancelledFlow.cancelled())
        assertEquals(BatchStep.Idle, cancelledFlow.accepted())
        assertTrue(cancelledFlow.destinationChosen().isEmpty())
    }

    @Test
    fun `S2 S5 no fallback copy is produced when replacement is skipped`() {
        val dir = Files.createTempDirectory("verify-replace").toFile()
        val cache = File(dir, "cache").apply { mkdir() }
        val dest = File(dir, "foto.jpg").apply { writeBytes("ORIGINAL".toByteArray()) }
        try {
            val result =
                ReplaceFile(
                    sanitize = { _, sink ->
                        sink.write(Buffer().writeUtf8("CLEAN"), 5)
                        FileFormat.JPEG
                    },
                ).run(
                    newTempFile = { File.createTempFile("metaexorcist-", ".tmp", cache) },
                    openInput = { dest.source() },
                    openOutput = { throw SecurityException("read-only") },
                )
            assertEquals(CleanResult.Skipped(UserMessage.notWritable()), result)
            assertEquals(listOf("cache", "foto.jpg"), dir.list()!!.sorted(), "no -cleaned copy created")
            assertEquals("ORIGINAL", dest.readText())
        } finally {
            dir.deleteRecursively()
        }
    }
}

private fun deny(failure: Throwable): Nothing = throw failure
