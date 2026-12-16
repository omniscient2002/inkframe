package dev.inkframe

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.AbsListView
import android.widget.BaseAdapter
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import dev.inkframe.ReaderStyle.dp
import dev.inkframe.ReaderStyle.readerBack
import dev.inkframe.ReaderStyle.pressable
import dev.inkframe.ReaderStyle.text
import java.util.concurrent.Executors
import java.util.concurrent.Future
import kotlin.math.roundToInt

/** Recycles page views and decodes only rows requested by the list. */
internal class ComicScrollReader(
    context: Context,
    private val book: Comic,
    initialPage: Int,
    initialImage: Bitmap,
    initialOffset: Float,
    private val savePage: (Int, Float) -> Unit,
    showBookmarks: (Int) -> Unit,
    showPages: (Int) -> Unit,
    leaveReader: () -> Unit,
    private val filterPreset: ComicFilterPreset = ComicFilterPreset.ORIGINAL,
    private val dimPercent: Int = 0,
) {
    private val worker = Executors.newSingleThreadExecutor()
    private var released = false
    private val cache = object : android.util.LruCache<Int, Bitmap>(24 * 1024 * 1024) {
        override fun sizeOf(key: Int, value: Bitmap) = value.allocationByteCount
    }
    private val location = context.text("", 14f).apply { gravity = Gravity.CENTER }
    private val list = ListView(context).apply {
        divider = null
        setBackgroundColor(Color.BLACK)
        isVerticalScrollBarEnabled = false
        clipToPadding = true
    }
    val page get() = list.firstVisiblePosition.coerceIn(0, book.pageCount - 1)
    val view = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        setBackgroundColor(ReaderStyle.CHROME)
    }

    init {
        cache.put(initialPage, initialImage)
        val toolbar = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
        toolbar.addView(context.readerBack("Back to shelf", ReaderStyle.INK, ReaderStyle.SURFACE, leaveReader),
            LinearLayout.LayoutParams(-2, context.dp(48)))
        toolbar.addView(location, LinearLayout.LayoutParams(0, -2, 1f))
        toolbar.addView(context.text("Bookmarks", 14f, ReaderStyle.INK, "sans-serif-medium").apply {
            gravity = Gravity.CENTER
            setPadding(context.dp(8), 0, context.dp(8), 0)
            background = context.pressable(ReaderStyle.SURFACE, 10)
            setOnClickListener { showBookmarks(page) }
        }, LinearLayout.LayoutParams(-2, context.dp(48)))
        toolbar.addView(context.text("Page view", 14f, ReaderStyle.INK, "sans-serif-medium").apply {
            gravity = Gravity.CENTER
            minimumWidth = context.dp(88)
            background = context.pressable(ReaderStyle.SURFACE, 10)
            setOnClickListener { showPages(page) }
        }, LinearLayout.LayoutParams(-2, context.dp(48)))
        view.addView(toolbar)
        view.addView(list, LinearLayout.LayoutParams(-1, 0, 1f))
        list.adapter = object : BaseAdapter() {
            override fun getCount() = book.pageCount
            override fun getItem(position: Int) = position
            override fun getItemId(position: Int) = position.toLong()
            override fun getView(position: Int, reused: View?, parent: ViewGroup): View =
                ((reused as? PageRow) ?: PageRow(context)).apply {
                    bind(position, parent.width.takeIf { it > 0 } ?: context.resources.displayMetrics.widthPixels)
                }
        }
        list.setOnScrollListener(object : AbsListView.OnScrollListener {
            override fun onScrollStateChanged(view: AbsListView?, state: Int) {
                if (state == AbsListView.OnScrollListener.SCROLL_STATE_IDLE) checkpoint()
            }

            override fun onScroll(view: AbsListView?, first: Int, visible: Int, total: Int) {
                location.text = "Page ${first + 1} of ${book.pageCount}"
            }
        })
        list.setSelection(initialPage)
        if (initialOffset > 0f) {
            list.addOnLayoutChangeListener(object : View.OnLayoutChangeListener {
                override fun onLayoutChange(
                    child: View, left: Int, top: Int, right: Int, bottom: Int,
                    oldLeft: Int, oldTop: Int, oldRight: Int, oldBottom: Int,
                ) {
                    if (child.width <= 0) return
                    list.removeOnLayoutChangeListener(this)
                    val height = rowHeight(initialImage, child.width)
                    val offset = (height * initialOffset).roundToInt().coerceIn(0, height - 1)
                    list.setSelectionFromTop(initialPage, -offset)
                }
            })
        }
    }

    fun jumpToPage(target: Int) {
        list.setSelectionFromTop(target, 0)
        savePage(target, 0f)
    }

    fun checkpoint() {
        val first = list.getChildAt(0) as? PageRow ?: return
        if (!first.ready || first.height <= 0) return
        val fraction = (-first.top.toFloat() / first.height).coerceIn(0f, 1f)
        savePage(page, fraction)
    }

    private fun rowHeight(bitmap: Bitmap, width: Int) =
        (width.toLong() * bitmap.height / bitmap.width).coerceIn(1L, 40_000L).toInt()

    fun trimCache() = cache.evictAll()

    fun release() {
        checkpoint()
        released = true
        worker.shutdownNow()
        cache.evictAll()
    }

    private inner class PageRow(context: Context) : FrameLayout(context) {
        private val image = ImageView(context).apply {
            scaleType = ImageView.ScaleType.FIT_CENTER
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            colorFilter = ComicColorFilter.toColorFilter(filterPreset, dimPercent)
        }
        private val status = context.text("", 14f, Color.WHITE).apply { gravity = Gravity.CENTER }
        val ready get() = status.visibility == View.GONE
        private var request: Future<*>? = null
        private var token = 0

        init {
            layoutParams = AbsListView.LayoutParams(-1, -2)
            addView(image, LayoutParams(-1, context.dp(480)))
            addView(status, LayoutParams(-1, -1))
        }

        fun bind(position: Int, width: Int) {
            request?.cancel(true)
            val current = ++token
            contentDescription = "Comic page ${position + 1}"
            cache.get(position)?.let {
                render(it, width)
                return
            }
            image.setImageDrawable(null)
            val placeholderHeight = (width * 1.45f).toInt()
            if (image.layoutParams.height != placeholderHeight) image.layoutParams = LayoutParams(-1, placeholderHeight)
            status.visibility = View.VISIBLE
            status.text = "Loading page ${position + 1}…"
            if (released) return
            request = worker.submit {
                val bitmap = runCatching { book.decode(position, 2880) }.getOrNull()
                view.post {
                    if (released || token != current) return@post
                    if (bitmap == null) status.text = "Couldn’t open page ${position + 1}"
                    else {
                        cache.put(position, bitmap)
                        render(bitmap, width)
                    }
                }
            }
        }

        private fun render(bitmap: Bitmap, width: Int) {
            val height = rowHeight(bitmap, width)
            if (image.layoutParams.height != height) image.layoutParams = LayoutParams(-1, height)
            image.setImageBitmap(bitmap)
            status.visibility = View.GONE
        }
    }
}
