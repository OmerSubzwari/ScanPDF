package com.personal.scanpdf

import java.io.OutputStream

/**
 * Writes a PDF where each page is one JPEG image.
 *
 * Android's built-in PdfDocument stores images losslessly (like PNG), which makes scanned pages
 * large. Embedding the JPEG bytes directly (PDF's "DCTDecode" filter) makes files several times smaller.
 * Pages are written one at a time, so only one page needs to be in memory.
 */
class JpegPdfWriter(output: OutputStream) {
    private val out = CountingStream(output)
    private val offsets = mutableMapOf<Int, Long>() // object number -> byte position, for the index at the end
    private val pageRefs = mutableListOf<Int>()
    private var nextObject = 3 // 1 = catalog, 2 = page list (written last)

    init {
        // The second line has bytes above 127 so tools treat the file as binary.
        out.write("%PDF-1.4\n%âãÏÓ\n".toByteArray(Charsets.ISO_8859_1))
        writeObject(1, "<< /Type /Catalog /Pages 2 0 R >>")
    }

    /**
     * Adds a page of size [pageWidth] x [pageHeight] points (1/72 inch) with the JPEG drawn
     * at [x], [y] (from the bottom-left corner) and scaled to [drawWidth] x [drawHeight].
     */
    fun addPage(
        jpeg: ByteArray, imageWidth: Int, imageHeight: Int,
        pageWidth: Float, pageHeight: Float,
        x: Float, y: Float, drawWidth: Float, drawHeight: Float,
    ) {
        val image = nextObject++
        val content = nextObject++
        val page = nextObject++

        offsets[image] = out.count
        out.write(
            ("$image 0 obj\n<< /Type /XObject /Subtype /Image /Width $imageWidth /Height $imageHeight " +
                "/ColorSpace /DeviceRGB /BitsPerComponent 8 /Filter /DCTDecode /Length ${jpeg.size} >>\nstream\n")
                .toByteArray(Charsets.ISO_8859_1)
        )
        out.write(jpeg)
        out.write("\nendstream\nendobj\n".toByteArray(Charsets.ISO_8859_1))

        // Draw the image: scale the 1x1 image space to the draw size, move it into place.
        val draw = "q ${n(drawWidth)} 0 0 ${n(drawHeight)} ${n(x)} ${n(y)} cm /Im0 Do Q"
        writeObject(content, "<< /Length ${draw.length} >>\nstream\n$draw\nendstream")

        writeObject(
            page,
            "<< /Type /Page /Parent 2 0 R /MediaBox [0 0 ${n(pageWidth)} ${n(pageHeight)}] " +
                "/Resources << /XObject << /Im0 $image 0 R >> >> /Contents $content 0 R >>"
        )
        pageRefs += page
    }

    /** Writes the page list and the file index. Call once after the last page. */
    fun finish() {
        writeObject(2, "<< /Type /Pages /Kids [${pageRefs.joinToString(" ") { "$it 0 R" }}] /Count ${pageRefs.size} >>")

        // Cross-reference table: where each object starts, so PDF readers can jump to it.
        val xrefStart = out.count
        val size = nextObject
        val xref = StringBuilder("xref\n0 $size\n0000000000 65535 f\r\n")
        // Locale.US: some phone languages would otherwise print non-ASCII digits, breaking the file.
        for (i in 1 until size) xref.append(String.format(java.util.Locale.US, "%010d 00000 n\r\n", offsets.getValue(i)))
        xref.append("trailer\n<< /Size $size /Root 1 0 R >>\nstartxref\n$xrefStart\n%%EOF\n")
        out.write(xref.toString().toByteArray(Charsets.ISO_8859_1))
        out.flush()
    }

    private fun writeObject(number: Int, body: String) {
        offsets[number] = out.count
        out.write("$number 0 obj\n$body\nendobj\n".toByteArray(Charsets.ISO_8859_1))
    }

    /** Numbers in PDF syntax: plain decimals, at most 2 decimal places. */
    private fun n(v: Float): String = "%.2f".format(java.util.Locale.US, v).trimEnd('0').trimEnd('.')

    /** Passes bytes through and counts them, for the object positions. */
    private class CountingStream(private val target: OutputStream) : OutputStream() {
        var count = 0L
            private set

        override fun write(b: Int) {
            target.write(b)
            count++
        }

        override fun write(b: ByteArray, off: Int, len: Int) {
            target.write(b, off, len)
            count += len
        }

        override fun flush() = target.flush()
    }
}
