package dev.inkframe

/** One shelf position across separately encoded audio files. */
internal class AudioTimeline(durations: List<Int>) {
    data class Location(val track: Int, val localMs: Int)

    private val lengths = durations.toIntArray()
    private val starts = IntArray(lengths.size)
    val duration: Int

    init {
        require(lengths.isNotEmpty())
        var total = 0L
        for (i in lengths.indices) {
            require(lengths[i] > 0)
            starts[i] = total.toInt()
            total += lengths[i]
            require(total <= Int.MAX_VALUE) { "This audiobook is too long for the current player." }
        }
        duration = total.toInt()
    }

    fun startOf(track: Int) = starts[track]

    fun lengthOf(track: Int) = lengths[track]

    fun locate(milliseconds: Int): Location {
        val position = milliseconds.coerceIn(0, duration)
        val index = starts.binarySearch(position)
        val track = if (index >= 0) index else -index - 2
        return Location(track, position - starts[track])
    }
}
