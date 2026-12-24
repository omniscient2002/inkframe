package dev.inkframe

import android.app.Activity
import android.app.AlertDialog
import android.content.ContentValues
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.view.Gravity
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.Toast
import androidx.core.graphics.ColorUtils
import dev.inkframe.ReaderStyle.dp
import dev.inkframe.ReaderStyle.pressable
import dev.inkframe.ReaderStyle.surface
import java.io.File
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale

internal data class WrappedStats(
    val year: Int,
    val totalLibrary: Int,
    val comicsCount: Int,
    val booksCount: Int,
    val audioCount: Int,
    val completedThisYear: Int,
    val goal: Int,
    val activeMinutesThisWeek: Int,
    val averageRatingStars: Double?,
    val topCategory: String,
    val personaTitle: String,
    val personaSubtitle: String,
) {
    val goalPercent: Int get() = if (goal <= 0) 0 else ((completedThisYear * 100) / goal).coerceAtMost(100)

    fun shareSummary(): String = buildString {
        appendLine("✨ My $year InkFrame Wrapped")
        appendLine("Persona: $personaTitle")
        appendLine("📚 Library: $totalLibrary items ($comicsCount Comics · $booksCount Books · $audioCount Audio)")
        appendLine("✅ Completed in $year: $completedThisYear" + if (goal > 0) " ($goalPercent% of goal)" else "")
        if (activeMinutesThisWeek > 0) appendLine("⏱️ Active this week: $activeMinutesThisWeek min")
        averageRatingStars?.let { appendLine("⭐ Avg rating: ${String.format(Locale.US, "%.1f", it)} / 5.0") }
        append("Curated on InkFrame")
    }

    companion object {
        fun compute(
            library: List<ShelfEntry>,
            history: List<JournalEntry>,
            week: List<ActivityDay>,
            goal: Int,
            year: Int = LocalDate.now().year,
        ): WrappedStats {
            var comics = 0
            var books = 0
            var audio = 0
            for (item in library) {
                val ext = item.id.substringAfterLast('.', "").lowercase(Locale.ROOT)
                when {
                    ext == "epub" -> books++
                    AudioFormats.isBookFile(item.id) -> audio++
                    else -> comics++
                }
            }
            val yearStart = LocalDate.of(year, 1, 1).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
            val completed = history.count { it.finishedAt >= yearStart && !it.abandoned }
            val rated = history.filter { it.rating > 0 }
            val avgStars = if (rated.isEmpty()) null else rated.map { it.rating / 2.0 }.average()
            val activeMin = (week.sumOf { it.readingMs + it.listeningMs + it.watchingMs } / 60_000L).toInt()

            val topCategory = when {
                comics >= books && comics >= audio && comics > 0 -> "Comics & Manga"
                books >= comics && books >= audio && books > 0 -> "Books"
                audio > 0 -> "Audiobooks & Audio"
                else -> "Fresh Shelf"
            }

            val categoriesUsed = listOf(comics > 0, books > 0, audio > 0).count { it }
            val (personaTitle, personaSubtitle) = when {
                categoriesUsed >= 3 -> "Omni-Media Archivist" to "You fluidly jump between comics, books, and audio."
                comics > books && comics >= 2 -> "Panel Pacing Devotee" to "Visual storytelling and graphic worlds lead your shelf."
                books > comics && books >= 2 -> "Midnight Page-Turner" to "Deep chapters and quiet reading sessions define your year."
                audio > 0 && audio >= comics -> "Sonic Storyteller" to "Narrated worlds keep you company everywhere you go."
                completed >= 5 -> "Focused Finisher" to "You turn every started work into a finished milestone."
                else -> "Rising Curator" to "Your personal cross-media library is just taking shape."
            }

            return WrappedStats(
                year = year,
                totalLibrary = library.size,
                comicsCount = comics,
                booksCount = books,
                audioCount = audio,
                completedThisYear = completed,
                goal = goal,
                activeMinutesThisWeek = activeMin,
                averageRatingStars = avgStars,
                topCategory = topCategory,
                personaTitle = personaTitle,
                personaSubtitle = personaSubtitle,
            )
        }
    }
}

internal object InkFrameWrapped {
    fun renderCardBitmap(stats: WrappedStats): Bitmap {
        val w = 1080
        val h = 1350
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)

        val bg = CommunityStyle.background
        val surface = CommunityStyle.surface
        val accent = CommunityStyle.accent
        val ink = CommunityStyle.ink
        val muted = CommunityStyle.muted

        val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                0f, 0f, w.toFloat(), h.toFloat(),
                bg, ColorUtils.blendARGB(bg, accent, 0.22f), Shader.TileMode.CLAMP,
            )
        }
        canvas.drawRect(0f, 0f, w.toFloat(), h.toFloat(), bgPaint)

        val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = ColorUtils.setAlphaComponent(accent, 42)
        }
        canvas.drawCircle(w * 0.86f, h * 0.16f, 260f, glowPaint)
        canvas.drawCircle(w * 0.14f, h * 0.88f, 200f, glowPaint)

        val pad = 76f
        val brandPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = accent
            textSize = 42f
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            letterSpacing = 0.08f
        }
        canvas.drawText("INKFRAME WRAPPED · ${stats.year}", pad, 148f, brandPaint)

        val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = ink
            textSize = 74f
            typeface = Typeface.create(ReaderStyle.preset.headingFace, Typeface.BOLD)
        }
        canvas.drawText(stats.personaTitle, pad, 250f, titlePaint)

        val subPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = muted
            textSize = 34f
            typeface = Typeface.create("sans-serif", Typeface.NORMAL)
        }
        canvas.drawText(stats.personaSubtitle, pad, 312f, subPaint)

        val cardPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = surface }
        val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = CommunityStyle.rule
            style = Paint.Style.STROKE
            strokeWidth = 3f
        }

        val tiles = listOf(
            "LIBRARY ITEMS" to stats.totalLibrary.toString(),
            "COMPLETED ${stats.year}" to stats.completedThisYear.toString(),
            "TOP CATEGORY" to stats.topCategory,
            "WEEKLY TIME" to "${stats.activeMinutesThisWeek} min",
        )
        val tileW = (w - pad * 2 - 36f) / 2f
        val tileH = 210f
        tiles.forEachIndexed { idx, (label, value) ->
            val col = idx % 2
            val row = idx / 2
            val left = pad + col * (tileW + 36f)
            val top = 400f + row * (tileH + 36f)
            val rect = RectF(left, top, left + tileW, top + tileH)
            canvas.drawRoundRect(rect, 32f, 32f, cardPaint)
            canvas.drawRoundRect(rect, 32f, 32f, borderPaint)

            val lblPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = muted
                textSize = 26f
                typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            }
            val valPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = if (idx == 0) accent else ink
                textSize = if (value.length > 10) 40f else 62f
                typeface = Typeface.create("sans-serif-black", Typeface.BOLD)
            }
            canvas.drawText(label, left + 36f, top + 68f, lblPaint)
            canvas.drawText(value, left + 36f, top + 154f, valPaint)
        }

        val breakdownRect = RectF(pad, 890f, w - pad, 1130f)
        canvas.drawRoundRect(breakdownRect, 32f, 32f, cardPaint)
        canvas.drawRoundRect(breakdownRect, 32f, 32f, borderPaint)

        val sectionPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = accent
            textSize = 30f
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
        }
        canvas.drawText("SHELF BREAKDOWN", pad + 40f, 956f, sectionPaint)

        val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = ink
            textSize = 38f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        }
        canvas.drawText(
            "${stats.comicsCount} Comics   ·   ${stats.booksCount} Books   ·   ${stats.audioCount} Audio",
            pad + 40f, 1026f, linePaint,
        )
        val footerDetail = buildString {
            append("Theme: ${ReaderStyle.preset.label}")
            stats.averageRatingStars?.let { append("   ·   Avg ★ ${String.format(Locale.US, "%.1f", it)}") }
        }
        canvas.drawText(footerDetail, pad + 40f, 1086f, subPaint)

        val tagPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = muted
            textSize = 30f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        }
        canvas.drawText(
            if (AppEdition.showCommunity) "inkframe.dev · Offline Library + Social Community"
            else "Inkframe · Private Offline Library",
            pad, 1264f, tagPaint,
        )

        return bmp
    }

    fun show(activity: Activity, stats: WrappedStats) {
        val cardBitmap = renderCardBitmap(stats)
        val preview = ImageView(activity).apply {
            setImageBitmap(cardBitmap)
            adjustViewBounds = true
            scaleType = ImageView.ScaleType.FIT_CENTER
            contentDescription = "InkFrame Wrapped ${stats.year} recap card"
        }
        val container = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(activity.dp(16), activity.dp(12), activity.dp(16), activity.dp(8))
            addView(preview, LinearLayout.LayoutParams(-1, -2))
            val site = if (AppEdition.showCommunity) activity.connectedCommunity() else null
            if (site != null) {
                val postBtn = activity.homeText("Post to Community Feed", 14f, CommunityStyle.onAccent, "sans-serif-medium").apply {
                    gravity = Gravity.CENTER
                    minHeight = activity.dp(44)
                    background = activity.pressable(CommunityStyle.accent, 12)
                    setOnClickListener { btn ->
                        btn.isEnabled = false
                        postWrappedToCommunity(activity, site, stats) { ok ->
                            btn.isEnabled = true
                            Toast.makeText(
                                activity,
                                if (ok) "Posted your ${stats.year} InkFrame Wrapped to Community!" else "Couldn’t post to Community right now.",
                                Toast.LENGTH_SHORT,
                            ).show()
                        }
                    }
                }
                addView(postBtn, LinearLayout.LayoutParams(-1, activity.dp(44)).apply { topMargin = activity.dp(10) })
            }
        }

        val dialog = AlertDialog.Builder(activity)
            .setTitle("InkFrame Wrapped · ${stats.year}")
            .setView(container)
            .setNegativeButton("Close", null)
            .setNeutralButton("Save PNG") { _, _ -> saveCardToPictures(activity, cardBitmap, stats.year) }
            .setPositiveButton("Share Recap") { _, _ ->
                val share = Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(Intent.EXTRA_SUBJECT, "My ${stats.year} InkFrame Wrapped")
                    putExtra(Intent.EXTRA_TEXT, stats.shareSummary())
                }
                activity.startActivity(Intent.createChooser(share, "Share InkFrame Wrapped"))
            }
            .inkShow(DialogPalette.Home)
        dialog.setOnDismissListener { cardBitmap.recycle() }
    }

    private fun postWrappedToCommunity(activity: Activity, site: java.net.URI, stats: WrappedStats, onDone: (Boolean) -> Unit) {
        Thread {
            val ok = runCatching {
                val endpoint = CommunityLinks.publishing(site).toASCIIString()
                val conn = java.net.URL(endpoint).openConnection() as java.net.HttpURLConnection
                conn.requestMethod = "POST"
                conn.doOutput = true
                conn.connectTimeout = 8000
                conn.readTimeout = 8000
                conn.setRequestProperty("Content-Type", "application/x-www-form-urlencoded; charset=UTF-8")
                android.webkit.CookieManager.getInstance().getCookie(endpoint)?.let { conn.setRequestProperty("Cookie", it) }
                val enc = { s: String -> java.net.URLEncoder.encode(s, "UTF-8") }
                val body = "club=1&title=${enc("My ${stats.year} InkFrame Wrapped: ${stats.personaTitle}")}&message=${enc(stats.shareSummary())}"
                conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
                conn.responseCode in 200..299
            }.getOrDefault(false)
            activity.runOnUiThread { onDone(ok) }
        }.start()
    }

    private fun saveCardToPictures(activity: Activity, bitmap: Bitmap, year: Int) {
        val saved = runCatching {
            val fileName = "InkFrame_Wrapped_${year}_${System.currentTimeMillis()}.png"
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val values = ContentValues().apply {
                    put(MediaStore.Images.Media.DISPLAY_NAME, fileName)
                    put(MediaStore.Images.Media.MIME_TYPE, "image/png")
                    put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/InkFrame")
                }
                val uri = activity.contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                    ?: error("Could not create MediaStore entry")
                activity.contentResolver.openOutputStream(uri)?.use { out ->
                    bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
                }
            } else {
                val outFile = File(activity.getExternalFilesDir(Environment.DIRECTORY_PICTURES), fileName)
                outFile.outputStream().use { out -> bitmap.compress(Bitmap.CompressFormat.PNG, 100, out) }
            }
        }.isSuccess
        Toast.makeText(
            activity,
            if (saved) "Saved InkFrame Wrapped PNG to Pictures/InkFrame!" else "Couldn’t save Wrapped card.",
            Toast.LENGTH_SHORT,
        ).show()
    }
}
