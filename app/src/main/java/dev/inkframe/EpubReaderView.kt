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
    displayTitle: String,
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
    private var anchors = emptyMap<String, Int>()
    private var landingCharacter: Int? = null
    private val manuscript = activity.text("", fontSize, paper.ink, if (sans) "sans-serif" else "serif").apply {
        setLineSpacing(activity.dp(extraLineSpace).toFloat(), 1.12f)
        setPadding(activity.dp(horizontalMargin), activity.dp(20), activity.dp(horizontalMargin), activity.dp(30))
        setTextIsSelectable(true)
    }
    private val scroll = PageSurface(activity, ::turnPage, ::options).apply {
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
        toolbar.addView(action("Aa", "Text and reading options", ::options),
            LinearLayout.LayoutParams(activity.dp(48), activity.dp(48)))
        view.addView(toolbar, LinearLayout.LayoutParams(-1, -2).apply { topMargin = activity.dp(8) })
        view.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        val navigation = LinearLayout(activity).apply { gravity = Gravity.CENTER_VERTICAL }
        navigation.addView(previous, LinearLayout.LayoutParams(activity.dp(48), activity.dp(48)))
        val location = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            minimumHeight = activity.dp(48)
            isFocusable = true
            setOnClickListener { chooseChapter() }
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
        active?.cancel(true)
        worker.shutdownNow()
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
        pageCaption.text = marker?.let { "Publisher page ${it.title}" }
            ?: "Page ${page + 1} of ${pages.count} in chapter"
        val named = book.contents.lastOrNull { section ->
            section.spine == chapter && (section.fragment == null || (anchors[section.fragment] ?: Int.MAX_VALUE) <= currentOffset)
        }
        chapterCaption.text = named?.title ?: book.chapterName(chapter)
        previous.isEnabled = page > 0 || chapter > 0
        next.isEnabled = page + 1 < pages.count || chapter + 1 < book.chapterCount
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
                manuscript.text = result.getOrNull()?.let { spanned ->
                    android.text.SpannableString(spanned).apply {
                        val named = mutableMapOf<String, Int>()
                        getSpans(0, length, URLSpan::class.java).forEach { link ->
                            if (link.url.startsWith("inkframe-anchor:")) {
                                named[android.net.Uri.decode(link.url.removePrefix("inkframe-anchor:"))] = getSpanStart(link)
                            }
                            removeSpan(link)
                        }
                        anchors = named
                        getSpans(0, length, android.text.style.ForegroundColorSpan::class.java).forEach(::removeSpan)
                        getSpans(0, length, android.text.style.BackgroundColorSpan::class.java).forEach(::removeSpan)
                    }
                } ?: "This chapter couldn’t be opened."
                if (loaded) {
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
                        }
                    }
                }
            }
        }
    }

    private fun options() {
        AlertDialog.Builder(activity).setTitle("Reading options")
            .setItems(arrayOf("Contents", "Typography", "Find in book", "Bookmark this spot", "Bookmarks",
                "Reading log", if (scrolling) "Use page turns" else "Use continuous scrolling", "Page color")) { _, selection ->
                when (selection) {
                    0 -> chooseChapter()
                    1 -> typography()
                    2 -> findText()
                    3 -> bookmark()
                    4 -> bookmarkList()
                    5 -> readingLog()
                    6 -> {
                        scrolling = !scrolling
                        scroll.continuous = scrolling
                        scroll.isVerticalScrollBarEnabled = scrolling
                        saveScrolling(scrolling)
                    }
                    7 -> choosePaper()
                }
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
                dialog.dismiss()
            }.setNegativeButton("Close", null).inkShow(DialogPalette.Book)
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
        val sansChoice = android.widget.Switch(activity).apply {
            text = "Use sans-serif type"
            isChecked = sans
        }
        controls.addView(sansChoice, LinearLayout.LayoutParams(-1, activity.dp(48)))
        AlertDialog.Builder(activity).setTitle("Typography").setView(controls)
            .setPositiveButton("Apply") { _, _ ->
                fontSize = (size.progress + 14).toFloat()
                extraLineSpace = spacing.progress
                horizontalMargin = margin.progress + 12
                sans = sansChoice.isChecked
                manuscript.textSize = fontSize
                manuscript.typeface = Typeface.create(if (sans) "sans-serif" else "serif", Typeface.NORMAL)
                manuscript.setLineSpacing(activity.dp(extraLineSpace).toFloat(), 1.12f)
                manuscript.setPadding(activity.dp(horizontalMargin), manuscript.paddingTop,
                    activity.dp(horizontalMargin), manuscript.paddingBottom)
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

    private fun action(label: String, description: String, click: () -> Unit): View =
        activity.text(label, 16f, BookStyle.accent, "sans-serif-medium").apply {
            gravity = Gravity.CENTER
            contentDescription = description
            background = activity.pressable(BookStyle.surface, 12)
            setOnClickListener { click() }
        }
}


private class PageSurface(context: Context, private val turn: (Int) -> Unit,
                          private val menu: () -> Unit) : ScrollView(context) {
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
        if (continuous) return super.dispatchTouchEvent(event)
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
