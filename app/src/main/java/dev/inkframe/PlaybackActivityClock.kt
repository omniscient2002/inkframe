package dev.inkframe

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock

/** Counts elapsed playback time independently of seeks, speed, and media duration. */
internal class PlaybackActivityClock(context: Context, private val kind: String) : AutoCloseable {
    private val app = context.applicationContext
    private var journal: ActivityJournal? = null
    private val main = Handler(Looper.getMainLooper())
    private var started: Long? = null
    private val tick = object : Runnable {
        override fun run() {
            if (started == null) return
            flush(continuing = true)
            main.postDelayed(this, 30_000)
        }
    }

    fun setPlaying(playing: Boolean) {
        if (playing == (started != null)) return
        if (playing) {
            started = SystemClock.elapsedRealtime()
            main.postDelayed(tick, 30_000)
        } else {
            main.removeCallbacks(tick)
            flush(continuing = false)
        }
    }

    private fun flush(continuing: Boolean) {
        val from = started ?: return
        val now = SystemClock.elapsedRealtime()
        started = now.takeIf { continuing }
        if (now > from) {
            val store = journal ?: ActivityJournal(app).also { journal = it }
            store.addTime(kind, System.currentTimeMillis(), now - from)
        }
    }

    override fun close() {
        setPlaying(false)
        journal?.close()
        journal = null
    }
}
