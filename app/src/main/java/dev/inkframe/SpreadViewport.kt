package dev.inkframe

import android.animation.ValueAnimator
import android.content.Context
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import dev.inkframe.ReaderStyle.dp
import kotlin.math.abs

/** Transforms the artwork only, keeping navigation and accessibility controls fixed. */
internal class SpreadViewport(
    context: Context,
    private val artwork: View,
    private val turn: (Int) -> Unit,
    private val zoomChanged: (Boolean) -> Unit,
) : FrameLayout(context) {
    private var zoom = 1f
    private var x = 0f
    private var y = 0f
    private var pinched = false
    private var animation: ValueAnimator? = null
    private val pinch = ScaleGestureDetector(context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScaleBegin(detector: ScaleGestureDetector): Boolean {
            pinched = true
            return true
        }

        override fun onScale(detector: ScaleGestureDetector): Boolean {
            zoomAt(zoom * detector.scaleFactor, detector.focusX, detector.focusY)
            return true
        }
    }).apply { isQuickScaleEnabled = false }

    private val gestures = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(event: MotionEvent) = true

        override fun onDoubleTap(event: MotionEvent): Boolean {
            if (!pinched) toggleZoom(event.x, event.y)
            return true
        }

        override fun onScroll(start: MotionEvent?, end: MotionEvent, dx: Float, dy: Float): Boolean {
            if (pinched || zoom <= 1f) return false
            x -= dx
            y -= dy
            applyTransform()
            return true
        }

        override fun onFling(start: MotionEvent?, end: MotionEvent, vx: Float, vy: Float): Boolean {
            if (start == null || zoom > 1f || pinched) return false
            val delta = end.x - start.x
            if (abs(delta) < context.dp(40) || abs(vx) <= abs(vy)) return false
            turn(if (delta < 0) 1 else -1)
            return true
        }
    })

    init {
        addView(artwork, LayoutParams(-1, -1))
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN) {
            animation?.cancel()
            pinched = false
        }
        if (event.actionMasked == MotionEvent.ACTION_POINTER_DOWN) pinched = true
        pinch.onTouchEvent(event)
        gestures.onTouchEvent(event)
        return true
    }

    fun toggleZoom(focusX: Float = width / 2f, focusY: Float = height / 2f) {
        animation?.cancel()
        val target = if (zoom > 1f) 1f else 2f
        if (!ReaderStyle.motionAllowed) {
            zoomAt(target, focusX, focusY)
            return
        }
        animation = ValueAnimator.ofFloat(zoom, target).apply {
            duration = 180
            interpolator = DecelerateInterpolator()
            addUpdateListener { zoomAt(it.animatedValue as Float, focusX, focusY) }
            start()
        }
    }

    fun resetZoom() {
        animation?.cancel()
        zoom = 1f
        x = 0f
        y = 0f
        applyTransform()
    }

    override fun onDetachedFromWindow() {
        animation?.cancel()
        super.onDetachedFromWindow()
    }

    private fun zoomAt(scale: Float, focusX: Float, focusY: Float) {
        val next = scale.coerceIn(1f, 5f)
        val ratio = next / zoom
        val dx = focusX - width / 2f
        val dy = focusY - height / 2f
        x = dx - (dx - x) * ratio
        y = dy - (dy - y) * ratio
        zoom = next
        applyTransform()
    }

    private fun applyTransform() {
        val boundX = width * (zoom - 1f) / 2f
        val boundY = height * (zoom - 1f) / 2f
        x = x.coerceIn(-boundX, boundX)
        y = y.coerceIn(-boundY, boundY)
        artwork.scaleX = zoom
        artwork.scaleY = zoom
        artwork.translationX = x
        artwork.translationY = y
        zoomChanged(zoom > 1f)
    }
}
