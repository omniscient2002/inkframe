package dev.inkframe

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.widget.EditText
import android.widget.LinearLayout
import dev.inkframe.ReaderStyle.dp
import kotlin.math.pow

internal data class CharacterEntry(
    val name: String,
    val role: String,
)

/**
 * Voice & Smart AudioBook Player-inspired pure-Kotlin helpers:
 * - Pause-duration-aware Smart Auto-Rewind curve (2s..15s)
 * - Smooth exponential Sleep Timer fade-out curve (last 12 seconds)
 * - Per-book Character & Cast Glossary codec and dialog
 */
internal object AudiobookProTools {
    const val PREF_AUTO_REWIND = "audio-auto-rewind"

    fun computeAutoRewindMs(pausedDurationMs: Long): Int = when {
        pausedDurationMs < 10_000L -> 0
        pausedDurationMs <= 60_000L -> 2_000
        pausedDurationMs <= 600_000L -> 5_000
        pausedDurationMs <= 3_600_000L -> 10_000
        else -> 15_000
    }

    fun sleepFadeVolume(remainingMs: Long, fadeWindowMs: Long = 12_000L): Float {
        if (fadeWindowMs <= 0L || remainingMs >= fadeWindowMs) return 1f
        if (remainingMs <= 0L) return 0f
        val linear = (remainingMs.toDouble() / fadeWindowMs.toDouble()).coerceIn(0.0, 1.0)
        return linear.pow(1.4).toFloat().coerceIn(0f, 1f)
    }

    fun encodeGlossary(entries: List<CharacterEntry>): String = buildString {
        append('[')
        entries.forEachIndexed { idx, c ->
            if (idx > 0) append(',')
            append("{\"name\":\"").append(MiniJson.escape(c.name))
                .append("\",\"role\":\"").append(MiniJson.escape(c.role)).append("\"}")
        }
        append(']')
    }

    fun decodeGlossary(raw: String?): List<CharacterEntry> {
        if (raw.isNullOrBlank()) return emptyList()
        return MiniJson.parseObjectsArray(raw).mapNotNull { m ->
            val name = m["name"]?.trim()?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            CharacterEntry(name, m["role"].orEmpty().trim())
        }
    }

    fun loadGlossary(context: Context, bookId: String): List<CharacterEntry> =
        decodeGlossary(context.getSharedPreferences("reader", Context.MODE_PRIVATE).getString("audio-cast:$bookId", null))

    fun saveGlossary(context: Context, bookId: String, entries: List<CharacterEntry>) {
        context.getSharedPreferences("reader", Context.MODE_PRIVATE)
            .edit().putString("audio-cast:$bookId", encodeGlossary(entries)).apply()
    }

    fun showGlossaryDialog(activity: Activity, bookId: String, bookTitle: String) {
        val cast = loadGlossary(activity, bookId)
        val builder = AlertDialog.Builder(activity)
            .setTitle("Cast & Characters · $bookTitle")
            .setNegativeButton("Close", null)
            .setPositiveButton("+ Add character") { _, _ -> promptAddCharacter(activity, bookId, bookTitle) }
        if (cast.isEmpty()) {
            builder.setMessage("Keep track of character names, houses, and plot roles while listening to complex stories.")
        } else {
            val labels = cast.map { c -> if (c.role.isBlank()) c.name else "${c.name} — ${c.role}" }.toTypedArray()
            builder.setItems(labels) { _, idx ->
                val picked = cast[idx]
                AlertDialog.Builder(activity)
                    .setTitle(picked.name)
                    .setMessage(picked.role.ifBlank { "No notes yet." })
                    .setNegativeButton("Back") { _, _ -> showGlossaryDialog(activity, bookId, bookTitle) }
                    .setNeutralButton("Remove") { _, _ ->
                        saveGlossary(activity, bookId, cast.filterIndexed { i, _ -> i != idx })
                        showGlossaryDialog(activity, bookId, bookTitle)
                    }
                    .inkShow(DialogPalette.Audio)
            }
        }
        builder.inkShow(DialogPalette.Audio)
    }

    private fun promptAddCharacter(activity: Activity, bookId: String, bookTitle: String) {
        val nameField = EditText(activity).apply { hint = "Character name"; isSingleLine = true }
        val roleField = EditText(activity).apply { hint = "Role, house, or relationship"; minLines = 2 }
        val box = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(activity.dp(20), activity.dp(8), activity.dp(20), activity.dp(4))
            addView(nameField, LinearLayout.LayoutParams(-1, activity.dp(48)).apply { bottomMargin = activity.dp(8) })
            addView(roleField, LinearLayout.LayoutParams(-1, -2))
        }
        AlertDialog.Builder(activity)
            .setTitle("Add character note")
            .setView(box)
            .setNegativeButton("Cancel") { _, _ -> showGlossaryDialog(activity, bookId, bookTitle) }
            .setPositiveButton("Save") { _, _ ->
                val name = nameField.text?.toString()?.trim().orEmpty()
                if (name.isNotEmpty()) {
                    val updated = loadGlossary(activity, bookId) + CharacterEntry(name.take(80), roleField.text?.toString()?.trim().orEmpty().take(240))
                    saveGlossary(activity, bookId, updated)
                }
                showGlossaryDialog(activity, bookId, bookTitle)
            }
            .inkShow(DialogPalette.Audio)
    }
}
