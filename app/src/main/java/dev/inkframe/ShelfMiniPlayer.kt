package dev.inkframe

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.res.ColorStateList
import android.os.IBinder
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import dev.inkframe.ReaderStyle.dp
import dev.inkframe.ReaderStyle.pressable
import dev.inkframe.ReaderStyle.surface
import dev.inkframe.ReaderStyle.text

/** An active playback surface only. Browsing the shelf never starts or loads a player. */
internal class ShelfMiniPlayer(
    private val context: Context,
    private val covers: ShelfCovers,
    private val findEntry: (String) -> ShelfEntry?,
    private val openPlayer: (ShelfEntry) -> Unit,
) {
    private var bound = false
    private var playback: AudioPlaybackService? = null
    private var entry: ShelfEntry? = null
    private var playing = false
    private val observer: (AudioPlaybackState) -> Unit = ::render
    private val cover = ImageView(context).apply {
        background = context.surface(AudioStyle.background, 7)
        clipToOutline = true
        scaleType = ImageView.ScaleType.CENTER_CROP
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }
    private val title = context.text("", 14f, AudioStyle.foreground, "sans-serif-medium").apply {
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
    }
    private val subtitle = context.text("", 12f, AudioStyle.secondary).apply {
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
    }
    private val details = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER_VERTICAL
        minimumHeight = context.dp(48)
        setPadding(context.dp(10), 0, context.dp(6), 0)
        isFocusable = true
        addView(title)
        addView(subtitle)
        setOnClickListener { entry?.let(openPlayer) }
    }
    private val toggle = context.text("▶", 20f, AudioStyle.onAccent, "sans-serif-medium").apply {
        gravity = Gravity.CENTER
        background = context.pressable(AudioStyle.accent, 24)
        isFocusable = true
        setOnClickListener { if (playing) playback?.pause() else playback?.play() }
    }
    private val progress = ProgressBar(context, null, android.R.attr.progressBarStyleHorizontal).apply {
        max = 1000
        progressTintList = ColorStateList.valueOf(AudioStyle.accent)
        progressBackgroundTintList = ColorStateList.valueOf(AudioStyle.background)
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    val view = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(context.dp(9), context.dp(7), context.dp(10), context.dp(6))
        background = context.surface(AudioStyle.surface, 14)
        visibility = View.GONE
        val row = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
        row.addView(cover, LinearLayout.LayoutParams(context.dp(44), context.dp(44)))
        row.addView(details, LinearLayout.LayoutParams(0, -2, 1f))
        row.addView(toggle, LinearLayout.LayoutParams(context.dp(48), context.dp(48)))
        addView(row, LinearLayout.LayoutParams(-1, -2))
        addView(progress, LinearLayout.LayoutParams(-1, context.dp(4)).apply { topMargin = context.dp(5) })
    }

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName, token: IBinder) {
            if (!bound) return
            playback = (token as? AudioPlaybackService.Connection)?.service
            playback?.observe(observer)
        }

        override fun onServiceDisconnected(name: ComponentName) = detach()
        override fun onBindingDied(name: ComponentName) = detach()
        override fun onNullBinding(name: ComponentName) = detach()
    }

    fun attach() {
        if (!bound) {
            bound = context.bindService(Intent(context, AudioPlaybackService::class.java), connection, 0)
        }
    }

    fun detach() {
        playback?.removeObserver(observer)
        playback = null
        if (bound) {
            bound = false
            context.unbindService(connection)
        }
        entry = null
        covers.unbind(cover)
        cover.setImageDrawable(null)
        view.animate().cancel()
        view.visibility = View.GONE
    }

    private fun render(state: AudioPlaybackState) {
        val id = state.itemId
        if (!state.sessionActive || id == null || !state.ready) {
            detach()
            return
        }
        if (entry?.id != id) {
            entry = findEntry(id)
            val item = entry ?: run { detach(); return }
            val name = item.displayTitle
            title.text = name
            details.contentDescription = "Now playing: $name. Open audiobook."
            cover.setImageDrawable(null)
            covers.bind(item, cover, keepOnRefresh = true)
        }
        playing = state.playing
        val label = if (playing) "Pause audiobook" else "Play audiobook"
        if (toggle.contentDescription != label) {
            toggle.text = if (playing) "Ⅱ" else "▶"
            toggle.contentDescription = label
        }
        val position = AudioFormats.clock(state.position)
        val duration = AudioFormats.clock(state.duration)
        val chapter = state.chapters.getOrNull(AudioChapters.currentIndex(state.chapters, state.position))
        val timing = if (chapter != null) "${chapter.title}  ·  $position" else "$position / $duration"
        if (subtitle.text != timing) subtitle.text = timing
        progress.progress = (state.position * 1000L / state.duration).toInt().coerceIn(0, 1000)
        if (view.visibility != View.VISIBLE) {
            view.visibility = View.VISIBLE
            if (ReaderStyle.motionAllowed) {
                view.alpha = 0f
                view.translationY = context.dp(8).toFloat()
                view.animate().alpha(1f).translationY(0f).setDuration(150L).start()
            } else {
                view.alpha = 1f
                view.translationY = 0f
            }
            view.post { covers.loadVisible() }
        }
    }
}
