package dev.inkframe

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.LinearLayout
import android.widget.ScrollView
import dev.inkframe.ReaderStyle.dp
import dev.inkframe.ReaderStyle.text
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Locale

internal data class DictionaryDefinition(
    val partOfSpeech: String,
    val meaning: String,
    val example: String = "",
)

internal data class DictionaryEntry(
    val word: String,
    val phonetic: String,
    val definitions: List<DictionaryDefinition>,
)

/**
 * Tap-to-define word dictionary with local offline cache and 1-tap saving
 * into Inkframe's Notes & Highlights Vocabulary Vault (`#vocabulary`).
 */
internal object DictionaryLookup {
    private const val PREFS = "inkframe-dict-cache"

    fun cleanWord(selection: String): String =
        selection.trim()
            .split(Regex("\\s+")).firstOrNull().orEmpty()
            .trim { !it.isLetter() && it != '-' }
            .lowercase(Locale.ROOT)
            .take(48)

    fun parseApiJson(fallbackWord: String, json: String): DictionaryEntry? {
        if (json.isBlank() || !json.trimStart().startsWith("[")) return null
        val word = Regex(""""word"\s*:\s*"((?:\\.|[^"\\])*)"""").find(json)?.groupValues?.get(1)
            ?.let(::unescapeJson)?.ifBlank { fallbackWord } ?: fallbackWord
        val phonetic = Regex(""""(?:phonetic|text)"\s*:\s*"(/[^"\\]+/|\u02c8[^"\\]+|[^"\\]{2,32})"""")
            .find(json)?.groupValues?.get(1)?.let(::unescapeJson).orEmpty()

        val defs = mutableListOf<DictionaryDefinition>()
        val meaningSplit = json.split(""""partOfSpeech"""")
        for (idx in 1 until meaningSplit.size) {
            val chunk = meaningSplit[idx]
            val pos = Regex("""^\s*:\s*"((?:\\.|[^"\\])*)"""").find(chunk)?.groupValues?.get(1)
                ?.let(::unescapeJson).orEmpty()
            val defRegex = Regex(""""definition"\s*:\s*"((?:\\.|[^"\\])*)"""")
            for (dm in defRegex.findAll(chunk).take(3)) {
                val meaning = unescapeJson(dm.groupValues[1]).trim()
                if (meaning.isEmpty()) continue
                val afterDef = chunk.substring(dm.range.last, (dm.range.last + 260).coerceAtMost(chunk.length))
                val example = Regex(""""example"\s*:\s*"((?:\\.|[^"\\])*)"""").find(afterDef)
                    ?.groupValues?.get(1)?.let(::unescapeJson).orEmpty()
                defs += DictionaryDefinition(pos, meaning, example)
                if (defs.size >= 6) break
            }
            if (defs.size >= 6) break
        }
        if (defs.isEmpty()) return null
        return DictionaryEntry(word, phonetic, defs)
    }

    private fun unescapeJson(s: String): String =
        s.replace("\\\"", "\"").replace("\\n", " ").replace("\\\\", "\\")

    fun lookup(context: Context, rawSelection: String): DictionaryEntry? {
        val word = cleanWord(rawSelection)
        if (word.isEmpty()) return null
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        prefs.getString("w:$word", null)?.let { cached ->
            parseApiJson(word, cached)?.let { return it }
        }
        val encoded = URLEncoder.encode(word, "UTF-8")
        val conn = (URL("https://api.dictionaryapi.dev/api/v2/entries/en/$encoded").openConnection() as HttpURLConnection).apply {
            connectTimeout = 7_000
            readTimeout = 8_000
            setRequestProperty("User-Agent", "InkFrameReader/1.0")
        }
        return try {
            if (conn.responseCode !in 200..299) null
            else {
                val body = conn.inputStream.bufferedReader().use { it.readText() }
                val parsed = parseApiJson(word, body)
                if (parsed != null) prefs.edit().putString("w:$word", body.take(24_000)).apply()
                parsed
            }
        } finally {
            conn.disconnect()
        }
    }

    fun showDialog(activity: Activity, rawSelection: String, sourceTitle: String) {
        val word = cleanWord(rawSelection)
        if (word.isEmpty()) {
            activity.inkNotice("Select a word to define.", DialogPalette.Book)
            return
        }
        val content = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(activity.dp(20), activity.dp(10), activity.dp(20), activity.dp(8))
            addView(activity.text("Looking up “$word”…", 14f, BookStyle.muted))
        }
        val dialog = AlertDialog.Builder(activity)
            .setTitle(word.replaceFirstChar { it.uppercase() })
            .setView(ScrollView(activity).apply { addView(content) })
            .setNegativeButton("Close", null)
            .setNeutralButton("Wiktionary") { _, _ ->
                val url = "https://en.wiktionary.org/wiki/" + URLEncoder.encode(word, "UTF-8")
                runCatching { activity.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
            }
            .inkShow(DialogPalette.Book)

        Thread {
            val result = runCatching { lookup(activity.applicationContext, word) }.getOrNull()
            activity.runOnUiThread {
                if (activity.isDestroyed || !dialog.isShowing) return@runOnUiThread
                content.removeAllViews()
                if (result == null) {
                    content.addView(activity.text(
                        "No cached or online definition found for “$word”. Tap Wiktionary to search online.",
                        14f, BookStyle.muted,
                    ))
                    return@runOnUiThread
                }
                if (result.phonetic.isNotBlank()) {
                    content.addView(activity.text(result.phonetic, 14f, BookStyle.accent, "sans-serif-medium"),
                        LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = activity.dp(8) })
                }
                result.definitions.forEachIndexed { idx, def ->
                    val prefix = if (def.partOfSpeech.isNotBlank()) "(${def.partOfSpeech}) " else ""
                    content.addView(activity.text("${idx + 1}. $prefix${def.meaning}", 14f, BookStyle.ink),
                        LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = activity.dp(4) })
                    if (def.example.isNotBlank()) {
                        content.addView(activity.text("“${def.example}”", 12f, BookStyle.muted),
                            LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = activity.dp(8) })
                    }
                }
                val saveBtn = activity.text("+ Save to Vocabulary Notes (#vocabulary)", 13f, BookStyle.accent, "sans-serif-medium").apply {
                    setPadding(0, activity.dp(10), 0, activity.dp(4))
                    setOnClickListener {
                        val firstDef = result.definitions.firstOrNull()?.meaning.orEmpty()
                        val body = "${result.word} ${result.phonetic}\n$firstDef".trim()
                        QuickNotesStore(activity).saveNote(
                            title = "Vocabulary · ${result.word}",
                            body = body,
                            note = "From $sourceTitle #vocabulary",
                            color = HighlightTone.OCEAN.id,
                            location = sourceTitle,
                        )
                        activity.inkNotice("Saved '${result.word}' to Notes Vault (#vocabulary)", DialogPalette.Book)
                        dialog.dismiss()
                    }
                }
                content.addView(saveBtn)
            }
        }.start()
    }
}
