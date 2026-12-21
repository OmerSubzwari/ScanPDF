package com.personal.scanpdf

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import androidx.compose.ui.geometry.Offset
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.UUID

data class ScanDocument(
    val id: String,
    val name: String,
    /** Pages in order. Each one's image file lives inside the document's folder. */
    val pages: List<Page>,
    val created: Long,
    val updated: Long,
    /** Look given to pages added later; null means plain Original pages. */
    val newPageStyle: PageStyle? = null,
)

/**
 * Saves documents in the app's private storage (other apps can't read it).
 * Each document is one folder holding its page images and a doc.json with the name, page order and edits.
 */
class DocumentStore(context: Context) {
    private val root = File(context.filesDir, "documents")

    /** All saved documents, most recently edited first. Also removes leftover files. */
    fun loadAll(): List<ScanDocument> =
        root.listFiles().orEmpty()
            .filter { it.isDirectory }
            .mapNotNull { load(it) }
            .sortedByDescending { it.updated }

    private fun load(dir: File): ScanDocument? {
        val info = File(dir, INFO_FILE)
        if (!info.exists()) {
            // Never saved (e.g. the app closed while the first pages were being added): leftover folder.
            if (!File(dir, INFO_TEMP).exists()) dir.deleteRecursively()
            return null
        }
        return try {
            val json = JSONObject(info.readText())
            val pagesJson = json.getJSONArray("pages")
            val pages = List(pagesJson.length()) { parsePage(pagesJson.get(it)) }
                .filter { File(dir, it.file).exists() }
            // Delete images no page uses anymore (e.g. removed pages whose undo time ran out).
            val used = pages.map { it.file }.toSet() + INFO_FILE + INFO_TEMP
            dir.listFiles().orEmpty().filter { it.name !in used }.forEach { it.delete() }
            ScanDocument(
                id = dir.name,
                name = json.getString("name"),
                pages = pages,
                created = json.getLong("created"),
                updated = json.getLong("updated"),
                newPageStyle = parseNewPageStyle(json),
            )
        } catch (e: Exception) {
            null // Damaged info file: skip this folder (and leave its files alone) instead of crashing.
        }
    }

    /** Old documents have no style keys: null keeps their new pages plain Original, as before. A damaged value falls back to defaults instead of failing the load. */
    private fun parseNewPageStyle(json: JSONObject): PageStyle? {
        if (!json.has("newPageFilter")) return null
        return PageStyle(
            filter = runCatching { PageFilter.valueOf(json.optString("newPageFilter")) }.getOrDefault(PageFilter.ORIGINAL),
            brightness = json.optDouble("newPageBrightness", 0.0).toFloat(),
            contrast = json.optDouble("newPageContrast", 1.0).toFloat(),
        )
    }

    /** Phase 1 stored pages as plain file names; newer versions store an object with the edits. */
    private fun parsePage(value: Any): Page {
        if (value is String) return Page(value)
        val o = value as JSONObject
        val crop = o.optJSONArray("crop")?.let { c -> List(4) { Offset(c.getDouble(it * 2).toFloat(), c.getDouble(it * 2 + 1).toFloat()) } }
        return Page(
            file = o.getString("file"),
            edits = PageEdits(
                rotation = o.optInt("rotation", 0),
                crop = crop,
                filter = runCatching { PageFilter.valueOf(o.optString("filter")) }.getOrDefault(PageFilter.ORIGINAL),
                brightness = o.optDouble("brightness", 0.0).toFloat(),
                contrast = o.optDouble("contrast", 1.0).toFloat(),
                markup = MarkupJson.read(o.optJSONArray("markup")),
            ),
        )
    }

    private fun pageJson(page: Page): JSONObject {
        val e = page.edits
        val o = JSONObject()
            .put("file", page.file)
            .put("rotation", e.rotation)
            .put("filter", e.filter.name)
            .put("brightness", e.brightness.toDouble())
            .put("contrast", e.contrast.toDouble())
        e.crop?.let { c -> o.put("crop", JSONArray(c.flatMap { listOf(it.x.toDouble(), it.y.toDouble()) })) }
        // Optional key: pages without markup are written exactly as before.
        if (e.markup.isNotEmpty()) o.put("markup", MarkupJson.write(e.markup))
        return o
    }

    fun save(doc: ScanDocument) {
        val dir = File(root, doc.id).apply { mkdirs() }
        val json = JSONObject()
            .put("name", doc.name)
            .put("pages", JSONArray(doc.pages.map { pageJson(it) }))
            .put("created", doc.created)
            .put("updated", doc.updated)
        // Optional keys: only written when the document has a style, so files without one stay as they were.
        doc.newPageStyle?.let {
            json.put("newPageFilter", it.filter.name)
                .put("newPageBrightness", it.brightness.toDouble())
                .put("newPageContrast", it.contrast.toDouble())
        }
        // Write a temp file first and then swap it in, so a crash mid-write can't corrupt doc.json.
        val tmp = File(dir, INFO_TEMP)
        tmp.writeText(json.toString())
        if (!tmp.renameTo(File(dir, INFO_FILE))) throw IOException("Could not save \"${doc.name}\"")
    }

    fun delete(id: String) {
        File(root, id).deleteRecursively()
    }

    fun pageFile(docId: String, file: String) = File(File(root, docId), file)

    /** Copies an image into the document's folder and returns its new file name. */
    fun importPage(resolver: ContentResolver, docId: String, source: Uri): String {
        val name = "${UUID.randomUUID()}.img"
        val file = pageFile(docId, name)
        file.parentFile!!.mkdirs()
        val input = resolver.openInputStream(source) ?: throw IOException("Could not read the image")
        input.use { i -> file.outputStream().use { i.copyTo(it) } }
        return name
    }

    fun deletePage(docId: String, file: String) {
        pageFile(docId, file).delete()
    }

    private companion object {
        const val INFO_FILE = "doc.json"
        const val INFO_TEMP = "doc.json.tmp"
    }
}
