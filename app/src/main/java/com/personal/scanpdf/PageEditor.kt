package com.personal.scanpdf

import android.graphics.Bitmap
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderState
import androidx.compose.material3.rememberSliderState
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.runtime.toMutableStateList
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.atan2
import kotlin.math.min
import kotlin.math.roundToInt

/** Full-screen editor for one page: filters and sliders, crop by corners, rotate, retake. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PageEditor(
    uri: Uri,
    page: Page,
    pageNumber: Int,
    onCancel: () -> Unit,
    onDone: (PageEdits) -> Unit,
    onRetake: () -> Unit,
    onApplyToAll: (PageEdits) -> Unit,
) {
    val resolver = LocalContext.current.contentResolver
    BackHandler(onBack = onCancel)

    // The edits being made. Nothing is saved until "Done".
    var rotation by remember { mutableIntStateOf(page.edits.rotation) }
    val corners = remember { (page.edits.crop ?: PageRenderer.FULL_CROP).toMutableStateList() }
    var filter by remember { mutableStateOf(page.edits.filter) }
    val brightness = rememberSliderState(page.edits.brightness, trackRange = -0.3f..0.3f)
    val contrast = rememberSliderState(page.edits.contrast, trackRange = 0.6f..1.6f)
    // 0 = Adjust, 1 = Crop & rotate, 2 = Markup.
    var tab by remember { mutableIntStateOf(0) }
    val markup = rememberMarkupEditorState(page.edits.markup)
    // A crop change waiting for the user to OK removing the markup (see the dialog below).
    var pendingCropChange by remember { mutableStateOf<(() -> Unit)?>(null) }

    /** Markup belongs to the finished page, so a new crop would misplace it: ask first. */
    fun guardCrop(change: () -> Unit): Boolean {
        if (markup.saved.isEmpty()) {
            change()
            return true
        }
        pendingCropChange = change
        return false
    }

    fun currentEdits() = PageEdits(
        rotation = rotation,
        crop = corners.toList().takeIf { it != PageRenderer.FULL_CROP },
        filter = filter,
        brightness = brightness.value,
        contrast = contrast.value,
        markup = markup.saved,
    )

    // The scanned image, loaded once.
    var original by remember { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(uri) {
        original = withContext(Dispatchers.IO) {
            runCatching { PdfMaker.loadImage(resolver, uri, PdfMaker.MAX_IMAGE_SIDE) }.getOrNull()
        }
    }

    // Crop tab: the whole rotated page, with handles on top. Adjust tab: the cropped result.
    // Shadow removal needs real processing, so it re-renders when the filter changes;
    // the remaining color changes are applied live by the Image itself, so sliders stay smooth.
    val cropForPreview = if (tab == 1) null else corners.toList()
    val cleaning = filter.takeIf { it.removesShadows }
    var preview by remember { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(original, rotation, cropForPreview, cleaning) {
        val src = original ?: return@LaunchedEffect
        preview = withContext(Dispatchers.Default) {
            val shaped = PageRenderer.applyGeometry(src, PageEdits(rotation = rotation, crop = cropForPreview))
            (if (cleaning != null) PageRenderer.applyShadowRemoval(shaped, cleaning) else shaped).asImageBitmap()
        }
    }
    val colorFilter = ColorFilter.colorMatrix(ColorMatrix(PageRenderer.colorMatrix(currentEdits())))

    Scaffold(
        topBar = {
            TopAppBar(
                navigationIcon = {
                    IconButton(onClick = onCancel) { Icon(Icons.Filled.Close, contentDescription = "Cancel") }
                },
                title = { Text("Page $pageNumber") },
                actions = {
                    TextButton(onClick = onRetake) { Text("Retake") }
                    TextButton(onClick = { onDone(currentEdits()) }) { Text("Done") }
                },
            )
        },
        bottomBar = {
            // The keyboard (for Markup text) pushes the panel up instead of covering it.
            Column(Modifier.fillMaxWidth().windowInsetsPadding(WindowInsets.navigationBars.union(WindowInsets.ime))) {
                PrimaryTabRow(selectedTabIndex = tab) {
                    listOf("Adjust", "Crop & rotate", "Markup").forEachIndexed { i, label ->
                        Tab(selected = tab == i, onClick = {
                            markup.select(null)
                            tab = i
                        }, text = { Text(label) })
                    }
                }
                // While typing Markup text the panel shrinks to just the text field (see MarkupPanel).
                val typing = tab == 2 && WindowInsets.ime.getBottom(LocalDensity.current) > 0 && markup.selectedItem is Label
                Box(Modifier.fillMaxWidth().then(if (typing) Modifier else Modifier.height(232.dp)).padding(16.dp)) {
                    if (tab == 2) {
                        Column(Modifier.verticalScroll(rememberScrollState())) { MarkupPanel(markup, typing) }
                    } else if (tab == 1) {
                        Column(
                            Modifier.verticalScroll(rememberScrollState()),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Text(
                                "Drag the corners to the page edges.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                OutlinedButton(onClick = {
                                    rotation = (rotation + 90) % 360
                                    markup.rotate()
                                }) { Text("Rotate 90°") }
                                OutlinedButton(onClick = {
                                    if (corners.toList() != PageRenderer.FULL_CROP) {
                                        guardCrop {
                                            corners.clear()
                                            corners.addAll(PageRenderer.FULL_CROP)
                                        }
                                    }
                                }) { Text("Reset crop") }
                            }
                        }
                    } else {
                        // Scrolls so large font sizes can't push "Apply to all pages" out of the fixed-height panel.
                        Column(Modifier.verticalScroll(rememberScrollState())) {
                            Row(
                                Modifier.horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                PageFilter.entries.forEach {
                                    FilterChip(selected = filter == it, onClick = { filter = it }, label = { Text(it.label) })
                                }
                            }
                            LabeledSlider("Brightness", brightness)
                            LabeledSlider("Contrast", contrast)
                            OutlinedButton(onClick = { onApplyToAll(currentEdits()) }) { Text("Apply to all pages") }
                        }
                    }
                }
            }
        },
    ) { padding ->
        Box(
            Modifier.fillMaxSize().padding(padding).padding(16.dp),
            contentAlignment = Alignment.Center,
        ) {
            val image = preview
            when {
                image == null -> CircularProgressIndicator()
                tab == 1 -> CropView(image, corners, rotation, colorFilter, Modifier.fillMaxSize()) { guardCrop {} }
                else -> MarkupPage(image, "Page $pageNumber", colorFilter, markup, editable = tab == 2, Modifier.fillMaxSize())
            }
        }
    }

    pendingCropChange?.let { change ->
        AlertDialog(
            onDismissRequest = { pendingCropChange = null },
            text = { Text("This page has markup. Changing the crop will remove it.") },
            confirmButton = {
                TextButton(onClick = {
                    markup.clear()
                    change()
                    pendingCropChange = null
                }) { Text("Remove markup") }
            },
            dismissButton = { TextButton(onClick = { pendingCropChange = null }) { Text("Cancel") } },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LabeledSlider(label: String, state: SliderState, onChange: (Float) -> Unit = { state.value = it }) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = MaterialTheme.typography.labelLarge, modifier = Modifier.width(88.dp))
        Slider(state = state, onValueChange = onChange)
    }
}

/**
 * Shows the rotated page with 4 draggable corner handles and 4 side handles (drag one to move the whole edge).
 * [corners] are stored relative to the unrotated image, so they're converted for display and back.
 */
@Composable
private fun CropView(
    image: ImageBitmap,
    corners: SnapshotStateList<Offset>,
    rotation: Int,
    colorFilter: ColorFilter,
    modifier: Modifier,
    beforeCropChange: () -> Boolean,
) {
    val lineColor = MaterialTheme.colorScheme.primary
    // The gesture handler outlives recompositions, so read the latest callback through this.
    val canChange by rememberUpdatedState(beforeCropChange)
    val touchRadius = with(LocalDensity.current) { 48.dp.toPx() }

    BoxWithConstraints(modifier) {
        // Where the image sits inside the available space (fit, centered).
        val boxW = constraints.maxWidth.toFloat()
        val boxH = constraints.maxHeight.toFloat()
        val scale = min(boxW / image.width, boxH / image.height)
        val imgW = image.width * scale
        val imgH = image.height * scale
        val left = (boxW - imgW) / 2
        val top = (boxH - imgH) / 2

        fun toScreen(p: Offset): Offset {
            val d = PageRenderer.rotatePoint(p, rotation)
            return Offset(left + d.x * imgW, top + d.y * imgH)
        }

        // Handles 0..3 are the corners; 4..7 are the middles of edges 0..3 (edge k runs from corner k to k+1).
        fun handleAt(i: Int): Offset =
            if (i < 4) toScreen(corners[i]) else (toScreen(corners[i - 4]) + toScreen(corners[(i - 3) % 4])) / 2f

        var dragging by remember { mutableIntStateOf(-1) }

        Canvas(
            Modifier.fillMaxSize().pointerInput(rotation, imgW, imgH, left, top) {
                detectDragGestures(
                    onDragStart = { start ->
                        // Grab the nearest handle (corner or side), if the finger is close enough to it.
                        val nearest = (0 until 8).minBy { (handleAt(it) - start).getDistance() }
                        dragging = if ((handleAt(nearest) - start).getDistance() <= touchRadius) nearest else -1
                        // A page with markup asks before its crop changes; this drag is ignored meanwhile.
                        if (dragging >= 0 && !canChange()) dragging = -1
                    },
                    onDragEnd = { dragging = -1 },
                    onDragCancel = { dragging = -1 },
                ) { change, amount ->
                    if (dragging < 0) return@detectDragGestures
                    change.consume()
                    if (dragging >= 4) {
                        // Side handle: move the whole edge; ignore the move if it would fold or squash the shape.
                        PageRenderer.moveEdge(corners.toList(), dragging - 4, Offset(amount.x / imgW, amount.y / imgH), rotation, imgW / imgH)
                            ?.let { result -> result.forEachIndexed { i, c -> corners[i] = c } }
                        return@detectDragGestures
                    }
                    val shown = PageRenderer.rotatePoint(corners[dragging], rotation)
                    val moved = Offset(
                        (shown.x + amount.x / imgW).coerceIn(0f, 1f),
                        (shown.y + amount.y / imgH).coerceIn(0f, 1f),
                    )
                    val candidate = corners.toMutableList()
                    candidate[dragging] = PageRenderer.rotatePoint(moved, 360 - rotation)
                    // Ignore moves that would fold the shape or squash it; the corner stays at its last good spot.
                    if (PageRenderer.isValidCrop(candidate)) corners[dragging] = candidate[dragging]
                }
            },
        ) {
            drawImage(
                image,
                dstOffset = IntOffset(left.roundToInt(), top.roundToInt()),
                dstSize = IntSize(imgW.roundToInt(), imgH.roundToInt()),
                colorFilter = colorFilter,
            )
            val pts = corners.map { toScreen(it) }
            val outline = Path().apply {
                moveTo(pts[0].x, pts[0].y)
                pts.drop(1).forEach { lineTo(it.x, it.y) }
                close()
            }
            drawPath(outline, lineColor, style = Stroke(width = 2.dp.toPx()))
            // Side handles: rounded bars lying along their edge, with a white line down the middle.
            for (k in 0 until 4) {
                val a = pts[k]
                val b = pts[(k + 1) % 4]
                val mid = (a + b) / 2f
                val angle = Math.toDegrees(atan2((b.y - a.y).toDouble(), (b.x - a.x).toDouble())).toFloat()
                val grow = if (dragging == 4 + k) 1.25f else 1f
                val barW = 24.dp.toPx() * grow
                val barH = 6.dp.toPx() * grow
                withTransform({ rotate(angle, pivot = mid) }) {
                    drawRoundRect(lineColor, Offset(mid.x - barW / 2, mid.y - barH / 2), Size(barW, barH), CornerRadius(barH / 2))
                    drawLine(Color.White, Offset(mid.x - barW / 2 + barH, mid.y), Offset(mid.x + barW / 2 - barH, mid.y), strokeWidth = 1.5.dp.toPx())
                }
            }

            pts.forEachIndexed { i, p ->
                drawCircle(lineColor, radius = (if (i == dragging) 14 else 11).dp.toPx(), center = p)
                drawCircle(Color.White, radius = 5.dp.toPx(), center = p)
            }
            // Magnifier: a zoomed view of the dragged handle, shown above the finger (below it near the top).
            if (dragging >= 0) {
                val target = handleAt(dragging)
                val radius = 56.dp.toPx()
                val zoom = 2.5f
                val above = Offset(target.x.coerceIn(radius, size.width - radius), target.y - radius * 1.8f)
                val center = if (above.y - radius >= 0f) above else above.copy(y = target.y + radius * 1.8f)
                clipPath(Path().apply { addOval(Rect(center, radius)) }) {
                    drawRect(Color.Black)
                    // Map the corner to the bubble's center at [zoom]x.
                    withTransform({
                        translate(center.x - target.x * zoom, center.y - target.y * zoom)
                        scale(zoom, zoom, pivot = Offset.Zero)
                    }) {
                        drawImage(
                            image,
                            dstOffset = IntOffset(left.roundToInt(), top.roundToInt()),
                            dstSize = IntSize(imgW.roundToInt(), imgH.roundToInt()),
                            colorFilter = colorFilter,
                        )
                        drawPath(outline, lineColor, style = Stroke(width = 2.dp.toPx() / zoom))
                    }
                    // Crosshair on the exact corner position.
                    val arm = 8.dp.toPx()
                    drawLine(lineColor, center - Offset(arm, 0f), center + Offset(arm, 0f), strokeWidth = 2.dp.toPx())
                    drawLine(lineColor, center - Offset(0f, arm), center + Offset(0f, arm), strokeWidth = 2.dp.toPx())
                }
                drawCircle(Color.White, radius = radius, center = center, style = Stroke(width = 2.dp.toPx()))
            }
        }
    }
}
