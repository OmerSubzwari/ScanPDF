# Changelog

## v1.5 (2026-12-21)

### New
- **Markup tab** in the page editor, with three tools:
  - **Cover:** drag to draw a black or white box over anything you want to hide. In the exported or shared PDF the box is part of the page picture, so it can't be removed.
  - **Pen:** draw freehand in black, blue, red or green, with adjustable thickness. Tap a line to delete it.
  - **Text:** tap the page and type. Choose a colour and size, and drag the text to move it. Text always stays on the page.
- Tap a cover or text to select it: move it, resize it (covers) or delete it. Undo and redo work for all markup.
- Markup shows on thumbnails, export and share. The original scan is never changed, so markup can be edited or removed later.
- Rotate 90° turns the markup with the page. Changing the crop of a page with markup asks first, because it removes the markup.

### Developer
- New files: `Markup.kt` (model, rotation, hit-testing, undo history), `MarkupJson.kt` (an optional `"markup"` array per page in `doc.json`, so old documents still open), `MarkupPainter.kt` (one painter for the editor and the export) and `MarkupEditor.kt` (the tab).
- New tests: `MarkupTest`, `MarkupJsonTest`, `MarkupEditorStateTest`, plus two `PageStyleTest` cases. The test-only `org.json` dependency isn't shipped in the APK.

## v1.4 (2026-12-15)

First public release of the source code.

### Changed
- Removed the hidden Teto mode from Settings.

## v1.3 (2026-12-10)

### New
- **Apply to all pages:** in the page editor, the Adjust tab has an "Apply to all pages" button. It gives every page in the document the filter, brightness and contrast you picked. Each page keeps its own crop and rotation. A message at the bottom has an Undo.
- **New pages follow the document:** after you apply a style, pages you scan or import later start with the same filter, brightness and contrast. Retaking a page keeps that page's style.
- **Default filter:** Settings has a new "Default filter". New documents start with it. Documents you already have don't change.
- **Side crop handles:** drag the middle of a crop edge to move the whole edge. Corners still work as before.

### Developer
- `PageStyle.kt` and `PageStyleTest` (pure logic for the above). `doc.json` gets three optional keys, so old documents still open.

## v1.2 (2026-12-10)

### New
- **Magic filter:** a new filter, next to Enhanced, that makes a page look like a CamScanner scan: clean white paper, deep clear ink, crisp lines, and no specks or show-through from the other side. Colored pen and highlighter keep their color. Your original scan is never changed, and brightness and contrast still work on top. Magic works best on text and handwriting pages; it darkens photos and grey shading strongly, so for photos use Enhanced or Original.

### Developer
- Unit tests for the Magic filter (`MagicFilterTest`). `tools/magic_prototype.py` is the Python prototype the look was tuned with.

## v1.1 (2026-11-29)

### New
- **Home page:** the app opens on a grid of all your documents, each showing its first page. Scan or add images from there to start a new document. "Home" is also at the top of the sidebar, and Back returns to it.
- **Shadow removal:** the Enhanced and Black & white filters even out the lighting, so shadows, dark spots and fold creases become white paper and only the ink stays dark.
- **Crop magnifier:** while you drag a corner, a zoomed bubble shows exactly where it is.

### Improved
- **Much smaller PDFs:** pages are stored as JPEG instead of Android's lossless format. Small / Normal / High also set the JPEG quality (70 / 80 / 90).
- **Crop can't go wrong anymore:** corners can't be dragged into a folded, crossed or tiny shape, which used to produce a stretched or distorted page. Folded crops saved earlier are ignored instead of distorting the page.
- Black & white gives clean black ink on white instead of turning shadows black.

### Developer
- Unit tests for the PDF writer, the crop check, and shadow removal (`.\gradlew.bat testDebugUnitTest`).

## v1.0 (2026-11-26)

First release: scanning with edge detection, page editor (crop, rotate, filters, retake), document sidebar, drag-to-reorder, Save to phone and Share, PDF quality setting.
