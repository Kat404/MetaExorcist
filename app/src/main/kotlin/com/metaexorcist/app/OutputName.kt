package com.metaexorcist.app

import java.math.BigInteger

/**
 * The suggested name for the cleaned copy: `<nombre>-cleaned.<ext>`, the suffix the owner chose on
 * 2026-10-14 (spec S7 of `odd/tasks/core-and-app.md`).
 *
 * The copy never touches the original, so the user needs a name that says what the new document is.
 * If the name already carries the suffix it is numbered instead of producing `-cleaned-cleaned` or
 * overwriting a copy from another run. The suffix is parsed as a [BigInteger] so a number past
 * `Int.MAX_VALUE` still increments instead of going negative or resetting to 2.
 */
object OutputName {
    private const val MARK = "-cleaned"

    /** The suffix regex: a base, the mark, and an optional number from a previous run. */
    private val NUMBERED = Regex("""(.+)-cleaned(?:-(\d+))?""")

    /** Suggests a name for the cleaned copy of [displayName]. */
    fun suggest(displayName: String): String {
        val extensionAt = displayName.lastIndexOf('.').takeIf { it > 0 } ?: displayName.length
        val base = displayName.substring(0, extensionAt)
        val extension = displayName.substring(extensionAt)
        val numbered = NUMBERED.matchEntire(base) ?: return "$base$MARK$extension"
        val next = (numbered.groupValues[2].toBigIntegerOrNull() ?: BigInteger.ONE) + BigInteger.ONE
        return "${numbered.groupValues[1]}$MARK-$next$extension"
    }
}
