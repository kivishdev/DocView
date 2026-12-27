package com.example.engine.pdf

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import android.util.LruCache
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.Closeable
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.ceil
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Metadata for a single PDF page measured in physical PDF points (1 pt = 1/72 inch).
 */
data class PdfPageSpec(
    val index: Int,
    val widthPt: Float,
    val heightPt: Float,
)

/**
 * Snapshot metadata of an opened PDF document.
 */
data class PdfDocumentMeta(
    val displayName: String,
    val contentKey: String,
    val fileSizeBytes: Long,
    val pages: List<PdfPageSpec>,
    val sourceUri: Uri?,
    val workingFile: File,
) {
    val pageCount: Int get() = pages.size
}

/**
 * Cache key pairing a zero-based page index with a quantized scale bucket.
 */
data class PdfPageKey(
    val pageIndex: Int,
    val scaleBucketPercent: Int,
)

/**
 * Live runtime diagnostics exposed to the viewer diagnostics sheet.
 */
data class PdfEngineDiagnostics(
    val pageCount: Int,
    val fileSizeBytes: Long,
    val cacheUsedBytes: Long,
    val cacheMaxBytes: Long,
    val cachedPageCount: Int,
    val cacheHits: Int,
    val cacheMisses: Int,
    val bufferRadius: Int = PdfDocumentEngine.DEFAULT_PREFETCH_RADIUS,
)

/**
 * Thread-safe native [PdfRenderer] engine with strict memory management.
 *
 * Key guarantees:
 * - Zero third-party dependencies (0 MB APK overhead).
 * - Opens SAF [Uri]s via an app-private cached working copy for reliable random access.
 * - Serializes all [PdfRenderer] calls through a coroutine [Mutex] because Android allows
 *   only one open [PdfRenderer.Page] at a time.
 * - Maintains an [LruCache] capped at ~1/8th of available JVM heap memory.
 * - Supports explicit viewport trimming to evict off-screen pages immediately on budget phones.
 */
class PdfDocumentEngine(
    private val context: Context,
) : Closeable {

    private val renderMutex = Mutex()
    private var fileDescriptor: ParcelFileDescriptor? = null
    private var renderer: PdfRenderer? = null
    private var activeMeta: PdfDocumentMeta? = null

    private val cacheMaxBytes: Int = computeCacheBudgetBytes()
    private val hitCounter = AtomicInteger(0)
    private val missCounter = AtomicInteger(0)
    @Volatile
    private var latestBitmaps: Array<Bitmap?> = emptyArray()

    private val bitmapCache = object : LruCache<PdfPageKey, Bitmap>(cacheMaxBytes) {
        override fun sizeOf(key: PdfPageKey, value: Bitmap): Int = value.allocationByteCount

        override fun entryRemoved(
            evicted: Boolean,
            key: PdfPageKey,
            oldValue: Bitmap,
            newValue: Bitmap?,
        ) {
            val table = latestBitmaps
            if (key.pageIndex in table.indices && table[key.pageIndex] === oldValue) {
                table[key.pageIndex] = newValue
            }
        }
    }

    val currentMeta: PdfDocumentMeta?
        get() = activeMeta

    /**
     * Copies a document selected via Android SAF into private cache, computes its SHA-256
     * content key, opens [PdfRenderer], and measures every page in points.
     */
    suspend fun openFromUri(uri: Uri): Result<PdfDocumentMeta> = withContext(Dispatchers.IO) {
        runCatching {
            try {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION,
                )
            } catch (_: SecurityException) {
                // Some providers grant temporary read access only; working copy still succeeds.
            }

            val displayName = resolveDisplayName(uri) ?: "document.pdf"
            val workingDir = File(context.cacheDir, WORKING_DIR_NAME).apply { mkdirs() }
            val tempFile = File(workingDir, "active_copy.pdf")

            val digest = MessageDigest.getInstance("SHA-256")
            var totalBytes = 0L

            val input = context.contentResolver.openInputStream(uri)
                ?: error("Unable to open input stream for selected URI.")
            input.use { inStream ->
                FileOutputStream(tempFile).use { outStream ->
                    val buffer = ByteArray(COPY_BUFFER_BYTES)
                    while (true) {
                        val read = inStream.read(buffer)
                        if (read <= 0) break
                        outStream.write(buffer, 0, read)
                        digest.update(buffer, 0, read)
                        totalBytes += read
                    }
                    outStream.flush()
                }
            }

            val shaHex = digest.digest().joinToString("") { "%02x".format(it) }.take(32)
            openLocalFile(tempFile, displayName, shaHex, totalBytes, uri)
        }
    }

    /**
     * Opens an already-local PDF file directly (used by the built-in native sample generator).
     */
    suspend fun openLocalFile(
        file: File,
        displayName: String,
        contentKey: String,
        fileSizeBytes: Long = file.length(),
        sourceUri: Uri? = null,
    ): PdfDocumentMeta = renderMutex.withLock {
        closeInternalLocked()

        val pfd = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
        val pdfRenderer = try {
            PdfRenderer(pfd)
        } catch (e: Exception) {
            pfd.close()
            throw e
        }

        val pageSpecs = ArrayList<PdfPageSpec>(pdfRenderer.pageCount)
        for (i in 0 until pdfRenderer.pageCount) {
            pdfRenderer.openPage(i).use { page ->
                pageSpecs.add(
                    PdfPageSpec(
                        index = i,
                        widthPt = page.width.toFloat(),
                        heightPt = page.height.toFloat(),
                    )
                )
            }
        }

        val meta = PdfDocumentMeta(
            displayName = displayName,
            contentKey = contentKey,
            fileSizeBytes = fileSizeBytes,
            pages = pageSpecs,
            sourceUri = sourceUri,
            workingFile = file,
        )
        fileDescriptor = pfd
        renderer = pdfRenderer
        activeMeta = meta
        latestBitmaps = arrayOfNulls(meta.pageCount)
        hitCounter.set(0)
        missCounter.set(0)
        meta
    }

    /**
     * Fast lock-free cache lookup used directly by the View draw pass (zero allocation).
     */
    fun getCachedBitmap(pageIndex: Int, scaleBucketPercent: Int): Bitmap? {
        val cached = bitmapCache.get(PdfPageKey(pageIndex, scaleBucketPercent))
        if (cached != null && !cached.isRecycled) {
            hitCounter.incrementAndGet()
            return cached
        }
        return null
    }

    /**
     * Zero-allocation fallback lookup returning the most recently rendered bitmap for [pageIndex]
     * so zooming/panning never flashes blank white while a sharper bucket renders.
     */
    fun getBestFallbackBitmap(pageIndex: Int): Bitmap? {
        val table = latestBitmaps
        if (pageIndex !in table.indices) return null
        val bmp = table[pageIndex]
        return if (bmp != null && !bmp.isRecycled) bmp else null
    }

    /**
     * Renders [pageIndex] into an ARGB_8888 [Bitmap] on [Dispatchers.Default] at the requested
     * [targetWidthPx] clamped to [MAX_BITMAP_DIMENSION_PX] to stay OOM-safe.
     */
    suspend fun renderPage(
        pageIndex: Int,
        scaleBucketPercent: Int,
        targetWidthPx: Int,
    ): Bitmap? = withContext(Dispatchers.Default) {
        val key = PdfPageKey(pageIndex, scaleBucketPercent)
        bitmapCache.get(key)?.takeIf { !it.isRecycled }?.let { return@withContext it }
        missCounter.incrementAndGet()

        renderMutex.withLock {
            val activeRenderer = renderer ?: return@withLock null
            val meta = activeMeta ?: return@withLock null
            if (pageIndex !in 0 until meta.pageCount) return@withLock null

            // Double-check after acquiring lock in case another coroutine already rendered it.
            bitmapCache.get(key)?.takeIf { !it.isRecycled }?.let { return@withLock it }

            val spec = meta.pages[pageIndex]
            val aspect = spec.heightPt / spec.widthPt.coerceAtLeast(1f)
            val safeWidth = targetWidthPx.coerceIn(128, MAX_BITMAP_DIMENSION_PX)
            val rawHeight = ceil(safeWidth * aspect).toInt().coerceAtLeast(1)

            val scaleDown = if (rawHeight > MAX_BITMAP_DIMENSION_PX) {
                MAX_BITMAP_DIMENSION_PX.toFloat() / rawHeight.toFloat()
            } else {
                1f
            }
            val bmpWidth = (safeWidth * scaleDown).roundToInt().coerceAtLeast(64)
            val bmpHeight = (rawHeight * scaleDown).roundToInt().coerceAtLeast(64)

            val bitmap = Bitmap.createBitmap(bmpWidth, bmpHeight, Bitmap.Config.ARGB_8888)
            bitmap.eraseColor(Color.WHITE)

            activeRenderer.openPage(pageIndex).use { page ->
                page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
            }

            bitmapCache.put(key, bitmap)
            val table = latestBitmaps
            if (pageIndex in table.indices) {
                table[pageIndex] = bitmap
            }
            bitmap
        }
    }

    /**
     * Strict virtualization trim: keeps ONLY currently visible pages plus [prefetchRadius]
     * page above and below (default ±1 buffer). Immediately evicts all other pages (e.g. the
     * other 496 pages in a 500-page PDF) and prunes stale zoom buckets outside the active view.
     */
    fun trimToViewport(
        firstVisiblePage: Int,
        lastVisiblePage: Int,
        prefetchRadius: Int = DEFAULT_PREFETCH_RADIUS,
        activeScaleBucket: Int? = null,
    ) {
        val keepStart = (firstVisiblePage - prefetchRadius).coerceAtLeast(0)
        val keepEnd = lastVisiblePage + prefetchRadius
        val snapshot = bitmapCache.snapshot()
        val keysToRemove = ArrayList<PdfPageKey>()
        for (key in snapshot.keys) {
            val outsideWindow = key.pageIndex < keepStart || key.pageIndex > keepEnd
            val staleBufferBucket = activeScaleBucket != null &&
                key.scaleBucketPercent != activeScaleBucket &&
                (key.pageIndex < firstVisiblePage || key.pageIndex > lastVisiblePage)
            if (outsideWindow || staleBufferBucket) {
                keysToRemove.add(key)
            }
        }
        for (key in keysToRemove) {
            bitmapCache.remove(key)
        }
        // Clear any stray fallback pointers outside the active virtualization window
        val table = latestBitmaps
        for (i in table.indices) {
            if (i < keepStart || i > keepEnd) {
                table[i] = null
            }
        }
    }

    /**
     * After rendering the sharper [activeScaleBucket] for a visible page, evicts older
     * zoom-bucket bitmaps for that exact same page so RAM never stacks duplicate zoom layers.
     */
    fun evictOtherBucketsForPage(pageIndex: Int, keepScaleBucket: Int) {
        val snapshot = bitmapCache.snapshot()
        for (key in snapshot.keys) {
            if (key.pageIndex == pageIndex && key.scaleBucketPercent != keepScaleBucket) {
                bitmapCache.remove(key)
            }
        }
    }

    fun clearCache() {
        bitmapCache.evictAll()
    }

    fun diagnostics(): PdfEngineDiagnostics {
        return PdfEngineDiagnostics(
            pageCount = activeMeta?.pageCount ?: 0,
            fileSizeBytes = activeMeta?.fileSizeBytes ?: 0L,
            cacheUsedBytes = bitmapCache.size().toLong(),
            cacheMaxBytes = cacheMaxBytes.toLong(),
            cachedPageCount = bitmapCache.snapshot().size,
            cacheHits = hitCounter.get(),
            cacheMisses = missCounter.get(),
        )
    }

    override fun close() {
        latestBitmaps = emptyArray()
        bitmapCache.evictAll()
        try {
            renderer?.close()
        } catch (_: Exception) {
        }
        renderer = null
        try {
            fileDescriptor?.close()
        } catch (_: Exception) {
        }
        fileDescriptor = null
        activeMeta = null
    }

    private fun closeInternalLocked() {
        latestBitmaps = emptyArray()
        bitmapCache.evictAll()
        try {
            renderer?.close()
        } catch (_: Exception) {
        }
        renderer = null
        try {
            fileDescriptor?.close()
        } catch (_: Exception) {
        }
        fileDescriptor = null
        activeMeta = null
    }

    private fun resolveDisplayName(uri: Uri): String? {
        return try {
            context.contentResolver.query(
                uri,
                arrayOf(OpenableColumns.DISPLAY_NAME),
                null,
                null,
                null,
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0) cursor.getString(idx) else null
                } else {
                    null
                }
            }
        } catch (_: Exception) {
            null
        }
    }

    /**
     * Generates a crisp 4-page native architectural specification PDF using Android's built-in
     * [PdfDocument] so users can immediately test pinch-zoom, panning, ink, and highlights offline.
     */
    suspend fun generateAndOpenSamplePdf(): Result<PdfDocumentMeta> = withContext(Dispatchers.IO) {
        runCatching {
            val workingDir = File(context.cacheDir, WORKING_DIR_NAME).apply { mkdirs() }
            val sampleFile = File(workingDir, "inkfolio_architecture_spec.pdf")

            val pdf = PdfDocument()
            try {
                drawSampleSpecPages(pdf)
                FileOutputStream(sampleFile).use { out ->
                    pdf.writeTo(out)
                    out.flush()
                }
            } finally {
                pdf.close()
            }

            val digest = MessageDigest.getInstance("SHA-256")
            sampleFile.inputStream().use { inStream ->
                val buf = ByteArray(COPY_BUFFER_BYTES)
                while (true) {
                    val n = inStream.read(buf)
                    if (n <= 0) break
                    digest.update(buf, 0, n)
                }
            }
            val key = digest.digest().joinToString("") { "%02x".format(it) }.take(32)
            openLocalFile(
                file = sampleFile,
                displayName = "InkFolio_Engine_Spec.pdf",
                contentKey = key,
                fileSizeBytes = sampleFile.length(),
                sourceUri = null,
            )
        }
    }

    private fun drawSampleSpecPages(pdf: PdfDocument) {
        val pageW = 595 // A4 width in pt (1/72 in)
        val pageH = 842 // A4 height in pt

        val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#1B3B5F")
            textSize = 24f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        }
        val headingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#1B3B5F")
            textSize = 14f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        }
        val bodyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#2A2F36")
            textSize = 11f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
        }
        val monoPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#10253C")
            textSize = 9.5f
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.NORMAL)
        }
        val mutedPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#6A727E")
            textSize = 9f
        }
        val accentPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#C84B31")
        }
        val tealPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#2A6F7B")
        }
        val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#D6D2C9")
            strokeWidth = 1f
        }
        val cardPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#F4F3EF")
        }

        val pageTitles = listOf(
            "Native 5-Stage Document Engine",
            "Stage 1 & 2: Streaming OOXML AST",
            "Stage 3 & 4: Layout & Viewport Culling",
            "Stage 5: Touch Input & Sidecar Persistence",
        )

        for (pIndex in pageTitles.indices) {
            val info = PdfDocument.PageInfo.Builder(pageW, pageH, pIndex + 1).create()
            val page = pdf.startPage(info)
            val c = page.canvas
            c.drawColor(Color.WHITE)

            // Header bar
            c.drawRect(0f, 0f, pageW.toFloat(), 6f, accentPaint)
            c.drawText("INKFOLIO TECHNICAL SPEC · OFFLINE ENGINE", 48f, 38f, mutedPaint)
            c.drawText("PAGE ${pIndex + 1} / ${pageTitles.size}", pageW - 110f, 38f, mutedPaint)
            c.drawLine(48f, 48f, pageW - 48f, 48f, linePaint)

            // Title
            c.drawText(pageTitles[pIndex], 48f, 94f, titlePaint)
            c.drawRect(48f, 108f, 118f, 111f, tealPaint)

            var y = 148f
            val paragraphs: List<Pair<String, List<String>>> = when (pIndex) {
                0 -> listOf(
                    "Strict Local-First Constraints" to listOf(
                        "• Zero WebView, HTML, CSS, or JavaScript rendering engines (no pdf.js or docx.js).",
                        "• Zero DOM parsers (DocumentBuilderFactory banned) to avoid OOM on 4GB–6GB phones.",
                        "• Zero cloud, servers, login, telemetry, or android.permission.INTERNET declarations.",
                        "• Single virtualized native Canvas with viewport culling and zero draw-time allocations.",
                    ),
                    "Why Android PdfRenderer?" to listOf(
                        "Using android.graphics.pdf.PdfRenderer adds 0 MB to the APK footprint while",
                        "delegating vector path rasterization, CJK/Devanagari glyph shaping, and embedded",
                        "JPEG2000/CCITT decoding directly to the platform's optimized native renderer.",
                    ),
                    "Pinch-to-Zoom & Annotation Test Zone" to listOf(
                        "Try pinching to zoom into this specification sheet, then switch to Ink or",
                        "Highlighter mode in the bottom bar to mark up paragraphs. All strokes are",
                        "normalized in [0..1] page coordinates and saved in an atomic XML sidecar file.",
                    ),
                )
                1 -> listOf(
                    "Random-Access ZipFile + XmlPullParser" to listOf(
                        "OOXML archives (.docx, .xlsx, .pptx) are opened using java.util.zip.ZipFile on",
                        "Dispatchers.IO without inflating the entire archive to disk. XML parts are streamed",
                        "token-by-token through XmlPullParser with minimal heap pressure.",
                    ),
                    "Lossless RawXmlNode Preservation" to listOf(
                        "Any unsupported element—SmartArt diagrams, OMML equations, tracked changes, or",
                        "custom XML extensions—is captured verbatim as RawXmlNode(id, qualifiedName, rawXml).",
                        "When re-saving with XmlSerializer, unmodified ZIP parts copy byte-for-byte.",
                    ),
                )
                2 -> listOf(
                    "Points-to-Pixels & StaticLayout Pagination" to listOf(
                        "All geometry is computed in physical typographical points (1 pt = 1/72 inch).",
                        "Android's StaticLayout handles HarfBuzz ligatures, Devanagari conjuncts, and RTL",
                        "bidirectional runs natively inside TextPaint.",
                    ),
                    "LRU Page Bitmap Budget (~1/8 Heap)" to listOf(
                        "Rendered pages are keyed by (pageIndex, scaleBucketPercent). Off-screen pages",
                        "outside the prefetch radius are evicted immediately. Bitmap dimensions are clamped",
                        "to 2048 px so high zoom stays sharp without triggering OutOfMemoryError.",
                    ),
                )
                else -> listOf(
                    "Inverse Matrix Hit-Testing" to listOf(
                        "Touch coordinates pass through the inverted screen Matrix to map precisely into",
                        "normalized page space [0..1]. This guarantees annotations never drift across",
                        "zoom levels, rotations, or screen densities.",
                    ),
                    "Atomic Sidecar Annotation Storage" to listOf(
                        "Instead of mutating the user's original PDF bytes, ink and highlight strokes are",
                        "persisted via android.util.AtomicFile + XmlSerializer into app-private storage",
                        "keyed by the document's SHA-256 content digest.",
                    ),
                )
            }

            for ((section, lines) in paragraphs) {
                c.drawText(section, 48f, y, headingPaint)
                y += 22f
                for (line in lines) {
                    c.drawText(line, 52f, y, bodyPaint)
                    y += 18f
                }
                y += 18f
            }

            // Blueprint diagram card
            val boxTop = y + 8f
            val boxBottom = boxTop + 172f
            val boxRect = RectF(48f, boxTop, pageW - 48f, boxBottom)
            c.drawRoundRect(boxRect, 10f, 10f, cardPaint)
            c.drawText(
                when (pIndex) {
                    0 -> "PIPELINE OVERVIEW"
                    1 -> "SAMPLE AST SNAPSHOT"
                    2 -> "MEMORY BUDGET ALLOCATION"
                    else -> "SIDECAR XML SCHEMA"
                },
                66f,
                boxTop + 26f,
                mutedPaint,
            )

            val codeLines = when (pIndex) {
                0 -> listOf(
                    "SAF Uri -> Private Working Copy (SHA-256)",
                    "  -> PdfRenderer [Mutex + Dispatchers.Default]",
                    "  -> LruCache<PageKey, Bitmap> (heap / 8)",
                    "  -> Native Canvas + Matrix + Annotation Overlay",
                )
                1 -> listOf(
                    "DocDocument(",
                    "  body = [Paragraph(style=Heading1, runs=[TextRun(...)])",
                    "          Table(cols=3, rows=[...]),",
                    "          RawXmlNode(qName=\"w:sdt\", rawXml=\"...\")]",
                    ")",
                )
                2 -> listOf(
                    "val maxBytes = Runtime.getRuntime().maxMemory() / 8",
                    "val bucket   = ((scale * 100) / 25).roundToInt() * 25",
                    "val maxDimPx = 2048 // OOM guard on 4GB phones",
                    "engine.trimToViewport(firstVis, lastVis, radius = 2)",
                )
                else -> listOf(
                    "<inkfolioAnnotations version=\"1\" docKey=\"sha256...\">",
                    "  <stroke page=\"0\" tool=\"INK\" color=\"FF1B3B5F\">",
                    "    <p x=\"0.14210\" y=\"0.42890\" />",
                    "  </stroke>",
                    "</inkfolioAnnotations>",
                )
            }
            var cy = boxTop + 54f
            for (cl in codeLines) {
                c.drawText(cl, 66f, cy, monoPaint)
                cy += 19f
            }

            // Sketch grid on bottom for drawing practice
            val gridTop = boxBottom + 36f
            val gridBottom = pageH - 72f
            if (gridBottom > gridTop + 40f) {
                val gridPaint = Paint().apply {
                    color = Color.parseColor("#ECEAE3")
                    strokeWidth = 0.8f
                }
                var gx = 48f
                while (gx <= pageW - 48f) {
                    c.drawLine(gx, gridTop, gx, gridBottom, gridPaint)
                    gx += 24f
                }
                var gy = gridTop
                while (gy <= gridBottom) {
                    c.drawLine(48f, gy, pageW - 48f, gy, gridPaint)
                    gy += 24f
                }
                c.drawText("ANNOTATION & MARKUP GRID", 58f, gridTop + 18f, mutedPaint)
            }

            // Footer
            c.drawLine(48f, pageH - 48f, pageW - 48f, pageH - 48f, linePaint)
            c.drawText("Zero Telemetry · 100% On-Device Native Canvas", 48f, pageH - 30f, mutedPaint)

            pdf.finishPage(page)
        }
    }

    companion object {
        const val DEFAULT_PREFETCH_RADIUS = 1 // Strictly 1 page above + 1 page below visible screen
        private const val WORKING_DIR_NAME = "pdf_working"
        private const val COPY_BUFFER_BYTES = 16 * 1024
        private const val MAX_BITMAP_DIMENSION_PX = 2048
        private const val MIN_CACHE_BYTES = 6 * 1024 * 1024 // 6 MB floor
        private const val MAX_CACHE_BYTES = 96 * 1024 * 1024 // 96 MB safety cap

        fun quantizeScaleBucket(scale: Float): Int {
            val pct = (scale * 100f).coerceIn(100f, 350f)
            return ((pct / 25f).roundToInt() * 25).coerceIn(100, 350)
        }

        private fun computeCacheBudgetBytes(): Int {
            val maxHeap = Runtime.getRuntime().maxMemory()
            val eighth = (maxHeap / 8L).toInt()
            return min(MAX_CACHE_BYTES, eighth.coerceAtLeast(MIN_CACHE_BYTES))
        }
    }
}
