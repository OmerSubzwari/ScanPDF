package com.personal.scanpdf

import android.content.ContentResolver
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Matrix
import android.graphics.Paint
import android.net.Uri
import androidx.compose.ui.geometry.Offset
import kotlin.math.max
import kotlin.math.roundToInt

/** [removesShadows]: evens out lighting first (see ShadowRemover). */
enum class PageFilter(val label: String, val removesShadows: Boolean) {
    ORIGINAL("Original", false),
    ENHANCED("Enhanced", true),
    MAGIC("Magic", true),
    GRAYSCALE("Grayscale", false),
    BLACK_WHITE("Black & white", true),
}

/**
 * Edits are stored as settings and applied when a page is shown or exported.
 * The scanned image itself is never changed, so every edit can be undone later.
 */
data class PageEdits(
    /** Clockwise, in degrees: 0, 90, 180 or 270. */
    val rotation: Int = 0,
    /** Corners (top-left, top-right, bottom-right, bottom-left) as 0..1 fractions of the unrotated image, or null for no crop. */
    val crop: List<Offset>? = null,
    val filter: PageFilter = PageFilter.ORIGINAL,
    /** -0.3 (darker) to 0.3 (lighter). */
    val brightness: Float = 0f,
    /** 0.6 (flatter) to 1.6 (punchier). */
    val contrast: Float = 1f,
    /** Cover boxes, pen lines and text drawn on the finished page (see Markup.kt). */
    val markup: List<MarkupItem> = emptyList(),
)

/** One page of a document: its image file and the edits applied to it. */
data class Page(val file: String, val edits: PageEdits = PageEdits())

object PageRenderer {
    val FULL_CROP = listOf(Offset(0f, 0f), Offset(1f, 0f), Offset(1f, 1f), Offset(0f, 1f))

    /** Loads an image and applies all its edits. */
    fun render(resolver: ContentResolver, uri: Uri, edits: PageEdits, maxSide: Int): Bitmap {
        val original = PdfMaker.loadImage(resolver, uri, maxSide)
        val shaped = applyGeometry(original, edits)
        if (shaped !== original) original.recycle()
        val colored = applyColor(shaped, edits)
        if (colored !== shaped) shaped.recycle()
        return applyMarkup(colored, edits.markup)
    }

    /**
     * Draws markup last, so no filter or brightness setting changes its colors. On export this bakes
     * covers into the page picture, so they can't be removed from the PDF.
     */
    private fun applyMarkup(src: Bitmap, markup: List<MarkupItem>): Bitmap {
        if (markup.isEmpty()) return src
        val out = if (src.isMutable) src else src.copy(Bitmap.Config.ARGB_8888, true).also { src.recycle() }
        MarkupPainter.draw(Canvas(out), markup, out.width.toFloat(), out.height.toFloat())
        return out
    }

    /** Applies crop and rotation. Returns [src] itself if there is nothing to do. */
    fun applyGeometry(src: Bitmap, edits: PageEdits): Bitmap {
        var out = src
        // Crops saved before the shape check existed may be folded: skip those instead of distorting the page.
        edits.crop?.takeIf { isValidCrop(it) }?.let { corners -> warp(src, corners)?.let { out = it } }
        if (edits.rotation % 360 != 0) {
            val matrix = Matrix().apply { postRotate(edits.rotation.toFloat()) }
            val rotated = Bitmap.createBitmap(out, 0, 0, out.width, out.height, matrix, true)
            if (out !== src) out.recycle()
            out = rotated
        }
        return out
    }

    /**
     * Cuts out the 4-corner area and stretches it into a flat rectangle,
     * which straightens a page that was photographed at an angle.
     */
    private fun warp(src: Bitmap, corners: List<Offset>): Bitmap? {
        val pts = corners.map { Offset(it.x * src.width, it.y * src.height) }
        // Output size: the longer of each pair of opposite edges.
        val w = max((pts[0] - pts[1]).getDistance(), (pts[3] - pts[2]).getDistance()).roundToInt().coerceAtLeast(1)
        val h = max((pts[0] - pts[3]).getDistance(), (pts[1] - pts[2]).getDistance()).roundToInt().coerceAtLeast(1)
        val from = floatArrayOf(pts[0].x, pts[0].y, pts[1].x, pts[1].y, pts[2].x, pts[2].y, pts[3].x, pts[3].y)
        val to = floatArrayOf(0f, 0f, w.toFloat(), 0f, w.toFloat(), h.toFloat(), 0f, h.toFloat())
        val matrix = Matrix()
        if (!matrix.setPolyToPoly(from, 0, to, 0, 4)) return null // Corners too twisted to straighten.
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        Canvas(out).apply {
            drawColor(Color.WHITE)
            drawBitmap(src, matrix, Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG))
        }
        return out
    }

    /** Applies filter (including shadow removal), brightness and contrast. Returns [src] itself if there is nothing to do. */
    fun applyColor(src: Bitmap, edits: PageEdits): Bitmap {
        val cleaned = applyShadowRemoval(src, edits.filter)
        if (!hasColorMatrix(edits)) return cleaned
        val out = Bitmap.createBitmap(cleaned.width, cleaned.height, Bitmap.Config.ARGB_8888)
        val paint = Paint(Paint.FILTER_BITMAP_FLAG).apply { colorFilter = ColorMatrixColorFilter(colorMatrix(edits)) }
        Canvas(out).drawBitmap(cleaned, 0f, 0f, paint)
        if (cleaned !== src) cleaned.recycle()
        return out
    }

    /** Shadow removal for filters that use it. Returns [src] itself for the others. */
    fun applyShadowRemoval(src: Bitmap, filter: PageFilter): Bitmap {
        if (!filter.removesShadows) return src
        val w = src.width
        val h = src.height
        val pixels = IntArray(w * h)
        src.getPixels(pixels, 0, w, 0, 0, w, h)
        ShadowRemover.clean(pixels, w, h, blackAndWhite = filter == PageFilter.BLACK_WHITE)
        if (filter == PageFilter.MAGIC) {
            try {
                MagicFilter.apply(pixels, w, h)
            } catch (e: OutOfMemoryError) {
                // Magic needs a few extra image-sized buffers, and apply() edits in place, so the array may be
                // half-processed. Refill the same array from the source (no new big allocation) and redo only
                // the shadow removal: the page still comes out clean, just without the Magic look.
                src.getPixels(pixels, 0, w, 0, 0, w, h)
                ShadowRemover.clean(pixels, w, h, blackAndWhite = false)
            }
        }
        return Bitmap.createBitmap(pixels, w, h, Bitmap.Config.ARGB_8888)
    }

    private fun hasColorMatrix(edits: PageEdits) =
        edits.filter == PageFilter.ENHANCED || edits.filter == PageFilter.GRAYSCALE ||
            edits.brightness != 0f || edits.contrast != 1f

    /** The color changes as a 4x5 color matrix (the same format Android and Compose both use). */
    fun colorMatrix(edits: PageEdits): FloatArray {
        val m = ColorMatrix()
        when (edits.filter) {
            PageFilter.ORIGINAL -> Unit
            // Shadows are already removed at this point; just make colors and ink a bit stronger.
            PageFilter.ENHANCED -> {
                m.setSaturation(1.1f)
                m.postConcat(contrast(1.1f))
            }
            PageFilter.GRAYSCALE -> m.setSaturation(0f)
            // Fully handled by ShadowRemover (it outputs black ink on white).
            PageFilter.BLACK_WHITE -> Unit
            // Fully handled by MagicFilter; only the shared brightness/contrast below apply on top.
            PageFilter.MAGIC -> Unit
        }
        m.postConcat(contrast(edits.contrast))
        m.postConcat(brightness(edits.brightness))
        return m.array
    }

    /** Scales colors away from (or toward) mid-gray. */
    private fun contrast(c: Float): ColorMatrix {
        val t = 128f * (1f - c)
        return ColorMatrix(floatArrayOf(c, 0f, 0f, 0f, t, 0f, c, 0f, 0f, t, 0f, 0f, c, 0f, t, 0f, 0f, 0f, 1f, 0f))
    }

    private fun brightness(b: Float): ColorMatrix {
        val t = b * 255f
        return ColorMatrix(floatArrayOf(1f, 0f, 0f, 0f, t, 0f, 1f, 0f, 0f, t, 0f, 0f, 1f, 0f, t, 0f, 0f, 0f, 1f, 0f))
    }

    /**
     * True if the 4 corners (top-left, top-right, bottom-right, bottom-left) form a proper, unfolded
     * 4-sided shape covering at least 2% of the image. Folded or crossed shapes make the straightening
     * math produce a stretched or flipped image.
     */
    fun isValidCrop(c: List<Offset>): Boolean {
        // Each turn must bend the same way (clockwise on screen); a fold flips one of them.
        for (i in 0 until 4) {
            val a = c[i]
            val b = c[(i + 1) % 4]
            val d = c[(i + 2) % 4]
            val cross = (b.x - a.x) * (d.y - b.y) - (b.y - a.y) * (d.x - b.x)
            if (cross <= 0f) return false
        }
        // Shoelace formula for the area.
        var area2 = 0f
        for (i in 0 until 4) {
            val a = c[i]
            val b = c[(i + 1) % 4]
            area2 += a.x * b.y - b.x * a.y
        }
        return area2 / 2f >= 0.02f
    }

    /**
     * Moves one whole edge of the crop (edge k runs from corner k to corner k+1) by the part of [drag]
     * that points along the edge's normal. [corners] are stored (unrotated); [drag] is in displayed
     * 0..1 units. Each moved corner is clamped to the image on its own. Returns the new stored
     * corners, or null if the result would be folded or too small.
     * [aspect] is the displayed image's width / height: the normal is worked out in screen proportions
     * (x scaled by [aspect]) so a slanted edge moves perpendicular on screen, not just in 0..1 units.
     */
    fun moveEdge(corners: List<Offset>, edge: Int, drag: Offset, rotation: Int, aspect: Float = 1f): List<Offset>? {
        val shown = corners.map { rotatePoint(it, rotation) }
        val i = edge
        val j = (edge + 1) % 4
        val t = Offset((shown[j].x - shown[i].x) * aspect, shown[j].y - shown[i].y)
        val len = t.getDistance()
        if (len < 1e-6f) return null
        val normal = Offset(-t.y / len, t.x / len)
        val amount = drag.x * aspect * normal.x + drag.y * normal.y
        val move = Offset(normal.x * amount / aspect, normal.y * amount)
        val moved = shown.toMutableList()
        for (k in intArrayOf(i, j)) {
            moved[k] = Offset((shown[k].x + move.x).coerceIn(0f, 1f), (shown[k].y + move.y).coerceIn(0f, 1f))
        }
        val result = moved.map { rotatePoint(it, 360 - rotation) }
        return if (isValidCrop(result)) result else null
    }

    /** Where a point (as 0..1 fractions) ends up after rotating the image clockwise by [degrees]. */
    fun rotatePoint(p: Offset, degrees: Int): Offset = when ((degrees % 360 + 360) % 360) {
        90 -> Offset(1f - p.y, p.x)
        180 -> Offset(1f - p.x, 1f - p.y)
        270 -> Offset(p.y, 1f - p.x)
        else -> p
    }
}
