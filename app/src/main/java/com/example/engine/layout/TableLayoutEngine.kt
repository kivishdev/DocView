package com.example.engine.layout

import android.graphics.Color
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import com.example.engine.ooxml.DocNode
import com.example.engine.ooxml.TableCell
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Strict 2-Pass Word Table Layout Engine:
 *
 * - **Pass 1:** Sums `w:gridCol` widths and computes `minContentWidth` for every column using
 *   `Layout.getDesiredWidth()` over unbreakable word tokens so narrow columns never break words
 *   mid-character when possible.
 * - **Pass 2:** Reconciles column widths against [availableWidthPt], distributes remaining slack
 *   proportionally, resolves `gridSpan`, and builds a native [StaticLayout] per cell paragraph.
 */
class TableLayoutEngine(
    private val textSpanBuilder: TextSpanBuilder,
) {
    private val cellPadHPt = 6f
    private val cellPadVPt = 4.5f
    private val paragraphGapPt = 2.5f

    fun measureTable(
        table: DocNode.Table,
        availableWidthPt: Float,
        xOffsetPt: Float,
    ): LayoutBlock.TableBlock {
        val columnCount = inferColumnCount(table)
        if (columnCount == 0 || table.rows.isEmpty()) {
            return LayoutBlock.TableBlock(
                nodeId = table.id,
                pageIndex = 0,
                xOffsetPt = xOffsetPt,
                yOffsetPt = 0f,
                widthPt = availableWidthPt,
                heightPt = 24f,
                columnWidthsPt = FloatArray(0),
                minContentWidthsPt = FloatArray(0),
                gridSumPt = 0f,
                rows = emptyList(),
            )
        }

        // ---- PASS 1: Sum w:gridCol and compute minContentWidth per column ----
        val declaredGrid = FloatArray(columnCount) { idx ->
            table.properties.gridColumnWidthsPt.getOrNull(idx)?.takeIf { it > 0f }
                ?: (availableWidthPt / columnCount)
        }
        val gridSum = declaredGrid.sum().coerceAtLeast(1f)
        val minWidths = FloatArray(columnCount) { 28f } // Minimum readable floor in pt

        val measurePaint = TextPaint().apply {
            isAntiAlias = true
            textSize = 10.5f
        }

        for (row in table.rows) {
            var colCursor = 0
            for (cell in row.cells) {
                val span = cell.gridSpan.coerceAtLeast(1)
                if (colCursor >= columnCount) break
                val tokenMin = computeCellMinTokenWidthPt(cell, measurePaint) + cellPadHPt * 2f
                val perColMin = tokenMin / span
                for (s in 0 until span) {
                    val cIdx = colCursor + s
                    if (cIdx < columnCount) {
                        minWidths[cIdx] = max(minWidths[cIdx], perColMin)
                    }
                }
                colCursor += span
            }
        }

        // ---- PASS 2: Distribute remaining width & build StaticLayout per cell ----
        val finalWidths = distributeColumnWidths(declaredGrid, minWidths, availableWidthPt)
        val totalTableWidth = finalWidths.sum()

        var rowY = 0f
        val laidOutRows = ArrayList<LaidOutTableRow>(table.rows.size)

        for (row in table.rows) {
            var colCursor = 0
            var cellLeft = 0f
            var maxRowHeight = 20f
            val measuredCells = ArrayList<LaidOutTableCell>(row.cells.size)

            for (cell in row.cells) {
                val span = cell.gridSpan.coerceAtLeast(1)
                var spanWidth = 0f
                for (s in 0 until span) {
                    val cIdx = colCursor + s
                    if (cIdx < columnCount) {
                        spanWidth += finalWidths[cIdx]
                    }
                }
                val innerWidthPx = (spanWidth - cellPadHPt * 2f).roundToInt().coerceAtLeast(20)
                val cellParagraphs = ArrayList<LaidOutCellParagraph>()
                var innerY = cellPadVPt

                for (block in cell.content) {
                    if (block is DocNode.Paragraph) {
                        val (spanned, paint, align) = textSpanBuilder.buildParagraphSpans(block)
                        val staticLayout = StaticLayout.Builder.obtain(
                            spanned,
                            0,
                            spanned.length,
                            paint,
                            innerWidthPx,
                        )
                            .setAlignment(align)
                            .setIncludePad(false)
                            .setLineSpacing(0f, (block.style.lineSpacingMultiple ?: 1.12f).coerceAtLeast(1f))
                            .build()
                        val hPt = staticLayout.height.toFloat().coerceAtLeast(paint.textSize * 1.1f)
                        cellParagraphs.add(LaidOutCellParagraph(innerY, staticLayout, hPt))
                        innerY += hPt + paragraphGapPt
                    }
                }

                val cellHeight = if (cellParagraphs.isEmpty()) {
                    20f
                } else {
                    (innerY - paragraphGapPt + cellPadVPt).coerceAtLeast(20f)
                }
                if (cellHeight > maxRowHeight) maxRowHeight = cellHeight

                measuredCells.add(
                    LaidOutTableCell(
                        cellId = cell.id,
                        leftPt = cellLeft,
                        widthPt = spanWidth,
                        heightPt = cellHeight,
                        gridSpan = span,
                        shadingColorArgb = parseColorHex(cell.shadingColorHex),
                        paragraphs = cellParagraphs,
                    )
                )

                cellLeft += spanWidth
                colCursor += span
            }

            // Equalize all cells in the row to maxRowHeight
            val equalizedCells = measuredCells.map { it.copy(heightPt = maxRowHeight) }
            laidOutRows.add(
                LaidOutTableRow(
                    rowId = row.id,
                    topPt = rowY,
                    heightPt = maxRowHeight,
                    cells = equalizedCells,
                )
            )
            rowY += maxRowHeight
        }

        return LayoutBlock.TableBlock(
            nodeId = table.id,
            pageIndex = 0,
            xOffsetPt = xOffsetPt,
            yOffsetPt = 0f,
            widthPt = totalTableWidth,
            heightPt = rowY,
            columnWidthsPt = finalWidths,
            minContentWidthsPt = minWidths,
            gridSumPt = gridSum,
            rows = laidOutRows,
        )
    }

    private fun distributeColumnWidths(
        declaredGrid: FloatArray,
        minWidths: FloatArray,
        availableWidthPt: Float,
    ): FloatArray {
        val count = declaredGrid.size
        val sumMin = minWidths.sum()
        if (sumMin >= availableWidthPt) {
            // Budget phone narrow viewport: scale proportionally to fit exactly inside availableWidthPt.
            val ratio = availableWidthPt / sumMin.coerceAtLeast(1f)
            return FloatArray(count) { i -> minWidths[i] * ratio }
        }

        val gridSum = declaredGrid.sum().coerceAtLeast(1f)
        val desired = FloatArray(count) { i ->
            max(minWidths[i], declaredGrid[i] / gridSum * availableWidthPt)
        }
        val desiredSum = desired.sum()
        val slack = availableWidthPt - desiredSum

        if (kotlin.math.abs(slack) < 0.25f) {
            return desired
        }

        return if (slack > 0f) {
            // Distribute remaining slack proportionally to declared grid weights
            FloatArray(count) { i ->
                desired[i] + slack * (declaredGrid[i] / gridSum)
            }
        } else {
            // Shrink only columns above their minContentWidth floor
            val excess = -slack
            var shrinkableTotal = 0f
            for (i in 0 until count) {
                shrinkableTotal += (desired[i] - minWidths[i]).coerceAtLeast(0f)
            }
            if (shrinkableTotal <= 0.01f) {
                desired
            } else {
                FloatArray(count) { i ->
                    val room = (desired[i] - minWidths[i]).coerceAtLeast(0f)
                    desired[i] - excess * (room / shrinkableTotal)
                }
            }
        }
    }

    private fun computeCellMinTokenWidthPt(cell: TableCell, paint: TextPaint): Float {
        var maxTokenW = 18f
        for (node in cell.content) {
            if (node is DocNode.Paragraph) {
                val text = node.plainText
                if (text.isEmpty()) continue
                var start = 0
                while (start < text.length) {
                    while (start < text.length && text[start].isWhitespace()) start++
                    if (start >= text.length) break
                    var end = start
                    while (end < text.length && !text[end].isWhitespace()) end++
                    val tokenW = ceil(Layout.getDesiredWidth(text, start, end, paint).toDouble()).toFloat()
                    if (tokenW > maxTokenW) maxTokenW = tokenW
                    start = end
                }
            }
        }
        // Cap single giant URL/token so one cell cannot crush sibling columns
        return maxTokenW.coerceAtMost(140f)
    }

    private fun inferColumnCount(table: DocNode.Table): Int {
        val fromGrid = table.properties.gridColumnWidthsPt.size
        val fromRows = table.rows.maxOfOrNull { row ->
            row.cells.sumOf { it.gridSpan.coerceAtLeast(1) }
        } ?: 0
        return max(fromGrid, fromRows)
    }

    companion object {
        fun parseColorHex(raw: String?): Int? {
            if (raw.isNullOrBlank()) return null
            val clean = raw.removePrefix("#").trim()
            if (clean.equals("auto", ignoreCase = true) || clean.length != 6) return null
            return runCatching { Color.parseColor("#$clean") }.getOrNull()
        }
    }
}
