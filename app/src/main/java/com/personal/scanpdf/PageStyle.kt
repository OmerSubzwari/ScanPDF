package com.personal.scanpdf

/** The look of a page (filter and sliders), separate from its geometry (rotation and crop). */
data class PageStyle(
    val filter: PageFilter = PageFilter.ORIGINAL,
    val brightness: Float = 0f,
    val contrast: Float = 1f,
)

fun PageEdits.style() = PageStyle(filter, brightness, contrast)

/** Swaps the look but keeps this page's own rotation and crop. */
fun PageEdits.withStyle(style: PageStyle) =
    copy(filter = style.filter, brightness = style.brightness, contrast = style.contrast)

/** Pure rules for sharing one style across a document's pages. */
object DocumentStyles {
    /** Styles every page and remembers the style for pages added later. Rotation and crop stay per page. */
    fun applyToAll(doc: ScanDocument, style: PageStyle): ScanDocument =
        doc.copy(
            pages = doc.pages.map { it.copy(edits = it.edits.withStyle(style)) },
            newPageStyle = style,
        )

    /**
     * "Apply to all pages" from one page's editor: first saves that page's edits (its crop and
     * rotation too), then styles every page from them.
     */
    fun applyFromPage(doc: ScanDocument, file: String, edits: PageEdits): ScanDocument =
        applyToAll(
            doc.copy(pages = doc.pages.map { if (it.file == file) it.copy(edits = edits) else it }),
            edits.style(),
        )

    /**
     * Undo for [applyToAll]. Matches pages by file name, so pages added since stay as they are
     * and pages removed since are not brought back. A page is only reverted if its edits still
     * equal [appliedEdits] (what the apply wrote); a page changed since is left alone. The
     * document style goes back only if it is still [appliedStyle].
     */
    fun restore(
        doc: ScanDocument,
        previousEdits: Map<String, PageEdits>,
        previousStyle: PageStyle?,
        appliedEdits: Map<String, PageEdits>,
        appliedStyle: PageStyle?,
    ): ScanDocument =
        doc.copy(
            pages = doc.pages.map { page ->
                val previous = previousEdits[page.file]
                if (previous != null && page.edits == appliedEdits[page.file]) page.copy(edits = previous) else page
            },
            newPageStyle = if (doc.newPageStyle == appliedStyle) previousStyle else doc.newPageStyle,
        )

    /** A new page gets the document's own style (never the Settings default, which only applies at document creation). */
    fun newPage(doc: ScanDocument, file: String): Page =
        Page(file, PageEdits().withStyle(doc.newPageStyle ?: PageStyle()))

    /** A retaken page keeps the old page's look, but the new photo needs fresh rotation and crop. */
    fun retake(old: Page, newFile: String): Page =
        Page(newFile, PageEdits().withStyle(old.edits.style()))
}
