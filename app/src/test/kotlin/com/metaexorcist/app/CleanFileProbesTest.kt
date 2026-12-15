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

/** Verifier probes: stream closure, error mapping and naming edge cases (S2, S3, S5, S6). */
class CleanFileProbesTest {
    @Test
    fun `S6 a domain failure from the engine closes both streams and is not logged`() {
        val source = TrackSource()
        val sink = TrackSink()
        val logged = mutableListOf<Throwable>()
        val failure = SanitizationException.MalformedFile(IllegalStateException("RAW_SECRET"))

        val result =
            CleanFile(sanitize = { _, _ -> throw failure }, log = { logged += it })
                .run(openInput = { source }, openOutput = { sink })

        assertEquals(CleanResult.Failed(UserMessage.of(failure), domain = true), result)
        assertTrue(source.closed && sink.closed, "both streams are closed on a domain failure")
        assertTrue(logged.isEmpty(), "a malformed user file is not a bug report")
        assertFalse((result as CleanResult.Failed).message.contains("RAW_SECRET"))
    }

    @Test
    fun `S6 a failure outside the domain is logged once and never shows its words`() {
        val source = TrackSource()
        val sink = TrackSink()
        val logged = mutableListOf<Throwable>()
        val bug = IllegalStateException("RAW_BUG")

        val result =
            CleanFile(sanitize = { _, _ -> throw bug }, log = { logged += it })
                .run(openInput = { source }, openOutput = { sink })

        assertEquals(listOf<Throwable>(bug), logged)
        assertEquals(CleanResult.Failed(UserMessage.of(bug), domain = false), result)
        assertFalse((result as CleanResult.Failed).message.contains("RAW_BUG"))
        assertTrue(source.closed && sink.closed)
    }

    @Test
    fun `S6 an output that cannot be opened is a read failure and closes the input`() {
        val source = TrackSource()
        val logged = mutableListOf<Throwable>()

        val result =
            CleanFile(log = { logged += it })
                .run(
                    openInput = { source },
                    openOutput = { throw IOException("RAW_IO") },
                )

        assertEquals(
            CleanResult.Failed(UserMessage.of(SanitizationException.ReadFailed(IOException())), domain = true),
            result,
        )
        assertTrue(source.closed, "the already-open input is closed when the output cannot be opened")
        assertTrue(logged.isEmpty(), "a broken pipe is domain, not a bug report")
    }

    @Test
    fun `S6 a sink close failure after a successful pass is a read failure`() {
        val source = TrackSource()
        val sink = TrackSink(onClose = { throw IOException("close failed") })
        val logged = mutableListOf<Throwable>()

        val result =
            CleanFile(
                sanitize = { _, output ->
                    output.write(Buffer().writeUtf8("x"), 1)
                    FileFormat.JPEG
                },
                log = { logged += it },
            ).run(openInput = { source }, openOutput = { sink })

        assertEquals(
            CleanResult.Failed(UserMessage.of(SanitizationException.ReadFailed(IOException())), domain = true),
            result,
        )
        assertTrue(source.closed)
        assertTrue(logged.isEmpty())
    }

    @Test
    fun `S6 a source close bug is logged and gets the generic message`() {
        val source =
            object : Source {
                private val delegate = Buffer()

                override fun read(
                    sink: Buffer,
                    byteCount: Long,
                ): Long = delegate.read(sink, byteCount)

                override fun timeout(): Timeout = delegate.timeout()

                override fun close() = throw IllegalStateException("close bug")
            }
        val logged = mutableListOf<Throwable>()

        val result =
            CleanFile(sanitize = { _, _ -> FileFormat.JPEG }, log = { logged += it })
                .run(openInput = { source }, openOutput = { TrackSink() })

        assertTrue(result is CleanResult.Failed && !result.domain)
        assertEquals(1, logged.size)
    }

    @Test
    fun `S6 an input domain failure never opens the output`() {
        var outputOpened = false
        val failure = SanitizationException.UnsupportedFormat("raw")

        val result =
            CleanFile().run(
                openInput = { throw failure },
                openOutput = {
                    outputOpened = true
                    TrackSink()
                },
            )

        assertEquals(CleanResult.Failed(UserMessage.of(failure), domain = true), result)
        assertFalse(outputOpened, "the destination document is not touched when the input is refused")
    }

    @Test
    fun `S5 suffix numbering continues from a numbered copy and keeps other names`() {
        assertEquals("foto-cleaned-4.jpg", OutputName.suggest("foto-cleaned-3.jpg"))
        assertEquals("archive.tar-cleaned.gz", OutputName.suggest("archive.tar.gz"))
        assertEquals(".oculto-cleaned", OutputName.suggest(".oculto"))
        assertEquals("foto-cleaned--cleaned.jpg", OutputName.suggest("foto-cleaned-.jpg"))
    }

    @Test
    fun `S2 S3 the pass hands the exact streams to the engine and only the sink receives bytes`() {
        val source = TrackSource(Buffer().writeUtf8("original"))
        val sink = TrackSink()
        var sameSource = false
        var sameSink = false

        CleanFile(
            sanitize = { input, output ->
                sameSource = input === source
                sameSink = output === sink
                output.write(Buffer().writeUtf8("clean"), 5)
                FileFormat.ISO_BMFF
            },
        ).run(openInput = { source }, openOutput = { sink })

        assertTrue(sameSource && sameSink, "the engine gets exactly the streams the caller opened")
        assertEquals("clean", sink.buffer.readUtf8())
        assertTrue(source.closed && sink.closed)
    }

    private class TrackSource(
        private val delegate: Source = Buffer().writeUtf8("data"),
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

    private class TrackSink(
        private val onClose: () -> Unit = {},
        val buffer: Buffer = Buffer(),
    ) : Sink {
        var closed = false
            private set

        override fun write(
            source: Buffer,
            byteCount: Long,
        ) = buffer.write(source, byteCount)

        override fun flush() = buffer.flush()

        override fun timeout(): Timeout = buffer.timeout()

        override fun close() {
            closed = true
            onClose()
            buffer.close()
        }
    }
}
