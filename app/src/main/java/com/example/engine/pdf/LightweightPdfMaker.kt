package com.example.engine.pdf

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.pdf.PdfDocument
import android.media.ExifInterface
import android.net.Uri
import com.example.security.DocumentSecurity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

enum class ScanPageSize(val label: String, val widthPt: Int, val heightPt: Int) {
    A4("A4", 595, 842),
    LETTER("Letter", 612, 792),
    FIT_IMAGE("Fit", 0, 0),
}

enum class ScanFilter(val label: String) {
    ORIGINAL("Original"),
    GRAYSCALE("Grayscale"),
    SCAN_BW("Scan B&W"),
}

enum class ScanCompression(val label: String, val jpegQuality: Int, val maxEdgePx: Int) {
    SMALL("Small", 52, 1080),
    BALANCED("Balanced", 72, 1440),
    SHARP("Sharp", 86, 1800),
}

data class ScanPageItem(
    val id: String,
    val uri: Uri,
    val rotationDegrees: Int = 0,
)

data class GeneratedScanPdf(
    val file: File,
    val displayName: String,
    val pageCount: Int,
    val sizeBytes: Long,
)

/**
 * Lightweight, 100% offline native PDF maker using [PdfDocument].
 * Downsamples high-resolution camera/gallery images via `inSampleSize`, applies optional
 * grayscale or crisp B&W scan enhancement, JPEG-compresses each page to keep output small,
 * and saves directly to private app storage (`filesDir/scans/`).
 */
object LightweightPdfMaker {

    private const val SCANS_DIR = "scans"
    private const val CAMERA_DIR = "scan_camera"

    fun createCameraTempFile(context: Context): File {
        val dir = File(context.cacheDir, CAMERA_DIR).apply { mkdirs() }
        return File(dir, "capture_${System.currentTimeMillis()}.jpg")
    }

    suspend fun loadThumbnail(
        context: Context,
        uri: Uri,
        rotationDegrees: Int = 0,
        maxEdgePx: Int = 360,
    ): Bitmap? = withContext(Dispatchers.IO) {
        decodeSampledBitmap(context, uri, maxEdgePx, rotationDegrees)
    }

    suspend fun buildAndSavePdf(
        context: Context,
        pages: List<ScanPageItem>,
        rawTitle: String,
        pageSize: ScanPageSize,
        filter: ScanFilter,
        compression: ScanCompression,
        onProgress: (done: Int, total: Int) -> Unit = { _, _ -> },
    ): Result<GeneratedScanPdf> = withContext(Dispatchers.IO) {
        runCatching {
            require(pages.isNotEmpty()) { "Add at least one photo or scan page first." }

            val fallbackName = "Scan_${System.currentTimeMillis()}"
            val cleanBase = DocumentSecurity.sanitizeDisplayName(
                raw = rawTitle.trim().removeSuffix(".pdf").removeSuffix(".PDF"),
                fallback = fallbackName,
            )
            val safeName = "$cleanBase.pdf"

            val scansDir = File(context.filesDir, SCANS_DIR).apply { mkdirs() }
            var outFile = File(scansDir, safeName)
            if (outFile.exists()) {
                outFile = File(scansDir, "${cleanBase}_${System.currentTimeMillis() % 100000}.pdf")
            }
            val finalDisplayName = outFile.name

            val pdf = PdfDocument()
            try {
                for ((index, item) in pages.withIndex()) {
                    val decoded = decodeSampledBitmap(
                        context = context,
                        uri = item.uri,
                        maxEdgePx = compression.maxEdgePx,
                        extraRotation = item.rotationDegrees,
                    ) ?: error("Unable to read image for page ${index + 1}.")

                    val filtered = applyFilterIfNeeded(decoded, filter)
                    if (filtered !== decoded) {
                        decoded.recycle()
                    }

                    // Re-compress through JPEG so the embedded image stays lightweight inside the PDF
                    val compact = recompressAsJpegBitmap(filtered, compression.jpegQuality)
                    filtered.recycle()

                    val (pageW, pageH) = when (pageSize) {
                        ScanPageSize.A4 -> pageSize.widthPt to pageSize.heightPt
                        ScanPageSize.LETTER -> pageSize.widthPt to pageSize.heightPt
                        ScanPageSize.FIT_IMAGE -> {
                            val longSide = 842f
                            val scale = longSide / max(compact.width, compact.height).toFloat()
                            val w = (compact.width * scale).roundToInt().coerceAtLeast(180)
                            val h = (compact.height * scale).roundToInt().coerceAtLeast(180)
                            w to h
                        }
                    }

                    val pageInfo = PdfDocument.PageInfo.Builder(pageW, pageH, index + 1).create()
                    val page = pdf.startPage(pageInfo)
                    val canvas = page.canvas
                    canvas.drawColor(Color.WHITE)

                    val margin = if (pageSize == ScanPageSize.FIT_IMAGE) 0f else 18f
                    val availW = (pageW - margin * 2).coerceAtLeast(1f)
                    val availH = (pageH - margin * 2).coerceAtLeast(1f)
                    val fitScale = min(availW / compact.width, availH / compact.height)
                    val drawW = compact.width * fitScale
                    val drawH = compact.height * fitScale
                    val left = (pageW - drawW) * 0.5f
                    val top = (pageH - drawH) * 0.5f

                    val drawPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
                    canvas.drawBitmap(compact, null, RectF(left, top, left + drawW, top + drawH), drawPaint)
                    compact.recycle()
                    pdf.finishPage(page)

                    onProgress(index + 1, pages.size)
                }

                FileOutputStream(outFile).use { out ->
                    pdf.writeTo(out)
                    out.flush()
                }
            } finally {
                pdf.close()
            }

            GeneratedScanPdf(
                file = outFile,
                displayName = finalDisplayName,
                pageCount = pages.size,
                sizeBytes = outFile.length(),
            )
        }
    }

    private fun decodeSampledBitmap(
        context: Context,
        uri: Uri,
        maxEdgePx: Int,
        extraRotation: Int,
    ): Bitmap? {
        if (!DocumentSecurity.isSafeIncomingUri(context, uri)) return null

        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri)?.use { stream ->
            BitmapFactory.decodeStream(stream, null, bounds)
        } ?: return null

        val srcW = bounds.outWidth
        val srcH = bounds.outHeight
        if (srcW <= 0 || srcH <= 0) return null

        var sample = 1
        val maxSrc = max(srcW, srcH)
        while (maxSrc / sample > maxEdgePx * 2) {
            sample *= 2
        }

        val decodeOpts = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val raw = context.contentResolver.openInputStream(uri)?.use { stream ->
            BitmapFactory.decodeStream(stream, null, decodeOpts)
        } ?: return null

        val exifRotation = readExifRotation(context, uri)
        val totalRotation = ((exifRotation + extraRotation) % 360 + 360) % 360

        val curMax = max(raw.width, raw.height).toFloat()
        val downscale = if (curMax > maxEdgePx) maxEdgePx / curMax else 1f

        if (totalRotation == 0 && downscale >= 0.999f) return raw

        val matrix = Matrix().apply {
            if (downscale < 0.999f) postScale(downscale, downscale)
            if (totalRotation != 0) postRotate(totalRotation.toFloat())
        }
        val transformed = Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, matrix, true)
        if (transformed !== raw) raw.recycle()
        return transformed
    }

    private fun readExifRotation(context: Context, uri: Uri): Int {
        return try {
            context.contentResolver.openInputStream(uri)?.use { stream ->
                val exif = ExifInterface(stream)
                when (exif.getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
                    ExifInterface.ORIENTATION_ROTATE_90 -> 90
                    ExifInterface.ORIENTATION_ROTATE_180 -> 180
                    ExifInterface.ORIENTATION_ROTATE_270 -> 270
                    else -> 0
                }
            } ?: 0
        } catch (_: Exception) {
            0
        }
    }

    private fun applyFilterIfNeeded(src: Bitmap, filter: ScanFilter): Bitmap {
        if (filter == ScanFilter.ORIGINAL) return src

        val out = Bitmap.createBitmap(src.width, src.height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val matrix = ColorMatrix()

        when (filter) {
            ScanFilter.ORIGINAL -> return src
            ScanFilter.GRAYSCALE -> {
                matrix.setSaturation(0f)
            }
            ScanFilter.SCAN_BW -> {
                // Desaturate and boost contrast + slight brightness so paper turns crisp white
                val gray = ColorMatrix().apply { setSaturation(0f) }
                val contrast = 1.65f
                val translate = (-0.5f * contrast + 0.5f) * 255f + 22f
                val enhance = ColorMatrix(
                    floatArrayOf(
                        contrast, 0f, 0f, 0f, translate,
                        0f, contrast, 0f, 0f, translate,
                        0f, 0f, contrast, 0f, translate,
                        0f, 0f, 0f, 1f, 0f,
                    )
                )
                matrix.setConcat(enhance, gray)
            }
        }

        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            colorFilter = ColorMatrixColorFilter(matrix)
        }
        canvas.drawBitmap(src, 0f, 0f, paint)
        return out
    }

    private fun recompressAsJpegBitmap(src: Bitmap, quality: Int): Bitmap {
        val baos = ByteArrayOutputStream(64 * 1024)
        src.compress(Bitmap.CompressFormat.JPEG, quality.coerceIn(35, 95), baos)
        val bytes = baos.toByteArray()
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: src
    }
}
