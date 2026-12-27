package com.example.ui.xlsx

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.engine.xlsx.XlsxCellEdit
import com.example.engine.xlsx.XlsxCellValue
import com.example.engine.xlsx.XlsxStreamingEngine
import com.example.engine.xlsx.XlsxWorkbook
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

sealed interface XlsxLoadState {
    data object Idle : XlsxLoadState
    data object Loading : XlsxLoadState
    data class Ready(val workbook: XlsxWorkbook) : XlsxLoadState
    data class Error(val message: String) : XlsxLoadState
}

data class XlsxViewerUiState(
    val loadState: XlsxLoadState = XlsxLoadState.Idle,
    val activeSheetIndex: Int = 0,
    val selectedRow: Int = 0,
    val selectedCol: Int = 0,
    val isEditMode: Boolean = false,
    val isSaving: Boolean = false,
    val isDirty: Boolean = false,
    val modifiedSheetIndices: Set<Int> = emptySet(),
    val undoStack: List<XlsxCellEdit> = emptyList(),
    val redoStack: List<XlsxCellEdit> = emptyList(),
    val dataVersion: Int = 0,
    val snackbarMessage: String? = null,
) {
    val activeSheet get() = (loadState as? XlsxLoadState.Ready)?.workbook?.sheets?.getOrNull(activeSheetIndex)
    val selectedCellValue get() = activeSheet?.get(selectedRow, selectedCol)
    val canUndo get() = undoStack.isNotEmpty()
    val canRedo get() = redoStack.isNotEmpty()
}

class XlsxViewerViewModel(application: Application) : AndroidViewModel(application) {

    private val engine = XlsxStreamingEngine(application)
    private val _uiState = MutableStateFlow(XlsxViewerUiState())
    val uiState: StateFlow<XlsxViewerUiState> = _uiState.asStateFlow()

    fun openXlsxUri(uri: Uri) {
        viewModelScope.launch {
            _uiState.update { XlsxViewerUiState(loadState = XlsxLoadState.Loading) }
            engine.parseFromUri(uri)
                .onSuccess { wb ->
                    _uiState.update {
                        XlsxViewerUiState(loadState = XlsxLoadState.Ready(wb))
                    }
                }
                .onFailure { err ->
                    _uiState.update {
                        XlsxViewerUiState(
                            loadState = XlsxLoadState.Error(
                                err.message ?: "Could not open Excel workbook."
                            )
                        )
                    }
                }
        }
    }

    fun generateSampleXlsx() {
        viewModelScope.launch {
            _uiState.update { XlsxViewerUiState(loadState = XlsxLoadState.Loading) }
            engine.generateAndParseSampleXlsx()
                .onSuccess { wb ->
                    _uiState.update {
                        XlsxViewerUiState(
                            loadState = XlsxLoadState.Ready(wb),
                            snackbarMessage = "Created sample 2-sheet Excel workbook",
                        )
                    }
                }
                .onFailure { err ->
                    _uiState.update {
                        XlsxViewerUiState(
                            loadState = XlsxLoadState.Error(
                                err.message ?: "Unable to create sample workbook."
                            )
                        )
                    }
                }
        }
    }

    fun selectSheet(index: Int) {
        val count = (_uiState.value.loadState as? XlsxLoadState.Ready)?.workbook?.sheets?.size ?: return
        if (index in 0 until count) {
            _uiState.update {
                it.copy(
                    activeSheetIndex = index,
                    selectedRow = 0,
                    selectedCol = 0,
                    dataVersion = it.dataVersion + 1,
                )
            }
        }
    }

    fun selectCell(row: Int, col: Int) {
        _uiState.update { it.copy(selectedRow = row, selectedCol = col) }
    }

    fun toggleEditMode() {
        _uiState.update { it.copy(isEditMode = !it.isEditMode) }
    }

    fun updateSelectedCell(rawInput: String) {
        val state = _uiState.value
        val sheet = state.activeSheet ?: return
        val row = state.selectedRow
        val col = state.selectedCol
        val previous = sheet.get(row, col)
        val trimmed = rawInput
        val next = when {
            trimmed.isEmpty() -> null
            trimmed.startsWith("=") -> XlsxCellValue(
                display = trimmed,
                isNumeric = false,
                formula = trimmed.removePrefix("="),
            )
            trimmed.toDoubleOrNull() != null -> XlsxCellValue(
                display = trimmed,
                isNumeric = true,
            )
            else -> XlsxCellValue(display = trimmed, isNumeric = false)
        }
        if (previous == next) return
        sheet.put(row, col, next)
        val edit = XlsxCellEdit(state.activeSheetIndex, row, col, previous, next)
        _uiState.update {
            it.copy(
                isDirty = true,
                modifiedSheetIndices = it.modifiedSheetIndices + state.activeSheetIndex,
                undoStack = (it.undoStack + edit).takeLast(100),
                redoStack = emptyList(),
                dataVersion = it.dataVersion + 1,
            )
        }
    }

    fun undo() {
        val state = _uiState.value
        val wb = (state.loadState as? XlsxLoadState.Ready)?.workbook ?: return
        val last = state.undoStack.lastOrNull() ?: return
        wb.sheets.getOrNull(last.sheetIndex)?.put(last.row, last.col, last.previous)
        _uiState.update {
            it.copy(
                activeSheetIndex = last.sheetIndex,
                selectedRow = last.row,
                selectedCol = last.col,
                undoStack = it.undoStack.dropLast(1),
                redoStack = it.redoStack + last,
                modifiedSheetIndices = it.modifiedSheetIndices + last.sheetIndex,
                dataVersion = it.dataVersion + 1,
            )
        }
    }

    fun redo() {
        val state = _uiState.value
        val wb = (state.loadState as? XlsxLoadState.Ready)?.workbook ?: return
        val last = state.redoStack.lastOrNull() ?: return
        wb.sheets.getOrNull(last.sheetIndex)?.put(last.row, last.col, last.next)
        _uiState.update {
            it.copy(
                activeSheetIndex = last.sheetIndex,
                selectedRow = last.row,
                selectedCol = last.col,
                redoStack = it.redoStack.dropLast(1),
                undoStack = it.undoStack + last,
                modifiedSheetIndices = it.modifiedSheetIndices + last.sheetIndex,
                dataVersion = it.dataVersion + 1,
            )
        }
    }

    fun saveLosslessCopyToUri(targetUri: Uri) {
        val state = _uiState.value
        val wb = (state.loadState as? XlsxLoadState.Ready)?.workbook ?: return
        viewModelScope.launch {
            _uiState.update { it.copy(isSaving = true) }
            engine.saveToUri(wb, state.modifiedSheetIndices, targetUri)
                .onSuccess {
                    _uiState.update {
                        it.copy(
                            isSaving = false,
                            isDirty = false,
                            snackbarMessage = "Saved lossless .xlsx workbook",
                        )
                    }
                }
                .onFailure { err ->
                    _uiState.update {
                        it.copy(
                            isSaving = false,
                            snackbarMessage = err.message ?: "Failed to save .xlsx copy",
                        )
                    }
                }
        }
    }

    fun closeWorkbook() {
        _uiState.value = XlsxViewerUiState()
    }

    fun clearMessage() {
        _uiState.update { it.copy(snackbarMessage = null) }
    }
}
