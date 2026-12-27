package com.example.ui.xlsx

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.util.AttributeSet
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.widget.OverScroller
import com.example.engine.xlsx.XlsxCoords
import com.example.engine.xlsx.XlsxSheet
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Pure native virtualized Excel spreadsheet Canvas View.
 *
 * Strictly zero-allocation `onDraw()` with viewport culling: draws ONLY the exact
 * rows & columns currently visible on screen — never creating a View/Compose Text per cell.
 */
class XlsxGridView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : View(context, attrs) {

    var onCellSelected: ((row: Int, col: Int) -> Unit)? = null

    private var sheet: XlsxSheet? = null
    private var selectedRow: Int = 0
    private var selectedCol: Int = 0
    private var dataVersion: Int = 0

    // Base cell dimensions in pixels (scaled by zoom)
    private val density = resources.displayMetrics.density
    private val scaledDensity = resources.displayMetrics.scaledDensity
    private val baseColWidth = 104f * density
    private val baseRowHeight = 36f * density
    private val baseRowHeaderWidth = 44f * density
    private val baseColHeaderHeight = 28f * density

    private var zoom = 1f
    private var scrollXOffset = 0f
    private var scrollYOffset = 0f
    private var isScaling = false

    private val scroller = OverScroller(context)
    private var lastFlingX = 0
    private var lastFlingY = 0

    // Pre-allocated Paints (zero-alloc onDraw)
    private val bgPaint = Paint().apply { color = Color.parseColor("#FFFFFF") }
    private val headerBgPaint = Paint().apply { color = Color.parseColor("#F7F7F9") }
    private val firstRowBgPaint = Paint().apply { color = Color.parseColor("#F1F1F4") }
    private val selectedFillPaint = Paint().apply { color = Color.argb(26, 55, 48, 163) }
    private val selectedBorderPaint = Paint().apply {
        style = Paint.Style.STROKE
        strokeWidth = 2f * density
        color = Color.parseColor("#1D4ED8") // Royal Blue selection ring
    }
    private val gridLinePaint = Paint().apply {
        style = Paint.Style.STROKE
        strokeWidth = 0.8f * density
        color = Color.parseColor("#E4E4E7")
    }
    private val headerBorderPaint = Paint().apply {
        style = Paint.Style.STROKE
        strokeWidth = 1f * density
        color = Color.parseColor("#D4D4D8")
    }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#18181B")
        textSize = 12.5f * scaledDensity
    }
    private val numTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#3730A3")
        textSize = 12.5f * scaledDensity
        textAlign = Paint.Align.RIGHT
    }
    private val headerTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#52525B")
        textSize = 11f * scaledDensity
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
    }
    private val scratchRect = RectF()

    private val scaleDetector = ScaleGestureDetector(
        context,
        object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScaleBegin(detector: ScaleGestureDetector): Boolean {
                isScaling = true
                scroller.forceFinished(true)
                return true
            }

            override fun onScale(detector: ScaleGestureDetector): Boolean {
                val next = (zoom * detector.scaleFactor).coerceIn(0.7f, 2.2f)
                zoom = next
                clampScroll()
                invalidate()
                return true
            }

            override fun onScaleEnd(detector: ScaleGestureDetector) {
                isScaling = false
            }
        }
    )

    private val gestureDetector = GestureDetector(
        context,
        object : GestureDetector.SimpleOnGestureListener() {
            override fun onDown(e: MotionEvent): Boolean {
                scroller.forceFinished(true)
                return true
            }

            override fun onSingleTapUp(e: MotionEvent): Boolean {
                val colW = baseColWidth * zoom
                val rowH = baseRowHeight * zoom
                val rhW = baseRowHeaderWidth
                val chH = baseColHeaderHeight
                if (e.x < rhW || e.y < chH) return false
                val col = floor((e.x - rhW + scrollXOffset) / colW).toInt()
                val row = floor((e.y - chH + scrollYOffset) / rowH).toInt()
                val s = sheet ?: return false
                val totalRows = max(30, s.maxRow + 15)
                val totalCols = max(12, s.maxCol + 6)
                if (row in 0 until totalRows && col in 0 until totalCols) {
                    selectedRow = row
                    selectedCol = col
                    invalidate()
                    onCellSelected?.invoke(row, col)
                    return true
                }
                return false
            }

            override fun onScroll(
                e1: MotionEvent?,
                e2: MotionEvent,
                distanceX: Float,
                distanceY: Float,
            ): Boolean {
                if (isScaling) return false
                scrollXOffset += distanceX
                scrollYOffset += distanceY
                clampScroll()
                invalidate()
                return true
            }

            override fun onFling(
                e1: MotionEvent?,
                e2: MotionEvent,
                velocityX: Float,
                velocityY: Float,
            ): Boolean {
                if (isScaling) return false
                val s = sheet ?: return false
                val maxSx = maxScrollX(s)
                val maxSy = maxScrollY(s)
                lastFlingX = scrollXOffset.roundToInt()
                lastFlingY = scrollYOffset.roundToInt()
                scroller.fling(
                    lastFlingX,
                    lastFlingY,
                    (-velocityX).roundToInt(),
                    (-velocityY).roundToInt(),
                    0,
                    maxSx.roundToInt(),
                    0,
                    maxSy.roundToInt(),
                )
                postInvalidateOnAnimation()
                return true
            }
        }
    )

    fun bind(
        sheet: XlsxSheet?,
        selectedRow: Int,
        selectedCol: Int,
        dataVersion: Int,
    ) {
        val sheetChanged = this.sheet !== sheet
        this.sheet = sheet
        this.selectedRow = selectedRow
        this.selectedCol = selectedCol
        this.dataVersion = dataVersion
        if (sheetChanged) {
            scrollXOffset = 0f
            scrollYOffset = 0f
            zoom = 1f
        }
        clampScroll()
        invalidate()
    }

    override fun computeScroll() {
        if (scroller.computeScrollOffset()) {
            scrollXOffset = scroller.currX.toFloat()
            scrollYOffset = scroller.currY.toFloat()
            lastFlingX = scroller.currX
            lastFlingY = scroller.currY
            clampScroll()
            invalidate()
            postInvalidateOnAnimation()
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (sheet == null) return false
        scaleDetector.onTouchEvent(event)
        gestureDetector.onTouchEvent(event)
        return true
    }

    override fun onDraw(canvas: Canvas) {
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), bgPaint)
        val s = sheet ?: return
        if (width <= 0 || height <= 0) return

        val colW = baseColWidth * zoom
        val rowH = baseRowHeight * zoom
        val rhW = baseRowHeaderWidth
        val chH = baseColHeaderHeight
        val padX = 8f * density

        val totalRows = max(30, s.maxRow + 15)
        val totalCols = max(12, s.maxCol + 6)

        val firstCol = floor(scrollXOffset / colW).toInt().coerceIn(0, totalCols - 1)
        val lastCol = ceil((scrollXOffset + width - rhW) / colW).toInt().coerceIn(firstCol, totalCols - 1)
        val firstRow = floor(scrollYOffset / rowH).toInt().coerceIn(0, totalRows - 1)
        val lastRow = ceil((scrollYOffset + height - chH) / rowH).toInt().coerceIn(firstRow, totalRows - 1)

        // Draw visible cell interior clipped below/right of sticky headers
        canvas.save()
        canvas.clipRect(rhW, chH, width.toFloat(), height.toFloat())

        for (r in firstRow..lastRow) {
            val top = chH + r * rowH - scrollYOffset
            val bottom = top + rowH
            val textY = top + rowH * 0.64f

            if (r == 0) {
                canvas.drawRect(rhW, top, width.toFloat(), bottom, firstRowBgPaint)
            }

            for (c in firstCol..lastCol) {
                val left = rhW + c * colW - scrollXOffset
                val right = left + colW

                if (r == selectedRow && c == selectedCol) {
                    canvas.drawRect(left, top, right, bottom, selectedFillPaint)
                }

                // Grid border
                canvas.drawRect(left, top, right, bottom, gridLinePaint)

                // Sparse cell lookup (O(log N) over primitive Long keys)
                val cell = s.get(r, c)
                if (cell != null && cell.display.isNotEmpty()) {
                    canvas.save()
                    scratchRect.set(left + 2f, top, right - 2f, bottom)
                    canvas.clipRect(scratchRect)
                    if (cell.isNumeric) {
                        canvas.drawText(cell.display, right - padX, textY, numTextPaint)
                    } else {
                        textPaint.typeface = if (r == 0) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
                        canvas.drawText(cell.display, left + padX, textY, textPaint)
                    }
                    canvas.restore()
                }
            }
        }

        // Crisp Crimson selection outline on active cell
        if (selectedRow in firstRow..lastRow && selectedCol in firstCol..lastCol) {
            val left = rhW + selectedCol * colW - scrollXOffset
            val top = chH + selectedRow * rowH - scrollYOffset
            canvas.drawRect(left + 1f, top + 1f, left + colW - 1f, top + rowH - 1f, selectedBorderPaint)
        }
        canvas.restore()

        // Sticky Column Headers (A, B, C...)
        canvas.drawRect(rhW, 0f, width.toFloat(), chH, headerBgPaint)
        canvas.save()
        canvas.clipRect(rhW, 0f, width.toFloat(), chH)
        for (c in firstCol..lastCol) {
            val left = rhW + c * colW - scrollXOffset
            canvas.drawRect(left, 0f, left + colW, chH, headerBorderPaint)
            canvas.drawText(XlsxCoords.columnLabel(c), left + colW * 0.5f, chH * 0.68f, headerTextPaint)
        }
        canvas.restore()

        // Sticky Row Headers (1, 2, 3...)
        canvas.drawRect(0f, chH, rhW, height.toFloat(), headerBgPaint)
        canvas.save()
        canvas.clipRect(0f, chH, rhW, height.toFloat())
        for (r in firstRow..lastRow) {
            val top = chH + r * rowH - scrollYOffset
            canvas.drawRect(0f, top, rhW, top + rowH, headerBorderPaint)
            canvas.drawText((r + 1).toString(), rhW * 0.5f, top + rowH * 0.64f, headerTextPaint)
        }
        canvas.restore()

        // Top-left corner square
        canvas.drawRect(0f, 0f, rhW, chH, headerBgPaint)
        canvas.drawRect(0f, 0f, rhW, chH, headerBorderPaint)
    }

    private fun maxScrollX(s: XlsxSheet): Float {
        val totalW = max(12, s.maxCol + 6) * baseColWidth * zoom
        return max(0f, totalW - (width - baseRowHeaderWidth))
    }

    private fun maxScrollY(s: XlsxSheet): Float {
        val totalH = max(30, s.maxRow + 15) * baseRowHeight * zoom
        return max(0f, totalH - (height - baseColHeaderHeight))
    }

    private fun clampScroll() {
        val s = sheet ?: return
        scrollXOffset = scrollXOffset.coerceIn(0f, maxScrollX(s))
        scrollYOffset = scrollYOffset.coerceIn(0f, maxScrollY(s))
    }
}
