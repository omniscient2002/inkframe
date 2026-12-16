package dev.inkframe

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.text.Editable
import android.text.Html
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import dev.inkframe.ReaderStyle.dp
import dev.inkframe.ReaderStyle.pressable
import dev.inkframe.ReaderStyle.surface
import dev.inkframe.ReaderStyle.text
import java.io.File
import java.util.UUID

internal data class ChecklistTask(
    val lineIndex: Int,
    val checked: Boolean,
    val label: String,
)

/**
 * Pure-Kotlin Markdown Notebook utilities & Distraction-Free Note Studio dialog:
 * - Interactive `- [ ]` / `- [x]` checklist parser & line-preserving toggler
 * - Quick formatting chips (`H2`, `Bold`, `Quote`, `☐ Task`, `#tag`)
 * - Live word count & reading-time indicator
 * - 1-tap Markdown Note → EPUB Book publishing straight to the Books shelf
 */
internal object MarkdownNoteTools {
    private val taskRegex = Regex("""^(\s*[-*]\s*)\[([ xX])]\s*(.*)$""")

    fun extractChecklist(markdown: String): List<ChecklistTask> {
        if (markdown.isEmpty()) return emptyList()
        return markdown.replace("\r\n", "\n").split('\n').mapIndexedNotNull { idx, line ->
            val m = taskRegex.matchEntire(line) ?: return@mapIndexedNotNull null
            ChecklistTask(idx, m.groupValues[2].equals("x", ignoreCase = true), m.groupValues[3].trim())
        }
    }

    fun toggleChecklistItem(markdown: String, lineIndex: Int): String {
        val lines = markdown.replace("\r\n", "\n").split('\n').toMutableList()
        if (lineIndex !in lines.indices) return markdown
        val m = taskRegex.matchEntire(lines[lineIndex]) ?: return markdown
        val nextMark = if (m.groupValues[2].equals("x", ignoreCase = true)) " " else "x"
        lines[lineIndex] = "${m.groupValues[1]}[$nextMark] ${m.groupValues[3]}"
        return lines.joinToString("\n")
    }

    fun wordCount(text: String): Int =
        text.trim().split(Regex("\\s+")).count { it.any(Char::isLetterOrDigit) }

    fun renderPreviewHtml(markdown: String): String {
        val normalized = markdown.replace("\r\n", "\n").lines().joinToString("\n") { line ->
            val m = taskRegex.matchEntire(line)
            if (m != null) {
                val mark = if (m.groupValues[2].equals("x", ignoreCase = true)) "☑" else "☐"
                "- $mark ${m.groupValues[3]}"
            } else line
        }
        return BookFormatConverter.parseMarkdown(normalized)
    }

    fun publishNoteAsEpub(context: Context, rawTitle: String, markdownBody: String): ShelfEntry {
        val title = rawTitle.trim().ifBlank { "Inkframe Note" }.take(120)
        val epubName = "media-${UUID.randomUUID()}.epub"
        val outEpub = File(context.filesDir, epubName)
        BookFormatConverter.writeEpub(outEpub, title, renderPreviewHtml(markdownBody))
        val shelf = LocalShelf(context.getSharedPreferences("reader", Context.MODE_PRIVATE))
        shelf.add(epubName, title)
        return shelf.entries().firstOrNull { it.id == epubName }
            ?: ShelfEntry(epubName, title, 0, -1)
    }

    fun showEditorDialog(
        activity: Activity,
        existing: VaultItem? = null,
        onSaved: () -> Unit,
    ) {
        val quickStore = QuickNotesStore(activity)
        var previewMode = existing != null && extractChecklist(existing.quote).isNotEmpty()

        val root = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(activity.dp(18), activity.dp(8), activity.dp(18), activity.dp(6))
        }

        val titleField = EditText(activity).apply {
            hint = "Note title or topic"
            isSingleLine = true
            setText(existing?.sourceTitle?.takeIf { it != "Quick Note" }.orEmpty())
            setTextColor(NotesStyle.ink)
            setHintTextColor(NotesStyle.muted)
            background = activity.surface(NotesStyle.background, 8, NotesStyle.rule)
            setPadding(activity.dp(12), activity.dp(10), activity.dp(12), activity.dp(10))
        }
        root.addView(titleField, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = activity.dp(8) })

        val statsAndMode = LinearLayout(activity).apply { gravity = Gravity.CENTER_VERTICAL }
        val statsText = activity.text("", 12f, NotesStyle.muted)
        val toggleBtn = activity.text("", 12f, NotesStyle.accent, "sans-serif-medium").apply {
            setPadding(activity.dp(10), activity.dp(5), activity.dp(10), activity.dp(5))
            background = activity.pressable(NotesStyle.background, 8)
        }
        statsAndMode.addView(statsText, LinearLayout.LayoutParams(0, -2, 1f))
        statsAndMode.addView(toggleBtn)
        root.addView(statsAndMode, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = activity.dp(6) })

        val toolbar = LinearLayout(activity).apply { gravity = Gravity.CENTER_VERTICAL }
        val bodyField = EditText(activity).apply {
            hint = "Write in Markdown… (# heading, **bold**, - [ ] checklist, #tags)"
            minLines = 6
            gravity = Gravity.TOP or Gravity.START
            setText(existing?.quote.orEmpty())
            setTextColor(NotesStyle.ink)
            setHintTextColor(NotesStyle.muted)
            background = activity.surface(NotesStyle.background, 8, NotesStyle.rule)
            setPadding(activity.dp(12), activity.dp(10), activity.dp(12), activity.dp(10))
        }

        fun insertSnippet(snippet: String) {
            val pos = bodyField.selectionStart.coerceIn(0, bodyField.length())
            bodyField.text.insert(pos, snippet)
            bodyField.setSelection((pos + snippet.length).coerceAtMost(bodyField.length()))
        }
        listOf(
            "H2" to "\n## ",
            "Bold" to "**text**",
            "Quote" to "\n> ",
            "☐ Task" to "\n- [ ] ",
            "#tag" to " #",
        ).forEachIndexed { idx, (label, snippet) ->
            val chip = activity.text(label, 12f, NotesStyle.ink, "sans-serif-medium").apply {
                gravity = Gravity.CENTER
                setPadding(activity.dp(8), activity.dp(6), activity.dp(8), activity.dp(6))
                background = activity.pressable(NotesStyle.background, 8)
                setOnClickListener { insertSnippet(snippet) }
            }
            toolbar.addView(chip, LinearLayout.LayoutParams(0, -2, 1f).apply {
                if (idx > 0) marginStart = activity.dp(5)
            })
        }
        root.addView(toolbar, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = activity.dp(8) })
        root.addView(bodyField, LinearLayout.LayoutParams(-1, -2))

        val previewBox = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(activity.dp(12), activity.dp(10), activity.dp(12), activity.dp(10))
            background = activity.surface(NotesStyle.background, 10, NotesStyle.rule)
        }
        root.addView(previewBox, LinearLayout.LayoutParams(-1, -2))

        fun refreshStats() {
            val words = wordCount(bodyField.text?.toString().orEmpty())
            val mins = if (words == 0) 0 else ((words / 230.0).toInt()).coerceAtLeast(1)
            val tasks = extractChecklist(bodyField.text?.toString().orEmpty())
            val taskSuffix = if (tasks.isNotEmpty()) " · ${tasks.count { it.checked }}/${tasks.size} tasks" else ""
            statsText.text = "$words words · ~${mins}m$taskSuffix"
        }

        fun syncMode() {
            toggleBtn.text = if (previewMode) "✎ Edit Markdown" else "👁 Preview & Tasks"
            toolbar.visibility = if (previewMode) View.GONE else View.VISIBLE
            bodyField.visibility = if (previewMode) View.GONE else View.VISIBLE
            previewBox.visibility = if (previewMode) View.VISIBLE else View.GONE
            refreshStats()
            if (previewMode) {
                previewBox.removeAllViews()
                val md = bodyField.text?.toString().orEmpty()
                val tasks = extractChecklist(md)
                if (tasks.isNotEmpty()) {
                    previewBox.addView(activity.text("INTERACTIVE CHECKLIST", 11f, NotesStyle.accent, "sans-serif-medium"),
                        LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = activity.dp(4) })
                    tasks.forEach { task ->
                        val cb = CheckBox(activity).apply {
                            text = task.label.ifBlank { "(empty task)" }
                            isChecked = task.checked
                            setTextColor(if (task.checked) NotesStyle.muted else NotesStyle.ink)
                            setOnCheckedChangeListener { _, _ ->
                                val toggled = toggleChecklistItem(bodyField.text?.toString().orEmpty(), task.lineIndex)
                                bodyField.setText(toggled)
                                if (existing != null) {
                                    quickStore.updateNote(existing.id, titleField.text?.toString().orEmpty(), toggled, existing.note)
                                    onSaved()
                                }
                                syncMode()
                            }
                        }
                        previewBox.addView(cb)
                    }
                    previewBox.addView(View(activity).apply { setBackgroundColor(NotesStyle.rule) },
                        LinearLayout.LayoutParams(-1, activity.dp(1)).apply { topMargin = activity.dp(8); bottomMargin = activity.dp(8) })
                }
                val rendered = Html.fromHtml(renderPreviewHtml(md), Html.FROM_HTML_MODE_COMPACT)
                previewBox.addView(TextView(activity).apply {
                    text = rendered
                    textSize = 15f
                    setTextColor(NotesStyle.ink)
                    setLineSpacing(activity.dp(3).toFloat(), 1.12f)
                })
            }
        }

        toggleBtn.setOnClickListener {
            previewMode = !previewMode
            syncMode()
        }
        bodyField.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun afterTextChanged(s: Editable?) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = refreshStats()
        })
        syncMode()

        AlertDialog.Builder(activity)
            .setTitle(if (existing == null) "Markdown Note Studio" else "Edit Markdown Note")
            .setView(ScrollView(activity).apply { addView(root) })
            .setNegativeButton("Cancel", null)
            .setNeutralButton("→ EPUB Book") { _, _ ->
                val textBody = bodyField.text?.toString()?.trim().orEmpty()
                if (textBody.isEmpty()) return@setNeutralButton
                val title = titleField.text?.toString().orEmpty()
                if (existing != null) quickStore.updateNote(existing.id, title, textBody, existing.note)
                else quickStore.saveNote(title, textBody)
                runCatching { publishNoteAsEpub(activity, title, textBody) }.fold(
                    onSuccess = { entry ->
                        onSaved()
                        activity.inkNotice("Published '${entry.displayTitle}' to your Books shelf!", DialogPalette.Notes, long = true)
                    },
                    onFailure = { e ->
                        activity.inkNotice(e.message ?: "Could not publish EPUB", DialogPalette.Notes)
                    },
                )
            }
            .setPositiveButton("Save") { _, _ ->
                val textBody = bodyField.text?.toString()?.trim().orEmpty()
                if (textBody.isEmpty()) return@setPositiveButton
                val title = titleField.text?.toString().orEmpty()
                if (existing != null) {
                    quickStore.updateNote(existing.id, title, textBody, existing.note)
                    activity.inkNotice("Updated Markdown note", DialogPalette.Notes)
                } else {
                    quickStore.saveNote(title, textBody)
                    activity.inkNotice("Saved to Notes Vault", DialogPalette.Notes)
                }
                onSaved()
            }
            .inkShow(DialogPalette.Notes)
    }
}
