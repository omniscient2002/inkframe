package dev.inkframe

internal fun Panel.vertices(): List<PanelPoint> = outline.ifEmpty {
    listOf(PanelPoint(left, top), PanelPoint(right, top), PanelPoint(right, bottom), PanelPoint(left, bottom))
}

internal fun Panel.containsPoint(point: PanelPoint): Boolean {
    val polygon = vertices()
    var inside = false
    var previous = polygon.last()
    for (vertex in polygon) {
        if ((vertex.y > point.y) != (previous.y > point.y)) {
            val crossing = (previous.x - vertex.x) * (point.y - vertex.y) /
                (previous.y - vertex.y) + vertex.x
            if (point.x < crossing) inside = !inside
        }
        previous = vertex
    }
    return inside
}

internal fun editableOutline(points: List<PanelPoint>): Panel? {
    val panel = Panel.fromOutline(points) ?: return null
    if (points.distinct().size != points.size) return null
    for (i in points.indices) {
        val nextI = (i + 1) % points.size
        val a = points[i]
        val b = points[nextI]
        for (j in i + 2 until points.size) {
            val nextJ = (j + 1) % points.size
            if (nextJ == i) continue
            val c = points[j]
            val d = points[nextJ]
            val separated = maxOf(a.x, b.x) < minOf(c.x, d.x) || maxOf(c.x, d.x) < minOf(a.x, b.x) ||
                maxOf(a.y, b.y) < minOf(c.y, d.y) || maxOf(c.y, d.y) < minOf(a.y, b.y)
            if (!separated && cross(a, b, c) * cross(a, b, d) <= 0f &&
                cross(c, d, a) * cross(c, d, b) <= 0f) return null
        }
    }
    return panel
}

private fun cross(a: PanelPoint, b: PanelPoint, c: PanelPoint) =
    (b.x - a.x) * (c.y - a.y) - (b.y - a.y) * (c.x - a.x)

internal fun Panel.splitAtMidpoint(vertical: Boolean, rtl: Boolean): List<Panel>? {
    val polygon = vertices()
    // Half-plane clipping is unambiguous for convex outlines. Concave shapes can split into disjoint parts.
    if (editableOutline(polygon) == null) return null
    val directions = polygon.indices.map { i ->
        cross(polygon[i], polygon[(i + 1) % polygon.size], polygon[(i + 2) % polygon.size])
    }
    if (directions.any { it < 0f } && directions.any { it > 0f }) return null
    val midpoint = if (vertical) (left + right) / 2 else (top + bottom) / 2
    fun axis(point: PanelPoint) = if (vertical) point.x else point.y
    fun clip(above: Boolean): Panel? {
        val output = mutableListOf<PanelPoint>()
        var previous = polygon.last()
        for (current in polygon) {
            val currentInside = if (above) axis(current) >= midpoint else axis(current) <= midpoint
            val previousInside = if (above) axis(previous) >= midpoint else axis(previous) <= midpoint
            if (previousInside != currentInside) {
                val fraction = (midpoint - axis(previous)) / (axis(current) - axis(previous))
                output += PanelPoint(
                    if (vertical) midpoint else previous.x + (current.x - previous.x) * fraction,
                    if (vertical) previous.y + (current.y - previous.y) * fraction else midpoint,
                )
            }
            if (currentInside) output += current
            previous = current
        }
        return Panel.fromOutline(output.distinct())
    }
    val first = clip(false) ?: return null
    val second = clip(true) ?: return null
    return if (vertical && rtl) listOf(second, first) else listOf(first, second)
}

internal fun Panel.mergeOutline(other: Panel): Panel? =
    Panel.fromOutline(convexHull(vertices() + other.vertices()))

private fun convexHull(points: List<PanelPoint>): List<PanelPoint> {
    val sorted = points.distinct().sortedWith(compareBy(PanelPoint::x, PanelPoint::y))
    if (sorted.size <= 2) return sorted
    fun half(ordered: List<PanelPoint>): List<PanelPoint> {
        val result = mutableListOf<PanelPoint>()
        for (point in ordered) {
            while (result.size >= 2 && cross(result[result.lastIndex - 1], result.last(), point) <= 0f) {
                result.removeAt(result.lastIndex)
            }
            result.add(point)
        }
        return result.dropLast(1)
    }
    return half(sorted) + half(sorted.asReversed())
}
