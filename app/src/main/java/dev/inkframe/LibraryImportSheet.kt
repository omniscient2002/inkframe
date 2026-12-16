package dev.inkframe

import android.app.Activity
import android.app.Dialog
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.Window
import android.view.WindowManager
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import dev.inkframe.ReaderStyle.dp
import dev.inkframe.ReaderStyle.surface

internal fun Activity.showLibraryImportSheet(
    recent: List<ShelfEntry>,
    covers: ShelfCovers,
    chooseFiles: () -> Unit,
    chooseFolder: () -> Unit,
    openRecent: (ShelfEntry) -> Unit,
) {
    val sheet = Dialog(this)
    sheet.requestWindowFeature(Window.FEATURE_NO_TITLE)
    val outer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    val radius = dp(24).toFloat()
    outer.background = GradientDrawable().apply {
        setColor(HomeStyle.background)
        cornerRadii = floatArrayOf(radius, radius, radius, radius, 0f, 0f, 0f, 0f)
    }
    outer.clipToOutline = true
    val content = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(18), 0, dp(18), dp(16))
        addView(View(this@showLibraryImportSheet).apply {
            background = surface(HomeStyle.muted, 3)
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }, LinearLayout.LayoutParams(dp(36), dp(4)).apply {
            gravity = Gravity.CENTER_HORIZONTAL
            topMargin = dp(10)
            bottomMargin = dp(16)
        })
        addView(homeText("Import", 33f, face = "serif").apply { isAccessibilityHeading = true })
        fun option(icon: InkIcon, title: String, detail: String, open: () -> Unit) {
            addView(importSheetRow(icon, title, detail, outlined = true) {
                sheet.dismiss()
                open()
            }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) })
        }
        option(InkIcon.PAGES, "Choose files", "Add books, comics, audio, or video", chooseFiles)
        option(InkIcon.BOOK, "Choose folder", "Import a whole folder", chooseFolder)
        if (recent.isNotEmpty()) {
            addView(homeText("Recent imports", 23f, face = "serif").apply { isAccessibilityHeading = true },
                LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(20); bottomMargin = dp(6) })
        }
    }
    val targets = mutableListOf<ImageView>()
    recent.forEach { entry ->
        val kind = when {
            entry.audiobook -> "Audiobook"
            entry.ebook -> "EPUB book"
            else -> "Comic or document"
        }
        val row = importSheetRow(if (entry.audiobook) InkIcon.HEADPHONES else InkIcon.BOOK,
            entry.displayTitle, kind, outlined = false) {
            sheet.dismiss()
            openRecent(entry)
        }
        val image = row.getChildAt(0) as ImageView
        covers.bind(entry, image, keepOnRefresh = true)
        targets += image
        content.addView(row, LinearLayout.LayoutParams(-1, -2))
        content.addView(View(this).apply { setBackgroundColor(HomeStyle.rule) }, LinearLayout.LayoutParams(-1, dp(1)))
    }
    outer.addView(ScrollView(this).apply {
        isVerticalScrollBarEnabled = false
        addView(content)
    }, LinearLayout.LayoutParams(-1, -2))
    sheet.setContentView(outer)
    sheet.setOnDismissListener { targets.forEach(covers::unbind) }
    sheet.show()
    sheet.window?.apply {
        setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        setGravity(Gravity.BOTTOM)
        setLayout(minOf(resources.displayMetrics.widthPixels, dp(600)), WindowManager.LayoutParams.WRAP_CONTENT)
        addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
        setDimAmount(.56f)
    }
    outer.post { covers.loadVisible() }
}

private fun Activity.importSheetRow(icon: InkIcon, title: String, detail: String, outlined: Boolean, open: () -> Unit) =
    LinearLayout(this).apply {
        gravity = Gravity.CENTER_VERTICAL
        minimumHeight = dp(if (outlined) 67 else 59)
        setPadding(dp(10), dp(7), dp(10), dp(7))
        background = android.graphics.drawable.RippleDrawable(
            android.content.res.ColorStateList.valueOf(if (ReaderStyle.light) 0x1f4e3819 else 0x33ffffff),
            surface(if (outlined) HomeStyle.surface else Color.TRANSPARENT, 10, HomeStyle.rule.takeIf { outlined }),
            surface(Color.WHITE, 10),
        )
        isFocusable = true
        setOnClickListener { open() }
        addView(ImageView(this@importSheetRow).apply {
            scaleType = if (outlined) ImageView.ScaleType.CENTER else ImageView.ScaleType.CENTER_CROP
            background = surface(HomeStyle.surface, 7)
            clipToOutline = true
            setImageDrawable(InkIconDrawable(icon, HomeStyle.accent, dp(24)))
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }, LinearLayout.LayoutParams(dp(40), dp(42)))
        addView(LinearLayout(this@importSheetRow).apply {
            orientation = LinearLayout.VERTICAL
            addView(homeText(title, 18f, face = "serif").apply {
                maxLines = 2
                ellipsize = TextUtils.TruncateAt.END
            })
            addView(homeText(detail, 13f, HomeStyle.muted))
        }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(11); marginEnd = dp(8) })
        addView(homeText("›", 23f, HomeStyle.accent).apply {
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        })
    }
