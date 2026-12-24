package dev.inkframe

import android.app.Activity
import android.app.AlertDialog
import android.text.TextUtils
import android.view.Gravity
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.content.Context
import android.text.style.URLSpan
import android.graphics.Typeface
import android.view.View
import android.widget.FrameLayout
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.content.res.ColorStateList
import dev.inkframe.ReaderStyle.dp
import dev.inkframe.ReaderStyle.pressable
import dev.inkframe.ReaderStyle.readerBack
import dev.inkframe.ReaderStyle.text
import java.util.concurrent.Executors
import java.util.concurrent.Future

internal object BookStyle {
    val background get() = PaletteArea.BOOKS.background
    val surface get() = PaletteArea.BOOKS.surface
    val ink get() = PaletteArea.BOOKS.ink
    val muted get() = PaletteArea.BOOKS.muted
    val accent get() = PaletteArea.BOOKS.accent
}

internal enum class BookPaper(val label: String, private val fill: Int?, private val text: Int?) {
    FOLLOW_APP("App theme", null, null),
    WHITE("White", 0xfffbfaf6.toInt(), 0xff25221f.toInt()),
    SEPIA("Sepia", 0xfff3e5c7.toInt(), 0xff392a1c.toInt()),
    NIGHT("Night", 0xff151515.toInt(), 0xffe3ded5.toInt());

    val background get() = fill ?: BookStyle.background
    val ink get() = text ?: BookStyle.ink
}

internal class EpubReaderView(
    private val activity: Activity,
    private val book: EpubBook,
    private val displayTitle: String,
    startChapter: Int,
    startOffset: Int,
    startingFont: Float,
    startScrolling: Boolean,
    startSans: Boolean,
    startLineSpacing: Int,
    startMargin: Int,
    startPaper: BookPaper,
    private val savePaper: (BookPaper) -> Unit,
    private val saveTypography: (Int, Int) -> Unit,
    private val saveScrolling: (Boolean) -> Unit,
    private val saveSans: (Boolean) -> Unit,
    private val loadBookmarks: () -> Set<String>,
    private val saveBookmarks: (Set<String>) -> Unit,
    private val saveFont: (Float) -> Unit,
    private val save: (Int, Int) -> Unit,
    private val readingLog: () -> Unit,
    private val closed: () -> Unit,
    private val loadAnnotations: () -> List<BookAnnotation> = { emptyList() },
    private val saveAnnotations: (List<BookAnnotation>) -> Unit = {},
    private val saveChapterToAudiobooks: ((java.io.File, String) -> Unit)? = null,
) {
    private val worker = Executors.newSingleThreadExecutor()
    private var active: Future<*>? = null
    private var disposed = false
    private var chapter = startChapter.coerceIn(0, book.chapterCount - 1)
    private var generation = 0
    private var loaded = false
    private var paper = startPaper
    private var fontSize = startingFont.coerceIn(14f, 34f)
    private var scrolling = startScrolling
    private var sans = startSans
    private var extraLineSpace = startLineSpacing.coerceIn(0, 12)
    private var horizontalMargin = startMargin.coerceIn(12, 42)
    private var bionicEnabled = activity.getSharedPreferences("reader", Context.MODE_PRIVATE).getBoolean("epub-bionic", false)
    private var rulerEnabled = activity.getSharedPreferences("reader", Context.MODE_PRIVATE).getBoolean("epub-ruler", false)
    private var readingWpm = activity.getSharedPreferences("reader", Context.MODE_PRIVATE).getInt("epub-wpm", 230).coerceIn(140, 460)
    private data class ChapterFootnoteLink(val start: Int, val end: Int, val label: String, val fragment: String)
    private var chapterFootnotes: List<ChapterFootnoteLink> = emptyList()
    private var rulerCenterY = -1f
    private val rulerOverlay = object : View(activity) {
        private val shadePaint = android.graphics.Paint()
        private val borderPaint = android.graphics.Paint().apply { strokeWidth = activity.dp(1).coerceAtLeast(1).toFloat() }
        override fun onDraw(canvas: android.graphics.Canvas) {
            if (!rulerEnabled || width <= 0 || height <= 0) return
            val bandHalf = (manuscript.lineHeight * 1.45f).coerceIn(activity.dp(28).toFloat(), height * 0.22f)
            val cy = (if (rulerCenterY < 0f) height * 0.36f else rulerCenterY).coerceIn(bandHalf, height - bandHalf)
            val topEdge = (cy - bandHalf).coerceAtLeast(0f)
            val botEdge = (cy + bandHalf).coerceAtMost(height.toFloat())
            shadePaint.color = if (ReaderStyle.light) 0x26000000 else 0x52000000
            borderPaint.color = androidx.core.graphics.ColorUtils.setAlphaComponent(BookStyle.accent, 140)
            canvas.drawRect(0f, 0f, width.toFloat(), topEdge, shadePaint)
            canvas.drawRect(0f, botEdge, width.toFloat(), height.toFloat(), shadePaint)
            canvas.drawLine(0f, topEdge, width.toFloat(), topEdge, borderPaint)
            canvas.drawLine(0f, botEdge, width.toFloat(), botEdge, borderPaint)
        }
    }.apply {
        visibility = if (rulerEnabled) View.VISIBLE else View.GONE
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }
    private var autoScrollPxPerTick = 0
    private val autoScrollRunner = object : Runnable {
        override fun run() {
            if (disposed || autoScrollPxPerTick <= 0 || !loaded) return
            val maxScroll = (manuscript.height - scroll.height).coerceAtLeast(0)
            if (scroll.scrollY < maxScroll) {
                scroll.scrollBy(0, autoScrollPxPerTick)
                scroll.postDelayed(this, 33L)
            } else {
                autoScrollPxPerTick = 0
                activity.inkNotice("Reached end of chapter", DialogPalette.Book)
            }
        }
    }
    private var anchors = emptyMap<String, Int>()
    private var landingCharacter: Int? = null
    private val manuscript = activity.text("", fontSize, paper.ink, if (sans) "sans-serif" else "serif").apply {
        setLineSpacing(activity.dp(extraLineSpace).toFloat(), 1.12f)
        setPadding(activity.dp(horizontalMargin), activity.dp(20), activity.dp(horizontalMargin), activity.dp(30))
        setTextIsSelectable(true)
        customSelectionActionModeCallback = object : android.view.ActionMode.Callback {
            override fun onCreateActionMode(mode: android.view.ActionMode, menu: android.view.Menu): Boolean {
                menu.add(0, MENU_HIGHLIGHT, 0, "Highlight")
                menu.add(0, MENU_ADD_NOTE, 1, "Add note")
                menu.add(0, MENU_DEFINE, 2, "Define")
                menu.add(0, MENU_TRANSLATE, 3, "Translate")
                menu.add(0, MENU_READ_HERE, 4, "Narrate")
                return true
            }
            override fun onPrepareActionMode(mode: android.view.ActionMode, menu: android.view.Menu): Boolean = false
            override fun onActionItemClicked(mode: android.view.ActionMode, item: android.view.MenuItem): Boolean {
                val selStart = minOf(selectionStart, selectionEnd).coerceAtLeast(0)
                val selEnd = maxOf(selectionStart, selectionEnd).coerceAtLeast(selStart)
                val fullText = text?.toString().orEmpty()
                if (selEnd <= selStart || selEnd > fullText.length) return false
                val selectedQuote = fullText.substring(selStart, selEnd).trim()
                if (selectedQuote.isEmpty()) return false
                return when (item.itemId) {
                    MENU_HIGHLIGHT -> {
                        mode.finish()
                        createHighlight(selStart, selEnd, selectedQuote, withNoteDialog = false)
                        true
                    }
                    MENU_ADD_NOTE -> {
                        mode.finish()
                        createHighlight(selStart, selEnd, selectedQuote, withNoteDialog = true)
                        true
                    }
                    MENU_DEFINE -> {
                        mode.finish()
                        DictionaryLookup.showDialog(activity, selectedQuote, displayTitle)
                        true
                    }
                    MENU_TRANSLATE -> {
                        mode.finish()
                        TranslationHelper.showDialog(activity, selectedQuote, displayTitle)
                        true
                    }
                    MENU_READ_HERE -> {
                        mode.finish()
                        startNarrationAt(selStart)
                        true
                    }
                    else -> false
                }
            }
            override fun onDestroyActionMode(mode: android.view.ActionMode) = Unit
        }
    }
    private val scroll = PageSurface(activity, ::turnPage, ::options, ::tryOpenFootnoteAtTap).apply {
        continuous = scrolling
        isVerticalScrollBarEnabled = scrolling
        isFillViewport = true
        setBackgroundColor(paper.background)
        addView(manuscript, FrameLayout.LayoutParams(-1, -2))
    }
    private val chapterCaption = activity.text("", 12f, BookStyle.muted).apply {
        gravity = Gravity.CENTER
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
    }
    private val pageCaption = activity.text("", 14f, BookStyle.ink, "sans-serif-medium").apply {
        gravity = Gravity.CENTER
    }
    private val previous = ReaderIcon(activity, ReaderIcon.Glyph.PREVIOUS, "Previous page") { turnPage(-1) }
    private val next = ReaderIcon(activity, ReaderIcon.Glyph.NEXT, "Next page") { turnPage(1) }
    private var readAloud: BookReadAloud? = null
    private lateinit var readAloudBtn: TextView
    private lateinit var narratorDock: LinearLayout
    private lateinit var narratorStatus: TextView
    private lateinit var narratorBatchBtn: TextView
    private lateinit var narratorSeekRow: LinearLayout
    private lateinit var narratorSeekBar: SeekBar
    private lateinit var narratorTimeLabel: TextView
    private lateinit var narratorPlayBtn: TextView
    private lateinit var narratorSpeedBtn: TextView
    private lateinit var narratorVoiceBtn: TextView
    private var activeHighlightSpan: android.text.style.BackgroundColorSpan? = null
    private val userHighlightSpans = mutableListOf<android.text.style.BackgroundColorSpan>()
    private var lastHighlightTone: HighlightTone = HighlightTone.AMBER
    private var currentRenderedFile: java.io.File? = null
    private var autoNarrateNextChapter = false
    private var chapterPlayer: android.media.MediaPlayer? = null
    private var chapterRenderCancel = java.util.concurrent.atomic.AtomicBoolean(false)
    private val chapterRenderExecutor = Executors.newSingleThreadExecutor()
    private val seekTicker = object : Runnable {
        override fun run() {
            val mp = chapterPlayer
            if (!disposed && mp != null && runCatching { mp.isPlaying }.getOrDefault(false)) {
                val pos = runCatching { mp.currentPosition }.getOrDefault(0)
                val dur = runCatching { mp.duration }.getOrDefault(1).coerceAtLeast(1)
                narratorSeekBar.max = dur
                narratorSeekBar.progress = pos
                narratorTimeLabel.text = "${formatMmSs(pos)} / ${formatMmSs(dur)}"
                view.postDelayed(this, 400)
            }
        }
    }

    private var pagination: Pagination? = null

    private data class Pagination(
        val layout: android.text.Layout?,
        val viewport: Int,
        val height: Int,
        val topPadding: Int,
        val pages: ReflowPages,
    )

    private fun pages(): ReflowPages {
        val layout = manuscript.layout
        val viewport = scroll.height
        val height = manuscript.height
        val topPadding = manuscript.totalPaddingTop
        pagination?.let {
            if (it.layout === layout && it.viewport == viewport && it.height == height && it.topPadding == topPadding) {
                return it.pages
            }
        }
        val align: ((Int) -> Int)? = layout?.let { textLayout ->
            { limit -> topPadding + textLayout.getLineTop(textLayout.getLineForVertical(limit - topPadding)) }
        }
        val pages = ReflowPages(height, viewport, manuscript.lineHeight, align)
        pagination = Pagination(layout, viewport, height, topPadding, pages)
        return pages
    }

    val view = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        setBackgroundColor(BookStyle.background)
        setPadding(activity.dp(12), 0, activity.dp(12), 0)
    }

    init {
        val toolbar = LinearLayout(activity).apply { gravity = Gravity.CENTER_VERTICAL }
        toolbar.addView(activity.readerBack("Back to books", BookStyle.ink, BookStyle.surface, ::dismiss),
            LinearLayout.LayoutParams(-2, activity.dp(48)))
        toolbar.addView(activity.text(displayTitle, 19f, BookStyle.ink, "serif").apply {
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            isAccessibilityHeading = true
        }, LinearLayout.LayoutParams(0, -2, 1f).apply {
            marginStart = activity.dp(10)
            marginEnd = activity.dp(8)
        })
        readAloudBtn = activity.text("🔊", 18f, BookStyle.accent, "sans-serif-medium").apply {
            gravity = Gravity.CENTER
            contentDescription = "Read aloud"
            background = activity.pressable(BookStyle.surface, 12)
            setOnClickListener { toggleReadAloud() }
        }
        toolbar.addView(readAloudBtn, LinearLayout.LayoutParams(activity.dp(44), activity.dp(48)).apply {
            marginEnd = activity.dp(6)
        })
        toolbar.addView(action("Aa", "Text and reading options", ::options),
            LinearLayout.LayoutParams(activity.dp(48), activity.dp(48)))
        view.addView(toolbar, LinearLayout.LayoutParams(-1, -2).apply { topMargin = activity.dp(8) })
        val readingStage = object : android.widget.FrameLayout(activity) {
            override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
                if (rulerEnabled && (ev.actionMasked == MotionEvent.ACTION_DOWN || ev.actionMasked == MotionEvent.ACTION_MOVE)) {
                    rulerCenterY = ev.y
                    rulerOverlay.invalidate()
                }
                return super.dispatchTouchEvent(ev)
            }
        }
        readingStage.addView(scroll, android.widget.FrameLayout.LayoutParams(-1, -1))
        readingStage.addView(rulerOverlay, android.widget.FrameLayout.LayoutParams(-1, -1))
        view.addView(readingStage, LinearLayout.LayoutParams(-1, 0, 1f))
        narratorDock = buildNarratorDock()
        view.addView(narratorDock, LinearLayout.LayoutParams(-1, -2).apply {
            topMargin = activity.dp(4)
            bottomMargin = activity.dp(4)
        })
        val navigation = LinearLayout(activity).apply { gravity = Gravity.CENTER_VERTICAL }
        navigation.addView(previous, LinearLayout.LayoutParams(activity.dp(48), activity.dp(48)))
        val location = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            minimumHeight = activity.dp(48)
            isFocusable = true
            setOnClickListener { chooseChapter() }
            setOnLongClickListener { openChapterScrubber(); true }
            addView(pageCaption, LinearLayout.LayoutParams(-1, -2))
            addView(chapterCaption, LinearLayout.LayoutParams(-1, -2))
        }
        navigation.addView(location, LinearLayout.LayoutParams(0, -2, 1f).apply {
            marginStart = activity.dp(6)
            marginEnd = activity.dp(6)
        })
        scroll.setOnScrollChangeListener { _, _, y, _, oldY ->
            if (y != oldY) landingCharacter = null
            if (loaded) updateLocation()
        }
        scroll.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> if (loaded) updateLocation() }
        navigation.addView(next, LinearLayout.LayoutParams(activity.dp(48), activity.dp(48)))
        view.addView(navigation, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = activity.dp(7) })
        NarratorEngineStore.prewarmAsync(activity)
        view.post { if (!disposed) show(chapter, startOffset) }
    }

    fun checkpoint() {
        if (loaded) save(chapter, -(landingCharacter ?: visibleCharacter()) - 1)
    }

    fun dismiss() {
        checkpoint()
        release()
        closed()
    }

    fun release() {
        disposed = true
        stopAutoScroll()
        stopChapterAudio()
        chapterRenderCancel.set(true)
        chapterRenderExecutor.shutdownNow()
        readAloud?.shutdown()
        readAloud = null
        active?.cancel(true)
        worker.shutdownNow()
    }

    private fun toggleReadAloud() {
        if (!loaded) return
        if (chapterPlayer != null || chapterRenderCancel.get().not() && narratorDock.visibility == View.VISIBLE && readAloud?.isSpeakingOrPaused != true) {
            stopChapterAudio()
            chapterRenderCancel.set(true)
            readAloud?.stop()
            clearSentenceHighlight()
            narratorDock.visibility = View.GONE
            readAloudBtn.text = "🔊"
            return
        }
        val engine = ensureNarrator()
        if (engine.isSpeakingOrPaused) {
            engine.stop()
            clearSentenceHighlight()
            narratorDock.visibility = View.GONE
            return
        }
        val text = manuscript.text?.toString().orEmpty()
        if (text.isBlank()) return
        narratorDock.visibility = View.VISIBLE
        if (engine.engine == NarratorEngine.AI_SERVER) {
            startChapterBatchRender(text)
            return
        }
        // If this chapter was already batch-rendered to a cached audiobook file, play it instantly!
        val cached = ChapterAudiobookRenderer.findCachedChapter(activity, text, engine.engine.id, engine.voiceId.toString())
        if (cached != null) {
            playRenderedChapterFile(cached, "${engine.currentVoiceLabel} · Cached Audiobook")
        } else {
            narratorSeekRow.visibility = View.GONE
            engine.startFrom(text, visibleCharacter())
        }
    }

    private fun ensureNarrator(): BookReadAloud {
        readAloud?.let { return it }
        return BookReadAloud(
            context = activity,
            onStateChanged = { state ->
                activity.runOnUiThread {
                    if (disposed) return@runOnUiThread
                    if (chapterPlayer != null) return@runOnUiThread
                    val active = state != NarratorState.IDLE
                    readAloudBtn.text = if (active) "■" else "🔊"
                    readAloudBtn.contentDescription = if (active) "Stop audiobook narrator" else "Read aloud"
                    narratorDock.visibility = if (active) View.VISIBLE else View.GONE
                    narratorPlayBtn.text = when (state) {
                        NarratorState.PLAYING -> "❚❚"
                        NarratorState.LOADING -> "…"
                        else -> "▶\uFE0E"
                    }
                    if (state == NarratorState.LOADING) {
                        val eng = readAloud?.engine?.label ?: "Neural"
                        narratorStatus.text = "Starting $eng narrator…"
                    } else if (state == NarratorState.IDLE) {
                        clearSentenceHighlight()
                    }
                    syncNarratorButtons()
                }
            },
            onSegmentChanged = { segment, idx, total ->
                activity.runOnUiThread {
                    if (disposed || chapterPlayer != null) return@runOnUiThread
                    if (segment == null) {
                        clearSentenceHighlight()
                    } else {
                        val eng = readAloud
                        val modeTag = eng?.engine?.label ?: "Supertonic 3"
                        val voiceName = eng?.currentVoiceLabel ?: "Clara"
                        narratorStatus.text = "🎙 $voiceName · $modeTag · ${idx + 1}/$total"
                        highlightSentence(segment)
                    }
                }
            },
            onChapterFinished = {
                activity.runOnUiThread {
                    if (disposed) return@runOnUiThread
                    clearSentenceHighlight()
                    if (chapter + 1 < book.chapterCount) {
                        autoNarrateNextChapter = true
                        checkpoint()
                        show(chapter + 1, 0, pageDirection = 1)
                    } else {
                        narratorDock.visibility = View.GONE
                    }
                }
            },
        ).also { readAloud = it }
    }

    private fun buildNarratorDock(): LinearLayout {
        val dock = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            setPadding(activity.dp(10), activity.dp(8), activity.dp(10), activity.dp(8))
            background = ReaderStyle.run { activity.surface(BookStyle.surface, 14, BookStyle.accent) }
        }
        val headerRow = LinearLayout(activity).apply { gravity = Gravity.CENTER_VERTICAL }
        narratorStatus = activity.text("🎙 Supertonic 3 Narrator", 12f, BookStyle.muted, "sans-serif-medium").apply {
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        headerRow.addView(narratorStatus, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = activity.dp(8) })
        narratorBatchBtn = activity.text("🎧 Chapter", 12f, BookStyle.accent, "sans-serif-medium").apply {
            gravity = Gravity.CENTER
            contentDescription = "Convert full chapter to seekable audiobook"
            setPadding(activity.dp(10), activity.dp(4), activity.dp(10), activity.dp(4))
            background = activity.pressable(BookStyle.background, 10)
            setOnClickListener {
                val readyFile = currentRenderedFile
                if (readyFile != null && readyFile.isFile && saveChapterToAudiobooks != null) {
                    val chTitle = "$displayTitle — ${book.chapterName(chapter)}"
                    AlertDialog.Builder(activity).setTitle("Chapter audiobook ready")
                        .setItems(arrayOf("Save chapter to Audiobooks shelf", "Re-render chapter")) { _, idx ->
                            if (idx == 0) {
                                saveChapterToAudiobooks.invoke(readyFile, chTitle)
                            } else {
                                currentRenderedFile = null
                                val text = manuscript.text?.toString().orEmpty()
                                if (text.isNotBlank()) startChapterBatchRender(text)
                            }
                        }.setNegativeButton("Close", null).inkShow(DialogPalette.Book)
                    return@setOnClickListener
                }
                val text = manuscript.text?.toString().orEmpty()
                if (text.isNotBlank()) startChapterBatchRender(text)
            }
        }
        headerRow.addView(narratorBatchBtn, LinearLayout.LayoutParams(-2, -2))
        dock.addView(headerRow, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = activity.dp(6) })

        narratorSeekRow = LinearLayout(activity).apply {
            gravity = Gravity.CENTER_VERTICAL
            visibility = View.GONE
        }
        narratorSeekBar = SeekBar(activity).apply {
            progressTintList = ColorStateList.valueOf(BookStyle.accent)
            thumbTintList = ColorStateList.valueOf(BookStyle.accent)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                    if (fromUser) runCatching { chapterPlayer?.seekTo(progress) }
                }
                override fun onStartTrackingTouch(sb: SeekBar?) {}
                override fun onStopTrackingTouch(sb: SeekBar?) {}
            })
        }
        narratorTimeLabel = activity.text("0:00 / 0:00", 11f, BookStyle.muted, "sans-serif-medium")
        narratorSeekRow.addView(narratorSeekBar, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = activity.dp(8) })
        narratorSeekRow.addView(narratorTimeLabel, LinearLayout.LayoutParams(-2, -2))
        dock.addView(narratorSeekRow, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = activity.dp(4) })

        val row = LinearLayout(activity).apply { gravity = Gravity.CENTER_VERTICAL }
        fun chip(label: String, desc: String, onClick: () -> Unit): TextView =
            activity.text(label, 14f, BookStyle.ink, "sans-serif-medium").apply {
                gravity = Gravity.CENTER
                contentDescription = desc
                setPadding(activity.dp(10), activity.dp(6), activity.dp(10), activity.dp(6))
                background = activity.pressable(BookStyle.background, 10)
                setOnClickListener { onClick() }
            }

        row.addView(chip("⏮", "Previous sentence or back 15s") {
            val mp = chapterPlayer
            if (mp != null) runCatching { mp.seekTo((mp.currentPosition - 15_000).coerceAtLeast(0)) }
            else readAloud?.skip(-1)
        }, LinearLayout.LayoutParams(activity.dp(40), activity.dp(38)).apply { marginEnd = activity.dp(6) })

        narratorPlayBtn = chip("❚❚", "Play or pause narration") {
            val mp = chapterPlayer
            if (mp != null) {
                if (mp.isPlaying) {
                    mp.pause()
                    narratorPlayBtn.text = "▶\uFE0E"
                } else {
                    mp.start()
                    narratorPlayBtn.text = "❚❚"
                    view.post(seekTicker)
                }
            } else {
                readAloud?.togglePause()
            }
        }.apply { setTextColor(BookStyle.accent) }
        row.addView(narratorPlayBtn, LinearLayout.LayoutParams(activity.dp(44), activity.dp(38)).apply { marginEnd = activity.dp(6) })

        row.addView(chip("⏭", "Next sentence or forward 15s") {
            val mp = chapterPlayer
            if (mp != null) runCatching { mp.seekTo((mp.currentPosition + 15_000).coerceAtMost(mp.duration)) }
            else readAloud?.skip(1)
        }, LinearLayout.LayoutParams(activity.dp(40), activity.dp(38)).apply { marginEnd = activity.dp(8) })

        narratorSpeedBtn = chip("1.0x", "Narration speed") { cycleNarratorSpeed() }
        row.addView(narratorSpeedBtn, LinearLayout.LayoutParams(-2, activity.dp(38)).apply { marginEnd = activity.dp(6) })

        narratorVoiceBtn = chip("🎙 Voice", "Choose narrator voice") { openVoiceStudio() }.apply {
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        row.addView(narratorVoiceBtn, LinearLayout.LayoutParams(0, activity.dp(38), 1f).apply { marginEnd = activity.dp(6) })

        row.addView(chip("🌙", "Sleep timer") { openNarratorSleepTimer() },
            LinearLayout.LayoutParams(activity.dp(38), activity.dp(38)).apply { marginEnd = activity.dp(6) })

        row.addView(chip("✕", "Close narrator") {
            autoNarrateNextChapter = false
            chapterRenderCancel.set(true)
            stopChapterAudio()
            readAloud?.stop()
            clearSentenceHighlight()
            narratorDock.visibility = View.GONE
            readAloudBtn.text = "🔊"
        }, LinearLayout.LayoutParams(activity.dp(38), activity.dp(38)))

        dock.addView(row, LinearLayout.LayoutParams(-1, -2))
        return dock
    }

    private fun startChapterBatchRender(chapterText: String) {
        val narrator = ensureNarrator()
        narrator.stop()
        stopChapterAudio()
        clearSentenceHighlight()
        chapterRenderCancel.set(true)
        val cancelFlag = java.util.concurrent.atomic.AtomicBoolean(false)
        chapterRenderCancel = cancelFlag

        narratorDock.visibility = View.VISIBLE
        narratorSeekRow.visibility = View.GONE
        readAloudBtn.text = "■"
        narratorPlayBtn.text = "…"
        narratorBatchBtn.text = "Rendering…"
        narratorStatus.text = "🎧 Batch-converting chapter (${narrator.engine.label})…"
        syncNarratorButtons()

        val selectedEngine = narrator.engine
        val selectedVoice = narrator.voiceId
        val labelPrefix = "${narrator.currentVoiceLabel} · ${selectedEngine.label}"

        chapterRenderExecutor.submit {
            val file = ChapterAudiobookRenderer.renderChapter(
                context = activity,
                chapterText = chapterText,
                engine = selectedEngine,
                voiceId = selectedVoice,
                cancelled = cancelFlag,
                onProgress = { done, total, msg ->
                    activity.runOnUiThread {
                        if (!disposed && !cancelFlag.get()) {
                            val pct = if (total > 0) (done * 100 / total) else 0
                            narratorStatus.text = "🎧 $msg ($pct%)"
                            narratorBatchBtn.text = "$pct%"
                        }
                    }
                },
            )
            activity.runOnUiThread {
                if (disposed || cancelFlag.get()) return@runOnUiThread
                if (file != null) {
                    playRenderedChapterFile(file, labelPrefix)
                } else {
                    narratorBatchBtn.text = "🎧 Chapter"
                    narratorStatus.text = "Could not render chapter — check AI Server settings or voice pack."
                    narratorPlayBtn.text = "▶"
                }
            }
        }
    }

    private fun playRenderedChapterFile(file: java.io.File, label: String) {
        stopChapterAudio()
        readAloud?.stop()
        val speed = readAloud?.speed ?: 1.0f
        try {
            val mp = android.media.MediaPlayer().apply {
                setAudioAttributes(
                    android.media.AudioAttributes.Builder()
                        .setUsage(android.media.AudioAttributes.USAGE_MEDIA)
                        .setContentType(android.media.AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build(),
                )
                setDataSource(file.absolutePath)
                prepare()
                runCatching { playbackParams = playbackParams.setSpeed(speed) }
                setOnCompletionListener {
                    activity.runOnUiThread {
                        if (disposed) return@runOnUiThread
                        stopChapterAudio()
                        if (chapter + 1 < book.chapterCount) {
                            autoNarrateNextChapter = true
                            checkpoint()
                            show(chapter + 1, 0, pageDirection = 1)
                        } else {
                            narratorPlayBtn.text = "▶"
                        }
                    }
                }
                start()
            }
            chapterPlayer = mp
            currentRenderedFile = file
            narratorDock.visibility = View.VISIBLE
            narratorSeekRow.visibility = View.VISIBLE
            narratorBatchBtn.text = if (saveChapterToAudiobooks != null) "✓ Save Audio" else "✓ Cached"
            narratorStatus.text = "🎧 $label"
            narratorPlayBtn.text = "❚❚"
            readAloudBtn.text = "■"
            syncNarratorButtons()
            view.post(seekTicker)
        } catch (e: Exception) {
            android.util.Log.e("InkFrameAudiobook", "MediaPlayer failed", e)
            activity.inkNotice("Unable to play rendered chapter audio.", DialogPalette.Book)
        }
    }

    private fun stopChapterAudio() {
        view.removeCallbacks(seekTicker)
        val mp = chapterPlayer
        chapterPlayer = null
        currentRenderedFile = null
        runCatching {
            if (mp?.isPlaying == true) mp.stop()
            mp?.release()
        }
        if (::narratorSeekRow.isInitialized) narratorSeekRow.visibility = View.GONE
        if (::narratorBatchBtn.isInitialized) narratorBatchBtn.text = "🎧 Chapter"
    }

    private fun formatMmSs(ms: Int): String {
        val totalSec = (ms / 1000).coerceAtLeast(0)
        return "%d:%02d".format(totalSec / 60, totalSec % 60)
    }

    private fun syncNarratorButtons() {
        val engine = readAloud ?: return
        narratorSpeedBtn.text = String.format(java.util.Locale.US, "%.2gx", engine.speed)
        narratorVoiceBtn.text = "🎙 ${engine.currentVoiceLabel.substringBefore(" (")}"
    }

    private fun cycleNarratorSpeed() {
        val engine = ensureNarrator()
        val speeds = listOf(0.85f, 1.0f, 1.15f, 1.25f, 1.4f, 1.6f, 1.85f, 2.0f)
        val idx = speeds.indexOfFirst { kotlin.math.abs(it - engine.speed) < 0.04f }
        val nextSpeed = speeds[(idx + 1) % speeds.size]
        val mp = chapterPlayer
        if (mp != null) {
            engine.speed = nextSpeed
            runCatching { mp.playbackParams = mp.playbackParams.setSpeed(nextSpeed) }
        } else {
            engine.applySpeed(nextSpeed)
        }
        syncNarratorButtons()
    }

    private fun openVoiceStudio() {
        val narrator = ensureNarrator()
        val supertonicOk = NarratorEngineStore.isSupertonicInstalled(activity)
        val kokoroOk = NarratorEngineStore.isKokoroInstalled(activity)
        val serverCfg = ChapterAudiobookRenderer.loadServerConfig(activity)

        val entries = mutableListOf<Pair<String, () -> Unit>>()
        if (supertonicOk) {
            NarratorEngineStore.supertonicVoices.forEach { v ->
                val mark = if (narrator.engine == NarratorEngine.SUPERTONIC && narrator.voiceId == v.id) "✓ " else ""
                entries += "${mark}⚡ ${v.name} — ${v.subtitle}" to {
                    stopChapterAudio()
                    narrator.applyVoice(NarratorEngine.SUPERTONIC, v.id)
                    syncNarratorButtons()
                }
            }
        }
        if (kokoroOk) {
            NarratorEngineStore.kokoroVoices.forEach { v ->
                val mark = if (narrator.engine == NarratorEngine.KOKORO && narrator.voiceId == v.id) "✓ " else ""
                entries += "$mark🎭 ${v.name} — ${v.subtitle}" to {
                    stopChapterAudio()
                    narrator.applyVoice(NarratorEngine.KOKORO, v.id)
                    syncNarratorButtons()
                }
            }
        }
        if (!AppEdition.isPlayStore) {
            val srvTag = when (serverCfg.mode) {
                "gemini" -> "Gemini Native TTS (${serverCfg.voice})"
                "openai" -> "AI Server (${serverCfg.model})"
                else -> "Not configured"
            }
            val srvMark = if (narrator.engine == NarratorEngine.AI_SERVER) "✓ " else ""
            entries += "${srvMark}☁️ AI Audiobook Server (Orpheus / Chatterbox / Gemini) · $srvTag" to {
                openAiServerDialog()
            }
        }
        val sysMark = if (narrator.engine == NarratorEngine.SYSTEM) "✓ " else ""
        entries += "${sysMark}Device Neural Voice (Android System)" to {
            stopChapterAudio()
            narrator.applyVoice(NarratorEngine.SYSTEM, 0)
            syncNarratorButtons()
        }

        AlertDialog.Builder(activity)
            .setTitle("Audiobook Voice Studio")
            .setItems(entries.map { it.first }.toTypedArray()) { _, which -> entries[which].second() }
            .setNegativeButton("Close", null)
            .inkShow(DialogPalette.Book)
    }

    private fun openAiServerDialog() {
        val current = ChapterAudiobookRenderer.loadServerConfig(activity)
        val body = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(activity.dp(20), activity.dp(8), activity.dp(20), activity.dp(4))
        }
        body.addView(activity.text(
            "Connect Gemini Native TTS (free AI Studio key) or any open-source OpenAI-compatible server (Orpheus-3B, Chatterbox, Kokoro-FastAPI) for full-chapter studio audiobooks.",
            13f, BookStyle.muted,
        ))
        val modes = arrayOf("Gemini Native TTS (Cloud)", "Open-Source / OpenAI Server (/v1/audio/speech)", "Offline On-Device Only")
        val modeKeys = arrayOf("gemini", "openai", "none")
        var selectedMode = modeKeys.indexOf(current.mode).coerceAtLeast(0)

        val modeBtn = activity.text("Engine: ${modes[selectedMode]}", 14f, BookStyle.accent, "sans-serif-medium").apply {
            setPadding(activity.dp(10), activity.dp(10), activity.dp(10), activity.dp(10))
            background = activity.pressable(BookStyle.surface, 10)
            setOnClickListener {
                selectedMode = (selectedMode + 1) % modes.size
                text = "Engine: ${modes[selectedMode]}"
            }
        }
        body.addView(modeBtn, LinearLayout.LayoutParams(-1, -2).apply { topMargin = activity.dp(10); bottomMargin = activity.dp(8) })

        val urlInput = EditText(activity).apply {
            hint = "Server URL (for Orpheus/Chatterbox/OpenAI)"
            setText(current.baseUrl)
            isSingleLine = true
        }
        val keyInput = EditText(activity).apply {
            hint = "API Key (Gemini / OpenAI / Optional for local)"
            setText(current.apiKey)
            isSingleLine = true
        }
        val modelInput = EditText(activity).apply {
            hint = "Model (e.g. gemini-2.5-flash-preview-tts or orpheus)"
            setText(current.model)
            isSingleLine = true
        }
        val voiceInput = EditText(activity).apply {
            hint = "Voice (e.g. Kore, Puck, tara, af_bella)"
            setText(current.voice)
            isSingleLine = true
        }
        listOf(urlInput, keyInput, modelInput, voiceInput).forEach {
            body.addView(it, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = activity.dp(6) })
        }

        AlertDialog.Builder(activity)
            .setTitle("AI Audiobook Server")
            .setView(body)
            .setPositiveButton("Save & Use") { _, _ ->
                val modeKey = modeKeys[selectedMode]
                ChapterAudiobookRenderer.saveServerConfig(
                    activity,
                    AiServerConfig(modeKey, urlInput.text.toString(), keyInput.text.toString(), modelInput.text.toString(), voiceInput.text.toString()),
                )
                val narrator = ensureNarrator()
                if (modeKey != "none") {
                    narrator.engine = NarratorEngine.AI_SERVER
                    syncNarratorButtons()
                    val text = manuscript.text?.toString().orEmpty()
                    if (text.isNotBlank()) startChapterBatchRender(text)
                } else {
                    narrator.engine = NarratorEngineStore.defaultEngine(activity)
                    syncNarratorButtons()
                }
            }
            .setNegativeButton("Cancel", null)
            .inkShow(DialogPalette.Book)
    }

    private fun openNarratorSleepTimer() {
        val engine = ensureNarrator()
        val labels = arrayOf("Off", "10 minutes", "15 minutes", "30 minutes", "45 minutes", "End of chapter")
        val values = intArrayOf(0, 10, 15, 30, 45, -1)
        AlertDialog.Builder(activity)
            .setTitle("Sleep timer (${engine.sleepTimerLabel()})")
            .setItems(labels) { _, which ->
                engine.setSleepTimer(values[which])
                activity.inkNotice("Sleep timer: ${labels[which]}", DialogPalette.Book)
            }
            .setNegativeButton("Close", null)
            .inkShow(DialogPalette.Book)
    }

    private fun highlightSentence(segment: NarrationSegment) {
        val current = manuscript.text ?: return
        val len = current.length
        val start = segment.rawStart.coerceIn(0, len)
        val end = segment.rawEnd.coerceIn(start, len)
        if (start >= end) return

        val spannable = (current as? android.text.Spannable) ?: android.text.SpannableString(current).also {
            manuscript.setText(it, TextView.BufferType.SPANNABLE)
        }
        activeHighlightSpan?.let { spannable.removeSpan(it) }
        val tint = (BookStyle.accent and 0x00FFFFFF) or 0x38000000
        val span = android.text.style.BackgroundColorSpan(tint)
        spannable.setSpan(span, start, end, android.text.Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
        activeHighlightSpan = span

        // Keep the spoken sentence visible in the viewport
        val targetY = offsetForCharacter(start)
        val viewTop = scroll.scrollY
        val viewBottom = viewTop + scroll.height - activity.dp(48)
        if (targetY < viewTop || targetY > viewBottom) {
            if (scrolling) {
                scroll.smoothScrollTo(0, (targetY - activity.dp(48)).coerceAtLeast(0))
            } else {
                val pages = pages()
                val pageIdx = pages.pageAt(targetY)
                scroll.scrollTo(0, pages.offsetOf(pageIdx))
                updateLocation()
            }
        }
    }

    private fun clearSentenceHighlight() {
        val spannable = manuscript.text as? android.text.Spannable ?: return
        activeHighlightSpan?.let { spannable.removeSpan(it) }
        activeHighlightSpan = null
    }

    private fun updateLocation() {
        val pages = pages()
        val page = pages.pageAt(scroll.scrollY)
        val currentOffset = visibleCharacter()
        val publisherPages = book.publisherPagesIn(chapter)
        val landing = landingCharacter
        val marker = landing?.let { character ->
            publisherPages.firstOrNull { anchors[it.fragment] == character }
        } ?: publisherPages.lastOrNull {
            val character = anchors[it.fragment]
            it.fragment == null || (character != null &&
                (character <= currentOffset || offsetForCharacter(character) <= scroll.scrollY))
        }
        val chapterFrac = if (pages.count <= 1) 1f else (page.toFloat() / (pages.count - 1).toFloat()).coerceIn(0f, 1f)
        val overallPct = BookAnnotations.overallBookPercent(chapter, book.chapterCount, chapterFrac)
        val fullText = manuscript.text?.toString().orEmpty()
        val minsLeft = if (fullText.isNotEmpty() && currentOffset < fullText.length) {
            BookAnnotations.estimateMinutesLeft(fullText.substring(currentOffset.coerceAtLeast(0)), wordsPerMinute = readingWpm)
        } else 0
        val statsSuffix = buildString {
            if (minsLeft > 0 && page + 1 < pages.count) append(" · ~${minsLeft}m left")
            append(" · $overallPct%")
        }
        pageCaption.text = (marker?.let { "Publisher page ${it.title}" }
            ?: "Page ${page + 1} of ${pages.count}") + statsSuffix
        val named = book.contents.lastOrNull { section ->
            section.spine == chapter && (section.fragment == null || (anchors[section.fragment] ?: Int.MAX_VALUE) <= currentOffset)
        }
        chapterCaption.text = named?.title ?: book.chapterName(chapter)
        previous.isEnabled = page > 0 || chapter > 0
        next.isEnabled = page + 1 < pages.count || chapter + 1 < book.chapterCount
    }

    fun handleVolumeKey(direction: Int): Boolean {
        if (disposed) return false
        if (scrolling) {
            val step = (scroll.height * 0.82f).toInt().coerceAtLeast(activity.dp(180))
            scroll.smoothScrollBy(0, step * direction)
            updateLocation()
            checkpoint()
        } else {
            turnPage(direction)
        }
        return true
    }

    private fun turnPage(delta: Int) {
        if (!loaded) {
            go(chapter + delta)
            return
        }
        val pages = pages()
        val target = pages.pageAt(scroll.scrollY) + delta
        if (target in 0 until pages.count) {
            scroll.scrollTo(0, pages.offsetOf(target))
            pageFeedback(delta)
            updateLocation()
            checkpoint()
        } else {
            val adjacent = chapter + delta
            if (adjacent !in 0 until book.chapterCount) return
            checkpoint()
            show(adjacent, pixelOffset = if (delta < 0) Int.MAX_VALUE else 0, pageDirection = delta)
        }
    }

    private fun chooseChapter() {
        val sections = book.contents
        val selected = sections.indexOfLast { it.spine == chapter &&
            (it.fragment == null || (anchors[it.fragment] ?: Int.MAX_VALUE) <= visibleCharacter()) }
        val dialog = AlertDialog.Builder(activity).setTitle("Contents")
            .setSingleChoiceItems(sections.map(EpubSection::title).toTypedArray(), selected) { dialog, index ->
                dialog.dismiss()
                val section = sections[index]
                checkpoint()
                show(section.spine, fragment = section.fragment)
            }.setNegativeButton("Close", null)
        if (book.publisherPages.isNotEmpty()) {
            dialog.setNeutralButton("Publisher pages") { _, _ -> choosePublisherPage() }
        }
        dialog.inkShow(DialogPalette.Book)
    }

    private fun choosePublisherPage() {
        val entries = book.publisherPages
        val body = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(activity.dp(24), activity.dp(8), activity.dp(24), activity.dp(4))
        }
        body.addView(activity.text("${entries.size} publisher page markers", 14f, BookStyle.muted))
        val input = EditText(activity).apply {
            isSingleLine = true
            hint = "Publisher page number"
            contentDescription = "Publisher page number"
            imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_GO
        }
        body.addView(input, LinearLayout.LayoutParams(-1, activity.dp(56)))
        val dialog = AlertDialog.Builder(activity).setTitle("Go to publisher page").setView(body)
            .setNegativeButton("Back") { _, _ -> chooseChapter() }
            .setPositiveButton("Go", null).inkShow(DialogPalette.Book)
        fun go() {
            val query = input.text.toString().trim()
            val target = entries.firstOrNull { it.title.equals(query, ignoreCase = true) }
            if (target == null) {
                input.error = "No publisher page with that number"
                return
            }
            dialog.dismiss()
            checkpoint()
            show(target.spine, fragment = target.fragment)
        }
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener { go() }
        input.setOnEditorActionListener { _, action, _ ->
            if (action != android.view.inputmethod.EditorInfo.IME_ACTION_GO) return@setOnEditorActionListener false
            go()
            true
        }
    }

    private fun visibleCharacter(): Int {
        val layout = manuscript.layout ?: return 0
        return layout.getLineStart(layout.getLineForVertical((scroll.scrollY - manuscript.totalPaddingTop).coerceAtLeast(0)))
    }

    private fun offsetForCharacter(character: Int): Int {
        val layout = manuscript.layout ?: return 0
        val char = character.coerceIn(0, manuscript.length())
        return layout.getLineTop(layout.getLineForOffset(char)) + manuscript.totalPaddingTop
    }

    private fun pageFeedback(direction: Int) {
        if (direction == 0 || scrolling || !ReaderStyle.motionAllowed) return
        manuscript.animate().cancel()
        manuscript.translationX = activity.dp(16).toFloat() * direction
        manuscript.alpha = .89f
        manuscript.animate().translationX(0f).alpha(1f).setDuration(115).start()
    }

    private fun go(target: Int) {
        if (target !in 0 until book.chapterCount || target == chapter) return
        checkpoint()
        show(target, 0)
    }

    private fun show(target: Int, pixelOffset: Int = 0, fragment: String? = null, 
                     character: Int? = null, pageDirection: Int = 0) {
        chapterRenderCancel.set(true)
        stopChapterAudio()
        readAloud?.stop()
        val request = ++generation
        active?.cancel(true)
        loaded = false
        landingCharacter = null
        pageCaption.text = ""
        chapterCaption.text = book.chapterName(target)
        previous.isEnabled = target > 0
        next.isEnabled = target < book.chapterCount - 1
        manuscript.text = "Opening chapter…"
        scroll.scrollTo(0, 0)
        active = worker.submit {
            val result = runCatching {
                book.chapter(target, activity.resources,
                    (view.width - activity.dp(68)).coerceAtLeast(activity.dp(140)))
            }
            activity.runOnUiThread {
                if (disposed || generation != request) return@runOnUiThread
                chapter = target
                loaded = result.isSuccess
                anchors = emptyMap()
                chapterFootnotes = emptyList()
                manuscript.text = result.getOrNull()?.let { spanned ->
                    android.text.SpannableString(spanned).apply {
                        val named = mutableMapOf<String, Int>()
                        val rawLinks = mutableListOf<ChapterFootnoteLink>()
                        getSpans(0, length, URLSpan::class.java).forEach { link ->
                            val s = getSpanStart(link).coerceAtLeast(0)
                            val e = getSpanEnd(link).coerceIn(s, length)
                            if (link.url.startsWith("inkframe-anchor:")) {
                                named[android.net.Uri.decode(link.url.removePrefix("inkframe-anchor:"))] = s
                            } else {
                                val frag = BookAnnotations.extractFootnoteFragment(link.url)
                                if (frag != null && e > s) {
                                    val label = subSequence(s, e).toString().trim().take(24)
                                    if (label.isNotEmpty()) rawLinks += ChapterFootnoteLink(s, e, label, frag)
                                }
                            }
                            removeSpan(link)
                        }
                        anchors = named
                        getSpans(0, length, android.text.style.ForegroundColorSpan::class.java).forEach(::removeSpan)
                        getSpans(0, length, android.text.style.BackgroundColorSpan::class.java).forEach(::removeSpan)
                        val resolvedLinks = rawLinks.filter { it.fragment in named }
                        chapterFootnotes = resolvedLinks
                        for (fn in resolvedLinks) {
                            setSpan(android.text.style.ForegroundColorSpan(BookStyle.accent), fn.start, fn.end, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                            setSpan(android.text.style.UnderlineSpan(), fn.start, fn.end, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                        }
                    }
                } ?: "This chapter couldn’t be opened."
                if (loaded) {
                    applyBionicMode()
                    applyChapterHighlights()
                    scroll.post {
                        if (!disposed && generation == request) {
                            val anchor = character ?: fragment?.let(anchors::get)
                                ?: pixelOffset.takeIf { it < 0 }?.let { -it - 1 }
                            val offset = anchor?.let(::offsetForCharacter) ?: pixelOffset
                            scroll.scrollTo(0, offset)
                            landingCharacter = anchor
                            pageFeedback(pageDirection)
                            updateLocation()
                            checkpoint()
                            if (autoNarrateNextChapter) {
                                autoNarrateNextChapter = false
                                val text = manuscript.text?.toString().orEmpty()
                                if (text.isNotBlank()) {
                                    narratorDock.visibility = View.VISIBLE
                                    ensureNarrator().startFrom(text, 0)
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    private fun options() {
        val highlightCount = loadAnnotations().size
        val highlightLabel = if (highlightCount > 0) "Highlights & notes ($highlightCount)" else "Highlights & notes"
        val scrollLabel = if (autoScrollPxPerTick > 0) "Auto-scroll · Active (Stop / Speed)" else "Auto-scroll (Teleprompter)"
        val ambienceLabel = AmbientSoundscapeEngine.activePresetLabel()
            ?.let { "Focus ambience · $it" } ?: "Focus ambience (Rain / Brown noise)"
        val menuItems = buildList<Pair<String, () -> Unit>> {
            add("Contents" to ::chooseChapter)
            add("Jump in chapter (Scrubber)" to ::openChapterScrubber)
            add("Typography, Bionic & Pace" to ::typography)
            add("Find in book" to ::findText)
            if (chapterFootnotes.isNotEmpty()) add("Footnotes in chapter (${chapterFootnotes.size})" to ::showChapterFootnotes)
            add(highlightLabel to ::annotationList)
            add("Export notes (Markdown)" to ::exportNotesMarkdown)
            add(scrollLabel to ::chooseAutoScroll)
            add(ambienceLabel to { AmbientSoundscapeEngine.showDialog(activity, DialogPalette.Book) })
            add("Bookmark this spot" to ::bookmark)
            add("Bookmarks" to ::bookmarkList)
            add("Reading log" to readingLog)
            add((if (scrolling) "Use page turns" else "Use continuous scrolling") to {
                stopAutoScroll()
                scrolling = !scrolling
                scroll.continuous = scrolling
                scroll.isVerticalScrollBarEnabled = scrolling
                saveScrolling(scrolling)
            })
            add("Page color" to ::choosePaper)
        }
        AlertDialog.Builder(activity).setTitle("Reading options")
            .setItems(menuItems.map { it.first }.toTypedArray()) { _, selection ->
                menuItems[selection].second()
            }.setNegativeButton("Close", null).inkShow(DialogPalette.Book)
    }

    private fun tryOpenFootnoteAtTap(viewX: Float, viewY: Float): Boolean {
        if (!loaded || chapterFootnotes.isEmpty()) return false
        val layout = manuscript.layout ?: return false
        val localX = (viewX - manuscript.left).coerceAtLeast(0f)
        val localY = (scroll.scrollY + viewY - manuscript.top).coerceAtLeast(0f)
        val offset = runCatching { manuscript.getOffsetForPosition(localX, localY) }.getOrDefault(-1)
        if (offset < 0 || layout.lineCount <= 0) return false
        val hit = chapterFootnotes.firstOrNull { offset in (it.start - 1)..(it.end + 1) } ?: return false
        previewFootnote(hit)
        return true
    }

    private fun previewFootnote(fn: ChapterFootnoteLink) {
        val text = manuscript.text ?: return
        val targetOffset = anchors[fn.fragment] ?: return
        val fullNote = BookAnnotations.extractFootnoteSnippet(text, targetOffset)
        AlertDialog.Builder(activity)
            .setTitle("Footnote ${fn.label}")
            .setMessage(fullNote.ifBlank { "No preview text available." })
            .setNegativeButton("Stay on page", null)
            .setPositiveButton("Jump to footnote") { _, _ ->
                scroll.scrollTo(0, offsetForCharacter(targetOffset))
                updateLocation()
                checkpoint()
            }
            .inkShow(DialogPalette.Book)
    }

    private fun showChapterFootnotes() {
        val text = manuscript.text ?: return
        val items = chapterFootnotes.distinctBy { it.fragment }
        if (items.isEmpty()) return
        val previews = items.map { fn ->
            val targetOffset = anchors[fn.fragment] ?: 0
            val snippet = BookAnnotations.extractFootnoteSnippet(text, targetOffset, maxChars = 140)
            "[${fn.label}] ${snippet.ifBlank { "Footnote #${fn.fragment}" }}"
        }.toTypedArray()
        AlertDialog.Builder(activity)
            .setTitle("Footnotes in chapter (${items.size})")
            .setItems(previews) { _, idx -> previewFootnote(items[idx]) }
            .setNegativeButton("Close", null)
            .inkShow(DialogPalette.Book)
    }

    private fun applyBionicMode() {
        val current = manuscript.text ?: return
        val spannable = (current as? android.text.Spannable) ?: android.text.SpannableString(current).also {
            manuscript.setText(it, TextView.BufferType.SPANNABLE)
        }
        BionicReading.apply(spannable, bionicEnabled)
    }

    private fun stopAutoScroll() {
        autoScrollPxPerTick = 0
        scroll.removeCallbacks(autoScrollRunner)
    }

    private fun chooseAutoScroll() {
        val modes = listOf("Off" to 0, "Slow (relaxed)" to 1, "Medium (steady)" to 2, "Fast (brisk)" to 4)
        val cur = modes.indexOfFirst { it.second == autoScrollPxPerTick }.coerceAtLeast(0)
        AlertDialog.Builder(activity).setTitle("Auto-scroll teleprompter")
            .setSingleChoiceItems(modes.map { it.first }.toTypedArray(), cur) { d, idx ->
                val speedPx = modes[idx].second
                stopAutoScroll()
                if (speedPx > 0) {
                    if (!scrolling) {
                        scrolling = true
                        scroll.continuous = true
                        scroll.isVerticalScrollBarEnabled = true
                        saveScrolling(true)
                    }
                    autoScrollPxPerTick = speedPx
                    scroll.postDelayed(autoScrollRunner, 33L)
                    activity.inkNotice("Auto-scroll started · open options to stop", DialogPalette.Book)
                }
                d.dismiss()
            }.setNegativeButton("Close", null).inkShow(DialogPalette.Book)
    }

    private fun choosePaper() {
        val choices = BookPaper.entries
        AlertDialog.Builder(activity).setTitle("Page color")
            .setSingleChoiceItems(choices.map(BookPaper::label).toTypedArray(), paper.ordinal) { dialog, index ->
                paper = choices[index]
                scroll.setBackgroundColor(paper.background)
                manuscript.setTextColor(paper.ink)
                savePaper(paper)
                applyChapterHighlights()
                dialog.dismiss()
            }.setNegativeButton("Close", null).inkShow(DialogPalette.Book)
    }

    private fun isDarkPaper(): Boolean =
        androidx.core.graphics.ColorUtils.calculateLuminance(paper.background) < 0.45

    private fun applyChapterHighlights() {
        val current = manuscript.text ?: return
        val plain = current.toString()
        val spannable = (current as? android.text.Spannable) ?: android.text.SpannableString(current).also {
            manuscript.setText(it, TextView.BufferType.SPANNABLE)
        }
        userHighlightSpans.forEach(spannable::removeSpan)
        userHighlightSpans.clear()
        val dark = isDarkPaper()
        for (ann in loadAnnotations()) {
            if (ann.chapter != chapter) continue
            val range = BookAnnotations.resolveRange(plain, ann) ?: continue
            val s = range.first.coerceIn(0, spannable.length)
            val e = (range.last + 1).coerceIn(s, spannable.length)
            if (e > s) {
                val span = android.text.style.BackgroundColorSpan(HighlightTone.fromId(ann.color).spanColor(dark))
                spannable.setSpan(span, s, e, android.text.Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
                userHighlightSpans += span
            }
        }
    }

    private fun startNarrationAt(charOffset: Int) {
        if (!loaded) return
        val text = manuscript.text?.toString().orEmpty()
        if (text.isBlank()) return
        stopChapterAudio()
        narratorDock.visibility = View.VISIBLE
        narratorSeekRow.visibility = View.GONE
        ensureNarrator().startFrom(text, charOffset)
    }

    private fun createHighlight(start: Int, end: Int, quote: String, withNoteDialog: Boolean) {
        val ann = BookAnnotation(
            id = java.util.UUID.randomUUID().toString(),
            chapter = chapter,
            chapterTitle = book.chapterName(chapter),
            start = start,
            end = end,
            quote = quote.take(1200),
            color = lastHighlightTone.id,
        )
        if (!withNoteDialog) {
            saveAnnotations(loadAnnotations() + ann)
            applyChapterHighlights()
            activity.inkNotice("Highlighted passage", DialogPalette.Book)
        } else {
            editAnnotationDialog(ann, isNew = true)
        }
    }

    private fun editAnnotationDialog(target: BookAnnotation, isNew: Boolean) {
        var chosenTone = HighlightTone.fromId(target.color)
        val body = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(activity.dp(20), activity.dp(8), activity.dp(20), activity.dp(4))
        }
        body.addView(activity.text("“${target.quote.take(220)}${if (target.quote.length > 220) "…" else ""}”",
            13f, BookStyle.muted).apply { setTypeface(typeface, Typeface.ITALIC) })

        val toneRow = LinearLayout(activity).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, activity.dp(10), 0, activity.dp(8))
        }
        val toneButtons = mutableMapOf<HighlightTone, TextView>()
        fun syncToneRow() {
            toneButtons.forEach { (tone, btn) ->
                val active = tone == chosenTone
                btn.text = if (active) "✓ ${tone.label}" else tone.label
                btn.background = ReaderStyle.run {
                    activity.surface(tone.spanColor(isDarkPaper()), 10, if (active) BookStyle.accent else null)
                }
            }
        }
        HighlightTone.entries.forEachIndexed { idx, tone ->
            val chip = activity.text(tone.label, 12f, BookStyle.ink, "sans-serif-medium").apply {
                gravity = Gravity.CENTER
                setPadding(activity.dp(8), activity.dp(6), activity.dp(8), activity.dp(6))
                setOnClickListener {
                    chosenTone = tone
                    lastHighlightTone = tone
                    syncToneRow()
                }
            }
            toneButtons[tone] = chip
            toneRow.addView(chip, LinearLayout.LayoutParams(0, -2, 1f).apply {
                if (idx > 0) marginStart = activity.dp(6)
            })
        }
        syncToneRow()
        body.addView(toneRow)

        val noteInput = EditText(activity).apply {
            hint = "Write a note about this passage…"
            contentDescription = "Annotation note"
            setText(target.note)
            minLines = 2
            maxLines = 5
        }
        body.addView(noteInput, LinearLayout.LayoutParams(-1, -2))

        val builder = AlertDialog.Builder(activity)
            .setTitle(if (isNew) "Highlight & note" else "Edit note")
            .setView(body)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Save") { _, _ ->
                val updated = target.copy(note = noteInput.text.toString().trim().take(2000), color = chosenTone.id)
                val existing = loadAnnotations().filterNot { it.id == target.id }
                saveAnnotations(existing + updated)
                applyChapterHighlights()
                activity.inkNotice(if (updated.note.isNotEmpty()) "Note saved" else "Highlight saved", DialogPalette.Book)
            }
        if (!isNew) {
            builder.setNeutralButton("Delete") { _, _ ->
                saveAnnotations(loadAnnotations().filterNot { it.id == target.id })
                applyChapterHighlights()
                activity.inkNotice("Highlight removed", DialogPalette.Book)
            }
        }
        builder.inkShow(DialogPalette.Book)
    }

    private fun annotationList() {
        val items = loadAnnotations().sortedWith(compareBy<BookAnnotation> { it.chapter }.thenBy { it.start })
        val builder = AlertDialog.Builder(activity).setTitle("Highlights & notes").setNegativeButton("Close", null)
        if (items.isEmpty()) {
            builder.setMessage("Long-press any word in the book to select a passage and tap Highlight or Add note.")
            builder.inkShow(DialogPalette.Book)
            return
        }
        val labels = items.map { ann ->
            val ch = ann.chapterTitle.ifBlank { book.chapterName(ann.chapter.coerceIn(0, book.chapterCount - 1)) }
            val snippet = ann.quote.replace(Regex("\\s+"), " ").trim().take(72)
            val noteTag = if (ann.note.isNotBlank()) "\n📝 ${ann.note.take(60)}" else ""
            "$ch · “$snippet”$noteTag"
        }.toTypedArray()
        builder.setNeutralButton("Export Markdown") { _, _ -> exportNotesMarkdown() }
        builder.setItems(labels) { _, which ->
            val chosen = items[which]
            AlertDialog.Builder(activity).setTitle(chosen.chapterTitle.ifBlank { "Highlight" })
                .setMessage("“${chosen.quote}”" + if (chosen.note.isNotBlank()) "\n\nNote: ${chosen.note}" else "")
                .setPositiveButton("Jump here") { _, _ ->
                    checkpoint()
                    show(chosen.chapter.coerceIn(0, book.chapterCount - 1), character = chosen.start)
                }
                .setNeutralButton("Edit") { _, _ -> editAnnotationDialog(chosen, isNew = false) }
                .setNegativeButton("Back") { _, _ -> annotationList() }
                .inkShow(DialogPalette.Book)
        }
        builder.inkShow(DialogPalette.Book)
    }

    private fun exportNotesMarkdown() {
        val items = loadAnnotations()
        if (items.isEmpty()) {
            activity.inkNotice("Highlight a passage first to export notes.", DialogPalette.Book)
            return
        }
        val markdown = BookAnnotations.toMarkdown(displayTitle, items)
        AlertDialog.Builder(activity)
            .setTitle("Export ${items.size} ${if (items.size == 1) "highlight" else "highlights"}")
            .setMessage("Share or copy clean Markdown formatted for Obsidian, Notion, Readwise, or plain text archives.")
            .setNegativeButton("Close", null)
            .setNeutralButton("Copy Markdown") { _, _ ->
                val cm = activity.getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                cm.setPrimaryClip(android.content.ClipData.newPlainText("$displayTitle Notes", markdown))
                activity.inkNotice("Copied Markdown notes to clipboard", DialogPalette.Book)
            }
            .setPositiveButton("Share") { _, _ ->
                val share = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
                    type = "text/markdown"
                    putExtra(android.content.Intent.EXTRA_SUBJECT, "$displayTitle — Reading Notes")
                    putExtra(android.content.Intent.EXTRA_TEXT, markdown)
                }
                activity.startActivity(android.content.Intent.createChooser(share, "Export reading notes"))
            }
            .inkShow(DialogPalette.Book)
    }

    private fun typography() {
        val anchor = visibleCharacter()
        val controls = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(activity.dp(22), activity.dp(8), activity.dp(22), 0)
        }
        fun slider(label: String, minimum: Int, maximum: Int, value: Int) = SeekBar(activity).apply {
            max = maximum - minimum
            progress = value - minimum
            contentDescription = label
            progressTintList = ColorStateList.valueOf(BookStyle.accent)
            thumbTintList = ColorStateList.valueOf(BookStyle.accent)
            controls.addView(activity.text(label, 14f, BookStyle.ink))
            controls.addView(this, LinearLayout.LayoutParams(-1, activity.dp(46)))
        }
        val size = slider("Text size", 14, 34, fontSize.toInt())
        val spacing = slider("Line spacing", 0, 12, extraLineSpace)
        val margin = slider("Side margins", 12, 42, horizontalMargin)
        val wpmSlider = slider("Reading pace (140–460 WPM · now $readingWpm)", 140, 460, readingWpm)
        val sansChoice = android.widget.Switch(activity).apply {
            text = "Use sans-serif type"
            isChecked = sans
        }
        val bionicChoice = android.widget.Switch(activity).apply {
            text = "Bionic focus reading (bold word starts)"
            isChecked = bionicEnabled
        }
        val rulerChoice = android.widget.Switch(activity).apply {
            text = "Reading focus ruler (highlight line band)"
            isChecked = rulerEnabled
        }
        controls.addView(sansChoice, LinearLayout.LayoutParams(-1, activity.dp(48)).apply {
            topMargin = activity.dp(4)
        })
        controls.addView(bionicChoice, LinearLayout.LayoutParams(-1, activity.dp(48)))
        controls.addView(rulerChoice, LinearLayout.LayoutParams(-1, activity.dp(48)).apply {
            bottomMargin = activity.dp(12)
        })
        val scroller = ScrollView(activity).apply { addView(controls) }
        AlertDialog.Builder(activity).setTitle("Typography").setView(scroller)
            .setPositiveButton("Apply") { _, _ ->
                fontSize = (size.progress + 14).toFloat()
                extraLineSpace = spacing.progress
                horizontalMargin = margin.progress + 12
                sans = sansChoice.isChecked
                bionicEnabled = bionicChoice.isChecked
                rulerEnabled = rulerChoice.isChecked
                readingWpm = (wpmSlider.progress + 140).coerceIn(140, 460)
                rulerOverlay.visibility = if (rulerEnabled) View.VISIBLE else View.GONE
                rulerOverlay.invalidate()
                activity.getSharedPreferences("reader", Context.MODE_PRIVATE)
                    .edit()
                    .putBoolean("epub-bionic", bionicEnabled)
                    .putBoolean("epub-ruler", rulerEnabled)
                    .putInt("epub-wpm", readingWpm)
                    .apply()
                manuscript.textSize = fontSize
                manuscript.typeface = Typeface.create(if (sans) "sans-serif" else "serif", Typeface.NORMAL)
                manuscript.setLineSpacing(activity.dp(extraLineSpace).toFloat(), 1.12f)
                manuscript.setPadding(activity.dp(horizontalMargin), manuscript.paddingTop,
                    activity.dp(horizontalMargin), manuscript.paddingBottom)
                applyBionicMode()
                applyChapterHighlights()
                saveFont(fontSize)
                saveSans(sans)
                saveTypography(extraLineSpace, horizontalMargin)
                scroll.post {
                    if (!disposed && loaded) {
                        scroll.scrollTo(0, offsetForCharacter(anchor))
                        updateLocation()
                        checkpoint()
                    }
                }
            }.setNegativeButton("Cancel", null).inkShow(DialogPalette.Book)
    }

    private fun bookmark() {
        if (!loaded) return
        val existing = loadBookmarks()
        val anchor = "$chapter:${-(landingCharacter ?: visibleCharacter()) - 1}"
        saveBookmarks(if (anchor in existing) existing - anchor else existing + anchor)
        activity.inkNotice(if (anchor in existing) "Bookmark removed" else "Bookmark saved", DialogPalette.Book)
    }

    private fun bookmarkList() {
        val bookmarks = loadBookmarks().mapNotNull { key ->
            val page = key.substringBefore(':').toIntOrNull() ?: return@mapNotNull null
            val offset = key.substringAfter(':').toIntOrNull() ?: return@mapNotNull null
            Triple(key, page, offset).takeIf { page in 0 until book.chapterCount && offset != Int.MIN_VALUE }
        }.sortedWith(compareBy({ it.second }, { it.third >= 0 }, {
            val offset = it.third
            if (offset < 0) -offset - 1 else offset
        }))
        val dialog = AlertDialog.Builder(activity).setTitle("Bookmarks").setNegativeButton("Close", null)
        if (bookmarks.isEmpty()) {
            dialog.setMessage("No bookmarks in this book yet.")
        } else {
            val chapterNames = bookmarks.map { book.chapterName(it.second) }
            val nameCounts = chapterNames.groupingBy { it }.eachCount()
            val nameOccurrences = mutableMapOf<String, Int>()
            val labels = chapterNames.map { name ->
                if (nameCounts.getValue(name) == 1) name
                else {
                    val occurrence = nameOccurrences.getOrDefault(name, 0) + 1
                    nameOccurrences[name] = occurrence
                    "$name · Bookmark $occurrence"
                }
            }
            dialog.setItems(labels.toTypedArray()) { _, index ->
                val (key, target, offset) = bookmarks[index]
                AlertDialog.Builder(activity).setTitle(labels[index])
                    .setPositiveButton("Jump here") { _, _ ->
                        checkpoint()
                        show(target, offset)
                    }
                    .setNegativeButton("Back") { _, _ -> bookmarkList() }
                    .setNeutralButton("Remove") { _, _ ->
                        saveBookmarks(loadBookmarks() - key)
                        bookmarkList()
                    }
                    .inkShow(DialogPalette.Book)
            }
        }
        dialog.inkShow(DialogPalette.Book)
    }

    private fun findText() {
        if (!loaded) return
        val input = EditText(activity).apply {
            isSingleLine = true
            hint = "Search the book"
        }
        AlertDialog.Builder(activity).setTitle("Find in book").setView(input)
            .setPositiveButton("Find") { _, _ ->
                val query = input.text.toString().trim().take(120)
                if (query.isEmpty()) return@setPositiveButton
                val wait = AlertDialog.Builder(activity).setTitle("Finding text")
                    .setMessage("Searching the book…").setNegativeButton("Cancel", null).inkShow(DialogPalette.Book)
                val search = worker.submit {
                    val results = runCatching { book.search(query) }.getOrDefault(emptyList())
                    activity.runOnUiThread {
                        if (disposed || !wait.isShowing) return@runOnUiThread
                        wait.dismiss()
                        val dialog = AlertDialog.Builder(activity).setTitle("Search results").setNegativeButton("Close", null)
                        if (results.isEmpty()) dialog.setMessage("No matching text in this book.")
                        else dialog.setItems(results.map { "${book.chapterName(it.spine)} · ${it.excerpt}" }.toTypedArray()) { _, which ->
                            val hit = results[which]
                            checkpoint()
                            show(hit.spine, character = hit.offset)
                        }
                        dialog.inkShow(DialogPalette.Book)
                    }
                }
                wait.getButton(AlertDialog.BUTTON_NEGATIVE).setOnClickListener { search.cancel(true); wait.dismiss() }
                wait.setOnCancelListener { search.cancel(true) }
            }.setNegativeButton("Cancel", null).inkShow(DialogPalette.Book)
    }

    private fun openChapterScrubber() {
        if (!loaded) return
        val pages = pages()
        val total = pages.count.coerceAtLeast(1)
        val current = pages.pageAt(scroll.scrollY).coerceIn(0, total - 1)
        val body = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(activity.dp(22), activity.dp(10), activity.dp(22), activity.dp(8))
        }
        val preview = activity.text("Page ${current + 1} of $total (${((current + 1) * 100) / total}%)", 16f, BookStyle.ink, "serif").apply {
            gravity = Gravity.CENTER
        }
        var chosenPage = current
        val bar = SeekBar(activity).apply {
            max = (total - 1).coerceAtLeast(1)
            progress = current
            progressTintList = ColorStateList.valueOf(BookStyle.accent)
            thumbTintList = ColorStateList.valueOf(BookStyle.accent)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, value: Int, fromUser: Boolean) {
                    chosenPage = value.coerceIn(0, total - 1)
                    val pct = ((chosenPage + 1) * 100) / total
                    preview.text = "Page ${chosenPage + 1} of $total ($pct%)"
                }
                override fun onStartTrackingTouch(sb: SeekBar?) = Unit
                override fun onStopTrackingTouch(sb: SeekBar?) = Unit
            })
        }
        body.addView(preview, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = activity.dp(10) })
        body.addView(bar, LinearLayout.LayoutParams(-1, activity.dp(46)))
        AlertDialog.Builder(activity)
            .setTitle(book.chapterName(chapter))
            .setView(body)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Jump") { _, _ ->
                scroll.scrollTo(0, pages.offsetOf(chosenPage))
                updateLocation()
                checkpoint()
            }
            .inkShow(DialogPalette.Book)
    }

    private fun action(label: String, description: String, click: () -> Unit): View =
        activity.text(label, 16f, BookStyle.accent, "sans-serif-medium").apply {
            gravity = Gravity.CENTER
            contentDescription = description
            background = activity.pressable(BookStyle.surface, 12)
            setOnClickListener { click() }
        }

    companion object {
        private const val MENU_HIGHLIGHT = 0x5101
        private const val MENU_ADD_NOTE = 0x5102
        private const val MENU_READ_HERE = 0x5103
        private const val MENU_DEFINE = 0x5104
        private const val MENU_TRANSLATE = 0x5105
    }
}


private class PageSurface(
    context: Context,
    private val turn: (Int) -> Unit,
    private val menu: () -> Unit,
    private val onTapAt: (Float, Float) -> Boolean = { _, _ -> false },
) : ScrollView(context) {
    var continuous = false
    private val slop = ViewConfiguration.get(context).scaledTouchSlop
    private var downX = 0f
    private var downY = 0f
    private var multiTouch = false

    override fun onInterceptTouchEvent(event: MotionEvent): Boolean =
        if (continuous) super.onInterceptTouchEvent(event) else false

    override fun onTouchEvent(event: MotionEvent): Boolean =
        if (continuous) super.onTouchEvent(event) else true

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        if (continuous) {
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> { downX = event.x; downY = event.y; multiTouch = false }
                MotionEvent.ACTION_POINTER_DOWN -> multiTouch = true
                MotionEvent.ACTION_UP -> if (!multiTouch) {
                    val tap = kotlin.math.abs(event.x - downX) < slop &&
                        kotlin.math.abs(event.y - downY) < slop &&
                        event.eventTime - event.downTime < ViewConfiguration.getLongPressTimeout()
                    if (tap && onTapAt(event.x, event.y)) {
                        val cancelled = MotionEvent.obtain(event).apply { action = MotionEvent.ACTION_CANCEL }
                        super.dispatchTouchEvent(cancelled)
                        cancelled.recycle()
                        return true
                    }
                }
            }
            return super.dispatchTouchEvent(event)
        }
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = event.x
                downY = event.y
                multiTouch = false
            }
            MotionEvent.ACTION_POINTER_DOWN -> multiTouch = true
            MotionEvent.ACTION_UP -> if (!multiTouch) {
                val dx = event.x - downX
                val dy = event.y - downY
                val horizontal = kotlin.math.abs(dx) >= maxOf(slop * 3f, width * .10f) &&
                    kotlin.math.abs(dx) > kotlin.math.abs(dy) * 1.3f
                val tap = kotlin.math.abs(dx) < slop && kotlin.math.abs(dy) < slop &&
                    event.eventTime - event.downTime < ViewConfiguration.getLongPressTimeout()
                if (horizontal || tap) {
                    val cancelled = MotionEvent.obtain(event).apply { action = MotionEvent.ACTION_CANCEL }
                    super.dispatchTouchEvent(cancelled)
                    cancelled.recycle()
                    when {
                        horizontal -> turn(if (dx < 0) 1 else -1)
                        tap && onTapAt(event.x, event.y) -> Unit
                        event.x < width * .24f -> turn(-1)
                        event.x > width * .76f -> turn(1)
                        else -> menu()
                    }
                    return true
                }
            }
        }
        return super.dispatchTouchEvent(event)
    }
}
