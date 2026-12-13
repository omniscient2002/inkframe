package dev.inkframe

/** Credits recent reading interactions, bounded so an unattended page stops accumulating time. */
internal class ReadingClock(private val idleMs: Long = 120_000L) {
    private var cursor: Long? = null
    private var expiresAt = 0L

    fun interact(now: Long): Long {
        val elapsed = tick(now)
        cursor = now
        expiresAt = now + idleMs
        return elapsed
    }

    fun tick(now: Long): Long {
        val previous = cursor ?: return 0
        val until = minOf(now, expiresAt)
        cursor = until
        return (until - previous).coerceAtLeast(0)
    }

    fun stop(now: Long): Long {
        val elapsed = tick(now)
        cursor = null
        return elapsed
    }
}
