package dev.inkframe

import android.app.Activity
import android.app.AlertDialog
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import dev.inkframe.ReaderStyle.dp
import dev.inkframe.ReaderStyle.pressable
import dev.inkframe.ReaderStyle.readerBack
import dev.inkframe.ReaderStyle.surface
import dev.inkframe.ReaderStyle.text
import kotlin.math.min

/**
 * Custom radial progress ring drawn with smooth anti-aliased strokes and a subtle
 * breathing halo while a focus session is active.
 */
internal class FocusRingView(context: Context) : View(context) {
    var progress: Float = 0f
        set(value) {
            field = value.coerceIn(0f, 1f)
            invalidate()
        }
    var trackColor: Int = Color.DKGRAY
    var accentColor: Int = Color.WHITE
    var pulsePhase: Float = 0f
        set(value) {
            field = value
            invalidate()
        }
    var active: Boolean = false

    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val arcPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val haloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
    }
    private val bounds = RectF()

    override fun onDraw(canvas: Canvas) {
        val side = min(width, height).toFloat()
        if (side <= 0f) return
        val stroke = (side * 0.055f).coerceAtLeast(10f)
        val pad = stroke * 1.45f
        val left = (width - side) / 2f + pad
        val top = (height - side) / 2f + pad
        bounds.set(left, top, left + side - pad * 2f, top + side - pad * 2f)

        trackPaint.color = trackColor
        trackPaint.strokeWidth = stroke
        canvas.drawOval(bounds, trackPaint)

        if (active) {
            val glowAlpha = (38 + (kotlin.math.sin(pulsePhase.toDouble()) * 24).toInt()).coerceIn(14, 72)
            haloPaint.color = ColorUtils.setAlphaComponent(accentColor, glowAlpha)
            haloPaint.strokeWidth = stroke * 1.8f
            canvas.drawArc(bounds, -90f, 360f * progress.coerceAtLeast(0.015f), false, haloPaint)
        }

        arcPaint.color = accentColor
        arcPaint.strokeWidth = stroke
        canvas.drawArc(bounds, -90f, 360f * progress, false, arcPaint)
    }
}

/**
 * Calming Pomodoro Reading & Study Focus Studio with radial timer canvas, integrated
 * offline Ambient Soundscape switcher, AMOLED Minimalist Lockdown mode, and automatic
 * private streak logging into [ActivityJournal].
 */
internal class FocusStudioActivity : Activity() {
    private var state = FocusSessionState()
    private var endAtMs = 0L
    private var amoledMinimal = false
    private var pulseRadians = 0f

    // Diff caches so 200ms timer ticks never re-allocate drawables or spam WindowManager IPC
    private var lastAppliedMinimal: Boolean? = null
    private var lastAppliedRunning: Boolean? = null
    private var lastAppliedPhase: FocusPhase? = null
    private var lastAppliedSound: SoundscapePreset? = null
    private var soundButtonsInitialized = false
    private var lastAppliedClock = ""
    private var lastAppliedSubtitle = ""
    private var lastAppliedPlayLabel = ""
    private var lastAppliedStats = ""
    private val ambienceListener: () -> Unit = { handler.post { if (!isDestroyed) syncUi() } }

    private val handler = Handler(Looper.getMainLooper())
    private val statsStore by lazy { FocusStatsStore(this) }
    private val journal by lazy { ActivityJournal(this) }
    private val notifications by lazy { getSystemService(NotificationManager::class.java) }

    private lateinit var root: LinearLayout
    private lateinit var topBar: LinearLayout
    private lateinit var presetScroller: HorizontalScrollView
    private lateinit var ambiencePanel: LinearLayout
    private lateinit var statsRow: LinearLayout
    private lateinit var ring: FocusRingView
    private lateinit var phaseLabel: TextView
    private lateinit var clockText: TextView
    private lateinit var subtitleText: TextView
    private lateinit var playPauseBtn: TextView
    private lateinit var resetBtn: TextView
    private lateinit var minimalBtn: TextView
    private lateinit var statsSummary: TextView
    private val soundButtons = mutableMapOf<SoundscapePreset, TextView>()
    private val presetButtons = mutableMapOf<FocusPhase, TextView>()

    private val ticker = object : Runnable {
        override fun run() {
            if (!state.running) return
            val now = System.currentTimeMillis()
            pulseRadians = (pulseRadians + 0.14f) % 6.28318f
            val (next, finishedMs) = FocusTimerEngine.reconcile(state, endAtMs, now)
            state = next
            if (!state.running) {
                endAtMs = 0L
                persistAndNotify()
            }
            if (finishedMs > 0L) {
                recordCompletedFocus(finishedMs, now)
            }
            syncUi()
            if (state.running) handler.postDelayed(this, 200L)
        }
    }

    private fun recordCompletedFocus(finishedMs: Long, nowMs: Long) {
        statsStore.recordCompletedSession(finishedMs)
        runCatching { journal.addTime(ActivityJournal.BOOK, nowMs, finishedMs) }
        val mins = (finishedMs / 60_000L).toInt().coerceAtLeast(1)
        runCatching { InkRewardsEngine.recordEvent(this, "focus", (mins * 2 + 20).coerceAtLeast(30)) }
        inkNotice("Focus session complete! Logged ${mins}m to your reading streak.", DialogPalette.Home, long = true)
    }

    private fun persistAndNotify() {
        statsStore.saveSession(state, endAtMs)
        updateFocusNotification()
    }

    private fun updateFocusNotification() {
        runCatching {
            if (!state.running || endAtMs <= System.currentTimeMillis()) {
                notifications.cancel(FOCUS_NOTIFICATION_ID)
                return
            }
            notifications.createNotificationChannel(
                NotificationChannel(FOCUS_CHANNEL_ID, "Focus Timer", NotificationManager.IMPORTANCE_LOW),
            )
            val openIntent = PendingIntent.getActivity(
                this,
                5201,
                Intent(this, FocusStudioActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            val notif = Notification.Builder(this, FOCUS_CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_audio_notification)
                .setContentTitle("${state.phase.label} in progress")
                .setContentText("Tap to return to Focus Studio")
                .setUsesChronometer(true)
                .setChronometerCountDown(true)
                .setWhen(endAtMs)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setContentIntent(openIntent)
                .build()
            notifications.notify(FOCUS_NOTIFICATION_ID, notif)
        }
    }

    private fun restoreFromPersistence() {
        val saved = statsStore.loadSession()
        val now = System.currentTimeMillis()
        val (reconciled, finishedMs) = FocusTimerEngine.reconcile(saved.state, saved.endAtMs, now)
        state = reconciled
        endAtMs = if (reconciled.running) saved.endAtMs else 0L
        if (finishedMs > 0L) {
            persistAndNotify()
            recordCompletedFocus(finishedMs, now)
        } else {
            updateFocusNotification()
        }
        handler.removeCallbacks(ticker)
        if (state.running) handler.postDelayed(ticker, 200L)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        loadAppAppearance()
        super.onCreate(savedInstanceState)
        applyAppSystemBars()

        root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(HomeStyle.background)
            setPadding(dp(20), dp(14), dp(20), dp(18))
            fitsSystemWindows = true
        }

        // Top bar
        topBar = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        topBar.addView(readerBack("Back to library", HomeStyle.ink, HomeStyle.surface) { finish() })
        topBar.addView(text("Focus Studio", 26f, HomeStyle.ink, "serif").apply {
            gravity = Gravity.CENTER
            isAccessibilityHeading = true
        }, LinearLayout.LayoutParams(0, -2, 1f))
        minimalBtn = text("Zen", 13f, HomeStyle.accent, "sans-serif-medium").apply {
            gravity = Gravity.CENTER
            minHeight = dp(40)
            setPadding(dp(12), dp(6), dp(12), dp(6))
            background = pressable(HomeStyle.surface, 10)
            setOnClickListener {
                amoledMinimal = !amoledMinimal
                syncUi()
            }
        }
        topBar.addView(minimalBtn, LinearLayout.LayoutParams(-2, -2))
        root.addView(topBar)

        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
        }

        // Phase presets strip
        val presetStrip = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(12), 0, dp(6))
        }
        FocusPhase.entries.forEachIndexed { idx, phase ->
            val chip = text("${phase.label} · ${phase.defaultMinutes}m", 13f, HomeStyle.ink, "sans-serif-medium").apply {
                gravity = Gravity.CENTER
                setPadding(dp(12), dp(8), dp(12), dp(8))
                setOnClickListener {
                    state = FocusTimerEngine.selectPhase(state, phase)
                    endAtMs = 0L
                    handler.removeCallbacks(ticker)
                    persistAndNotify()
                    syncUi()
                }
            }
            presetButtons[phase] = chip
            presetStrip.addView(chip, LinearLayout.LayoutParams(-2, -2).apply {
                if (idx > 0) marginStart = dp(8)
            })
        }
        val customBtn = text("Custom…", 13f, HomeStyle.accent, "sans-serif-medium").apply {
            gravity = Gravity.CENTER
            setPadding(dp(12), dp(8), dp(12), dp(8))
            background = pressable(HomeStyle.surface, 10)
            setOnClickListener { showCustomDurationDialog() }
        }
        presetStrip.addView(customBtn, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(8) })
        presetScroller = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(presetStrip)
        }
        body.addView(presetScroller, LinearLayout.LayoutParams(-1, -2))

        // Center radial timer frame
        val dialFrame = FrameLayout(this).apply {
            setOnClickListener {
                if (amoledMinimal) {
                    amoledMinimal = false
                    syncUi()
                }
            }
        }
        ring = FocusRingView(this)
        dialFrame.addView(ring, FrameLayout.LayoutParams(-1, -1))
        val dialCenter = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
        }
        phaseLabel = text("", 14f, HomeStyle.accent, "sans-serif-medium").apply { gravity = Gravity.CENTER }
        clockText = text("25:00", 52f, HomeStyle.ink, "serif").apply { gravity = Gravity.CENTER }
        subtitleText = text("Tap Start to begin a distraction-free session", 12f, HomeStyle.muted).apply {
            gravity = Gravity.CENTER
        }
        dialCenter.addView(phaseLabel)
        dialCenter.addView(clockText, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(2) })
        dialCenter.addView(subtitleText, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(4) })
        dialFrame.addView(dialCenter, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER))
        body.addView(dialFrame, LinearLayout.LayoutParams(dp(264), dp(264)).apply {
            topMargin = dp(14)
            bottomMargin = dp(14)
        })

        // Transport controls
        val controls = LinearLayout(this).apply { gravity = Gravity.CENTER }
        playPauseBtn = text("Start Focus", 16f, HomeStyle.onAccent, "sans-serif-medium").apply {
            gravity = Gravity.CENTER
            minWidth = dp(148)
            minHeight = dp(50)
            setPadding(dp(22), dp(12), dp(22), dp(12))
            background = pressable(HomeStyle.accent, 25)
            setOnClickListener { toggleTimer() }
        }
        resetBtn = text("Reset", 15f, HomeStyle.ink, "sans-serif-medium").apply {
            gravity = Gravity.CENTER
            minHeight = dp(50)
            setPadding(dp(18), dp(12), dp(18), dp(12))
            background = pressable(HomeStyle.surface, 25)
            setOnClickListener {
                handler.removeCallbacks(ticker)
                state = FocusTimerEngine.reset(state)
                endAtMs = 0L
                persistAndNotify()
                syncUi()
            }
        }
        controls.addView(playPauseBtn)
        controls.addView(resetBtn, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(10) })
        body.addView(controls, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(16) })

        // Stats banner
        statsRow = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(12), dp(16), dp(12))
            background = surface(HomeStyle.surface, 12)
        }
        statsSummary = text("", 13f, HomeStyle.ink, "sans-serif-medium").apply { gravity = Gravity.CENTER }
        statsRow.addView(statsSummary)
        body.addView(statsRow, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(14) })

        // Integrated offline ambient soundscape mixer
        ambiencePanel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(12), dp(14), dp(12))
            background = surface(HomeStyle.surface, 14)
        }
        val ambHead = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        ambHead.addView(text("Ambient Focus Soundscape", 15f, HomeStyle.ink, "serif"),
            LinearLayout.LayoutParams(0, -2, 1f))
        ambHead.addView(text("Mixer ›", 13f, HomeStyle.accent, "sans-serif-medium").apply {
            setPadding(dp(8), dp(4), dp(4), dp(4))
            setOnClickListener { AmbientSoundscapeEngine.showDialog(this@FocusStudioActivity, DialogPalette.Home) { syncUi() } }
        })
        ambiencePanel.addView(ambHead, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })

        SoundscapePreset.entries.chunked(2).forEach { pair ->
            val row = LinearLayout(this)
            pair.forEachIndexed { idx, preset ->
                val btn = text(preset.label, 13f, HomeStyle.ink, "sans-serif-medium").apply {
                    gravity = Gravity.CENTER
                    setPadding(dp(8), dp(10), dp(8), dp(10))
                    setOnClickListener {
                        if (AmbientSoundscapeEngine.activePreset == preset) {
                            AmbientSoundscapeEngine.stop()
                        } else {
                            getSharedPreferences("reader", Context.MODE_PRIVATE)
                                .edit().putString("last-soundscape", preset.name).apply()
                            AmbientSoundscapeEngine.start(this@FocusStudioActivity, preset)
                            if (state.running) {
                                runCatching { InkRewardsEngine.recordEvent(this@FocusStudioActivity, "focus_ambience", 15) }
                            }
                        }
                        syncUi()
                    }
                }
                soundButtons[preset] = btn
                row.addView(btn, LinearLayout.LayoutParams(0, -2, 1f).apply {
                    if (idx > 0) marginStart = dp(8)
                })
            }
            ambiencePanel.addView(row, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })
        }
        body.addView(ambiencePanel, LinearLayout.LayoutParams(-1, -2))

        root.addView(ScrollView(this).apply {
            isVerticalScrollBarEnabled = false
            addView(body)
        }, LinearLayout.LayoutParams(-1, 0, 1f))

        val host = FrameLayout(this).apply {
            addView(root, FrameLayout.LayoutParams(-1, -1))
        }
        StickyNotesAssistant.attachTo(
            activity = this,
            host = host,
            contextProvider = { "Focus · ${state.phase.label}" },
            bottomOffsetDp = 22,
        )
        setContentView(host)
        AmbientSoundscapeEngine.addListener(ambienceListener)
        restoreFromPersistence()
        syncUi()
    }

    override fun onResume() {
        super.onResume()
        restoreFromPersistence()
        syncUi()
    }

    override fun onPause() {
        if (state.running) {
            val (reconciled, _) = FocusTimerEngine.reconcile(state, endAtMs, System.currentTimeMillis())
            state = reconciled
            statsStore.saveSession(state, endAtMs)
        }
        handler.removeCallbacks(ticker)
        super.onPause()
    }

    private fun toggleTimer() {
        if (state.running) {
            val (reconciled, _) = FocusTimerEngine.reconcile(state, endAtMs, System.currentTimeMillis())
            state = FocusTimerEngine.pause(reconciled)
            endAtMs = 0L
            handler.removeCallbacks(ticker)
        } else {
            state = FocusTimerEngine.start(state)
            endAtMs = System.currentTimeMillis() + state.remainingMs
            if (AmbientSoundscapeEngine.activePreset != null) {
                runCatching { InkRewardsEngine.recordEvent(this, "focus_ambience", 15) }
            }
            handler.removeCallbacks(ticker)
            handler.postDelayed(ticker, 200L)
        }
        persistAndNotify()
        syncUi()
    }

    private fun showCustomDurationDialog() {
        val input = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_NUMBER
            hint = "Minutes (1–180)"
            setText("35")
            setSelection(text.length)
        }
        val box = LinearLayout(this).apply {
            setPadding(dp(20), dp(10), dp(20), dp(4))
            addView(input, LinearLayout.LayoutParams(-1, -2))
        }
        AlertDialog.Builder(this)
            .setTitle("Custom focus length")
            .setView(box)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Set") { _, _ ->
                val mins = input.text?.toString()?.trim()?.toIntOrNull()?.coerceIn(1, 180) ?: return@setPositiveButton
                handler.removeCallbacks(ticker)
                state = FocusTimerEngine.selectPhase(state, FocusPhase.DEEP_FOCUS, customMinutes = mins)
                endAtMs = 0L
                persistAndNotify()
                syncUi()
            }
            .inkShow(DialogPalette.Home)
    }

    private fun syncUi() {
        val accent = HomeStyle.accent

        if (lastAppliedRunning != state.running) {
            lastAppliedRunning = state.running
            if (state.running) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            ring.active = state.running
        }

        if (lastAppliedMinimal != amoledMinimal) {
            lastAppliedMinimal = amoledMinimal
            val bg = if (amoledMinimal) Color.BLACK else HomeStyle.background
            val ink = if (amoledMinimal) Color.WHITE else HomeStyle.ink
            val muted = if (amoledMinimal) 0xFF9CA3AF.toInt() else HomeStyle.muted
            root.setBackgroundColor(bg)
            applyAppSystemBars(light = !amoledMinimal && ReaderStyle.light)
            presetScroller.visibility = if (amoledMinimal) View.GONE else View.VISIBLE
            ambiencePanel.visibility = if (amoledMinimal) View.GONE else View.VISIBLE
            statsRow.visibility = if (amoledMinimal) View.GONE else View.VISIBLE
            minimalBtn.text = if (amoledMinimal) "Exit Zen" else "Zen"
            ring.trackColor = if (amoledMinimal) 0xFF1E1F26.toInt() else HomeStyle.surface
            ring.accentColor = accent
            phaseLabel.setTextColor(accent)
            clockText.setTextColor(ink)
            subtitleText.setTextColor(muted)
        }

        ring.progress = state.progressFraction
        ring.pulsePhase = pulseRadians

        val nextClock = FocusTimerEngine.formatClock(state.remainingMs)
        if (nextClock != lastAppliedClock) {
            lastAppliedClock = nextClock
            clockText.text = nextClock
        }

        val currentSound = AmbientSoundscapeEngine.activePreset
        val nextSubtitle = when {
            amoledMinimal && state.running -> "AMOLED Zen · Tap ring to exit"
            currentSound != null -> "Playing ${currentSound.label}"
            state.running -> "Deep focus active"
            state.isBreak -> "Rest your eyes · Ready for break"
            else -> "Logs straight into your private streak"
        }
        if (nextSubtitle != lastAppliedSubtitle) {
            lastAppliedSubtitle = nextSubtitle
            subtitleText.text = nextSubtitle
        }

        val nextPlayLabel = when {
            state.running -> "Pause"
            state.remainingMs < state.totalMs -> "Resume"
            state.isBreak -> "Start Break"
            else -> "Start Focus"
        }
        if (nextPlayLabel != lastAppliedPlayLabel) {
            lastAppliedPlayLabel = nextPlayLabel
            playPauseBtn.text = nextPlayLabel
        }

        if (lastAppliedPhase != state.phase) {
            lastAppliedPhase = state.phase
            phaseLabel.text = state.phase.label.uppercase()
            presetButtons.forEach { (phase, chip) ->
                val on = state.phase == phase
                chip.background = pressable(if (on) HomeStyle.accent else HomeStyle.surface, 10)
                chip.setTextColor(if (on) HomeStyle.onAccent else HomeStyle.ink)
            }
        }

        if (!soundButtonsInitialized || lastAppliedSound != currentSound) {
            soundButtonsInitialized = true
            lastAppliedSound = currentSound
            soundButtons.forEach { (preset, btn) ->
                val on = currentSound == preset
                btn.text = if (on) "● ${preset.label}" else preset.label
                btn.background = pressable(if (on) HomeStyle.accent else HomeStyle.background, 10)
                btn.setTextColor(if (on) HomeStyle.onAccent else HomeStyle.ink)
            }
        }

        val stats = statsStore.load()
        val nextStats = "Today: ${stats.todayMinutes}m focused  ·  All-time: ${stats.totalSessions} sessions (${stats.totalMinutes}m)"
        if (nextStats != lastAppliedStats) {
            lastAppliedStats = nextStats
            statsSummary.text = nextStats
        }
    }

    override fun onDestroy() {
        AmbientSoundscapeEngine.removeListener(ambienceListener)
        handler.removeCallbacks(ticker)
        journal.close()
        super.onDestroy()
    }

    companion object {
        private const val FOCUS_CHANNEL_ID = "inkframe-focus-timer"
        private const val FOCUS_NOTIFICATION_ID = 5202
    }
}


