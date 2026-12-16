package dev.inkframe

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.view.animation.DecelerateInterpolator

internal class PageView(context: Context) : View(context) {
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val bounds = RectF()
    private val cropSrc = Rect()
    private var autoCrop: PageCropRect? = null
    private var mask: Panel? = null
    private val clipPath = Path()
    private var fittedZoom = 1f
    private var pageTransition: ValueAnimator? = null
    private var zoomTransition: ValueAnimator? = null
    private var departing: Bitmap? = null
    private var transitionFraction = 1f
    private var transitionDirection = 0
    private var bitmap: Bitmap? = null
    private var zoom = 1f
    private var offsetX = 0f
    private var offsetY = 0f
    private var pinched = false
    var onNextArtworkDraw: (() -> Unit)? = null
    var navigate: (Int) -> Unit = {}
    var toggleControls: () -> Unit = {}

    fun applyColorFilter(preset: ComicFilterPreset, dimPercent: Int) {
        paint.colorFilter = ComicColorFilter.toColorFilter(preset, dimPercent)
        invalidate()
    }

    fun setAutoCrop(crop: PageCropRect?) {
        autoCrop = crop
        invalidate()
    }

    private val pinch = ScaleGestureDetector(context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScaleBegin(detector: ScaleGestureDetector): Boolean {
            pinched = true
            return true
        }

        override fun onScale(detector: ScaleGestureDetector): Boolean {
            zoomAt(zoom * detector.scaleFactor, detector.focusX, detector.focusY)
            return true
        }
    })

    private val gesture = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(event: MotionEvent) = true

        override fun onSingleTapConfirmed(event: MotionEvent): Boolean {
            if (pinched) return false
            when {
                event.x < width * 0.27f -> navigate(-1)
                event.x > width * 0.73f -> navigate(1)
                else -> performClick()
            }
            return true
        }

        override fun onDoubleTap(event: MotionEvent): Boolean {
            val panel = mask
            if (panel != null && zoom > fittedZoom + .01f) frame(panel)
            else animateZoom(
                if (panel == null && zoom > 1f) 1f else (fittedZoom * 2f).coerceAtMost(5f),
                event.x, event.y
            )
            return true
        }

        override fun onScroll(start: MotionEvent?, end: MotionEvent, dx: Float, dy: Float): Boolean {
            if (zoom <= fittedZoom + .01f || pinched) return false
            offsetX -= dx
            offsetY -= dy
            invalidate()
            return true
        }

        override fun onFling(start: MotionEvent?, end: MotionEvent, vx: Float, vy: Float): Boolean {
            if (start == null || zoom > fittedZoom + .01f || pinched) return false
            val dx = end.x - start.x
            if (kotlin.math.abs(dx) < width * 0.12f || kotlin.math.abs(dx) <= kotlin.math.abs(end.y - start.y)) return false
            navigate(if (dx < 0) 1 else -1)
            return true
        }
    })

    fun show(image: Bitmap, direction: Int = 0) {
        finishPageTransition()
        zoomTransition?.cancel()
        departing = bitmap.takeIf { direction != 0 && zoom == 1f && ReaderStyle.motionAllowed }
        transitionDirection = direction
        bitmap = image
        mask = null
        fittedZoom = 1f
        zoom = 1f
        offsetX = 0f
        offsetY = 0f
        if (departing != null) {
            transitionFraction = 0f
            pageTransition = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = 180
                interpolator = DecelerateInterpolator()
                addUpdateListener {
                    transitionFraction = it.animatedValue as Float
                    if (transitionFraction >= 1f) departing = null
                    invalidate()
                }
                start()
            }
        }
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val image = bitmap ?: return
        departing?.let { previous ->
            val previousFit = minOf(width.toFloat() / previous.width, height.toFloat() / previous.height)
            val halfWidth = previous.width * previousFit / 2
            val halfHeight = previous.height * previousFit / 2
            bounds.set(width / 2f - halfWidth, height / 2f - halfHeight,
                width / 2f + halfWidth, height / 2f + halfHeight)
            paint.alpha = ((1f - transitionFraction) * 255).toInt()
            canvas.drawBitmap(previous, null, bounds, paint)
        }
        val crop = if (mask == null) autoCrop else null
        val srcRect: Rect?
        val srcWidth: Float
        val srcHeight: Float
        if (crop != null) {
            val l = (crop.left * image.width).toInt().coerceIn(0, image.width - 1)
            val t = (crop.top * image.height).toInt().coerceIn(0, image.height - 1)
            val r = (crop.right * image.width).toInt().coerceIn(l + 1, image.width)
            val b = (crop.bottom * image.height).toInt().coerceIn(t + 1, image.height)
            cropSrc.set(l, t, r, b)
            srcRect = cropSrc
            srcWidth = (r - l).toFloat()
            srcHeight = (b - t).toFloat()
        } else {
            srcRect = null
            srcWidth = image.width.toFloat()
            srcHeight = image.height.toFloat()
        }
        val fit = minOf(width.toFloat() / srcWidth, height.toFloat() / srcHeight)
        val imageWidth = srcWidth * fit * zoom
        val imageHeight = srcHeight * fit * zoom
        val limitX = if (mask == null) ((imageWidth - width) / 2).coerceAtLeast(0f) else imageWidth / 2
        val limitY = if (mask == null) ((imageHeight - height) / 2).coerceAtLeast(0f) else imageHeight / 2
        offsetX = offsetX.coerceIn(-limitX, limitX)
        offsetY = offsetY.coerceIn(-limitY, limitY)
        val travel = width * .035f * transitionDirection * (1f - transitionFraction)
        val left = (width - imageWidth) / 2 + offsetX + travel
        val top = (height - imageHeight) / 2 + offsetY
        bounds.set(left, top, left + imageWidth, top + imageHeight)
        paint.alpha = (transitionFraction * 255).toInt()
        val panel = mask
        if (panel != null) {
            canvas.save()
            if (panel.outline.isEmpty()) {
                canvas.clipRect(left + panel.left * imageWidth, top + panel.top * imageHeight,
                    left + panel.right * imageWidth, top + panel.bottom * imageHeight)
            } else {
                clipPath.rewind()
                panel.outline.forEachIndexed { index, point ->
                    val x = left + point.x * imageWidth
                    val y = top + point.y * imageHeight
                    if (index == 0) clipPath.moveTo(x, y) else clipPath.lineTo(x, y)
                }
                clipPath.close()
                canvas.clipPath(clipPath)
            }
        }
        canvas.drawBitmap(image, srcRect, bounds, paint)
        if (panel != null) canvas.restore()
        paint.alpha = 255
        val drawn = onNextArtworkDraw
        onNextArtworkDraw = null
        drawn?.invoke()
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN) {
            pinched = false
            zoomTransition?.cancel()
            finishPageTransition()
            invalidate()
        }
        pinch.onTouchEvent(event)
        gesture.onTouchEvent(event)
        return true
    }

    override fun performClick(): Boolean {
        super.performClick()
        toggleControls()
        return true
    }

    fun frame(panel: Panel?) {
        val image = bitmap ?: return
        mask = panel
        if (width == 0 || height == 0) {
            requestLayout()
            return
        }
        finishPageTransition()
        zoomTransition?.cancel()
        val fit = minOf(width.toFloat() / image.width, height.toFloat() / image.height)
        val targetZoom = if (panel == null) 1f else minOf(
            width * .92f / (image.width * fit * (panel.right - panel.left)),
            height * .92f / (image.height * fit * (panel.bottom - panel.top))
        ).coerceIn(1f, 5f)
        val targetX = if (panel == null) 0f else (.5f - (panel.left + panel.right) / 2f) * image.width * fit * targetZoom
        val targetY = if (panel == null) 0f else (.5f - (panel.top + panel.bottom) / 2f) * image.height * fit * targetZoom
        fittedZoom = targetZoom
        zoom = targetZoom
        offsetX = targetX
        offsetY = targetY
        invalidate()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w > 0 && h > 0) mask?.let { frame(it) }
    }

    private fun finishPageTransition() {
        pageTransition?.cancel()
        departing = null
        transitionFraction = 1f
    }

    override fun onDetachedFromWindow() {
        finishPageTransition()
        zoomTransition?.cancel()
        super.onDetachedFromWindow()
    }

    private fun animateZoom(target: Float, x: Float, y: Float) {
        zoomTransition?.cancel()
        if (!ReaderStyle.motionAllowed) {
            zoomAt(target, x, y)
            return
        }
        zoomTransition = ValueAnimator.ofFloat(zoom, target).apply {
            duration = 220
            interpolator = DecelerateInterpolator()
            addUpdateListener { zoomAt(it.animatedValue as Float, x, y) }
            start()
        }
    }

    private fun zoomAt(target: Float, x: Float, y: Float) {
        val next = target.coerceIn(fittedZoom, 5f)
        val ratio = next / zoom
        val dx = x - width / 2f
        val dy = y - height / 2f
        offsetX = dx - (dx - offsetX) * ratio
        offsetY = dy - (dy - offsetY) * ratio
        zoom = next
        invalidate()
    }
}
