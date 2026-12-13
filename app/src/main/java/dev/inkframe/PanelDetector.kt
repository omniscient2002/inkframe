package dev.inkframe

internal data class PanelPoint(val x: Float, val y: Float)

internal data class Panel(
    val left: Float, val top: Float, val right: Float, val bottom: Float,
    val outline: List<PanelPoint> = emptyList(),
) {
    companion object {
        fun fromOutline(points: List<PanelPoint>): Panel? {
            if (points.size !in 3..24 || points.any { it.x !in 0f..1f || it.y !in 0f..1f }) return null
            val panel = Panel(points.minOf { it.x }, points.minOf { it.y },
                points.maxOf { it.x }, points.maxOf { it.y }, points.toList())
            val area = kotlin.math.abs(points.indices.sumOf { i ->
                val a = points[i]
                val b = points[(i + 1) % points.size]
                (a.x * b.y - b.x * a.y).toDouble()
            })
            return panel.takeIf { area >= .001 && it.right - it.left >= .025f && it.bottom - it.top >= .025f }
        }
    }
}

internal object PanelDetector {
    private data class Box(val left: Int, val top: Int, val right: Int, val bottom: Int) {
        val width get() = right - left
        val height get() = bottom - top
    }

    /** Finds uninterrupted, neutral gutters. An empty result leaves the source page intact. */
    fun detect(pixels: IntArray, width: Int, height: Int, rtl: Boolean = false): List<Panel> {
        if (width < 48 || height < 48 || height > width * 3) return emptyList()
        val root = Box(0, 0, width, height)
        val strict = candidates(pixels, width, root, relaxed = false, rtl = rtl)
        val boxes = strict ?: return emptyList()
        val selected = if (boxes.isEmpty()) {
            candidates(pixels, width, root, relaxed = true, rtl = rtl) ?: return emptyList()
        } else boxes
        val layout = if (selected.isEmpty()) {
            mixedGutters(pixels, width, root, root, rtl)
        } else {
            selected.flatMap { box ->
                mixedGutters(pixels, width, box, root, rtl).ifEmpty { listOf(box) }
            }
        }
        if (layout.size !in 2..12) return emptyList()
        return layout.map { Panel(it.left.toFloat() / width, it.top.toFloat() / height,
            it.right.toFloat() / width, it.bottom.toFloat() / height) }
    }

    private fun candidates(pixels: IntArray, width: Int, root: Box, relaxed: Boolean, rtl: Boolean): List<Box>? {
        val light = segment(pixels, width, root, dark = false, relaxed, rtl).takeIf { it.size > 1 }
        val dark = segment(pixels, width, root, dark = true, relaxed, rtl).takeIf { it.size > 1 }
        if (light != null && dark != null) return null
        return light ?: dark ?: emptyList()
    }

    /** Recurses locally so that a light row separator can lead into dark column separators. */
    private fun mixedGutters(pixels: IntArray, stride: Int, region: Box, root: Box, rtl: Boolean): List<Box> {
        val neutral = ByteArray(region.width * region.height) { index ->
            val rgb = pixels[(region.top + index / region.width) * stride + region.left + index % region.width]
            val r = rgb shr 16 and 255
            val g = rgb shr 8 and 255
            val b = rgb and 255
            val low = minOf(r, g, b)
            val high = maxOf(r, g, b)
            when {
                high - low > 24 -> 0
                low >= 216 -> 1
                high <= 44 -> 2
                else -> 0
            }.toByte()
        }
        fun splitAxis(box: Box, horizontal: Boolean): List<Box> {
            val start = if (horizontal) box.top else box.left
            val end = if (horizontal) box.bottom else box.right
            val acrossStart = if (horizontal) box.left else box.top
            val acrossEnd = if (horizontal) box.right else box.bottom
            val minimumPanel = maxOf(14, (if (horizontal) root.height else root.width) / 11)
            val minimumGutter = maxOf(3, (acrossEnd - acrossStart) / 95)
            fun line(at: Int): Byte {
                val x = if (horizontal) acrossStart else at
                val y = if (horizontal) at else acrossStart
                val first = (y - region.top) * region.width + x - region.left
                val color = neutral[first]
                if (color == 0.toByte()) return 0
                val step = if (horizontal) 1 else region.width
                for (offset in 1 until acrossEnd - acrossStart) {
                    if (neutral[first + offset * step] != color) return 0
                }
                return color
            }
            fun slab(a: Int, b: Int) = if (horizontal) Box(box.left, a, box.right, b)
                else Box(a, box.top, b, box.bottom)
            val slabs = mutableListOf<Box>()
            var slabStart = start
            var cursor = start
            while (cursor < end) {
                val color = line(cursor)
                if (color == 0.toByte()) {
                    cursor++
                    continue
                }
                val gutterStart = cursor++
                while (cursor < end && line(cursor) == color) cursor++
                if (cursor - gutterStart in minimumGutter..maxOf(minimumGutter, (end - start) / 9) &&
                    gutterStart - slabStart >= minimumPanel && end - cursor >= minimumPanel &&
                    line(gutterStart - 1) == 0.toByte() && line(cursor) == 0.toByte()
                ) {
                    slabs += slab(slabStart, gutterStart)
                    slabStart = cursor
                }
            }
            if (slabs.isNotEmpty()) slabs += slab(slabStart, end)
            return slabs
        }
        var ambiguous = false
        fun split(box: Box, depth: Int): List<Box> {
            if (depth >= 4) return listOf(box)
            val rows = splitAxis(box, true)
            val cols = splitAxis(box, false)
            if (rows.isNotEmpty()) {
                // A grid reads by rows; a vertical cut must be repeated within every row.
                if (cols.isNotEmpty() && rows.any { splitAxis(it, false).size != cols.size }) {
                    ambiguous = true
                    return listOf(box)
                }
                return rows.flatMap { split(it, depth + 1) }
            }
            if (cols.isEmpty()) return listOf(box)
            return (if (rtl) cols.asReversed() else cols).flatMap { split(it, depth + 1) }
        }
        val result = split(region, 0)
        return if (ambiguous) emptyList() else result
    }

    private fun segment(pixels: IntArray, stride: Int, root: Box, dark: Boolean, relaxed: Boolean, rtl: Boolean): List<Box> {
        fun ink(x: Int, y: Int): Boolean {
            val color = pixels[y * stride + x]
            val red = color shr 16 and 255
            val green = color shr 8 and 255
            val blue = color and 255
            val high = maxOf(red, green, blue)
            val low = minOf(red, green, blue)
            if (relaxed && high - low > 30) return true
            return if (dark) high > if (relaxed) 55 else 30
            else low < if (relaxed) 202 else 231
        }

        fun cuts(box: Box, horizontal: Boolean): List<Box> {
            val start = if (horizontal) box.top else box.left
            val end = if (horizontal) box.bottom else box.right
            val across = if (horizontal) box.width else box.height
            val minimumPanel = maxOf(12, (if (horizontal) root.height else root.width) / 12)
            val minimumGutter = maxOf(2, across / 140)
            val slices = mutableListOf<Box>()
            fun blank(line: Int): Boolean {
                for (offset in 0 until across) {
                    val x = if (horizontal) box.left + offset else line
                    val y = if (horizontal) line else box.top + offset
                    if (!ink(x, y)) continue
                    if (!relaxed) return false
                    // A connected mark may be art or lettering. Only disregard single scan specks.
                    for (dy in -1..1) for (dx in -1..1) {
                        if (dx == 0 && dy == 0) continue
                        val nx = x + dx
                        val ny = y + dy
                        if (nx in box.left until box.right && ny in box.top until box.bottom && ink(nx, ny)) return false
                    }
                }
                return true
            }
            fun addSlice(from: Int, to: Int) {
                slices += if (horizontal) Box(box.left, from, box.right, to)
                else Box(from, box.top, to, box.bottom)
            }
            var cursor = start
            while (cursor < end && blank(cursor)) cursor++
            var contentStart = cursor
            var lastInk = cursor
            while (cursor < end) {
                if (!blank(cursor)) {
                    lastInk = cursor++
                    continue
                }
                val gutterStart = cursor
                while (cursor < end && blank(cursor)) cursor++
                if (cursor < end && cursor - gutterStart >= minimumGutter &&
                    gutterStart - contentStart >= minimumPanel && end - cursor >= minimumPanel
                ) {
                    addSlice(contentStart, gutterStart)
                    contentStart = cursor
                }
            }
            if (lastInk + 1 - contentStart < minimumPanel) return emptyList()
            addSlice(contentStart, lastInk + 1)
            return slices
        }

        fun split(box: Box, depth: Int): List<Box> {
            if (depth == 4) return listOf(box)
            val rows = cuts(box, horizontal = true)
            val row = rows.singleOrNull() ?: box
            if (rows.size > 1) return rows.flatMap { split(it, depth + 1) }
            val columns = cuts(row, horizontal = false)
            if (columns.size > 1) return (if (rtl) columns.asReversed() else columns).flatMap { split(it, depth + 1) }
            return listOf(columns.singleOrNull() ?: row)
        }
        val boxes = split(root, 0)
        return if (boxes.any { it.width < root.width / 10 || it.height < root.height / 12 }) emptyList() else boxes
    }
}
