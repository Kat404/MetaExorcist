package com.metaexorcist.app

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/** The fallback name used when the provider cannot supply a usable display name. */
class DisplayNameTest {
    @Test
    fun `a non-blank provider name wins over the uri segment`() {
        assertEquals("foto.jpg", DisplayName.resolve("foto.jpg", "content://in/other.jpg"))
    }

    @Test
    fun `a missing or blank provider name falls back to the last uri segment`() {
        assertEquals("foto.jpg", DisplayName.resolve(null, "content://in/foto.jpg"))
        assertEquals("foto.jpg", DisplayName.resolve("   ", "content://in/foto.jpg"))
        assertEquals("foto.jpg", DisplayName.resolve("", "documento/foto.jpg"))
    }

    @Test
    fun `when neither name is usable the fallback is archivo`() {
        assertEquals("archivo", DisplayName.resolve(null, null))
        assertEquals("archivo", DisplayName.resolve("  ", "   "))
        assertEquals("archivo", DisplayName.resolve(null, "content://in/"))
    }
}
