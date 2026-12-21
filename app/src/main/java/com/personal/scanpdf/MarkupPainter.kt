package com.personal.scanpdf

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import kotlin.math.max

/**
 * Draws markup with plain android.graphics. The editor overlay and the export both use this,
 * so what the user sees is exactly what gets shared.
 */
object MarkupPainter {
    // LINEAR_TEXT_FLAG: text width scales exactly with size, so the small editor preview and the
    // much larger export put text in the same place.
    private const val TEXT_FLAGS = Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG or Paint.LINEAR_TEXT_FLAG

    /**
     * Draws [items] in order onto a [w]×[h] page that starts at the canvas origin.
     * Paints are made per call: thumbnails and export render on different threads at the same time.
     */
    fun draw(canvas: Canvas, items: List<MarkupItem>, w: Float, h: Float) {
        // Solid edges with no anti-aliasing, so a cover hides every pixel inside it.
        val coverPaint = Paint().apply { style = Paint.Style.FILL; isAntiAlias = false }
        val inkPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        val textPaint = Paint(TEXT_FLAGS)
        val long = max(w, h)
        for (item in items) {
            when (item) {
                is Cover -> {
                    coverPaint.color = if (item.white) Markup.COVER_WHITE else Markup.COVER_BLACK
                    canvas.drawRect(item.rect.left * w, item.rect.top * h, item.rect.right * w, item.rect.bottom * h, coverPaint)
                }
                is Ink -> {
                    inkPaint.color = item.color
                    inkPaint.strokeWidth = item.width * long
                    val first = item.points.firstOrNull() ?: continue
                    if (item.points.size == 1) {
                        // A tap with the pen leaves a dot.
                        inkPaint.style = Paint.Style.FILL
                        canvas.drawCircle(first.x * w, first.y * h, inkPaint.strokeWidth / 2f, inkPaint)
                        inkPaint.style = Paint.Style.STROKE
                    } else {
                        val path = Path().apply {
                            moveTo(first.x * w, first.y * h)
                            for (k in 1 until item.points.size) lineTo(item.points[k].x * w, item.points[k].y * h)
                        }
                        canvas.drawPath(path, inkPaint)
                    }
                }
                is Label -> {
                    textPaint.color = item.color
                    textPaint.textSize = Markup.textPx(item, w, h)
                    val ax = item.at.x * w
                    val ay = item.at.y * h
                    val saved = canvas.save()
                    canvas.rotate(item.angle.toFloat(), ax, ay)
                    // ascent is negative: this puts the top of the text at the anchor, matching Markup.labelBounds.
                    canvas.drawText(item.text, ax, ay - textPaint.ascent(), textPaint)
                    canvas.restoreToCount(saved)
                }
            }
        }
    }

    /** Text width in px at [textPx], with the same paint settings as [draw]. */
    fun measure(text: String, textPx: Float): Float {
        return Paint(TEXT_FLAGS).apply { textSize = textPx }.measureText(text)
    }
}
