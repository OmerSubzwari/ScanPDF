@file:OptIn(ExperimentalMaterial3Api::class)

package com.personal.scanpdf

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.SliderState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberSliderState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.min

enum class MarkupTool(val label: String) { COVER("Cover"), PEN("Pen"), TEXT("Text") }

/**
 * The markup being edited. [items] is what's on screen; finished actions go into the undo history
 * with [commit], while in-progress ones (a drag, typing) only [preview]. Selecting something else,
 * undo and switching tools all commit first, so nothing in progress is ever lost.
 */
@Stable
class MarkupEditorState(
    initial: List<MarkupItem>,
    val penWidth: SliderState,
    val textSize: SliderState,
    private val measure: (String, Float) -> Float = MarkupPainter::measure,
) {
    private val history = MarkupHistory(initial)
    // The page's on-screen size, so text can be kept on the page. Only its proportions matter.
    private var pageW = 1f
    private var pageH = 1f

    fun setPageSize(w: Float, h: Float) {
        pageW = w
        pageH = h
    }

    /** [label] moved just enough to keep all its text on the page. */
    fun fit(label: Label) = Markup.fitLabel(label, pageW, pageH, measure)

    fun editText(text: String) {
        (selectedItem as? Label)?.let { replaceSelected(fit(it.copy(text = text)), commitNow = false) }
    }
    var items by mutableStateOf(initial)
        private set
    var selected by mutableStateOf<Int?>(null)
        private set
    var tool by mutableStateOf(MarkupTool.COVER)
        private set
    var coverWhite by mutableStateOf(false)
        private set
    var penColor by mutableIntStateOf(Markup.BLACK)
    var textColor by mutableIntStateOf(Markup.BLACK)
        private set
    var canUndo by mutableStateOf(false)
        private set
    var canRedo by mutableStateOf(false)
        private set
    /** Set when a new text box is placed, so its text field takes the keyboard. */
    var wantsTextFocus by mutableStateOf(false)

    /** What gets saved: never an empty text box. */
    val saved get() = Markup.withoutEmptyLabels(items)
    val selectedItem get() = selected?.let { items.getOrNull(it) }

    fun preview(newItems: List<MarkupItem>) {
        items = newItems
    }

    fun commit(newItems: List<MarkupItem> = items) {
        history.push(newItems)
        items = history.current
        canUndo = history.canUndo
        canRedo = history.canRedo
    }

    /** Selects [index] (or nothing), committing anything in progress and dropping empty text boxes. */
    fun select(index: Int?) {
        val target = index?.let { items.getOrNull(it) }
        val cleaned = Markup.withoutEmptyLabels(items)
        commit(cleaned)
        // Dropping an empty text box can shift the indexes after it.
        selected = target?.let { t -> cleaned.indexOfFirst { it === t }.takeIf { it >= 0 } }
        (selectedItem as? Label)?.let {
            textColor = it.color
            textSize.value = it.size
        }
    }

    /** Selects the item at the end of the list (a text box just placed). */
    fun selectLast() {
        selected = items.lastIndex.takeIf { it >= 0 }
    }

    fun chooseTool(t: MarkupTool) {
        select(null)
        tool = t
    }

    fun replaceSelected(item: MarkupItem, commitNow: Boolean) {
        val i = selected ?: return
        val list = items.toMutableList().apply { set(i, item) }
        if (commitNow) commit(list) else preview(list)
    }

    fun deleteAt(index: Int) {
        selected = null
        commit(items.filterIndexed { k, _ -> k != index })
    }

    fun deleteSelected() {
        selected?.let { deleteAt(it) }
    }

    fun undo() {
        // A just-placed empty text box was never a step: undo removes only it, not the action before.
        if (dropEmptyLabels()) return
        select(null)
        if (history.canUndo) {
            history.undo()
            commitFromHistory()
        }
    }

    fun redo() {
        if (dropEmptyLabels()) return
        select(null)
        if (history.canRedo) {
            history.redo()
            commitFromHistory()
        }
    }

    /** Removes empty text boxes still being placed; true if there were any. */
    private fun dropEmptyLabels(): Boolean {
        val cleaned = Markup.withoutEmptyLabels(items)
        if (cleaned.size == items.size) return false
        selected = null
        items = cleaned
        return true
    }

    private fun commitFromHistory() {
        items = history.current
        canUndo = history.canUndo
        canRedo = history.canRedo
    }

    fun setCoverColor(white: Boolean) {
        coverWhite = white
        (selectedItem as? Cover)?.let { replaceSelected(it.copy(white = white), commitNow = true) }
    }

    fun setTextColorAndApply(color: Int) {
        textColor = color
        (selectedItem as? Label)?.let { replaceSelected(it.copy(color = color), commitNow = true) }
    }

    fun setTextSizeAndApply(size: Float) {
        textSize.value = size
        (selectedItem as? Label)?.let { replaceSelected(fit(it.copy(size = size)), commitNow = false) }
    }

    /** Puts an empty text box at [at] (page fractions) and selects it for typing. */
    fun placeLabel(at: Offset) {
        select(null)
        preview(items + fit(Label("", at, textColor, textSize.value, 0)))
        selectLast()
        wantsTextFocus = true
    }

    /** Turns all markup with the page (Rotate 90°). Not undoable here: the page's rotation isn't either. */
    fun rotate() {
        select(null)
        restart(Markup.rotated90(items))
    }

    /** Removes all markup for a crop change. Not undoable: old markup would land in the wrong place on the new crop. */
    fun clear() {
        select(null)
        restart(emptyList())
    }

    private fun restart(newItems: List<MarkupItem>) {
        history.reset(newItems)
        commitFromHistory()
    }
}

@Composable
fun rememberMarkupEditorState(initial: List<MarkupItem>): MarkupEditorState {
    val penWidth = rememberSliderState(Markup.PEN_WIDTH, trackRange = Markup.PEN_RANGE)
    val textSize = rememberSliderState(Markup.TEXT_SIZE, trackRange = Markup.TEXT_RANGE)
    return remember { MarkupEditorState(initial, penWidth, textSize) }
}

private enum class DragMode { NONE, DRAW_COVER, MOVE_COVER, RESIZE_COVER, PEN, MOVE_LABEL }

/**
 * The finished page with its markup on top. [colorFilter] goes on the image only, so markup colors
 * are never filtered. With [editable] the markup tools respond to touch.
 */
@Composable
fun MarkupPage(
    image: ImageBitmap,
    contentDescription: String,
    colorFilter: ColorFilter,
    state: MarkupEditorState,
    editable: Boolean,
    modifier: Modifier,
) {
    val density = LocalDensity.current
    val tolerance = with(density) { 12.dp.toPx() }
    val cornerReach = with(density) { 24.dp.toPx() }
    val minStep = with(density) { 2.dp.toPx() }
    val outline = MaterialTheme.colorScheme.primary
    val measure: (String, Float) -> Float = MarkupPainter::measure

    BoxWithConstraints(modifier) {
        // Same fit-and-center math as the Image below (ContentScale.Fit).
        val boxW = constraints.maxWidth.toFloat()
        val boxH = constraints.maxHeight.toFloat()
        val scale = min(boxW / image.width, boxH / image.height)
        val imgW = image.width * scale
        val imgH = image.height * scale
        val left = (boxW - imgW) / 2
        val top = (boxH - imgH) / 2

        fun local(p: Offset) = Offset(p.x - left, p.y - top)
        fun toPage(p: Offset) = Offset((p.x - left) / imgW, (p.y - top) / imgH)
        fun onPage(p: Offset) = p.x in left..left + imgW && p.y in top..top + imgH

        SideEffect { state.setPageSize(imgW, imgH) }

        Image(image, contentDescription, Modifier.fillMaxSize(), contentScale = ContentScale.Fit, colorFilter = colorFilter)

        val gestures = if (!editable) Modifier else Modifier
            .pointerInput(imgW, imgH, left, top) {
                detectTapGestures { pos ->
                    when (state.tool) {
                        MarkupTool.COVER ->
                            state.select(Markup.hitTest(state.items, local(pos), imgW, imgH, tolerance, measure) { it is Cover })
                        MarkupTool.PEN ->
                            Markup.visibleInkAt(state.items, local(pos), imgW, imgH, tolerance, measure)
                                ?.let { state.deleteAt(it) }
                        MarkupTool.TEXT -> {
                            val hit = Markup.hitTest(state.items, local(pos), imgW, imgH, tolerance, measure) { it is Label }
                            when {
                                hit != null -> state.select(hit)
                                onPage(pos) -> state.placeLabel(toPage(pos))
                                else -> state.select(null)
                            }
                        }
                    }
                }
            }
            .pointerInput(imgW, imgH, left, top) {
                var mode = DragMode.NONE
                var start = Offset.Zero
                var current = Offset.Zero
                var anchor = Offset.Zero
                var base = emptyList<MarkupItem>()
                // The item as it was when the drag started: moves are computed from it, so pushing
                // against the page edge and coming back keeps the item under the finger.
                var startItem: MarkupItem? = null
                val points = mutableListOf<Offset>()
                var lastKept = Offset.Zero

                fun finish() {
                    when (mode) {
                        // Not auto-selected: a second cover drawn right next to this one must not grab it.
                        DragMode.DRAW_COVER -> if (state.items.size > base.size) state.commit()
                        DragMode.NONE -> Unit
                        else -> state.commit()
                    }
                    mode = DragMode.NONE
                }

                detectDragGestures(
                    onDragStart = { pos ->
                        start = pos
                        current = pos
                        mode = DragMode.NONE
                        startItem = null
                        when (state.tool) {
                            MarkupTool.COVER -> {
                                val sel = state.selectedItem as? Cover
                                val corners = sel?.rect?.let {
                                    listOf(it.topLeft, it.topRight, it.bottomRight, it.bottomLeft)
                                        .map { c -> Offset(left + c.x * imgW, top + c.y * imgH) }
                                }
                                val k = corners?.indices?.firstOrNull { (corners[it] - pos).getDistance() <= cornerReach }
                                if (sel != null && corners != null && k != null) {
                                    anchor = toPage(corners[(k + 2) % 4])
                                    mode = DragMode.RESIZE_COVER
                                } else {
                                    // No finger tolerance here: a drag starting just beside a cover draws a new one.
                                    val hit = Markup.hitTest(state.items, local(pos), imgW, imgH, 0f, measure) { it is Cover }
                                    if (hit != null) {
                                        state.select(hit)
                                        startItem = state.selectedItem
                                        mode = DragMode.MOVE_COVER
                                    } else {
                                        state.select(null)
                                        base = state.items
                                        mode = DragMode.DRAW_COVER
                                    }
                                }
                            }
                            MarkupTool.PEN -> {
                                state.select(null)
                                base = state.items
                                points.clear()
                                points.add(toPage(pos))
                                lastKept = pos
                                state.preview(base + Ink(points.toList(), state.penColor, state.penWidth.value))
                                mode = DragMode.PEN
                            }
                            MarkupTool.TEXT -> {
                                val hit = Markup.hitTest(state.items, local(pos), imgW, imgH, tolerance, measure) { it is Label }
                                if (hit != null) {
                                    state.select(hit)
                                    startItem = state.selectedItem
                                    mode = DragMode.MOVE_LABEL
                                }
                            }
                        }
                    },
                    onDragEnd = { finish() },
                    onDragCancel = { finish() },
                ) { change, amount ->
                    if (mode == DragMode.NONE) return@detectDragGestures
                    change.consume()
                    current += amount
                    val moved = Offset((current.x - start.x) / imgW, (current.y - start.y) / imgH)
                    when (mode) {
                        DragMode.DRAW_COVER -> {
                            val rect = Markup.coverFromDrag(toPage(start), toPage(current))
                            state.preview(if (rect == null) base else base + Cover(rect, state.coverWhite))
                        }
                        DragMode.MOVE_COVER -> (startItem as? Cover)?.let {
                            state.replaceSelected(it.copy(rect = Markup.moveCover(it.rect, moved)), commitNow = false)
                        }
                        DragMode.RESIZE_COVER -> (state.selectedItem as? Cover)?.let { cover ->
                            Markup.coverFromDrag(anchor, toPage(current))?.let {
                                state.replaceSelected(cover.copy(rect = it), commitNow = false)
                            }
                        }
                        DragMode.PEN -> if ((current - lastKept).getDistance() >= minStep) {
                            // Thin out points closer than 2 dp: same line, much smaller doc.json.
                            points.add(toPage(current))
                            lastKept = current
                            state.preview(base + Ink(points.toList(), state.penColor, state.penWidth.value))
                        }
                        DragMode.MOVE_LABEL -> (startItem as? Label)?.let {
                            state.replaceSelected(state.fit(it.copy(at = it.at + moved)), commitNow = false)
                        }
                        DragMode.NONE -> Unit
                    }
                }
            }

        Canvas(Modifier.fillMaxSize().then(gestures)) {
            drawIntoCanvas { canvas ->
                val native = canvas.nativeCanvas
                val saved = native.save()
                native.translate(left, top)
                native.clipRect(0f, 0f, imgW, imgH)
                MarkupPainter.draw(native, state.items, imgW, imgH)
                native.restoreToCount(saved)
            }
            if (!editable) return@Canvas
            val dash = Stroke(width = 2.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(8.dp.toPx(), 6.dp.toPx())))
            when (val sel = state.selectedItem) {
                is Cover -> {
                    val tl = Offset(left + sel.rect.left * imgW, top + sel.rect.top * imgH)
                    val sz = Size(sel.rect.width * imgW, sel.rect.height * imgH)
                    val gap = 3.dp.toPx()
                    drawRect(outline, tl - Offset(gap, gap), Size(sz.width + gap * 2, sz.height + gap * 2), style = dash)
                    for (c in listOf(tl, tl + Offset(sz.width, 0f), tl + Offset(sz.width, sz.height), tl + Offset(0f, sz.height))) {
                        drawCircle(Color.White, radius = 7.dp.toPx(), center = c)
                        drawCircle(outline, radius = 7.dp.toPx(), center = c, style = Stroke(width = 2.dp.toPx()))
                    }
                }
                is Label -> {
                    // An empty box still needs something to see while typing: at least 24 dp wide, turned with the text.
                    val minWidth = 24.dp.toPx()
                    val b = Markup.labelBounds(sel, imgW, imgH) { t, px -> maxOf(measure(t, px), minWidth) }.inflate(4.dp.toPx())
                    drawRect(outline, Offset(left + b.left, top + b.top), b.size, style = dash)
                }
                else -> Unit
            }
        }
    }
}

/** The Markup tab's controls: tool picker, undo/redo, and the options for the current tool. */
@Composable
fun MarkupPanel(state: MarkupEditorState, typing: Boolean) {
    val textFocus = remember { FocusRequester() }
    val typed = state.selectedItem as? Label
    if (typing && typed != null) {
        // Keyboard open: only the text field, so the page stays big enough to see the text.
        TextField(state, typed, textFocus)
        return
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            SingleChoiceSegmentedButtonRow(Modifier.weight(1f)) {
                MarkupTool.entries.forEachIndexed { i, t ->
                    SegmentedButton(
                        selected = state.tool == t,
                        onClick = { state.chooseTool(t) },
                        shape = SegmentedButtonDefaults.itemShape(i, MarkupTool.entries.size),
                    ) { Text(t.label) }
                }
            }
            IconButton(onClick = state::undo, enabled = state.canUndo) { Text("↶", fontSize = 22.sp) }
            IconButton(onClick = state::redo, enabled = state.canRedo) { Text("↷", fontSize = 22.sp) }
        }
        val selected = state.selectedItem
        when (state.tool) {
            MarkupTool.COVER -> {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(selected = !state.coverWhite, onClick = { state.setCoverColor(false) }, label = { Text("Black") })
                    FilterChip(selected = state.coverWhite, onClick = { state.setCoverColor(true) }, label = { Text("White") })
                    Spacer(Modifier.weight(1f))
                    if (selected is Cover) DeleteButton(state)
                }
                Hint("Drag on the page to draw a box. Tap a box to move, resize or delete it.")
            }
            MarkupTool.PEN -> {
                ColorDots(state.penColor) { state.penColor = it }
                LabeledSlider("Thickness", state.penWidth)
                Hint("Draw with one finger. Tap a line to delete it.")
            }
            MarkupTool.TEXT -> {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    ColorDots(state.textColor) { state.setTextColorAndApply(it) }
                    Spacer(Modifier.weight(1f))
                    if (selected is Label) DeleteButton(state)
                }
                LabeledSlider("Size", state.textSize) { state.setTextSizeAndApply(it) }
                if (selected is Label) {
                    TextField(state, selected, textFocus)
                } else {
                    Hint("Tap the page to add text. Tap text to move or edit it.")
                }
            }
        }
    }
}

@Composable
private fun TextField(state: MarkupEditorState, label: Label, focus: FocusRequester) {
    OutlinedTextField(
        value = label.text,
        onValueChange = { state.editText(it) },
        singleLine = true,
        placeholder = { Text("Type here") },
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions(onDone = { state.select(null) }),
        modifier = Modifier.fillMaxWidth().focusRequester(focus),
    )
    LaunchedEffect(state.wantsTextFocus) {
        if (state.wantsTextFocus) {
            focus.requestFocus()
            state.wantsTextFocus = false
        }
    }
}

@Composable
private fun DeleteButton(state: MarkupEditorState) {
    TextButton(onClick = state::deleteSelected) {
        Icon(Icons.Filled.Delete, contentDescription = null)
        Spacer(Modifier.width(4.dp))
        Text("Delete")
    }
}

@Composable
private fun Hint(text: String) {
    Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun ColorDots(selected: Int, onPick: (Int) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Markup.COLORS.forEach { c ->
            val ring = if (c == selected) MaterialTheme.colorScheme.primary else Color.Transparent
            Box(
                Modifier
                    .size(32.dp)
                    .border(3.dp, ring, CircleShape)
                    .padding(5.dp)
                    .background(Color(c), CircleShape)
                    .clickable { onPick(c) },
            )
        }
    }
}
