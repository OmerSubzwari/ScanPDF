package com.personal.scanpdf

import android.app.Activity
import android.content.ClipData
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material.icons.filled.Home
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.NavigationDrawerItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.google.mlkit.vision.documentscanner.GmsDocumentScannerOptions
import com.google.mlkit.vision.documentscanner.GmsDocumentScanning
import com.google.mlkit.vision.documentscanner.GmsDocumentScanningResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import sh.calvin.reorderable.ReorderableItem
import sh.calvin.reorderable.rememberReorderableLazyGridState
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            AppTheme {
                ScanScreen()
            }
        }
    }
}

/** Uses your phone's wallpaper colors on Android 12+, plain colors on older versions. */
@Composable
fun AppTheme(content: @Composable () -> Unit) {
    val context = LocalContext.current
    val dark = isSystemInDarkTheme()
    val colors = when {
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.S ->
            if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        dark -> darkColorScheme()
        else -> lightColorScheme()
    }
    MaterialTheme(colorScheme = colors, content = content)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ScanScreen(vm: ScanViewModel = viewModel()) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val drawerState = rememberDrawerState(DrawerValue.Closed)

    // Which document the rename / delete dialog is open for (null = no dialog).
    var renaming by remember { mutableStateOf<ScanDocument?>(null) }
    var deleting by remember { mutableStateOf<ScanDocument?>(null) }
    var settingsOpen by remember { mutableStateOf(false) }
    // The page open in the editor (its file name), or null.
    var editingFile by rememberSaveable { mutableStateOf<String?>(null) }

    // Google's document scanner. It runs inside Google Play services, so this app
    // needs no camera permission. FULL mode adds filters and stain/finger removal.
    val activity = LocalActivity.current
    val scanner = remember { scannerClient(pageLimit = null) }
    val retakeScanner = remember { scannerClient(pageLimit = 1) }
    val scanLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val scan = GmsDocumentScanningResult.fromActivityResultIntent(result.data)
            vm.onScanned(scan?.pages?.map { it.imageUri }.orEmpty())
        } else {
            vm.scanTarget = ScanTarget.Append
        }
    }
    fun startScan(target: ScanTarget) {
        if (activity == null) return
        vm.scanTarget = target
        val client = if (target is ScanTarget.Replace) retakeScanner else scanner
        client.getStartScanIntent(activity)
            .addOnSuccessListener { scanLauncher.launch(IntentSenderRequest.Builder(it).build()) }
            .addOnFailureListener { vm.showMessage("Scanner unavailable: ${it.message}") }
    }

    // System photo picker: the app only gets access to the images you tap.
    val pickImages = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia()) { uris ->
        if (uris.isNotEmpty() && vm.onHome) vm.newDocument() // From the home page: start a new document.
        vm.addPages(uris)
    }
    // System "Save as" screen: the app can only write the one file you create.
    val savePdf = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/pdf")) { uri ->
        if (uri != null) vm.exportPdf(uri)
    }

    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(vm.message) {
        vm.message?.let {
            snackbar.showSnackbar(it)
            vm.messageShown()
        }
    }
    LaunchedEffect(vm.removedPage) {
        if (vm.removedPage == null) return@LaunchedEffect
        val result = snackbar.showSnackbar("Page removed", actionLabel = "Undo", duration = SnackbarDuration.Short)
        if (result == SnackbarResult.ActionPerformed) vm.undoRemove() else vm.finishRemoval()
    }
    LaunchedEffect(vm.styleUndo) {
        val undo = vm.styleUndo ?: return@LaunchedEffect
        val pagesText = if (undo.pageCount == 1) "1 page" else "${undo.pageCount} pages"
        val result = snackbar.showSnackbar(
            "Applied ${undo.filterLabel} to $pagesText",
            actionLabel = "Undo",
            duration = SnackbarDuration.Long, // Undoes a change to every page, so give time to react.
        )
        if (result == SnackbarResult.ActionPerformed) vm.undoApplyStyle() else vm.styleUndoShown()
    }

    // When a PDF is ready to share, open Android's share menu with read access to just that file.
    LaunchedEffect(vm.shareFile) {
        vm.shareFile?.let { uri ->
            val send = Intent(Intent.ACTION_SEND).apply {
                type = "application/pdf"
                putExtra(Intent.EXTRA_STREAM, uri)
                clipData = ClipData.newRawUri(null, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            context.startActivity(Intent.createChooser(send, null))
            vm.shareHandled()
        }
    }

    val doc = vm.current
    val pages = doc?.pages.orEmpty()
    val editingIndex = pages.indexOfFirst { it.file == editingFile }

    if (doc != null && editingIndex >= 0) {
        val page = pages[editingIndex]
        key(page.file) {
            PageEditor(
                uri = vm.pageUri(doc, page),
                page = page,
                pageNumber = editingIndex + 1,
                onCancel = { editingFile = null },
                onDone = { edits ->
                    vm.updateEdits(page.file, edits)
                    editingFile = null
                },
                onRetake = {
                    editingFile = null
                    startScan(ScanTarget.Replace(page.file))
                },
                onApplyToAll = { edits ->
                    vm.applyStyleToAll(page.file, edits)
                    editingFile = null
                },
            )
        }
        return
    }

    // Back: close the sidebar first, then go from a document back to the home page.
    BackHandler(enabled = drawerState.isOpen) { scope.launch { drawerState.close() } }
    BackHandler(enabled = !drawerState.isOpen && !vm.onHome) { vm.goHome() }

    val onHome = vm.onHome

    ModalNavigationDrawer(
        drawerState = drawerState,
        drawerContent = {
            DocumentsDrawer(
                documents = vm.documents,
                currentId = if (onHome) null else vm.currentId,
                isHome = onHome,
                enabled = !vm.isBusy,
                onHome = {
                    vm.goHome()
                    scope.launch { drawerState.close() }
                },
                onNew = {
                    vm.newDocument()
                    scope.launch { drawerState.close() }
                },
                onOpen = {
                    vm.openDocument(it.id)
                    scope.launch { drawerState.close() }
                },
                onRename = { renaming = it },
                onDelete = { deleting = it },
                onSettings = {
                    settingsOpen = true
                    scope.launch { drawerState.close() }
                },
            )
        },
    ) {
        Box(Modifier.fillMaxSize()) {
            Scaffold(
                topBar = {
                    TopAppBar(
                        navigationIcon = {
                            IconButton(onClick = { scope.launch { drawerState.open() } }) {
                                Icon(Icons.Filled.Menu, contentDescription = "Documents")
                            }
                        },
                        title = {
                            if (onHome) {
                                Column {
                                    Text("ScanPDF")
                                    Text(
                                        documentCount(vm.documents.size),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            } else {
                                // Tap the name to rename the document.
                                Column(Modifier.clickable(enabled = doc != null && !vm.isBusy) { renaming = doc }) {
                                    Text(doc?.name ?: "New document", maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    if (doc != null) {
                                        Text(
                                            pageCount(pages.size),
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                }
                            }
                        },
                        actions = {
                            if (!onHome) {
                                IconButton(onClick = vm::sharePdf, enabled = pages.isNotEmpty() && !vm.isBusy) {
                                    Icon(Icons.Filled.Share, contentDescription = "Share PDF")
                                }
                                if (doc != null) {
                                    DocumentMenu(
                                        enabled = !vm.isBusy,
                                        onRename = { renaming = doc },
                                        onDelete = { deleting = doc },
                                    )
                                }
                            }
                        },
                    )
                },
                snackbarHost = { SnackbarHost(snackbar) },
                bottomBar = {
                    Column(
                        modifier = Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Button(
                            onClick = { startScan(if (onHome) ScanTarget.NewDocument else ScanTarget.Append) },
                            enabled = !vm.isBusy,
                            modifier = Modifier.fillMaxWidth().height(52.dp),
                        ) { Text("Scan") }
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            OutlinedButton(
                                onClick = { pickImages.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
                                enabled = !vm.isBusy,
                                modifier = Modifier.weight(1f),
                            ) { Text("Add images") }

                            if (!onHome) {
                                OutlinedButton(
                                    onClick = { doc?.let { savePdf.launch(vm.pdfFileName(it)) } },
                                    enabled = pages.isNotEmpty() && !vm.isBusy,
                                    modifier = Modifier.weight(1f),
                                ) { Text("Save to phone") }
                            }
                        }
                    }
                },
            ) { padding ->
                Box(Modifier.fillMaxSize().padding(padding)) {
                    when {
                        onHome && vm.documents.isEmpty() -> EmptyState(
                            title = "No documents yet",
                            text = "Tap Scan to start your first document, or add images from your gallery.",
                            modifier = Modifier.align(Alignment.Center).padding(32.dp),
                        )
                        onHome -> HomeGrid(
                            vm = vm,
                            onOpen = { vm.openDocument(it.id) },
                            onRename = { renaming = it },
                            onDelete = { deleting = it },
                        )
                        doc == null || pages.isEmpty() -> EmptyState(
                            title = "No pages yet",
                            text = "Scan a document or add images from your gallery. You can scan several pages in one go.",
                            modifier = Modifier.align(Alignment.Center).padding(32.dp),
                        )
                        else -> PageGrid(
                            vm = vm,
                            doc = doc,
                            onOpen = { editingFile = it.file },
                            onScanAfter = { startScan(ScanTarget.InsertAfter(it.file)) },
                        )
                    }
                    if (vm.isBusy) LinearProgressIndicator(Modifier.fillMaxWidth().align(Alignment.TopCenter))
                }
            }
        }
    }

    renaming?.let { target ->
        RenameDialog(
            initial = target.name,
            onDismiss = { renaming = null },
            onConfirm = { newName ->
                vm.rename(target.id, newName)
                renaming = null
            },
        )
    }

    if (settingsOpen) {
        SettingsDialog(
            quality = vm.quality,
            onQualityChange = vm::changeQuality,
            defaultFilter = vm.defaultFilter,
            onDefaultFilterChange = vm::changeDefaultFilter,
            onDismiss = { settingsOpen = false },
        )
    }

    deleting?.let { target ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text("Delete \"${target.name}\"?") },
            text = { Text("Its pages will be removed from the app. PDFs you saved to your phone are not affected.") },
            confirmButton = {
                TextButton(onClick = {
                    vm.deleteDocument(target.id)
                    deleting = null
                }) { Text("Delete") }
            },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text("Cancel") } },
        )
    }
}

private fun scannerClient(pageLimit: Int?) = GmsDocumentScanning.getClient(
    GmsDocumentScannerOptions.Builder()
        .setScannerMode(GmsDocumentScannerOptions.SCANNER_MODE_FULL)
        .setGalleryImportAllowed(true)
        .setResultFormats(GmsDocumentScannerOptions.RESULT_FORMAT_JPEG)
        .apply { if (pageLimit != null) setPageLimit(pageLimit) }
        .build()
)

private fun pageCount(n: Int) = if (n == 1) "1 page" else "$n pages"

private fun documentCount(n: Int) = if (n == 1) "1 document" else "$n documents"

@Composable
private fun EmptyState(title: String, text: String, modifier: Modifier) {
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(title, style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.height(8.dp))
        Text(
            text,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
    }
}

/** Home page: every document as a card showing its first page, newest first. */
@Composable
private fun HomeGrid(
    vm: ScanViewModel,
    onOpen: (ScanDocument) -> Unit,
    onRename: (ScanDocument) -> Unit,
    onDelete: (ScanDocument) -> Unit,
) {
    LazyVerticalGrid(
        columns = GridCells.Fixed(2),
        contentPadding = PaddingValues(16.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier.fillMaxSize(),
    ) {
        items(vm.documents, key = { it.id }) { doc ->
            val first = doc.pages.firstOrNull()
            Column {
                Surface(
                    onClick = { onOpen(doc) },
                    enabled = !vm.isBusy,
                    shape = RoundedCornerShape(8.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHighest,
                    shadowElevation = 1.dp,
                    modifier = Modifier.fillMaxWidth().aspectRatio(0.72f),
                ) {
                    if (first != null) {
                        PageImage(vm.pageUri(doc, first), first.edits, Modifier.fillMaxSize().padding(6.dp))
                    } else {
                        Box(contentAlignment = Alignment.Center) {
                            Text("Empty", color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(start = 4.dp)) {
                    Column(Modifier.weight(1f)) {
                        Text(doc.name, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(
                            pageCount(doc.pages.size),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    DocumentMenu(enabled = !vm.isBusy, onRename = { onRename(doc) }, onDelete = { onDelete(doc) })
                }
            }
        }
    }
}

/** Pages in a 2-column grid. Tap to edit, long-press and drag to reorder. */
@Composable
private fun PageGrid(
    vm: ScanViewModel,
    doc: ScanDocument,
    onOpen: (Page) -> Unit,
    onScanAfter: (Page) -> Unit,
) {
    val haptics = LocalHapticFeedback.current
    val gridState = rememberLazyGridState()
    val reorderState = rememberReorderableLazyGridState(gridState) { from, to ->
        vm.movePage(from.index, to.index)
    }
    LazyVerticalGrid(
        columns = GridCells.Fixed(2),
        state = gridState,
        contentPadding = PaddingValues(16.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier.fillMaxSize(),
    ) {
        itemsIndexed(doc.pages, key = { _, page -> page.file }) { index, page ->
            ReorderableItem(reorderState, key = page.file) { isDragging ->
                PageTile(
                    number = index + 1,
                    uri = vm.pageUri(doc, page),
                    edits = page.edits,
                    isDragging = isDragging,
                    enabled = !vm.isBusy,
                    dragHandle = Modifier.longPressDraggableHandle(
                        enabled = !vm.isBusy,
                        onDragStarted = { haptics.performHapticFeedback(HapticFeedbackType.LongPress) },
                    ),
                    onOpen = { onOpen(page) },
                    onScanAfter = { onScanAfter(page) },
                    onRemove = { vm.removePage(page.file) },
                )
            }
        }
    }
}

@Composable
private fun PageTile(
    number: Int,
    uri: Uri,
    edits: PageEdits,
    isDragging: Boolean,
    enabled: Boolean,
    dragHandle: Modifier,
    onOpen: () -> Unit,
    onScanAfter: () -> Unit,
    onRemove: () -> Unit,
) {
    val elevation by animateDpAsState(if (isDragging) 8.dp else 1.dp, label = "page elevation")
    Column {
        Surface(
            onClick = onOpen,
            enabled = enabled,
            shape = RoundedCornerShape(8.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHighest,
            shadowElevation = elevation,
            modifier = dragHandle.fillMaxWidth().aspectRatio(0.72f),
        ) {
            PageImage(uri, edits, Modifier.fillMaxSize().padding(6.dp))
        }
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(start = 4.dp)) {
            Text(
                "$number",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f),
            )
            PageMenu(enabled, onEdit = onOpen, onScanAfter = onScanAfter, onRemove = onRemove)
        }
    }
}

/** A page image with its edits applied. Keeps showing the old image while a new one renders. */
@Composable
private fun PageImage(uri: Uri, edits: PageEdits, modifier: Modifier) {
    val resolver = LocalContext.current.contentResolver
    var image by remember(uri) { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(uri, edits) {
        image = withContext(Dispatchers.IO) {
            runCatching { PageRenderer.render(resolver, uri, edits, maxSide = 500).asImageBitmap() }.getOrNull()
        }
    }
    Box(modifier) {
        image?.let { Image(it, contentDescription = null, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize()) }
    }
}

@Composable
private fun PageMenu(enabled: Boolean, onEdit: () -> Unit, onScanAfter: () -> Unit, onRemove: () -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { open = true }, enabled = enabled) {
            Icon(Icons.Filled.MoreVert, contentDescription = "Page options")
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            DropdownMenuItem(text = { Text("Edit") }, onClick = { open = false; onEdit() })
            DropdownMenuItem(text = { Text("Scan and insert after") }, onClick = { open = false; onScanAfter() })
            DropdownMenuItem(text = { Text("Remove") }, onClick = { open = false; onRemove() })
        }
    }
}

/** The sidebar: "New document" plus every document, grouped by when it was last edited. */
@Composable
private fun DocumentsDrawer(
    documents: List<ScanDocument>,
    currentId: String?,
    isHome: Boolean,
    enabled: Boolean,
    onHome: () -> Unit,
    onNew: () -> Unit,
    onOpen: (ScanDocument) -> Unit,
    onRename: (ScanDocument) -> Unit,
    onDelete: (ScanDocument) -> Unit,
    onSettings: () -> Unit,
) {
    ModalDrawerSheet {
        Text("ScanPDF", style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(24.dp))
        NavigationDrawerItem(
            label = { Text("Home") },
            icon = { Icon(Icons.Filled.Home, contentDescription = null) },
            selected = isHome,
            onClick = onHome,
            modifier = Modifier.padding(horizontal = 12.dp),
        )
        NavigationDrawerItem(
            label = { Text("New document") },
            icon = { Icon(Icons.Filled.Add, contentDescription = null) },
            selected = false,
            onClick = onNew,
            modifier = Modifier.padding(horizontal = 12.dp),
        )
        HorizontalDivider(Modifier.padding(horizontal = 24.dp, vertical = 8.dp))
        if (documents.isEmpty()) {
            Text(
                "No documents yet",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 28.dp, vertical = 8.dp),
            )
        }
        val today = LocalDate.now()
        // Documents are already newest first, so groups come out in the right order too.
        val groups = documents.groupBy { dateGroup(it.updated, today) }
        LazyColumn(contentPadding = PaddingValues(bottom = 16.dp), modifier = Modifier.weight(1f)) {
            groups.forEach { (label, docs) ->
                item(key = "header $label") {
                    Text(
                        label,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(start = 28.dp, top = 12.dp, bottom = 4.dp),
                    )
                }
                items(docs, key = { it.id }) { doc ->
                    NavigationDrawerItem(
                        label = {
                            Column {
                                Text(doc.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(
                                    pageCount(doc.pages.size),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        },
                        selected = doc.id == currentId,
                        onClick = { onOpen(doc) },
                        badge = {
                            DocumentMenu(enabled = enabled, onRename = { onRename(doc) }, onDelete = { onDelete(doc) })
                        },
                        modifier = Modifier.padding(horizontal = 12.dp),
                    )
                }
            }
        }
        HorizontalDivider(Modifier.padding(horizontal = 24.dp))
        NavigationDrawerItem(
            label = { Text("Settings") },
            icon = { Icon(Icons.Filled.Settings, contentDescription = null) },
            selected = false,
            onClick = onSettings,
            modifier = Modifier.padding(12.dp),
        )
    }
}

@Composable
private fun SettingsDialog(
    quality: PdfQuality,
    onQualityChange: (PdfQuality) -> Unit,
    defaultFilter: PageFilter,
    onDefaultFilterChange: (PageFilter) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val version = remember { context.packageManager.getPackageInfo(context.packageName, 0).versionName }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Settings") },
        text = {
            // Scrolls: with the filter list the dialog can be taller than a small screen.
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text("PDF quality", style = MaterialTheme.typography.titleSmall)
                Spacer(Modifier.height(4.dp))
                PdfQuality.entries.forEach { option ->
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .selectable(selected = option == quality, role = Role.RadioButton) { onQualityChange(option) }
                            .padding(vertical = 8.dp),
                    ) {
                        RadioButton(selected = option == quality, onClick = null)
                        Column(Modifier.padding(start = 12.dp)) {
                            Text(option.label)
                            Text(
                                option.description,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }

                Text("Default filter", style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 12.dp))
                Text(
                    "New documents start with this filter",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(4.dp))
                PageFilter.entries.forEach { option ->
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .selectable(selected = option == defaultFilter, role = Role.RadioButton) { onDefaultFilterChange(option) }
                            .padding(vertical = 8.dp),
                    ) {
                        RadioButton(selected = option == defaultFilter, onClick = null)
                        Text(option.label, modifier = Modifier.padding(start = 12.dp))
                    }
                }

                Text(
                    "ScanPDF v$version",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 16.dp),
                )
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Done") } },
    )
}

private fun dateGroup(millis: Long, today: LocalDate): String {
    val day = Instant.ofEpochMilli(millis).atZone(ZoneId.systemDefault()).toLocalDate()
    val daysAgo = ChronoUnit.DAYS.between(day, today)
    return when {
        daysAgo <= 0 -> "Today"
        daysAgo == 1L -> "Yesterday"
        daysAgo <= 7 -> "Previous 7 days"
        daysAgo <= 30 -> "Previous 30 days"
        else -> "Older"
    }
}

/** The ⋮ button with Rename and Delete. */
@Composable
private fun DocumentMenu(enabled: Boolean, onRename: () -> Unit, onDelete: () -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { open = true }, enabled = enabled) {
            Icon(Icons.Filled.MoreVert, contentDescription = "More options")
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            DropdownMenuItem(text = { Text("Rename") }, onClick = { open = false; onRename() })
            DropdownMenuItem(text = { Text("Delete") }, onClick = { open = false; onDelete() })
        }
    }
}

@Composable
private fun RenameDialog(initial: String, onDismiss: () -> Unit, onConfirm: (String) -> Unit) {
    var text by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Rename") },
        text = {
            OutlinedTextField(value = text, onValueChange = { text = it }, singleLine = true, label = { Text("Name") })
        },
        confirmButton = { TextButton(onClick = { onConfirm(text) }, enabled = text.isNotBlank()) { Text("Save") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
