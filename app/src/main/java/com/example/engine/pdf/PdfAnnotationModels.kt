package com.example.engine.pdf

import kotlin.math.abs

/**
 * Interactive tool modes for the PDF Canvas viewport and annotation overlay.
 */
enum class PdfTool {
    PAN,
    INK,
    HIGHLIGHT,
    ERASER,
}

/**
 * A single vertex stored in normalized page coordinates `[0f..1f]`.
 *
 * Normalizing relative to the PDF page width/height decouples annotations from
 * display density, zoom scale, and re-rasterization resolution.
 */
data class NormalizedPoint(
    val x: Float,
    val y: Float,
    val pressure: Float = 1f,
)

/**
 * Immutable ink or highlight stroke attached to a specific zero-based PDF page.
 *
 * @property widthRatio Stroke width expressed as a fraction of the page width (e.g. `0.004f` for fine ink).
 * @property alpha Opacity multiplier in `[0f..1f]`. Highlights typically use `0.36f`.
 */
data class AnnotationStroke(
    val id: String,
    val pageIndex: Int,
    val tool: PdfTool,
    val colorArgb: Int,
    val widthRatio: Float,
    val alpha: Float,
    val points: List<NormalizedPoint>,
    val createdAtMs: Long = System.currentTimeMillis(),
) {
    /** Precomputed normalized axis-aligned bounding box for fast viewport/eraser hit-testing. */
    val boundsLeft: Float
    val boundsTop: Float
    val boundsRight: Float
    val boundsBottom: Float

    init {
        var minX = 1f
        var minY = 1f
        var maxX = 0f
        var maxY = 0f
        for (i in points.indices) {
            val pt = points[i]
            if (pt.x < minX) minX = pt.x
            if (pt.y < minY) minY = pt.y
            if (pt.x > maxX) maxX = pt.x
            if (pt.y > maxY) maxY = pt.y
        }
        val pad = widthRatio * 0.6f
        boundsLeft = (minX - pad).coerceAtLeast(0f)
        boundsTop = (minY - pad).coerceAtLeast(0f)
        boundsRight = (maxX + pad).coerceAtMost(1f)
        boundsBottom = (maxY + pad).coerceAtMost(1f)
    }

    /**
     * Checks whether a normalized touch point `[nx, ny]` intersects this stroke within [hitRadius].
     */
    fun hitTest(nx: Float, ny: Float, hitRadius: Float): Boolean {
        if (nx < boundsLeft - hitRadius || nx > boundsRight + hitRadius ||
            ny < boundsTop - hitRadius || ny > boundsBottom + hitRadius
        ) {
            return false
        }
        if (points.size == 1) {
            val dx = points[0].x - nx
            val dy = points[0].y - ny
            return dx * dx + dy * dy <= hitRadius * hitRadius
        }
        val maxDistSq = (hitRadius + widthRatio * 0.5f).let { it * it }
        for (i in 0 until points.size - 1) {
            val a = points[i]
            val b = points[i + 1]
            if (distanceToSegmentSq(nx, ny, a.x, a.y, b.x, b.y) <= maxDistSq) {
                return true
            }
        }
        return false
    }

    private fun distanceToSegmentSq(
        px: Float,
        py: Float,
        ax: Float,
        ay: Float,
        bx: Float,
        by: Float,
    ): Float {
        val abx = bx - ax
        val aby = by - ay
        val lenSq = abx * abx + aby * aby
        if (lenSq <= 1e-8f) {
            val dx = px - ax
            val dy = py - ay
            return dx * dx + dy * dy
        }
        val t = (((px - ax) * abx + (py - ay) * aby) / lenSq).coerceIn(0f, 1f)
        val cx = ax + t * abx
        val cy = ay + t * aby
        val dx = px - cx
        val dy = py - cy
        return dx * dx + dy * dy
    }
}

/**
 * Reversibly tracks annotation edits for full Undo/Redo support without mutating the PDF.
 */
sealed interface AnnotationCommand {
    data class AddStroke(val stroke: AnnotationStroke) : AnnotationCommand
    data class RemoveStroke(val stroke: AnnotationStroke, val originalIndex: Int) : AnnotationCommand
    data class ClearPage(val pageIndex: Int, val removed: List<AnnotationStroke>) : AnnotationCommand
}

/**
 * Immutable snapshot of annotations and command stacks for a single document.
 */
data class AnnotationState(
    val documentKey: String = "",
    val strokesByPage: Map<Int, List<AnnotationStroke>> = emptyMap(),
    val undoStack: List<AnnotationCommand> = emptyList(),
    val redoStack: List<AnnotationCommand> = emptyList(),
    val isDirty: Boolean = false,
) {
    val canUndo: Boolean get() = undoStack.isNotEmpty()
    val canRedo: Boolean get() = redoStack.isNotEmpty()
    val totalStrokeCount: Int get() = strokesByPage.values.sumOf { it.size }

    fun strokesForPage(pageIndex: Int): List<AnnotationStroke> =
        strokesByPage[pageIndex].orEmpty()

    fun addStroke(stroke: AnnotationStroke): AnnotationState {
        val nextPageList = strokesForPage(stroke.pageIndex) + stroke
        return copy(
            strokesByPage = strokesByPage + (stroke.pageIndex to nextPageList),
            undoStack = undoStack + AnnotationCommand.AddStroke(stroke),
            redoStack = emptyList(),
            isDirty = true,
        )
    }

    fun removeStrokeById(pageIndex: Int, strokeId: String): AnnotationState {
        val current = strokesForPage(pageIndex)
        val idx = current.indexOfFirst { it.id == strokeId }
        if (idx < 0) return this
        val removed = current[idx]
        val nextPageList = current.toMutableList().apply { removeAt(idx) }
        val nextMap = if (nextPageList.isEmpty()) {
            strokesByPage - pageIndex
        } else {
            strokesByPage + (pageIndex to nextPageList)
        }
        return copy(
            strokesByPage = nextMap,
            undoStack = undoStack + AnnotationCommand.RemoveStroke(removed, idx),
            redoStack = emptyList(),
            isDirty = true,
        )
    }

    fun clearPage(pageIndex: Int): AnnotationState {
        val current = strokesForPage(pageIndex)
        if (current.isEmpty()) return this
        return copy(
            strokesByPage = strokesByPage - pageIndex,
            undoStack = undoStack + AnnotationCommand.ClearPage(pageIndex, current),
            redoStack = emptyList(),
            isDirty = true,
        )
    }

    fun undo(): AnnotationState {
        val cmd = undoStack.lastOrNull() ?: return this
        val remainingUndo = undoStack.dropLast(1)
        val nextMap = when (cmd) {
            is AnnotationCommand.AddStroke -> {
                val filtered = strokesForPage(cmd.stroke.pageIndex).filterNot { it.id == cmd.stroke.id }
                if (filtered.isEmpty()) strokesByPage - cmd.stroke.pageIndex
                else strokesByPage + (cmd.stroke.pageIndex to filtered)
            }
            is AnnotationCommand.RemoveStroke -> {
                val list = strokesForPage(cmd.stroke.pageIndex).toMutableList()
                val safeIndex = cmd.originalIndex.coerceIn(0, list.size)
                list.add(safeIndex, cmd.stroke)
                strokesByPage + (cmd.stroke.pageIndex to list)
            }
            is AnnotationCommand.ClearPage -> {
                strokesByPage + (cmd.pageIndex to cmd.removed)
            }
        }
        return copy(
            strokesByPage = nextMap,
            undoStack = remainingUndo,
            redoStack = redoStack + cmd,
            isDirty = true,
        )
    }

    fun redo(): AnnotationState {
        val cmd = redoStack.lastOrNull() ?: return this
        val remainingRedo = redoStack.dropLast(1)
        val nextMap = when (cmd) {
            is AnnotationCommand.AddStroke -> {
                strokesByPage + (cmd.stroke.pageIndex to (strokesForPage(cmd.stroke.pageIndex) + cmd.stroke))
            }
            is AnnotationCommand.RemoveStroke -> {
                val filtered = strokesForPage(cmd.stroke.pageIndex).filterNot { it.id == cmd.stroke.id }
                if (filtered.isEmpty()) strokesByPage - cmd.stroke.pageIndex
                else strokesByPage + (cmd.stroke.pageIndex to filtered)
            }
            is AnnotationCommand.ClearPage -> {
                strokesByPage - cmd.pageIndex
            }
        }
        return copy(
            strokesByPage = nextMap,
            undoStack = undoStack + cmd,
            redoStack = remainingRedo,
            isDirty = true,
        )
    }

    fun markClean(): AnnotationState = copy(isDirty = false)
}

/**
 * Ramer-Douglas-Peucker simplification to keep serialized strokes compact and silky smooth.
 */
fun simplifyStrokePoints(
    points: List<NormalizedPoint>,
    epsilon: Float = 0.0008f,
): List<NormalizedPoint> {
    if (points.size <= 2) return points
    val first = points.first()
    val last = points.last()
    var maxDist = -1f
    var splitIndex = 0
    val dx = last.x - first.x
    val dy = last.y - first.y
    val lineLen = kotlin.math.hypot(dx.toDouble(), dy.toDouble()).toFloat()

    for (i in 1 until points.size - 1) {
        val p = points[i]
        val dist = if (lineLen <= 1e-6f) {
            kotlin.math.hypot((p.x - first.x).toDouble(), (p.y - first.y).toDouble()).toFloat()
        } else {
            abs(dy * p.x - dx * p.y + last.x * first.y - last.y * first.x) / lineLen
        }
        if (dist > maxDist) {
            maxDist = dist
            splitIndex = i
        }
    }

    return if (maxDist > epsilon) {
        val left = simplifyStrokePoints(points.subList(0, splitIndex + 1), epsilon)
        val right = simplifyStrokePoints(points.subList(splitIndex, points.size), epsilon)
        left.dropLast(1) + right
    } else {
        listOf(first, last)
    }
}
