package com.personal.scanpdf

import android.content.ContentResolver
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import java.io.ByteArrayOutputStream
import java.io.OutputStream
import kotlin.math.min

/** Page image size (longest side, in pixels) and JPEG quality (0-100) in exported PDFs. */
enum class PdfQuality(val label: String, val description: String, val maxSide: Int, val jpegQuality: Int) {
    SMALL("Small", "Smaller files, good for WhatsApp and email", 1200, 70),
    NORMAL("Normal", "Balanced size and sharpness", 1600, 80),
    // Capped at 3000 px so very large photos can't run the phone out of memory.
    HIGH("High", "Full resolution, best for fine print", 3000, 90),
}

/** Turns a list of images into a PDF, one image per page. Runs fully on the device. */
object PdfMaker {
    // A4 size in PDF points (1 point = 1/72 inch).
    private const val A4_SHORT = 595f
    private const val A4_LONG = 842f
    private const val MARGIN = 18f

    // Image size used for the editor preview.
    const val MAX_IMAGE_SIDE = 1600

    /** Loads an image, shrinking it so its longest side is at most [maxSide] pixels. */
    fun loadImage(resolver: ContentResolver, uri: Uri, maxSide: Int): Bitmap {
        val source = ImageDecoder.createSource(resolver, uri)
        // ImageDecoder also applies the photo's rotation (EXIF), so pages aren't sideways.
        return ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
            // Software bitmaps, so they can be edited and compressed (GPU bitmaps can't).
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            val w = info.size.width
            val h = info.size.height
            val scale = maxSide.toFloat() / maxOf(w, h)
            if (scale < 1f) {
                decoder.setTargetSize((w * scale).toInt().coerceAtLeast(1), (h * scale).toInt().coerceAtLeast(1))
            }
        }
    }

    /**
     * Writes a PDF with [pageCount] pages to [output], each page on A4 (landscape for wide images).
     * [loadPage] supplies each page's image. The caller opens and closes the stream.
     */
    fun createPdf(pageCount: Int, jpegQuality: Int, output: OutputStream, loadPage: (Int) -> Bitmap) {
        val pdf = JpegPdfWriter(output)
        val jpeg = ByteArrayOutputStream()
        for (index in 0 until pageCount) {
            val bitmap = loadPage(index)
            jpeg.reset()
            bitmap.compress(Bitmap.CompressFormat.JPEG, jpegQuality, jpeg)
            val w = bitmap.width
            val h = bitmap.height
            bitmap.recycle()

            val landscape = w > h
            val pageW = if (landscape) A4_LONG else A4_SHORT
            val pageH = if (landscape) A4_SHORT else A4_LONG
            // Fit inside the margins, keeping the shape, centered.
            val scale = min((pageW - 2 * MARGIN) / w, (pageH - 2 * MARGIN) / h)
            val drawW = w * scale
            val drawH = h * scale
            pdf.addPage(
                jpeg.toByteArray(), w, h,
                pageW, pageH,
                x = (pageW - drawW) / 2, y = (pageH - drawH) / 2, drawWidth = drawW, drawHeight = drawH,
            )
        }
        pdf.finish()
    }
}
