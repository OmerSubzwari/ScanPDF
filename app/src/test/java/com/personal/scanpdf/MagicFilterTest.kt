package com.personal.scanpdf

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.awt.image.BufferedImage
import java.io.File
import javax.imageio.ImageIO

class MagicFilterTest {
    private fun rgb(r: Int, g: Int, b: Int) = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
    private fun gray(v: Int) = rgb(v, v, v)
    private fun red(p: Int) = p shr 16 and 0xFF
    private fun green(p: Int) = p shr 8 and 0xFF
    private fun blue(p: Int) = p and 0xFF
    private fun lum(p: Int) = (red(p) * 299 + green(p) * 587 + blue(p) * 114) / 1000

    /** A page of [paper] colour with a few dark text bars near the top, so the lighting estimate has real ink to ignore. */
    private fun page(w: Int, h: Int, paper: Int): IntArray {
        val px = IntArray(w * h) { paper }
        for (line in 0 until 4) fill(px, w, 60, 40 + line * 30, 400, 8, gray(40))
        return px
    }

    private fun fill(px: IntArray, w: Int, x: Int, y: Int, fw: Int, fh: Int, color: Int) {
        for (yy in y until y + fh) for (xx in x until x + fw) px[yy * w + xx] = color
    }

    private fun save(pixels: IntArray, w: Int, h: Int, name: String) {
        val img = BufferedImage(w, h, BufferedImage.TYPE_INT_RGB)
        img.setRGB(0, 0, w, h, pixels, 0, w)
        File("build/test-output").mkdirs()
        ImageIO.write(img, "png", File("build/test-output/$name.png"))
    }

    /** What the app does for Magic: remove shadows first, then the Magic look. Saves before/after PNGs. */
    private fun magic(before: IntArray, w: Int, h: Int, name: String, saveImages: Boolean = true): IntArray {
        val pixels = before.copyOf()
        ShadowRemover.clean(pixels, w, h, blackAndWhite = false)
        val cleaned = pixels.copyOf()
        MagicFilter.apply(pixels, w, h)
        if (saveImages) {
            save(before, w, h, "magic-$name-before")
            save(pixels, w, h, "magic-$name-after")
        }
        return pixels.also { cleanedByName[name] = cleaned }
    }

    private val cleanedByName = HashMap<String, IntArray>()

    @Test
    fun lightPaperBecomesWhite() {
        val w = 600
        val h = 800
        // Paper that is a little dim and uneven (225..240), like an indoor photo.
        val before = IntArray(w * h) { i -> gray(225 + 15 * (i % w) / w) }
        for (line in 0 until 4) fill(before, w, 60, 40 + line * 30, 400, 8, gray(40))
        val after = magic(before, w, h, "paper")
        val samples = listOf(30 to 300, 300 to 300, 570 to 300, 30 to 700, 570 to 700, 300 to 780)
        val values = samples.map { (x, y) -> minOf(red(after[y * w + x]), green(after[y * w + x]), blue(after[y * w + x])) }
        assertTrue("paper not white: $values", values.all { it >= 252 })
    }

    @Test
    fun ruledLinesGetDarker() {
        val w = 600
        val h = 800
        val before = page(w, h, gray(240))
        fill(before, w, 50, 400, 500, 2, gray(200)) // a faint 2 px ruled line
        val after = magic(before, w, h, "ruled")
        val cleaned = cleanedByName.getValue("ruled")
        val shadowRemoved = lum(cleaned[400 * w + 300])
        val result = lum(after[400 * w + 300])
        assertTrue("line not darker: $shadowRemoved -> $result", result < shadowRemoved)
        assertTrue("line still too light: $result", result <= 170)
        assertTrue("line crushed: $result", result >= 60)
    }

    @Test
    fun blueInkStaysBlueAndNotCrushed() {
        val w = 600
        val h = 800
        val before = page(w, h, gray(240))
        fill(before, w, 100, 400, 300, 6, rgb(40, 50, 120))
        val after = magic(before, w, h, "blue")
        val p = after[403 * w + 250]
        assertTrue("not blue enough: ${red(p)},${green(p)},${blue(p)}", blue(p) > red(p) + 40)
        assertTrue("blue ink crushed to black: ${lum(p)}", lum(p) >= 25)
    }

    @Test
    fun redPenStaysRedAndSolid() {
        val w = 1000
        val h = 1000
        val before = page(w, h, gray(240))
        // 6 px core with a softer 1 px anti-aliased edge on each side, like a real pen stroke.
        fill(before, w, 100, 500, 300, 8, rgb(220, 135, 135))
        fill(before, w, 100, 501, 300, 6, rgb(200, 30, 30))
        val after = magic(before, w, h, "red")
        val core = after[504 * w + 250]
        val edge = after[500 * w + 250]
        assertTrue("red too weak: ${red(core)}", red(core) >= 170)
        assertTrue("not solid: ${green(core)},${blue(core)}", green(core) <= 70 && blue(core) <= 70)
        assertTrue("core lighter than edge: ${lum(core)} vs ${lum(edge)}", lum(core) <= lum(edge))
    }

    @Test
    fun isolatedSpeckRemoved() {
        val w = 600
        val h = 800
        val before = page(w, h, gray(240))
        fill(before, w, 300, 500, 2, 2, gray(80)) // 40+ px from any text
        val after = magic(before, w, h, "speck")
        for (y in 500..501) for (x in 300..301) {
            assertTrue("speck survived at $x,$y: ${lum(after[y * w + x])}", lum(after[y * w + x]) >= 250)
        }
    }

    @Test
    fun dotNextToTextIsKept() {
        val w = 1000
        val h = 1000 // big enough that a 3x3 dot is under the speck area limit, so only distance can save it
        val before = page(w, h, gray(240))
        fill(before, w, 100, 500, 4, 20, gray(40)) // a text stroke
        fill(before, w, 107, 508, 3, 3, gray(40)) // dot 3 px to its right
        fill(before, w, 600, 700, 3, 3, gray(40)) // same dot far from everything: control
        val after = magic(before, w, h, "dot")
        val near = lum(after[509 * w + 108])
        val far = lum(after[701 * w + 601])
        assertTrue("dot next to text was removed: $near", near <= 120)
        assertTrue("control dot should be removed as a speck: $far", far >= 250)
    }

    @Test
    fun dotNextToTextIsKeptOnHighQualityPage() {
        val w = 2250
        val h = 3000 // the 3000 px render of High quality: the "other ink nearby" distance must scale with it
        val before = page(w, h, gray(240))
        fill(before, w, 1000, 1500, 8, 24, gray(40)) // a text stroke
        fill(before, w, 1020, 1520, 6, 6, gray(40)) // 6x6 dot 12 px to its right (a full stop after a word)
        fill(before, w, 1800, 2400, 6, 6, gray(40)) // same dot far from everything: control
        val after = magic(before, w, h, "dot3000")
        val near = lum(after[1523 * w + 1023])
        val far = lum(after[2403 * w + 1803])
        assertTrue("full stop next to text was removed at 3000 px: $near", near <= 120)
        assertTrue("control dot should be removed as a speck: $far", far >= 250)
    }

    @Test
    fun smallGlyphIsNotRemoved() {
        val w = 1000
        val h = 1000
        val before = page(w, h, gray(240))
        // A lone letter-sized mark (like an "l" with a foot): about 30 px area, far from other ink.
        fill(before, w, 600, 700, 3, 10, gray(40))
        fill(before, w, 603, 707, 3, 3, gray(40))
        val after = magic(before, w, h, "glyph")
        assertTrue("glyph stem removed: ${lum(after[704 * w + 601])}", lum(after[704 * w + 601]) <= 120)
        assertTrue("glyph foot removed: ${lum(after[708 * w + 604])}", lum(after[708 * w + 604]) <= 120)
    }

    @Test
    fun highlighterKeepsItsColor() {
        val w = 1000 // large page, so the lighting estimate sees the thin band as a mark and not as paper
        val h = 1000
        val yellow = rgb(250, 240, 120)
        val before = IntArray(w * h) { gray(255) }
        fill(before, w, 100, 500, 300, 8, yellow)
        val after = magic(before, w, h, "highlighter")
        val p = after[504 * w + 250]
        assertTrue("highlighter bleached: ${red(p)},${green(p)},${blue(p)}", blue(p) <= 160)
        assertEquals("highlighter changed", yellow, p)
    }

    @Test
    fun tinyAndUniformImagesDoNotCrash() {
        for ((w, h, v) in listOf(Triple(1, 1, 200), Triple(2, 2, 255), Triple(50, 50, 0))) {
            val px = IntArray(w * h) { gray(v) }
            ShadowRemover.clean(px, w, h, blackAndWhite = false)
            MagicFilter.apply(px, w, h)
            assertTrue("alpha lost for ${w}x$h", px.all { (it ushr 24) == 0xFF })
            if (v == 255) assertTrue("white did not stay white", px.all { it == gray(255) })
        }
        MagicFilter.apply(IntArray(0), 0, 0) // empty input
    }

    @Test
    fun largePageFinishesQuickly() {
        val w = 3000
        val h = 2250
        // Text-like bars, a few coloured marks and many small dots so the speck search has work to do.
        val px = IntArray(w * h) { gray(235) }
        for (line in 0 until 60) fill(px, w, 150, 100 + line * 34, 2700, 7, gray(50))
        for (i in 0 until 3000) fill(px, w, 20 + (i * 97) % 2900, 10 + (i * 53) % 2200, 2, 2, gray(90))
        fill(px, w, 300, 2150, 1500, 20, rgb(250, 240, 120))
        ShadowRemover.clean(px, w, h, blackAndWhite = false)
        val start = System.nanoTime()
        MagicFilter.apply(px, w, h)
        val ms = (System.nanoTime() - start) / 1_000_000
        println("MagicFilter 3000x2250: $ms ms")
        assertTrue("too slow: $ms ms", ms < 3000)
    }

    @Test
    fun matchesPythonPrototypeOnRealPage() {
        val input = File("../../samples/page2_b.png")
        val expected = File("../../samples/out/page2_magic.png")
        assumeTrue("sample images not present", input.exists() && expected.exists())
        val src = ImageIO.read(input)
        val ref = ImageIO.read(expected)
        val w = src.width
        val h = src.height
        assertEquals(w, ref.width)
        assertEquals(h, ref.height)

        val pixels = src.getRGB(0, 0, w, h, null, 0, w)
        ShadowRemover.clean(pixels, w, h, blackAndWhite = false)
        MagicFilter.apply(pixels, w, h)
        save(pixels, w, h, "page2_magic_kotlin")

        val reference = ref.getRGB(0, 0, w, h, null, 0, w)
        var total = 0L
        var maxDiff = 0
        for (i in pixels.indices) {
            val dr = Math.abs(red(pixels[i]) - red(reference[i]))
            val dg = Math.abs(green(pixels[i]) - green(reference[i]))
            val db = Math.abs(blue(pixels[i]) - blue(reference[i]))
            total += dr + dg + db
            maxDiff = maxOf(maxDiff, dr, dg, db)
        }
        val mean = total / (3.0 * pixels.size)
        println("Parity with Python prototype: mean abs difference $mean levels, max $maxDiff")
        assertTrue("differs from prototype by $mean levels", mean < 0.05)
        assertTrue("a channel differs from the prototype by $maxDiff levels", maxDiff <= 1)
    }
}
