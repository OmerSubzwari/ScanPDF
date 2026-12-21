package com.personal.scanpdf

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PageStyleTest {
    private val crop = listOf(Offset(0.1f, 0.1f), Offset(0.9f, 0.1f), Offset(0.9f, 0.9f), Offset(0.1f, 0.9f))

    private val p1 = Page("p1.jpg", PageEdits(rotation = 90, crop = crop, filter = PageFilter.GRAYSCALE, brightness = 0.1f, contrast = 1.3f))
    private val p2 = Page("p2.jpg", PageEdits(rotation = 180, filter = PageFilter.BLACK_WHITE))
    private val p3 = Page("p3.jpg", PageEdits(rotation = 270, crop = crop))

    private fun doc(pages: List<Page>, style: PageStyle? = null) =
        ScanDocument("id", "Doc", pages, 1L, 2L, style)

    @Test
    fun applyToAllSetsStyleOnEveryPageAndKeepsGeometry() {
        val style = PageStyle(PageFilter.MAGIC, 0.2f, 1.1f)
        val result = DocumentStyles.applyToAll(doc(listOf(p1, p2, p3)), style)
        val before = listOf(p1, p2, p3)
        result.pages.forEachIndexed { i, page ->
            assertEquals(style, page.edits.style())
            assertEquals(before[i].edits.rotation, page.edits.rotation)
            assertEquals(before[i].edits.crop, page.edits.crop)
            assertEquals(before[i].file, page.file)
        }
        assertEquals(style, result.newPageStyle)
    }

    @Test
    fun restoreUndoesApplyToAll() {
        for (previous in listOf(null, PageStyle(PageFilter.ENHANCED, 0f, 1.2f))) {
            val original = doc(listOf(p1, p2, p3), previous)
            val applied = DocumentStyles.applyToAll(original, PageStyle(PageFilter.MAGIC))
            val restored = DocumentStyles.restore(
                applied, original.pages.associate { it.file to it.edits }, original.newPageStyle,
                applied.pages.associate { it.file to it.edits }, applied.newPageStyle,
            )
            assertEquals(original.pages, restored.pages)
            assertEquals(previous, restored.newPageStyle)
        }
    }

    private fun editsOf(d: ScanDocument) = d.pages.associate { it.file to it.edits }

    @Test
    fun restoreSkipsPagesEditedAfterApply() {
        val original = doc(listOf(p1, p2, p3))
        val applied = DocumentStyles.applyToAll(original, PageStyle(PageFilter.MAGIC))
        val newCrop = crop.map { Offset(it.x * 0.5f, it.y * 0.5f) }
        val edited = applied.copy(pages = applied.pages.map {
            if (it.file == "p2.jpg") it.copy(edits = it.edits.copy(crop = newCrop)) else it
        })
        val restored = DocumentStyles.restore(edited, editsOf(original), null, editsOf(applied), applied.newPageStyle)
        assertEquals(newCrop, restored.pages[1].edits.crop)
        assertEquals(PageFilter.MAGIC, restored.pages[1].edits.filter)
        assertEquals(p1, restored.pages[0])
        assertEquals(p3, restored.pages[2])
    }

    @Test
    fun restoreKeepsNewerDocumentStyle() {
        val original = doc(listOf(p1, p2, p3))
        val a = DocumentStyles.applyToAll(original, PageStyle(PageFilter.MAGIC))
        val b = DocumentStyles.applyToAll(a, PageStyle(PageFilter.GRAYSCALE))
        val restored = DocumentStyles.restore(b, editsOf(original), null, editsOf(a), a.newPageStyle)
        assertEquals(PageStyle(PageFilter.GRAYSCALE), restored.newPageStyle)
        // B's pages differ from what A wrote, so they are left as B made them.
        assertEquals(b.pages, restored.pages)
    }

    @Test
    fun undoAlsoRevertsEditedPagesOwnCropAndRotation() {
        val original = doc(listOf(p1, p2, p3))
        val edits = PageEdits(rotation = 90, crop = crop, filter = PageFilter.MAGIC, brightness = 0.2f, contrast = 1.1f)
        val applied = DocumentStyles.applyFromPage(original, "p2.jpg", edits)
        assertEquals(edits, applied.pages[1].edits) // its own crop and rotation are kept
        assertEquals(PageStyle(PageFilter.MAGIC, 0.2f, 1.1f), applied.pages[0].edits.style())
        assertEquals(p1.edits.rotation, applied.pages[0].edits.rotation)
        val restored = DocumentStyles.restore(applied, editsOf(original), null, editsOf(applied), applied.newPageStyle)
        assertEquals(original.pages, restored.pages)
        assertEquals(180, restored.pages[1].edits.rotation)
        assertNull(restored.pages[1].edits.crop)
    }

    @Test
    fun restoreIgnoresPagesAddedOrRemovedSince() {
        val original = doc(listOf(p1, p2, p3))
        val saved = original.pages.associate { it.file to it.edits }
        val applied = DocumentStyles.applyToAll(original, PageStyle(PageFilter.MAGIC))
        val pageX = Page("x.jpg", PageEdits(rotation = 90))
        val changed = applied.copy(pages = listOf(applied.pages[0], applied.pages[2], pageX))
        val restored = DocumentStyles.restore(changed, saved, null, editsOf(applied), applied.newPageStyle)
        assertEquals(listOf(p1, p3, pageX), restored.pages)
    }

    @Test
    fun newPageForDocumentWithoutStyleIsOriginal() {
        assertEquals(Page("n.jpg", PageEdits()), DocumentStyles.newPage(doc(listOf(p1)), "n.jpg"))
    }

    @Test
    fun newPageUsesDocumentStyleNotSettings() {
        val style = PageStyle(PageFilter.MAGIC, 0.1f, 1.2f)
        val page = DocumentStyles.newPage(doc(listOf(p1), style), "n.jpg")
        assertEquals(style, page.edits.style())
        assertEquals(0, page.edits.rotation)
        assertNull(page.edits.crop)
    }

    @Test
    fun retakeKeepsOldPagesStyleButResetsGeometry() {
        val old = Page("old.jpg", PageEdits(rotation = 90, crop = crop, filter = PageFilter.MAGIC, brightness = 0.1f, contrast = 1.2f))
        val page = DocumentStyles.retake(old, "new.jpg")
        assertEquals("new.jpg", page.file)
        assertEquals(PageStyle(PageFilter.MAGIC, 0.1f, 1.2f), page.edits.style())
        assertEquals(0, page.edits.rotation)
        assertNull(page.edits.crop)
    }
    @Test
    fun applyToAllKeepsEachPagesMarkup() {
        val m1 = listOf<MarkupItem>(Cover(Rect(0.1f, 0.1f, 0.4f, 0.2f), white = false))
        val m2 = listOf<MarkupItem>(Label("Hi", Offset(0.5f, 0.5f), Markup.RED, 0.03f, 0))
        val a = p1.copy(edits = p1.edits.copy(markup = m1))
        val b = p2.copy(edits = p2.edits.copy(markup = m2))
        val result = DocumentStyles.applyToAll(doc(listOf(a, b)), PageStyle(PageFilter.MAGIC, 0f, 1f))
        assertEquals(m1, result.pages[0].edits.markup)
        assertEquals(m2, result.pages[1].edits.markup)
    }

    @Test
    fun retakeDropsMarkup() {
        val old = p1.copy(edits = p1.edits.copy(markup = listOf(Cover(Rect(0.1f, 0.1f, 0.4f, 0.2f), white = true))))
        assertEquals(emptyList<MarkupItem>(), DocumentStyles.retake(old, "new.img").edits.markup)
    }
}
