package com.example.ui.ooxml

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.engine.editor.EditorCaret
import com.example.engine.editor.EditorSessionState
import com.example.engine.editor.FormatToggle
import com.example.engine.layout.DocumentLayoutEngine
import com.example.engine.layout.LayoutMode
import com.example.engine.layout.LayoutSnapshot
import com.example.engine.ooxml.DocDocument
import com.example.engine.ooxml.DocxLosslessWriter
import com.example.engine.ooxml.DocxStreamingParser
import com.example.engine.ooxml.TextAlignment
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class OoxmlViewTab {
    EDITOR,
    AST,
}

sealed interface DocxLoadState {
    data object Idle : DocxLoadState
    data object Loading : DocxLoadState
    data class Ready(val document: DocDocument, val isDirty: Boolean = false) : DocxLoadState
    data class Error(val message: String) : DocxLoadState
}

data class OoxmlInspectorUiState(
    val loadState: DocxLoadState = DocxLoadState.Idle,
    val activeSubTab: OoxmlViewTab = OoxmlViewTab.EDITOR,
    val isEditMode: Boolean = false,
    val layoutMode: LayoutMode = LayoutMode.PAGINATED,
    val layoutSnapshot: LayoutSnapshot? = null,
    val editorSession: EditorSessionState? = null,
    val expandedRawIds: Set<String> = emptySet(),
    val snackbarMessage: String? = null,
    val isSaving: Boolean = false,
)

class OoxmlInspectorViewModel(application: Application) : AndroidViewModel(application) {

    private val parser = DocxStreamingParser(application)
    private val writer = DocxLosslessWriter(application)
    private val layoutEngine = DocumentLayoutEngine(application)

    private val _uiState = MutableStateFlow(OoxmlInspectorUiState())
    val uiState: StateFlow<OoxmlInspectorUiState> = _uiState.asStateFlow()

    fun openDocxUri(uri: Uri, onLoaded: ((DocDocument) -> Unit)? = null) {
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    loadState = DocxLoadState.Loading,
                    expandedRawIds = emptySet(),
                    layoutSnapshot = null,
                    editorSession = null,
                )
            }
            parser.parseFromUri(uri)
                .onSuccess { doc ->
                    val snapshot = withContext(Dispatchers.Default) {
                        layoutEngine.clearCache()
                        layoutEngine.layout(doc, mode = _uiState.value.layoutMode)
                    }
                    _uiState.update {
                        it.copy(
                            loadState = DocxLoadState.Ready(doc, isDirty = false),
                            activeSubTab = OoxmlViewTab.EDITOR,
                            isEditMode = false,
                            layoutSnapshot = snapshot,
                            editorSession = EditorSessionState.initialFor(doc),
                            snackbarMessage = "Read view · Tap Edit to modify",
                        )
                    }
                    onLoaded?.invoke(doc)
                }
                .onFailure { err ->
                    _uiState.update {
                        it.copy(
                            loadState = DocxLoadState.Error(
                                err.message ?: "Failed to stream .docx archive."
                            )
                        )
                    }
                }
        }
    }

    fun generateSampleDocx() {
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    loadState = DocxLoadState.Loading,
                    expandedRawIds = emptySet(),
                    layoutSnapshot = null,
                    editorSession = null,
                )
            }
            parser.generateAndParseSampleDocx()
                .onSuccess { doc ->
                    val snapshot = withContext(Dispatchers.Default) {
                        layoutEngine.clearCache()
                        layoutEngine.layout(doc, mode = _uiState.value.layoutMode)
                    }
                    _uiState.update {
                        it.copy(
                            loadState = DocxLoadState.Ready(doc, isDirty = false),
                            activeSubTab = OoxmlViewTab.EDITOR,
                            isEditMode = false,
                            layoutSnapshot = snapshot,
                            editorSession = EditorSessionState.initialFor(doc),
                            snackbarMessage = "Read view · Tap Edit icon to type & format",
                        )
                    }
                }
                .onFailure { err ->
                    _uiState.update {
                        it.copy(
                            loadState = DocxLoadState.Error(
                                err.message ?: "Failed to generate sample .docx."
                            )
                        )
                    }
                }
        }
    }

    fun closeDocument() {
        layoutEngine.clearCache()
        _uiState.update { OoxmlInspectorUiState() }
    }

    fun setSubTab(tab: OoxmlViewTab) {
        _uiState.update { it.copy(activeSubTab = tab) }
    }

    fun toggleEditMode() {
        _uiState.update { it.copy(isEditMode = !it.isEditMode) }
    }

    fun toggleLayoutMode() {
        val ready = _uiState.value.loadState as? DocxLoadState.Ready ?: return
        val nextMode = if (_uiState.value.layoutMode == LayoutMode.PAGINATED) {
            LayoutMode.REFLOW
        } else {
            LayoutMode.PAGINATED
        }
        viewModelScope.launch {
            val snapshot = withContext(Dispatchers.Default) {
                layoutEngine.layout(ready.document, mode = nextMode)
            }
            _uiState.update {
                it.copy(layoutMode = nextMode, layoutSnapshot = snapshot)
            }
        }
    }

    fun toggleRawXmlExpanded(nodeId: String) {
        _uiState.update { state ->
            val next = if (nodeId in state.expandedRawIds) {
                state.expandedRawIds - nodeId
            } else {
                state.expandedRawIds + nodeId
            }
            state.copy(expandedRawIds = next)
        }
    }

    // ---- Module 4 Editor Transactions ----

    fun placeCaret(caret: EditorCaret) {
        _uiState.update { state ->
            val session = state.editorSession ?: return@update state
            state.copy(editorSession = session.copy(caret = caret))
        }
    }

    fun moveCaretHorizontal(delta: Int) {
        _uiState.update { state ->
            val session = state.editorSession ?: return@update state
            val para = session.activeParagraph() ?: return@update state
            val nextOff = (session.caret.offset + delta).coerceIn(0, para.plainText.length)
            state.copy(editorSession = session.copy(caret = session.caret.copy(offset = nextOff)))
        }
    }

    fun insertTextAtCaret(text: String) {
        val session = _uiState.value.editorSession ?: return
        val (nextSession, dirtyId) = session.insertText(text) ?: return
        applyEditorTransition(nextSession, dirtyId)
    }

    fun deleteBackward(count: Int) {
        val session = _uiState.value.editorSession ?: return
        val end = session.caret.offset
        val start = (end - count).coerceAtLeast(0)
        val (nextSession, dirtyId) = session.deleteRange(start, end) ?: return
        applyEditorTransition(nextSession, dirtyId)
    }

    fun toggleFormat(toggle: FormatToggle) {
        val session = _uiState.value.editorSession ?: return
        val (nextSession, dirtyId) = session.toggleRunFormat(toggle) ?: return
        applyEditorTransition(nextSession, dirtyId)
    }

    fun setAlignment(alignment: TextAlignment) {
        val session = _uiState.value.editorSession ?: return
        val (nextSession, dirtyId) = session.setAlignment(alignment) ?: return
        applyEditorTransition(nextSession, dirtyId)
    }

    fun undo() {
        val session = _uiState.value.editorSession ?: return
        val (nextSession, dirtyId) = session.undo() ?: return
        applyEditorTransition(nextSession, dirtyId)
    }

    fun redo() {
        val session = _uiState.value.editorSession ?: return
        val (nextSession, dirtyId) = session.redo() ?: return
        applyEditorTransition(nextSession, dirtyId)
    }

    fun updateParagraphText(paragraphId: String, newText: String) {
        val session = _uiState.value.editorSession ?: return
        val updatedDoc = session.document.updateParagraphText(paragraphId, newText)
        val nextSession = session.copy(
            document = updatedDoc,
            caret = EditorCaret(paragraphId, newText.length),
            isDirty = true,
        )
        applyEditorTransition(nextSession, paragraphId, showToast = true)
    }

    private fun applyEditorTransition(
        nextSession: EditorSessionState,
        dirtyNodeId: String,
        showToast: Boolean = false,
    ) {
        val mode = _uiState.value.layoutMode
        // Fast synchronous state update keeps Gboard typing instant and prevents dropped characters
        val snapshot = layoutEngine.layout(
            document = nextSession.document,
            mode = mode,
            dirtyNodeIds = setOf(dirtyNodeId),
        )
        _uiState.update { state ->
            state.copy(
                loadState = DocxLoadState.Ready(nextSession.document, isDirty = nextSession.isDirty),
                editorSession = nextSession,
                layoutSnapshot = snapshot,
                snackbarMessage = if (showToast) {
                    "Incremental relayout: ${snapshot.stats.measuredNodes}/${snapshot.stats.totalNodes} measured (${"%.1f".format(snapshot.stats.durationMs)} ms)"
                } else {
                    state.snackbarMessage
                },
            )
        }
    }

    fun saveLosslessCopyToUri(uri: Uri) {
        val ready = _uiState.value.loadState as? DocxLoadState.Ready ?: return
        viewModelScope.launch {
            _uiState.update { it.copy(isSaving = true) }
            writer.saveToUri(ready.document, uri)
                .onSuccess { bytesWritten ->
                    _uiState.update { state ->
                        val cur = state.loadState as? DocxLoadState.Ready
                        state.copy(
                            isSaving = false,
                            loadState = cur?.copy(
                                document = cur.document.copy(fileSizeBytes = bytesWritten),
                                isDirty = false,
                            ) ?: state.loadState,
                            editorSession = state.editorSession?.copy(isDirty = false),
                            snackbarMessage = "Saved lossless .docx ($bytesWritten bytes)",
                        )
                    }
                }
                .onFailure { err ->
                    _uiState.update {
                        it.copy(
                            isSaving = false,
                            snackbarMessage = err.message ?: "Lossless write failed",
                        )
                    }
                }
        }
    }

    fun clearMessage() {
        _uiState.update { it.copy(snackbarMessage = null) }
    }
}
