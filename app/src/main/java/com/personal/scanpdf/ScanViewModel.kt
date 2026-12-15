package com.personal.scanpdf

import android.app.Application
import android.content.Context
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.FileProvider
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

/** Where the pages from the next scan should go. */
sealed interface ScanTarget {
    data object Append : ScanTarget
    /** From the home page: the scan becomes a new document. */
    data object NewDocument : ScanTarget
    data class InsertAfter(val file: String) : ScanTarget
    data class Replace(val file: String) : ScanTarget
}

/** A page that was just removed and can still be brought back with "Undo". */
data class RemovedPage(val docId: String, val index: Int, val page: Page)
/**
 * Everything needed to undo "apply to all pages". Pages are matched by file name, and only pages
 * still equal to what the apply wrote ([applied]) are reverted, so later edits are never lost.
 */
data class StyleUndo(
    val docId: String,
    val previousEdits: Map<String, PageEdits>,
    val previousStyle: PageStyle?,
    val applied: Map<String, PageEdits>,
    val appliedStyle: PageStyle,
    val filterLabel: String,
    val pageCount: Int,
)

/** The document list and the open document. Every change is saved to disk right away. */
class ScanViewModel(app: Application) : AndroidViewModel(app) {
    private val store = DocumentStore(app)
    private val prefs = app.getSharedPreferences("scanpdf", Context.MODE_PRIVATE)

    // Disk writes run one at a time, in the order they were requested,
    // so a quick rename-then-reorder can't be saved in the wrong order.
    private val disk = Dispatchers.IO.limitedParallelism(1)

    /** All documents, most recently edited first (shown in the sidebar). */
    var documents by mutableStateOf<List<ScanDocument>>(emptyList())
        private set

    /** The open document's id, or null for a new document that has no pages yet. */
    var currentId by mutableStateOf<String?>(null)
        private set

    val current: ScanDocument? get() = documents.find { it.id == currentId }

    /** True while the home page (all documents) is showing. The app starts there. */
    var onHome by mutableStateOf(true)
        private set

    /** True while loading, adding pages or making a PDF. Buttons are disabled meanwhile. */
    var isBusy by mutableStateOf(true)
        private set

    /** A one-time message to show the user (e.g. "PDF saved"). */
    var message by mutableStateOf<String?>(null)
        private set

    /** A PDF ready to hand to Android's share menu. */
    var shareFile by mutableStateOf<Uri?>(null)
        private set

    /** The last removed page, while its "Undo" is still offered. */
    var removedPage by mutableStateOf<RemovedPage?>(null)
        private set

    /** The last "apply to all pages", while its "Undo" is still offered. */
    var styleUndo by mutableStateOf<StyleUndo?>(null)
        private set

    /** Set just before opening the scanner, so the result goes to the right place. */
    var scanTarget: ScanTarget = ScanTarget.Append

    /** Image size used for "Save to phone" and "Share". Remembered between app starts. */
    var quality by mutableStateOf(
        runCatching { PdfQuality.valueOf(prefs.getString(KEY_QUALITY, null)!!) }.getOrDefault(PdfQuality.NORMAL)
    )
        private set

    /** Filter that new documents start with. Copied into a document when it's created. */
    var defaultFilter by mutableStateOf(
        runCatching { PageFilter.valueOf(prefs.getString(KEY_DEFAULT_FILTER, null)!!) }.getOrDefault(PageFilter.ORIGINAL)
    )
        private set

    init {
        viewModelScope.launch {
            try {
                documents = withContext(disk) { store.loadAll() }
            } catch (e: Exception) {
                showError("Could not load documents", e)
            } finally {
                isBusy = false
            }
        }
    }

    fun pageUri(doc: ScanDocument, page: Page): Uri = Uri.fromFile(store.pageFile(doc.id, page.file))

    // Switching context ends the style-undo offer, so Undo never changes a document the user isn't looking at.
    fun goHome() {
        styleUndo = null
        onHome = true
    }

    fun newDocument() {
        styleUndo = null
        currentId = null
        onHome = false
    }

    fun openDocument(id: String) {
        styleUndo = null
        currentId = id
        onHome = false
    }

    /** Handles images coming back from the scanner, using [scanTarget]. */
    fun onScanned(uris: List<Uri>) {
        val target = scanTarget
        scanTarget = ScanTarget.Append
        when (target) {
            ScanTarget.Append -> addPages(uris)
            ScanTarget.NewDocument -> if (uris.isNotEmpty()) {
                newDocument()
                addPages(uris)
            }
            is ScanTarget.InsertAfter -> addPages(uris, after = target.file)
            is ScanTarget.Replace -> uris.firstOrNull()?.let { replacePage(target.file, it) }
        }
    }

    /**
     * Adds images to the open document (creating one if needed),
     * at the end or right after the page whose file is [after].
     */
    fun addPages(uris: List<Uri>, after: String? = null) {
        if (uris.isEmpty() || isBusy) return
        val existing = current
        val now = System.currentTimeMillis()
        // A new document copies the Settings default once; later Settings changes don't reach it.
        val doc = existing ?: ScanDocument(
            UUID.randomUUID().toString(), defaultName(), emptyList(), now, now,
            newPageStyle = PageStyle(filter = defaultFilter),
        )
        viewModelScope.launch {
            isBusy = true
            try {
                val resolver = getApplication<Application>().contentResolver
                val files = withContext(disk) { uris.map { store.importPage(resolver, doc.id, it) } }
                // Use the latest version, in case the document changed while copying.
                // If it was deleted meanwhile, drop the pages.
                val latest = if (existing == null) doc else documents.find { it.id == doc.id } ?: return@launch
                // Styled from the latest document, so "apply to all" during the copy is respected.
                val added = files.map { DocumentStyles.newPage(latest, it) }
                val afterIndex = latest.pages.indexOfFirst { it.file == after }
                val at = if (afterIndex >= 0) afterIndex + 1 else latest.pages.size
                save(latest.copy(pages = latest.pages.take(at) + added + latest.pages.drop(at)))
                if (existing == null && currentId == null) openDocument(doc.id)
            } catch (e: Exception) {
                showError("Could not add pages", e)
            } finally {
                isBusy = false
            }
        }
    }

    /** "Retake": swaps a page's image for a new scan, in the same position. */
    private fun replacePage(file: String, uri: Uri) {
        val doc = current ?: return
        if (isBusy) return
        viewModelScope.launch {
            isBusy = true
            try {
                val resolver = getApplication<Application>().contentResolver
                val newFile = withContext(disk) { store.importPage(resolver, doc.id, uri) }
                val latest = documents.find { it.id == doc.id } ?: return@launch
                val index = latest.pages.indexOfFirst { it.file == file }
                val pages = if (index >= 0) {
                    // Keeps the old page's look; rotation and crop restart for the new photo.
                    latest.pages.toMutableList().apply { set(index, DocumentStyles.retake(latest.pages[index], newFile)) }
                } else {
                    latest.pages + DocumentStyles.newPage(latest, newFile) // The old page was removed meanwhile; keep the new scan anyway.
                }
                save(latest.copy(pages = pages))
                launch(disk) { store.deletePage(doc.id, file) }
            } catch (e: Exception) {
                showError("Could not replace the page", e)
            } finally {
                isBusy = false
            }
        }
    }

    fun updateEdits(file: String, edits: PageEdits) {
        val doc = current ?: return
        save(doc.copy(pages = doc.pages.map { if (it.file == file) it.copy(edits = edits) else it }))
    }

    /**
     * "Apply to all pages": saves [edits] on [file] (crop and rotation included) and gives every
     * page the same filter and sliders, in one save. Offers an Undo through [styleUndo].
     */
    fun applyStyleToAll(file: String, edits: PageEdits) {
        val doc = current ?: return
        // Captured before any change, so Undo also brings back the edited page's old edits.
        val previousEdits = doc.pages.associate { it.file to it.edits }
        val result = DocumentStyles.applyFromPage(doc, file, edits)
        save(result)
        styleUndo = StyleUndo(
            doc.id, previousEdits, doc.newPageStyle,
            result.pages.associate { it.file to it.edits }, edits.style(),
            edits.filter.label, doc.pages.size,
        )
    }

    fun undoApplyStyle() {
        val undo = styleUndo ?: return
        styleUndo = null
        // By saved id, not `current`: the user may have switched documents, or deleted this one.
        val doc = documents.find { it.id == undo.docId } ?: return
        save(DocumentStyles.restore(doc, undo.previousEdits, undo.previousStyle, undo.applied, undo.appliedStyle))
    }

    fun styleUndoShown() {
        styleUndo = null
    }

    /** Removes a page but keeps its image until the "Undo" offer ends. */
    fun removePage(file: String) {
        val doc = current ?: return
        val index = doc.pages.indexOfFirst { it.file == file }
        if (index < 0) return
        finishRemoval() // Only one page can be undone at a time.
        save(doc.copy(pages = doc.pages.toMutableList().apply { removeAt(index) }))
        removedPage = RemovedPage(doc.id, index, doc.pages[index])
    }

    fun undoRemove() {
        val removed = removedPage ?: return
        removedPage = null
        val doc = documents.find { it.id == removed.docId } ?: return
        val at = removed.index.coerceAtMost(doc.pages.size)
        save(doc.copy(pages = doc.pages.take(at) + removed.page + doc.pages.drop(at)))
    }

    /** The "Undo" offer ended: now really delete the image. */
    fun finishRemoval() {
        val removed = removedPage ?: return
        removedPage = null
        viewModelScope.launch(disk) { store.deletePage(removed.docId, removed.page.file) }
    }

    fun movePage(from: Int, to: Int) {
        val doc = current ?: return
        if (from !in doc.pages.indices || to !in doc.pages.indices) return
        val pages = doc.pages.toMutableList()
        pages.add(to, pages.removeAt(from))
        save(doc.copy(pages = pages))
    }

    fun rename(id: String, newName: String) {
        val name = newName.trim().take(100)
        val doc = documents.find { it.id == id } ?: return
        if (name.isEmpty() || name == doc.name) return
        save(doc.copy(name = name))
    }

    fun deleteDocument(id: String) {
        documents = documents.filter { it.id != id }
        if (styleUndo?.docId == id) styleUndo = null
        if (currentId == id) {
            currentId = null
            onHome = true
        }
        viewModelScope.launch(disk) { store.delete(id) }
    }

    /** File name for "Save to phone": the document's name, minus characters files can't contain. */
    fun pdfFileName(doc: ScanDocument): String = doc.name.replace(Regex("""[\\/:*?"<>|]"""), "_") + ".pdf"

    /** "Save to phone": writes the PDF to the file the user picked in the "Save as" screen. */
    fun exportPdf(target: Uri) {
        val doc = current ?: return
        runPdfJob {
            val resolver = getApplication<Application>().contentResolver
            val out = resolver.openOutputStream(target) ?: error("Could not open the file for writing")
            out.use { writePdf(doc, it) }
            message = "PDF saved (${doc.pages.size} pages)"
        }
    }

    /** Makes the PDF in a private temp folder and opens Android's share menu for it. */
    fun sharePdf() {
        val doc = current ?: return
        runPdfJob {
            val app = getApplication<Application>()
            val dir = File(app.cacheDir, "shared")
            dir.deleteRecursively() // Only the latest shared PDF is kept.
            dir.mkdirs()
            val file = File(dir, pdfFileName(doc))
            file.outputStream().use { writePdf(doc, it) }
            shareFile = FileProvider.getUriForFile(app, "${app.packageName}.files", file)
        }
    }

    private fun writePdf(doc: ScanDocument, out: java.io.OutputStream) {
        val resolver = getApplication<Application>().contentResolver
        val maxSide = quality.maxSide
        PdfMaker.createPdf(doc.pages.size, quality.jpegQuality, out) { i ->
            val page = doc.pages[i]
            PageRenderer.render(resolver, pageUri(doc, page), page.edits, maxSide)
        }
    }

    fun changeQuality(newQuality: PdfQuality) {
        quality = newQuality
        prefs.edit().putString(KEY_QUALITY, newQuality.name).apply()
    }

    fun changeDefaultFilter(filter: PageFilter) {
        defaultFilter = filter
        prefs.edit().putString(KEY_DEFAULT_FILTER, filter.name).apply()
    }

    fun shareHandled() {
        shareFile = null
    }

    fun showMessage(text: String) {
        message = text
    }

    fun messageShown() {
        message = null
    }

    /** Runs slow PDF work in the background, with buttons disabled and errors shown to the user. */
    private fun runPdfJob(job: suspend () -> Unit) {
        if (isBusy) return
        viewModelScope.launch {
            isBusy = true
            try {
                withContext(Dispatchers.IO) { job() }
            } catch (e: Exception) {
                showError("Could not make the PDF", e)
            } finally {
                isBusy = false
            }
        }
    }

    /** Updates a document in the list (moving it to the top) and saves it in the background. */
    private fun save(doc: ScanDocument) {
        val updated = doc.copy(updated = System.currentTimeMillis())
        documents = listOf(updated) + documents.filter { it.id != doc.id }
        viewModelScope.launch {
            try {
                withContext(disk) { store.save(updated) }
            } catch (e: Exception) {
                showError("Could not save \"${doc.name}\"", e)
            }
        }
    }

    private fun showError(what: String, e: Exception) {
        message = "$what: ${e.message ?: e.javaClass.simpleName}"
    }

    private fun defaultName(): String =
        "Scan " + SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date())

    private companion object {
        const val KEY_QUALITY = "pdf_quality"
        const val KEY_DEFAULT_FILTER = "default_filter"
    }
}
