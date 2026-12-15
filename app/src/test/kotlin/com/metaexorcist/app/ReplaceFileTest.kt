package com.metaexorcist.app

import com.metaexorcist.core.FileFormat
import com.metaexorcist.core.SanitizationException
import okio.Buffer
import okio.Sink
import okio.Source
import okio.Timeout
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.File
import java.io.IOException
import java.nio.file.Files

/**
 * Replacement pass (A4 + A6): clean into a private temporary, overwrite the chosen document only
 * after the whole clean file exists, and skip a document the provider will not let us write.
 */
class ReplaceFileTest {
    @Test
    fun `success overwrites the destination with clean bytes and removes the temporary`() {
        val dir = Files.createTempDirectory("replace-file-test").toFile()
        lateinit var created: File
        val output = Buffer()
        val input = TrackSource(Buffer().writeUtf8("original"))
        try {
            val result =
                ReplaceFile(
                    sanitize = { _, sink ->
                        sink.write(Buffer().writeUtf8("clean"), 5)
                        FileFormat.ISO_BMFF
                    },
                ).run(
                    newTempFile = { File.createTempFile("metaexorcist-", ".tmp", dir).also { created = it } },
                    openInput = { input },
                    openOutput = { output },
                )

            assertEquals(CleanResult.Cleaned(UserMessage.of(FileFormat.ISO_BMFF)), result)
            assertEquals("clean", output.readUtf8(), "el destino recibe la copia limpia")
            assertFalse(created.exists(), "el temporal se borra al terminar")
            assertTrue(input.closed, "la entrada se cierra")
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `a provider that refuses the write skips the file and leaves the original untouched`() {
        val dir = Files.createTempDirectory("replace-file-test").toFile()
        lateinit var created: File
        try {
            val result =
                ReplaceFile(
                    sanitize = { _, sink ->
                        sink.write(Buffer().writeUtf8("clean"), 5)
                        FileFormat.JPEG
                    },
                ).run(
                    newTempFile = { File.createTempFile("metaexorcist-", ".tmp", dir).also { created = it } },
                    openInput = { Buffer().writeUtf8("original") },
                    openOutput = { throw SecurityException("solo lectura") },
                )

            assertEquals(CleanResult.Skipped(UserMessage.notWritable()), result)
            assertFalse(created.exists(), "el temporal se borra aunque el proveedor niegue la escritura")
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `an output stream that cannot be opened is skipped with a reason`() {
        val dir = Files.createTempDirectory("replace-file-test").toFile()
        try {
            val result =
                ReplaceFile(
                    sanitize = { _, sink ->
                        sink.write(Buffer().writeUtf8("clean"), 5)
                        FileFormat.JPEG
                    },
                ).run(
                    newTempFile = { File.createTempFile("metaexorcist-", ".tmp", dir) },
                    openInput = { Buffer().writeUtf8("original") },
                    openOutput = { null },
                )

            assertEquals(CleanResult.Skipped(UserMessage.notWritable()), result)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `a sanitize failure never opens the original for writing`() {
        val dir = Files.createTempDirectory("replace-file-test").toFile()
        lateinit var created: File
        var openedOutput = false
        val failure = SanitizationException.MalformedFile(IllegalStateException("roto"))
        try {
            val result =
                ReplaceFile(sanitize = { _, _ -> throw failure }).run(
                    newTempFile = { File.createTempFile("metaexorcist-", ".tmp", dir).also { created = it } },
                    openInput = { Buffer().writeUtf8("original") },
                    openOutput = {
                        openedOutput = true
                        Buffer()
                    },
                )

            assertEquals(CleanResult.Failed(UserMessage.of(failure), domain = true), result)
            assertFalse(openedOutput, "si el saneado falla, el original no se abre en escritura")
            assertFalse(created.exists(), "el temporal se borra")
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `a failure while copying to the destination is a read failure`() {
        val dir = Files.createTempDirectory("replace-file-test").toFile()
        try {
            val broken =
                object : Sink {
                    override fun write(
                        source: Buffer,
                        byteCount: Long,
                    ) = throw IOException("disco lleno")

                    override fun flush() = Unit

                    override fun timeout(): Timeout = Timeout.NONE

                    override fun close() = Unit
                }
            val result =
                ReplaceFile(
                    sanitize = { _, sink ->
                        sink.write(Buffer().writeUtf8("clean"), 5)
                        FileFormat.JPEG
                    },
                ).run(
                    newTempFile = { File.createTempFile("metaexorcist-", ".tmp", dir) },
                    openInput = { Buffer().writeUtf8("original") },
                    openOutput = { broken },
                )

            assertEquals(
                CleanResult.Failed(UserMessage.of(SanitizationException.ReadFailed(IOException())), domain = true),
                result,
            )
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `an unexpected bug while opening the destination is logged and generic`() {
        val dir = Files.createTempDirectory("replace-file-test").toFile()
        val logged = mutableListOf<Throwable>()
        val bug = IllegalStateException("bug de plumbing")
        try {
            val result =
                ReplaceFile(
                    sanitize = { _, sink ->
                        sink.write(Buffer().writeUtf8("clean"), 5)
                        FileFormat.JPEG
                    },
                    log = { logged += it },
                ).run(
                    newTempFile = { File.createTempFile("metaexorcist-", ".tmp", dir) },
                    openInput = { Buffer().writeUtf8("original") },
                    openOutput = { throw bug },
                )

            assertEquals(CleanResult.Failed(UserMessage.of(bug), domain = false), result)
            assertEquals(listOf<Throwable>(bug), logged)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `a temporary that cannot be created is a read failure and never reads the input`() {
        var readInput = false
        val result =
            ReplaceFile().run(
                newTempFile = { throw IOException("sin cache") },
                openInput = {
                    readInput = true
                    Buffer().writeUtf8("original")
                },
                openOutput = { Buffer() },
            )

        assertEquals(
            CleanResult.Failed(UserMessage.of(SanitizationException.ReadFailed(IOException())), domain = true),
            result,
        )
        assertFalse(readInput, "si no hay temporal no se lee nada")
    }

    @Test
    fun `a provider sink opens before the temporary source and closes when the source fails`() {
        val dir = Files.createTempDirectory("replace-file-test").toFile()
        lateinit var sink: TrackingSink
        try {
            val result =
                ReplaceFile(
                    sanitize = { _, output ->
                        output.write(Buffer().writeUtf8("clean"), 5)
                        FileFormat.JPEG
                    },
                ).run(
                    newTempFile = { File.createTempFile("metaexorcist-", ".tmp", dir) },
                    openInput = { Buffer().writeUtf8("original") },
                    openOutput = {
                        dir.listFiles()!!.filter { it.name.endsWith(".tmp") }.forEach { it.delete() }
                        TrackingSink().also { sink = it }
                    },
                )

            assertTrue(result is CleanResult.Failed, result.toString())
            assertTrue(sink.closed, "el sink del proveedor se cierra aunque la fuente temporal falle")
        } finally {
            dir.deleteRecursively()
        }
    }

    private class TrackingSink : Sink {
        var closed = false
            private set

        override fun write(
            source: Buffer,
            byteCount: Long,
        ) = Unit

        override fun flush() = Unit

        override fun timeout(): Timeout = Timeout.NONE

        override fun close() {
            closed = true
        }
    }

    private class TrackSource(
        private val delegate: Source,
    ) : Source {
        var closed = false
            private set

        override fun read(
            sink: Buffer,
            byteCount: Long,
        ): Long = delegate.read(sink, byteCount)

        override fun timeout(): Timeout = delegate.timeout()

        override fun close() {
            closed = true
            delegate.close()
        }
    }
}
