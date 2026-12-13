package dev.inkframe

import org.junit.Assert.assertEquals
import org.junit.Test

class AudioTimelineTest {
    @Test
    fun acceptsClockPositionsWithoutOverflow() {
        assertEquals(20_000, AudioFormats.timestamp(" 20 "))
        assertEquals(65_000, AudioFormats.timestamp("1:05"))
        assertEquals(3_725_000, AudioFormats.timestamp("1:02:05"))
        for (bad in listOf("", "1:", "0:60", "1:60:03", "-1", "2147483647")) {
            org.junit.Assert.assertNull(bad, AudioFormats.timestamp(bad))
        }
    }

    @Test
    fun trackBoundariesUseOneContinuousBookClock() {
        val timeline = AudioTimeline(listOf(5000, 3300, 2000))
        assertEquals(10300, timeline.duration)
        assertEquals(5000, timeline.startOf(1))
        assertEquals(AudioTimeline.Location(0, 4999), timeline.locate(4999))
        assertEquals(AudioTimeline.Location(1, 0), timeline.locate(5000))
        assertEquals(AudioTimeline.Location(1, 2750), timeline.locate(7750))
        assertEquals(AudioTimeline.Location(2, 0), timeline.locate(8300))
    }

    @Test
    fun seekingOutsideTheBookClampsToItsEnds() {
        val timeline = AudioTimeline(listOf(300, 200))
        assertEquals(AudioTimeline.Location(0, 0), timeline.locate(Int.MIN_VALUE))
        assertEquals(AudioTimeline.Location(1, 200), timeline.locate(Int.MAX_VALUE))
    }

    @Test
    fun groupedImportsAppearOnTheAudiobookShelfAndInAudioStats() {
        val entry = ShelfEntry("media-test.audioalbum", "Example", 0, -1)
        assertEquals(true, entry.audiobook)
        assertEquals(ActivityJournal.AUDIOBOOK, ActivityJournal.kind(entry.id, rtl = false))
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsDurationOverflow() {
        AudioTimeline(listOf(Int.MAX_VALUE, 1000))
    }
}
