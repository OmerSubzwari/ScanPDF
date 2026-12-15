package com.personal.scanpdf

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.awt.Color
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.io.File
import javax.imageio.ImageIO

class JpegPdfWriterTest {

    private fun jpeg(width: Int, height: Int): ByteArray {
        val img = BufferedImage(width, height, BufferedImage.TYPE_INT_RGB)
        val g = img.createGraphics()
        g.color = Color.WHITE
        g.fillRect(0, 0, width, height)
        g.color = Color.DARK_GRAY
        for (y in 40 until height - 40 step 30) g.fillRect(40, y, width - 80, 8) // "text lines"
        g.dispose()
        return ByteArrayOutputStream().also { ImageIO.write(img, "jpg", it) }.toByteArray()
    }

    @Test
    fun writesValidPdfWithOneObjectPerOffset() {
        val bytes = ByteArrayOutputStream().also { out ->
            val pdf = JpegPdfWriter(out)
            pdf.addPage(jpeg(600, 800), 600, 800, 595f, 842f, 18f, 36.5f, 559f, 745.33f)
            pdf.addPage(jpeg(800, 600), 800, 600, 842f, 595f, 18f, 18f, 806f, 559f)
            pdf.finish()
        }.toByteArray()

        val text = String(bytes, Charsets.ISO_8859_1)
        assertTrue(text.startsWith("%PDF-1.4"))
        assertTrue(text.trimEnd().endsWith("%%EOF"))

        // Every offset in the cross-reference table must point exactly at "<n> 0 obj".
        val xrefAt = text.substringAfterLast("startxref\n").substringBefore("\n").trim().toInt()
        val entries = text.substring(xrefAt).lines().drop(3).takeWhile { it.endsWith(" n\r") || it.endsWith(" n") }
        assertEquals(8, entries.size) // catalog, page list, and 3 objects per page
        entries.forEachIndexed { i, line ->
            val offset = line.substring(0, 10).toInt()
            assertTrue("object ${i + 1}", text.startsWith("${i + 1} 0 obj", offset))
        }

        // Saved for checking with an independent PDF reader.
        File("build/test-output").mkdirs()
        File("build/test-output/sample.pdf").writeBytes(bytes)
    }
}
