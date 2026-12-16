package dev.inkframe

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

internal data class JournalEntry(
    val id: String,
    val kind: String,
    val finishedAt: Long,
    val rating: Int,
    val abandoned: Boolean,
)

internal data class ActivityTotals(val readingMs: Long, val listeningMs: Long)
internal data class ActivityDay(val day: LocalDate, val readingMs: Long, val listeningMs: Long, val watchingMs: Long)
internal data class ActivityStreak(val currentDays: Int, val longestDays: Int, val activeDaysLast30: Int)
internal data class MonthlyRecap(
    val monthLabel: String,
    val readingMs: Long,
    val listeningMs: Long,
    val watchingMs: Long,
    val completedCount: Int,
) {
    val totalMs: Long get() = readingMs + listeningMs + watchingMs
}

internal class ActivityJournal(context: Context) : SQLiteOpenHelper(context, "activity.db", null, 1) {
    override fun onConfigure(db: SQLiteDatabase) {
        super.onConfigure(db)
        db.enableWriteAheadLogging()
        runCatching { db.execSQL("PRAGMA synchronous = NORMAL") }
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("""CREATE TABLE journal (
            item TEXT PRIMARY KEY, kind TEXT NOT NULL, finished_at INTEGER NOT NULL DEFAULT 0,
            rating INTEGER NOT NULL DEFAULT 0 CHECK(rating BETWEEN 0 AND 10),
            abandoned INTEGER NOT NULL DEFAULT 0 CHECK(abandoned IN (0, 1))
        )""".trimIndent())
        db.execSQL("""CREATE TABLE activity (
            day TEXT NOT NULL, kind TEXT NOT NULL, duration INTEGER NOT NULL,
            PRIMARY KEY(day, kind)
        )""".trimIndent())
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        error("Missing Activity journal migration from $oldVersion to $newVersion")
    }

    fun entries(): List<JournalEntry> =
        readableDatabase.query("journal", arrayOf("item", "kind", "finished_at", "rating", "abandoned"),
            null, null, null, null, "finished_at DESC").use { rows ->
            buildList {
                while (rows.moveToNext()) add(JournalEntry(
                    rows.getString(0), rows.getString(1), rows.getLong(2), rows.getInt(3), rows.getInt(4) == 1
                ))
            }
        }

    fun entry(id: String, kind: String): JournalEntry =
        readableDatabase.query("journal", arrayOf("finished_at", "rating", "abandoned", "kind"),
            "item = ?", arrayOf(id), null, null, null).use { row ->
            if (row.moveToFirst()) JournalEntry(id, row.getString(3), row.getLong(0), row.getInt(1), row.getInt(2) == 1)
            else JournalEntry(id, kind, 0, 0, false)
        }

    fun setProgressStatus(id: String, kind: String, finishedAt: Long, abandoned: Boolean) {
        update(id, kind) {
            put("finished_at", finishedAt)
            put("abandoned", if (abandoned) 1 else 0)
        }
    }

    fun setKind(id: String, kind: String) {
        require(kind == COMIC || kind == MANGA)
        update(id, kind) { put("kind", kind) }
    }

    fun setRating(id: String, kind: String, halfStars: Int) {
        require(halfStars in 0..10)
        update(id, kind) { put("rating", halfStars) }
    }

    fun addTime(kind: String, timestamp: Long, durationMs: Long) {
        if (durationMs <= 0) return
        val day = Instant.ofEpochMilli(timestamp).atZone(ZoneId.systemDefault()).toLocalDate().toString()
        val db = writableDatabase
        db.beginTransaction()
        try {
            db.execSQL("INSERT OR IGNORE INTO activity(day, kind, duration) VALUES (?, ?, 0)", arrayOf<Any>(day, kind))
            db.execSQL("UPDATE activity SET duration = duration + ? WHERE day = ? AND kind = ?",
                arrayOf<Any>(durationMs, day, kind))
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun week(from: LocalDate): List<ActivityDay> {
        val days = (0L..6L).map { day -> ActivityDay(from.plusDays(day), 0, 0, 0) }.toMutableList()
        readableDatabase.rawQuery("""
            SELECT day, SUM(CASE WHEN kind IN ('comic', 'manga', 'book') THEN duration ELSE 0 END),
                        SUM(CASE WHEN kind IN ('audiobook', 'music') THEN duration ELSE 0 END),
                        SUM(CASE WHEN kind = 'video' THEN duration ELSE 0 END)
            FROM activity WHERE day BETWEEN ? AND ? GROUP BY day
        """.trimIndent(), arrayOf(from.toString(), from.plusDays(6).toString())).use { rows ->
            while (rows.moveToNext()) {
                val date = LocalDate.parse(rows.getString(0))
                val index = java.time.temporal.ChronoUnit.DAYS.between(from, date).toInt()
                if (index in days.indices) days[index] = ActivityDay(date, rows.getLong(1), rows.getLong(2), rows.getLong(3))
            }
        }
        return days
    }

    fun activeDates(): Set<LocalDate> = readableDatabase.rawQuery(
        "SELECT day FROM activity GROUP BY day HAVING SUM(duration) > 0",
        null,
    ).use { rows ->
        buildSet {
            while (rows.moveToNext()) {
                runCatching { LocalDate.parse(rows.getString(0)) }.getOrNull()?.let(::add)
            }
        }
    }

    fun dailyTotals(from: LocalDate, to: LocalDate): Map<LocalDate, Long> = readableDatabase.rawQuery(
        "SELECT day, SUM(duration) FROM activity WHERE day BETWEEN ? AND ? GROUP BY day",
        arrayOf(from.toString(), to.toString()),
    ).use { rows ->
        buildMap {
            while (rows.moveToNext()) {
                val date = runCatching { LocalDate.parse(rows.getString(0)) }.getOrNull() ?: continue
                put(date, rows.getLong(1).coerceAtLeast(0L))
            }
        }
    }

    fun monthlyRecap(today: LocalDate, history: List<JournalEntry>): MonthlyRecap {
        val firstDay = today.withDayOfMonth(1)
        val lastDay = today.withDayOfMonth(today.lengthOfMonth())
        var reading = 0L
        var listening = 0L
        var watching = 0L
        readableDatabase.rawQuery(
            """
            SELECT SUM(CASE WHEN kind IN ('comic', 'manga', 'book') THEN duration ELSE 0 END),
                   SUM(CASE WHEN kind IN ('audiobook', 'music') THEN duration ELSE 0 END),
                   SUM(CASE WHEN kind = 'video' THEN duration ELSE 0 END)
            FROM activity WHERE day BETWEEN ? AND ?
            """.trimIndent(),
            arrayOf(firstDay.toString(), lastDay.toString()),
        ).use { row ->
            if (row.moveToFirst()) {
                reading = row.getLong(0)
                listening = row.getLong(1)
                watching = row.getLong(2)
            }
        }
        val monthStartMs = firstDay.atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
        val nextMonthMs = firstDay.plusMonths(1).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
        val completed = history.count { !it.abandoned && it.finishedAt in monthStartMs until nextMonthMs }
        val monthLabel = today.month.getDisplayName(java.time.format.TextStyle.FULL, java.util.Locale.getDefault()) + " " + today.year
        return MonthlyRecap(monthLabel, reading, listening, watching, completed)
    }

    private fun update(id: String, kind: String, change: ContentValues.() -> Unit) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            val initial = ContentValues().apply { put("item", id); put("kind", kind) }
            db.insertWithOnConflict("journal", null, initial, SQLiteDatabase.CONFLICT_IGNORE)
            db.update("journal", ContentValues().apply(change), "item = ?", arrayOf(id))
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    companion object {
        const val COMIC = "comic"
        const val MANGA = "manga"
        const val AUDIOBOOK = "audiobook"
        const val BOOK = "book"
        const val MUSIC = "music"
        const val VIDEO = "video"

        fun kind(fileId: String, rtl: Boolean): String = when {
            fileId.endsWith(".epub", ignoreCase = true) -> BOOK
            AudioFormats.isBookFile(fileId) -> AUDIOBOOK
            rtl -> MANGA
            else -> COMIC
        }

        fun rating(halfStars: Int) = if (halfStars % 2 == 0) "${halfStars / 2}" else "${halfStars / 2}.5"

        fun computeStreak(activeDays: Set<LocalDate>, today: LocalDate): ActivityStreak {
            if (activeDays.isEmpty()) return ActivityStreak(0, 0, 0)
            val cutoff30 = today.minusDays(29)
            val recent30 = activeDays.count { !it.isBefore(cutoff30) && !it.isAfter(today) }

            // Current streak counts back from today (or yesterday if user hasn't read yet today)
            var current = 0
            var cursor = if (today in activeDays) today else today.minusDays(1)
            while (cursor in activeDays) {
                current++
                cursor = cursor.minusDays(1)
            }

            // Longest streak across all recorded days
            val sorted = activeDays.sorted()
            var longest = 0
            var run = 0
            var prev: LocalDate? = null
            for (d in sorted) {
                run = if (prev != null && prev.plusDays(1) == d) run + 1 else 1
                if (run > longest) longest = run
                prev = d
            }
            return ActivityStreak(current, longest, recent30)
        }

        fun exportJournalMarkdown(library: List<ShelfEntry>, history: List<JournalEntry>): String {
            val byId = library.associateBy(ShelfEntry::id)
            val formatter = java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd")
            val logged = history.filter { it.finishedAt > 0 || it.rating > 0 || it.abandoned }
            return buildString {
                appendLine("# Inkframe Reading & Listening Journal")
                appendLine()
                appendLine("_${logged.size} logged titles_")
                appendLine()
                if (logged.isEmpty()) {
                    appendLine("No finished or rated titles recorded yet.")
                    return@buildString
                }
                for (entry in logged) {
                    val title = byId[entry.id]?.displayTitle ?: entry.id
                    val status = when {
                        entry.finishedAt > 0 -> "Finished " + formatter.format(
                            Instant.ofEpochMilli(entry.finishedAt).atZone(ZoneId.systemDefault()),
                        )
                        entry.abandoned -> "Did not finish"
                        else -> "In progress"
                    }
                    val rateStr = if (entry.rating > 0) " · ★ ${rating(entry.rating)}/5" else ""
                    appendLine("- **$title** (${entry.kind}) — $status$rateStr")
                }
            }
        }
    }
}
