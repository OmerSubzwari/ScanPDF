package com.personal.scanpdf

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MarkupTest {
    private val eps = 1e-5f

    private fun assertRect(expected: Rect, actual: Rect?) {
        requireNotNull(actual)
        assertEquals(expected.left, actual.left, eps)
        assertEquals(expected.top, actual.top, eps)
        assertEquals(expected.right, actual.right, eps)
        assertEquals(expected.bottom, actual.bottom, eps)
    }

    private fun assertPoint(expected: Offset, actual: Offset) {
        assertEquals(expected.x, actual.x, eps)
        assertEquals(expected.y, actual.y, eps)
    }

    /** Fake text measure for tests: every character is half the text size wide. */
    private val measure: (String, Float) -> Float = { t, s -> t.length * s * 0.5f }

    @Test
    fun rotateFourTimesIsIdentity() {
        val items = listOf(
            Cover(Rect(0.1f, 0.2f, 0.3f, 0.6f), white = false),
            Ink(listOf(Offset(0.1f, 0.2f), Offset(0.7f, 0.9f)), Markup.RED, 0.004f),
            Label("Hi", Offset(0.25f, 0.5f), Markup.BLUE, 0.03f, 0),
        )
        var r = items
        repeat(4) { r = Markup.rotated90(r) }
        val cover = r[0] as Cover
        assertRect((items[0] as Cover).rect, cover.rect)
        assertFalse(cover.white)
        val ink = r[1] as Ink
        (items[1] as Ink).points.zip(ink.points).forEach { (e, a) -> assertPoint(e, a) }
        assertEquals(0.004f, ink.width, eps)
        val label = r[2] as Label
        assertPoint((items[2] as Label).at, label.at)
        assertEquals(0, label.angle)
        assertEquals("Hi", label.text)
    }

    @Test
    fun rotateCoverOnce() {
        val r = Markup.rotated90(listOf(Cover(Rect(0.1f, 0.2f, 0.3f, 0.6f), white = true)))
        assertRect(Rect(0.4f, 0.1f, 0.8f, 0.3f), (r[0] as Cover).rect)
        assertTrue((r[0] as Cover).white)
    }

    @Test
    fun rotateLabelOnce() {
        val r = Markup.rotated90(listOf(Label("a", Offset(0.1f, 0.2f), Markup.BLACK, 0.03f, 0)))[0] as Label
        assertPoint(Offset(0.8f, 0.1f), r.at)
        assertEquals(90, r.angle)
    }

    @Test
    fun coverFromDragNormalisesReverseDrag() {
        assertRect(Rect(0.2f, 0.1f, 0.5f, 0.6f), Markup.coverFromDrag(Offset(0.5f, 0.6f), Offset(0.2f, 0.1f)))
    }

    @Test
    fun coverFromDragIgnoresTinyDrag() {
        assertNull(Markup.coverFromDrag(Offset(0.5f, 0.5f), Offset(0.505f, 0.7f)))
    }

    @Test
    fun coverFromDragClampsToPage() {
        assertRect(Rect(0f, 0.5f, 0.3f, 1f), Markup.coverFromDrag(Offset(-0.2f, 0.5f), Offset(0.3f, 1.4f)))
    }

    @Test
    fun moveCoverStaysOnPage() {
        assertRect(Rect(0.8f, 0f, 1f, 0.2f), Markup.moveCover(Rect(0.7f, 0.7f, 0.9f, 0.9f), Offset(0.5f, -0.9f)))
    }

    @Test
    fun withoutEmptyLabelsDropsBlankText() {
        val keepLabel = Label("Hi", Offset.Zero, Markup.BLACK, 0.03f, 0)
        val cover = Cover(Rect(0f, 0f, 0.5f, 0.5f), white = false)
        val ink = Ink(listOf(Offset.Zero), Markup.BLACK, 0.004f)
        val items = listOf(
            Label("", Offset.Zero, Markup.BLACK, 0.03f, 0),
            keepLabel,
            cover,
            Label("  ", Offset.Zero, Markup.BLACK, 0.03f, 0),
            ink,
        )
        assertEquals(listOf(keepLabel, cover, ink), Markup.withoutEmptyLabels(items))
    }

    @Test
    fun hitTestPicksTopmost() {
        val items = listOf(
            Cover(Rect(0.1f, 0.1f, 0.5f, 0.5f), white = false),
            Cover(Rect(0.3f, 0.3f, 0.7f, 0.7f), white = true),
        )
        assertEquals(1, Markup.hitTest(items, Offset(400f, 400f), 1000f, 1000f, 12f, measure) { true })
    }

    @Test
    fun hitTestRespectsAccept() {
        val items = listOf(
            Ink(listOf(Offset(0.1f, 0.5f), Offset(0.9f, 0.5f)), Markup.BLACK, 0.004f),
            Cover(Rect(0.1f, 0.1f, 0.9f, 0.9f), white = false),
        )
        assertEquals(0, Markup.hitTest(items, Offset(500f, 500f), 1000f, 1000f, 12f, measure) { it is Ink })
    }

    @Test
    fun hitTestInkTolerance() {
        val items = listOf(Ink(listOf(Offset(0.1f, 0.5f), Offset(0.9f, 0.5f)), Markup.BLACK, 0.004f))
        assertEquals(0, Markup.hitTest(items, Offset(500f, 512f), 1000f, 1000f, 12f, measure) { true })
        assertNull(Markup.hitTest(items, Offset(500f, 520f), 1000f, 1000f, 12f, measure) { true })
    }

    @Test
    fun labelBoundsAngle90() {
        val label = Label("abcd", Offset(0.5f, 0.5f), Markup.BLACK, 0.03f, 90)
        assertRect(Rect(425f, 1000f, 500f, 1120f), Markup.labelBounds(label, 1000f, 2000f, measure))
    }

    @Test
    fun historyUndoRedo() {
        val a = listOf<MarkupItem>(Cover(Rect(0f, 0f, 0.1f, 0.1f), white = false))
        val b = a + Cover(Rect(0.2f, 0.2f, 0.3f, 0.3f), white = true)
        val h = MarkupHistory(emptyList())
        h.push(a)
        h.push(b)
        h.undo()
        assertEquals(a, h.current)
        h.redo()
        assertEquals(b, h.current)
        h.undo()
        h.push(emptyList())
        assertFalse(h.canRedo)
        assertEquals(emptyList<MarkupItem>(), h.current)
    }

    @Test
    fun historyCapsAt50() {
        val h = MarkupHistory(emptyList())
        repeat(60) { h.push(listOf(Cover(Rect(0f, 0f, 0.1f, 0.1f + it / 100f), white = false))) }
        var undos = 0
        while (h.canUndo) {
            h.undo()
            undos++
        }
        assertEquals(50, undos)
    }
    @Test
    fun historyResetStartsFresh() {
        val a = listOf<MarkupItem>(Cover(Rect(0f, 0f, 0.1f, 0.1f), white = false))
        val h = MarkupHistory(emptyList())
        h.push(a)
        h.push(emptyList())
        h.undo()
        h.reset(Markup.rotated90(a))
        assertEquals(Markup.rotated90(a), h.current)
        assertFalse(h.canUndo)
        assertFalse(h.canRedo)
    }
    @Test
    fun fitLabelPullsTextBackOnPage() {
        // "abcd" at size 0.03 on 1000x1000: 30 px text, 60 px wide, 37.5 px tall.
        val label = Label("abcd", Offset(0.98f, 0.99f), Markup.BLACK, 0.03f, 0)
        assertPoint(Offset(0.94f, 0.9625f), Markup.fitLabel(label, 1000f, 1000f, measure).at)
    }

    @Test
    fun fitLabelHandlesUpsideDownText() {
        // At 180 degrees the text extends left and up from its anchor.
        val label = Label("abcd", Offset(0.01f, 0.01f), Markup.BLACK, 0.03f, 180)
        assertPoint(Offset(0.06f, 0.0375f), Markup.fitLabel(label, 1000f, 1000f, measure).at)
    }

    @Test
    fun fitLabelLeavesTextThatFitsAlone() {
        val label = Label("abcd", Offset(0.5f, 0.5f), Markup.BLACK, 0.03f, 90)
        assertEquals(label, Markup.fitLabel(label, 1000f, 1000f, measure))
    }

    @Test
    fun fitLabelStartsTooWideTextAtTheLeftEdge() {
        val label = Label("x".repeat(100), Offset(0.5f, 0.5f), Markup.BLACK, 0.03f, 0)
        assertEquals(0f, Markup.fitLabel(label, 1000f, 1000f, measure).at.x, eps)
    }

    @Test
    fun penTapIgnoresLineHiddenUnderCover() {
        val line = Ink(listOf(Offset(0.1f, 0.5f), Offset(0.9f, 0.5f)), Markup.BLACK, 0.004f)
        val cover = Cover(Rect(0.4f, 0.4f, 0.6f, 0.6f), white = false)
        val items = listOf(line, cover)
        assertNull(Markup.visibleInkAt(items, Offset(500f, 500f), 1000f, 1000f, 12f, measure))
        assertEquals(0, Markup.visibleInkAt(items, Offset(200f, 500f), 1000f, 1000f, 12f, measure))
    }

    @Test
    fun penTapFindsLineDrawnOverCover() {
        val cover = Cover(Rect(0.4f, 0.4f, 0.6f, 0.6f), white = false)
        val line = Ink(listOf(Offset(0.1f, 0.5f), Offset(0.9f, 0.5f)), Markup.BLACK, 0.004f)
        assertEquals(1, Markup.visibleInkAt(listOf(cover, line), Offset(500f, 500f), 1000f, 1000f, 12f, measure))
    }
}
