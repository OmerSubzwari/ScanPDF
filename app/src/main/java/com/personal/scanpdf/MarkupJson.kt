package com.personal.scanpdf

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import org.json.JSONArray
import org.json.JSONObject

/** Markup in doc.json: an optional "markup" array on each page, one object per item with a "type". */
object MarkupJson {
    fun write(items: List<MarkupItem>): JSONArray = JSONArray(items.map { item ->
        when (item) {
            is Cover -> JSONObject()
                .put("type", "cover")
                .put("rect", floats(item.rect.left, item.rect.top, item.rect.right, item.rect.bottom))
                .put("white", item.white)
            is Ink -> JSONObject()
                .put("type", "ink")
                .put("points", JSONArray(item.points.flatMap { listOf(it.x.toDouble(), it.y.toDouble()) }))
                .put("color", item.color)
                .put("width", item.width.toDouble())
            is Label -> JSONObject()
                .put("type", "text")
                .put("text", item.text)
                .put("x", item.at.x.toDouble())
                .put("y", item.at.y.toDouble())
                .put("color", item.color)
                .put("size", item.size.toDouble())
                .put("angle", item.angle)
        }
    })

    /** Unknown or damaged items are skipped, so one bad item can't stop a document from opening. */
    fun read(array: JSONArray?): List<MarkupItem> {
        if (array == null) return emptyList()
        return (0 until array.length()).mapNotNull { i -> runCatching { item(array.getJSONObject(i)) }.getOrNull() }
    }

    private fun item(o: JSONObject): MarkupItem? = when (o.getString("type")) {
        "cover" -> {
            val r = o.getJSONArray("rect")
            Cover(Rect(f(r, 0), f(r, 1), f(r, 2), f(r, 3)), o.getBoolean("white"))
        }
        "ink" -> {
            val p = o.getJSONArray("points")
            require(p.length() >= 2 && p.length() % 2 == 0)
            Ink(List(p.length() / 2) { Offset(f(p, it * 2), f(p, it * 2 + 1)) }, o.getInt("color"), o.getDouble("width").toFloat())
        }
        "text" -> Label(
            o.getString("text"),
            Offset(o.getDouble("x").toFloat(), o.getDouble("y").toFloat()),
            o.getInt("color"),
            o.getDouble("size").toFloat(),
            o.getInt("angle"),
        )
        else -> null
    }

    private fun floats(vararg v: Float) = JSONArray(v.map { it.toDouble() })

    private fun f(a: JSONArray, i: Int) = a.getDouble(i).toFloat()
}
