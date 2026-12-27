package com.example.engine.pdf

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import android.util.LruCache
import com.example.data.PublicDomainBook
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream

/**
 * Renders and caches authentic Page-0 cover thumbnails for every [PublicDomainBook]
 * directly from its native offline PDF edition via [PdfRenderer].
 *
 * Uses a compact memory [LruCache] + private disk PNG cache so the Home shelf displays
 * real cover art instantaneously on subsequent launches with zero network dependency.
 */
object BookCoverCache {

    private const val COVER_DIR = "open_library_covers"
    private const val THUMB_W = 240
    private const val THUMB_H = 360

    private val mutex = Mutex()

    private val memoryCache = object : LruCache<String, Bitmap>(6 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.allocationByteCount
    }

    fun getFromMemory(bookId: String): Bitmap? =
        memoryCache.get(bookId)?.takeIf { !it.isRecycled }

    suspend fun loadCover(
        context: Context,
        book: PublicDomainBook,
    ): Bitmap? = withContext(Dispatchers.IO) {
        getFromMemory(book.id)?.let { return@withContext it }

        mutex.withLock {
            getFromMemory(book.id)?.let { return@withLock it }

            val coverDir = File(context.cacheDir, COVER_DIR).apply { mkdirs() }
            coverDir.listFiles()?.forEach { f ->
                if (f.name.endsWith("_v1.png")) runCatching { f.delete() }
            }
            val pngFile = File(coverDir, "${book.id}_v2.png")

            // Fast disk PNG cache hit
            if (pngFile.exists() && pngFile.length() > 512L) {
                val decoded = BitmapFactory.decodeFile(pngFile.absolutePath)
                if (decoded != null) {
                    memoryCache.put(book.id, decoded)
                    return@withLock decoded
                }
            }

            // Generate the real PDF edition and rasterize Page 0 as the cover thumbnail
            val pdfFile = BookPdfGenerator.getOrCreateBookPdf(context, book).getOrNull()
                ?: return@withLock null

            var rendered: Bitmap? = null
            var pfd: ParcelFileDescriptor? = null
            var renderer: PdfRenderer? = null
            try {
                pfd = ParcelFileDescriptor.open(pdfFile, ParcelFileDescriptor.MODE_READ_ONLY)
                renderer = PdfRenderer(pfd)
                if (renderer.pageCount > 0) {
                    renderer.openPage(0).use { page ->
                        val bmp = Bitmap.createBitmap(THUMB_W, THUMB_H, Bitmap.Config.ARGB_8888)
                        bmp.eraseColor(Color.WHITE)
                        page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                        rendered = bmp
                    }
                }
            } catch (_: Exception) {
                rendered = null
            } finally {
                try {
                    renderer?.close()
                } catch (_: Exception) {
                }
                try {
                    pfd?.close()
                } catch (_: Exception) {
                }
            }

            rendered?.let { bmp ->
                memoryCache.put(book.id, bmp)
                try {
                    FileOutputStream(pngFile).use { out ->
                        bmp.compress(Bitmap.CompressFormat.PNG, 92, out)
                        out.flush()
                    }
                } catch (_: Exception) {
                }
            }
            rendered
        }
    }
}
