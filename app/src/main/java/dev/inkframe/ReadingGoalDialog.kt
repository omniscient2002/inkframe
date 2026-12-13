package dev.inkframe

import android.animation.ValueAnimator
import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Paint
import android.os.Build
import android.text.InputType
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.SeekBar
import dev.inkframe.ReaderStyle.dp
import dev.inkframe.ReaderStyle.pressable
import dev.inkframe.ReaderStyle.text
import kotlin.math.cos
import kotlin.math.sin

internal fun Activity.showReadingGoal(existing: Int, save: (Int) -> Unit) {
    val body = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(20), dp(10), dp(20), dp(10))
    }
    val number = text("", 56f, JournalColors.accent, "serif").apply { gravity = Gravity.CENTER }
    val pace = text("", 15f, JournalColors.muted).apply { gravity = Gravity.CENTER }
    fun describe(amount: Int) {
        number.text = if (amount == 1) "1 title" else "$amount titles"
        pace.text = when {
            amount < 12 -> "One title every ${(365 + amount / 2) / amount} days on average"
            amount % 12 == 0 -> "${amount / 12} per month"
            else -> String.format(java.util.Locale.getDefault(), "About %.1f per month", amount / 12.0)
        }
    }
    val slider = SeekBar(this).apply {
        max = maxOf(100, existing) - 1
        progress = existing.takeIf { it > 0 }?.minus(1) ?: 23
        contentDescription = "Yearly target in titles"
        progressTintList = ColorStateList.valueOf(JournalColors.accent)
        thumbTintList = ColorStateList.valueOf(JournalColors.accent)
    }
    describe(slider.progress + 1)
    body.addView(number)
    body.addView(pace)
    body.addView(slider, LinearLayout.LayoutParams(-1, dp(56)))
    fun choice(label: String, action: () -> Unit) = text(label, 15f, JournalColors.accent, "sans-serif-medium").apply {
        gravity = Gravity.CENTER
        background = pressable(JournalColors.hero, 12)
        isFocusable = true
        setOnClickListener { action() }
    }
    val presets = LinearLayout(this)
    for (amount in listOf(12, 24, 52, 100)) {
        presets.addView(choice(amount.toString()) {
            slider.setProgress(amount - 1, ReaderStyle.motionAllowed)
            if (ReaderStyle.motionAllowed) number.inkPop()
        }.apply { contentDescription = "$amount titles" }, LinearLayout.LayoutParams(0, dp(48), 1f).apply {
            marginStart = dp(3)
            marginEnd = dp(3)
        })
    }
    body.addView(presets)
    val exact = choice("Set an exact number") {
        val input = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_NUMBER
            contentDescription = "Number of titles"
            setText((slider.progress + 1).toString())
            selectAll()
        }
        val dialog = AlertDialog.Builder(this).setTitle("Exact yearly target").setView(input)
            .setNegativeButton("Cancel", null).setPositiveButton("Use number", null).inkShow(DialogPalette.Journal)
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val amount = input.text.toString().toIntOrNull()
            if (amount == null || amount !in 1..9999) input.error = "Enter a number from 1 to 9,999"
            else {
                slider.max = maxOf(100, amount) - 1
                slider.progress = amount - 1
                dialog.dismiss()
            }
        }
    }
    body.addView(exact, LinearLayout.LayoutParams(-1, dp(48)).apply { topMargin = dp(8) })
    slider.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
        var previousStep = (slider.progress + 1) / 5
        override fun onProgressChanged(bar: SeekBar, position: Int, fromUser: Boolean) {
            val amount = position + 1
            describe(amount)
            val step = amount / 5
            if (fromUser && step != previousStep) bar.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            previousStep = step
        }
        override fun onStartTrackingTouch(bar: SeekBar) = Unit
        override fun onStopTrackingTouch(bar: SeekBar) { number.inkPop() }
    })

    val dialog = AlertDialog.Builder(this).setTitle("Yearly goal").setView(body)
        .setPositiveButton("Set goal", null).setNegativeButton("Cancel", null)
        .apply { if (existing > 0) setNeutralButton("Remove") { _, _ -> save(0) } }
        .inkShow(DialogPalette.Journal)
    val confirm = dialog.getButton(AlertDialog.BUTTON_POSITIVE)
    confirm.setOnClickListener {
        val amount = slider.progress + 1
        save(amount)
        confirm.performHapticFeedback(if (Build.VERSION.SDK_INT >= 30) HapticFeedbackConstants.CONFIRM else HapticFeedbackConstants.KEYBOARD_TAP)
        dialog.setTitle("Goal set")
        body.removeAllViews()
        val art = GoalCelebration(this)
        body.addView(art, LinearLayout.LayoutParams(-1, dp(155)))
        body.addView(number)
        body.addView(text("Your next chapter starts here.", 18f, JournalColors.ink, "serif").apply {
            gravity = Gravity.CENTER
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        })
        dialog.getButton(AlertDialog.BUTTON_NEGATIVE).visibility = View.GONE
        dialog.getButton(AlertDialog.BUTTON_NEUTRAL)?.visibility = View.GONE
        confirm.text = "Done"
        confirm.setOnClickListener { dialog.dismiss() }
        art.play()
        number.inkPop()
    }
}

internal fun View.inkPop() {
    if (!ReaderStyle.motionAllowed) return
    animate().cancel()
    scaleX = .88f
    scaleY = .88f
    animate().scaleX(1f).scaleY(1f).setDuration(380).setInterpolator(OvershootInterpolator(1.6f)).start()
}

private class GoalCelebration(context: Context) : View(context) {
    private val marks = Paint(Paint.ANTI_ALIAS_FLAG)
    private val book = InkIconDrawable(InkIcon.BOOK, JournalColors.accent, context.dp(47))
    private var frame = 1f
    private var animation: ValueAnimator? = null

    init { importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO }

    fun play() {
        if (!ReaderStyle.motionAllowed) return
        animation = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 1050
            interpolator = DecelerateInterpolator()
            addUpdateListener { frame = it.animatedValue as Float; invalidate() }
            start()
        }
    }

    override fun onDetachedFromWindow() {
        animation?.cancel()
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val x = width / 2f
        val y = height / 2f
        val unit = context.dp(1).toFloat()
        marks.color = JournalColors.hero
        canvas.drawCircle(x, y, 38 * unit, marks)
        for (index in 0 until 24) {
            val angle = index * Math.PI / 12
            val distance = (40 + (index % 4) * 7) * unit * (.55f + frame * .45f)
            val px = x + cos(angle).toFloat() * distance
            val py = y + sin(angle).toFloat() * distance
            marks.color = if (index % 3 == 0) JournalColors.mangaInk else JournalColors.accent
            marks.alpha = ((1f - frame) * 150 + 75).toInt()
            val mark = (if (index % 3 == 0) 4f else 2f) * unit
            canvas.save()
            canvas.rotate(index * 43f + frame * 90f, px, py)
            canvas.drawRoundRect(px - mark, py - mark / 2, px + mark, py + mark / 2, unit, unit, marks)
            canvas.restore()
        }
        val half = 23 * unit
        book.setBounds((x - half).toInt(), (y - half).toInt(), (x + half).toInt(), (y + half).toInt())
        canvas.save()
        canvas.rotate(-12 * (1 - frame), x, y)
        book.draw(canvas)
        canvas.restore()
    }
}
