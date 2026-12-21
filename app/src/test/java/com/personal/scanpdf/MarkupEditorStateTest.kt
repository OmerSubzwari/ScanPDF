package com.personal.scanpdf

import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.SliderState
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import org.junit.Assert.assertEquals
import org.junit.Test

@OptIn(ExperimentalMaterial3Api::class)
class MarkupEditorStateTest {
    private fun state() = MarkupEditorState(
        emptyList(),
        SliderState(Markup.PEN_WIDTH, trackRange = Markup.PEN_RANGE),
        SliderState(Markup.TEXT_SIZE, trackRange = Markup.TEXT_RANGE),
        measure = { t, size -> t.length * size * 0.5f },
    )

    @Test
    fun undoAfterStrayTextTapOnlyRemovesTheEmptyBox() {
        val s = state()
        val cover = Cover(Rect(0.1f, 0.1f, 0.5f, 0.2f), white = false)
        s.commit(listOf(cover))
        s.chooseTool(MarkupTool.TEXT)
        s.placeLabel(Offset(0.5f, 0.5f))
        s.undo()
        assertEquals(listOf<MarkupItem>(cover), s.items)
    }
    @Test
    fun typingNearTheEdgeKeepsTextOnPage() {
        val s = state()
        s.setPageSize(1000f, 1000f)
        s.chooseTool(MarkupTool.TEXT)
        s.placeLabel(Offset(0.98f, 0.5f))
        s.editText("abcd")
        assertEquals(0.94f, (s.items.last() as Label).at.x, 1e-5f)
    }
}
