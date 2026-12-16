package dev.inkframe

import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.text.TextUtils
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import dev.inkframe.ReaderStyle.dp
import dev.inkframe.ReaderStyle.pressable
import dev.inkframe.ReaderStyle.surface
import dev.inkframe.ReaderStyle.text

/**
 * Seamless floating Sticky Notes assistant docked quietly at the bottom-left.
 * Single tap opens a lightweight sticky-note pad where users can jot thoughts,
 * save each as a separate note (with optional auto-context from the active screen),
 * browse/edit/delete recent sticky notes, or jump to All Notes.
 */
internal object StickyNotesAssistant {
    private val stickyTones = listOf(
        HighlightTone.AMBER,
        HighlightTone.MINT,
        HighlightTone.OCEAN,
        HighlightTone.ROSE,
    )

    private fun opaqueSwatch(tone: HighlightTone): Int =
        (if (ReaderStyle.light) tone.lightArgb else tone.darkArgb) or 0xFF000000.toInt()

    private const val PREFS_FAB = "inkframe-sticky-fab"
    private const val KEY_X_FRAC = "fab_x_frac"
    private const val KEY_Y_FRAC = "fab_y_frac"

    fun attachTo(
        activity: Activity,
        host: FrameLayout,
        contextProvider: () -> String = { "Personal Note" },
        bottomOffsetDp: Int = 78,
    ): View {
        val prefs = activity.getSharedPreferences(PREFS_FAB, Context.MODE_PRIVATE)
        val touchSlop = ViewConfiguration.get(activity).scaledTouchSlop
        val marginPx = activity.dp(8).toFloat()

        val fab = LinearLayout(activity).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(activity.dp(12), activity.dp(9), activity.dp(14), activity.dp(9))
            background = activity.pressable(NotesStyle.accent, 24)
            elevation = activity.dp(6).toFloat()
            isFocusable = true
            contentDescription = "Quick Sticky Notes"
            addView(ImageView(activity).apply {
                scaleType = ImageView.ScaleType.CENTER
                setImageDrawable(InkIconDrawable(InkIcon.NOTES, NotesStyle.onAccent, activity.dp(18)))
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }, LinearLayout.LayoutParams(activity.dp(20), activity.dp(20)))
            addView(activity.text("Note", 13f, NotesStyle.onAccent, "sans-serif-medium").apply {
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = activity.dp(6) })
            setOnClickListener {
                openQuickSheet(activity, contextProvider().ifBlank { "Personal Note" })
            }
        }

        // Restore persisted fractional screen coordinates once parent lays out
        fun applySavedPosition() {
            val pw = host.width
            val ph = host.height
            val fw = fab.width
            val fh = fab.height
            if (pw <= 0 || ph <= 0 || fw <= 0 || fh <= 0) return
            if (!prefs.contains(KEY_X_FRAC) || !prefs.contains(KEY_Y_FRAC)) return
            val xFrac = prefs.getFloat(KEY_X_FRAC, 0.04f).coerceIn(0f, 1f)
            val yFrac = prefs.getFloat(KEY_Y_FRAC, 0.85f).coerceIn(0f, 1f)
            val maxX = (pw - fw - marginPx).coerceAtLeast(marginPx)
            val maxY = (ph - fh - marginPx).coerceAtLeast(marginPx)
            fab.x = (marginPx + xFrac * (maxX - marginPx)).coerceIn(marginPx, maxX)
            fab.y = (marginPx + yFrac * (maxY - marginPx)).coerceIn(marginPx, maxY)
        }

        var downRawX = 0f
        var downRawY = 0f
        var startX = 0f
        var startY = 0f
        var dragging = false

        fab.setOnTouchListener { v, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downRawX = event.rawX
                    downRawY = event.rawY
                    startX = v.x
                    startY = v.y
                    dragging = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = event.rawX - downRawX
                    val dy = event.rawY - downRawY
                    if (!dragging && (dx * dx + dy * dy) >= (touchSlop * touchSlop)) {
                        dragging = true
                        v.parent?.requestDisallowInterceptTouchEvent(true)
                        v.animate().scaleX(1.07f).scaleY(1.07f).alpha(0.92f).setDuration(90L).start()
                    }
                    if (dragging) {
                        val maxX = (host.width - v.width - marginPx).coerceAtLeast(marginPx)
                        val maxY = (host.height - v.height - marginPx).coerceAtLeast(marginPx)
                        v.x = (startX + dx).coerceIn(marginPx, maxX)
                        v.y = (startY + dy).coerceIn(marginPx, maxY)
                    }
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (dragging) {
                        v.animate().scaleX(1f).scaleY(1f).alpha(1f).setDuration(110L).start()
                        val maxX = (host.width - v.width - marginPx).coerceAtLeast(marginPx)
                        val maxY = (host.height - v.height - marginPx).coerceAtLeast(marginPx)
                        val xRange = (maxX - marginPx).coerceAtLeast(1f)
                        val yRange = (maxY - marginPx).coerceAtLeast(1f)
                        val xFrac = ((v.x - marginPx) / xRange).coerceIn(0f, 1f)
                        val yFrac = ((v.y - marginPx) / yRange).coerceIn(0f, 1f)
                        prefs.edit()
                            .putFloat(KEY_X_FRAC, xFrac)
                            .putFloat(KEY_Y_FRAC, yFrac)
                            .apply()
                        dragging = false
                    } else if (event.actionMasked == MotionEvent.ACTION_UP) {
                        v.performClick()
                    }
                    true
                }
                else -> false
            }
        }

        host.addView(
            fab,
            FrameLayout.LayoutParams(-2, activity.dp(42), Gravity.BOTTOM or Gravity.START).apply {
                marginStart = activity.dp(14)
                bottomMargin = activity.dp(bottomOffsetDp)
            },
        )
        host.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            if (!dragging) applySavedPosition()
        }
        fab.post { applySavedPosition() }
        return fab
    }

    fun openQuickSheet(activity: Activity, contextLabel: String = "Personal Note") {
        val store = QuickNotesStore(activity)
        var selectedTone = HighlightTone.AMBER
        var editingId: String? = null
        var dialogRef: AlertDialog? = null

        val container = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(activity.dp(18), activity.dp(10), activity.dp(18), activity.dp(10))
        }

        // Context caption
        if (contextLabel.isNotBlank() && contextLabel != "Personal Note") {
            container.addView(
                activity.text("Linked to: $contextLabel", 11f, NotesStyle.accent, "sans-serif-medium").apply {
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                },
                LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = activity.dp(8) },
            )
        }

        val titleInput = EditText(activity).apply {
            hint = "Title (optional)"
            isSingleLine = true
            textSize = 14f
            setTextColor(NotesStyle.ink)
            setHintTextColor(NotesStyle.muted)
            setPadding(activity.dp(12), activity.dp(8), activity.dp(12), activity.dp(8))
            background = activity.surface(NotesStyle.surface, 10)
        }
        container.addView(titleInput, LinearLayout.LayoutParams(-1, activity.dp(42)).apply { bottomMargin = activity.dp(8) })

        val bodyInput = EditText(activity).apply {
            hint = "Jot a quick sticky note…"
            minLines = 3
            maxLines = 6
            gravity = Gravity.TOP or Gravity.START
            textSize = 15f
            setTextColor(NotesStyle.ink)
            setHintTextColor(NotesStyle.muted)
            setPadding(activity.dp(12), activity.dp(10), activity.dp(12), activity.dp(10))
            background = activity.surface(tintCard(selectedTone), 12)
        }
        container.addView(bodyInput, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = activity.dp(10) })

        // Tone picker + Save button row
        val actionRow = LinearLayout(activity).apply { gravity = Gravity.CENTER_VERTICAL }
        val toneButtons = mutableListOf<Pair<HighlightTone, TextView>>()
        fun syncToneDots() {
            for ((tone, dot) in toneButtons) {
                val active = tone == selectedTone
                dot.text = if (active) "✓" else ""
                dot.background = activity.surface(
                    opaqueSwatch(tone),
                    16,
                    border = if (active) NotesStyle.ink else null,
                )
            }
            bodyInput.background = activity.surface(tintCard(selectedTone), 12)
        }
        for (tone in stickyTones) {
            val dot = activity.text("", 12f, Color.BLACK, "sans-serif-medium").apply {
                gravity = Gravity.CENTER
                contentDescription = "${tone.label} note color"
                setOnClickListener {
                    selectedTone = tone
                    syncToneDots()
                }
            }
            toneButtons += tone to dot
            actionRow.addView(dot, LinearLayout.LayoutParams(activity.dp(28), activity.dp(28)).apply { marginEnd = activity.dp(8) })
        }
        actionRow.addView(View(activity), LinearLayout.LayoutParams(0, 1, 1f))

        val saveBtn = activity.text("Save Note", 13f, NotesStyle.onAccent, "sans-serif-medium").apply {
            gravity = Gravity.CENTER
            setPadding(activity.dp(16), 0, activity.dp(16), 0)
            background = activity.pressable(NotesStyle.accent, 12)
        }
        actionRow.addView(saveBtn, LinearLayout.LayoutParams(-2, activity.dp(38)))
        container.addView(actionRow, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = activity.dp(12) })
        syncToneDots()

        // Saved sticky notes list right below
        val recentHeader = LinearLayout(activity).apply { gravity = Gravity.CENTER_VERTICAL }
        val countLabel = activity.text("Saved Sticky Notes", 12f, NotesStyle.muted, "sans-serif-medium")
        recentHeader.addView(countLabel, LinearLayout.LayoutParams(0, -2, 1f))
        recentHeader.addView(activity.text("All Notes ›", 12f, NotesStyle.accent, "sans-serif-medium").apply {
            setPadding(activity.dp(8), activity.dp(4), activity.dp(2), activity.dp(4))
            setOnClickListener {
                dialogRef?.dismiss()
                MediaCategoryMotion.open(activity, Intent(activity, NotesHubActivity::class.java))
            }
        })
        container.addView(recentHeader, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = activity.dp(6) })

        val stickyList = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        val listScroll = ScrollView(activity).apply {
            isVerticalScrollBarEnabled = false
            addView(stickyList)
        }
        container.addView(listScroll, LinearLayout.LayoutParams(-1, activity.dp(210)))

        fun renderStickies() {
            stickyList.removeAllViews()
            val notes = store.loadAll()
            countLabel.text = if (notes.isEmpty()) "Saved Sticky Notes" else "Saved Sticky Notes (${notes.size})"
            if (notes.isEmpty()) {
                stickyList.addView(
                    activity.text("Your saved sticky notes appear here. Each note saves separately so you can find it anytime.", 12f, NotesStyle.muted),
                    LinearLayout.LayoutParams(-1, -2).apply { topMargin = activity.dp(4) },
                )
                return
            }
            notes.take(12).forEach { item ->
                val tone = HighlightTone.fromId(item.color)
                val fill = tintCard(tone)
                val card = LinearLayout(activity).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(activity.dp(12), activity.dp(9), activity.dp(10), activity.dp(9))
                    background = activity.pressable(fill, 12)
                    setOnClickListener {
                        editingId = item.id
                        titleInput.setText(if (item.sourceTitle == "Quick Note") "" else item.sourceTitle)
                        bodyInput.setText(item.quote)
                        bodyInput.setSelection(bodyInput.text.length)
                        selectedTone = tone
                        syncToneDots()
                        saveBtn.text = "Update Note"
                    }
                }
                val head = LinearLayout(activity).apply { gravity = Gravity.CENTER_VERTICAL }
                head.addView(activity.text(item.sourceTitle, 13f, NotesStyle.ink, "sans-serif-medium").apply {
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                }, LinearLayout.LayoutParams(0, -2, 1f))
                head.addView(activity.text("Copy", 11f, NotesStyle.accent, "sans-serif-medium").apply {
                    setPadding(activity.dp(8), activity.dp(2), activity.dp(8), activity.dp(2))
                    setOnClickListener {
                        val cm = activity.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        cm.setPrimaryClip(ClipData.newPlainText(item.sourceTitle, item.quote))
                        activity.inkNotice("Copied note", DialogPalette.Notes)
                    }
                })
                head.addView(activity.text("✕", 12f, NotesStyle.muted, "sans-serif-medium").apply {
                    setPadding(activity.dp(6), activity.dp(2), activity.dp(4), activity.dp(2))
                    setOnClickListener {
                        store.deleteNote(item.id)
                        if (editingId == item.id) {
                            editingId = null
                            saveBtn.text = "Save Note"
                        }
                        renderStickies()
                    }
                })
                card.addView(head)

                card.addView(activity.text(item.quote, 13f, NotesStyle.ink).apply {
                    maxLines = 3
                    ellipsize = TextUtils.TruncateAt.END
                }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = activity.dp(3) })

                if (item.locationLabel.isNotBlank() && item.locationLabel != "Personal Note") {
                    card.addView(activity.text(item.locationLabel, 10f, NotesStyle.muted).apply {
                        maxLines = 1
                        ellipsize = TextUtils.TruncateAt.END
                    }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = activity.dp(3) })
                }
                stickyList.addView(card, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = activity.dp(7) })
            }
        }

        saveBtn.setOnClickListener {
            val body = bodyInput.text.toString().trim()
            if (body.isEmpty()) {
                activity.inkNotice("Write something first", DialogPalette.Notes)
                return@setOnClickListener
            }
            val rawTitle = titleInput.text.toString().trim()
            val derivedTitle = rawTitle.ifBlank {
                body.lineSequence().firstOrNull { it.isNotBlank() }?.take(36)?.trim() ?: "Quick Note"
            }
            val editTarget = editingId
            if (editTarget != null) {
                store.updateNote(editTarget, derivedTitle, body)
                editingId = null
                saveBtn.text = "Save Note"
                activity.inkNotice("Updated note", DialogPalette.Notes)
            } else {
                store.saveNote(
                    title = derivedTitle,
                    body = body,
                    color = selectedTone.id,
                    location = contextLabel,
                )
                activity.inkNotice("Saved sticky note", DialogPalette.Notes)
            }
            titleInput.setText("")
            bodyInput.setText("")
            renderStickies()
        }

        renderStickies()

        dialogRef = AlertDialog.Builder(activity)
            .setTitle("Sticky Notes")
            .setView(container)
            .setNegativeButton("Done", null)
            .inkShow(DialogPalette.Notes)
    }

    private fun tintCard(tone: HighlightTone): Int =
        ColorUtils.blendARGB(NotesStyle.surface, opaqueSwatch(tone), if (ReaderStyle.light) 0.22f else 0.16f)
}
