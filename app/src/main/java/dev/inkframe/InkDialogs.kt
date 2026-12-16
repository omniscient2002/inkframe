package dev.inkframe

import android.app.AlertDialog
import android.app.Activity
import android.graphics.drawable.RippleDrawable
import android.view.Gravity
import android.widget.FrameLayout
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.StateListDrawable
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.Button
import android.widget.CheckedTextView
import android.widget.CompoundButton
import android.widget.SeekBar
import android.widget.Switch
import android.widget.EditText
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import dev.inkframe.ReaderStyle.dp
import dev.inkframe.ReaderStyle.pressable
import dev.inkframe.ReaderStyle.surface

internal enum class DialogPalette { Home, Ink, Book, Audio, Journal, Music, Video, Feeds, Notes }

private data class DialogColors(
    val surface: Int,
    val background: Int,
    val ink: Int,
    val accent: Int,
    val muted: Int,
)

private fun DialogPalette.colors(): DialogColors = when (this) {
    DialogPalette.Home, DialogPalette.Journal -> DialogColors(HomeStyle.surface, HomeStyle.background, HomeStyle.ink,
        HomeStyle.accent, HomeStyle.muted)
    DialogPalette.Ink -> DialogColors(ReaderStyle.SURFACE, ReaderStyle.PAPER, ReaderStyle.INK,
        ReaderStyle.ACCENT, ReaderStyle.MUTED)
    DialogPalette.Book -> DialogColors(BookStyle.surface, BookStyle.background, BookStyle.ink,
        BookStyle.accent, BookStyle.muted)
    DialogPalette.Audio -> DialogColors(AudioStyle.surface, AudioStyle.background, AudioStyle.foreground,
        AudioStyle.accent, AudioStyle.secondary)
    DialogPalette.Music -> DialogColors(MusicColors.surface, MusicColors.background, MusicColors.ink,
        MusicColors.accent, MusicColors.muted)
    DialogPalette.Video -> DialogColors(VideoColors.surface, VideoColors.background, VideoColors.ink,
        VideoColors.accent, VideoColors.muted)
    DialogPalette.Feeds -> DialogColors(FeedsStyle.surface, FeedsStyle.background, FeedsStyle.ink,
        FeedsStyle.accent, FeedsStyle.muted)
    DialogPalette.Notes -> DialogColors(NotesStyle.surface, NotesStyle.background, NotesStyle.ink,
        NotesStyle.accent, NotesStyle.muted)
}

internal fun AlertDialog.Builder.inkShow(palette: DialogPalette = DialogPalette.Ink): AlertDialog =
    create().inkShow(palette)

internal fun AlertDialog.Builder.musicShow(): AlertDialog = inkShow(DialogPalette.Music)

internal fun AlertDialog.inkShow(palette: DialogPalette = DialogPalette.Ink): AlertDialog {
    show()
    val colors = palette.colors()
    val context = context
    val accent = colors.accent
    val window = window ?: return this
    val bright = ColorUtils.calculateLuminance(colors.surface) > .5
    window.setBackgroundDrawable(context.surface(colors.surface, 16,
        ColorUtils.blendARGB(colors.surface, colors.muted, .30f)))
    val maxWidth = context.resources.displayMetrics.widthPixels * .90f
    window.setLayout(minOf(maxWidth.toInt(), context.dp(520)), WindowManager.LayoutParams.WRAP_CONTENT)
    window.setDimAmount(if (bright) .46f else .63f)

    fun statefulText(enabled: Int) = ColorStateList(
        arrayOf(intArrayOf(-android.R.attr.state_enabled), intArrayOf()),
        intArrayOf(ColorUtils.blendARGB(colors.surface, colors.muted, .65f), enabled),
    )
    fun style(view: View) {
        when (view) {
            is Switch -> {
                view.setTextColor(statefulText(colors.ink))
                val states = arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf())
                view.thumbTintList = ColorStateList(states, intArrayOf(accent, colors.muted))
                view.trackTintList = ColorStateList(states, intArrayOf(
                    ColorUtils.blendARGB(colors.surface, accent, .42f),
                    ColorUtils.blendARGB(colors.surface, colors.muted, .30f),
                ))
            }
            is CompoundButton -> {
                view.setTextColor(statefulText(colors.ink))
                view.buttonTintList = ColorStateList.valueOf(accent)
            }
            is Button -> {
                view.setTextColor(statefulText(accent))
                view.isAllCaps = false
                view.typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                view.minHeight = context.dp(48)
            }
            is SeekBar -> {
                view.progressTintList = ColorStateList.valueOf(accent)
                view.thumbTintList = ColorStateList.valueOf(accent)
            }
            is CheckedTextView -> {
                view.setTextColor(statefulText(colors.ink))
                view.checkMarkTintList = ColorStateList.valueOf(accent)
            }
            is EditText -> {
                view.setTextColor(colors.ink)
                view.setHintTextColor(colors.muted)
                view.backgroundTintList = null
                view.background = context.pressable(ColorUtils.blendARGB(colors.background, colors.surface, .4f), 12)
                view.minHeight = context.dp(48)
                view.setPadding(context.dp(14), context.dp(8), context.dp(14), context.dp(8))
            }
            is TextView -> view.setTextColor(colors.ink)
        }
        if (view is ViewGroup) for (index in 0 until view.childCount) style(view.getChildAt(index))
    }
    style(window.decorView)

    val titleId = context.resources.getIdentifier("alertTitle", "id", "android")
    if (titleId != 0) window.findViewById<TextView>(titleId)?.apply {
        isAccessibilityHeading = true
        typeface = Typeface.create(ReaderStyle.preset.headingFace, Typeface.NORMAL)
        textSize = 24f
    }
    window.findViewById<TextView>(android.R.id.message)?.apply {
        setTextColor(colors.muted)
        setLineSpacing(context.dp(3).toFloat(), 1f)
    }
    for (role in listOf(AlertDialog.BUTTON_NEGATIVE, AlertDialog.BUTTON_NEUTRAL)) {
        getButton(role)?.apply {
            backgroundTintList = null
            background = context.pressable(ColorUtils.blendARGB(colors.surface, accent, .09f), 14)
            setPadding(context.dp(14), context.dp(8), context.dp(14), context.dp(8))
            (layoutParams as? ViewGroup.MarginLayoutParams)?.apply {
                marginEnd = context.dp(8)
                topMargin = context.dp(4)
                bottomMargin = context.dp(4)
                layoutParams = this
            }
        }
    }
    getButton(AlertDialog.BUTTON_POSITIVE)?.apply {
        val onAccent = if (ColorUtils.calculateContrast(Color.BLACK, accent) >= 4.5) Color.BLACK else Color.WHITE
        backgroundTintList = null
        background = StateListDrawable().apply {
            addState(intArrayOf(-android.R.attr.state_enabled), context.surface(colors.surface, 14))
            addState(intArrayOf(), context.pressable(accent, 14))
        }
        setTextColor(statefulText(onAccent))
        setPadding(context.dp(18), context.dp(8), context.dp(18), context.dp(8))
        (layoutParams as? ViewGroup.MarginLayoutParams)?.apply {
            marginStart = context.dp(4)
            topMargin = context.dp(4)
            bottomMargin = context.dp(4)
            layoutParams = this
        }
        (parent as? ViewGroup)?.setPadding(context.dp(14), context.dp(8), context.dp(14), context.dp(14))
    }
    listView?.apply {
        divider = ColorDrawable(ColorUtils.blendARGB(colors.surface, accent, .18f))
        dividerHeight = context.dp(1)
        selector = RippleDrawable(ColorStateList.valueOf(ColorUtils.setAlphaComponent(accent, 48)),
            null, context.surface(Color.WHITE, 10))
        setOnHierarchyChangeListener(object : ViewGroup.OnHierarchyChangeListener {
            override fun onChildViewAdded(parent: View, child: View) = style(child)
            override fun onChildViewRemoved(parent: View, child: View) = Unit
        })
    }
    return this
}


/** Short in-app feedback uses the same palette as the section's dialogs. */
internal fun Activity.inkNotice(message: CharSequence, palette: DialogPalette, long: Boolean = false) {
    if (isFinishing || isDestroyed) return
    val host = findViewById<FrameLayout>(android.R.id.content) ?: return
    host.findViewWithTag<View>("ink-notice")?.let(host::removeView)
    val colors = palette.colors()
    val notice = TextView(this).apply {
        tag = "ink-notice"
        text = message
        textSize = 14f
        setTextColor(colors.ink)
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        gravity = Gravity.CENTER
        accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        setPadding(dp(18), dp(12), dp(18), dp(12))
        background = surface(ColorUtils.blendARGB(colors.surface, colors.accent, .10f), 18,
            ColorUtils.blendARGB(colors.surface, colors.accent, .42f))
        elevation = dp(8).toFloat()
        maxWidth = minOf(dp(480), resources.displayMetrics.widthPixels - dp(40))
    }
    host.addView(notice, FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply {
        bottomMargin = dp(64)
    })
    val animate = ReaderStyle.motionAllowed
    if (animate) {
        notice.alpha = 0f
        notice.translationY = dp(14).toFloat()
        notice.animate().alpha(1f).translationY(0f).setDuration(230).start()
    }
    notice.postDelayed({
        if (notice.parent === host && animate) {
            notice.animate().alpha(0f).translationY(dp(8).toFloat()).setDuration(160)
                .withEndAction { host.removeView(notice) }.start()
        } else host.removeView(notice)
    }, if (long) 3500L else 2200L)
}
