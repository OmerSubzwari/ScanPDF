package com.personal.scanpdf

import androidx.compose.ui.geometry.Offset
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CropCheckTest {
    @Test
    fun fullPageAndTiltedQuadAreValid() {
        assertTrue(PageRenderer.isValidCrop(PageRenderer.FULL_CROP))
        assertTrue(PageRenderer.isValidCrop(listOf(Offset(0.1f, 0.05f), Offset(0.9f, 0.15f), Offset(0.85f, 0.95f), Offset(0.05f, 0.9f))))
    }

    @Test
    fun foldedQuadIsRejected() {
        // Top-left dragged past the bottom-right corner: the shape folds over itself.
        assertFalse(PageRenderer.isValidCrop(listOf(Offset(0.95f, 0.95f), Offset(1f, 0f), Offset(0.6f, 0.6f), Offset(0f, 1f))))
        // Top corners swapped: crossed "bow tie" shape.
        assertFalse(PageRenderer.isValidCrop(listOf(Offset(1f, 0f), Offset(0f, 0f), Offset(1f, 1f), Offset(0f, 1f))))
    }

    @Test
    fun concaveAndTinyQuadsAreRejected() {
        // Bottom-right pushed inward past the diagonal: a dent instead of a corner.
        assertFalse(PageRenderer.isValidCrop(listOf(Offset(0f, 0f), Offset(1f, 0f), Offset(0.3f, 0.3f), Offset(0f, 1f))))
        // Valid shape but only ~1% of the image.
        assertFalse(PageRenderer.isValidCrop(listOf(Offset(0.5f, 0.5f), Offset(0.6f, 0.5f), Offset(0.6f, 0.6f), Offset(0.5f, 0.6f))))
    }
}
