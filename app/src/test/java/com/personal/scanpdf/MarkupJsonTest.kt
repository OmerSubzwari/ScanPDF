package com.personal.scanpdf

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Test

class MarkupJsonTest {
    private val ink = Ink(listOf(Offset(0.25f, 0.5f), Offset(0.75f, 0.125f)), Markup.GREEN, 0.0078125f)

    @Test
    fun roundTripsEveryKind() {
        val items = listOf(
            Cover(Rect(0.125f, 0.25f, 0.5f, 0.75f), white = true),
            Cover(Rect(0f, 0f, 1f, 0.5f), white = false),
            ink,
            Label("Signed copy", Offset(0.25f, 0.5f), Markup.BLUE, 0.03125f, 270),
        )
        assertEquals(items, MarkupJson.read(JSONArray(MarkupJson.write(items).toString())))
    }

    @Test
    fun nullArrayIsEmpty() {
        assertEquals(emptyList<MarkupItem>(), MarkupJson.read(null))
    }

    @Test
    fun skipsUnknownAndBrokenItems() {
        val good = MarkupJson.write(listOf(ink)).getJSONObject(0)
        val array = JSONArray("""[{"type":"star"}, {"type":"cover","rect":[0.1]}, {"no":"type"}]""").put(good)
        assertEquals(listOf<MarkupItem>(ink), MarkupJson.read(array))
    }
}
