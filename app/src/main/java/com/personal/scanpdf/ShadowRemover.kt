package com.personal.scanpdf

import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Removes shadows and uneven lighting from a page photo, so the paper becomes evenly white
 * and only the ink stays dark.
 *
 * How: estimate how bright the bare paper is at every spot (by blurring the image heavily after
 * erasing the ink), then divide each pixel by that brightness. A shadowed area has darker paper
 * *and* darker ink, so dividing evens it out.
 *
 * Works on ARGB pixels (as from Bitmap.getPixels) so it runs without Android, which keeps it testable.
 */
object ShadowRemover {
    // The lighting is estimated on a grid; its longer side has this many cells (~0.5% of the page each),
    // fine enough to follow a fold's shadow.
    private const val GRID = 200
    // Each cell then takes the brightest value within this radius, which wipes out ink strokes
    // (up to ~1% of the page thick) while keeping wider shadows like folds.
    private const val ERASE_RADIUS = 1
    private const val BLUR_RADIUS = 1
    // Never divide by very dark "paper" (e.g. a table showing at the edge), or it would blow out.
    private const val MIN_PAPER = 40

    /** Evens out the lighting in place. With [blackAndWhite], also turns the result into crisp black ink on white. */
    fun clean(pixels: IntArray, width: Int, height: Int, blackAndWhite: Boolean) {
        val paper = estimatePaper(pixels, width, height)
        for (i in pixels.indices) {
            val p = pixels[i]
            val bg = max(paper[i], MIN_PAPER)
            var r = ((p shr 16 and 0xFF) * 255 / bg).coerceAtMost(255)
            var g = ((p shr 8 and 0xFF) * 255 / bg).coerceAtMost(255)
            var b = ((p and 0xFF) * 255 / bg).coerceAtMost(255)
            if (blackAndWhite) {
                // Soft threshold: clearly-ink becomes black, clearly-paper white, a thin band in between
                // stays gray so letter edges aren't jagged.
                val lum = (r * 299 + g * 587 + b * 114) / 1000
                val v = ((lum - 150) * 255 / (215 - 150)).coerceIn(0, 255)
                r = v; g = v; b = v
            }
            pixels[i] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
        }
    }

    /** Paper brightness (0-255) at every pixel. */
    private fun estimatePaper(pixels: IntArray, width: Int, height: Int): IntArray {
        // 1. Brightest pixel per grid cell: if any paper shows in the cell, that's the paper's brightness there.
        val cell = max(1, (max(width, height) + GRID - 1) / GRID)
        val gw = (width + cell - 1) / cell
        val gh = (height + cell - 1) / cell
        var grid = IntArray(gw * gh)
        for (y in 0 until height) {
            val row = (y / cell) * gw
            for (x in 0 until width) {
                val p = pixels[y * width + x]
                val lum = ((p shr 16 and 0xFF) * 299 + (p shr 8 and 0xFF) * 587 + (p and 0xFF) * 114) / 1000
                val c = row + x / cell
                if (lum > grid[c]) grid[c] = lum
            }
        }

        // 2. Erase ink: each cell takes the brightest value around it (paper is brighter than ink).
        grid = neighborhood(grid, gw, gh, ERASE_RADIUS) { values -> values.max() }
        // 3. Smooth, so the lighting changes gradually.
        grid = neighborhood(grid, gw, gh, BLUR_RADIUS) { values -> values.average().roundToInt() }

        // 4. Stretch the grid back to full size with bilinear interpolation (smooth, no blocky steps).
        val out = IntArray(width * height)
        for (y in 0 until height) {
            val gy = ((y + 0.5f) / cell - 0.5f).coerceIn(0f, (gh - 1).toFloat())
            val y0 = gy.toInt()
            val y1 = min(y0 + 1, gh - 1)
            val fy = gy - y0
            for (x in 0 until width) {
                val gx = ((x + 0.5f) / cell - 0.5f).coerceIn(0f, (gw - 1).toFloat())
                val x0 = gx.toInt()
                val x1 = min(x0 + 1, gw - 1)
                val fx = gx - x0
                val top = grid[y0 * gw + x0] * (1 - fx) + grid[y0 * gw + x1] * fx
                val bottom = grid[y1 * gw + x0] * (1 - fx) + grid[y1 * gw + x1] * fx
                out[y * width + x] = (top * (1 - fy) + bottom * fy).roundToInt()
            }
        }
        return out
    }

    /** For each grid cell, combines the values within [radius] cells using [combine]. */
    private inline fun neighborhood(grid: IntArray, w: Int, h: Int, radius: Int, combine: (List<Int>) -> Int): IntArray =
        IntArray(w * h) { i ->
            val cx = i % w
            val cy = i / w
            val values = ArrayList<Int>((2 * radius + 1) * (2 * radius + 1))
            for (y in max(0, cy - radius)..min(h - 1, cy + radius)) {
                for (x in max(0, cx - radius)..min(w - 1, cx + radius)) values += grid[y * w + x]
            }
            combine(values)
        }
}
