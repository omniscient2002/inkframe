package dev.inkframe

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FocusTimerEngineTest {
    @Test fun completesFocusSessionLogsDurationAndTransitionsToBreak() {
        var state = FocusTimerEngine.selectPhase(FocusSessionState(), FocusPhase.DEEP_FOCUS, customMinutes = 1)
        state = FocusTimerEngine.start(state)
        assertTrue(state.running)

        val (mid, midLogged) = FocusTimerEngine.tick(state, 30_000L)
        assertEquals(0L, midLogged)
        assertEquals(30_000L, mid.remainingMs)
        assertEquals(0.5f, mid.progressFraction, 0.01f)

        val (done, doneLogged) = FocusTimerEngine.tick(mid, 30_000L)
        assertEquals(60_000L, doneLogged)
        assertFalse(done.running)
        assertEquals(1, done.completedFocusSessions)
        assertEquals(FocusPhase.SHORT_BREAK, done.phase)
    }

    @Test fun fourthFocusSessionRewardsLongBreakAndBreakDoesNotLogReadingMs() {
        var state = FocusSessionState(
            phase = FocusPhase.DEEP_FOCUS,
            totalMs = 60_000L,
            remainingMs = 1_000L,
            running = true,
            completedFocusSessions = 3,
        )
        val (afterFourth, logged) = FocusTimerEngine.tick(state, 1_000L)
        assertEquals(60_000L, logged)
        assertEquals(4, afterFourth.completedFocusSessions)
        assertEquals(FocusPhase.LONG_BREAK, afterFourth.phase)

        val runningBreak = FocusTimerEngine.start(afterFourth)
        val (afterBreak, breakLogged) = FocusTimerEngine.tick(runningBreak, runningBreak.totalMs)
        assertEquals(0L, breakLogged)
        assertEquals(FocusPhase.DEEP_FOCUS, afterBreak.phase)
    }

    @Test fun formatsClockCorrectlyWithCeilRounding() {
        assertEquals("00:00", FocusTimerEngine.formatClock(0L))
        assertEquals("00:01", FocusTimerEngine.formatClock(200L))
        assertEquals("25:00", FocusTimerEngine.formatClock(25 * 60_000L))
        assertEquals("01:05", FocusTimerEngine.formatClock(65_000L))
    }

    @Test fun reconcileKeepsCountingWhileScreenIsClosedAndCompletesOnce() {
        val s = FocusSessionState(totalMs = 60_000L, remainingMs = 60_000L, running = true)
        val (mid, l1) = FocusTimerEngine.reconcile(s, endAtMs = 100_000L, nowMs = 70_000L)
        assertEquals(30_000L, mid.remainingMs); assertEquals(0L, l1)
        assertTrue(mid.running)
        val (done, l2) = FocusTimerEngine.reconcile(mid, endAtMs = 100_000L, nowMs = 200_000L)
        assertEquals(60_000L, l2); assertFalse(done.running)
    }
}
