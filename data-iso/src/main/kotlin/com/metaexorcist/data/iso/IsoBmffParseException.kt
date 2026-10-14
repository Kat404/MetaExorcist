package com.metaexorcist.data.iso

/**
 * Signals that a byte stream does not contain a well-formed ISO/IEC 14496-12 box header.
 *
 * This is a technical, layer-local failure: the parser reports what the wire is missing and the use
 * case maps it onto the domain error (`SanitizationError`). Nothing above this module ever sees a
 * raw `IndexOutOfBoundsException` from box arithmetic.
 */
class IsoBmffParseException(
    message: String,
) : Exception(message)
