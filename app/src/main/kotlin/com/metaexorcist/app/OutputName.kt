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
        val (base, extension) = split(displayName)
        val numbered = NUMBERED.matchEntire(base) ?: return "$base$MARK$extension"
        val next = (numbered.groupValues[2].toBigIntegerOrNull() ?: BigInteger.ONE) + BigInteger.ONE
        return "${numbered.groupValues[1]}$MARK-$next$extension"
    }

    /**
     * Suggests a name for the cleaned copy that is not in [existing].
     *
     * The destination folder may already hold a copy from an earlier run, so the suggestion is
     * numbered (`-2`, `-3`, …) until it does not collide. This is the app side of the S7 rule: a
     * batch never overwrites an earlier copy.
     */
    fun available(
        displayName: String,
        existing: Set<String>,
    ): String {
        val first = suggest(displayName)
        if (first !in existing) return first
        val (base, extension) = split(displayName)
        val numbered = NUMBERED.matchEntire(base)
        val stem = numbered?.groupValues?.get(1) ?: base
        var next =
            if (numbered == null) {
                BigInteger.valueOf(2)
            } else {
                (numbered.groupValues[2].toBigIntegerOrNull() ?: BigInteger.ONE) + BigInteger.valueOf(2)
            }
        while (true) {
            val candidate = "$stem$MARK-$next$extension"
            if (candidate !in existing) return candidate
            next += BigInteger.ONE
        }
    }

    private fun split(displayName: String): Pair<String, String> {
        val extensionAt = displayName.lastIndexOf('.').takeIf { it > 0 } ?: displayName.length
        return displayName.substring(0, extensionAt) to displayName.substring(extensionAt)
    }
}
