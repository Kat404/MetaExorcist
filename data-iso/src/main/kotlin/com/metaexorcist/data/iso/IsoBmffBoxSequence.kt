package com.metaexorcist.data.iso

import okio.BufferedSink
import okio.BufferedSource

/**
 * A flat run of ISO Base Media File Format boxes, read from and written back to one stream.
 *
 * A file, and equally the payload of a container such as `moov`, is nothing more than one box after
 * another with no framing of its own. This object is the pair of functions that turns such a run into
 * a list of [IsoBmffBox] values and back, delegating every box to [IsoBmffBox.read] and
 * [IsoBmffBox.write]. The round trip is byte-exact: what [writeAll] emits is what [readAll] reads
 * back, headers included, because the box class keeps the declared wire fields rather than a
 * normalized size. That is what makes rewriting a region of a file — dropping metadata boxes,
 * zeroing timestamps — something that changes only the bytes it was asked to change.
 *
 * The run is deliberately **flat**. Descending into `moov`, `trak` or any other container belongs to
 * [IsoBmffTreeReader], which walks the nesting without materializing payloads; the sanitizer in
 * `ISO-1.4` combines the two. Nothing here inspects what a box contains.
 *
 * **The bound, and why it is a bound.** [readAll] materializes every payload it walks, so peak
 * memory is the total size of the region read. That is fine — and intended — for a container
 * payload such as `moov`, which is small next to the media, and for small files. It must never be
 * pointed at a whole file whose `mdat` runs to gigabytes: that would be an `OutOfMemoryError`, and
 * constraint D6 together with acceptance criterion 8 require memory to stay bounded to the size of
 * `moov`. Stream past a large `mdat` by seeking over it or skipping its bytes, and use
 * [IsoBmffTreeReader] when only positions are needed rather than payloads.
 *
 * A box declaring `size == 0` runs to the end of the enclosing scope. At this level the scope is the
 * stream, so such a box swallows whatever follows it and is necessarily the last one; reading a run
 * in which one is not last is a malformed file, not a case this object resolves.
 */
internal object IsoBmffBoxSequence {
    /**
     * Reads every box in [source], in order, until the stream is exhausted.
     *
     * An empty source yields an empty list.
     *
     * [boundedBy] is how many bytes the enclosing scope holds, and it is what makes a `size == 0` box
     * decidable. Inside a known scope such a box is a contradiction: it claims to run to the end of
     * something that has an end, and everything after it would be swallowed silently. A caller that
     * knows the scope must pass it, because without it there is no way to tell a genuine trailing box
     * from one that ate its siblings — the finding the review called R3-004, which `ISO-1.4` depends
     * on, since `ISO-1.4` removes `udta` and a `udta` of size 0 would take `mvhd` with it.
     *
     * @throws IsoBmffParseException if a header is truncated, if a payload is shorter than its
     *   declared size, or if a `size == 0` box is found inside a scope that [boundedBy] delimits.
     *   The error is propagated as [IsoBmffBox.read] raises it, unchanged and unwrapped, so a caller
     *   sees one failure vocabulary for the whole package.
     */
    fun readAll(
        source: BufferedSource,
        boundedBy: Long = UNBOUNDED,
    ): List<IsoBmffBox> {
        val boxes = mutableListOf<IsoBmffBox>()
        while (!source.exhausted()) {
            val box = IsoBmffBox.read(source)
            if (boundedBy != UNBOUNDED && box.size == SIZE_TO_END) {
                throw IsoBmffParseException(
                    "Box '${box.type}' declares size 0 inside a scope of $boundedBy bytes, so it would " +
                        "absorb every sibling after it; a structure that ambiguous cannot be rewritten",
                )
            }
            boxes.add(box)
        }
        return boxes
    }

    /** Writes [boxes] to [sink] in the order given, reproducing the bytes each box declares. */
    fun writeAll(
        boxes: List<IsoBmffBox>,
        sink: BufferedSink,
    ) {
        boxes.forEach { IsoBmffBox.write(it, sink) }
    }

    /** `size == 0` means "runs to the end of the enclosing scope". */
    private const val SIZE_TO_END = 0L

    /** The absence of a known scope: the stream itself bounds the run. */
    private const val UNBOUNDED = Long.MAX_VALUE
}
