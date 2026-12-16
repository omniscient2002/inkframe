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
import android.os.Environment
import android.provider.MediaStore
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.widget.ImageView
import android.widget.LinearLayout
import androidx.core.graphics.ColorUtils
import dev.inkframe.ReaderStyle.dp
import java.io.File

/**
 * Renders any book highlight, article quote, or note into an editorial 1080×1350
 * shareable Quote Card PNG matching the active Inkframe theme palette.
 */
internal object QuoteCardRenderer {
    fun renderBitmap(item: VaultItem): Bitmap {
        val w = 1080
        val h = 1350
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)

        val bg = NotesStyle.background
        val surface = NotesStyle.surface
        val accent = NotesStyle.accent
        val ink = NotesStyle.ink
        val muted = NotesStyle.muted

        val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                0f, 0f, w.toFloat(), h.toFloat(),
                bg, ColorUtils.blendARGB(bg, accent, 0.24f), Shader.TileMode.CLAMP,
            )
        }
        canvas.drawRect(0f, 0f, w.toFloat(), h.toFloat(), bgPaint)

        // Subtle atmospheric accents
        val glow = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = ColorUtils.setAlphaComponent(accent, 34) }
        canvas.drawCircle(w * 0.88f, h * 0.14f, 250f, glow)
        canvas.drawCircle(w * 0.12f, h * 0.90f, 210f, glow)

        // Editorial card container
        val cardRect = RectF(72f, 96f, w - 72f, h - 140f)
        canvas.drawRoundRect(cardRect, 40f, 40f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = surface })
        canvas.drawRoundRect(
            cardRect, 40f, 40f,
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = ColorUtils.setAlphaComponent(accent, 110)
                style = Paint.Style.STROKE
                strokeWidth = 3f
            },
        )

        // Accent bar & large pull-quote mark
        canvas.drawRoundRect(RectF(132f, 168f, 224f, 178f), 5f, 5f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = accent })
        val markPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = ColorUtils.setAlphaComponent(accent, 140)
            textSize = 160f
            typeface = Typeface.create("serif", Typeface.BOLD)
        }
        canvas.drawText("“", 122f, 326f, markPaint)

        // Wrapped serif quote using StaticLayout
        val quoteText = item.quote.trim().take(420).let { if (item.quote.length > 420) "$it…" else it }
        val quoteSize = when {
            quoteText.length < 110 -> 54f
            quoteText.length < 220 -> 44f
            else -> 36f
        }
        val quotePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = ink
            textSize = quoteSize
            typeface = Typeface.create("serif", Typeface.NORMAL)
        }
        val textWidth = w - 264
        val quoteLayout = StaticLayout.Builder.obtain(quoteText, 0, quoteText.length, quotePaint, textWidth)
            .setAlignment(Layout.Alignment.ALIGN_NORMAL)
            .setLineSpacing(14f, 1.15f)
            .setMaxLines(12)
            .build()
        canvas.save()
        canvas.translate(132f, 340f)
        quoteLayout.draw(canvas)
        canvas.restore()

        var cursorY = 340f + quoteLayout.height + 44f
        if (item.note.isNotBlank() && cursorY < h - 380f) {
            val noteText = item.note.trim().take(180)
            val notePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                color = muted
                textSize = 30f
                typeface = Typeface.create("sans-serif", Typeface.ITALIC)
            }
            val noteLayout = StaticLayout.Builder.obtain(noteText, 0, noteText.length, notePaint, textWidth)
                .setLineSpacing(8f, 1.1f)
                .setMaxLines(4)
                .build()
            canvas.save()
            canvas.translate(132f, cursorY)
            noteLayout.draw(canvas)
            canvas.restore()
        }

        // Source attribution footer
        val ruleY = h - 300f
        canvas.drawLine(132f, ruleY, w - 132f, ruleY, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = ColorUtils.setAlphaComponent(muted, 80)
            strokeWidth = 2f
        })
        val sourcePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = ink
            textSize = 36f
            typeface = Typeface.create(ReaderStyle.preset.headingFace, Typeface.BOLD)
        }
        canvas.drawText(item.sourceTitle.take(36), 132f, ruleY + 64f, sourcePaint)
        val locPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = accent
            textSize = 28f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        }
        val subLine = listOf(item.kind.label, item.locationLabel).filter(String::isNotBlank).joinToString(" · ")
        canvas.drawText(subLine.take(46), 132f, ruleY + 112f, locPaint)

        // Bottom colophon
        val brandPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = muted
            textSize = 26f
            letterSpacing = 0.14f
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
        }
        canvas.drawText("INKFRAME · ${ReaderStyle.preset.label.uppercase()}", 76f, h - 62f, brandPaint)

        return bmp
    }

    fun showPreviewDialog(activity: Activity, item: VaultItem) {
        val bitmap = renderBitmap(item)
        val image = ImageView(activity).apply {
            setImageBitmap(bitmap)
            adjustViewBounds = true
            scaleType = ImageView.ScaleType.FIT_CENTER
            contentDescription = "Editorial quote card preview"
        }
        val box = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(activity.dp(16), activity.dp(10), activity.dp(16), activity.dp(6))
            addView(image, LinearLayout.LayoutParams(-1, -2))
        }
        val dialog = AlertDialog.Builder(activity)
            .setTitle("Editorial Quote Card")
            .setView(box)
            .setNegativeButton("Close", null)
            .setNeutralButton("Save PNG") { _, _ -> savePng(activity, bitmap) }
            .setPositiveButton("Share Text") { _, _ ->
                val text = "“${item.quote.trim()}”\n— ${item.sourceTitle}" +
                    if (item.locationLabel.isNotBlank()) " (${item.locationLabel})" else ""
                val share = Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(Intent.EXTRA_TEXT, text)
                }
                activity.startActivity(Intent.createChooser(share, "Share quote"))
            }
            .inkShow(DialogPalette.Notes)
        dialog.setOnDismissListener { bitmap.recycle() }
    }

    private fun savePng(activity: Activity, bitmap: Bitmap) {
        val ok = runCatching {
            val fileName = "InkFrame_Quote_${System.currentTimeMillis()}.png"
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val values = ContentValues().apply {
                    put(MediaStore.Images.Media.DISPLAY_NAME, fileName)
                    put(MediaStore.Images.Media.MIME_TYPE, "image/png")
                    put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/InkFrame")
                }
                val uri = activity.contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                    ?: error("No MediaStore URI")
                activity.contentResolver.openOutputStream(uri)?.use { out ->
                    bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
                }
            } else {
                val file = File(activity.getExternalFilesDir(Environment.DIRECTORY_PICTURES), fileName)
                file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
            }
        }.isSuccess
        activity.inkNotice(
            if (ok) "Saved Quote Card PNG to Pictures/InkFrame!" else "Couldn’t save Quote Card.",
            DialogPalette.Notes,
            long = true,
        )
    }
}
