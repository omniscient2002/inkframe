package dev.inkframe

import android.content.Context
import java.util.Locale

internal enum class QuickCommandId {
    FOCUS_STUDIO,
    DAILY_REVIEW,
    FLASHCARDS,
    THEME_STUDIO,
    AMBIENCE,
    OPDS_CATALOG,
    LIVE_RADIO,
    WORKSPACE_BACKUP,
}

internal data class QuickCommand(
    val id: QuickCommandId,
    val title: String,
    val subtitle: String,
    val icon: InkIcon,
    val keywords: String,
)

/**
 * Pure-Kotlin Quick Command Palette matcher and Recent Search history helper
 * powering instant keyboard-driven navigation inside Global Library Search.
 */
internal object QuickCommands {
    val all = listOf(
        QuickCommand(QuickCommandId.FOCUS_STUDIO, "Focus Timer", "Pomodoro & AMOLED Zen", InkIcon.TIMER,
            "focus pomodoro timer study sprint zen session"),
        QuickCommand(QuickCommandId.DAILY_REVIEW, "Daily Review", "Resurface today’s highlights", InkIcon.SPARKLE,
            "daily review resurface highlights readwise notes"),
        QuickCommand(QuickCommandId.FLASHCARDS, "Flashcards", "SM-2 Active Recall & Anki", InkIcon.NOTES,
            "flashcards cards srs spaced repetition recall anki vocabulary"),
        QuickCommand(QuickCommandId.THEME_STUDIO, "Theme Studio", "Custom accent, font & OLED Black", InkIcon.SPARKLE,
            "theme studio color accent palette oled black dark font typography"),
        QuickCommand(QuickCommandId.AMBIENCE, "Focus Ambience", "Rain, Brown Noise & Fireplace", InkIcon.AMBIENCE,
            "ambience soundscape rain brown noise fireplace ocean library focus audio"),
        QuickCommand(QuickCommandId.OPDS_CATALOG, "OPDS Catalog", "Browse Standard Ebooks & servers", InkIcon.BOOK,
            "opds catalog standard ebooks gutenberg calibre kavita komga download"),
        QuickCommand(QuickCommandId.LIVE_RADIO, "Live Radio", "Global stations, SomaFM & M3U streams", InkIcon.RADIO,
            "radio live stream somafm jazz classical lofi fm tuner"),
        QuickCommand(QuickCommandId.WORKSPACE_BACKUP, "Brain Snapshot", "Export or merge feeds, notes & theme", InkIcon.SAVED,
            "backup snapshot export restore json sync workspace portable"),
    )

    fun match(query: String): List<QuickCommand> {
        val q = query.trim().lowercase(Locale.ROOT)
        if (q.isEmpty()) return all
        val tokens = q.split(Regex("\\s+")).filter(String::isNotBlank)
        return all.filter { cmd ->
            val haystack = "${cmd.title} ${cmd.subtitle} ${cmd.keywords}".lowercase(Locale.ROOT)
            tokens.all { tok -> haystack.contains(tok) }
        }
    }

    fun recordRecent(existing: List<String>, rawQuery: String, maxSize: Int = 8): List<String> {
        val clean = rawQuery.trim()
        if (clean.length < 2) return existing
        val filtered = existing.filterNot { it.equals(clean, ignoreCase = true) }
        return (listOf(clean) + filtered).take(maxSize.coerceAtLeast(1))
    }

    fun loadRecents(context: Context): List<String> {
        val raw = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_RECENTS, null) ?: return emptyList()
        return raw.split('\u001F').filter(String::isNotBlank).take(8)
    }

    fun saveRecent(context: Context, query: String) {
        val updated = recordRecent(loadRecents(context), query)
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(KEY_RECENTS, updated.joinToString("\u001F")).apply()
    }

    fun clearRecents(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().remove(KEY_RECENTS).apply()
    }

    private const val PREFS = "inkframe-search-recents"
    private const val KEY_RECENTS = "recent_queries"
}
