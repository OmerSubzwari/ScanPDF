package com.personal.scanpdf

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import kotlin.math.max
import kotlin.math.min

/**
 * Things drawn on top of a finished page (after crop and rotation). Positions are 0..1 fractions of
 * that page; pen width and text size are fractions of its long side, so they scale with render size.
 */
sealed interface MarkupItem

/** A solid box that hides what's under it. */
data class Cover(val rect: Rect, val white: Boolean) : MarkupItem

/** A freehand pen line. */
data class Ink(val points: List<Offset>, val color: Int, val width: Float) : MarkupItem

/** Typed text. [at] is its top-left corner; [angle] (0/90/180/270) turns it clockwise around [at]. */
data class Label(val text: String, val at: Offset, val color: Int, val size: Float, val angle: Int) : MarkupItem

object Markup {
    const val BLACK = 0xFF111111.toInt()
    const val BLUE = 0xFF1A3FBF.toInt()
    const val RED = 0xFFC62828.toInt()
    const val GREEN = 0xFF2E7D32.toInt()
    val COLORS = listOf(BLACK, BLUE, RED, GREEN)
    const val COVER_BLACK = 0xFF000000.toInt()
    const val COVER_WHITE = 0xFFFFFFFF.toInt()

    const val PEN_WIDTH = 0.004f
    val PEN_RANGE = 0.002f..0.012f
    const val TEXT_SIZE = 0.03f
    val TEXT_RANGE = 0.015f..0.08f

    /** A cover narrower or shorter than this (as a page fraction) is treated as an accidental tap. */
    private const val MIN_COVER = 0.01f

    /** Turns all items with the page, 90° clockwise (the same mapping as [PageRenderer.rotatePoint]). */
    fun rotated90(items: List<MarkupItem>): List<MarkupItem> = items.map { item ->
        when (item) {
            is Cover -> {
                val a = PageRenderer.rotatePoint(item.rect.topLeft, 90)
                val b = PageRenderer.rotatePoint(item.rect.bottomRight, 90)
                item.copy(rect = Rect(min(a.x, b.x), min(a.y, b.y), max(a.x, b.x), max(a.y, b.y)))
            }
            is Ink -> item.copy(points = item.points.map { PageRenderer.rotatePoint(it, 90) })
            is Label -> item.copy(at = PageRenderer.rotatePoint(item.at, 90), angle = (item.angle + 90) % 360)
        }
    }

    /** The box a drag from [start] to [end] draws, kept on the page. Null if it's too small to be on purpose. */
    fun coverFromDrag(start: Offset, end: Offset): Rect? {
        val r = Rect(
            min(start.x, end.x).coerceIn(0f, 1f), min(start.y, end.y).coerceIn(0f, 1f),
            max(start.x, end.x).coerceIn(0f, 1f), max(start.y, end.y).coerceIn(0f, 1f),
        )
        return if (r.width < MIN_COVER || r.height < MIN_COVER) null else r
    }

    /** Moves a cover by [delta], keeping its size and keeping it fully on the page. */
    fun moveCover(rect: Rect, delta: Offset): Rect {
        val left = (rect.left + delta.x).coerceIn(0f, max(0f, 1f - rect.width))
        val top = (rect.top + delta.y).coerceIn(0f, max(0f, 1f - rect.height))
        return Rect(left, top, left + rect.width, top + rect.height)
    }

    /** Text boxes left empty are never saved. */
    fun withoutEmptyLabels(items: List<MarkupItem>): List<MarkupItem> =
        items.filterNot { it is Label && it.text.isBlank() }

    /** Text size in pixels on a [w]×[h] page. */
    fun textPx(label: Label, w: Float, h: Float) = label.size * max(w, h)

    /** A label's bounds in pixels on a [w]×[h] page. [measure] gives the text width for a text size in px. */
    fun labelBounds(label: Label, w: Float, h: Float, measure: (String, Float) -> Float): Rect {
        val px = textPx(label, w, h)
        val width = measure(label.text, px)
        val height = px * 1.25f
        val ax = label.at.x * w
        val ay = label.at.y * h
        // The box's corners relative to the anchor, turned clockwise by the label's angle.
        val corners = listOf(Offset(0f, 0f), Offset(width, 0f), Offset(0f, height), Offset(width, height)).map {
            when (label.angle) {
                90 -> Offset(-it.y, it.x)
                180 -> Offset(-it.x, -it.y)
                270 -> Offset(it.y, -it.x)
                else -> it
            }
        }
        return Rect(
            ax + corners.minOf { it.x }, ay + corners.minOf { it.y },
            ax + corners.maxOf { it.x }, ay + corners.maxOf { it.y },
        )
    }

    /**
     * Shifts [label] the least amount that keeps all of its text on a [w]×[h] page, at any angle.
     * Text wider than the page starts at the left (or top) edge.
     */
    fun fitLabel(label: Label, w: Float, h: Float, measure: (String, Float) -> Float): Label {
        val b = labelBounds(label, w, h, measure)
        fun shift(lo: Float, hi: Float, size: Float) = when {
            lo < 0f || hi - lo > size -> -lo
            hi > size -> size - hi
            else -> 0f
        }
        val dx = shift(b.left, b.right, w)
        val dy = shift(b.top, b.bottom, h)
        if (dx == 0f && dy == 0f) return label
        return label.copy(at = Offset(label.at.x + dx / w, label.at.y + dy / h))
    }

    /**
     * The pen line a tap at pixel [p] should delete: the topmost line there, unless something drawn
     * after it (a cover or text) hides that spot. A line the user can't see is never deleted.
     */
    fun visibleInkAt(
        items: List<MarkupItem>,
        p: Offset,
        w: Float,
        h: Float,
        tolerancePx: Float,
        measure: (String, Float) -> Float,
    ): Int? {
        val ink = hitTest(items, p, w, h, tolerancePx, measure) { it is Ink } ?: return null
        val above = items.drop(ink + 1)
        val hidden = hitTest(above, p, w, h, 0f, measure) { it is Cover } != null
        return if (hidden) null else ink
    }

    /**
     * The index of the topmost item at pixel [p] on a [w]×[h] page that [accept] allows, or null.
     * [tolerancePx] makes small things easier to hit with a finger.
     */
    fun hitTest(
        items: List<MarkupItem>,
        p: Offset,
        w: Float,
        h: Float,
        tolerancePx: Float,
        measure: (String, Float) -> Float,
        accept: (MarkupItem) -> Boolean,
    ): Int? {
        for (i in items.indices.reversed()) {
            val item = items[i]
            if (!accept(item)) continue
            val hit = when (item) {
                is Cover -> Rect(item.rect.left * w, item.rect.top * h, item.rect.right * w, item.rect.bottom * h)
                    .inflate(tolerancePx).contains(p)
                is Label -> labelBounds(item, w, h, measure).inflate(tolerancePx).contains(p)
                is Ink -> {
                    val reach = tolerancePx + item.width * max(w, h) / 2f
                    val pts = item.points.map { Offset(it.x * w, it.y * h) }
                    pts.indices.any { k -> distanceToSegment(p, pts[k], pts[if (k + 1 < pts.size) k + 1 else k]) <= reach }
                }
            }
            if (hit) return i
        }
        return null
    }

    private fun distanceToSegment(p: Offset, a: Offset, b: Offset): Float {
        val ab = b - a
        val len2 = ab.x * ab.x + ab.y * ab.y
        if (len2 == 0f) return (p - a).getDistance()
        val t = (((p.x - a.x) * ab.x + (p.y - a.y) * ab.y) / len2).coerceIn(0f, 1f)
        return (p - Offset(a.x + ab.x * t, a.y + ab.y * t)).getDistance()
    }
}

/** Undo/redo for the markup being edited: each step is a snapshot of the whole list. */
class MarkupHistory(initial: List<MarkupItem>) {
    private val undoStack = ArrayDeque<List<MarkupItem>>()
    private val redoStack = ArrayDeque<List<MarkupItem>>()

    var current: List<MarkupItem> = initial
        private set
    val canUndo get() = undoStack.isNotEmpty()
    val canRedo get() = redoStack.isNotEmpty()

    fun push(items: List<MarkupItem>) {
        if (items == current) return
        undoStack.addLast(current)
        if (undoStack.size > MAX_STEPS) undoStack.removeFirst()
        redoStack.clear()
        current = items
    }

    /**
     * Starts a fresh history at [items]. Used when the page itself changes shape (rotate, new crop):
     * older steps were drawn for the old page and would land in the wrong place if undone.
     */
    fun reset(items: List<MarkupItem>) {
        undoStack.clear()
        redoStack.clear()
        current = items
    }

    fun undo() {
        val previous = undoStack.removeLastOrNull() ?: return
        redoStack.addLast(current)
        current = previous
    }

    fun redo() {
        val next = redoStack.removeLastOrNull() ?: return
        undoStack.addLast(current)
        current = next
    }

    private companion object {
        const val MAX_STEPS = 50
    }
}
