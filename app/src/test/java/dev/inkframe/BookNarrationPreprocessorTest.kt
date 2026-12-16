package dev.inkframe

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BookNarrationPreprocessorTest {
    @Test
    fun convertsChapterAndPartRomanNumeralsToNumbers() {
        assertEquals("Chapter 5.", BookNarrationPreprocessor.normalizeForSpeech("CHAPTER V.", isStandaloneLine = true))
        assertEquals("Chapter 4. The rabbit sends in a little bill", BookNarrationPreprocessor.normalizeForSpeech("CHAPTER IV. THE RABBIT SENDS IN A LITTLE BILL", isStandaloneLine = true))
        assertEquals("Part 9, The Return", BookNarrationPreprocessor.normalizeForSpeech("Part IX — The Return"))
        assertEquals("Book 3, Act 2, Scene 4", BookNarrationPreprocessor.normalizeForSpeech("Book III, Act II, Scene IV"))
    }

    @Test
    fun convertsRegnalAndHistoricalRomanNumeralsWithoutBreakingPronounI() {
        assertEquals(
            "Henry the eighth met Louis the fourteenth before World War 2.",
            BookNarrationPreprocessor.normalizeForSpeech("Henry VIII met Louis XIV before World War II."),
        )
        assertEquals("I went to Chapter 12.", BookNarrationPreprocessor.normalizeForSpeech("I went to Chapter XII."))
        assertEquals("Chapter 12.", BookNarrationPreprocessor.normalizeForSpeech("XII.", isStandaloneLine = true))
    }

    @Test
    fun expandsLiteraryAbbreviationsAndStripsFootnotesAndSceneBreaks() {
        assertEquals(
            "Doctor Jekyll met Mister Hyde at Saint Paul, page 42.",
            BookNarrationPreprocessor.normalizeForSpeech("Dr. Jekyll met Mr. Hyde at St. Paul, p. 42.[3]"),
        )
        assertEquals("", BookNarrationPreprocessor.normalizeForSpeech("* * *"))
        assertEquals("", BookNarrationPreprocessor.normalizeForSpeech("---"))
    }

    @Test
    fun segmentsChapterWithExactOffsetsAndAudiobookPauses() {
        val chapter = "CHAPTER V.\nAdvice from a Caterpillar\nThe Caterpillar and Alice looked at each other. \"Who are you?\" said the Caterpillar."
        val segments = BookNarrationPreprocessor.segmentChapter(chapter)
        assertEquals(4, segments.size)
        assertEquals("Chapter 5.", segments[0].spokenText)
        assertTrue(segments[0].isHeading)
        assertEquals(550, segments[0].pauseAfterMs)
        assertEquals("CHAPTER V.", chapter.substring(segments[0].rawStart, segments[0].rawEnd))
        assertEquals("The Caterpillar and Alice looked at each other.", chapter.substring(segments[2].rawStart, segments[2].rawEnd))
        assertEquals(320, segments[3].pauseAfterMs)
    }

    @Test
    fun buildsValidWavHeaderAndPcm16AndSceneBatches() {
        val header = ChapterAudiobookRenderer.buildWavHeader(pcmDataBytes = 48000, sampleRate = 24000)
        assertEquals(44, header.size)
        assertEquals("RIFF", String(header, 0, 4))
        assertEquals("WAVE", String(header, 8, 4))
        assertEquals("data", String(header, 36, 4))

        val pcm = ChapterAudiobookRenderer.floatSamplesToPcm16LE(floatArrayOf(-1.5f, 0.0f, 1.5f))
        assertEquals(6, pcm.size)

        val longChapter = "CHAPTER V.\n" + (1..80).joinToString(" ") { "Sentence $it tells a vivid story about Alice." }
        val batches = ChapterAudiobookRenderer.buildSceneBatches(longChapter, maxChars = 1200)
        assertTrue("Expected >= 3 batches, got ${batches.size}", batches.size >= 3)
        assertTrue(batches.first().startsWith("Chapter 5."))
        assertTrue(batches.all { it.length <= 1250 })
    }
}
