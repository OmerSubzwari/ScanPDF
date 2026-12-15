package com.personal.scanpdf

import androidx.compose.ui.geometry.Offset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CropEdgeTest {
    private val inset = listOf(Offset(0.1f, 0.1f), Offset(0.9f, 0.1f), Offset(0.9f, 0.9f), Offset(0.1f, 0.9f))

    private fun assertPoint(expected: Offset, actual: Offset) {
        assertEquals(expected.x, actual.x, 1e-4f)
        assertEquals(expected.y, actual.y, 1e-4f)
    }

    @Test
    fun straightEdgeMovesPerpendicular() {
        val r = PageRenderer.moveEdge(inset, 0, Offset(0.2f, 0.05f), 0)
        assertNotNull(r)
        assertPoint(Offset(0.1f, 0.15f), r!![0])
        assertPoint(Offset(0.9f, 0.15f), r[1])
        assertPoint(inset[2], r[2])
        assertPoint(inset[3], r[3])
    }

    @Test
    fun slantedEdgeMovesAlongItsNormal() {
        val c = listOf(Offset(0.1f, 0.1f), Offset(0.9f, 0.3f), Offset(0.9f, 0.9f), Offset(0.1f, 0.9f))
        val r = PageRenderer.moveEdge(c, 0, Offset(0f, 0.1f), 0)
        assertNotNull(r)
        // Edge direction (0.8, 0.2); unit normal (-0.2, 0.8)/|..|; drag (0, 0.1) projects to 0.08/|..|.
        val len = Math.sqrt(0.8 * 0.8 + 0.2 * 0.2).toFloat()
        val n = Offset(-0.2f / len, 0.8f / len)
        val move = n * (0.1f * n.y)
        assertPoint(c[0] + move, r!![0])
        assertPoint(c[1] + move, r[1])
        assertPoint(c[2], r[2])
        assertPoint(c[3], r[3])
    }

    @Test
    fun edgeMoveRespectsRotation() {
        // The stored edge that is on top on screen: 90 -> 3, 180 -> 2, 270 -> 1.
        for ((rotation, edge) in listOf(90 to 3, 180 to 2, 270 to 1)) {
            val before = inset.map { PageRenderer.rotatePoint(it, rotation) }
            val r = PageRenderer.moveEdge(inset, edge, Offset(0f, 0.05f), rotation)
            assertNotNull(r)
            val after = r!!.map { PageRenderer.rotatePoint(it, rotation) }
            val j = (edge + 1) % 4
            assertPoint(before[edge] + Offset(0f, 0.05f), after[edge])
            assertPoint(before[j] + Offset(0f, 0.05f), after[j])
            for (k in 0 until 4) if (k != edge && k != j) assertPoint(before[k], after[k])
        }
    }

    @Test
    fun slantedEdgeMovesPerpendicularOnScreen() {
        val a = 0.707f
        val c = listOf(Offset(0.1f, 0.1f), Offset(0.9f, 0.3f), Offset(0.9f, 0.9f), Offset(0.1f, 0.9f))
        val drag = Offset(0.05f, 0.1f)
        // Independent expectation: screen-space edge (0.8a, 0.2), its unit normal, projection of the screen drag.
        val tx = 0.8f * a
        val ty = 0.2f
        val len = Math.sqrt((tx * tx + ty * ty).toDouble()).toFloat()
        val nx = -ty / len
        val ny = tx / len
        val p = drag.x * a * nx + drag.y * ny
        val expected = Offset(nx * p / a, ny * p)
        val r = PageRenderer.moveEdge(c, 0, drag, 0, a)
        assertNotNull(r)
        val m0 = r!![0] - c[0]
        val m1 = r[1] - c[1]
        assertPoint(expected, m0)
        assertPoint(expected, m1)
        // Screen-space move is perpendicular to the screen-space edge.
        assertEquals(0f, m0.x * a * tx + m0.y * ty, 1e-4f)
    }

    @Test
    fun slantedEdgeClampsAtBorder() {
        val c = listOf(Offset(0.1f, 0f), Offset(0.9f, 0.2f), Offset(0.9f, 0.9f), Offset(0.1f, 0.9f))
        val r = PageRenderer.moveEdge(c, 0, Offset(0f, -0.1f), 0)
        assertNotNull(r)
        for (p in r!!) assertTrue(p.y >= 0f)
        assertEquals(0f, r[0].y, 1e-6f)
    }

    @Test
    fun edgeMoveThatSquashesIsRejected() {
        assertNull(PageRenderer.moveEdge(inset, 0, Offset(0f, 0.78f), 0))
    }

    @Test
    fun edgeMoveClampsToImage() {
        val c = listOf(Offset(0.1f, 0.02f), Offset(0.9f, 0.02f), Offset(0.9f, 0.9f), Offset(0.1f, 0.9f))
        val r = PageRenderer.moveEdge(c, 0, Offset(0f, -0.1f), 0)
        assertNotNull(r)
        assertEquals(0f, r!![0].y, 1e-6f)
        assertEquals(0f, r[1].y, 1e-6f)
        assertEquals(0.1f, r[0].x, 1e-6f)
        assertEquals(0.9f, r[1].x, 1e-6f)
    }

    @Test
    fun edgeMoveThatFoldsIsRejected() {
        assertNull(PageRenderer.moveEdge(inset, 0, Offset(0f, 0.85f), 0))
    }
}
