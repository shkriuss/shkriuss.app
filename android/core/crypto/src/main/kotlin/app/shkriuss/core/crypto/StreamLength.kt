package app.shkriuss.core.crypto

/**
 * The length of the stream of a file of P bytes (crypto-design.md, kind 2):
 * 5 + 40 + P, plus 16 for each segment. There is one segment if P is at
 * most 1,048,520; each further 1,048,560 bytes, or part of them, add one.
 * An app compares it with a stored stream: one of another length is cut or
 * damaged.
 */
object StreamLength {
    /** The plaintext of the first segment. */
    private const val FIRST: Long = 1_048_520L

    /** The plaintext of every later segment. */
    private const val LATER: Long = 1_048_560L

    /** The length of the stream of a file of [size] bytes. */
    fun of(size: Long): Long {
        val segments = if (size <= FIRST) 1L else 1L + (size - FIRST + LATER - 1) / LATER
        return 45L + size + 16L * segments
    }

    /** Where the segment ends that holds the byte at [position] of a file: the place of the first byte after it, if the file goes on. */
    internal fun endOfSegment(position: Long): Long =
        if (position < FIRST) FIRST else FIRST + ((position - FIRST) / LATER + 1) * LATER
}
