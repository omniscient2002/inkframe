package dev.inkframe

import android.app.Activity
import android.app.AlertDialog
import android.content.ContentValues
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.os.Build
import android.provider.MediaStore
import android.text.TextPaint
import android.text.TextUtils
import android.widget.ImageView
import android.widget.LinearLayout
import androidx.core.graphics.ColorUtils
import dev.inkframe.ReaderStyle.dp
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

internal data class ShelfieSlot(
    val category: String,
    val title: String,
    val detail: String,
    val progressPercent: Int?,
)

/**
 * Generates an editorial 1080×1350 "Currently Enjoying" Shelfie PNG card harmonized to
 * the user's active Inkframe theme, ready to save to Pictures/Inkframe or share.
 */
internal object ShelfShareCard {
    fun buildSlots(
        library: List<ShelfEntry>,
        podcastShows: List<PodcastShow>,
        radioFavorites: List<RadioStation>,
    ): List<ShelfieSlot> {
        val slots = mutableListOf<ShelfieSlot>()
        library.filter { it.ebook }.firstOrNull()?.let { b ->
            slots += ShelfieSlot("BOOK", b.displayTitle, "Chapter ${b.page + 1}", null)
        }
        library.filter { !it.ebook && !it.audiobook }.firstOrNull()?.let { c ->
            slots += ShelfieSlot("COMIC / MANGA", c.displayTitle, "Page ${c.page + 1}", null)
        }
        library.filter { it.audiobook }.firstOrNull()?.let { a ->
            slots += ShelfieSlot("AUDIOBOOK", a.displayTitle, AudioFormats.clock(a.audioPosition), null)
        }
        podcastShows.firstOrNull()?.let { p ->
            val ep = p.episodes.firstOrNull()?.title ?: p.title
            slots += ShelfieSlot("PODCAST", p.title, ep, null)
        }
        if (slots.size < 4) {
            radioFavorites.firstOrNull()?.let { r ->
                slots += ShelfieSlot("LIVE RADIO", r.name, r.genre, null)
            }
        }
        if (slots.size < 4) {
            for (extra in library) {
                if (slots.size >= 4) break
                if (slots.any { it.title == extra.displayTitle }) continue
                val kind = when {
                    extra.ebook -> "BOOK"
                    extra.audiobook -> "AUDIOBOOK"
                    else -> "COMIC"
                }
                slots += ShelfieSlot(kind, extra.displayTitle, "In my library", null)
            }
        }
        return slots.take(4)
    }

    fun renderBitmap(
        slots: List<ShelfieSlot>,
        streakDays: Int,
        monthSummary: String,
        dateLabel: String = DateTimeFormatter.ofPattern("MMMM yyyy", Locale.getDefault()).format(LocalDate.now()),
    ): Bitmap {
        val w = 1080
        val h = 1350
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)

        val bg = HomeStyle.background
        val surface = HomeStyle.surface
        val accent = HomeStyle.accent
        val ink = HomeStyle.ink
        val muted = HomeStyle.muted

        val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                0f, 0f, w.toFloat(), h.toFloat(),
                bg,
                ColorUtils.blendARGB(bg, accent, 0.14f),
                Shader.TileMode.CLAMP,
            )
        }
        c.drawRect(0f, 0f, w.toFloat(), h.toFloat(), bgPaint)

        // Outer editorial frame
        val framePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 3f
            color = ColorUtils.setAlphaComponent(accent, 110)
        }
        c.drawRoundRect(RectF(42f, 42f, w - 42f, h - 42f), 34f, 34f, framePaint)

        val eyebrowPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = accent
            textSize = 28f
            letterSpacing = 0.14f
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
        }
        c.drawText("CURRENTLY ON INKFRAME · ${dateLabel.uppercase(Locale.getDefault())}", 86f, 134f, eyebrowPaint)

        val titlePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = ink
            textSize = 68f
            typeface = Typeface.create(ReaderStyle.activeHeadingFace, Typeface.BOLD)
        }
        c.drawText("My Reading &", 86f, 224f, titlePaint)
        c.drawText("Listening Shelf", 86f, 298f, titlePaint)

        val statPillText = buildList {
            if (streakDays > 0) add("🔥 $streakDays-day streak")
            if (monthSummary.isNotBlank()) add(monthSummary)
        }.joinToString("   ·   ").ifBlank { "Private offline media sanctuary" }

        val pillRect = RectF(86f, 336f, w - 86f, 404f)
        val pillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = surface }
        c.drawRoundRect(pillRect, 22f, 22f, pillPaint)
        val pillTextPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = accent
            textSize = 28f
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
        }
        c.drawText(
            TextUtils.ellipsize(statPillText, pillTextPaint, w - 220f, TextUtils.TruncateAt.END).toString(),
            114f, 380f, pillTextPaint,
        )

        val cardTopStart = 446f
        val cardHeight = 178f
        val cardGap = 24f
        val catPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = accent
            textSize = 24f
            letterSpacing = 0.10f
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
        }
        val itemTitlePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = ink
            textSize = 40f
            typeface = Typeface.create("serif", Typeface.BOLD)
        }
        val itemSubPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = muted
            textSize = 26f
            typeface = Typeface.create("sans-serif", Typeface.NORMAL)
        }
        val barPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = accent }

        val displaySlots = slots.ifEmpty {
            listOf(ShelfieSlot("SANCTUARY", "Import books, comics, podcasts & feeds", "Everything lives privately on your device", null))
        }
        displaySlots.forEachIndexed { idx, slot ->
            val top = cardTopStart + idx * (cardHeight + cardGap)
            val rect = RectF(86f, top, w - 86f, top + cardHeight)
            c.drawRoundRect(rect, 26f, 26f, pillPaint)
            c.drawRoundRect(RectF(86f, top + 24f, 96f, top + cardHeight - 24f), 6f, 6f, barPaint)
            c.drawText(slot.category, 126f, top + 54f, catPaint)
            val elTitle = TextUtils.ellipsize(slot.title, itemTitlePaint, w - 250f, TextUtils.TruncateAt.END).toString()
            c.drawText(elTitle, 126f, top + 108f, itemTitlePaint)
            val elSub = TextUtils.ellipsize(slot.detail, itemSubPaint, w - 250f, TextUtils.TruncateAt.END).toString()
            c.drawText(elSub, 126f, top + 148f, itemSubPaint)
        }

        val footPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = muted
            textSize = 25f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        }
        c.drawText("inkframe · ${ReaderStyle.preset.label.lowercase(Locale.getDefault())}", 86f, h - 78f, footPaint)
        return bmp
    }

    fun showPreviewDialog(
        activity: Activity,
        library: List<ShelfEntry>,
        streak: ActivityStreak,
        recap: MonthlyRecap?,
    ) {
        val slots = buildSlots(library, PodcastStore(activity).loadShows(), RadioStore(activity).loadFavorites())
        val monthStr = recap?.takeIf { it.totalMs > 0L }?.let {
            val hrs = (it.totalMs / 3_600_000.0)
            if (hrs >= 1.0) String.format(Locale.getDefault(), "%.1fh this month", hrs)
            else "${(it.totalMs / 60_000L).coerceAtLeast(1)}m this month"
        }.orEmpty()
        val bmp = renderBitmap(slots, streak.currentDays, monthStr)

        val preview = ImageView(activity).apply {
            setImageBitmap(bmp)
            adjustViewBounds = true
            scaleType = ImageView.ScaleType.FIT_CENTER
            setPadding(activity.dp(16), activity.dp(8), activity.dp(16), activity.dp(8))
        }
        val container = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            addView(preview, LinearLayout.LayoutParams(-1, activity.dp(390)))
        }
        AlertDialog.Builder(activity)
            .setTitle("Currently Enjoying Shelfie")
            .setView(container)
            .setNegativeButton("Close", null)
            .setPositiveButton("Save PNG to Gallery") { _, _ ->
                val res = runCatching {
                    val values = ContentValues().apply {
                        put(MediaStore.Images.Media.DISPLAY_NAME, "inkframe_shelfie_${System.currentTimeMillis()}.png")
                        put(MediaStore.Images.Media.MIME_TYPE, "image/png")
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                            put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/Inkframe")
                        }
                    }
                    val uri = activity.contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                        ?: error("Could not create image file.")
                    activity.contentResolver.openOutputStream(uri)?.use { out ->
                        bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
                    } ?: error("Could not save PNG.")
                    uri
                }
                res.fold(
                    onSuccess = { uri ->
                        activity.inkNotice("Saved Shelfie PNG to Pictures/Inkframe!", DialogPalette.Journal)
                        val share = Intent(Intent.ACTION_SEND).apply {
                            type = "image/png"
                            putExtra(Intent.EXTRA_STREAM, uri)
                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        }
                        runCatching { activity.startActivity(Intent.createChooser(share, "Share Inkframe Shelfie")) }
                    },
                    onFailure = { e ->
                        activity.inkNotice(e.message ?: "Save failed", DialogPalette.Journal)
                    },
                )
            }
            .setOnDismissListener { runCatching { if (!bmp.isRecycled) bmp.recycle() } }
            .inkShow(DialogPalette.Journal)
    }
}
