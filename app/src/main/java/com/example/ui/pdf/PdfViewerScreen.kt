package com.example.ui.pdf

import android.text.format.Formatter
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Redo
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.Brush
import androidx.compose.material.icons.filled.CenterFocusStrong
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Draw
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.PanTool
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.outlined.AutoFixOff
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Memory
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.FloatingActionButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.example.R
import com.example.engine.pdf.PdfTool
import com.example.ui.components.DocumentLoadingSkeleton
import com.example.ui.theme.AnnotHighlightMint
import com.example.ui.theme.AnnotHighlightRose
import com.example.ui.theme.AnnotHighlightSky
import com.example.ui.theme.AnnotHighlightYellow
import com.example.ui.theme.AnnotInkBlack
import com.example.ui.theme.AnnotInkBlue
import com.example.ui.theme.AnnotInkGreen
import com.example.ui.theme.AnnotInkRed
import kotlin.math.roundToInt

@Composable
fun PdfViewerScreen(
    uiState: PdfViewerUiState,
    viewModel: PdfViewerViewModel,
    onExitToHome: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    var showJumpDialog by remember { mutableStateOf(false) }
    var showClearDialog by remember { mutableStateOf(false) }
    var showDiagnosticsDialog by remember { mutableStateOf(false) }
    var canvasViewRef by remember { mutableStateOf<PdfCanvasView?>(null) }

    val openPdfLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            viewModel.openPdfUri(uri)
        }
    }

    val exitAction: () -> Unit = {
        viewModel.closeDocument()
        onExitToHome()
    }

    val backdropArgb = MaterialTheme.colorScheme.surfaceContainer.toArgb()
    val borderArgb = MaterialTheme.colorScheme.outline.toArgb()

    BackHandler { exitAction() }

    Box(modifier = modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        when (val loadState = uiState.loadState) {
            PdfLoadState.Idle,
            PdfLoadState.Loading -> {
                Column(modifier = Modifier.fillMaxSize()) {
                    PdfBackHeader(title = "Opening PDF…", onBack = exitAction)
                    DocumentLoadingSkeleton(
                        title = "Opening PDF",
                        subtitle = "Preparing native page renderer…",
                    )
                }
            }
            is PdfLoadState.Error -> {
                Column(modifier = Modifier.fillMaxSize()) {
                    PdfBackHeader(title = "PDF Viewer", onBack = exitAction)
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .padding(24.dp),
                        verticalArrangement = Arrangement.Center,
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text(
                            text = stringResource(R.string.msg_pdf_open_failed),
                            style = MaterialTheme.typography.titleLarge,
                            color = MaterialTheme.colorScheme.error,
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = loadState.message,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center,
                        )
                        Spacer(modifier = Modifier.height(24.dp))
                        Button(
                            onClick = { openPdfLauncher.launch(arrayOf("application/pdf")) },
                            shape = RoundedCornerShape(999.dp),
                            modifier = Modifier.testTag("retry_open_pdf_button"),
                        ) {
                            Icon(Icons.Filled.FolderOpen, contentDescription = null)
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(stringResource(R.string.action_open_pdf))
                        }
                    }
                }
            }
            is PdfLoadState.Ready -> {
                val meta = loadState.meta
                Column(modifier = Modifier.fillMaxSize()) {
                    // Compact document header bar with crisp circular Back button
                    Surface(
                        color = MaterialTheme.colorScheme.surface,
                        border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .statusBarsPadding()
                                .windowInsetsPadding(WindowInsets.displayCutout.only(WindowInsetsSides.Horizontal))
                                .padding(horizontal = 8.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            CircularBackButton(
                                testTag = "close_pdf_button",
                                onClick = exitAction,
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = meta.displayName,
                                    style = MaterialTheme.typography.titleSmall,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                val modeLabel = if (uiState.showAnnotationToolbar) "Annotate" else "Read View"
                                Text(
                                    text = "${meta.pageCount} pg · ${(uiState.zoomScale * 100).roundToInt()}% · $modeLabel",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (uiState.showAnnotationToolbar) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    },
                                )
                            }
                            IconButton(
                                onClick = { canvasViewRef?.resetZoom() },
                                modifier = Modifier.testTag("reset_zoom_button"),
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.CenterFocusStrong,
                                    contentDescription = stringResource(R.string.cd_zoom_reset),
                                    modifier = Modifier.size(20.dp),
                                )
                            }
                            IconButton(
                                onClick = {
                                    viewModel.refreshDiagnostics()
                                    showDiagnosticsDialog = true
                                },
                                modifier = Modifier.testTag("pdf_diagnostics_button"),
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.Info,
                                    contentDescription = stringResource(R.string.cd_doc_info),
                                    modifier = Modifier.size(20.dp),
                                )
                            }
                            if (uiState.showAnnotationToolbar) {
                                Surface(
                                    shape = CircleShape,
                                    color = MaterialTheme.colorScheme.primaryContainer,
                                    modifier = Modifier.padding(end = 4.dp),
                                ) {
                                    IconButton(
                                        onClick = { viewModel.toggleAnnotationToolbar() },
                                        modifier = Modifier.testTag("toggle_annot_toolbar_button"),
                                    ) {
                                        Icon(
                                            imageVector = Icons.Filled.Check,
                                            contentDescription = "Finish editing annotations",
                                            tint = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.size(20.dp),
                                        )
                                    }
                                }
                            }
                        }
                    }

                    // Pure Native Virtualized Canvas + Overlay Viewport
                    Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                        AndroidView(
                            modifier = Modifier
                                .fillMaxSize()
                                .testTag("pdf_canvas_view"),
                            factory = { ctx ->
                                PdfCanvasView(ctx).also { view ->
                                    view.onStrokeCommitted = { stroke -> viewModel.commitStroke(stroke) }
                                    view.onStrokeErased = { pIdx, id -> viewModel.eraseStroke(pIdx, id) }
                                    view.onViewportChanged = { page, count, zoom ->
                                        viewModel.onViewportChanged(page, count, zoom)
                                    }
                                    canvasViewRef = view
                                }
                            },
                            update = { view ->
                                view.bindThemeColors(backdropArgb, borderArgb)
                                view.bindDocument(viewModel.engine, meta)
                                view.updateAnnotations(uiState.annotations.strokesByPage)
                                view.updateToolConfig(
                                    tool = uiState.activeTool,
                                    inkColor = uiState.inkColorArgb,
                                    highlightColor = uiState.highlightColorArgb,
                                    inkWidthRatio = uiState.inkWidthRatio,
                                    highlightWidthRatio = uiState.highlightWidthRatio,
                                )
                            },
                        )

                        // Floating Page Jump Pill (top-end corner of viewport)
                        Surface(
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .padding(12.dp)
                                .minimumInteractiveComponentSize()
                                .clip(RoundedCornerShape(20.dp))
                                .clickable { showJumpDialog = true }
                                .testTag("page_jump_pill"),
                            color = MaterialTheme.colorScheme.inverseSurface.copy(alpha = 0.88f),
                            shape = RoundedCornerShape(20.dp),
                            tonalElevation = 4.dp,
                        ) {
                            Text(
                                text = "${uiState.currentPage + 1} / ${uiState.pageCount}",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.inverseOnSurface,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                            )
                        }

                        // Bottom Pencil FAB to enter Annotate / Edit mode from Read View
                        androidx.compose.animation.AnimatedVisibility(
                            visible = !uiState.showAnnotationToolbar,
                            enter = scaleIn() + fadeIn(),
                            exit = scaleOut() + fadeOut(),
                            modifier = Modifier
                                .align(Alignment.BottomEnd)
                                .navigationBarsPadding()
                                .padding(16.dp),
                        ) {
                            FloatingActionButton(
                                onClick = { viewModel.toggleAnnotationToolbar() },
                                shape = CircleShape,
                                containerColor = MaterialTheme.colorScheme.primary,
                                contentColor = MaterialTheme.colorScheme.onPrimary,
                                elevation = FloatingActionButtonDefaults.elevation(defaultElevation = 4.dp),
                                modifier = Modifier.testTag("toggle_annot_toolbar_button"),
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Edit,
                                    contentDescription = "Edit and annotate PDF",
                                    modifier = Modifier.size(24.dp),
                                )
                            }
                        }

                        // Contextual Floating Annotation Toolbar
                        androidx.compose.animation.AnimatedVisibility(
                            visible = uiState.showAnnotationToolbar,
                            enter = slideInVertically { it } + fadeIn(),
                            exit = slideOutVertically { it } + fadeOut(),
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .navigationBarsPadding()
                                .padding(horizontal = 12.dp, vertical = 12.dp),
                        ) {
                            AnnotationDock(
                                activeTool = uiState.activeTool,
                                inkColorArgb = uiState.inkColorArgb,
                                highlightColorArgb = uiState.highlightColorArgb,
                                inkWidthRatio = uiState.inkWidthRatio,
                                canUndo = uiState.annotations.canUndo,
                                canRedo = uiState.annotations.canRedo,
                                isDirty = uiState.annotations.isDirty,
                                hasPageStrokes = uiState.annotations.strokesForPage(uiState.currentPage).isNotEmpty(),
                                onSelectTool = viewModel::setTool,
                                onSelectInkColor = viewModel::setInkColor,
                                onSelectHighlightColor = viewModel::setHighlightColor,
                                onSelectInkWidth = viewModel::setInkWidth,
                                onUndo = viewModel::undo,
                                onRedo = viewModel::redo,
                                onSave = { viewModel.persistAnnotations(showFeedback = true) },
                                onRequestClearPage = { showClearDialog = true },
                            )
                        }
                    }
                }
            }
        }
    }

    if (showJumpDialog && uiState.pageCount > 0) {
        var input by remember { mutableStateOf((uiState.currentPage + 1).toString()) }
        AlertDialog(
            onDismissRequest = { showJumpDialog = false },
            title = { Text(stringResource(R.string.dialog_jump_title)) },
            text = {
                OutlinedTextField(
                    value = input,
                    onValueChange = { raw -> input = raw.filter { it.isDigit() } },
                    label = { Text("${stringResource(R.string.dialog_jump_hint)} (1–${uiState.pageCount})") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("page_jump_input"),
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        val target = (input.toIntOrNull() ?: (uiState.currentPage + 1))
                            .coerceIn(1, uiState.pageCount) - 1
                        canvasViewRef?.jumpToPage(target)
                        showJumpDialog = false
                    },
                    modifier = Modifier.testTag("page_jump_confirm"),
                ) {
                    Text(stringResource(R.string.action_go))
                }
            },
            dismissButton = {
                TextButton(onClick = { showJumpDialog = false }) {
                    Text(stringResource(R.string.action_cancel))
                }
            },
        )
    }

    if (showClearDialog) {
        AlertDialog(
            onDismissRequest = { showClearDialog = false },
            title = { Text(stringResource(R.string.dialog_clear_title)) },
            text = { Text(stringResource(R.string.dialog_clear_body)) },
            confirmButton = {
                Button(
                    onClick = {
                        viewModel.clearCurrentPageAnnotations()
                        showClearDialog = false
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                    ),
                    modifier = Modifier.testTag("clear_page_confirm"),
                ) {
                    Text(stringResource(R.string.action_clear))
                }
            },
            dismissButton = {
                TextButton(onClick = { showClearDialog = false }) {
                    Text(stringResource(R.string.action_cancel))
                }
            },
        )
    }

    if (showDiagnosticsDialog) {
        val diag = uiState.diagnostics
        AlertDialog(
            onDismissRequest = { showDiagnosticsDialog = false },
            title = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Outlined.Memory, contentDescription = null, tint = MaterialTheme.colorScheme.secondary)
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(stringResource(R.string.dialog_diagnostics_title))
                }
            },
            text = {
                if (diag != null) {
                    val used = Formatter.formatShortFileSize(context, diag.cacheUsedBytes)
                    val max = Formatter.formatShortFileSize(context, diag.cacheMaxBytes)
                    val size = Formatter.formatShortFileSize(context, diag.fileSizeBytes)
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        DiagnosticRow("Renderer", "android.graphics.pdf.PdfRenderer")
                        DiagnosticRow("File Size", size)
                        DiagnosticRow("Pages in RAM", "${diag.cachedPageCount} / ${diag.pageCount} (buffer ±${diag.bufferRadius})")
                        DiagnosticRow("LRU Bitmap Cache", "$used / $max")
                        DiagnosticRow("Cache Hits / Misses", "${diag.cacheHits} / ${diag.cacheMisses}")
                        DiagnosticRow("Sidecar Strokes", "${uiState.annotations.totalStrokeCount} (PDF untouched)")
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showDiagnosticsDialog = false }) {
                    Text(stringResource(R.string.action_done))
                }
            },
        )
    }
}

@Composable
private fun DiagnosticRow(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            text = value,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurface,
        )
    }
}

@Composable
private fun AnnotationDock(
    activeTool: PdfTool,
    inkColorArgb: Int,
    highlightColorArgb: Int,
    inkWidthRatio: Float,
    canUndo: Boolean,
    canRedo: Boolean,
    isDirty: Boolean,
    hasPageStrokes: Boolean,
    onSelectTool: (PdfTool) -> Unit,
    onSelectInkColor: (Int) -> Unit,
    onSelectHighlightColor: (Int) -> Unit,
    onSelectInkWidth: (Float) -> Unit,
    onUndo: () -> Unit,
    onRedo: () -> Unit,
    onSave: () -> Unit,
    onRequestClearPage: () -> Unit,
) {
    val inkSwatches = remember {
        listOf(AnnotInkBlack, AnnotInkBlue, AnnotInkRed, AnnotInkGreen)
    }
    val highlightSwatches = remember {
        listOf(AnnotHighlightYellow, AnnotHighlightMint, AnnotHighlightRose, AnnotHighlightSky)
    }
    val strokeWidths = remember {
        listOf(0.0028f to 6.dp, 0.0048f to 10.dp, 0.0085f to 14.dp)
    }

    Surface(
        shape = RoundedCornerShape(22.dp),
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.96f),
        tonalElevation = 6.dp,
        shadowElevation = 8.dp,
        border = BorderStroke(0.75.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.widthIn(max = 520.dp),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            // Contextual color & width row for Ink / Highlight
            AnimatedVisibility(visible = activeTool == PdfTool.INK || activeTool == PdfTool.HIGHLIGHT) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 6.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val palette = if (activeTool == PdfTool.HIGHLIGHT) highlightSwatches else inkSwatches
                    val selectedColor = if (activeTool == PdfTool.HIGHLIGHT) highlightColorArgb else inkColorArgb
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        palette.forEach { swatch ->
                            val argb = swatch.toArgb()
                            val isSelected = selectedColor == argb
                            Box(
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .size(28.dp)
                                    .clip(CircleShape)
                                    .background(swatch)
                                    .border(
                                        width = if (isSelected) 2.5.dp else 1.dp,
                                        color = if (isSelected) {
                                            MaterialTheme.colorScheme.primary
                                        } else {
                                            MaterialTheme.colorScheme.outline
                                        },
                                        shape = CircleShape,
                                    )
                                    .clickable {
                                        if (activeTool == PdfTool.HIGHLIGHT) {
                                            onSelectHighlightColor(argb)
                                        } else {
                                            onSelectInkColor(argb)
                                        }
                                    }
                                    .semantics {
                                        contentDescription = "Select stroke color"
                                    },
                                contentAlignment = Alignment.Center,
                            ) {
                                if (isSelected) {
                                    Icon(
                                        imageVector = Icons.Filled.Check,
                                        contentDescription = null,
                                        tint = if (activeTool == PdfTool.HIGHLIGHT) Color.Black else Color.White,
                                        modifier = Modifier.size(14.dp),
                                    )
                                }
                            }
                        }
                    }

                    if (activeTool == PdfTool.INK) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            strokeWidths.forEach { (ratio, dotSize) ->
                                val selected = kotlin.math.abs(inkWidthRatio - ratio) < 0.0005f
                                Box(
                                    modifier = Modifier
                                        .minimumInteractiveComponentSize()
                                        .size(30.dp)
                                        .clip(CircleShape)
                                        .background(
                                            if (selected) MaterialTheme.colorScheme.primaryContainer
                                            else Color.Transparent
                                        )
                                        .clickable { onSelectInkWidth(ratio) }
                                        .semantics { contentDescription = "Select pen width" },
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(dotSize)
                                            .clip(CircleShape)
                                            .background(Color(inkColorArgb)),
                                    )
                                }
                            }
                        }
                    }
                }
            }

            if (activeTool == PdfTool.INK || activeTool == PdfTool.HIGHLIGHT) {
                HorizontalDivider(
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                    color = MaterialTheme.colorScheme.outlineVariant,
                )
            }

            // Primary tool row
            Row(
                horizontalArrangement = Arrangement.spacedBy(2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                DockToolButton(
                    icon = Icons.Filled.PanTool,
                    label = stringResource(R.string.cd_tool_pan),
                    selected = activeTool == PdfTool.PAN,
                    testTag = "tool_pan_button",
                    onClick = { onSelectTool(PdfTool.PAN) },
                )
                DockToolButton(
                    icon = Icons.Filled.Draw,
                    label = stringResource(R.string.cd_tool_ink),
                    selected = activeTool == PdfTool.INK,
                    testTag = "tool_ink_button",
                    onClick = { onSelectTool(PdfTool.INK) },
                )
                DockToolButton(
                    icon = Icons.Filled.Brush,
                    label = stringResource(R.string.cd_tool_highlight),
                    selected = activeTool == PdfTool.HIGHLIGHT,
                    testTag = "tool_highlight_button",
                    onClick = { onSelectTool(PdfTool.HIGHLIGHT) },
                )
                DockToolButton(
                    icon = Icons.Outlined.AutoFixOff,
                    label = stringResource(R.string.cd_tool_eraser),
                    selected = activeTool == PdfTool.ERASER,
                    testTag = "tool_eraser_button",
                    onClick = { onSelectTool(PdfTool.ERASER) },
                )

                Box(
                    modifier = Modifier
                        .padding(horizontal = 4.dp)
                        .width(1.dp)
                        .height(24.dp)
                        .background(MaterialTheme.colorScheme.outlineVariant)
                )

                IconButton(
                    onClick = onUndo,
                    enabled = canUndo,
                    modifier = Modifier.testTag("annot_undo_button"),
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.Undo,
                        contentDescription = stringResource(R.string.cd_undo),
                        modifier = Modifier.size(20.dp),
                    )
                }
                IconButton(
                    onClick = onRedo,
                    enabled = canRedo,
                    modifier = Modifier.testTag("annot_redo_button"),
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.Redo,
                        contentDescription = stringResource(R.string.cd_redo),
                        modifier = Modifier.size(20.dp),
                    )
                }
                IconButton(
                    onClick = onRequestClearPage,
                    enabled = hasPageStrokes,
                    modifier = Modifier.testTag("annot_clear_button"),
                ) {
                    Icon(
                        imageVector = Icons.Filled.DeleteSweep,
                        contentDescription = stringResource(R.string.cd_clear_page_annotations),
                        modifier = Modifier.size(20.dp),
                    )
                }
                IconButton(
                    onClick = onSave,
                    modifier = Modifier.testTag("annot_save_button"),
                ) {
                    Icon(
                        imageVector = Icons.Filled.Save,
                        contentDescription = stringResource(R.string.cd_save_annotations),
                        tint = if (isDirty) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun DockToolButton(
    icon: ImageVector,
    label: String,
    selected: Boolean,
    testTag: String,
    onClick: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = if (selected) MaterialTheme.colorScheme.primaryContainer else Color.Transparent,
        modifier = Modifier
            .minimumInteractiveComponentSize()
            .testTag(testTag),
        onClick = onClick,
    ) {
        Box(
            modifier = Modifier.size(42.dp),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = if (selected) MaterialTheme.colorScheme.onPrimaryContainer
                else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}

@Composable
private fun CircularBackButton(
    testTag: String,
    onClick: () -> Unit,
) {
    Surface(
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        onClick = onClick,
        modifier = Modifier
            .minimumInteractiveComponentSize()
            .testTag(testTag),
    ) {
        Box(
            modifier = Modifier.size(38.dp),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                contentDescription = stringResource(R.string.cd_close_document),
                tint = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}

@Composable
private fun PdfBackHeader(
    title: String,
    onBack: () -> Unit,
) {
    Surface(
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .windowInsetsPadding(WindowInsets.displayCutout.only(WindowInsetsSides.Horizontal))
                .padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            CircularBackButton(testTag = "close_pdf_button", onClick = onBack)
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
