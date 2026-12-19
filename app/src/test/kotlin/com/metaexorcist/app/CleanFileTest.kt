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
import java.io.IOException

/**
 * One cleaning pass, without Android: the streams are whatever the caller opens, and the outcome is
 * the message the screen shows. What needs a phone is the SAF plumbing; the result mapping, the
 * stream closing and the logging of our own bugs are verified here, on the JVM.
 */
class CleanFileTest {
    @Test
    fun `success says what was cleaned and closes both streams`() {
        val source = ClosingSource(Buffer().writeUtf8("original"))
        val sink = ClosingSink(Buffer())
        val logged = mutableListOf<Throwable>()

        val result =
            CleanFile(sanitize = { _, _ -> FileFormat.ISO_BMFF }, log = { logged += it })
                .run(openInput = { source }, openOutput = { sink })

        assertEquals(CleanResult.Cleaned(UserMessage.of(FileFormat.ISO_BMFF)), result)
        assertTrue(source.closed, "el Source se cierra al terminar")
        assertTrue(sink.closed, "el Sink se cierra al terminar")
        assertTrue(logged.isEmpty(), "un éxito no registra nada")
    }

    @Test
    fun `the sanitized output goes to the opened sink`() {
        val sink = ClosingSink(Buffer())

        CleanFile(
            sanitize = { _, output ->
                output.write(Buffer().writeUtf8("clean"), 5)
                FileFormat.JPEG
            },
        ).run(openInput = { ClosingSource(Buffer()) }, openOutput = { sink })

        assertEquals("clean", sink.buffer.readUtf8())
    }

    @Test
    fun `a format known but not supported yet maps to its message and is not logged`() {
        val logged = mutableListOf<Throwable>()
        val failure = SanitizationException.FormatNotYetSupported(FileFormat.ISO_BMFF)

        val result =
            CleanFile(sanitize = { _, _ -> throw failure }, log = { logged += it })
                .run(openInput = { ClosingSource() }, openOutput = { ClosingSink() })

        assertEquals(CleanResult.Failed(UserMessage.of(failure), domain = true), result)
        assertTrue(logged.isEmpty(), "un fichero no soportado es del usuario, no un informe nuestro")
    }

    @Test
    fun `a failure outside the domain is logged and gets the generic message`() {
        val logged = mutableListOf<Throwable>()
        val bug = IllegalStateException("bug en el motor")

        val result =
            CleanFile(sanitize = { _, _ -> throw bug }, log = { logged += it })
                .run(openInput = { ClosingSource() }, openOutput = { ClosingSink() })

        assertEquals(CleanResult.Failed(UserMessage.of(bug), domain = false), result)
        assertEquals(listOf<Throwable>(bug), logged, "un fallo que no es del dominio deja su informe")
    }

    @Test
    fun `a stream that cannot be opened is a read failure and closes what was opened`() {
        val source = ClosingSource(Buffer())
        val logged = mutableListOf<Throwable>()

        val result =
            CleanFile(log = { logged += it })
                .run(
                    openInput = { source },
                    openOutput = { throw IOException("sin permiso de escritura") },
                )

        assertEquals(
            CleanResult.Failed(UserMessage.of(SanitizationException.ReadFailed(IOException())), domain = true),
            result,
        )
        assertTrue(source.closed, "si el Sink no se abre, el Source que sí se abrió se cierra")
        assertTrue(logged.isEmpty(), "una tubería rota es del dominio: no es un fallo nuestro")
    }

    @Test
    fun `a stream that cannot be read is a read failure`() {
        val result =
            CleanFile()
                .run(
                    openInput = { throw IOException("sin permiso de lectura") },
                    openOutput = { ClosingSink() },
                )

        assertEquals(
            CleanResult.Failed(UserMessage.of(SanitizationException.ReadFailed(IOException())), domain = true),
            result,
        )
        assertFalse(
            (result as CleanResult.Failed).message.contains("IOException"),
            "el usuario no ve el nombre de la excepción",
        )
    }

    private class ClosingSource(
        private val delegate: Source = Buffer(),
    ) : Source {
        var closed: Boolean = false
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

    private class ClosingSink(
        val buffer: Buffer = Buffer(),
    ) : Sink {
        var closed: Boolean = false
            private set

        override fun write(
            source: Buffer,
            byteCount: Long,
        ) = buffer.write(source, byteCount)

        override fun flush() = buffer.flush()

        override fun timeout(): Timeout = buffer.timeout()

        override fun close() {
            closed = true
            buffer.close()
        }
    }
}
