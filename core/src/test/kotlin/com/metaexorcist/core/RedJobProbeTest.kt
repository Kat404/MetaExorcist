package com.metaexorcist.core

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/**
 * A test that is supposed to fail.
 *
 * It exists to answer one question that no green run can answer: does a failing test really put the
 * CI job in red? A gate that has never been seen red is a gate nobody has checked can be red.
 *
 * This file lives on a throwaway branch and never reaches `main`.
 */
class RedJobProbeTest {
    @Test
    fun `this job has to go red`() {
        assertEquals(1, 2, "probe: este job tiene que salir en rojo, y este es el motivo")
    }
}
