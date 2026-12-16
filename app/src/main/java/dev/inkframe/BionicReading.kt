package dev.inkframe

import android.graphics.Typeface
import android.text.Spannable
import android.text.style.StyleSpan
import kotlin.math.ceil

internal class BionicBoldSpan : StyleSpan(Typeface.BOLD)

/**
 * Computes optimal eye-fixation bold prefixes for Bionic / Focus reading mode,
 * preserving existing publisher formatting and user highlights cleanly.
 */
internal object BionicReading {
    fun fixationLength(wordLength: Int): Int = when {
        wordLength <= 0 -> 0
        wordLength <= 3 -> 1
        wordLength <= 5 -> 2
        wordLength <= 8 -> 3
        wordLength <= 11 -> 4
        else -> ceil(wordLength * 0.42).toInt().coerceAtLeast(5)
    }

    fun computeFixationRanges(text: CharSequence): List<IntRange> {
        val ranges = mutableListOf<IntRange>()
        var i = 0
        val n = text.length
        while (i < n) {
            if (text[i].isLetter()) {
                val start = i
                while (i < n && (text[i].isLetter() || text[i] == '\'' || text[i] == '’')) i++
                val wordLen = i - start
                val fixLen = fixationLength(wordLen).coerceAtMost(wordLen)
                if (fixLen > 0) ranges += start until (start + fixLen)
            } else {
                i++
            }
        }
        return ranges
    }

    fun apply(spannable: Spannable, enabled: Boolean) {
        spannable.getSpans(0, spannable.length, BionicBoldSpan::class.java).forEach(spannable::removeSpan)
        if (!enabled) return
        for (range in computeFixationRanges(spannable)) {
            val end = (range.last + 1).coerceAtMost(spannable.length)
            if (end > range.first) {
                spannable.setSpan(BionicBoldSpan(), range.first, end, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
        }
    }
}
