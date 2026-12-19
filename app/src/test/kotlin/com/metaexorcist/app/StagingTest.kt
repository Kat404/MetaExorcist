package com.metaexorcist.app

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.File
import java.nio.file.Files

/** Startup cleanup of staged cleaning temporaries left behind by a dead process. */
class StagingTest {
    @Test
    fun `cleanOrphans removes only old app temp files and keeps recent or unrelated ones`() {
        val dir = Files.createTempDirectory("staging-test").toFile()
        try {
            val now = 1_000_000_000_000L
            val day = 24L * 60L * 60L * 1000L
            val oldOrphan =
                File(dir, "${Staging.PREFIX}old${Staging.SUFFIX}").apply {
                    writeText("old")
                    setLastModified(now - day - 1_000L)
                }
            val freshOrphan =
                File(dir, "${Staging.PREFIX}fresh${Staging.SUFFIX}").apply {
                    writeText("fresh")
                    setLastModified(now - 60_000L)
                }
            val unrelatedOld =
                File(dir, "photo.jpg").apply {
                    writeText("keep")
                    setLastModified(now - day - 1_000L)
                }

            val removed = Staging.cleanOrphans(dir, now)

            assertEquals(1, removed)
            assertFalse(oldOrphan.exists(), "el temporal huérfano viejo se borra")
            assertTrue(freshOrphan.exists(), "un temporal reciente puede estar activo")
            assertTrue(unrelatedOld.exists(), "lo que no es temporal de la app no se toca")
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `cleanOrphans ignores directories and files that are not app temporaries`() {
        val dir = Files.createTempDirectory("staging-guard").toFile()
        try {
            val now = 1_000_000_000_000L
            val day = 24L * 60L * 60L * 1000L
            val fakeDir = File(dir, "${Staging.PREFIX}dir${Staging.SUFFIX}").apply { mkdir() }
            fakeDir.setLastModified(now - day - 1_000L)
            val wrongSuffix =
                File(dir, "${Staging.PREFIX}wrong.txt").apply {
                    writeText("x")
                    setLastModified(now - day - 1_000L)
                }
            val wrongPrefix =
                File(dir, "other${Staging.SUFFIX}").apply {
                    writeText("x")
                    setLastModified(now - day - 1_000L)
                }

            assertEquals(0, Staging.cleanOrphans(dir, now))
            assertTrue(fakeDir.exists(), "un directorio con nombre de temporal no se borra")
            assertTrue(wrongSuffix.exists(), "otro sufijo no se toca")
            assertTrue(wrongPrefix.exists(), "otro prefijo no se toca")
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `cleanOrphans tolerates a missing directory`() {
        val missing = File(Files.createTempDirectory("staging-missing").toFile(), "gone")
        assertEquals(0, Staging.cleanOrphans(missing))
    }
}
