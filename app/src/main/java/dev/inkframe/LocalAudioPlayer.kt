package dev.inkframe

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.ComponentName
import android.content.ServiceConnection
import android.os.IBinder
import android.content.res.ColorStateList
import android.text.TextUtils
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.ScrollView
import android.widget.TextView
import java.util.concurrent.Executors
import android.widget.LinearLayout
import android.widget.SeekBar
import dev.inkframe.ReaderStyle.dp
import dev.inkframe.ReaderStyle.pressable
import dev.inkframe.ReaderStyle.readerBack
import dev.inkframe.ReaderStyle.text
import dev.inkframe.ReaderStyle.surface
import java.io.File

internal class LocalAudioPlayer(
    private val activity: Activity,
    source: File,
    private val entry: ShelfEntry,
    private val shelf: LocalShelf,
    private val readingLog: () -> Unit,
    private val closed: () -> Unit,
) {
    private val handler = Handler(Looper.getMainLooper())
    private var dragging = false
    private var released = false
    private var bound = false
    private var playback: AudioPlaybackService? = null
    private var lastState = AudioPlaybackState(null, 0, 0, false, 1f, 0, null)
    private val observer: (AudioPlaybackState) -> Unit = ::render
    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName, token: IBinder) {
            if (released) return
            val service = (token as? AudioPlaybackService.Connection)?.service ?: return
            playback = service
            service.load(entry)
            service.observe(observer)
        }

        override fun onServiceDisconnected(name: ComponentName) {
            playback = null
            render(AudioPlaybackState(entry.id, 0, 0, false, 1f, 0, "Playback disconnected. Reopen the audiobook."))
        }
    }
    private val coverWorker = Executors.newSingleThreadExecutor()
    private val time = activity.text("Opening audiobook…", 14f, AudioStyle.secondary).apply {
        gravity = Gravity.CENTER
        minimumHeight = activity.dp(48)
        isEnabled = false
        background = activity.pressable(android.graphics.Color.TRANSPARENT, 8)
        setOnClickListener { jumpToTime() }
    }
    private val seek = SeekBar(activity).apply {
        progressTintList = ColorStateList.valueOf(AudioStyle.accent)
        thumbTintList = ColorStateList.valueOf(AudioStyle.accent)
        progressBackgroundTintList = ColorStateList.valueOf(AudioStyle.surface)
        splitTrack = false
        contentDescription = "Audiobook playback position"
        isEnabled = false
    }
    private val play = activity.text("▶", 27f, AudioStyle.onAccent, "sans-serif-medium").apply {
        gravity = Gravity.CENTER
        background = activity.pressable(AudioStyle.accent, 36)
        contentDescription = "Play"
        isEnabled = false
        setOnClickListener { if (lastState.playing) playback?.pause() else playback?.play() }
    }
    private val content = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL
        setPadding(activity.dp(24), activity.dp(20), activity.dp(24), activity.dp(24))
    }
    val view = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        setBackgroundColor(AudioStyle.background)
    }
    private val cover = ImageView(activity).apply {
        background = activity.surface(AudioStyle.surface, 18)
        clipToOutline = true
        scaleType = ImageView.ScaleType.FIT_CENTER
        importantForAccessibility = android.view.View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }
    private val skipBack = action("") { playback?.skip(forward = false) }
    private val skipForward = action("") { playback?.skip(forward = true) }
    private lateinit var chapterAction: TextView
    private lateinit var speedAction: TextView
    private lateinit var timerAction: TextView
    private lateinit var boostAction: TextView
    private lateinit var rewindAction: TextView
    init {
        val header = LinearLayout(activity).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(activity.dp(16), activity.dp(8), activity.dp(16), 0)
        }
        header.addView(activity.readerBack("Back to audiobooks", AudioStyle.foreground, AudioStyle.surface, ::dismiss),
            LinearLayout.LayoutParams(-2, activity.dp(48)))
        header.addView(activity.text("Now playing", 19f, AudioStyle.foreground, "sans-serif-medium").apply {
            isAccessibilityHeading = true
            gravity = Gravity.CENTER
        }, LinearLayout.LayoutParams(0, -2, 1f))
        header.addView(android.view.View(activity), LinearLayout.LayoutParams(activity.dp(76), 1))
        view.addView(header, LinearLayout.LayoutParams(-1, -2))
        val contentScroll = ScrollView(activity).apply {
            isFillViewport = true
            addView(content)
        }
        view.addView(contentScroll, LinearLayout.LayoutParams(-1, 0, 1f))

        val config = activity.resources.configuration
        val coverEdge = minOf(config.screenWidthDp - 54, config.screenHeightDp / 2 - 30, 360).coerceAtLeast(130)
        content.addView(cover, LinearLayout.LayoutParams(activity.dp(coverEdge), activity.dp(coverEdge)).apply {
            topMargin = activity.dp(24)
        })
        content.addView(activity.text(entry.displayTitle, 27f, AudioStyle.foreground, "sans-serif-medium").apply {
            gravity = Gravity.CENTER
            isAccessibilityHeading = true
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = activity.dp(21) })
        content.addView(seek, LinearLayout.LayoutParams(-1, activity.dp(48)).apply { topMargin = activity.dp(13) })
        content.addView(time, LinearLayout.LayoutParams(-1, -2))
        val transport = LinearLayout(activity).apply { gravity = Gravity.CENTER }
        updateSkipLabels()
        transport.addView(skipBack,
            LinearLayout.LayoutParams(0, activity.dp(52), 1f))
        transport.addView(play, LinearLayout.LayoutParams(activity.dp(72), activity.dp(72)).apply {
            marginStart = activity.dp(10)
            marginEnd = activity.dp(10)
        })
        transport.addView(skipForward,
            LinearLayout.LayoutParams(0, activity.dp(52), 1f))
        content.addView(transport, LinearLayout.LayoutParams(-1, -2).apply { topMargin = activity.dp(17) })
        chapterAction = action("Chapters", ::openChapters).apply {
            visibility = android.view.View.GONE
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
            setPadding(activity.dp(12), 0, activity.dp(12), 0)
        }
        content.addView(chapterAction, LinearLayout.LayoutParams(-1, activity.dp(52)).apply {
            topMargin = activity.dp(16)
        })
        val options = LinearLayout(activity)
        speedAction = action("1× speed", ::setSpeed)
        timerAction = action("Sleep timer", ::chooseSleepTimer)
        options.addView(speedAction, LinearLayout.LayoutParams(0, activity.dp(48), 1f).apply { marginEnd = activity.dp(6) })
        options.addView(timerAction, LinearLayout.LayoutParams(0, activity.dp(48), 1f).apply { marginStart = activity.dp(6) })
        content.addView(options, LinearLayout.LayoutParams(-1, -2).apply { topMargin = activity.dp(20) })
        val libraryActions = LinearLayout(activity)
        libraryActions.addView(action("Bookmarks", ::openBookmarks), LinearLayout.LayoutParams(0, activity.dp(48), 1f).apply {
            marginEnd = activity.dp(6)
        })
        libraryActions.addView(action("Reading log", readingLog), LinearLayout.LayoutParams(0, activity.dp(48), 1f))
        libraryActions.addView(action("Skip times", ::chooseSkipDirection), LinearLayout.LayoutParams(0, activity.dp(48), 1f).apply {
            marginStart = activity.dp(6)
        })
        content.addView(libraryActions, LinearLayout.LayoutParams(-1, -2).apply { topMargin = activity.dp(8) })

        val proActions = LinearLayout(activity)
        boostAction = action("Boost 0 dB", ::chooseBoost)
        val rewindOn = activity.getSharedPreferences("reader", Context.MODE_PRIVATE)
            .getBoolean(AudiobookProTools.PREF_AUTO_REWIND, true)
        rewindAction = action(if (rewindOn) "Rewind: On" else "Rewind: Off", ::toggleAutoRewind)
        proActions.addView(boostAction, LinearLayout.LayoutParams(0, activity.dp(46), 1f).apply { marginEnd = activity.dp(6) })
        proActions.addView(rewindAction, LinearLayout.LayoutParams(0, activity.dp(46), 1f))
        proActions.addView(action("Cast notes") {
            AudiobookProTools.showGlossaryDialog(activity, entry.id, entry.displayTitle)
        }, LinearLayout.LayoutParams(0, activity.dp(46), 1f).apply { marginStart = activity.dp(6) })
        content.addView(proActions, LinearLayout.LayoutParams(-1, -2).apply { topMargin = activity.dp(8) })

        coverWorker.submit {
            val image = AudioFormats.shelfCover(source, maxEdge = 650) ?: AudioFormats.placeholder()
            handler.post {
                if (!released) cover.setImageBitmap(image) else image.recycle()
            }
        }
        coverWorker.shutdown()
        seek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onStartTrackingTouch(bar: SeekBar?) { dragging = true }
            override fun onStopTrackingTouch(bar: SeekBar?) {
                dragging = false
                bar?.let { playback?.seek(it.progress) }
            }
            override fun onProgressChanged(bar: SeekBar?, progress: Int, fromUser: Boolean) {
                if (fromUser && lastState.ready) {
                    if (dragging) showTime(progress, lastState.duration) else playback?.seek(progress)
                }
            }
        })
        bound = activity.bindService(Intent(activity, AudioPlaybackService::class.java), connection, Context.BIND_AUTO_CREATE)
        if (!bound) {
            time.text = "The audiobook player could not connect."
        }
    }

    private fun render(state: AudioPlaybackState) {
        if (released || (state.itemId != null && state.itemId != entry.id)) return
        lastState = state
        play.isEnabled = state.ready
        seek.isEnabled = state.ready
        time.isEnabled = state.ready
        updatePlay(state.playing)
        seek.max = state.duration
        if (!dragging) seek.progress = state.position
        if (state.error != null) {
            time.text = state.error
        } else if (state.ready && !dragging) {
            showTime(state.position, state.duration)
        }
        val chapterIndex = AudioChapters.currentIndex(state.chapters, state.position)
        val chapter = state.chapters.getOrNull(chapterIndex)
        chapterAction.visibility = if (chapter == null) android.view.View.GONE else android.view.View.VISIBLE
        if (chapter != null) {
            val title = "${chapterIndex + 1} / ${state.chapters.size}  ·  ${chapter.title}"
            if (chapterAction.text != title) chapterAction.text = title
            val description = "Chapters. ${chapter.title}"
            if (chapterAction.contentDescription != description) chapterAction.contentDescription = description
        }
        val label = if (state.speed == state.speed.toInt().toFloat()) state.speed.toInt().toString() else state.speed.toString()
        speedAction.text = "${label}× speed"
        timerAction.text = when {
            state.timerAtChapterEnd -> "Timer · Chapter end"
            state.timerMinutes > 0 -> "Timer · ${state.timerMinutes} min"
            else -> "Sleep timer"
        }
        boostAction.text = if (state.boostDb > 0) "Boost +${state.boostDb} dB" else "Boost 0 dB"
    }

    private fun chooseBoost() {
        val levels = intArrayOf(0, 4, 8, 12)
        val labels = arrayOf("Off (0 dB)", "Light (+4 dB)", "Medium (+8 dB)", "Strong (+12 dB · quiet narrators)")
        val cur = levels.indexOf(lastState.boostDb).coerceAtLeast(0)
        AlertDialog.Builder(activity).setTitle("Voice Volume Boost")
            .setSingleChoiceItems(labels, cur) { dialog, idx ->
                playback?.setBoostDb(levels[idx])
                dialog.dismiss()
            }.setNegativeButton("Close", null).inkShow(DialogPalette.Audio)
    }

    private fun toggleAutoRewind() {
        val prefs = activity.getSharedPreferences("reader", Context.MODE_PRIVATE)
        val next = !prefs.getBoolean(AudiobookProTools.PREF_AUTO_REWIND, true)
        prefs.edit().putBoolean(AudiobookProTools.PREF_AUTO_REWIND, next).apply()
        rewindAction.text = if (next) "Rewind: On" else "Rewind: Off"
        activity.inkNotice(
            if (next) "Smart auto-rewind enabled (rewinds 2–15s after pauses)" else "Smart auto-rewind turned off",
            DialogPalette.Audio,
        )
    }

    private fun showTime(position: Int, duration: Int) {
        val label = "${AudioFormats.clock(position)} / ${AudioFormats.clock(duration)}"
        if (time.text != label) {
            time.text = label
            time.contentDescription = "$label. Jump to time."
        }
    }

    private fun jumpToTime() {
        if (!lastState.ready) return
        val duration = lastState.duration
        val field = android.widget.EditText(activity).apply {
            hint = "Hours:minutes:seconds"
            contentDescription = "Playback timestamp"
            setSingleLine()
            filters = arrayOf(android.text.InputFilter.LengthFilter(16))
            imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_GO
            setText(AudioFormats.clock(lastState.position))
            selectAll()
        }
        val body = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(activity.dp(24), activity.dp(6), activity.dp(24), activity.dp(8))
            addView(activity.text("Enter seconds, minutes:seconds, or hours:minutes:seconds.", 14f, AudioStyle.secondary))
            addView(field, LinearLayout.LayoutParams(-1, activity.dp(56)))
        }
        val dialog = AlertDialog.Builder(activity).setTitle("Jump to time").setView(body)
            .setNegativeButton("Cancel", null).setPositiveButton("Go", null).inkShow(DialogPalette.Audio)
        fun go() {
            val target = AudioFormats.timestamp(field.text.toString())
            if (target == null || target > duration) {
                field.error = "Enter a time from 0:00 to ${AudioFormats.clock(duration)}"
                return
            }
            playback?.seek(target)
            dialog.dismiss()
        }
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener { go() }
        field.setOnEditorActionListener { _, action, _ ->
            if (action != android.view.inputmethod.EditorInfo.IME_ACTION_GO) return@setOnEditorActionListener false
            go()
            true
        }
    }

    private fun openChapters() {
        val chapters = lastState.chapters
        if (chapters.isEmpty()) return
        val labels = chapters.map { "${it.title}  ·  ${AudioFormats.clock(it.startMs)}" }.toTypedArray()
        AlertDialog.Builder(activity).setTitle("Chapters")
            .setSingleChoiceItems(labels, AudioChapters.currentIndex(chapters, lastState.position)) { dialog, index ->
                playback?.seek(chapters[index].startMs)
                dialog.dismiss()
            }.setNegativeButton("Close", null).inkShow(DialogPalette.Audio)
    }

    private fun openBookmarks() {
        val marks = shelf.audioBookmarks(entry.id)
        val labels = marks.map { mark ->
            val timecode = AudioFormats.clock(mark.position)
            if (mark.note.isBlank()) timecode else "$timecode  ·  ${mark.note}"
        }
        val dialog = AlertDialog.Builder(activity).setTitle("Listening bookmarks")
            .setNegativeButton("Close", null)
        if (marks.isEmpty()) dialog.setMessage("No saved listening positions yet.")
        else dialog.setItems(labels.toTypedArray()) { _, index ->
            val mark = marks[index]
            val actions = AlertDialog.Builder(activity).setTitle(labels[index])
                .setNegativeButton("Back") { _, _ -> openBookmarks() }
                .setNeutralButton("Remove") { _, _ ->
                    shelf.saveAudioBookmarks(entry.id, shelf.audioBookmarks(entry.id) - mark)
                    openBookmarks()
                }
            if (lastState.ready) actions.setPositiveButton("Jump here") { _, _ -> playback?.seek(mark.position) }
            actions.inkShow(DialogPalette.Audio)
        }
        if (lastState.ready && marks.size < 200) {
            dialog.setPositiveButton("Save spot") { _, _ -> nameBookmark(lastState.position) }
        }
        dialog.inkShow(DialogPalette.Audio)
    }

    private fun nameBookmark(position: Int) {
        val input = android.widget.EditText(activity).apply {
            hint = "Optional note"
            contentDescription = "Bookmark note"
            isSingleLine = true
            filters = arrayOf(android.text.InputFilter.LengthFilter(160))
        }
        val body = LinearLayout(activity).apply {
            setPadding(activity.dp(24), activity.dp(4), activity.dp(24), activity.dp(8))
            addView(input, LinearLayout.LayoutParams(-1, activity.dp(56)))
        }
        AlertDialog.Builder(activity).setTitle("Bookmark at ${AudioFormats.clock(position)}")
            .setView(body)
            .setNegativeButton("Cancel") { _, _ -> openBookmarks() }
            .setPositiveButton("Save") { _, _ ->
                val mark = AudioBookmark(position, input.text.toString().trim())
                val marks = shelf.audioBookmarks(entry.id)
                if (mark !in marks && marks.size < 200) shelf.saveAudioBookmarks(entry.id, marks + mark)
                openBookmarks()
            }.inkShow(DialogPalette.Audio)
    }

    private fun updateSkipLabels() {
        val back = shelf.audioSkipSeconds(false)
        val forward = shelf.audioSkipSeconds(true)
        skipBack.text = "−$back sec"
        skipBack.contentDescription = "Back $back seconds"
        skipForward.text = "+$forward sec"
        skipForward.contentDescription = "Forward $forward seconds"
    }

    private fun chooseSkipDirection() {
        val options = arrayOf(
            "Back · ${shelf.audioSkipSeconds(false)} seconds",
            "Forward · ${shelf.audioSkipSeconds(true)} seconds",
        )
        AlertDialog.Builder(activity).setTitle("Skip times")
            .setItems(options) { _, index -> chooseSkipInterval(index == 1) }
            .setNegativeButton("Close", null).inkShow(DialogPalette.Audio)
    }

    private fun chooseSkipInterval(forward: Boolean) {
        val choices = listOf(5, 10, 15, 20, 30, 45, 60, 90, 120)
        AlertDialog.Builder(activity).setTitle(if (forward) "Skip forward" else "Skip back")
            .setSingleChoiceItems(choices.map { "$it seconds" }.toTypedArray(),
                choices.indexOf(shelf.audioSkipSeconds(forward))) { dialog, index ->
                shelf.saveAudioSkipSeconds(forward, choices[index])
                updateSkipLabels()
                dialog.dismiss()
            }.setNegativeButton("Back") { _, _ -> chooseSkipDirection() }.inkShow(DialogPalette.Audio)
    }

    private fun setSpeed() {
        val choices = floatArrayOf(.75f, 1f, 1.25f, 1.5f, 1.75f, 2f)
        AlertDialog.Builder(activity).setTitle("Playback speed")
            .setSingleChoiceItems(choices.map { "${it}×" }.toTypedArray(),
                choices.indexOfFirst { it == lastState.speed }) { picker, index ->
                playback?.setSpeed(choices[index])
                picker.dismiss()
            }.inkShow(DialogPalette.Audio)
    }

    private fun action(label: String, click: () -> Unit) =
        activity.text(label, 14f, AudioStyle.foreground, "sans-serif-medium").apply {
            gravity = Gravity.CENTER
            background = activity.pressable(AudioStyle.surface, 12)
            isFocusable = true
            setOnClickListener { if (lastState.ready) click() }
        }

    private fun updatePlay(playing: Boolean) {
        play.text = if (playing) "Ⅱ" else "▶"
        play.contentDescription = if (playing) "Pause" else "Play"
    }

    private fun chooseSleepTimer() {
        val durations = mutableListOf(0, 15, 30, 45, 60)
        if (AudioChapters.endOfCurrent(lastState.chapters, lastState.position, lastState.duration) != null) {
            durations.add(-1)
        }
        val labels = durations.map {
            when (it) {
                0 -> "Off"
                -1 -> "End of chapter"
                else -> "$it minutes"
            }
        }.toTypedArray()
        val selected = if (lastState.timerAtChapterEnd) -1 else lastState.timerMinutes
        AlertDialog.Builder(activity).setTitle("Sleep timer")
            .setSingleChoiceItems(labels, durations.indexOf(selected)) { picker, index ->
                val duration = durations[index]
                if (duration == -1) playback?.sleepAtChapterEnd() else playback?.setTimer(duration)
                picker.dismiss()
            }.setNegativeButton("Cancel", null).inkShow(DialogPalette.Audio)
    }

    fun dismiss() {
        if (released) return
        release()
        (view.parent as? ViewGroup)?.removeView(view)
        closed()
    }

    private fun release() {
        if (released) return
        released = true
        coverWorker.shutdownNow()
        playback?.removeObserver(observer)
        playback = null
        if (bound) activity.unbindService(connection)
        bound = false
    }
}
