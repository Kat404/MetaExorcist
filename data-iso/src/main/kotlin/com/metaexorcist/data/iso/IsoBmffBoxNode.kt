package com.metaexorcist.data.iso

/**
 * One box met while streaming a file with [IsoBmffTreeReader]: its identity, its place in the walk,
 * and nothing else.
 *
 * A node deliberately carries no payload. `mdat` alone can be several gigabytes of media data, so
 * the walk reads only headers and skips the bodies; everything a caller needs to reason about the
 * shape of a file (which boxes exist, which nest inside which) fits in these five fields.
 *
 * The node is emitted *before* its children are read, so a walk is genuinely incremental: the
 * caller sees the container, then pulls the children one at a time. [parent] links back up, which is
 * what lets a consumer rebuild the tree without holding a stack of its own.
 *
 * Like [IsoBmffBox], a node keeps the size as *declared* on the wire rather than a normalized value:
 * a box whose header said `0` reports `declaredSize == 0` with [extendsToEnd] set, so "the wire did
 * not state a length" stays distinguishable from "the wire stated zero bytes".
 */
class IsoBmffBoxNode internal constructor(
    /** The four-character box type, as decoded by ISO-8859-1. */
    val type: String,
    /**
     * The size exactly as declared in the `size` field: `0` when the box runs to the end of its
     * scope, `1` when the real length sits in `largesize`, and the box's own total length otherwise.
     */
    val declaredSize: Long,
    /** True when the wire declared `size == 0`, i.e. the box runs to the end of its enclosing scope. */
    val extendsToEnd: Boolean,
    /** Nesting level, 1-based: top-level boxes are at depth 1. */
    val depth: Int,
    /** The container this box was found in, or `null` at the top level. */
    val parent: IsoBmffBoxNode?,
) {
    /**
     * True when [IsoBmffTreeReader] descends into this type, `false` for leaves.
     *
     * `mdat` is deliberately absent: its payload is opaque media data, and treating it as a container
     * would mean parsing gigabytes of H.264 as if they were box headers.
     */
    val isContainer: Boolean
        get() = IsoBmffTreeReader.CONTAINER_TYPES.contains(type)
}
