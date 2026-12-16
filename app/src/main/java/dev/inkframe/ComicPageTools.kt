package dev.inkframe

import android.app.Activity
import android.app.AlertDialog
import android.graphics.Bitmap
import android.graphics.Color
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import dev.inkframe.ReaderStyle.dp
import dev.inkframe.ReaderStyle.pressable
import dev.inkframe.ReaderStyle.surface
import dev.inkframe.ReaderStyle.text
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs

internal data class PageCropRect(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
) {
    val widthFraction: Float get() = (right - left).coerceIn(0f, 1f)
    val heightFraction: Float get() = (bottom - top).coerceIn(0f, 1f)
}

/**
 * KOReader / Komikku-inspired comic & PDF page tools:
 * - Fast pure-Kotlin white/paper margin detector for scanned PDFs and manga.
 * - Visual lazy-loaded Page Thumbnail Grid navigator for jumping across large books.
 */
internal object ComicPageTools {
    fun isWideSpread(width: Int, height: Int): Boolean =
        width > 0 && height > 0 && width.toFloat() > height.toFloat() * 1.15f

    /**
     * Computes the normalized half-page crop rectangle for a double-page wide spread.
     * In RTL manga order, first half = right half `[0.5..1.0]`, second half = left half `[0.0..0.5]`.
     * In LTR comic order, first half = left half `[0.0..0.5]`, second half = right half `[0.5..1.0]`.
     */
    fun splitWideSpreadRect(secondHalf: Boolean, rtl: Boolean): PageCropRect {
        val showRight = if (rtl) !secondHalf else secondHalf
        return if (showRight) PageCropRect(0.5f, 0f, 1f, 1f) else PageCropRect(0f, 0f, 0.5f, 1f)
    }

    /**
     * Analyzes an ARGB pixel raster to locate the tightest non-margin content bounding box.
     * Returns `null` when the page is full-bleed artwork, dark/colored without uniform paper borders,
     * or when detected margins are negligible (< 4% total savings).
     */
    fun detectContentBounds(pixels: IntArray, width: Int, height: Int): PageCropRect? {
        if (width < 16 || height < 16 || pixels.size < width * height) return null

        // Sample the 4 inset corners to establish paper margin color
        val insetX = (width / 40).coerceAtLeast(1)
        val insetY = (height / 40).coerceAtLeast(1)
        val corners = intArrayOf(
            pixels[insetY * width + insetX],
            pixels[insetY * width + (width - 1 - insetX)],
            pixels[(height - 1 - insetY) * width + insetX],
            pixels[(height - 1 - insetY) * width + (width - 1 - insetX)],
        )
        var rSum = 0; var gSum = 0; var bSum = 0
        for (c in corners) {
            rSum += (c ushr 16) and 0xFF
            gSum += (c ushr 8) and 0xFF
            bSum += c and 0xFF
        }
        val bgR = rSum / 4
        val bgG = gSum / 4
        val bgB = bSum / 4

        // Only auto-crop uniform light/paper or uniform near-black borders (never colorful full-bleed art)
        val avgLuma = (bgR * 299 + bgG * 587 + bgB * 114) / 1000
        val cornersAgree = corners.all { c ->
            abs(((c ushr 16) and 0xFF) - bgR) <= 28 &&
                abs(((c ushr 8) and 0xFF) - bgG) <= 28 &&
                abs((c and 0xFF) - bgB) <= 28
        }
        if (!cornersAgree || (avgLuma in 40..175)) return null

        val colorTolerance = 32
        fun isContent(argb: Int): Boolean {
            val r = (argb ushr 16) and 0xFF
            val g = (argb ushr 8) and 0xFF
            val b = argb and 0xFF
            return abs(r - bgR) > colorTolerance || abs(g - bgG) > colorTolerance || abs(b - bgB) > colorTolerance
        }

        val minRowHits = (width * 0.008f).toInt().coerceAtLeast(2)
        val minColHits = (height * 0.008f).toInt().coerceAtLeast(2)

        var top = 0
        while (top < height) {
            val rowOff = top * width
            var hits = 0
            for (x in 0 until width) {
                if (isContent(pixels[rowOff + x]) && ++hits >= minRowHits) break
            }
            if (hits >= minRowHits) break
            top++
        }
        if (top >= height) return null

        var bottom = height - 1
        while (bottom > top) {
            val rowOff = bottom * width
            var hits = 0
            for (x in 0 until width) {
                if (isContent(pixels[rowOff + x]) && ++hits >= minRowHits) break
            }
            if (hits >= minRowHits) break
            bottom--
        }

        var left = 0
        while (left < width) {
            var hits = 0
            for (y in top..bottom) {
                if (isContent(pixels[y * width + left]) && ++hits >= minColHits) break
            }
            if (hits >= minColHits) break
            left++
        }

        var right = width - 1
        while (right > left) {
            var hits = 0
            for (y in top..bottom) {
                if (isContent(pixels[y * width + right]) && ++hits >= minColHits) break
            }
            if (hits >= minColHits) break
            right--
        }

        val padX = (width * 0.018f)
        val padY = (height * 0.018f)
        val normLeft = ((left - padX) / width).coerceIn(0f, 0.45f)
        val normTop = ((top - padY) / height).coerceIn(0f, 0.45f)
        val normRight = ((right + 1 + padX) / width).coerceIn(0.55f, 1f)
        val normBottom = ((bottom + 1 + padY) / height).coerceIn(0.55f, 1f)

        val wFrac = normRight - normLeft
        val hFrac = normBottom - normTop
        // Guard against pathological over-cropping or insignificant trim
        if (wFrac < 0.30f || hFrac < 0.30f) return null
        if (wFrac > 0.96f && hFrac > 0.96f) return null
        return PageCropRect(normLeft, normTop, normRight, normBottom)
    }

    fun showThumbnailGrid(
        activity: Activity,
        book: Comic,
        currentPage: Int,
        bookmarkedPages: Set<Int>,
        onJump: (Int) -> Unit,
    ) {
        val pageWindow = 24
        var windowStart = (currentPage / pageWindow) * pageWindow
        val closed = AtomicBoolean(false)
        val pool = Executors.newFixedThreadPool(2)
        val main = Handler(Looper.getMainLooper())
        val activeBitmaps = mutableListOf<Bitmap>()
        var dialogRef: AlertDialog? = null

        val root = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(activity.dp(14), activity.dp(8), activity.dp(14), activity.dp(8))
        }
        val pagerBar = LinearLayout(activity).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, activity.dp(8))
        }
        val prevWinBtn = activity.text("‹ Prev", 13f, ReaderStyle.ACCENT, "sans-serif-medium").apply {
            setPadding(activity.dp(10), activity.dp(6), activity.dp(10), activity.dp(6))
            background = activity.pressable(ReaderStyle.SURFACE, 8)
        }
        val rangeLabel = activity.text("", 13f, ReaderStyle.MUTED, "sans-serif-medium").apply {
            gravity = Gravity.CENTER
        }
        val nextWinBtn = activity.text("Next ›", 13f, ReaderStyle.ACCENT, "sans-serif-medium").apply {
            setPadding(activity.dp(10), activity.dp(6), activity.dp(10), activity.dp(6))
            background = activity.pressable(ReaderStyle.SURFACE, 8)
        }
        pagerBar.addView(prevWinBtn)
        pagerBar.addView(rangeLabel, LinearLayout.LayoutParams(0, -2, 1f))
        pagerBar.addView(nextWinBtn)
        if (book.pageCount > pageWindow) root.addView(pagerBar, LinearLayout.LayoutParams(-1, -2))

        val gridContainer = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        val scroll = ScrollView(activity).apply {
            isVerticalScrollBarEnabled = true
            addView(gridContainer)
        }
        root.addView(scroll, LinearLayout.LayoutParams(-1, activity.dp(420)))

        val columns = if (activity.resources.configuration.screenWidthDp >= 600) 4 else 3
        var renderGeneration = 0

        fun renderWindow() {
            val token = ++renderGeneration
            gridContainer.removeAllViews()
            scroll.scrollTo(0, 0)
            val endExclusive = (windowStart + pageWindow).coerceAtMost(book.pageCount)
            rangeLabel.text = "Pages ${windowStart + 1}–$endExclusive of ${book.pageCount}"
            prevWinBtn.isEnabled = windowStart > 0
            prevWinBtn.alpha = if (windowStart > 0) 1f else 0.35f
            nextWinBtn.isEnabled = endExclusive < book.pageCount
            nextWinBtn.alpha = if (endExclusive < book.pageCount) 1f else 0.35f

            val pages = (windowStart until endExclusive).toList()
            for (rowPages in pages.chunked(columns)) {
                val row = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
                for (i in 0 until columns) {
                    val p = rowPages.getOrNull(i)
                    if (p == null) {
                        row.addView(View(activity), LinearLayout.LayoutParams(0, activity.dp(138), 1f).apply {
                            if (i > 0) marginStart = activity.dp(8)
                        })
                        continue
                    }
                    val isCurrent = p == currentPage
                    val isStarred = p in bookmarkedPages
                    val cell = FrameLayout(activity).apply {
                        background = activity.surface(
                            ReaderStyle.SURFACE,
                            8,
                            if (isCurrent) ReaderStyle.ACCENT else ReaderStyle.RULE,
                        )
                        clipToOutline = true
                        isFocusable = true
                        setOnClickListener {
                            dialogRef?.dismiss()
                            onJump(p)
                        }
                    }
                    val thumb = ImageView(activity).apply {
                        scaleType = ImageView.ScaleType.CENTER_CROP
                        setBackgroundColor(ReaderStyle.PAPER)
                    }
                    cell.addView(thumb, FrameLayout.LayoutParams(-1, -1))

                    val badgeText = buildString {
                        append(p + 1)
                        if (isStarred) append(" ★")
                    }
                    val badge = activity.text(
                        badgeText,
                        11f,
                        if (isCurrent) ReaderStyle.DARK else Color.WHITE,
                        "sans-serif-medium",
                    ).apply {
                        gravity = Gravity.CENTER
                        setPadding(activity.dp(6), activity.dp(2), activity.dp(6), activity.dp(2))
                        background = activity.surface(
                            if (isCurrent) ReaderStyle.ACCENT else 0xB8000000.toInt(),
                            6,
                        )
                    }
                    cell.addView(badge, FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.END).apply {
                        marginEnd = activity.dp(5)
                        bottomMargin = activity.dp(5)
                    })

                    row.addView(cell, LinearLayout.LayoutParams(0, activity.dp(138), 1f).apply {
                        if (i > 0) marginStart = activity.dp(8)
                    })

                    pool.execute {
                        if (closed.get() || renderGeneration != token) return@execute
                        val bmp = runCatching { book.decode(p, 220, software = true) }.getOrNull() ?: return@execute
                        main.post {
                            if (closed.get() || renderGeneration != token) {
                                bmp.recycle()
                            } else {
                                activeBitmaps += bmp
                                thumb.setImageBitmap(bmp)
                            }
                        }
                    }
                }
                gridContainer.addView(row, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = activity.dp(8) })
            }
        }

        prevWinBtn.setOnClickListener {
            if (windowStart > 0) {
                windowStart = (windowStart - pageWindow).coerceAtLeast(0)
                renderWindow()
            }
        }
        nextWinBtn.setOnClickListener {
            if (windowStart + pageWindow < book.pageCount) {
                windowStart += pageWindow
                renderWindow()
            }
        }
        renderWindow()

        dialogRef = AlertDialog.Builder(activity)
            .setTitle("Page Thumbnail Grid")
            .setView(root)
            .setNegativeButton("Close", null)
            .setOnDismissListener {
                closed.set(true)
                pool.shutdownNow()
                main.post {
                    activeBitmaps.forEach { runCatching { if (!it.isRecycled) it.recycle() } }
                    activeBitmaps.clear()
                }
            }
            .inkShow(DialogPalette.Ink)
    }
}
