package dev.inkframe

import android.content.Context
import java.time.LocalDate
import kotlin.math.roundToInt

internal enum class RecallRating(val label: String, val quality: Int) {
    AGAIN("Again", 1),
    HARD("Hard", 3),
    GOOD("Good", 4),
    EASY("Easy", 5),
}

internal data class FlashcardSchedule(
    val itemId: String,
    val repetitions: Int = 0,
    val intervalDays: Int = 0,
    val easeFactor: Double = 2.5,
    val dueEpochDay: Long = 0L,
    val totalReviews: Int = 0,
)

internal data class FlashcardPrompt(
    val frontLabel: String,
    val frontText: String,
    val backText: String,
    val backNote: String,
)

/**
 * Pure-Kotlin SM-2 Spaced Repetition scheduler, smart highlight-to-flashcard prompt builder,
 * and Anki-compatible TSV exporter powering Active Recall inside Inkframe's Notes Vault.
 */
internal object FlashcardEngine {
    fun review(
        current: FlashcardSchedule,
        rating: RecallRating,
        todayEpochDay: Long = LocalDate.now().toEpochDay(),
    ): FlashcardSchedule {
        val q = rating.quality
        val newEase = (current.easeFactor + (0.1 - (5 - q) * (0.08 + (5 - q) * 0.02)))
            .coerceIn(1.3, 3.2)

        val (nextReps, nextInterval) = when (rating) {
            RecallRating.AGAIN -> 0 to 0
            RecallRating.HARD -> {
                val interval = when {
                    current.repetitions == 0 -> 1
                    current.intervalDays <= 1 -> 2
                    else -> (current.intervalDays * 1.2).roundToInt().coerceAtLeast(current.intervalDays + 1)
                }
                (current.repetitions + 1) to interval
            }
            RecallRating.GOOD -> {
                val interval = when (current.repetitions) {
                    0 -> 1
                    1 -> 6
                    else -> (current.intervalDays * newEase).roundToInt().coerceAtLeast(current.intervalDays + 1)
                }
                (current.repetitions + 1) to interval
            }
            RecallRating.EASY -> {
                val interval = when (current.repetitions) {
                    0 -> 4
                    1 -> 9
                    else -> (current.intervalDays * newEase * 1.3).roundToInt().coerceAtLeast(current.intervalDays + 2)
                }
                (current.repetitions + 1) to interval
            }
        }
        return FlashcardSchedule(
            itemId = current.itemId,
            repetitions = nextReps,
            intervalDays = nextInterval,
            easeFactor = newEase,
            dueEpochDay = todayEpochDay + nextInterval,
            totalReviews = current.totalReviews + 1,
        )
    }

    fun previewIntervalLabel(current: FlashcardSchedule, rating: RecallRating, todayEpochDay: Long = LocalDate.now().toEpochDay()): String {
        val next = review(current, rating, todayEpochDay)
        return when {
            next.intervalDays <= 0 -> "Now"
            next.intervalDays == 1 -> "1d"
            next.intervalDays < 30 -> "${next.intervalDays}d"
            next.intervalDays < 365 -> "${(next.intervalDays / 30.0).roundToInt()}mo"
            else -> "${(next.intervalDays / 365.0).roundToInt()}y"
        }
    }

    fun dueCards(
        items: List<VaultItem>,
        schedules: Map<String, FlashcardSchedule>,
        todayEpochDay: Long = LocalDate.now().toEpochDay(),
    ): List<Pair<VaultItem, FlashcardSchedule>> = items.map { item ->
        val sched = schedules[item.id] ?: FlashcardSchedule(itemId = item.id)
        item to sched
    }.filter { (_, sched) ->
        sched.dueEpochDay <= todayEpochDay
    }.sortedWith(
        compareBy<Pair<VaultItem, FlashcardSchedule>> { it.second.dueEpochDay }
            .thenByDescending { it.first.favorite }
            .thenByDescending { "vocabulary" in it.first.tags },
    )

    fun buildPrompt(item: VaultItem): FlashcardPrompt {
        // Vocabulary cards saved by DictionaryLookup have sourceTitle = "Vocabulary · <word>"
        if (item.sourceTitle.startsWith("Vocabulary · ")) {
            val word = item.sourceTitle.removePrefix("Vocabulary · ").trim()
            return FlashcardPrompt(
                frontLabel = "VOCABULARY · ${item.locationLabel.ifBlank { "Dictionary" }}",
                frontText = "Define “$word”",
                backText = item.quote,
                backNote = item.note,
            )
        }
        if (item.note.isNotBlank()) {
            val cleanNote = item.note.replace(Regex("#[A-Za-z0-9_-]+"), "").trim()
            if (cleanNote.length >= 6) {
                return FlashcardPrompt(
                    frontLabel = "${item.kind.label.uppercase()} · ${item.sourceTitle}",
                    frontText = "Recall the passage for your note:\n\n“$cleanNote”",
                    backText = "“${item.quote}”",
                    backNote = item.locationLabel,
                )
            }
        }
        // Cloze-mask a salient word from the highlight for active recall
        val words = item.quote.trim().split(Regex("\\s+"))
        val targetIdx = words.indices
            .filter { words[it].count(Char::isLetter) >= 5 }
            .maxByOrNull { words[it].length }
            ?: (words.size / 2)
        val cloze = if (words.size >= 4 && targetIdx in words.indices) {
            words.mapIndexed { idx, w -> if (idx == targetIdx) "[ ··· ]" else w }.joinToString(" ")
        } else {
            "Recall this key idea from ${item.sourceTitle}"
        }
        return FlashcardPrompt(
            frontLabel = "${item.kind.label.uppercase()} · ${item.sourceTitle}",
            frontText = cloze,
            backText = "“${item.quote}”",
            backNote = listOf(item.locationLabel, item.note).filter(String::isNotBlank).joinToString(" · "),
        )
    }

    fun exportAnkiTsv(items: List<VaultItem>): String = buildString {
        appendLine("#separator:tab")
        appendLine("#html:false")
        appendLine("#tags column:3")
        for (item in items) {
            val prompt = buildPrompt(item)
            val front = "${prompt.frontLabel}: ${prompt.frontText}".replace('\t', ' ').replace('\n', ' ').trim()
            val back = listOf(prompt.backText, prompt.backNote)
                .filter(String::isNotBlank)
                .joinToString(" — ")
                .replace('\t', ' ')
                .replace('\n', ' ')
                .trim()
            val tags = (item.tags + item.kind.name.lowercase()).distinct().joinToString(" ")
            append(front).append('\t').append(back).append('\t').appendLine(tags)
        }
    }

    fun encodeSchedules(schedules: Collection<FlashcardSchedule>): String = buildString {
        append('[')
        schedules.forEachIndexed { idx, s ->
            if (idx > 0) append(',')
            append('{')
            append("\"id\":\"").append(MiniJson.escape(s.itemId)).append("\",")
            append("\"rep\":").append(s.repetitions).append(',')
            append("\"int\":").append(s.intervalDays).append(',')
            append("\"ef\":").append(String.format(java.util.Locale.ROOT, "%.3f", s.easeFactor)).append(',')
            append("\"due\":").append(s.dueEpochDay).append(',')
            append("\"tot\":").append(s.totalReviews)
            append('}')
        }
        append(']')
    }

    fun decodeSchedules(raw: String?): Map<String, FlashcardSchedule> {
        if (raw.isNullOrBlank()) return emptyMap()
        return MiniJson.parseObjectsArray(raw).mapNotNull { m ->
            val id = m["id"]?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            id to FlashcardSchedule(
                itemId = id,
                repetitions = m["rep"]?.toIntOrNull()?.coerceAtLeast(0) ?: 0,
                intervalDays = m["int"]?.toIntOrNull()?.coerceAtLeast(0) ?: 0,
                easeFactor = m["ef"]?.toDoubleOrNull()?.coerceIn(1.3, 3.2) ?: 2.5,
                dueEpochDay = m["due"]?.toLongOrNull() ?: 0L,
                totalReviews = m["tot"]?.toIntOrNull()?.coerceAtLeast(0) ?: 0,
            )
        }.toMap()
    }
}

internal class FlashcardStore(context: Context) {
    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun loadAll(): Map<String, FlashcardSchedule> =
        FlashcardEngine.decodeSchedules(prefs.getString(KEY_SCHEDULES, null))

    fun save(schedule: FlashcardSchedule) {
        val map = loadAll().toMutableMap()
        map[schedule.itemId] = schedule
        prefs.edit().putString(KEY_SCHEDULES, FlashcardEngine.encodeSchedules(map.values)).apply()
    }

    fun mergeAll(incoming: Map<String, FlashcardSchedule>) {
        if (incoming.isEmpty()) return
        val merged = loadAll().toMutableMap()
        incoming.forEach { (id, sched) ->
            val existing = merged[id]
            if (existing == null || sched.totalReviews > existing.totalReviews) {
                merged[id] = sched
            }
        }
        prefs.edit().putString(KEY_SCHEDULES, FlashcardEngine.encodeSchedules(merged.values)).apply()
    }

    companion object {
        const val PREFS_NAME = "inkframe-flashcards"
        const val KEY_SCHEDULES = "schedules_json"
    }
}
