package com.personal.scanpdf

import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/**
 * The "Magic" document look: white paper, solid dark ink that keeps its colour, no stray specks.
 *
 * Runs on pixels that already went through `ShadowRemover.clean(..., blackAndWhite = false)`, so the
 * lighting is even. Steps: (1) a tone curve on luminance (paper to white, ink and ruled lines darker),
 * (2) a small chroma boost for ink, (3) removal of tiny isolated dark specks, (4) a light unsharp mask.
 * Strongly coloured marks (highlighter, stamps) are left exactly as they came in.
 *
 * This is a line-by-line port of tools/magic_prototype.py (the owner-approved look); keep the two in step.
 * Works on ARGB pixels like ShadowRemover, so it runs without Android and is testable on the PC.
 */
object MagicFilter {
    // Luminance at or above this becomes pure white.
    private const val WHITE_POINT = 235.0
    // Below this luminance a pixel is ink or a ruled line (darkened, speck-tested). Between this and
    // WHITE_POINT the curve eases from INK_LEVEL up to white.
    private const val GREY_LIFT_START = 218.0
    // Output luminance of a pixel sitting exactly at GREY_LIFT_START (the ruled-line level).
    private const val INK_LEVEL = 190.0
    // Ink L -> INK_LEVEL * (L / START)^(1 / gamma). Dark ink stays dark, pale lines come up toward INK_LEVEL.
    private const val INK_GAMMA = 0.33
    // Ink colour is pushed away from its own grey by this fraction (faded out for vivid ink and for grey).
    private const val INK_CHROMA_BOOST = 8.0
    // Pixels with max(RGB) - min(RGB) at or above this (and not ink) are left untouched.
    private const val CHROMA_GUARD = 60
    // A dark blob counts as a speck only if smaller than this fraction of the page...
    private const val SPECK_MAX_AREA_FRACTION = 0.00001
    // ...and no other ink lies within this many pixels of it (so full stops and i-dots next to text survive).
    // This is the distance at REFERENCE_SIDE; findSpecks scales it with the image (see inkDistance).
    private const val SPECK_INK_DISTANCE = 8
    // Long side (px) of the page the constants above were tuned on (samples/page2_b.png, 1089x1600). The speck
    // area limit already scales with the page, so the distance must too: at 3000 px a full stop is still under
    // the area limit but 8 px is only half the paper distance, and the full stop would be erased as "isolated".
    private const val REFERENCE_SIDE = 1600.0
    // Unsharp mask strength and box-blur radius, on luminance.
    private const val SHARPEN_AMOUNT = 0.5
    private const val SHARPEN_RADIUS = 1

    /** Applies the Magic look in place. */
    fun apply(pixels: IntArray, width: Int, height: Int) {
        if (width <= 0 || height <= 0) return
        val n = width * height

        // Speck mask first: it only needs the (float) luminance of the input.
        val speck = findSpecks(pixels, width, height)

        // Pass A: luminance after the tone curve and boost (specks count as white), for the sharpen blur.
        val rgb = DoubleArray(3)
        val lq = FloatArray(n)
        for (i in 0 until n) {
            if (speck[i]) {
                lq[i] = 255f
            } else {
                toneAndBoost(pixels[i], rgb)
                lq[i] = luminance(rgb[0], rgb[1], rgb[2]).toFloat()
            }
        }
        // Blur in place: lq is not needed after this (pass B recomputes each pixel's own luminance).
        boxBlurInPlace(lq, width, height, SHARPEN_RADIUS)
        val blur = lq

        // Pass B: recompute each pixel (cheaper than keeping three more float buffers) and sharpen it.
        for (i in 0 until n) {
            val p = pixels[i]
            val r0 = p shr 16 and 0xFF
            val g0 = p shr 8 and 0xFF
            val b0 = p and 0xFF
            val l0 = luminance(r0.toDouble(), g0.toDouble(), b0.toDouble())
            val rawChroma = max(r0, max(g0, b0)) - min(r0, min(g0, b0))
            if (rawChroma >= CHROMA_GUARD && l0 >= GREY_LIFT_START) continue // strongly coloured, not ink: keep as is

            var r: Double
            var g: Double
            var b: Double
            if (speck[i]) {
                r = 255.0; g = 255.0; b = 255.0
            } else {
                toneAndBoost(p, rgb)
                r = rgb[0]; g = rgb[1]; b = rgb[2]
            }
            val lum = luminance(r, g, b)
            if (lum > 1) {
                val sharpened = (lum + SHARPEN_AMOUNT * (lum - blur[i])).coerceIn(0.0, 255.0)
                val scale = sharpened / max(lum, 1.0)
                r *= scale; g *= scale; b *= scale
            }
            pixels[i] = pack(r, g, b)
        }
    }

    private fun luminance(r: Double, g: Double, b: Double) = (r * 299 + g * 587 + b * 114) / 1000.0

    private fun pack(r: Double, g: Double, b: Double): Int {
        // +0.5 then truncate = round to nearest, after clipping to the byte range.
        val ri = (r.coerceIn(0.0, 255.0) + 0.5).toInt()
        val gi = (g.coerceIn(0.0, 255.0) + 0.5).toInt()
        val bi = (b.coerceIn(0.0, 255.0) + 0.5).toInt()
        return (0xFF shl 24) or (ri shl 16) or (gi shl 8) or bi
    }

    private fun smoothstep(x: Double): Double {
        val t = x.coerceIn(0.0, 1.0)
        return t * t * (3 - 2 * t)
    }

    /**
     * Steps 1 and 2 for one pixel: the tone curve, then the ink chroma boost. Writes the result into [out]
     * (r, g, b as doubles, clipped to 0..255) so no objects are created per pixel.
     */
    private fun toneAndBoost(p: Int, out: DoubleArray) {
        val sr = (p shr 16 and 0xFF).toDouble()
        val sg = (p shr 8 and 0xFF).toDouble()
        val sb = (p and 0xFF).toDouble()
        val l = luminance(sr, sg, sb)
        val rawChroma = (max(sr, max(sg, sb)) - min(sr, min(sg, sb)))

        // Vivid ink (high chroma) keeps its colour and weight: the darkening and the boost fade out.
        val vivid = 1.0 - smoothstep((rawChroma - CHROMA_GUARD / 2.0) / (CHROMA_GUARD / 3.0))
        // Neutral greys (ruled lines, paper cast) get no boost, or it would amplify the paper's warm tint.
        val greyGate = smoothstep((rawChroma - 12) / 12)

        // Darkening is defined for every pixel (L above START is pulled down to INK_LEVEL first), weighted by
        // `vivid`; faint greys are then eased toward 255 by t. At L = START, t = 0 and both agree: no step.
        val lt = if (l > GREY_LIFT_START) INK_LEVEL
        else INK_LEVEL * (l / GREY_LIFT_START).pow(1.0 / INK_GAMMA)
        var scale = if (l > 0) lt / max(l, 1e-6) else 1.0
        scale = 1.0 + (scale - 1.0) * vivid
        var t = if (l >= WHITE_POINT) 1.0 else smoothstep((l - GREY_LIFT_START) / (WHITE_POINT - GREY_LIFT_START))
        t *= vivid // tinted pixels are lifted less and less; at CHROMA_GUARD not at all (soft guard)

        val dr = sr * scale
        val dg = sg * scale
        val db = sb * scale
        val r = dr + (255 - dr) * t
        val g = dg + (255 - dg) * t
        val b = db + (255 - db) * t

        // Chroma boost: push away from the pixel's own grey, fading out for vivid ink and across START..WHITE_POINT.
        val lo = luminance(r, g, b)
        val k = INK_CHROMA_BOOST * vivid * greyGate * (1.0 - t)
        // Limit the factor so no channel passes 0..255 (keeps the hue instead of clipping one channel).
        var factor = 1 + k
        factor = min(factor, room(r - lo, lo))
        factor = min(factor, room(g - lo, lo))
        factor = min(factor, room(b - lo, lo))
        factor = max(factor, 1.0)
        out[0] = (lo + (r - lo) * factor).coerceIn(0.0, 255.0)
        out[1] = (lo + (g - lo) * factor).coerceIn(0.0, 255.0)
        out[2] = (lo + (b - lo) * factor).coerceIn(0.0, 255.0)
    }

    /** How far a channel offset [d] from grey [lo] can be multiplied before it hits 255 (or 0). */
    private fun room(d: Double, lo: Double): Double = when {
        d > 0 -> (255 - lo) / max(d, 1e-6)
        d < 0 -> lo / max(-d, 1e-6)
        else -> 1e9
    }

    /**
     * Step 3: marks tiny isolated dark blobs. A blob is dark where input luminance < GREY_LIFT_START
     * (compared as a float, like the prototype), joined 4-connected. Blobs below the area limit with no
     * other ink within the (resolution-scaled) ink distance of their bounding box are specks. Each speck's
     * mask is then grown by 1 px so its soft edge is whitened too.
     */
    private fun findSpecks(pixels: IntArray, width: Int, height: Int): BooleanArray {
        val n = width * height
        val speck = BooleanArray(n)
        val maxArea = SPECK_MAX_AREA_FRACTION * width * height
        if (maxArea < 1.0) return speck // a one-pixel blob is already bigger than the limit
        // Exactly SPECK_INK_DISTANCE at REFERENCE_SIDE; round half up (same as the prototype's floor(x + 0.5)).
        val dist = max(2, (SPECK_INK_DISTANCE * max(width, height) / REFERENCE_SIDE + 0.5).toInt())

        val labels = IntArray(n)
        // Grows on demand: on a normal page blobs are small, so the stack stays tiny instead of n ints.
        var stack = IntArray(1024)
        // Small blobs found so far: label, then bounding box (y0, y1, x0, x1), five ints each.
        var small = IntArray(5 * 64)
        var smallCount = 0
        var label = 0

        for (start in 0 until n) {
            if (labels[start] != 0 || !isDark(pixels[start])) continue
            label++
            labels[start] = label
            var sp = 0
            stack[sp++] = start
            var area = 0
            val sy = start / width
            val sx = start % width
            var y0 = sy; var y1 = sy; var x0 = sx; var x1 = sx
            while (sp > 0) {
                if (sp + 4 > stack.size) stack = stack.copyOf(stack.size * 2) // up to 4 pushes per pop
                val j = stack[--sp]
                area++
                val cy = j / width
                val cx = j % width
                if (cy < y0) y0 = cy
                if (cy > y1) y1 = cy
                if (cx < x0) x0 = cx
                if (cx > x1) x1 = cx
                if (cx > 0 && labels[j - 1] == 0 && isDark(pixels[j - 1])) { labels[j - 1] = label; stack[sp++] = j - 1 }
                if (cx < width - 1 && labels[j + 1] == 0 && isDark(pixels[j + 1])) { labels[j + 1] = label; stack[sp++] = j + 1 }
                if (cy > 0 && labels[j - width] == 0 && isDark(pixels[j - width])) { labels[j - width] = label; stack[sp++] = j - width }
                if (cy < height - 1 && labels[j + width] == 0 && isDark(pixels[j + width])) { labels[j + width] = label; stack[sp++] = j + width }
            }
            if (area <= maxArea) {
                if (smallCount * 5 == small.size) small = small.copyOf(small.size * 2)
                val o = smallCount * 5
                small[o] = label; small[o + 1] = y0; small[o + 2] = y1; small[o + 3] = x0; small[o + 4] = x1
                smallCount++
            }
        }

        // Only now are all blobs labelled, so "other ink nearby" can be answered.
        for (c in 0 until smallCount) {
            val o = c * 5
            val id = small[o]
            val y0 = small[o + 1]; val y1 = small[o + 2]; val x0 = small[o + 3]; val x1 = small[o + 4]
            var alone = true
            val wy0 = max(0, y0 - dist)
            val wy1 = min(height - 1, y1 + dist)
            val wx0 = max(0, x0 - dist)
            val wx1 = min(width - 1, x1 + dist)
            search@ for (y in wy0..wy1) {
                for (x in wx0..wx1) {
                    val l = labels[y * width + x]
                    if (l != 0 && l != id) { alone = false; break@search }
                }
            }
            if (!alone) continue
            for (y in y0..y1) for (x in x0..x1) {
                if (labels[y * width + x] != id) continue
                speck[y * width + x] = true
                // Grow the mask by 1 px (8 neighbours) into non-ink pixels, so the speck's soft edge pixels
                // (luminance 218..235, not "dark") are whitened too and no grey ring is left. Pixels of
                // other ink are never touched (labels != 0); none are near a speck anyway.
                for (ny in max(0, y - 1)..min(height - 1, y + 1)) for (nx in max(0, x - 1)..min(width - 1, x + 1)) {
                    if (labels[ny * width + nx] == 0) speck[ny * width + nx] = true
                }
            }
        }
        return speck
    }

    private fun isDark(p: Int): Boolean =
        luminance((p shr 16 and 0xFF).toDouble(), (p shr 8 and 0xFF).toDouble(), (p and 0xFF).toDouble()) < GREY_LIFT_START

    /**
     * Separable box blur with running sums; image edges repeat their border pixel. Works in place on [data]
     * through one row-sized and one column-sized scratch line, so it needs no second image-sized buffer.
     */
    private fun boxBlurInPlace(data: FloatArray, width: Int, height: Int, radius: Int) {
        val size = (2 * radius + 1).toDouble()
        // Horizontal pass: copy the row aside, write the blurred row back.
        val rowCopy = FloatArray(width)
        for (y in 0 until height) {
            val row = y * width
            System.arraycopy(data, row, rowCopy, 0, width)
            var sum = 0.0
            for (k in -radius..radius) sum += rowCopy[k.coerceIn(0, width - 1)]
            for (x in 0 until width) {
                data[row + x] = (sum / size).toFloat()
                sum += rowCopy[min(x + radius + 1, width - 1)] - rowCopy[max(x - radius, 0)]
            }
        }
        // Vertical pass, one column at a time, the same way.
        val colCopy = FloatArray(height)
        for (x in 0 until width) {
            for (y in 0 until height) colCopy[y] = data[y * width + x]
            var sum = 0.0
            for (k in -radius..radius) sum += colCopy[k.coerceIn(0, height - 1)]
            for (y in 0 until height) {
                data[y * width + x] = (sum / size).toFloat()
                sum += colCopy[min(y + radius + 1, height - 1)] - colCopy[max(y - radius, 0)]
            }
        }
    }
}
