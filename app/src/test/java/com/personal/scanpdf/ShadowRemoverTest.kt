package com.personal.scanpdf

import org.junit.Assert.assertTrue
import org.junit.Test
import java.awt.image.BufferedImage
import java.io.File
import javax.imageio.ImageIO
import kotlin.math.abs
import kotlin.math.exp

class ShadowRemoverTest {
    private val w = 600
    private val h = 800

    private fun isText(x: Int, y: Int) = x in 60..540 && (y - 80) % 40 in 0..7 && y in 80..720

    /** White paper with dark text lines, a shadow growing toward the right, and a fold crease in the middle. */
    private fun shadowedPage(): IntArray = IntArray(w * h) { i ->
        val x = i % w
        val y = i / w
        val ink = if (isText(x, y)) 40 else 235
        val shadow = 1.0 - 0.6 * x / w // right side gets 40% of the light
        // Fold shadow down the middle: ~50 px wide (6% of the page), 45% darker at its center.
        val crease = 1.0 - 0.45 * exp(-((x - 300) * (x - 300)) / 800.0)
        val v = (ink * shadow * crease).toInt().coerceIn(0, 255)
        (0xFF shl 24) or (v shl 16) or (v shl 8) or v
    }

    private fun gray(p: Int) = p and 0xFF

    private fun save(pixels: IntArray, name: String) {
        val img = BufferedImage(w, h, BufferedImage.TYPE_INT_RGB)
        img.setRGB(0, 0, w, h, pixels, 0, w)
        File("build/test-output").mkdirs()
        ImageIO.write(img, "png", File("build/test-output/$name.png"))
    }

    @Test
    fun shadowsAndCreaseBecomeEvenWhitePaper() {
        val before = shadowedPage()
        save(before, "shadow-before")
        val pixels = before.copyOf()
        ShadowRemover.clean(pixels, w, h, blackAndWhite = false)
        save(pixels, "shadow-after")

        // Paper in bright, shadowed and creased spots should all end up nearly the same (and light).
        val paperSamples = listOf(30 to 30, 570 to 30, 300 to 30, 570 to 770, 300 to 775, 30 to 770)
        val paper = paperSamples.map { (x, y) -> gray(pixels[y * w + x]) }
        assertTrue("paper too dark: $paper", paper.all { it >= 225 })
        assertTrue("paper uneven: $paper", paper.max() - paper.min() <= 20)

        // Text must stay dark everywhere, including in the shadow.
        val text = listOf(100 to 82, 520 to 82, 300 to 402).map { (x, y) -> gray(pixels[y * w + x]) }
        assertTrue("text too light: $text", text.all { it <= 110 })
    }

    @Test
    fun blackAndWhiteGivesCleanBlackOnWhite() {
        val pixels = shadowedPage()
        ShadowRemover.clean(pixels, w, h, blackAndWhite = true)
        save(pixels, "shadow-bw")

        // Previously the shadowed right side turned black; now paper should be pure white everywhere.
        var darkPaper = 0
        for (y in 0 until h) for (x in 0 until w) {
            if (!isText(x, y) && abs(x - 300) > 0 && gray(pixels[y * w + x]) < 200) darkPaper++
        }
        assertTrue("dark specks on paper: $darkPaper", darkPaper < w * h / 200) // under 0.5%
        assertTrue(gray(pixels[82 * w + 520]) < 60) // shadowed text is black
    }
}
