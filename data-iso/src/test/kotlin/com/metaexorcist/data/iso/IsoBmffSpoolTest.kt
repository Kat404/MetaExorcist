package com.metaexorcist.data.iso

import okio.Buffer
import okio.buffer
import okio.sink
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.io.File
import java.nio.file.Files

/** The spool replays the number of bytes it recorded writing, not the pathname's current length. */
class IsoBmffSpoolTest {
    @Test
    fun `spool replay uses the recorded length and refuses an early end`() {
        val directory = Files.createTempDirectory("spool-replay").toFile()
        try {
            val file = File(directory, "spool")
            val spool = Spool(file, file.sink().buffer(), 0L)
            spool.sink.write(ByteArray(4) { 0x41 })
            spool.writtenBytes = 8

            val failure =
                assertThrows<IsoBmffParseException> {
                    spool.drainTo(Buffer(), emptyList())
                }

            assertTrue(failure.message!!.contains("Truncated"), failure.message)
        } finally {
            directory.deleteRecursively()
        }
    }
}
