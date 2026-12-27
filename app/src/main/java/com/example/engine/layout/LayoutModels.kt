package com.example.engine.layout

import android.text.Layout

/**
 * Mobile reading ergonomics mode:
 * - [PAGINATED]: Strict physical page dimensions (`w:sectPr` A4 / Letter) matching desktop Word.
 * - [REFLOW]: Fluid single-column reading width optimized for narrow phone viewports.
 */
enum class LayoutMode {
    PAGINATED,
    REFLOW,
}

/**
 * Page dimensions and margins in physical typographical points (`1 pt = 1/72 inch`).
 */
data class PageMetricsPt(
    val widthPt: Float = A4_WIDTH_PT,
    val heightPt: Float = A4_HEIGHT_PT,
    val marginTopPt: Float = 56f,
    val marginRightPt: Float = 56f,
    val marginBottomPt: Float = 56f,
    val marginLeftPt: Float = 56f,
) {
    val contentWidthPt: Float
        get() = (widthPt - marginLeftPt - marginRightPt).coerceAtLeast(120f)

    val contentHeightPt: Float
        get() = (heightPt - marginTopPt - marginBottomPt).coerceAtLeast(160f)

    companion object {
        const val A4_WIDTH_PT = 595.28f
        const val A4_HEIGHT_PT = 841.89f
        const val LETTER_WIDTH_PT = 612f
        const val LETTER_HEIGHT_PT = 792f
    }
}

/**
 * Telemetry snapshot emitted after every full or incremental relayout pass.
 */
data class IncrementalRelayoutStats(
    val totalNodes: Int = 0,
    val measuredNodes: Int = 0,
    val reusedCachedNodes: Int = 0,
    val shiftedDownstreamNodes: Int = 0,
    val durationMs: Float = 0f,
    val isIncremental: Boolean = false,
)

/**
 * Positioned laid-out cell produced by Pass 2 of [TableLayoutEngine].
 */
data class LaidOutTableCell(
    val cellId: String,
    val leftPt: Float,
    val widthPt: Float,
    val heightPt: Float,
    val gridSpan: Int,
    val shadingColorArgb: Int?,
    val paragraphs: List<LaidOutCellParagraph>,
)

data class LaidOutCellParagraph(
    val yOffsetPt: Float,
    val layout: Layout,
    val heightPt: Float,
)

data class LaidOutTableRow(
    val rowId: String,
    val topPt: Float,
    val heightPt: Float,
    val cells: List<LaidOutTableCell>,
)

/**
 * Immutable measured layout blocks with cached heights and absolute page-relative `y` offsets.
 */
sealed interface LayoutBlock {
    val nodeId: String
    val pageIndex: Int
    val xOffsetPt: Float
    val yOffsetPt: Float
    val widthPt: Float
    val heightPt: Float

    fun withPosition(pageIndex: Int, yOffsetPt: Float): LayoutBlock

    data class ParagraphBlock(
        override val nodeId: String,
        override val pageIndex: Int,
        override val xOffsetPt: Float,
        override val yOffsetPt: Float,
        override val widthPt: Float,
        override val heightPt: Float,
        val spaceBeforePt: Float,
        val spaceAfterPt: Float,
        val layout: Layout,
        val lineCount: Int,
        val isBoringFastPath: Boolean,
        val keepNext: Boolean,
        val hasPageBreakBefore: Boolean,
    ) : LayoutBlock {
        override fun withPosition(pageIndex: Int, yOffsetPt: Float): LayoutBlock =
            copy(pageIndex = pageIndex, yOffsetPt = yOffsetPt)
    }

    data class TableBlock(
        override val nodeId: String,
        override val pageIndex: Int,
        override val xOffsetPt: Float,
        override val yOffsetPt: Float,
        override val widthPt: Float,
        override val heightPt: Float,
        val columnWidthsPt: FloatArray,
        val minContentWidthsPt: FloatArray,
        val gridSumPt: Float,
        val rows: List<LaidOutTableRow>,
    ) : LayoutBlock {
        override fun withPosition(pageIndex: Int, yOffsetPt: Float): LayoutBlock =
            copy(pageIndex = pageIndex, yOffsetPt = yOffsetPt)

        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            if (other !is TableBlock) return false
            return nodeId == other.nodeId &&
                pageIndex == other.pageIndex &&
                yOffsetPt == other.yOffsetPt &&
                heightPt == other.heightPt &&
                widthPt == other.widthPt
        }

        override fun hashCode(): Int =
            31 * nodeId.hashCode() + yOffsetPt.hashCode()
    }

    data class RawPlaceholderBlock(
        override val nodeId: String,
        val qualifiedName: String,
        val rawCharCount: Int,
        override val pageIndex: Int,
        override val xOffsetPt: Float,
        override val yOffsetPt: Float,
        override val widthPt: Float,
        override val heightPt: Float,
    ) : LayoutBlock {
        override fun withPosition(pageIndex: Int, yOffsetPt: Float): LayoutBlock =
            copy(pageIndex = pageIndex, yOffsetPt = yOffsetPt)
    }
}

/**
 * Single laid-out page containing only the blocks assigned to it.
 */
data class LayoutPage(
    val pageIndex: Int,
    val widthPt: Float,
    val heightPt: Float,
    val usedHeightPt: Float,
    val blocks: List<LayoutBlock>,
)

/**
 * Complete layout snapshot consumed by the virtualized native `Canvas` renderer.
 */
data class LayoutSnapshot(
    val documentName: String,
    val mode: LayoutMode,
    val pageMetrics: PageMetricsPt,
    val pages: List<LayoutPage>,
    val stats: IncrementalRelayoutStats,
    val fontSubstitutions: Map<String, String>,
) {
    val pageCount: Int get() = pages.size
    val totalBlockCount: Int get() = pages.sumOf { it.blocks.size }
}
