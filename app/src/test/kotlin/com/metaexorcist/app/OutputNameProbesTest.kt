package com.metaexorcist.app

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/** Independent verifier probes for the OutputName overflow and numbering fix. */
class OutputNameProbesTest {
    @Test
    fun `suggest and available survive int overflow and keep old numbering`() {
        assertEquals("a-cleaned.jpg", OutputName.suggest("a.jpg"))
        assertEquals("a-cleaned-2.jpg", OutputName.suggest("a-cleaned.jpg"))
        assertEquals("a-cleaned-2147483648.jpg", OutputName.suggest("a-cleaned-2147483647.jpg"))
        assertEquals("a-cleaned-99999999999999999999.jpg", OutputName.suggest("a-cleaned-99999999999999999998.jpg"))
        assertEquals(
            "a-cleaned-4.jpg",
            OutputName.available("a.jpg", setOf("a-cleaned.jpg", "a-cleaned-2.jpg", "a-cleaned-3.jpg")),
        )
        assertEquals("a-cleaned-3.jpg", OutputName.available("a-cleaned.jpg", setOf("a-cleaned-2.jpg")))
        assertEquals(
            "a-cleaned-2147483649.jpg",
            OutputName.available("a-cleaned-2147483647.jpg", setOf("a-cleaned-2147483648.jpg")),
        )
        assertEquals(
            "a-cleaned-2147483650.jpg",
            OutputName.available(
                "a-cleaned-2147483647.jpg",
                setOf("a-cleaned-2147483648.jpg", "a-cleaned-2147483649.jpg"),
            ),
        )
        assertEquals(
            "a-cleaned-100000000000000000001.jpg",
            OutputName.available(
                "a-cleaned-99999999999999999999.jpg",
                setOf("a-cleaned-100000000000000000000.jpg"),
            ),
        )
    }
}
