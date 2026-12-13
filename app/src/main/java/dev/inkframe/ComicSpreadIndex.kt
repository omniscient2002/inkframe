package dev.inkframe

internal data class ComicSpread(val start: Int, val count: Int, val previous: Int?) {
    val next get() = start + count
}

/** Builds a canonical sequence, so a portrait beside a wide page stays solo in either direction. */
internal class ComicSpreadIndex(private val pageCount: Int) {
    private val spreads = mutableListOf(ComicSpread(0, 1, null))
    private var lookaheadPage = -1
    private var lookaheadWide = false

    fun containing(page: Int, isWide: (Int) -> Boolean): ComicSpread {
        require(page in 0 until pageCount)
        while (page >= spreads.last().next) {
            val previous = spreads.last()
            val start = previous.next
            val wide = if (lookaheadPage == start) lookaheadWide else isWide(start)
            var count = 1
            if (!wide && start + 1 < pageCount) {
                lookaheadPage = start + 1
                lookaheadWide = isWide(lookaheadPage)
                if (!lookaheadWide) count = 2
            }
            spreads += ComicSpread(start, count, previous.start)
        }
        val index = spreads.binarySearchBy(page, selector = ComicSpread::start)
        return spreads[if (index >= 0) index else -index - 2]
    }
}
