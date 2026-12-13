package dev.inkframe

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.LinearLayout
import dev.inkframe.ReaderStyle.dp
import dev.inkframe.ReaderStyle.pressable
import dev.inkframe.ReaderStyle.text
import org.json.JSONArray

internal object PanelEdits {
    fun decode(encoded: String): List<Panel>? = runCatching {
        val panels = JSONArray(encoded)
        List(panels.length().also { require(it in 1..24) }) { i ->
            val outline = panels.getJSONArray(i)
            require(outline.length() in 3..24)
            val points = List(outline.length()) { j ->
                val vertex = outline.getJSONArray(j)
                PanelPoint(vertex.getDouble(0).toFloat(), vertex.getDouble(1).toFloat())
            }
            requireNotNull(Panel.fromOutline(points))
        }
    }.getOrNull()

    fun encode(panels: List<Panel>): String = JSONArray().apply {
        panels.forEach { panel ->
            put(JSONArray().apply {
                panel.vertices().forEach { point ->
                    put(JSONArray().put(point.x.toDouble()).put(point.y.toDouble()))
                }
            })
        }
    }.toString()
}

internal fun Activity.editPanels(
    image: Bitmap,
    existing: List<Panel>,
    rtl: Boolean,
    save: (List<Panel>) -> Unit,
) {
    val editor = PanelEditorView(this, image, existing)
    val content = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(16), 0, dp(16), 0)
    }
    val instructions = text("", 14f, ReaderStyle.MUTED)
    content.addView(instructions)
    val editorHeight = (resources.configuration.screenHeightDp - 255).coerceIn(110, 480)
    content.addView(editor, LinearLayout.LayoutParams(-1, dp(editorHeight)))
    val actions = LinearLayout(this)
    content.addView(actions)
    val undo = ArrayDeque<List<Panel>>()
    fun checkpoint(previous: List<Panel> = editor.panels.toList()) {
        if (undo.size == 24) undo.removeFirst()
        undo.addLast(previous)
    }
    val dialog = AlertDialog.Builder(this)
        .setTitle("Edit panels").setView(content)
        .setNegativeButton("Cancel", null)
        .setNeutralButton("Reset auto", null)
        .setPositiveButton("Save", null).create()
    var add: android.widget.TextView? = null
    fun refresh() {
        instructions.text = when {
            editor.drawing -> if (editor.points.size < 3) "Tap at least three corners."
                else "${editor.points.size} corners · Tap Done to add the panel."
            editor.selected >= 0 -> "Panel ${editor.selected + 1} of ${editor.panels.size} · Drag a corner to adjust."
            else -> "Tap a panel to select it, or add an outline."
        }
        add?.text = if (editor.drawing) "Done" else "Add"
        dialog.getButton(AlertDialog.BUTTON_POSITIVE)?.isEnabled =
            editor.panels.isNotEmpty() && !editor.drawing
        editor.contentDescription = instructions.text
        editor.invalidate()
    }
    fun notice(message: String) {
        instructions.text = message
        instructions.announceForAccessibility(message)
    }
    editor.changed = ::refresh
    editor.beforeDrag = { checkpoint() }
    fun action(label: String, click: () -> Unit) = text(label, 14f, ReaderStyle.ACCENT).apply {
        gravity = Gravity.CENTER
        isFocusable = true
        background = pressable(Color.TRANSPARENT, 6)
        setOnClickListener { click() }
        actions.addView(this, LinearLayout.LayoutParams(0, dp(48), 1f))
    }
    add = action("Add") {
        if (!editor.drawing) {
            if (editor.panels.size >= 24) {
                notice("This page already has 24 panels.")
                return@action
            }
            editor.drawing = true
            editor.selected = -1
        } else {
            val panel = editableOutline(editor.points)
            if (panel == null) {
                notice("Trace a larger outline with at least three corners and no crossed edges.")
                return@action
            }
            checkpoint()
            editor.panels.add(panel)
            editor.selected = editor.panels.lastIndex
            editor.points.clear()
            editor.drawing = false
        }
        refresh()
    }
    action("Undo") {
        if (editor.drawing && editor.points.isNotEmpty()) editor.points.removeAt(editor.points.lastIndex)
        else if (editor.drawing) editor.drawing = false
        else undo.removeLastOrNull()?.let { previous ->
            editor.panels.clear()
            editor.panels.addAll(previous)
            editor.selected = editor.selected.coerceAtMost(editor.panels.lastIndex)
        }
        refresh()
    }
    action("Tools") {
        if (editor.drawing) {
            notice("Finish the outline or undo its corners first.")
            return@action
        }
        val index = editor.selected
        val panel = editor.panels.getOrNull(index)
        if (panel == null) {
            if (editor.panels.isEmpty()) notice("Add a panel to use the panel tools.")
            else AlertDialog.Builder(this).setTitle("Select a panel")
                .setItems(Array(editor.panels.size) { "Panel ${it + 1}" }) { _, i ->
                    editor.selected = i
                    refresh()
                }.inkShow()
            return@action
        }
        val options = linkedMapOf<String, () -> Unit>()
        fun replace(replacements: List<Panel>) {
            checkpoint()
            editor.panels.removeAt(index)
            editor.panels.addAll(index, replacements)
            editor.selected = index.coerceAtMost(editor.panels.lastIndex)
            refresh()
        }
        if (editor.panels.size < 24) {
            for ((label, vertical) in listOf("Split into columns" to true, "Split into rows" to false)) {
                options[label] = {
                    panel.splitAtMidpoint(vertical, rtl)?.let(::replace)
                        ?: notice("Split needs a convex outline with two usable halves.")
                }
            }
        }
        if (index > 0) options["Move earlier"] = {
            checkpoint()
            java.util.Collections.swap(editor.panels, index, index - 1)
            editor.selected = index - 1
            refresh()
        }
        if (index < editor.panels.lastIndex) {
            options["Move later"] = {
                checkpoint()
                java.util.Collections.swap(editor.panels, index, index + 1)
                editor.selected = index + 1
                refresh()
            }
            options["Merge with next"] = {
                val merged = panel.mergeOutline(editor.panels[index + 1])
                if (merged == null) notice("These outlines cannot be merged.")
                else {
                    checkpoint()
                    editor.panels[index] = merged
                    editor.panels.removeAt(index + 1)
                    refresh()
                }
            }
        }
        options["Remove panel"] = { replace(emptyList()) }
        AlertDialog.Builder(this).setTitle("Panel ${index + 1}")
            .setItems(options.keys.toTypedArray()) { _, i -> options.values.elementAt(i)() }.inkShow()
    }
    dialog.inkShow()
    dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
        save(editor.panels.toList())
        dialog.dismiss()
    }
    dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener {
        save(emptyList())
        dialog.dismiss()
    }
    refresh()
}

private class PanelEditorView(
    context: Context,
    private val image: Bitmap,
    initial: List<Panel>,
) : View(context) {
    val panels = initial.toMutableList()
    val points = mutableListOf<PanelPoint>()
    var changed: () -> Unit = {}
    var beforeDrag: () -> Unit = {}
    var selected = if (initial.isEmpty()) -1 else 0
    var drawing = false
    private var vertex = -1
    private var changedByDrag = false
    private val bounds = RectF()
    private val outline = Path()
    private val artwork = Paint(Paint.FILTER_BITMAP_FLAG)
    private val pen = Paint(Paint.ANTI_ALIAS_FLAG)

    override fun onDraw(canvas: Canvas) {
        val scale = minOf(width.toFloat() / image.width, height.toFloat() / image.height)
        val horizontal = image.width * scale / 2
        val vertical = image.height * scale / 2
        bounds.set(width / 2f - horizontal, height / 2f - vertical, width / 2f + horizontal, height / 2f + vertical)
        canvas.drawBitmap(image, null, bounds, artwork)
        panels.forEachIndexed { index, panel ->
            val vertices = panel.vertices()
            drawOutline(canvas, vertices, true, index == selected)
            val first = vertices.first()
            val x = x(first)
            val y = y(first)
            pen.style = Paint.Style.FILL
            pen.color = ReaderStyle.DARK
            canvas.drawCircle(x, y, context.dp(10).toFloat(), pen)
            pen.color = ReaderStyle.ACCENT
            pen.textSize = context.dp(12).toFloat()
            pen.textAlign = Paint.Align.CENTER
            canvas.drawText((index + 1).toString(), x, y + context.dp(4), pen)
        }
        drawOutline(canvas, points, false, true)
    }

    private fun drawOutline(canvas: Canvas, vertices: List<PanelPoint>, closed: Boolean, active: Boolean) {
        if (vertices.isEmpty()) return
        outline.rewind()
        outline.moveTo(x(vertices.first()), y(vertices.first()))
        for (i in 1 until vertices.size) outline.lineTo(x(vertices[i]), y(vertices[i]))
        if (closed) outline.close()
        pen.color = if (active) ReaderStyle.ACCENT else Color.WHITE
        pen.strokeWidth = context.dp(if (active) 3 else 1).toFloat()
        pen.style = Paint.Style.STROKE
        canvas.drawPath(outline, pen)
        if (active) {
            pen.style = Paint.Style.FILL
            vertices.forEach { canvas.drawCircle(x(it), y(it), context.dp(3).toFloat(), pen) }
        }
    }

    private fun x(point: PanelPoint) = bounds.left + point.x * bounds.width()
    private fun y(point: PanelPoint) = bounds.top + point.y * bounds.height()

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (bounds.isEmpty) return false
        val point = PanelPoint(
            ((event.x - bounds.left) / bounds.width()).coerceIn(0f, 1f),
            ((event.y - bounds.top) / bounds.height()).coerceIn(0f, 1f),
        )
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                changedByDrag = false
                val corners = if (drawing) emptyList() else panels.getOrNull(selected)?.vertices().orEmpty()
                val radius = context.dp(22)
                vertex = corners.indices.minByOrNull {
                    val corner = corners[it]
                    kotlin.math.hypot(event.x - x(corner), event.y - y(corner))
                }?.takeIf {
                    val corner = corners[it]
                    kotlin.math.hypot(event.x - x(corner), event.y - y(corner)) <= radius
                } ?: -1
                if (vertex >= 0) parent.requestDisallowInterceptTouchEvent(true)
            }
            MotionEvent.ACTION_MOVE -> {
                val current = panels.getOrNull(selected)
                if (vertex >= 0 && current != null) {
                    val corners = current.vertices().toMutableList()
                    if (corners[vertex] == point) return true
                    corners[vertex] = point
                    editableOutline(corners)?.let { updated ->
                        if (!changedByDrag) beforeDrag()
                        changedByDrag = true
                        panels[selected] = updated
                        invalidate()
                    }
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                val tap = event.actionMasked == MotionEvent.ACTION_UP && !changedByDrag && vertex < 0
                vertex = -1
                parent.requestDisallowInterceptTouchEvent(false)
                if (tap && bounds.contains(event.x, event.y)) {
                    if (drawing && points.size < 24) points.add(point)
                    else if (!drawing) selected = panels.indexOfLast { it.containsPoint(point) }
                    performClick()
                }
                changed()
            }
        }
        return true
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }
}
