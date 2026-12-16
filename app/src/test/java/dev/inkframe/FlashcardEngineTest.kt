package dev.inkframe

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FlashcardEngineTest {
    @Test fun sm2ProgressesIntervalsAcrossGoodEasyHardAndResetsOnAgain() {
        val day = 20_000L
        var sched = FlashcardSchedule("card-1")
        sched = FlashcardEngine.review(sched, RecallRating.GOOD, day)
        assertEquals(1, sched.repetitions)
        assertEquals(1, sched.intervalDays)
        assertEquals(day + 1, sched.dueEpochDay)

        sched = FlashcardEngine.review(sched, RecallRating.GOOD, day + 1)
        assertEquals(2, sched.repetitions)
        assertEquals(6, sched.intervalDays)

        val easy = FlashcardEngine.review(sched, RecallRating.EASY, day + 7)
        assertTrue("Easy interval should exceed 15d, was ${easy.intervalDays}", easy.intervalDays >= 15)

        val lapsed = FlashcardEngine.review(easy, RecallRating.AGAIN, day + 30)
        assertEquals(0, lapsed.repetitions)
        assertEquals(0, lapsed.intervalDays)
        assertEquals(day + 30, lapsed.dueEpochDay)
        assertTrue(lapsed.easeFactor >= 1.3)
    }

    @Test fun buildsSmartPromptsAndExportsAnkiTsv() {
        val vocab = VaultItem(
            id = "v1",
            kind = VaultSourceKind.QUICK_NOTE,
            sourceId = "v1",
            sourceTitle = "Vocabulary · ephemeral",
            locationLabel = "Meditations",
            quote = "ephemeral /ɪˈfɛm.ə.ɹəl/\nLasting for a very short time.",
            note = "From Meditations #vocabulary",
            tags = listOf("vocabulary"),
        )
        val prompt = FlashcardEngine.buildPrompt(vocab)
        assertTrue(prompt.frontText.contains("ephemeral"))
        assertTrue(prompt.backText.contains("short time"))

        val tsv = FlashcardEngine.exportAnkiTsv(listOf(vocab))
        assertTrue(tsv.contains("#separator:tab"))
        assertTrue(tsv.contains("Define “ephemeral”"))
        assertTrue(tsv.contains("vocabulary"))
    }

    @Test fun roundTripsSchedulesJson() {
        val list = listOf(
            FlashcardSchedule("id-1", repetitions = 3, intervalDays = 14, easeFactor = 2.62, dueEpochDay = 20050L, totalReviews = 4),
            FlashcardSchedule("id-2", repetitions = 0, intervalDays = 0, easeFactor = 1.95, dueEpochDay = 20010L, totalReviews = 2),
        )
        val decoded = FlashcardEngine.decodeSchedules(FlashcardEngine.encodeSchedules(list))
        assertEquals(2, decoded.size)
        assertEquals(14, decoded["id-1"]!!.intervalDays)
        assertEquals(2.62, decoded["id-1"]!!.easeFactor, 0.005)
        assertEquals(20010L, decoded["id-2"]!!.dueEpochDay)
    }
}
