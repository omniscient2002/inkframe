package dev.inkframe

import android.animation.AnimatorSet
import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.view.animation.AccelerateDecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import dev.inkframe.ReaderStyle.dp
import dev.inkframe.ReaderStyle.pressable
import dev.inkframe.ReaderStyle.surface
import dev.inkframe.ReaderStyle.text
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.random.Random

/**
 * Cute, tactile, living floating Sticky Notes companion orb.
 *
 * Motion language inspired by Apple AssistiveTouch, Dynamic Island spring physics,
 * and soft-body squash-and-stretch micro-interactions:
 *  - Autonomous gentle float + phase-shifted tilt sway when idle
 *  - Expressive eyes that blink naturally, glance curiously, track drag velocity,
 *    and smile (^ ^) on press, tap, or save
 *  - Velocity-driven squash-and-stretch + magnetic left/right bezel snap with
 *    overshoot spring physics and dock-safe vertical clamping
 */
internal object StickyNotesAssistant {
    private val stickyTones = listOf(
        HighlightTone.AMBER,
        HighlightTone.MINT,
        HighlightTone.OCEAN,
        HighlightTone.ROSE,
    )

    private fun opaqueSwatch(tone: HighlightTone): Int =
        (if (ReaderStyle.light) tone.lightArgb else tone.darkArgb) or 0xFF000000.toInt()

    private const val PREFS_FAB = "inkframe-sticky-fab"
    private const val KEY_X_FRAC = "fab_x_frac"
    private const val KEY_Y_FRAC = "fab_y_frac"
    private const val KEY_SIDE = "fab_side" // "left" or "right"

    private class CuteNoteOrbView(context: Context) : View(context) {
        var blinkProgress: Float = 0f
            set(value) {
                field = value.coerceIn(0f, 1f)
                invalidate()
            }
        var lookX: Float = 0f
            set(value) {
                field = value.coerceIn(-1f, 1f)
                invalidate()
            }
        var lookY: Float = 0f
            set(value) {
                field = value.coerceIn(-1f, 1f)
                invalidate()
            }
        var happyMode: Boolean = false
            set(value) {
                if (field != value) {
                    field = value
                    invalidate()
                }
            }
        var hasNotes: Boolean = false
            set(value) {
                if (field != value) {
                    field = value
                    invalidate()
                }
            }

        private val orbPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
        private val highlightPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val notePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val foldPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val eyePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        private val cheekPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val notePath = Path()
        private val foldPath = Path()
        private val happyPath = Path()
        private val eyeRect = RectF()
        private var lastHeight = -1

        private fun d(v: Float): Float = v * resources.displayMetrics.density

        override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
            super.onSizeChanged(w, h, oldw, oldh)
            lastHeight = -1
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val w = width.toFloat()
            val h = height.toFloat()
            if (w <= 0f || h <= 0f) return
            val cx = w / 2f
            val cy = h / 2f
            val r = minOf(w, h) / 2f - d(1.5f)
            val light = ReaderStyle.light

            if (lastHeight != height) {
                lastHeight = height
                val topColor = if (light) {
                    ColorUtils.blendARGB(HomeStyle.surface, Color.WHITE, 0.72f)
                } else {
                    ColorUtils.blendARGB(HomeStyle.surface, Color.WHITE, 0.14f)
                }
                val bottomColor = if (light) {
                    ColorUtils.blendARGB(HomeStyle.surface, HomeStyle.accent, 0.06f)
                } else {
                    ColorUtils.blendARGB(HomeStyle.background, HomeStyle.accent, 0.10f)
                }
                orbPaint.shader = LinearGradient(0f, 0f, 0f, h, topColor or (0xff shl 24), bottomColor or (0xff shl 24), Shader.TileMode.CLAMP)
            }

            // Glossy orb base + crisp hairline rim
            canvas.drawCircle(cx, cy, r, orbPaint)
            rimPaint.strokeWidth = d(1.1f)
            rimPaint.color = HomeStyle.rule
            canvas.drawCircle(cx, cy, r - d(0.55f), rimPaint)

            // Soft top specular arc sheen
            highlightPaint.color = Color.argb(if (light) 135 else 38, 255, 255, 255)
            canvas.drawOval(cx - r * 0.56f, cy - r * 0.80f, cx + r * 0.56f, cy - r * 0.34f, highlightPaint)

            // Cute folded-corner mini sticky note inside the orb
            val noteW = r * 1.06f
            val noteH = r * 1.02f
            val nl = cx - noteW / 2f
            val nt = cy - noteH / 2f + d(0.6f)
            val nr = nl + noteW
            val nb = nt + noteH
            val cr = d(5.5f)
            val fold = d(6.8f)

            notePath.reset()
            notePath.moveTo(nl + cr, nt)
            notePath.lineTo(nr - fold, nt)
            notePath.lineTo(nr, nt + fold)
            notePath.lineTo(nr, nb - cr)
            notePath.quadTo(nr, nb, nr - cr, nb)
            notePath.lineTo(nl + cr, nb)
            notePath.quadTo(nl, nb, nl, nb - cr)
            notePath.lineTo(nl, nt + cr)
            notePath.quadTo(nl, nt, nl + cr, nt)
            notePath.close()

            val noteFill = if (light) Color.rgb(28, 27, 26) else Color.rgb(255, 247, 214)
            val foldFill = if (light) Color.rgb(92, 84, 72) else Color.rgb(229, 209, 152)
            val faceInk = if (light) Color.rgb(252, 246, 232) else Color.rgb(28, 27, 26)
            notePaint.color = noteFill
            canvas.drawPath(notePath, notePaint)

            foldPath.reset()
            foldPath.moveTo(nr - fold, nt)
            foldPath.lineTo(nr - fold, nt + fold - d(1f))
            foldPath.quadTo(nr - fold, nt + fold, nr - fold + d(1f), nt + fold)
            foldPath.lineTo(nr, nt + fold)
            foldPath.close()
            foldPaint.color = foldFill
            canvas.drawPath(foldPath, foldPaint)

            // Expressive face (eyes follow lookX/lookY)
            val gx = lookX * d(2.1f)
            val gy = lookY * d(1.6f)
            val eyeY = nt + noteH * 0.56f + gy
            val eyeOffsetX = noteW * 0.22f
            val leftEx = cx - eyeOffsetX + gx
            val rightEx = cx + eyeOffsetX + gx

            // Subtle rosy cheeks
            cheekPaint.color = Color.argb(if (light) 95 else 82, 232, 138, 126)
            canvas.drawOval(leftEx - d(4.2f), eyeY + d(1.8f), leftEx - d(0.4f), eyeY + d(4.1f), cheekPaint)
            canvas.drawOval(rightEx + d(0.4f), eyeY + d(1.8f), rightEx + d(4.2f), eyeY + d(4.1f), cheekPaint)

            eyePaint.color = faceInk
            if (happyMode) {
                eyePaint.style = Paint.Style.STROKE
                eyePaint.strokeWidth = d(1.8f)
                val arcW = d(2.6f)
                val arcH = d(2.1f)
                for (ex in floatArrayOf(leftEx, rightEx)) {
                    happyPath.reset()
                    happyPath.moveTo(ex - arcW, eyeY + d(0.8f))
                    happyPath.quadTo(ex, eyeY - arcH, ex + arcW, eyeY + d(0.8f))
                    canvas.drawPath(happyPath, eyePaint)
                }
                eyePaint.style = Paint.Style.FILL
            } else {
                val eyeRx = d(1.75f)
                val eyeRy = d(2.25f) * (1f - blinkProgress * 0.88f).coerceAtLeast(0.14f)
                for (ex in floatArrayOf(leftEx, rightEx)) {
                    eyeRect.set(ex - eyeRx, eyeY - eyeRy, ex + eyeRx, eyeY + eyeRy)
                    canvas.drawRoundRect(eyeRect, eyeRx, eyeRx, eyePaint)
                }
            }

            // Tiny warm badge dot when user has saved quick notes
            if (hasNotes) {
                val bx = cx + r * 0.66f
                val by = cy - r * 0.66f
                dotPaint.color = HomeStyle.background
                canvas.drawCircle(bx, by, d(4.8f), dotPaint)
                dotPaint.color = Color.rgb(217, 119, 6)
                canvas.drawCircle(bx, by, d(3.3f), dotPaint)
            }
        }
    }

    fun attachTo(
        activity: Activity,
        host: FrameLayout,
        contextProvider: () -> String = { "Personal Note" },
        bottomOffsetDp: Int = 104,
    ): View {
        val prefs = activity.getSharedPreferences(PREFS_FAB, Context.MODE_PRIVATE)
        val touchSlop = ViewConfiguration.get(activity).scaledTouchSlop
        val orbSize = activity.dp(52)
        val edgeMarginPx = activity.dp(14).toFloat()
        val topSafePx = activity.dp(68).toFloat()
        val bottomSafePx = activity.dp(maxOf(bottomOffsetDp, 102)).toFloat()
        val handler = Handler(Looper.getMainLooper())

        val orb = CuteNoteOrbView(activity).apply {
            isFocusable = true
            isClickable = true
            contentDescription = "Quick Sticky Notes"
            elevation = activity.dp(8).toFloat()
            hasNotes = runCatching { QuickNotesStore(activity).loadAll().isNotEmpty() }.getOrDefault(false)
        }

        val frame = FrameLayout(activity).apply {
            clipChildren = false
            clipToPadding = false
            addView(orb, FrameLayout.LayoutParams(orbSize, orbSize))
        }

        var bobAnimator: ObjectAnimator? = null
        var tiltAnimator: ObjectAnimator? = null
        var quietRunnable: Runnable? = null
        var lifeRunnable: Runnable? = null
        var dragging = false
        var attached = false

        fun scheduleQuiet() {
            quietRunnable?.let(handler::removeCallbacks)
            val r = Runnable {
                if (attached && !dragging) {
                    frame.animate().alpha(0.88f).setDuration(420L).start()
                }
            }
            quietRunnable = r
            handler.postDelayed(r, 5000L)
        }

        fun wakeUp() {
            quietRunnable?.let(handler::removeCallbacks)
            frame.animate().alpha(1f).setDuration(120L).start()
            scheduleQuiet()
        }

        fun triggerBlink(doubleBlink: Boolean = false) {
            if (!attached || orb.happyMode) return
            val blink = ValueAnimator.ofFloat(0f, 1f, 0f).apply {
                duration = if (doubleBlink) 340L else 190L
                repeatCount = if (doubleBlink) 1 else 0
                addUpdateListener { orb.blinkProgress = it.animatedValue as Float }
            }
            blink.start()
        }

        fun scheduleLifeLoop() {
            lifeRunnable?.let(handler::removeCallbacks)
            if (ReaderStyle.reduceMotion) return
            val delay = Random.nextLong(3200L, 5800L)
            val r = Runnable {
                if (!attached) return@Runnable
                if (!dragging && !orb.happyMode) {
                    val roll = Random.nextInt(10)
                    when {
                        roll < 5 -> triggerBlink(doubleBlink = false)
                        roll < 7 -> triggerBlink(doubleBlink = true)
                        else -> {
                            val tx = (Random.nextFloat() * 1.4f - 0.7f)
                            val ty = (Random.nextFloat() * 0.9f - 0.45f)
                            ValueAnimator.ofFloat(0f, 1f).apply {
                                duration = 360L
                                addUpdateListener {
                                    val t = it.animatedValue as Float
                                    orb.lookX = tx * t
                                    orb.lookY = ty * t
                                }
                                start()
                            }
                            handler.postDelayed({
                                if (!attached || dragging) return@postDelayed
                                val sx = orb.lookX
                                val sy = orb.lookY
                                ValueAnimator.ofFloat(1f, 0f).apply {
                                    duration = 340L
                                    addUpdateListener {
                                        val t = it.animatedValue as Float
                                        orb.lookX = sx * t
                                        orb.lookY = sy * t
                                    }
                                    start()
                                }
                            }, 1100L)
                        }
                    }
                }
                scheduleLifeLoop()
            }
            lifeRunnable = r
            handler.postDelayed(r, delay)
        }

        fun startIdleFloat() {
            if (ReaderStyle.reduceMotion) return
            bobAnimator?.cancel()
            tiltAnimator?.cancel()
            val bobPx = activity.dp(3).toFloat()
            bobAnimator = ObjectAnimator.ofFloat(orb, View.TRANSLATION_Y, -bobPx, bobPx).apply {
                duration = 2600L
                repeatCount = ObjectAnimator.INFINITE
                repeatMode = ObjectAnimator.REVERSE
                interpolator = AccelerateDecelerateInterpolator()
                start()
            }
            tiltAnimator = ObjectAnimator.ofFloat(orb, View.ROTATION, -2.8f, 2.8f).apply {
                duration = 3700L
                repeatCount = ObjectAnimator.INFINITE
                repeatMode = ObjectAnimator.REVERSE
                interpolator = AccelerateDecelerateInterpolator()
                start()
            }
        }

        fun pauseIdleFloat() {
            bobAnimator?.cancel()
            tiltAnimator?.cancel()
            orb.translationY = 0f
        }

        fun applySavedPosition() {
            val pw = host.width
            val ph = host.height
            val fw = frame.width
            val fh = frame.height
            if (pw <= 0 || ph <= 0 || fw <= 0 || fh <= 0) return
            val maxX = (pw - fw - edgeMarginPx).coerceAtLeast(edgeMarginPx)
            val minY = topSafePx.coerceAtMost((ph - fh - edgeMarginPx).coerceAtLeast(edgeMarginPx))
            val maxY = (ph - fh - bottomSafePx).coerceAtLeast(minY)
            if (!prefs.contains(KEY_Y_FRAC)) return
            val side = prefs.getString(KEY_SIDE, "right")
            val yFrac = prefs.getFloat(KEY_Y_FRAC, 1f).coerceIn(0f, 1f)
            frame.x = if (side == "left") edgeMarginPx else maxX
            frame.y = (minY + yFrac * (maxY - minY)).coerceIn(minY, maxY)
        }

        fun playHappyPop() {
            orb.happyMode = true
            orb.animate().cancel()
            orb.animate()
                .scaleX(1f).scaleY(1f)
                .rotation(0f)
                .setDuration(300L)
                .setInterpolator(OvershootInterpolator(2.4f))
                .start()
            if (!ReaderStyle.reduceMotion) {
                AnimatorSet().apply {
                    playSequentially(
                        ObjectAnimator.ofFloat(orb, View.ROTATION, 0f, -10f).setDuration(85L),
                        ObjectAnimator.ofFloat(orb, View.ROTATION, -10f, 8f).setDuration(105L),
                        ObjectAnimator.ofFloat(orb, View.ROTATION, 8f, 0f).setDuration(110L),
                    )
                    start()
                }
            }
            handler.postDelayed({
                if (attached) orb.happyMode = false
            }, 480L)
        }

        orb.setOnClickListener {
            wakeUp()
            playHappyPop()
            openQuickSheet(
                activity = activity,
                contextLabel = contextProvider().ifBlank { "Personal Note" },
                hideButton = { frame.visibility = View.GONE },
                onNoteSaved = {
                    orb.hasNotes = true
                    playHappyPop()
                },
            )
        }

        var downRawX = 0f
        var downRawY = 0f
        var startX = 0f
        var startY = 0f
        var velocityTracker: VelocityTracker? = null

        orb.setOnTouchListener { _, event ->
            val v = frame
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    velocityTracker?.recycle()
                    velocityTracker = VelocityTracker.obtain().apply { addMovement(event) }
                    downRawX = event.rawX
                    downRawY = event.rawY
                    startX = v.x
                    startY = v.y
                    dragging = false
                    wakeUp()
                    pauseIdleFloat()
                    orb.happyMode = true
                    orb.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                    orb.animate().cancel()
                    orb.animate().scaleX(1.14f).scaleY(0.86f).setDuration(75L).start()
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    velocityTracker?.addMovement(event)
                    val dx = event.rawX - downRawX
                    val dy = event.rawY - downRawY
                    if (!dragging && (dx * dx + dy * dy) >= (touchSlop * touchSlop)) {
                        dragging = true
                        v.parent?.requestDisallowInterceptTouchEvent(true)
                        orb.happyMode = false
                    }
                    if (dragging) {
                        val maxX = (host.width - v.width - edgeMarginPx).coerceAtLeast(edgeMarginPx)
                        val minY = topSafePx.coerceAtMost((host.height - v.height - edgeMarginPx).coerceAtLeast(edgeMarginPx))
                        val maxY = (host.height - v.height - bottomSafePx).coerceAtLeast(minY)
                        v.x = (startX + dx).coerceIn(edgeMarginPx / 2f, maxX + edgeMarginPx / 2f)
                        v.y = (startY + dy).coerceIn(minY, maxY)

                        velocityTracker?.computeCurrentVelocity(1000)
                        val vx = velocityTracker?.xVelocity ?: 0f
                        val vy = velocityTracker?.yVelocity ?: 0f
                        val speed = hypot(vx, vy)
                        val stretch = (speed / 2800f).coerceIn(0f, 0.16f)
                        if (abs(vx) >= abs(vy)) {
                            orb.scaleX = 1f + stretch
                            orb.scaleY = 1f - stretch * 0.75f
                        } else {
                            orb.scaleY = 1f + stretch
                            orb.scaleX = 1f - stretch * 0.75f
                        }
                        orb.rotation = (vx / 130f).coerceIn(-16f, 16f)
                        orb.lookX = (vx / 600f).coerceIn(-1f, 1f)
                        orb.lookY = (vy / 600f).coerceIn(-1f, 1f)
                    }
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    velocityTracker?.addMovement(event)
                    velocityTracker?.computeCurrentVelocity(1000)
                    val vx = velocityTracker?.xVelocity ?: 0f
                    val vy = velocityTracker?.yVelocity ?: 0f
                    velocityTracker?.recycle()
                    velocityTracker = null

                    if (dragging) {
                        val maxX = (host.width - v.width - edgeMarginPx).coerceAtLeast(edgeMarginPx)
                        val minY = topSafePx.coerceAtMost((host.height - v.height - edgeMarginPx).coerceAtLeast(edgeMarginPx))
                        val maxY = (host.height - v.height - bottomSafePx).coerceAtLeast(minY)
                        val projectedX = v.x + vx * 0.14f
                        val projectedY = v.y + vy * 0.14f
                        val snapLeft = (projectedX + v.width / 2f) < (host.width / 2f)
                        val targetX = if (snapLeft) edgeMarginPx else maxX
                        val targetY = projectedY.coerceIn(minY, maxY)
                        val yRange = (maxY - minY).coerceAtLeast(1f)
                        val yFrac = ((targetY - minY) / yRange).coerceIn(0f, 1f)

                        prefs.edit()
                            .putString(KEY_SIDE, if (snapLeft) "left" else "right")
                            .putFloat(KEY_X_FRAC, if (snapLeft) 0f else 1f)
                            .putFloat(KEY_Y_FRAC, yFrac)
                            .apply()

                        orb.lookX = 0f
                        orb.lookY = 0f
                        orb.scaleX = 0.90f
                        orb.scaleY = 1.10f
                        orb.animate().scaleX(1f).scaleY(1f).rotation(0f)
                            .setDuration(320L)
                            .setInterpolator(OvershootInterpolator(2.2f))
                            .start()
                        v.animate().x(targetX).y(targetY)
                            .setDuration(if (ReaderStyle.reduceMotion) 0L else 380L)
                            .setInterpolator(OvershootInterpolator(1.25f))
                            .withEndAction {
                                if (attached && !dragging) startIdleFloat()
                            }
                            .start()
                        orb.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                        dragging = false
                        scheduleQuiet()
                    } else if (event.actionMasked == MotionEvent.ACTION_UP) {
                        orb.performClick()
                        startIdleFloat()
                    } else {
                        orb.happyMode = false
                        orb.animate().scaleX(1f).scaleY(1f).rotation(0f).setDuration(140L).start()
                        startIdleFloat()
                    }
                    true
                }
                else -> false
            }
        }

        frame.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) {
                attached = true
                orb.hasNotes = runCatching { QuickNotesStore(activity).loadAll().isNotEmpty() }.getOrDefault(false)
                startIdleFloat()
                scheduleLifeLoop()
                scheduleQuiet()
            }

            override fun onViewDetachedFromWindow(v: View) {
                attached = false
                bobAnimator?.cancel()
                tiltAnimator?.cancel()
                quietRunnable?.let(handler::removeCallbacks)
                lifeRunnable?.let(handler::removeCallbacks)
                velocityTracker?.recycle()
                velocityTracker = null
            }
        })

        host.addView(
            frame,
            FrameLayout.LayoutParams(orbSize, orbSize, Gravity.BOTTOM or Gravity.END).apply {
                marginEnd = activity.dp(16)
                bottomMargin = activity.dp(maxOf(bottomOffsetDp, 104))
            },
        )
        host.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            if (!dragging) applySavedPosition()
        }
        frame.post { applySavedPosition() }
        return frame
    }

    fun openQuickSheet(
        activity: Activity,
        contextLabel: String = "Personal Note",
        hideButton: (() -> Unit)? = null,
        onNoteSaved: (() -> Unit)? = null,
    ) {
        val store = QuickNotesStore(activity)
        var selectedTone = HighlightTone.AMBER
        var editingId: String? = null
        var originalTitle: String? = null
        var dialogRef: AlertDialog? = null

        val container = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(activity.dp(18), activity.dp(10), activity.dp(18), activity.dp(10))
        }

        val bodyInput = EditText(activity).apply {
            hint = "Jot a quick sticky note…"
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE
            minLines = 7
            maxLines = 9
            minimumHeight = activity.dp(156)
            gravity = Gravity.TOP or Gravity.START
            textSize = 15f
            setTextColor(NotesStyle.ink)
            setHintTextColor(NotesStyle.muted)
            setPadding(activity.dp(12), activity.dp(10), activity.dp(12), activity.dp(10))
            background = activity.surface(tintCard(selectedTone), 12)
        }
        container.addView(bodyInput, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = activity.dp(10) })

        val actionRow = LinearLayout(activity).apply { gravity = Gravity.CENTER_VERTICAL }
        val toneButtons = mutableListOf<Pair<HighlightTone, TextView>>()
        fun syncToneDots() {
            for ((tone, dot) in toneButtons) {
                val active = tone == selectedTone
                dot.text = if (active) "✓" else ""
                dot.background = activity.surface(
                    opaqueSwatch(tone),
                    16,
                    border = if (active) NotesStyle.ink else null,
                )
            }
            bodyInput.background = activity.surface(tintCard(selectedTone), 12)
        }
        for (tone in stickyTones) {
            val dot = activity.text("", 12f, Color.BLACK, "sans-serif-medium").apply {
                gravity = Gravity.CENTER
                contentDescription = "${tone.label} note color"
                setOnClickListener {
                    selectedTone = tone
                    syncToneDots()
                }
            }
            toneButtons += tone to dot
            actionRow.addView(dot, LinearLayout.LayoutParams(activity.dp(28), activity.dp(28)).apply { marginEnd = activity.dp(8) })
        }
        actionRow.addView(View(activity), LinearLayout.LayoutParams(0, 1, 1f))

        val saveBtn = activity.text("Save Note", 13f, NotesStyle.onAccent, "sans-serif-medium").apply {
            gravity = Gravity.CENTER
            setPadding(activity.dp(16), 0, activity.dp(16), 0)
            background = activity.pressable(NotesStyle.accent, 12)
        }
        actionRow.addView(saveBtn, LinearLayout.LayoutParams(-2, activity.dp(38)))
        container.addView(actionRow, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = activity.dp(12) })
        syncToneDots()

        val footerRow = LinearLayout(activity).apply { gravity = Gravity.END }
        footerRow.addView(activity.text("All Notes ›", 12.5f, NotesStyle.accent, "sans-serif-medium").apply {
            setPadding(activity.dp(8), activity.dp(4), activity.dp(2), activity.dp(4))
            setOnClickListener {
                dialogRef?.dismiss()
                MediaCategoryMotion.open(activity, Intent(activity, NotesHubActivity::class.java))
            }
        })
        container.addView(footerRow, LinearLayout.LayoutParams(-1, -2))

        saveBtn.setOnClickListener {
            val body = bodyInput.text.toString().trim()
            if (body.isEmpty()) {
                activity.inkNotice("Write something first", DialogPalette.Notes)
                return@setOnClickListener
            }
            val derivedTitle = originalTitle ?: body.lineSequence().first().take(36).trim()
            val editTarget = editingId
            if (editTarget != null) {
                store.updateNote(editTarget, derivedTitle, body)
                editingId = null
                originalTitle = null
                saveBtn.text = "Save Note"
                activity.inkNotice("Updated note", DialogPalette.Notes)
            } else {
                store.saveNote(
                    title = derivedTitle,
                    body = body,
                    color = selectedTone.id,
                    location = contextLabel,
                )
                InkRewardsEngine.recordEvent(activity, "note", 12)
                activity.inkNotice("Saved sticky note", DialogPalette.Notes)
            }
            onNoteSaved?.invoke()
            bodyInput.setText("")
            dialogRef?.dismiss()
        }

        val dialog = AlertDialog.Builder(activity)
            .setTitle("Sticky Notes")
            .setView(ScrollView(activity).apply { addView(container) })
            .setNegativeButton("Done", null)
        if (hideButton != null) dialog.setNeutralButton("Hide note button") { _, _ -> hideButton() }
        dialogRef = dialog.inkShow(DialogPalette.Notes)
    }

    private fun tintCard(tone: HighlightTone): Int =
        ColorUtils.blendARGB(NotesStyle.surface, opaqueSwatch(tone), if (ReaderStyle.light) 0.22f else 0.16f)
}
