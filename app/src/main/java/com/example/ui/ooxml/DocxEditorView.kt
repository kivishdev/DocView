package com.example.ui.ooxml

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.text.InputType
import android.util.AttributeSet
import android.view.GestureDetector
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.view.inputmethod.BaseInputConnection
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputMethodManager
import android.widget.OverScroller
import com.example.engine.editor.EditorCaret
import com.example.engine.layout.LayoutBlock
import com.example.engine.layout.LayoutMode
import com.example.engine.layout.LayoutSnapshot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Module 4: Pure native editable Android [View] for OOXML documents.
 *
 * Capabilities:
 * - Zero-allocation [onDraw] with viewport culling over pre-measured [LayoutBlock]s.
 * - Inverse-[Matrix] touch hit-testing -> binary search over `page.blocks` ->
 *   `layout.getLineForVertical()` & `getOffsetForHorizontal()` to place the caret.
 * - Smooth blinking caret with solid reset on every tap or keystroke.
 * - Real [BaseInputConnection] supporting Gboard, swipe typing, autocorrect, composing text,
 *   backspace, Enter, and directional cursor keys emitting commands to the AST Undo/Redo stack.
 */
class DocxEditorView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : View(context, attrs) {

    // Editor callbacks wired from Compose / ViewModel
    var onCaretPlaced: ((EditorCaret) -> Unit)? = null
    var onInsertText: ((String) -> Unit)? = null
    var onDeleteBackward: ((count: Int) -> Unit)? = null
    var onMoveCaretHorizontal: ((delta: Int) -> Unit)? = null

    private var snapshot: LayoutSnapshot? = null
    private var caret: EditorCaret = EditorCaret("", 0)
    private var isEditable: Boolean = false

    // Porcelain paper surround
    private var backdropColor: Int = Color.parseColor("#F1F1F4")

    // Caret blink state
    private var caretVisible = true
    private val blinkRunnable = object : Runnable {
        override fun run() {
            if (isEditable && hasFocus()) {
                caretVisible = !caretVisible
                invalidate()
                postDelayed(this, CARET_BLINK_MS)
            }
        }
    }

    // Active composing buffer length for Gboard swipe/autocorrect replacement
    private var composingLength = 0

    // Base layout coordinates (1.0x = fit-width)
    private var baseScalePtToPx: Float = 1f
    private var pageTops: FloatArray = FloatArray(0)
    private var pageHeights: FloatArray = FloatArray(0)
    private var pageWidths: FloatArray = FloatArray(0)
    private var contentWidth: Float = 0f
    private var contentHeight: Float = 0f
    private val pageGapPx: Float = 14f * resources.displayMetrics.density
    private val sideMarginPx: Float = 12f * resources.displayMetrics.density
    private val topMarginPx: Float = 12f * resources.displayMetrics.density

    // Single Matrix transform & pre-allocated scratch buffers (zero-alloc onDraw)
    private val viewMatrix = Matrix()
    private val inverseMatrix = Matrix()
    private val matrixValues = FloatArray(9)
    private val scratchPoint = FloatArray(2)
    private val scratchRect = RectF()
    private val scratchShadow = RectF()

    // Pre-allocated Paint instances
    private val pagePaint = Paint().apply {
        style = Paint.Style.FILL
        color = Color.WHITE
    }
    private val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.argb(18, 17, 24, 39)
    }
    private val pageBorderPaint = Paint().apply {
        style = Paint.Style.STROKE
        strokeWidth = 1f * resources.displayMetrics.density
        color = Color.parseColor("#E4E4E7")
    }
    private val marginGuidePaint = Paint().apply {
        style = Paint.Style.STROKE
        strokeWidth = 0.6f
        color = Color.argb(42, 55, 48, 163)
        pathEffect = DashPathEffect(floatArrayOf(4f, 4f), 0f)
    }
    private val activeBlockPaint = Paint().apply {
        style = Paint.Style.FILL
        color = Color.argb(14, 55, 48, 163)
    }
    private val caretPaint = Paint().apply {
        style = Paint.Style.FILL
        color = Color.parseColor("#1D4ED8")
    }
    private val cellFillPaint = Paint().apply {
        style = Paint.Style.FILL
    }
    private val cellBorderPaint = Paint().apply {
        style = Paint.Style.STROKE
        strokeWidth = 0.6f
        color = Color.parseColor("#CBD5E1")
    }
    private val rawFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.argb(26, 15, 118, 110)
    }
    private val rawStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 0.7f
        color = Color.argb(110, 15, 118, 110)
    }
    private val rawTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#0A3D39")
        textSize = 8.5f
    }

    private val scroller = OverScroller(context)
    private var lastFlingX = 0
    private var lastFlingY = 0
    private var isScaling = false

    init {
        isFocusable = true
        isFocusableInTouchMode = true
    }

    private val scaleDetector = ScaleGestureDetector(
        context,
        object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScaleBegin(detector: ScaleGestureDetector): Boolean {
                isScaling = true
                scroller.forceFinished(true)
                return true
            }

            override fun onScale(detector: ScaleGestureDetector): Boolean {
                val cur = currentScale()
                val next = (cur * detector.scaleFactor).coerceIn(1f, 3.5f)
                val factor = next / cur
                viewMatrix.postScale(factor, factor, detector.focusX, detector.focusY)
                clampTranslation()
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
                if (!isEditable) return false
                val hit = hitTestCaret(e.x, e.y)
                if (hit != null) {
                    caret = hit
                    composingLength = 0
                    resetCaretBlink()
                    onCaretPlaced?.invoke(hit)
                    requestFocus()
                    showKeyboard()
                    invalidate()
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
                viewMatrix.postTranslate(-distanceX, -distanceY)
                clampTranslation()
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
                val s = currentScale()
                val sw = contentWidth * s
                val sh = contentHeight * s
                val minTx = min(0f, width - sw)
                val maxTx = if (sw < width) (width - sw) * 0.5f else 0f
                val minTy = min(0f, height - sh)
                viewMatrix.getValues(matrixValues)
                val cx = matrixValues[Matrix.MTRANS_X].roundToInt()
                val cy = matrixValues[Matrix.MTRANS_Y].roundToInt()
                lastFlingX = cx
                lastFlingY = cy
                scroller.fling(
                    cx, cy, velocityX.roundToInt(), velocityY.roundToInt(),
                    minTx.roundToInt(), maxTx.roundToInt(), minTy.roundToInt(), 0,
                )
                postInvalidateOnAnimation()
                return true
            }
        }
    )

    fun bindThemeBackdrop(colorArgb: Int) {
        if (backdropColor != colorArgb) {
            backdropColor = colorArgb
            invalidate()
        }
    }

    fun bindSnapshotAndCaret(nextSnapshot: LayoutSnapshot?, nextCaret: EditorCaret) {
        val prev = this.snapshot
        this.snapshot = nextSnapshot
        val caretChanged = this.caret != nextCaret
        this.caret = nextCaret
        if (prev?.mode != nextSnapshot?.mode ||
            prev?.pageCount != nextSnapshot?.pageCount ||
            prev?.documentName != nextSnapshot?.documentName
        ) {
            if (prev?.mode != nextSnapshot?.mode) {
                viewMatrix.reset()
            }
            rebuildPageTable()
        }
        if (caretChanged) {
            resetCaretBlink()
        }
        invalidate()
    }

    fun setEditable(editable: Boolean) {
        if (this.isEditable == editable) return
        this.isEditable = editable
        if (!editable) {
            composingLength = 0
            removeCallbacks(blinkRunnable)
            caretVisible = false
            hideKeyboard()
            clearFocus()
        } else {
            resetCaretBlink()
        }
        invalidate()
    }

    fun showKeyboard() {
        if (!isEditable) return
        requestFocus()
        val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
        imm?.showSoftInput(this, InputMethodManager.SHOW_IMPLICIT)
        resetCaretBlink()
    }

    fun hideKeyboard() {
        val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
        imm?.hideSoftInputFromWindow(windowToken, 0)
    }

    override fun onCheckIsTextEditor(): Boolean = isEditable

    override fun onCreateInputConnection(outAttrs: EditorInfo): InputConnection {
        outAttrs.inputType = InputType.TYPE_CLASS_TEXT or
            InputType.TYPE_TEXT_FLAG_MULTI_LINE or
            InputType.TYPE_TEXT_FLAG_CAP_SENTENCES or
            InputType.TYPE_TEXT_FLAG_AUTO_CORRECT
        outAttrs.imeOptions = EditorInfo.IME_FLAG_NO_EXTRACT_UI or EditorInfo.IME_ACTION_NONE

        return object : BaseInputConnection(this, false) {
            override fun commitText(text: CharSequence?, newCursorPosition: Int): Boolean {
                val str = text?.toString().orEmpty()
                if (composingLength > 0) {
                    onDeleteBackward?.invoke(composingLength)
                    composingLength = 0
                }
                if (str.isNotEmpty()) {
                    onInsertText?.invoke(str)
                    resetCaretBlink()
                }
                return true
            }

            override fun setComposingText(text: CharSequence?, newCursorPosition: Int): Boolean {
                val str = text?.toString().orEmpty()
                if (composingLength > 0) {
                    onDeleteBackward?.invoke(composingLength)
                }
                if (str.isNotEmpty()) {
                    onInsertText?.invoke(str)
                    composingLength = str.length
                } else {
                    composingLength = 0
                }
                resetCaretBlink()
                return true
            }

            override fun finishComposingText(): Boolean {
                composingLength = 0
                return true
            }

            override fun deleteSurroundingText(beforeLength: Int, afterLength: Int): Boolean {
                composingLength = 0
                if (beforeLength > 0) {
                    onDeleteBackward?.invoke(beforeLength)
                    resetCaretBlink()
                }
                return true
            }

            override fun sendKeyEvent(event: KeyEvent): Boolean {
                if (event.action == KeyEvent.ACTION_DOWN) {
                    when (event.keyCode) {
                        KeyEvent.KEYCODE_DEL -> {
                            composingLength = 0
                            onDeleteBackward?.invoke(1)
                            resetCaretBlink()
                            return true
                        }
                        KeyEvent.KEYCODE_ENTER -> {
                            composingLength = 0
                            onInsertText?.invoke("\n")
                            resetCaretBlink()
                            return true
                        }
                        KeyEvent.KEYCODE_DPAD_LEFT -> {
                            onMoveCaretHorizontal?.invoke(-1)
                            resetCaretBlink()
                            return true
                        }
                        KeyEvent.KEYCODE_DPAD_RIGHT -> {
                            onMoveCaretHorizontal?.invoke(1)
                            resetCaretBlink()
                            return true
                        }
                    }
                }
                return super.sendKeyEvent(event)
            }
        }
    }

    override fun onFocusChanged(gainFocus: Boolean, direction: Int, previouslyFocusedRect: android.graphics.Rect?) {
        super.onFocusChanged(gainFocus, direction, previouslyFocusedRect)
        if (gainFocus && isEditable) {
            resetCaretBlink()
        } else {
            removeCallbacks(blinkRunnable)
            caretVisible = false
            invalidate()
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (hasFocus() && isEditable) resetCaretBlink()
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(blinkRunnable)
        super.onDetachedFromWindow()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        rebuildPageTable()
        clampTranslation()
    }

    override fun computeScroll() {
        if (scroller.computeScrollOffset()) {
            val dx = (scroller.currX - lastFlingX).toFloat()
            val dy = (scroller.currY - lastFlingY).toFloat()
            lastFlingX = scroller.currX
            lastFlingY = scroller.currY
            viewMatrix.postTranslate(dx, dy)
            clampTranslation()
            invalidate()
            postInvalidateOnAnimation()
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (snapshot == null) return false
        scaleDetector.onTouchEvent(event)
        gestureDetector.onTouchEvent(event)
        return true
    }

    /**
     * Strict zero-allocation draw pass with viewport culling and live caret rendering.
     */
    override fun onDraw(canvas: Canvas) {
        canvas.drawColor(backdropColor)
        val snap = snapshot ?: return
        if (snap.pages.isEmpty() || pageTops.isEmpty() || width == 0) return

        viewMatrix.invert(inverseMatrix)
        scratchPoint[0] = 0f
        scratchPoint[1] = 0f
        inverseMatrix.mapPoints(scratchPoint)
        val visTop = scratchPoint[1] - 48f

        scratchPoint[0] = width.toFloat()
        scratchPoint[1] = height.toFloat()
        inverseMatrix.mapPoints(scratchPoint)
        val visBottom = scratchPoint[1] + 48f

        val shadowOff = 2f * resources.displayMetrics.density
        val m = snap.pageMetrics

        canvas.save()
        canvas.concat(viewMatrix)

        for (pIdx in snap.pages.indices) {
            val top = pageTops[pIdx]
            val ph = pageHeights[pIdx]
            if (top + ph < visTop) continue
            if (top > visBottom) break

            val pw = pageWidths[pIdx]
            val left = (contentWidth - pw) * 0.5f
            val page = snap.pages[pIdx]

            scratchRect.set(left, top, left + pw, top + ph)
            scratchShadow.set(left + 1f, top + shadowOff, left + pw + 1f, top + ph + shadowOff)
            canvas.drawRoundRect(scratchShadow, 4f, 4f, shadowPaint)
            canvas.drawRect(scratchRect, pagePaint)
            canvas.drawRect(scratchRect, pageBorderPaint)

            // Draw inside physical points (1 pt = 1 logical unit)
            canvas.save()
            canvas.translate(left, top)
            canvas.scale(baseScalePtToPx, baseScalePtToPx)

            if (snap.mode == LayoutMode.PAGINATED) {
                scratchRect.set(
                    m.marginLeftPt,
                    m.marginTopPt,
                    page.widthPt - m.marginRightPt,
                    page.heightPt - m.marginBottomPt,
                )
                canvas.drawRect(scratchRect, marginGuidePaint)
            }

            for (bIdx in page.blocks.indices) {
                when (val block = page.blocks[bIdx]) {
                    is LayoutBlock.ParagraphBlock -> {
                        val bx = m.marginLeftPt + block.xOffsetPt
                        val by = block.yOffsetPt
                        val isActive = isEditable && block.nodeId == caret.paragraphId

                        if (isActive) {
                            scratchRect.set(
                                bx - 4f,
                                by - 2f,
                                bx + block.widthPt + 4f,
                                by + block.heightPt + 2f,
                            )
                            canvas.drawRoundRect(scratchRect, 3f, 3f, activeBlockPaint)
                        }

                        canvas.save()
                        canvas.translate(bx, by)
                        block.layout.draw(canvas)

                        if (isActive && caretVisible && isEditable) {
                            drawCaret(canvas, block)
                        }
                        canvas.restore()
                    }
                    is LayoutBlock.TableBlock -> drawTableBlock(canvas, block, m.marginLeftPt)
                    is LayoutBlock.RawPlaceholderBlock -> {
                        val rx = m.marginLeftPt + block.xOffsetPt
                        val ry = block.yOffsetPt
                        scratchRect.set(rx, ry, rx + block.widthPt, ry + block.heightPt)
                        canvas.drawRoundRect(scratchRect, 4f, 4f, rawFillPaint)
                        canvas.drawRoundRect(scratchRect, 4f, 4f, rawStrokePaint)
                        canvas.drawText(
                            "Preserved RawXmlNode: <${block.qualifiedName}> (${block.rawCharCount} chars)",
                            rx + 8f,
                            ry + block.heightPt * 0.62f,
                            rawTextPaint,
                        )
                    }
                }
            }

            canvas.restore()
        }

        canvas.restore()
    }

    private fun drawCaret(canvas: Canvas, block: LayoutBlock.ParagraphBlock) {
        val layout = block.layout
        val maxOff = layout.text.length
        val safeOff = caret.offset.coerceIn(0, maxOff)
        val line = layout.getLineForOffset(safeOff)
        val x = layout.getPrimaryHorizontal(safeOff)
        val top = layout.getLineTop(line).toFloat()
        val bottom = layout.getLineBottom(line).toFloat()
        val caretW = (1.6f / baseScalePtToPx).coerceIn(1.1f, 2.4f)
        scratchRect.set(x - caretW * 0.5f, top, x + caretW * 0.5f, bottom)
        canvas.drawRect(scratchRect, caretPaint)
    }

    private fun drawTableBlock(
        canvas: Canvas,
        table: LayoutBlock.TableBlock,
        marginLeftPt: Float,
    ) {
        val baseX = marginLeftPt + table.xOffsetPt
        val baseY = table.yOffsetPt
        for (rIdx in table.rows.indices) {
            val row = table.rows[rIdx]
            for (cIdx in row.cells.indices) {
                val cell = row.cells[cIdx]
                val cx = baseX + cell.leftPt
                val cy = baseY + row.topPt
                scratchRect.set(cx, cy, cx + cell.widthPt, cy + cell.heightPt)
                val shade = cell.shadingColorArgb
                if (shade != null) {
                    cellFillPaint.color = shade
                    canvas.drawRect(scratchRect, cellFillPaint)
                }
                canvas.drawRect(scratchRect, cellBorderPaint)

                for (pIdx in cell.paragraphs.indices) {
                    val cp = cell.paragraphs[pIdx]
                    canvas.save()
                    canvas.translate(cx + 6f, cy + cp.yOffsetPt)
                    cp.layout.draw(canvas)
                    canvas.restore()
                }
            }
        }
    }

    /**
     * Touch-to-Offset Hit-Testing:
     * 1. Invert [viewMatrix] to convert screen `(sx, sy)` -> document coordinates.
     * 2. Locate target page and convert into physical points `(ptX, ptY)`.
     * 3. Binary search `page.blocks` for the tapped [LayoutBlock.ParagraphBlock].
     * 4. Map `(localX, localY)` via `getLineForVertical()` & `getOffsetForHorizontal()`.
     */
    private fun hitTestCaret(sx: Float, sy: Float): EditorCaret? {
        val snap = snapshot ?: return null
        if (snap.pages.isEmpty() || pageTops.isEmpty() || baseScalePtToPx <= 0f) return null

        viewMatrix.invert(inverseMatrix)
        scratchPoint[0] = sx
        scratchPoint[1] = sy
        inverseMatrix.mapPoints(scratchPoint)
        val docX = scratchPoint[0]
        val docY = scratchPoint[1]

        // Find page containing docY
        var pageIdx = -1
        for (i in pageTops.indices) {
            if (docY >= pageTops[i] && docY <= pageTops[i] + pageHeights[i]) {
                pageIdx = i
                break
            }
        }
        if (pageIdx < 0) return null

        val page = snap.pages[pageIdx]
        if (page.blocks.isEmpty()) return null
        val pageLeft = (contentWidth - pageWidths[pageIdx]) * 0.5f
        val ptX = (docX - pageLeft) / baseScalePtToPx
        val ptY = (docY - pageTops[pageIdx]) / baseScalePtToPx

        // Binary search over blocks sorted by yOffsetPt
        val blockIdx = binarySearchBlock(page.blocks, ptY)
        val candidate = page.blocks.getOrNull(blockIdx) as? LayoutBlock.ParagraphBlock
            ?: page.blocks.filterIsInstance<LayoutBlock.ParagraphBlock>()
                .minByOrNull { kotlin.math.abs((it.yOffsetPt + it.heightPt * 0.5f) - ptY) }
            ?: return null

        val localX = (ptX - (snap.pageMetrics.marginLeftPt + candidate.xOffsetPt)).coerceAtLeast(0f)
        val localY = (ptY - candidate.yOffsetPt).roundToInt().coerceIn(0, candidate.layout.height)
        val line = candidate.layout.getLineForVertical(localY)
        val offset = candidate.layout.getOffsetForHorizontal(line, localX)
        return EditorCaret(candidate.nodeId, offset)
    }

    private fun binarySearchBlock(blocks: List<LayoutBlock>, ptY: Float): Int {
        var lo = 0
        var hi = blocks.lastIndex
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            val b = blocks[mid]
            when {
                ptY < b.yOffsetPt -> hi = mid - 1
                ptY > b.yOffsetPt + b.heightPt -> lo = mid + 1
                else -> return mid
            }
        }
        return lo.coerceIn(0, blocks.lastIndex)
    }

    private fun resetCaretBlink() {
        removeCallbacks(blinkRunnable)
        caretVisible = true
        postDelayed(blinkRunnable, CARET_BLINK_MS)
        invalidate()
    }

    private fun rebuildPageTable() {
        val snap = snapshot
        if (snap == null || width <= 0) {
            pageTops = FloatArray(0)
            pageHeights = FloatArray(0)
            pageWidths = FloatArray(0)
            contentWidth = 0f
            contentHeight = 0f
            return
        }

        val count = snap.pages.size
        pageTops = FloatArray(count)
        pageHeights = FloatArray(count)
        pageWidths = FloatArray(count)
        contentWidth = width.toFloat()

        val firstPageWidthPt = snap.pages.firstOrNull()?.widthPt?.coerceAtLeast(100f) ?: 595.28f
        val availablePx = max(120f, width.toFloat() - sideMarginPx * 2f)
        baseScalePtToPx = availablePx / firstPageWidthPt

        var y = topMarginPx
        for (i in 0 until count) {
            val page = snap.pages[i]
            val pw = page.widthPt * baseScalePtToPx
            val ph = page.heightPt * baseScalePtToPx
            pageWidths[i] = pw
            pageHeights[i] = ph
            pageTops[i] = y
            y += ph + pageGapPx
        }
        contentHeight = max(height.toFloat(), y - pageGapPx + topMarginPx)
    }

    private fun currentScale(): Float {
        viewMatrix.getValues(matrixValues)
        return matrixValues[Matrix.MSCALE_X].coerceAtLeast(0.01f)
    }

    private fun clampTranslation() {
        viewMatrix.getValues(matrixValues)
        val scale = matrixValues[Matrix.MSCALE_X].coerceIn(1f, 3.5f)
        val sw = contentWidth * scale
        val sh = contentHeight * scale

        val tx = if (sw <= width) {
            (width - sw) * 0.5f
        } else {
            matrixValues[Matrix.MTRANS_X].coerceIn(width - sw, 0f)
        }
        val ty = if (sh <= height) {
            0f
        } else {
            matrixValues[Matrix.MTRANS_Y].coerceIn(height - sh, 0f)
        }

        matrixValues[Matrix.MSCALE_X] = scale
        matrixValues[Matrix.MSCALE_Y] = scale
        matrixValues[Matrix.MTRANS_X] = tx
        matrixValues[Matrix.MTRANS_Y] = ty
        viewMatrix.setValues(matrixValues)
    }

    companion object {
        private const val CARET_BLINK_MS = 530L
    }
}
