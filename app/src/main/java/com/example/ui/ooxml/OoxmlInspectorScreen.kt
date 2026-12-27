package com.example.ui.ooxml

import android.text.format.Formatter
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.FormatAlignLeft
import androidx.compose.material.icons.automirrored.filled.FormatAlignRight
import androidx.compose.material.icons.automirrored.filled.Redo
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.Article
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.FontDownload
import androidx.compose.material.icons.filled.FormatAlignCenter
import androidx.compose.material.icons.filled.FormatBold
import androidx.compose.material.icons.filled.FormatItalic
import androidx.compose.material.icons.filled.FormatUnderlined
import androidx.compose.material.icons.filled.GridOn
import androidx.compose.material.icons.filled.Keyboard
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.ViewAgenda
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.FloatingActionButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.example.R
import com.example.engine.editor.EditorCaret
import com.example.engine.editor.FormatToggle
import com.example.engine.layout.LayoutMode
import com.example.engine.ooxml.DocNode
import com.example.engine.ooxml.InlineNode
import com.example.engine.ooxml.TextAlignment
import com.example.ui.components.DocumentLoadingSkeleton
import com.example.ui.theme.JetBrainsMono
import kotlin.math.roundToInt

private const val DOCX_MIME = "application/vnd.openxmlformats-officedocument.wordprocessingml.document"

@Composable
fun OoxmlInspectorScreen(
    uiState: OoxmlInspectorUiState,
    viewModel: OoxmlInspectorViewModel,
    onExitToHome: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    var editingParagraph by remember { mutableStateOf<DocNode.Paragraph?>(null) }
    var editorViewRef by remember { mutableStateOf<DocxEditorView?>(null) }

    val saveDocxLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument(DOCX_MIME)
    ) { uri ->
        if (uri != null) viewModel.saveLosslessCopyToUri(uri)
    }

    val exitAction: () -> Unit = {
        editorViewRef?.hideKeyboard()
        viewModel.closeDocument()
        onExitToHome()
    }

    BackHandler { exitAction() }

    val backdropArgb = MaterialTheme.colorScheme.surfaceContainer.toArgb()

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
        when (val loadState = uiState.loadState) {
            DocxLoadState.Idle,
            DocxLoadState.Loading -> {
                Column(modifier = Modifier.fillMaxSize()) {
                    DocxBackHeader(title = "Opening document…", onBack = exitAction)
                    DocumentLoadingSkeleton(
                        title = "Opening document",
                        subtitle = "Streaming OOXML & measuring layout…",
                    )
                }
            }
            is DocxLoadState.Error -> {
                Column(modifier = Modifier.fillMaxSize()) {
                    DocxBackHeader(title = "Document Viewer", onBack = exitAction)
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .padding(24.dp),
                        verticalArrangement = Arrangement.Center,
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text(
                            text = stringResource(R.string.msg_docx_error),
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
                        Button(onClick = exitAction, shape = RoundedCornerShape(999.dp)) {
                            Text("Back to Home")
                        }
                    }
                }
            }
            is DocxLoadState.Ready -> {
                val doc = loadState.document
                val snap = uiState.layoutSnapshot
                val session = uiState.editorSession
                val activeRunStyle = session?.activeRunStyle()
                val activeAlign = session?.activeParagraph()?.style?.alignment ?: TextAlignment.START

                Column(modifier = Modifier.fillMaxSize().imePadding()) {
                    // Clean porcelain top toolbar with circular Back button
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
                            Surface(
                                shape = CircleShape,
                                color = MaterialTheme.colorScheme.surface,
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                                onClick = exitAction,
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .testTag("close_docx_button"),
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
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = doc.displayName,
                                    style = MaterialTheme.typography.titleSmall,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                val sizeStr = Formatter.formatShortFileSize(context, doc.fileSizeBytes)
                                val pageStr = snap?.let { "${it.pageCount} pg" } ?: "—"
                                val modeStr = if (uiState.isEditMode) "Editing" else "Read View"
                                Text(
                                    text = "$sizeStr · $pageStr · $modeStr",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (uiState.isEditMode) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    },
                                )
                            }
                            IconButton(
                                onClick = { viewModel.toggleLayoutMode() },
                                modifier = Modifier.testTag("toggle_reflow_button"),
                            ) {
                                Icon(
                                    imageVector = if (uiState.layoutMode == LayoutMode.PAGINATED) {
                                        Icons.Filled.Article
                                    } else {
                                        Icons.Filled.ViewAgenda
                                    },
                                    contentDescription = "Toggle Paginated or Reflow mode",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(20.dp),
                                )
                            }
                            if (uiState.isEditMode || loadState.isDirty) {
                                IconButton(
                                    onClick = {
                                        val baseName = doc.displayName.removeSuffix(".docx")
                                        saveDocxLauncher.launch("${baseName}_edited.docx")
                                    },
                                    enabled = !uiState.isSaving,
                                    modifier = Modifier.testTag("save_docx_button"),
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.Save,
                                        contentDescription = "Save DOCX copy",
                                        tint = if (loadState.isDirty) {
                                            MaterialTheme.colorScheme.tertiary
                                        } else {
                                            MaterialTheme.colorScheme.primary
                                        },
                                        modifier = Modifier.size(20.dp),
                                    )
                                }
                            }
                            if (uiState.isEditMode) {
                                Surface(
                                    shape = CircleShape,
                                    color = MaterialTheme.colorScheme.primaryContainer,
                                    modifier = Modifier.padding(end = 4.dp),
                                ) {
                                    IconButton(
                                        onClick = {
                                            editorViewRef?.hideKeyboard()
                                            viewModel.toggleEditMode()
                                        },
                                        modifier = Modifier.testTag("toggle_docx_edit_button"),
                                    ) {
                                        Icon(
                                            imageVector = Icons.Filled.Check,
                                            contentDescription = "Finish editing document",
                                            tint = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.size(20.dp),
                                        )
                                    }
                                }
                            }
                        }
                    }

                    if (uiState.isSaving) {
                        LinearProgressIndicator(
                            modifier = Modifier.fillMaxWidth(),
                            strokeCap = StrokeCap.Round,
                            color = MaterialTheme.colorScheme.primary,
                            trackColor = MaterialTheme.colorScheme.outline,
                        )
                    }

                    // Compact Editor | AST switcher + live font/relayout telemetry (shown only in Edit mode)
                    AnimatedVisibility(visible = uiState.isEditMode) {
                        Column {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(MaterialTheme.colorScheme.surface)
                                    .padding(horizontal = 16.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                SingleChoiceSegmentedButtonRow(modifier = Modifier.width(196.dp)) {
                                    SegmentedButton(
                                        selected = uiState.activeSubTab == OoxmlViewTab.EDITOR,
                                        onClick = { viewModel.setSubTab(OoxmlViewTab.EDITOR) },
                                        shape = SegmentedButtonDefaults.itemShape(0, 2),
                                        modifier = Modifier.testTag("subtab_editor"),
                                    ) {
                                        Text("Editor", maxLines = 1)
                                    }
                                    SegmentedButton(
                                        selected = uiState.activeSubTab == OoxmlViewTab.AST,
                                        onClick = {
                                            editorViewRef?.hideKeyboard()
                                            viewModel.setSubTab(OoxmlViewTab.AST)
                                        },
                                        shape = SegmentedButtonDefaults.itemShape(1, 2),
                                        modifier = Modifier.testTag("subtab_ast"),
                                    ) {
                                        Text("AST", maxLines = 1)
                                    }
                                }

                                if (snap != null) {
                                    Row(
                                        modifier = Modifier
                                            .weight(1f)
                                            .horizontalScroll(rememberScrollState()),
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        val st = snap.stats
                                        TelemetryPill(
                                            label = if (st.isIncremental) {
                                                "${st.measuredNodes}/${st.totalNodes} · ${"%.1f".format(st.durationMs)}ms"
                                            } else {
                                                "${st.measuredNodes} blk · ${"%.1f".format(st.durationMs)}ms"
                                            },
                                            isHighlight = st.isIncremental,
                                        )
                                        snap.fontSubstitutions.entries.forEach { (req, mapped) ->
                                            TelemetryPill(
                                                label = "$req→${mapped.substringBefore(" (")}",
                                                isFont = true,
                                            )
                                        }
                                    }
                                }
                            }
                            HorizontalDivider(color = MaterialTheme.colorScheme.outline)
                        }
                    }

                    if (!uiState.isEditMode || uiState.activeSubTab == OoxmlViewTab.EDITOR) {
                        // Pure Native Read/Edit Canvas View (Module 4)
                        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                            AndroidView(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .testTag("docx_editor_canvas"),
                                factory = { ctx ->
                                    DocxEditorView(ctx).also { view ->
                                        view.onCaretPlaced = { viewModel.placeCaret(it) }
                                        view.onInsertText = { viewModel.insertTextAtCaret(it) }
                                        view.onDeleteBackward = { viewModel.deleteBackward(it) }
                                        view.onMoveCaretHorizontal = { viewModel.moveCaretHorizontal(it) }
                                        editorViewRef = view
                                    }
                                },
                                update = { view ->
                                    view.bindThemeBackdrop(backdropArgb)
                                    view.setEditable(uiState.isEditMode)
                                    view.bindSnapshotAndCaret(
                                        nextSnapshot = snap,
                                        nextCaret = session?.caret ?: EditorCaret("", 0),
                                    )
                                },
                            )

                            // Bottom Pencil FAB to enter Edit mode from Read View
                            androidx.compose.animation.AnimatedVisibility(
                                visible = !uiState.isEditMode,
                                enter = scaleIn() + fadeIn(),
                                exit = scaleOut() + fadeOut(),
                                modifier = Modifier
                                    .align(Alignment.BottomEnd)
                                    .navigationBarsPadding()
                                    .padding(16.dp),
                            ) {
                                FloatingActionButton(
                                    onClick = { viewModel.toggleEditMode() },
                                    shape = CircleShape,
                                    containerColor = MaterialTheme.colorScheme.primary,
                                    contentColor = MaterialTheme.colorScheme.onPrimary,
                                    elevation = FloatingActionButtonDefaults.elevation(defaultElevation = 4.dp),
                                    modifier = Modifier.testTag("toggle_docx_edit_button"),
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.Edit,
                                        contentDescription = "Edit document",
                                        modifier = Modifier.size(24.dp),
                                    )
                                }
                            }
                        }

                        // Contextual Bottom Formatting Toolbar (shown only while editing)
                        AnimatedVisibility(visible = uiState.isEditMode) {
                            EditorFormatToolbar(
                                isBold = activeRunStyle?.bold == true,
                                isItalic = activeRunStyle?.italic == true,
                                isUnderline = activeRunStyle?.underline == true,
                                alignment = activeAlign,
                                canUndo = session?.canUndo == true,
                                canRedo = session?.canRedo == true,
                                onToggleFormat = viewModel::toggleFormat,
                                onSetAlignment = viewModel::setAlignment,
                                onUndo = viewModel::undo,
                                onRedo = viewModel::redo,
                                onShowKeyboard = { editorViewRef?.showKeyboard() },
                            )
                        }
                    } else {
                        // Virtualized AST / RawXml Inspector
                        LazyColumn(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxWidth()
                                .background(MaterialTheme.colorScheme.surfaceContainer)
                                .testTag("docx_ast_list"),
                            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            items(doc.body, key = { it.id }) { node ->
                                when (node) {
                                    is DocNode.Paragraph -> ParagraphAstCard(
                                        node = node,
                                        onEdit = { editingParagraph = node },
                                    )
                                    is DocNode.Table -> TableAstCard(node = node)
                                    is DocNode.RawXmlNode -> RawXmlAstCard(
                                        node = node,
                                        expanded = node.id in uiState.expandedRawIds,
                                        onToggle = { viewModel.toggleRawXmlExpanded(node.id) },
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    val toEdit = editingParagraph
    if (toEdit != null) {
        var draft by remember(toEdit.id) { mutableStateOf(toEdit.plainText) }
        AlertDialog(
            onDismissRequest = { editingParagraph = null },
            containerColor = MaterialTheme.colorScheme.surface,
            title = { Text(stringResource(R.string.dialog_edit_paragraph)) },
            text = {
                OutlinedTextField(
                    value = draft,
                    onValueChange = { draft = it },
                    label = { Text(toEdit.style.styleName ?: toEdit.style.styleId ?: "Paragraph") },
                    minLines = 3,
                    maxLines = 8,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("edit_paragraph_input"),
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        viewModel.updateParagraphText(toEdit.id, draft)
                        editingParagraph = null
                    },
                    modifier = Modifier.testTag("edit_paragraph_confirm"),
                ) {
                    Text(stringResource(R.string.action_save))
                }
            },
            dismissButton = {
                TextButton(onClick = { editingParagraph = null }) {
                    Text(stringResource(R.string.action_cancel))
                }
            },
        )
    }
}

@Composable
private fun EditorFormatToolbar(
    isBold: Boolean,
    isItalic: Boolean,
    isUnderline: Boolean,
    alignment: TextAlignment,
    canUndo: Boolean,
    canRedo: Boolean,
    onToggleFormat: (FormatToggle) -> Unit,
    onSetAlignment: (TextAlignment) -> Unit,
    onUndo: () -> Unit,
    onRedo: () -> Unit,
    onShowKeyboard: () -> Unit,
) {
    Surface(
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(0.75.dp, MaterialTheme.colorScheme.outline),
        shadowElevation = 4.dp,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .windowInsetsPadding(WindowInsets.displayCutout.only(WindowInsetsSides.Horizontal))
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            FormatChipButton(
                icon = Icons.Filled.FormatBold,
                label = "Bold",
                selected = isBold,
                testTag = "format_bold_button",
                onClick = { onToggleFormat(FormatToggle.BOLD) },
            )
            FormatChipButton(
                icon = Icons.Filled.FormatItalic,
                label = "Italic",
                selected = isItalic,
                testTag = "format_italic_button",
                onClick = { onToggleFormat(FormatToggle.ITALIC) },
            )
            FormatChipButton(
                icon = Icons.Filled.FormatUnderlined,
                label = "Underline",
                selected = isUnderline,
                testTag = "format_underline_button",
                onClick = { onToggleFormat(FormatToggle.UNDERLINE) },
            )

            ToolbarDivider()

            FormatChipButton(
                icon = Icons.AutoMirrored.Filled.FormatAlignLeft,
                label = "Align left",
                selected = alignment == TextAlignment.START,
                testTag = "align_left_button",
                onClick = { onSetAlignment(TextAlignment.START) },
            )
            FormatChipButton(
                icon = Icons.Filled.FormatAlignCenter,
                label = "Align center",
                selected = alignment == TextAlignment.CENTER,
                testTag = "align_center_button",
                onClick = { onSetAlignment(TextAlignment.CENTER) },
            )
            FormatChipButton(
                icon = Icons.AutoMirrored.Filled.FormatAlignRight,
                label = "Align right",
                selected = alignment == TextAlignment.END,
                testTag = "align_right_button",
                onClick = { onSetAlignment(TextAlignment.END) },
            )

            ToolbarDivider()

            IconButton(
                onClick = onUndo,
                enabled = canUndo,
                modifier = Modifier.testTag("editor_undo_button"),
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.Undo,
                    contentDescription = "Undo edit",
                    modifier = Modifier.size(20.dp),
                )
            }
            IconButton(
                onClick = onRedo,
                enabled = canRedo,
                modifier = Modifier.testTag("editor_redo_button"),
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.Redo,
                    contentDescription = "Redo edit",
                    modifier = Modifier.size(20.dp),
                )
            }
            IconButton(
                onClick = onShowKeyboard,
                modifier = Modifier.testTag("editor_keyboard_button"),
            ) {
                Icon(
                    imageVector = Icons.Filled.Keyboard,
                    contentDescription = "Show keyboard",
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(20.dp),
                )
            }
        }
    }
}

@Composable
private fun ToolbarDivider() {
    Box(
        modifier = Modifier
            .padding(horizontal = 4.dp)
            .width(1.dp)
            .height(22.dp)
            .background(MaterialTheme.colorScheme.outline)
    )
}

@Composable
private fun FormatChipButton(
    icon: ImageVector,
    label: String,
    selected: Boolean,
    testTag: String,
    onClick: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = if (selected) MaterialTheme.colorScheme.primaryContainer else Color.Transparent,
        modifier = Modifier
            .minimumInteractiveComponentSize()
            .testTag(testTag),
        onClick = onClick,
    ) {
        Box(
            modifier = Modifier.size(40.dp),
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
private fun TelemetryPill(
    label: String,
    isHighlight: Boolean = false,
    isFont: Boolean = false,
) {
    val bg = when {
        isHighlight -> MaterialTheme.colorScheme.tertiaryContainer
        isFont -> MaterialTheme.colorScheme.secondaryContainer
        else -> MaterialTheme.colorScheme.surfaceContainer
    }
    val fg = when {
        isHighlight -> MaterialTheme.colorScheme.onTertiaryContainer
        isFont -> MaterialTheme.colorScheme.onSecondaryContainer
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = bg,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            if (isFont) {
                Icon(
                    imageVector = Icons.Filled.FontDownload,
                    contentDescription = null,
                    tint = fg,
                    modifier = Modifier.size(11.dp),
                )
            }
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = fg,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun ParagraphAstCard(
    node: DocNode.Paragraph,
    onEdit: () -> Unit,
) {
    val firstRun = node.inlines.filterIsInstance<InlineNode.TextRun>().firstOrNull()
    val styleTag = node.style.styleId ?: "Normal"
    val ptSize = firstRun?.style?.fontSizePt ?: node.style.defaultRunStyle.fontSizePt

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(
            width = if (node.isDirty) 1.5.dp else 1.dp,
            color = if (node.isDirty) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.outline,
        ),
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    imageVector = Icons.Filled.Description,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(16.dp),
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = "Paragraph · $styleTag" + (if (ptSize != null) " · ${ptSize.roundToInt()}pt" else "") +
                        (if (node.isDirty) " · DIRTY" else ""),
                    style = MaterialTheme.typography.labelSmall,
                    color = if (node.isDirty) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
                IconButton(onClick = onEdit) {
                    Icon(
                        imageVector = Icons.Filled.Edit,
                        contentDescription = stringResource(R.string.cd_edit_paragraph),
                        modifier = Modifier.size(18.dp),
                    )
                }
            }

            val preview = node.plainText.ifBlank { "(empty paragraph)" }
            val isHeading = styleTag.contains("Heading", ignoreCase = true)
            Text(
                text = preview,
                style = if (isHeading) {
                    MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold)
                } else {
                    MaterialTheme.typography.bodyMedium
                },
                fontStyle = if (node.plainText.isBlank()) FontStyle.Italic else FontStyle.Normal,
                color = if (node.plainText.isBlank()) {
                    MaterialTheme.colorScheme.onSurfaceVariant
                } else {
                    MaterialTheme.colorScheme.onSurface
                },
            )

            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = "${node.inlines.size} inline nodes · id=${node.id}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun TableAstCard(node: DocNode.Table) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Filled.GridOn,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.secondary,
                    modifier = Modifier.size(16.dp),
                )
                Spacer(modifier = Modifier.width(6.dp))
                val gridInfo = node.properties.gridColumnWidthsPt.joinToString(", ") { "${it.roundToInt()}pt" }
                Text(
                    text = "Table · ${node.rows.size} rows · grid=[$gridInfo]",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.secondary,
                )
            }
            Spacer(modifier = Modifier.height(10.dp))
            node.rows.forEachIndexed { rIdx, row ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(
                            if (rIdx == 0) MaterialTheme.colorScheme.surfaceContainer
                            else MaterialTheme.colorScheme.surface
                        )
                        .padding(vertical = 6.dp, horizontal = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    row.cells.forEach { cell ->
                        val cellText = cell.content.filterIsInstance<DocNode.Paragraph>()
                            .joinToString(" ") { it.plainText }
                        Text(
                            text = cellText,
                            style = if (rIdx == 0) {
                                MaterialTheme.typography.labelLarge
                            } else {
                                MaterialTheme.typography.bodySmall
                            },
                            modifier = Modifier.weight(cell.gridSpan.coerceAtLeast(1).toFloat()),
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                if (rIdx < node.rows.lastIndex) {
                    HorizontalDivider(color = MaterialTheme.colorScheme.outline)
                }
            }
        }
    }
}

@Composable
private fun RawXmlAstCard(
    node: DocNode.RawXmlNode,
    expanded: Boolean,
    onToggle: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.55f),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.secondary.copy(alpha = 0.35f)),
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onToggle),
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Filled.Code,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.secondary,
                    modifier = Modifier.size(16.dp),
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = "RawXmlNode · <${node.qualifiedName}> (${node.rawXml.length} chars)",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Icon(
                    imageVector = if (expanded) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                    contentDescription = stringResource(R.string.cd_toggle_raw_xml),
                    tint = MaterialTheme.colorScheme.onSecondaryContainer,
                )
            }

            AnimatedVisibility(visible = expanded) {
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = MaterialTheme.colorScheme.surface,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 8.dp),
                ) {
                    Text(
                        text = node.rawXml,
                        fontFamily = JetBrainsMono,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.padding(10.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun DocxBackHeader(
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
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                onClick = onBack,
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .testTag("close_docx_button"),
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
