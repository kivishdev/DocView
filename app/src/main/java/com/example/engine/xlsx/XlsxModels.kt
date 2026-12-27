package com.example.engine.xlsx

import android.util.LongSparseArray
import java.io.File

/**
 * Module 5: Sparse memory-efficient Excel (`.xlsx`) data model.
 *
 * Uses Android's primitive [LongSparseArray] keyed by `(row.toLong() shl 32) or (col.toLong() and 0xFFFFFFFFL)`
 * instead of 2D object arrays so even sparse 100,000-row spreadsheets consume almost zero RAM.
 */
object XlsxCoords {
    fun key(row: Int, col: Int): Long =
        (row.toLong() shl 32) or (col.toLong() and 0xFFFFFFFFL)

    fun rowOf(key: Long): Int = (key ushr 32).toInt()
    fun colOf(key: Long): Int = (key and 0xFFFFFFFFL).toInt()

    fun columnLabel(colIndex: Int): String {
        var idx = colIndex
        val sb = StringBuilder(3)
        while (idx >= 0) {
            sb.append(('A'.code + (idx % 26)).toChar())
            idx = (idx / 26) - 1
        }
        return sb.reverse().toString()
    }

    fun cellRef(row: Int, col: Int): String = "${columnLabel(col)}${row + 1}"

    /**
     * Parses Excel A1-style reference like "C14" into `(rowIndex=13, colIndex=2)`.
     */
    fun parseCellRef(ref: String): Pair<Int, Int>? {
        if (ref.isEmpty()) return null
        var i = 0
        var col = 0
        while (i < ref.length && ref[i].isLetter()) {
            val ch = ref[i].uppercaseChar()
            if (ch !in 'A'..'Z') return null
            col = col * 26 + (ch.code - 'A'.code + 1)
            i++
        }
        if (i == 0 || i >= ref.length) return null
        val row = ref.substring(i).toIntOrNull() ?: return null
        if (row <= 0 || col <= 0) return null
        return (row - 1) to (col - 1)
    }
}

data class XlsxCellValue(
    val display: String,
    val isNumeric: Boolean = false,
    val formula: String? = null,
)

class XlsxSheet(
    val name: String,
    val sheetPath: String, // e.g. "xl/worksheets/sheet1.xml"
    val cells: LongSparseArray<XlsxCellValue>,
    var maxRow: Int,
    var maxCol: Int,
) {
    fun get(row: Int, col: Int): XlsxCellValue? = cells.get(XlsxCoords.key(row, col))

    fun put(row: Int, col: Int, value: XlsxCellValue?) {
        val k = XlsxCoords.key(row, col)
        if (value == null || (value.display.isEmpty() && value.formula.isNullOrEmpty())) {
            cells.remove(k)
        } else {
            cells.put(k, value)
            if (row > maxRow) maxRow = row
            if (col > maxCol) maxCol = col
        }
    }

    val nonEmptyCount: Int get() = cells.size()
}

data class XlsxCellEdit(
    val sheetIndex: Int,
    val row: Int,
    val col: Int,
    val previous: XlsxCellValue?,
    val next: XlsxCellValue?,
)

class XlsxWorkbook(
    val displayName: String,
    val workingFile: File,
    val fileSizeBytes: Long,
    val sheets: List<XlsxSheet>,
) {
    val totalCellsPopulated: Int
        get() = sheets.sumOf { it.nonEmptyCount }
}
