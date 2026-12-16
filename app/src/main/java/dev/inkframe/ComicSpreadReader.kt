package dev.inkframe

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.view.Gravity
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import dev.inkframe.ReaderStyle.dp
import dev.inkframe.ReaderStyle.pressable
import dev.inkframe.ReaderStyle.readerBack
import dev.inkframe.ReaderStyle.text
import java.util.concurrent.Executors
import java.util.concurrent.Future

internal class ComicSpreadReader(
    context: Context,
    private val book: Comic,
    private val rtl: Boolean,
    initialPage: Int,
    private var initialImage: Bitmap?,
    private val savePage: (Int) -> Unit,
    showBookmarks: (Int) -> Unit,
    showPages: (Int) -> Unit,
    leave: () -> Unit,
    filterPreset: ComicFilterPreset = ComicFilterPreset.ORIGINAL,
    dimPercent: Int = 0,
) {
    private val worker = Executors.newSingleThreadExecutor()
    private var job: Future<*>? = null
    private var request = 0
    private val index = ComicSpreadIndex(book.pageCount)
    private var current: ComicSpread? = null
    private var loading = false
    private var shown = initialPage
    private var closed = false
    private val title = context.text("", 14f).apply { gravity = Gravity.CENTER }
    private val previous = ReaderIcon(context, ReaderIcon.Glyph.PREVIOUS, if (rtl) "Next spread" else "Previous spread") {
        turn(if (rtl) 1 else -1)
    }
    private val next = ReaderIcon(context, ReaderIcon.Glyph.NEXT, if (rtl) "Previous spread" else "Next spread") {
        turn(if (rtl) -1 else 1)
    }
    private val leftPage = pageImage(context)
    private val rightPage = pageImage(context)
    private lateinit var viewport: SpreadViewport
    private val zoomAction = context.text("Zoom", 14f, ReaderStyle.INK, "sans-serif-medium").apply {
        gravity = Gravity.CENTER
        background = context.pressable(ReaderStyle.SURFACE, 10)
        contentDescription = "Zoom in"
        setOnClickListener { viewport.toggleZoom() }
    }
    val view = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        setBackgroundColor(ReaderStyle.CHROME)
    }

    init {
        val cf = ComicColorFilter.toColorFilter(filterPreset, dimPercent)
        leftPage.colorFilter = cf
        rightPage.colorFilter = cf
        val toolbar = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
        toolbar.addView(context.readerBack("Back to shelf", ReaderStyle.INK, ReaderStyle.SURFACE, leave),
            LinearLayout.LayoutParams(-2, context.dp(48)))
        toolbar.addView(title, LinearLayout.LayoutParams(0, -2, 1f))
        toolbar.addView(context.text("Bookmarks", 14f, ReaderStyle.INK, "sans-serif-medium").apply {
            gravity = Gravity.CENTER
            setPadding(context.dp(8), 0, context.dp(8), 0)
            background = context.pressable(ReaderStyle.SURFACE, 10)
            setOnClickListener { showBookmarks(shown) }
        }, LinearLayout.LayoutParams(-2, context.dp(48)))
        toolbar.addView(context.text("Page view", 14f, ReaderStyle.INK, "sans-serif-medium").apply {
            gravity = Gravity.CENTER
            minimumWidth = context.dp(88)
            background = context.pressable(ReaderStyle.SURFACE, 10)
            setOnClickListener { showPages(shown) }
        }, LinearLayout.LayoutParams(-2, context.dp(48)))
        val canvas = LinearLayout(context).apply {
            setBackgroundColor(Color.BLACK)
            layoutDirection = View.LAYOUT_DIRECTION_LTR
            addView(leftPage, LinearLayout.LayoutParams(0, -1, 1f))
            addView(rightPage, LinearLayout.LayoutParams(0, -1, 1f))
        }
        viewport = SpreadViewport(context, canvas, { direction -> turn(if (rtl) -direction else direction) }) { zoomed ->
            val description = if (zoomed) "Reset zoom" else "Zoom in"
            if (zoomAction.contentDescription != description) {
                zoomAction.contentDescription = description
                zoomAction.text = if (zoomed) "Reset" else "Zoom"
            }
        }.apply { setBackgroundColor(Color.BLACK) }
        val controls = LinearLayout(context).apply {
            gravity = Gravity.CENTER
            layoutDirection = View.LAYOUT_DIRECTION_LTR
            addView(previous, LinearLayout.LayoutParams(context.dp(64), context.dp(48)))
            addView(zoomAction, LinearLayout.LayoutParams(context.dp(72), context.dp(48)))
            addView(next, LinearLayout.LayoutParams(context.dp(64), context.dp(48)))
        }
        view.addView(toolbar)
        view.addView(viewport, LinearLayout.LayoutParams(-1, 0, 1f))
        view.addView(controls)
        load(initialPage)
    }

    private fun pageImage(context: Context) = ImageView(context).apply {
        scaleType = ImageView.ScaleType.FIT_CENTER
    }

    private fun turn(direction: Int) {
        val spread = current ?: return
        if (loading) return
        val page = if (direction < 0) spread.previous ?: return else spread.next
        if (page < book.pageCount) load(page)
    }

    private fun enableControls() {
        val back = !loading && current?.previous != null
        val forward = !loading && (current?.next ?: book.pageCount) < book.pageCount
        zoomAction.isEnabled = !loading && current != null
        previous.isEnabled = if (rtl) forward else back
        next.isEnabled = if (rtl) back else forward
    }

    private fun load(anchor: Int) {
        loading = true
        val token = ++request
        job?.cancel(true)
        val firstImage = initialImage
        initialImage = null
        val edge = view.resources.displayMetrics.run { maxOf(widthPixels, heightPixels) }.coerceIn(1024, 2880)
        enableControls()
        title.text = "Opening pages…"
        job = worker.submit {
            val result = runCatching {
                val spread = book.withWidePages { isWide -> index.containing(anchor, isWide) }
                val start = spread.start
                val first = if (firstImage != null && anchor == start) firstImage else book.decode(start, edge)
                val second = if (spread.count == 1) null else if (firstImage != null && anchor == start + 1) firstImage
                    else book.decode(start + 1, edge)
                Triple(spread, first, second)
            }
            view.post {
                if (closed || token != request) return@post
                loading = false
                val (spread, first, second) = result.getOrNull() ?: run {
                    title.text = "Couldn’t open this spread"
                    enableControls()
                    return@post
                }
                current = spread
                viewport.resetZoom()
                enableControls()
                val start = spread.start
                rightPage.visibility = if (second == null) View.GONE else View.VISIBLE
                leftPage.setImageBitmap(if (rtl && second != null) second else first)
                rightPage.setImageBitmap(if (rtl && second != null) first else second)
                leftPage.contentDescription = "Comic page ${if (rtl && second != null) start + 2 else start + 1}"
                rightPage.contentDescription = "Comic page ${if (rtl) start + 1 else start + 2}"
                title.text = if (second == null) "Page ${start + 1} of ${book.pageCount}"
                    else "Pages ${start + 1}–${start + 2} of ${book.pageCount}"
                shown = anchor
                savePage(shown)
            }
        }
    }

    fun jumpToPage(target: Int) {
        load(target)
    }

    fun release() {
        closed = true
        worker.shutdownNow()
    }
}
