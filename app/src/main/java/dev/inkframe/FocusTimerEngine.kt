package dev.inkframe

import android.content.Context
import java.time.LocalDate
import java.util.Locale

internal enum class FocusPhase(val label: String, val defaultMinutes: Int) {
    QUICK_READ("Quick Read", 15),
    DEEP_FOCUS("Deep Focus", 25),
    STUDY_SPRINT("Study Sprint", 50),
    SHORT_BREAK("Short Break", 5),
    LONG_BREAK("Long Break", 15),
}

internal data class FocusSessionState(
    val phase: FocusPhase = FocusPhase.DEEP_FOCUS,
    val totalMs: Long = FocusPhase.DEEP_FOCUS.defaultMinutes * 60_000L,
    val remainingMs: Long = FocusPhase.DEEP_FOCUS.defaultMinutes * 60_000L,
    val running: Boolean = false,
    val completedFocusSessions: Int = 0,
    val completedFocusMs: Long = 0L,
) {
    val progressFraction: Float
        get() = if (totalMs <= 0L) 0f else (1f - (remainingMs.toFloat() / totalMs.toFloat())).coerceIn(0f, 1f)

    val isBreak: Boolean
        get() = phase == FocusPhase.SHORT_BREAK || phase == FocusPhase.LONG_BREAK
}

/**
 * Pure-Kotlin Pomodoro & deep reading focus timer state machine with deterministic ticking
 * and automatic completion reporting so sessions can be logged into [ActivityJournal].
 */
internal object FocusTimerEngine {
    fun selectPhase(state: FocusSessionState, phase: FocusPhase, customMinutes: Int? = null): FocusSessionState {
        val mins = (customMinutes ?: phase.defaultMinutes).coerceIn(1, 180)
        val ms = mins * 60_000L
        return state.copy(
            phase = phase,
            totalMs = ms,
            remainingMs = ms,
            running = false,
        )
    }

    fun start(state: FocusSessionState): FocusSessionState {
        if (state.remainingMs <= 0L) {
            return state.copy(remainingMs = state.totalMs, running = true)
        }
        return state.copy(running = true)
    }

    fun pause(state: FocusSessionState): FocusSessionState = state.copy(running = false)

    fun reset(state: FocusSessionState): FocusSessionState =
        state.copy(remainingMs = state.totalMs, running = false)

    /**
     * Advances the timer by [deltaMs]. Returns `(nextState, finishedSessionDurationMs)` where
     * `finishedSessionDurationMs > 0` exactly once on the tick that finishes a focus (non-break) session.
     */
    fun tick(state: FocusSessionState, deltaMs: Long): Pair<FocusSessionState, Long> {
        if (!state.running || deltaMs <= 0L) return state to 0L
        val nextRemaining = (state.remainingMs - deltaMs).coerceAtLeast(0L)
        if (nextRemaining > 0L) {
            return state.copy(remainingMs = nextRemaining) to 0L
        }
        val loggedMs = if (!state.isBreak) state.totalMs else 0L
        val nextCompleted = if (!state.isBreak) state.completedFocusSessions + 1 else state.completedFocusSessions
        val nextPhase = when {
            state.isBreak -> FocusPhase.DEEP_FOCUS
            nextCompleted % 4 == 0 -> FocusPhase.LONG_BREAK
            else -> FocusPhase.SHORT_BREAK
        }
        val nextDuration = nextPhase.defaultMinutes * 60_000L
        return FocusSessionState(
            phase = nextPhase,
            totalMs = nextDuration,
            remainingMs = nextDuration,
            running = false,
            completedFocusSessions = nextCompleted,
            completedFocusMs = state.completedFocusMs + loggedMs,
        ) to loggedMs
    }

    fun formatClock(ms: Long): String {
        val totalSec = ((ms.coerceAtLeast(0L) + 999L) / 1000L).toInt()
        val mins = totalSec / 60
        val secs = totalSec % 60
        return String.format(Locale.ROOT, "%02d:%02d", mins, secs)
    }

    /**
     * Reconciles a persisted [FocusSessionState] against wall-clock [nowMs] using its
     * stored [endAtMs] deadline so timers keep counting down accurately when leaving
     * the Focus Studio screen, switching apps, or locking the device.
     */
    fun reconcile(state: FocusSessionState, endAtMs: Long, nowMs: Long): Pair<FocusSessionState, Long> {
        if (!state.running) return state to 0L
        if (endAtMs <= 0L) return state.copy(running = false) to 0L
        val left = endAtMs - nowMs
        if (left > 0L) {
            return state.copy(remainingMs = left.coerceAtMost(state.totalMs.coerceAtLeast(left))) to 0L
        }
        return tick(state, state.remainingMs.coerceAtLeast(1L))
    }
}

internal data class PersistedFocusSession(
    val state: FocusSessionState,
    val endAtMs: Long,
)

internal data class FocusStats(
    val todayMinutes: Int,
    val totalSessions: Int,
    val totalMinutes: Int,
)

internal class FocusStatsStore(context: Context) {
    private val prefs = context.getSharedPreferences("inkframe-focus-studio", Context.MODE_PRIVATE)

    fun recordCompletedSession(durationMs: Long, today: LocalDate = LocalDate.now()) {
        val mins = (durationMs / 60_000L).toInt().coerceAtLeast(1)
        val dayKey = "day:${today}"
        prefs.edit()
            .putInt(dayKey, prefs.getInt(dayKey, 0) + mins)
            .putInt("total_sessions", prefs.getInt("total_sessions", 0) + 1)
            .putInt("total_minutes", prefs.getInt("total_minutes", 0) + mins)
            .apply()
    }

    fun load(today: LocalDate = LocalDate.now()): FocusStats = FocusStats(
        todayMinutes = prefs.getInt("day:$today", 0),
        totalSessions = prefs.getInt("total_sessions", 0),
        totalMinutes = prefs.getInt("total_minutes", 0),
    )

    fun saveSession(state: FocusSessionState, endAtMs: Long) {
        prefs.edit()
            .putString("active_phase", state.phase.name)
            .putLong("active_total_ms", state.totalMs)
            .putLong("active_remaining_ms", state.remainingMs)
            .putBoolean("active_running", state.running)
            .putLong("active_end_at_ms", if (state.running) endAtMs else 0L)
            .putInt("active_completed_count", state.completedFocusSessions)
            .putLong("active_completed_ms", state.completedFocusMs)
            .apply()
    }

    fun loadSession(): PersistedFocusSession {
        val phaseName = prefs.getString("active_phase", null)
        val phase = FocusPhase.entries.firstOrNull { it.name == phaseName } ?: FocusPhase.DEEP_FOCUS
        val defaultMs = phase.defaultMinutes * 60_000L
        val totalMs = prefs.getLong("active_total_ms", defaultMs).coerceAtLeast(60_000L)
        val remainingMs = prefs.getLong("active_remaining_ms", totalMs).coerceIn(0L, totalMs)
        val running = prefs.getBoolean("active_running", false)
        val endAtMs = prefs.getLong("active_end_at_ms", 0L)
        val state = FocusSessionState(
            phase = phase,
            totalMs = totalMs,
            remainingMs = remainingMs,
            running = running,
            completedFocusSessions = prefs.getInt("active_completed_count", 0),
            completedFocusMs = prefs.getLong("active_completed_ms", 0L),
        )
        return PersistedFocusSession(state, endAtMs)
    }
}
