package dev.inkframe

internal data class MusicQueueSection(val label: String, val indices: List<Int>)

internal fun musicQueueSections(
    order: List<Int>, current: Int, repeatAll: Boolean, repeatOne: Boolean,
): List<MusicQueueSection> {
    val position = order.indexOf(current)
    if (position < 0) return listOf(MusicQueueSection("Up next", order))
    val earlier = order.take(position)
    val later = order.drop(position + 1)
    val upcoming = if (repeatAll) later + earlier else later
    return buildList {
        add(MusicQueueSection(if (repeatOne) "Now playing · Repeats" else "Now playing", listOf(current)))
        if (upcoming.isNotEmpty()) {
            add(MusicQueueSection(if (repeatOne) "After repeat is off" else "Up next", upcoming))
        }
        if (!repeatAll && earlier.isNotEmpty()) add(MusicQueueSection("Earlier in queue", earlier))
    }
}
