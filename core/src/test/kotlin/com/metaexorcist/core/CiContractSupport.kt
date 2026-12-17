package com.metaexorcist.core

import java.io.File

/**
 * Reads a CI contract file with its `#` comment lines removed.
 *
 * A comment is allowed to say "not `ubuntu-latest`" — in fact it should — and a test that matched
 * the raw text would fail on the explanation instead of on the behaviour.
 */
internal fun withoutComments(path: String): String =
    File(path)
        .readLines()
        .filterNot { it.trimStart().startsWith("#") }
        .joinToString("\n")
