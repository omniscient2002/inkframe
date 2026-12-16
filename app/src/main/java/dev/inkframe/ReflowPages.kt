package dev.inkframe

/** Screen-sized reading stops that follow text lines when possible. */
internal class ReflowPages(
    contentHeight: Int,
    viewportHeight: Int,
    lineHeight: Int,
    lineStartAt: ((Int) -> Int)? = null,
) {
    private val offsets = buildList {
        val viewport = if (viewportHeight > 0) viewportHeight else contentHeight.coerceAtLeast(1)
        val end = (contentHeight - viewport).coerceAtLeast(0)
        val overlapStep = (viewport - lineHeight.coerceAtLeast(0)).coerceAtLeast((viewport / 2).coerceAtLeast(1))
        var offset = 0
        add(offset)
        while (offset < end) {
            val limit = (offset.toLong() + viewport).coerceAtMost(end.toLong()).toInt()
            val aligned = lineStartAt?.invoke(limit)
            offset = when {
                limit == end -> end
                aligned != null && aligned in (offset + 1)..limit -> aligned
                else -> (offset.toLong() + overlapStep).coerceAtMost(end.toLong()).toInt()
            }
            add(offset)
        }
    }.toIntArray()

    val count get() = offsets.size

    fun pageAt(offset: Int): Int {
        val index = offsets.binarySearch(offset)
        return if (index >= 0) index else (-index - 2).coerceAtLeast(0)
    }

    fun offsetOf(page: Int): Int = offsets[page.coerceIn(0, offsets.lastIndex)]
}
