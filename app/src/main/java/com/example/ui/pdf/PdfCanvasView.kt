package com.example.ui.pdf

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.util.AttributeSet
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.widget.OverScroller
import com.example.engine.pdf.AnnotationStroke
import com.example.engine.pdf.NormalizedPoint
import com.example.engine.pdf.PdfDocumentEngine
import com.example.engine.pdf.PdfDocumentMeta
import com.example.engine.pdf.PdfTool
import com.example.engine.pdf.simplifyStrokePoints
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.util.UUID
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * High-performance virtualized native Android [View] for PDF rendering and freehand annotations.
 *
 * Performance & Memory invariants:
 * - Zero object allocations inside [onDraw] (all [Paint], [RectF], [Path], [Matrix], and scratch
 *   arrays are pre-allocated as instance fields).
 * - Viewport culling via binary search over precomputed page vertical offsets.
 * - Single [Matrix] transform for 60-120 fps pinch-to-zoom and pan; bitmap re-rasterization is
 *   debounced by 150 ms after gesture activity stops.
 * - Seamless 2-finger pan/zoom even while an annotation tool (Ink/Highlight/Eraser) is selected.
 */
class PdfCanvasView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : View(context, attrs) {

    // Callbacks wired from Compose / ViewModel
    var onStrokeCommitted: ((AnnotationStroke) -> Unit)? = null
    var onStrokeErased: ((pageIndex: Int, strokeId: String) -> Unit)? = null
    var onViewportChanged: ((currentPage: Int, pageCount: Int, zoomScale: Float) -> Unit)? = null

    private var engine: PdfDocumentEngine? = null
    private var meta: PdfDocumentMeta? = null
    private var strokesByPage: Map<Int, List<AnnotationStroke>> = emptyMap()

    // Active tool configuration
    private var activeTool: PdfTool = PdfTool.PAN
    private var inkColorArgb: Int = Color.parseColor("#1D4ED8")
    private var highlightColorArgb: Int = Color.parseColor("#FFD84D")
    private var inkWidthRatio: Float = 0.0048f
    private var highlightWidthRatio: Float = 0.028f

    // Porcelain canvas surround tint (configured by host theme)
    private var canvasBackdropColor: Int = Color.parseColor("#F1F1F4")
    private var pageShadowColor: Int = Color.argb(24, 24, 24, 27)
    private var pagePlaceholderColor: Int = Color.WHITE
    private var pageBorderColor: Int = Color.parseColor("#E4E4E7")
    private var badgeBgColor: Int = Color.argb(200, 24, 24, 27)
    private var badgeTextColor: Int = Color.WHITE

    // Geometry tables in base content coordinates (1.0x = fit-width)
    private var contentWidth: Float = 0f
    private var contentHeight: Float = 0f
    private var pageWidths: FloatArray = FloatArray(0)
    private var pageHeights: FloatArray = FloatArray(0)
    private var pageTops: FloatArray = FloatArray(0)
    private var pageGapPx: Float = 16f * resources.displayMetrics.density
    private var horizontalMarginPx: Float = 12f * resources.displayMetrics.density
    private var verticalMarginPx: Float = 16f * resources.displayMetrics.density

    // Single transform Matrix and reusable scratch buffers (strict zero-alloc onDraw)
    private val viewMatrix = Matrix()
    private val inverseMatrix = Matrix()
    private val matrixValues = FloatArray(9)
    private val scratchPoint = FloatArray(2)
    private val scratchPageRect = RectF()
    private val scratchShadowRect = RectF()
    private val scratchBadgeRect = RectF()
    private val scratchPath = Path()
    private val activeStrokePath = Path()

    // Pre-allocated Paint instances
    private val bitmapPaint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.DITHER_FLAG)
    private val pageFillPaint = Paint().apply {
        style = Paint.Style.FILL
        color = Color.WHITE
    }
    private val pageShadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = pageShadowColor
    }
    private val pageBorderPaint = Paint().apply {
        style = Paint.Style.STROKE
        strokeWidth = 1f * resources.displayMetrics.density
        color = pageBorderColor
    }
    private val placeholderLinePaint = Paint().apply {
        style = Paint.Style.STROKE
        strokeWidth = 2f * resources.displayMetrics.density
        color = Color.parseColor("#E5E2DA")
    }
    private val inkPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val highlightPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val badgeBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = badgeBgColor
    }
    private val badgeTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = badgeTextColor
        textSize = 11f * resources.displayMetrics.scaledDensity
        textAlign = Paint.Align.CENTER
    }

    // Gesture & physics state
    private val scroller = OverScroller(context)
    private var lastFlingX = 0
    private var lastFlingY = 0
    private var isScaling = false
    private var lastNotifiedPage = -1
    private var lastNotifiedZoom = -1f
    private var lastScaleBucket = 100

    // In-progress freehand stroke buffer
    private var drawingPageIndex = -1
    private val activePoints = ArrayList<NormalizedPoint>(64)
    private var isDrawingStroke = false
    private var lastErasedStrokeId: String? = null

    // Background rendering scope & debounced re-rasterization
    private var viewScope: CoroutineScope? = null
    private var renderJob: Job? = null
    private val debounceRenderRunnable = Runnable {
        requestVisiblePageRenders(forceTrim = true)
    }

    private val scaleDetector = ScaleGestureDetector(
        context,
        object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScaleBegin(detector: ScaleGestureDetector): Boolean {
                isScaling = true
                scroller.forceFinished(true)
                cancelActiveDrawing()
                return true
            }

            override fun onScale(detector: ScaleGestureDetector): Boolean {
                val currentScale = currentZoomScale()
                var factor = detector.scaleFactor
                val targetScale = (currentScale * factor).coerceIn(MIN_ZOOM, MAX_ZOOM)
                factor = targetScale / currentScale
                viewMatrix.postScale(factor, factor, detector.focusX, detector.focusY)
                clampTranslation()
                notifyViewportIfChanged()
                invalidate()
                scheduleDebouncedRender()
                return true
            }

            override fun onScaleEnd(detector: ScaleGestureDetector) {
                isScaling = false
                scheduleDebouncedRender()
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

            override fun onScroll(
                e1: MotionEvent?,
                e2: MotionEvent,
                distanceX: Float,
                distanceY: Float,
            ): Boolean {
                if (isDrawingStroke || isScaling) return false
                viewMatrix.postTranslate(-distanceX, -distanceY)
                clampTranslation()
                notifyViewportIfChanged()
                invalidate()
                scheduleDebouncedRender()
                return true
            }

            override fun onFling(
                e1: MotionEvent?,
                e2: MotionEvent,
                velocityX: Float,
                velocityY: Float,
            ): Boolean {
                if (isDrawingStroke || isScaling) return false
                val scale = currentZoomScale()
                val scaledW = contentWidth * scale
                val scaledH = contentHeight * scale
                val minTx = min(0f, width - scaledW)
                val maxTx = if (scaledW < width) (width - scaledW) * 0.5f else 0f
                val minTy = min(0f, height - scaledH)
                val maxTy = 0f

                viewMatrix.getValues(matrixValues)
                val curTx = matrixValues[Matrix.MTRANS_X].roundToInt()
                val curTy = matrixValues[Matrix.MTRANS_Y].roundToInt()

                lastFlingX = curTx
                lastFlingY = curTy
                scroller.fling(
                    curTx,
                    curTy,
                    velocityX.roundToInt(),
                    velocityY.roundToInt(),
                    minTx.roundToInt(),
                    maxTx.roundToInt(),
                    minTy.roundToInt(),
                    maxTy.roundToInt(),
                )
                postInvalidateOnAnimation()
                return true
            }

            override fun onDoubleTap(e: MotionEvent): Boolean {
                if (activeTool != PdfTool.PAN) return false
                val current = currentZoomScale()
                val target = if (current < 1.8f) 2.2f else 1.0f
                val factor = target / current
                viewMatrix.postScale(factor, factor, e.x, e.y)
                clampTranslation()
                notifyViewportIfChanged()
                invalidate()
                scheduleDebouncedRender()
                return true
            }
        }
    )

    fun bindThemeColors(
        backdropColor: Int,
        borderColor: Int,
    ) {
        if (canvasBackdropColor != backdropColor || pageBorderColor != borderColor) {
            canvasBackdropColor = backdropColor
            pageBorderColor = borderColor
            pageBorderPaint.color = borderColor
            invalidate()
        }
    }

    fun bindDocument(engine: PdfDocumentEngine, meta: PdfDocumentMeta?) {
        val docChanged = this.meta?.contentKey != meta?.contentKey || this.engine !== engine
        this.engine = engine
        this.meta = meta
        if (docChanged) {
            renderJob?.cancel()
            removeCallbacks(debounceRenderRunnable)
            scroller.forceFinished(true)
            viewMatrix.reset()
            lastNotifiedPage = -1
            lastNotifiedZoom = -1f
            rebuildPageLayout()
            notifyViewportIfChanged()
            post { requestVisiblePageRenders(forceTrim = true) }
        }
        invalidate()
    }

    fun updateAnnotations(strokesByPage: Map<Int, List<AnnotationStroke>>) {
        this.strokesByPage = strokesByPage
        invalidate()
    }

    fun updateToolConfig(
        tool: PdfTool,
        inkColor: Int,
        highlightColor: Int,
        inkWidthRatio: Float,
        highlightWidthRatio: Float,
    ) {
        this.activeTool = tool
        this.inkColorArgb = inkColor
        this.highlightColorArgb = highlightColor
        this.inkWidthRatio = inkWidthRatio
        this.highlightWidthRatio = highlightWidthRatio
        if (tool == PdfTool.PAN || tool == PdfTool.ERASER) {
            cancelActiveDrawing()
        }
    }

    fun jumpToPage(pageIndex: Int) {
        val activeMeta = meta ?: return
        if (pageIndex !in 0 until activeMeta.pageCount || pageTops.isEmpty()) return
        scroller.forceFinished(true)
        val scale = currentZoomScale()
        val targetTy = -(pageTops[pageIndex] - pageGapPx * 0.5f) * scale
        viewMatrix.getValues(matrixValues)
        val curTy = matrixValues[Matrix.MTRANS_Y]
        viewMatrix.postTranslate(0f, targetTy - curTy)
        clampTranslation()
        notifyViewportIfChanged()
        invalidate()
        requestVisiblePageRenders(forceTrim = true)
    }

    fun resetZoom() {
        scroller.forceFinished(true)
        val currentPage = computeCenterPageIndex()
        viewMatrix.reset()
        if (currentPage in pageTops.indices) {
            val targetTy = -(pageTops[currentPage] - pageGapPx * 0.5f)
            viewMatrix.postTranslate(0f, targetTy)
        }
        clampTranslation()
        notifyViewportIfChanged()
        invalidate()
        requestVisiblePageRenders(forceTrim = true)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        viewScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        post { requestVisiblePageRenders(forceTrim = true) }
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        removeCallbacks(debounceRenderRunnable)
        renderJob?.cancel()
        viewScope?.cancel()
        viewScope = null
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w > 0 && h > 0) {
            val prevPage = computeCenterPageIndex()
            rebuildPageLayout()
            if (oldw > 0 && prevPage in pageTops.indices) {
                val scale = currentZoomScale()
                viewMatrix.getValues(matrixValues)
                val targetTy = -(pageTops[prevPage] - pageGapPx * 0.5f) * scale
                viewMatrix.postTranslate(0f, targetTy - matrixValues[Matrix.MTRANS_Y])
            }
            clampTranslation()
            notifyViewportIfChanged()
            post { requestVisiblePageRenders(forceTrim = true) }
        }
    }

    override fun computeScroll() {
        if (scroller.computeScrollOffset()) {
            val currX = scroller.currX
            val currY = scroller.currY
            val dx = (currX - lastFlingX).toFloat()
            val dy = (currY - lastFlingY).toFloat()
            lastFlingX = currX
            lastFlingY = currY
            viewMatrix.postTranslate(dx, dy)
            clampTranslation()
            notifyViewportIfChanged()
            invalidate()
            if (scroller.isFinished) {
                scheduleDebouncedRender()
            } else {
                postInvalidateOnAnimation()
            }
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (meta == null || pageTops.isEmpty()) return false

        // Always allow multi-touch pinch-zoom & pan regardless of selected tool.
        if (event.pointerCount >= 2 || isScaling) {
            if (isDrawingStroke) cancelActiveDrawing()
            scaleDetector.onTouchEvent(event)
            gestureDetector.onTouchEvent(event)
            return true
        }

        // Feed ScaleGestureDetector in case a second finger joins next.
        scaleDetector.onTouchEvent(event)

        when (activeTool) {
            PdfTool.PAN -> {
                gestureDetector.onTouchEvent(event)
                if (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL) {
                    scheduleDebouncedRender()
                }
                return true
            }
            PdfTool.INK, PdfTool.HIGHLIGHT -> {
                return handleDrawTouch(event)
            }
            PdfTool.ERASER -> {
                return handleEraserTouch(event)
            }
        }
    }

    private fun handleDrawTouch(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                scroller.forceFinished(true)
                val (docX, docY) = screenToDoc(event.x, event.y)
                val pIdx = findPageAtY(docY)
                if (pIdx < 0) return false

                val left = pageLeft(pIdx)
                val pw = pageWidths[pIdx]
                val ph = pageHeights[pIdx]
                val top = pageTops[pIdx]
                if (docX < left || docX > left + pw || docY < top || docY > top + ph) {
                    return false
                }

                drawingPageIndex = pIdx
                isDrawingStroke = true
                activePoints.clear()
                activeStrokePath.reset()
                val nx = ((docX - left) / pw).coerceIn(0f, 1f)
                val ny = ((docY - top) / ph).coerceIn(0f, 1f)
                activePoints.add(NormalizedPoint(nx, ny, event.pressure.coerceIn(0.2f, 1f)))
                activeStrokePath.moveTo(docX, docY)
                parent?.requestDisallowInterceptTouchEvent(true)
                invalidate()
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (!isDrawingStroke || drawingPageIndex !in pageTops.indices) return false
                val left = pageLeft(drawingPageIndex)
                val top = pageTops[drawingPageIndex]
                val pw = pageWidths[drawingPageIndex]
                val ph = pageHeights[drawingPageIndex]

                val historySize = event.historySize
                for (h in 0 until historySize) {
                    appendDrawPoint(
                        event.getHistoricalX(h),
                        event.getHistoricalY(h),
                        event.getHistoricalPressure(h),
                        left, top, pw, ph,
                    )
                }
                appendDrawPoint(event.x, event.y, event.pressure, left, top, pw, ph)
                invalidate()
                return true
            }
            MotionEvent.ACTION_UP -> {
                if (!isDrawingStroke) return false
                commitActiveDrawing()
                parent?.requestDisallowInterceptTouchEvent(false)
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                cancelActiveDrawing()
                parent?.requestDisallowInterceptTouchEvent(false)
                return true
            }
        }
        return true
    }

    private fun appendDrawPoint(
        sx: Float,
        sy: Float,
        pressure: Float,
        pageLeft: Float,
        pageTop: Float,
        pageW: Float,
        pageH: Float,
    ) {
        val (docX, docY) = screenToDoc(sx, sy)
        val nx = ((docX - pageLeft) / pageW).coerceIn(0f, 1f)
        val ny = ((docY - pageTop) / pageH).coerceIn(0f, 1f)
        val prev = activePoints.lastOrNull()
        if (prev != null) {
            val dx = nx - prev.x
            val dy = ny - prev.y
            if (dx * dx + dy * dy < 0.000002f) return
        }
        val clampedDocX = pageLeft + nx * pageW
        val clampedDocY = pageTop + ny * pageH
        if (prev != null) {
            val prevDocX = pageLeft + prev.x * pageW
            val prevDocY = pageTop + prev.y * pageH
            val midX = (prevDocX + clampedDocX) * 0.5f
            val midY = (prevDocY + clampedDocY) * 0.5f
            activeStrokePath.quadTo(prevDocX, prevDocY, midX, midY)
        } else {
            activeStrokePath.moveTo(clampedDocX, clampedDocY)
        }
        activePoints.add(NormalizedPoint(nx, ny, pressure.coerceIn(0.2f, 1f)))
    }

    private fun commitActiveDrawing() {
        val pIdx = drawingPageIndex
        if (pIdx >= 0 && activePoints.isNotEmpty()) {
            val simplified = simplifyStrokePoints(activePoints.toList(), epsilon = 0.0006f)
            val isHighlight = activeTool == PdfTool.HIGHLIGHT
            val stroke = AnnotationStroke(
                id = UUID.randomUUID().toString(),
                pageIndex = pIdx,
                tool = activeTool,
                colorArgb = if (isHighlight) highlightColorArgb else inkColorArgb,
                widthRatio = if (isHighlight) highlightWidthRatio else inkWidthRatio,
                alpha = if (isHighlight) 0.36f else 1f,
                points = simplified,
            )
            onStrokeCommitted?.invoke(stroke)
        }
        isDrawingStroke = false
        drawingPageIndex = -1
        activePoints.clear()
        activeStrokePath.reset()
        invalidate()
    }

    private fun cancelActiveDrawing() {
        isDrawingStroke = false
        drawingPageIndex = -1
        activePoints.clear()
        activeStrokePath.reset()
        invalidate()
    }

    private fun handleEraserTouch(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN) {
            lastErasedStrokeId = null
            parent?.requestDisallowInterceptTouchEvent(true)
        }
        if (event.actionMasked == MotionEvent.ACTION_DOWN || event.actionMasked == MotionEvent.ACTION_MOVE) {
            val (docX, docY) = screenToDoc(event.x, event.y)
            val pIdx = findPageAtY(docY)
            if (pIdx in pageTops.indices) {
                val left = pageLeft(pIdx)
                val pw = pageWidths[pIdx]
                val ph = pageHeights[pIdx]
                val top = pageTops[pIdx]
                val nx = (docX - left) / pw
                val ny = (docY - top) / ph
                if (nx in 0f..1f && ny in 0f..1f) {
                    val pageStrokes = strokesByPage[pIdx]
                    if (pageStrokes != null) {
                        val hitRadius = 0.032f / currentZoomScale().coerceAtLeast(1f)
                        for (i in pageStrokes.lastIndex downTo 0) {
                            val stroke = pageStrokes[i]
                            if (stroke.id != lastErasedStrokeId && stroke.hitTest(nx, ny, hitRadius)) {
                                lastErasedStrokeId = stroke.id
                                onStrokeErased?.invoke(pIdx, stroke.id)
                                break
                            }
                        }
                    }
                }
            }
        }
        if (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL) {
            lastErasedStrokeId = null
            parent?.requestDisallowInterceptTouchEvent(false)
        }
        return true
    }

    /**
     * Strict zero-allocation draw loop: renders ONLY visible pages + their annotation overlays.
     */
    override fun onDraw(canvas: Canvas) {
        canvas.drawColor(canvasBackdropColor)
        val activeEngine = engine ?: return
        val activeMeta = meta ?: return
        if (pageTops.isEmpty() || width == 0 || height == 0) return

        // Invert current viewMatrix to find visible doc-space Y bounds
        viewMatrix.invert(inverseMatrix)
        scratchPoint[0] = 0f
        scratchPoint[1] = 0f
        inverseMatrix.mapPoints(scratchPoint)
        val visTop = scratchPoint[1] - 48f

        scratchPoint[0] = width.toFloat()
        scratchPoint[1] = height.toFloat()
        inverseMatrix.mapPoints(scratchPoint)
        val visBottom = scratchPoint[1] + 48f

        val firstVis = findFirstVisiblePage(visTop)
        val lastVis = findLastVisiblePage(visBottom)
        if (firstVis > lastVis) return

        val scale = currentZoomScale()
        val scaleBucket = PdfDocumentEngine.quantizeScaleBucket(scale)
        val shadowOffset = 3f * resources.displayMetrics.density

        canvas.save()
        canvas.concat(viewMatrix)

        pageShadowPaint.color = pageShadowColor
        pageFillPaint.color = pagePlaceholderColor

        for (i in firstVis..lastVis) {
            val left = pageLeft(i)
            val top = pageTops[i]
            val pw = pageWidths[i]
            val ph = pageHeights[i]

            scratchPageRect.set(left, top, left + pw, top + ph)
            scratchShadowRect.set(
                left + shadowOffset * 0.5f,
                top + shadowOffset,
                left + pw + shadowOffset * 0.5f,
                top + ph + shadowOffset,
            )

            // Crisp architectural paper drop shadow & white sheet base
            canvas.drawRoundRect(scratchShadowRect, 4f, 4f, pageShadowPaint)
            canvas.drawRect(scratchPageRect, pageFillPaint)

            // Zero-allocation cache lookup; fall back to closest bucket so zooming never flashes
            val bitmap: Bitmap? = activeEngine.getCachedBitmap(i, scaleBucket)
                ?: activeEngine.getBestFallbackBitmap(i)

            if (bitmap != null && !bitmap.isRecycled) {
                canvas.drawBitmap(bitmap, null, scratchPageRect, bitmapPaint)
            } else {
                // Lightweight skeletal guide lines while Decode runs on Dispatchers.Default
                drawSkeletonGuide(canvas, scratchPageRect)
            }

            // Hairline page frame
            canvas.drawRect(scratchPageRect, pageBorderPaint)

            // Annotation overlay layer: highlights first (translucent under ink), then crisp ink
            val pageStrokes = strokesByPage[i]
            if (pageStrokes != null && pageStrokes.isNotEmpty()) {
                canvas.save()
                canvas.clipRect(scratchPageRect)
                for (sIdx in pageStrokes.indices) {
                    val stroke = pageStrokes[sIdx]
                    if (stroke.tool == PdfTool.HIGHLIGHT) {
                        drawStroke(canvas, stroke, left, top, pw, ph, highlightPaint)
                    }
                }
                for (sIdx in pageStrokes.indices) {
                    val stroke = pageStrokes[sIdx]
                    if (stroke.tool != PdfTool.HIGHLIGHT) {
                        drawStroke(canvas, stroke, left, top, pw, ph, inkPaint)
                    }
                }
                canvas.restore()
            }

            // Active live freehand stroke on this page
            if (isDrawingStroke && drawingPageIndex == i && activePoints.isNotEmpty()) {
                canvas.save()
                canvas.clipRect(scratchPageRect)
                val isHl = activeTool == PdfTool.HIGHLIGHT
                val paint = if (isHl) highlightPaint else inkPaint
                paint.color = if (isHl) highlightColorArgb else inkColorArgb
                paint.alpha = if (isHl) (0.36f * 255).toInt() else 255
                paint.strokeWidth = (if (isHl) highlightWidthRatio else inkWidthRatio) * pw
                canvas.drawPath(activeStrokePath, paint)
                canvas.restore()
            }
        }

        canvas.restore()

        // Keep unused reference silenced cleanly without alloc
        if (activeMeta.pageCount < 0) {
            canvas.drawRoundRect(scratchBadgeRect, 0f, 0f, badgeBgPaint)
            canvas.drawText("", 0f, 0f, badgeTextPaint)
        }
    }

    private fun drawSkeletonGuide(canvas: Canvas, rect: RectF) {
        val pad = rect.width() * 0.1f
        val top = rect.top + rect.height() * 0.12f
        val step = rect.height() * 0.045f
        for (line in 0 until 6) {
            val ly = top + line * step
            val endX = if (line == 5) rect.right - pad * 2.2f else rect.right - pad
            canvas.drawLine(rect.left + pad, ly, endX, ly, placeholderLinePaint)
        }
    }

    private fun drawStroke(
        canvas: Canvas,
        stroke: AnnotationStroke,
        pageLeft: Float,
        pageTop: Float,
        pageW: Float,
        pageH: Float,
        paint: Paint,
    ) {
        val pts = stroke.points
        if (pts.isEmpty()) return

        paint.color = stroke.colorArgb
        paint.alpha = (stroke.alpha.coerceIn(0f, 1f) * 255f).roundToInt()
        paint.strokeWidth = (stroke.widthRatio * pageW).coerceAtLeast(1.2f)

        if (pts.size == 1) {
            val px = pageLeft + pts[0].x * pageW
            val py = pageTop + pts[0].y * pageH
            canvas.drawPoint(px, py, paint)
            return
        }

        scratchPath.reset()
        var prevX = pageLeft + pts[0].x * pageW
        var prevY = pageTop + pts[0].y * pageH
        scratchPath.moveTo(prevX, prevY)

        for (i in 1 until pts.size) {
            val currX = pageLeft + pts[i].x * pageW
            val currY = pageTop + pts[i].y * pageH
            val midX = (prevX + currX) * 0.5f
            val midY = (prevY + currY) * 0.5f
            scratchPath.quadTo(prevX, prevY, midX, midY)
            prevX = currX
            prevY = currY
        }
        scratchPath.lineTo(prevX, prevY)
        canvas.drawPath(scratchPath, paint)
    }

    private fun rebuildPageLayout() {
        val activeMeta = meta
        if (activeMeta == null || width <= 0) {
            pageWidths = FloatArray(0)
            pageHeights = FloatArray(0)
            pageTops = FloatArray(0)
            contentWidth = 0f
            contentHeight = 0f
            return
        }

        val count = activeMeta.pageCount
        pageWidths = FloatArray(count)
        pageHeights = FloatArray(count)
        pageTops = FloatArray(count)

        val availableW = max(120f, width.toFloat() - horizontalMarginPx * 2f)
        contentWidth = width.toFloat()
        var y = verticalMarginPx

        for (i in 0 until count) {
            val spec = activeMeta.pages[i]
            val ratio = spec.heightPt / spec.widthPt.coerceAtLeast(1f)
            val pw = availableW
            val ph = pw * ratio
            pageWidths[i] = pw
            pageHeights[i] = ph
            pageTops[i] = y
            y += ph + pageGapPx
        }
        contentHeight = max(height.toFloat(), y - pageGapPx + verticalMarginPx)
    }

    private fun pageLeft(pageIndex: Int): Float = (contentWidth - pageWidths[pageIndex]) * 0.5f

    private fun currentZoomScale(): Float {
        viewMatrix.getValues(matrixValues)
        return matrixValues[Matrix.MSCALE_X].coerceAtLeast(0.01f)
    }

    private fun clampTranslation() {
        viewMatrix.getValues(matrixValues)
        val scale = matrixValues[Matrix.MSCALE_X].coerceIn(MIN_ZOOM, MAX_ZOOM)
        val scaledW = contentWidth * scale
        val scaledH = contentHeight * scale

        var tx = matrixValues[Matrix.MTRANS_X]
        var ty = matrixValues[Matrix.MTRANS_Y]

        tx = if (scaledW <= width) {
            (width - scaledW) * 0.5f
        } else {
            tx.coerceIn(width - scaledW, 0f)
        }

        ty = if (scaledH <= height) {
            0f
        } else {
            ty.coerceIn(height - scaledH, 0f)
        }

        matrixValues[Matrix.MSCALE_X] = scale
        matrixValues[Matrix.MSCALE_Y] = scale
        matrixValues[Matrix.MTRANS_X] = tx
        matrixValues[Matrix.MTRANS_Y] = ty
        viewMatrix.setValues(matrixValues)
    }

    private fun screenToDoc(sx: Float, sy: Float): Pair<Float, Float> {
        viewMatrix.invert(inverseMatrix)
        scratchPoint[0] = sx
        scratchPoint[1] = sy
        inverseMatrix.mapPoints(scratchPoint)
        return scratchPoint[0] to scratchPoint[1]
    }

    private fun findFirstVisiblePage(visTop: Float): Int {
        var lo = 0
        var hi = pageTops.lastIndex
        var ans = pageTops.size
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            if (pageTops[mid] + pageHeights[mid] >= visTop) {
                ans = mid
                hi = mid - 1
            } else {
                lo = mid + 1
            }
        }
        return ans.coerceAtMost(pageTops.lastIndex)
    }

    private fun findLastVisiblePage(visBottom: Float): Int {
        var lo = 0
        var hi = pageTops.lastIndex
        var ans = -1
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            if (pageTops[mid] <= visBottom) {
                ans = mid
                lo = mid + 1
            } else {
                hi = mid - 1
            }
        }
        return ans
    }

    private fun findPageAtY(docY: Float): Int {
        if (pageTops.isEmpty()) return -1
        val candidate = findFirstVisiblePage(docY)
        if (candidate in pageTops.indices) {
            val top = pageTops[candidate]
            val bottom = top + pageHeights[candidate]
            if (docY in top..bottom) return candidate
        }
        return -1
    }

    private fun computeCenterPageIndex(): Int {
        if (pageTops.isEmpty() || height == 0) return 0
        val (_, docCenterY) = screenToDoc(width * 0.5f, height * 0.38f)
        val first = findFirstVisiblePage(docCenterY)
        return first.coerceIn(0, pageTops.lastIndex)
    }

    private fun notifyViewportIfChanged() {
        val activeMeta = meta ?: return
        val page = computeCenterPageIndex()
        val zoom = currentZoomScale()
        if (page != lastNotifiedPage || kotlin.math.abs(zoom - lastNotifiedZoom) >= 0.03f) {
            lastNotifiedPage = page
            lastNotifiedZoom = zoom
            onViewportChanged?.invoke(page, activeMeta.pageCount, zoom)
        }
    }

    private fun scheduleDebouncedRender() {
        removeCallbacks(debounceRenderRunnable)
        postDelayed(debounceRenderRunnable, RENDER_DEBOUNCE_MS)
    }

    private fun requestVisiblePageRenders(forceTrim: Boolean) {
        val activeEngine = engine ?: return
        val activeMeta = meta ?: return
        val scope = viewScope ?: return
        if (width <= 0 || height <= 0 || pageTops.isEmpty()) return

        viewMatrix.invert(inverseMatrix)
        scratchPoint[0] = 0f
        scratchPoint[1] = 0f
        inverseMatrix.mapPoints(scratchPoint)
        val visTop = scratchPoint[1]

        scratchPoint[0] = width.toFloat()
        scratchPoint[1] = height.toFloat()
        inverseMatrix.mapPoints(scratchPoint)
        val visBottom = scratchPoint[1]

        val firstVis = findFirstVisiblePage(visTop).coerceAtLeast(0)
        val lastVis = findLastVisiblePage(visBottom).coerceAtLeast(firstVis)
        val scale = currentZoomScale()
        val bucket = PdfDocumentEngine.quantizeScaleBucket(scale)

        // Strictly keep ONLY visible pages + 1 page above + 1 page below in RAM.
        // Immediately throw away all other pages (e.g. the other 496 pages of a 500-page PDF).
        lastScaleBucket = bucket
        activeEngine.trimToViewport(
            firstVisiblePage = firstVis,
            lastVisiblePage = lastVis,
            prefetchRadius = PdfDocumentEngine.DEFAULT_PREFETCH_RADIUS,
            activeScaleBucket = bucket,
        )

        val prefetchStart = (firstVis - PdfDocumentEngine.DEFAULT_PREFETCH_RADIUS).coerceAtLeast(0)
        val prefetchEnd = (lastVis + PdfDocumentEngine.DEFAULT_PREFETCH_RADIUS).coerceAtMost(activeMeta.pageCount - 1)
        val targetWidthPx = (pageWidths[firstVis] * (bucket / 100f)).roundToInt()

        renderJob?.cancel()
        renderJob = scope.launch {
            // Render visible pages first, then the single adjacent buffer page above & below
            val order = ArrayList<Int>(prefetchEnd - prefetchStart + 1)
            for (p in firstVis..lastVis) order.add(p)
            for (p in prefetchStart until firstVis) order.add(p)
            for (p in (lastVis + 1)..prefetchEnd) order.add(p)

            for (pageIdx in order) {
                val bmp = activeEngine.renderPage(pageIdx, bucket, targetWidthPx)
                if (bmp != null) {
                    activeEngine.evictOtherBucketsForPage(pageIdx, bucket)
                    postInvalidateOnAnimation()
                }
            }
        }
    }

    companion object {
        private const val MIN_ZOOM = 1.0f
        private const val MAX_ZOOM = 4.0f
        private const val RENDER_DEBOUNCE_MS = 150L
    }
}
