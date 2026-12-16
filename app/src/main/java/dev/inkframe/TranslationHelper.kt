package dev.inkframe

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.widget.LinearLayout
import android.widget.ScrollView
import dev.inkframe.ReaderStyle.dp
import dev.inkframe.ReaderStyle.pressable
import dev.inkframe.ReaderStyle.text
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

internal data class TranslationLang(val code: String, val label: String)

/**
 * Pure-Kotlin quick phrase translation helper powered by the free MyMemory API
 * with local offline caching and 1-tap saving into Inkframe's Notes Vault (`#translation`).
 */
internal object TranslationHelper {
    private const val PREFS = "inkframe-translate-cache"

    val languages = listOf(
        TranslationLang("en", "English"),
        TranslationLang("es", "Spanish"),
        TranslationLang("fr", "French"),
        TranslationLang("de", "German"),
        TranslationLang("ja", "Japanese"),
        TranslationLang("hi", "Hindi"),
        TranslationLang("ko", "Korean"),
        TranslationLang("pt", "Portuguese"),
        TranslationLang("it", "Italian"),
        TranslationLang("ar", "Arabic"),
        TranslationLang("zh", "Chinese"),
    )

    fun parseMyMemoryJson(json: String): String? {
        if (json.isBlank()) return null
        val m = Regex(""""translatedText"\s*:\s*"((?:\\.|[^"\\])*)"""").find(json) ?: return null
        val raw = m.groupValues[1]
            .replace("\\\"", "\"")
            .replace("\\n", "\n")
            .replace("\\/", "/")
            .replace("\\\\", "\\")
            .let(BookFormatConverter::decodeEntities)
            .trim()
        if (raw.isEmpty() || raw.contains("PLEASE SELECT TWO DISTINCT LANGUAGES", ignoreCase = true)) return null
        return raw
    }

    fun langPair(sourceCode: String, targetCode: String): String {
        val src = sourceCode.trim().lowercase().ifBlank { "autodetect" }
        val dst = targetCode.trim().lowercase().ifBlank { "en" }
        return "$src|$dst"
    }

    fun translate(context: Context, rawText: String, targetLang: String): String? {
        val snippet = rawText.trim().replace(Regex("\\s+"), " ").take(420)
        if (snippet.isEmpty()) return null
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val cacheKey = "tr:$targetLang:${snippet.hashCode()}"
        prefs.getString(cacheKey, null)?.takeIf { it.isNotBlank() }?.let { return it }

        val src = if (targetLang == "en") "es" else "en"
        val q = URLEncoder.encode(snippet, "UTF-8")
        val pair = URLEncoder.encode(langPair(src, targetLang), "UTF-8")
        val url = "https://api.mymemory.translated.net/get?q=$q&langpair=$pair"
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 8_000
            readTimeout = 9_000
            setRequestProperty("User-Agent", "InkFrameReader/1.0")
        }
        return try {
            if (conn.responseCode !in 200..299) null
            else {
                val body = conn.inputStream.bufferedReader().use { it.readText() }
                val parsed = parseMyMemoryJson(body)
                if (parsed != null) prefs.edit().putString(cacheKey, parsed).apply()
                parsed
            }
        } finally {
            conn.disconnect()
        }
    }

    fun showDialog(activity: Activity, rawSelection: String, sourceTitle: String) {
        val snippet = rawSelection.trim().replace(Regex("\\s+"), " ").take(420)
        if (snippet.isEmpty()) return
        val prefs = activity.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        var targetCode = prefs.getString("target_lang", "en").orEmpty().ifBlank { "en" }

        val body = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(activity.dp(20), activity.dp(8), activity.dp(20), activity.dp(8))
        }
        val langBtn = activity.text("", 13f, BookStyle.accent, "sans-serif-medium").apply {
            setPadding(activity.dp(10), activity.dp(7), activity.dp(10), activity.dp(7))
            background = activity.pressable(BookStyle.background, 8)
        }
        val origView = activity.text("“$snippet”", 14f, BookStyle.muted)
        val resultView = activity.text("Translating…", 16f, BookStyle.ink, "serif")
        val saveBtn = activity.text("+ Save phrase to Notes Vault (#translation)", 13f, BookStyle.accent, "sans-serif-medium").apply {
            setPadding(0, activity.dp(10), 0, activity.dp(4))
            visibility = android.view.View.GONE
        }

        body.addView(langBtn, LinearLayout.LayoutParams(-2, -2).apply { bottomMargin = activity.dp(10) })
        body.addView(origView, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = activity.dp(10) })
        body.addView(resultView, LinearLayout.LayoutParams(-1, -2))
        body.addView(saveBtn)

        var latestTranslation = ""
        fun runLookup() {
            val langLabel = languages.firstOrNull { it.code == targetCode }?.label ?: targetCode
            langBtn.text = "Target language: $langLabel ▾"
            resultView.text = "Translating to $langLabel…"
            saveBtn.visibility = android.view.View.GONE
            val currentTarget = targetCode
            Thread {
                val out = runCatching { translate(activity.applicationContext, snippet, currentTarget) }.getOrNull()
                activity.runOnUiThread {
                    if (activity.isDestroyed) return@runOnUiThread
                    if (out.isNullOrBlank()) {
                        resultView.text = "No cached or online translation available right now."
                    } else {
                        latestTranslation = out
                        resultView.text = out
                        saveBtn.visibility = android.view.View.VISIBLE
                    }
                }
            }.start()
        }

        langBtn.setOnClickListener {
            AlertDialog.Builder(activity)
                .setTitle("Translate to")
                .setItems(languages.map { it.label }.toTypedArray()) { _, idx ->
                    targetCode = languages[idx].code
                    prefs.edit().putString("target_lang", targetCode).apply()
                    runLookup()
                }
                .inkShow(DialogPalette.Book)
        }

        val dialog = AlertDialog.Builder(activity)
            .setTitle("Quick Translate")
            .setView(ScrollView(activity).apply { addView(body) })
            .setNegativeButton("Close", null)
            .inkShow(DialogPalette.Book)

        saveBtn.setOnClickListener {
            if (latestTranslation.isNotBlank()) {
                QuickNotesStore(activity).saveNote(
                    title = "Translation · $sourceTitle",
                    body = "$snippet\n→ $latestTranslation",
                    note = "From $sourceTitle #translation",
                    color = HighlightTone.MINT.id,
                    location = sourceTitle,
                )
                activity.inkNotice("Saved translation to Notes Vault (#translation)", DialogPalette.Book)
                dialog.dismiss()
            }
        }
        runLookup()
    }
}
