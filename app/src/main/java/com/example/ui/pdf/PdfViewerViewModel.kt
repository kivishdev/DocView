package com.example.ui.pdf

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.engine.pdf.AnnotationState
import com.example.engine.pdf.AnnotationStroke
import com.example.engine.pdf.PdfAnnotationStore
import com.example.engine.pdf.PdfDocumentEngine
import com.example.engine.pdf.PdfDocumentMeta
import com.example.engine.pdf.PdfEngineDiagnostics
import com.example.engine.pdf.PdfTool
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

sealed interface PdfLoadState {
    data object Idle : PdfLoadState
    data object Loading : PdfLoadState
    data class Ready(val meta: PdfDocumentMeta) : PdfLoadState
    data class Error(val message: String) : PdfLoadState
}

data class PdfViewerUiState(
    val loadState: PdfLoadState = PdfLoadState.Idle,
    val currentPage: Int = 0,
    val pageCount: Int = 0,
    val zoomScale: Float = 1f,
    val activeTool: PdfTool = PdfTool.PAN,
    val showAnnotationToolbar: Boolean = false,
    val inkColorArgb: Int = 0xFF1D4ED8.toInt(),
    val highlightColorArgb: Int = 0xFFFFD84D.toInt(),
    val inkWidthRatio: Float = 0.0048f,
    val highlightWidthRatio: Float = 0.028f,
    val annotations: AnnotationState = AnnotationState(),
    val diagnostics: PdfEngineDiagnostics? = null,
    val snackbarMessage: String? = null,
)

class PdfViewerViewModel(application: Application) : AndroidViewModel(application) {

    val engine = PdfDocumentEngine(application)
    private val annotationStore = PdfAnnotationStore(application)

    private val _uiState = MutableStateFlow(PdfViewerUiState())
    val uiState: StateFlow<PdfViewerUiState> = _uiState.asStateFlow()

    fun openPdfUri(uri: Uri) {
        viewModelScope.launch {
            _uiState.update { it.copy(loadState = PdfLoadState.Loading, snackbarMessage = null) }
            engine.openFromUri(uri)
                .onSuccess { meta ->
                    val restored = annotationStore.load(meta.contentKey)
                    _uiState.update {
                        it.copy(
                            loadState = PdfLoadState.Ready(meta),
                            currentPage = 0,
                            pageCount = meta.pageCount,
                            zoomScale = 1f,
                            activeTool = PdfTool.PAN,
                            showAnnotationToolbar = false,
                            annotations = AnnotationState(
                                documentKey = meta.contentKey,
                                strokesByPage = restored,
                                isDirty = false,
                            ),
                            diagnostics = engine.diagnostics(),
                        )
                    }
                }
                .onFailure { err ->
                    _uiState.update {
                        it.copy(
                            loadState = PdfLoadState.Error(
                                err.message ?: "Unable to read PDF document."
                            )
                        )
                    }
                }
        }
    }

    fun generateAndOpenSample() {
        viewModelScope.launch {
            _uiState.update { it.copy(loadState = PdfLoadState.Loading, snackbarMessage = null) }
            engine.generateAndOpenSamplePdf()
                .onSuccess { meta ->
                    val restored = annotationStore.load(meta.contentKey)
                    _uiState.update {
                        it.copy(
                            loadState = PdfLoadState.Ready(meta),
                            currentPage = 0,
                            pageCount = meta.pageCount,
                            zoomScale = 1f,
                            activeTool = PdfTool.PAN,
                            showAnnotationToolbar = false,
                            annotations = AnnotationState(
                                documentKey = meta.contentKey,
                                strokesByPage = restored,
                                isDirty = false,
                            ),
                            diagnostics = engine.diagnostics(),
                            snackbarMessage = "Created 4-page native test PDF",
                        )
                    }
                }
                .onFailure { err ->
                    _uiState.update {
                        it.copy(
                            loadState = PdfLoadState.Error(
                                err.message ?: "Unable to generate sample PDF."
                            )
                        )
                    }
                }
        }
    }

    fun openPublicDomainBook(book: com.example.data.PublicDomainBook) {
        viewModelScope.launch {
            _uiState.update { it.copy(loadState = PdfLoadState.Loading, snackbarMessage = null) }
            com.example.engine.pdf.BookPdfGenerator.getOrCreateBookPdf(getApplication(), book)
                .mapCatching { file ->
                    engine.openLocalFile(
                        file = file,
                        displayName = "${book.title}.pdf",
                        contentKey = "openlib_${book.id}",
                        fileSizeBytes = file.length(),
                        sourceUri = null,
                    )
                }
                .onSuccess { meta ->
                    val restored = annotationStore.load(meta.contentKey)
                    _uiState.update {
                        it.copy(
                            loadState = PdfLoadState.Ready(meta),
                            currentPage = 0,
                            pageCount = meta.pageCount,
                            zoomScale = 1f,
                            activeTool = PdfTool.PAN,
                            showAnnotationToolbar = false,
                            annotations = AnnotationState(
                                documentKey = meta.contentKey,
                                strokesByPage = restored,
                                isDirty = false,
                            ),
                            diagnostics = engine.diagnostics(),
                            snackbarMessage = "${book.title} · ${book.licenseNote}",
                        )
                    }
                }
                .onFailure { err ->
                    _uiState.update {
                        it.copy(
                            loadState = PdfLoadState.Error(
                                err.message ?: "Could not render book edition."
                            )
                        )
                    }
                }
        }
    }

    fun closeDocument() {
        val currentAnnot = _uiState.value.annotations
        if (currentAnnot.isDirty && currentAnnot.documentKey.isNotEmpty()) {
            viewModelScope.launch {
                annotationStore.save(currentAnnot.documentKey, currentAnnot.strokesByPage)
            }
        }
        engine.close()
        _uiState.update {
            PdfViewerUiState(
                activeTool = PdfTool.PAN,
                inkColorArgb = it.inkColorArgb,
                highlightColorArgb = it.highlightColorArgb,
            )
        }
    }

    fun onViewportChanged(page: Int, count: Int, zoom: Float) {
        _uiState.update {
            it.copy(
                currentPage = page,
                pageCount = count,
                zoomScale = zoom,
            )
        }
    }

    fun setTool(tool: PdfTool) {
        _uiState.update { it.copy(activeTool = tool) }
    }

    fun setInkColor(argb: Int) {
        _uiState.update { it.copy(inkColorArgb = argb, activeTool = PdfTool.INK) }
    }

    fun setHighlightColor(argb: Int) {
        _uiState.update { it.copy(highlightColorArgb = argb, activeTool = PdfTool.HIGHLIGHT) }
    }

    fun setInkWidth(ratio: Float) {
        _uiState.update { it.copy(inkWidthRatio = ratio) }
    }

    fun toggleAnnotationToolbar() {
        _uiState.update {
            val nextOpen = !it.showAnnotationToolbar
            it.copy(
                showAnnotationToolbar = nextOpen,
                activeTool = if (nextOpen) it.activeTool else PdfTool.PAN,
            )
        }
    }

    fun commitStroke(stroke: AnnotationStroke) {
        _uiState.update { state ->
            state.copy(annotations = state.annotations.addStroke(stroke))
        }
    }

    fun eraseStroke(pageIndex: Int, strokeId: String) {
        _uiState.update { state ->
            state.copy(annotations = state.annotations.removeStrokeById(pageIndex, strokeId))
        }
    }

    fun undo() {
        _uiState.update { it.copy(annotations = it.annotations.undo()) }
    }

    fun redo() {
        _uiState.update { it.copy(annotations = it.annotations.redo()) }
    }

    fun clearCurrentPageAnnotations() {
        val page = _uiState.value.currentPage
        _uiState.update { it.copy(annotations = it.annotations.clearPage(page)) }
        persistAnnotations(showFeedback = true)
    }

    fun persistAnnotations(showFeedback: Boolean = true) {
        val current = _uiState.value.annotations
        if (current.documentKey.isEmpty()) return
        viewModelScope.launch {
            annotationStore.save(current.documentKey, current.strokesByPage)
                .onSuccess {
                    _uiState.update { state ->
                        state.copy(
                            annotations = state.annotations.markClean(),
                            snackbarMessage = if (showFeedback) "Annotations saved to sidecar XML" else null,
                        )
                    }
                }
                .onFailure {
                    _uiState.update { state ->
                        state.copy(snackbarMessage = "Failed to save annotations")
                    }
                }
        }
    }

    fun refreshDiagnostics() {
        _uiState.update { it.copy(diagnostics = engine.diagnostics()) }
    }

    fun clearMessage() {
        _uiState.update { it.copy(snackbarMessage = null) }
    }

    override fun onCleared() {
        engine.close()
        super.onCleared()
    }
}
