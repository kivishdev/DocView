package com.example.engine.pdf

import android.content.Context
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import androidx.core.content.res.ResourcesCompat
import com.example.R
import com.example.data.PublicDomainBook
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream

/**
 * Generates crisp, book-quality multi-page offline PDF editions from [PublicDomainBook]
 * entries using Android's built-in [PdfDocument] and [StaticLayout] (with bundled Tinos serif
 * & Carlito sans typefaces).
 *
 * Books open straight inside InkFolio's native [PdfDocumentEngine] so readers get pinch-to-zoom,
 * page jump, freehand ink margin notes, and highlights with zero internet dependency.
 */
object BookPdfGenerator {

    private const val PAGE_W = 480 // Balanced reader sheet width in pt
    private const val PAGE_H = 720 // Balanced 2:3 classic book ratio in pt
    private const val MARGIN_X = 48f
    private const val MARGIN_TOP = 64f
    private const val MARGIN_BOTTOM = 58f
    private const val DIR_NAME = "open_library_pdfs"

    suspend fun getOrCreateBookPdf(
        context: Context,
        book: PublicDomainBook,
    ): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            val dir = File(context.cacheDir, DIR_NAME).apply { mkdirs() }
            val outFile = File(dir, "${book.id}_v2.pdf")
            if (outFile.exists() && outFile.length() > 1024L) {
                return@runCatching outFile
            }
            // Remove older v1 generated editions so removed books don't occupy disk cache
            dir.listFiles()?.forEach { f ->
                if (f.name.endsWith("_v1.pdf")) runCatching { f.delete() }
            }

            val serifBase = ResourcesCompat.getFont(context, R.font.tinos) ?: Typeface.SERIF
            val sansBase = ResourcesCompat.getFont(context, R.font.carlito) ?: Typeface.SANS_SERIF
            val serifBold = Typeface.create(serifBase, Typeface.BOLD)
            val serifItalic = Typeface.create(serifBase, Typeface.ITALIC)
            val sansBold = Typeface.create(sansBase, Typeface.BOLD)

            val accent = runCatching { Color.parseColor(book.accentHex) }
                .getOrDefault(Color.parseColor("#1D4ED8"))

            val pdf = PdfDocument()
            try {
                var pageNumber = 1
                // ---- COVER PAGE ----
                val coverInfo = PdfDocument.PageInfo.Builder(PAGE_W, PAGE_H, pageNumber++).create()
                val coverPage = pdf.startPage(coverInfo)
                drawCoverPage(coverPage.canvas, book, accent, serifBold, serifItalic, sansBase, sansBold)
                pdf.finishPage(coverPage)

                // ---- BODY PAGES ----
                val bodyPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = Color.parseColor("#1F2937")
                    textSize = 12.5f
                    typeface = serifBase
                }
                val chNumPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = accent
                    textSize = 9.5f
                    letterSpacing = 0.14f
                    typeface = sansBold
                }
                val chTitlePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = Color.parseColor("#111827")
                    textSize = 20f
                    typeface = serifBold
                }
                val headerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = Color.parseColor("#6B7280")
                    textSize = 8.5f
                    typeface = sansBase
                }
                val rulePaint = Paint().apply {
                    color = Color.parseColor("#E5E7EB")
                    strokeWidth = 0.8f
                }
                val accentBarPaint = Paint().apply {
                    color = accent
                }

                val textWidth = (PAGE_W - MARGIN_X * 2).toInt()
                var activePage = pdf.startPage(PdfDocument.PageInfo.Builder(PAGE_W, PAGE_H, pageNumber).create())
                var canvas = activePage.canvas
                drawRunningChrome(canvas, book, pageNumber, headerPaint, rulePaint)
                var cursorY = MARGIN_TOP + 10f

                fun startNewPage() {
                    pdf.finishPage(activePage)
                    pageNumber++
                    activePage = pdf.startPage(PdfDocument.PageInfo.Builder(PAGE_W, PAGE_H, pageNumber).create())
                    canvas = activePage.canvas
                    drawRunningChrome(canvas, book, pageNumber, headerPaint, rulePaint)
                    cursorY = MARGIN_TOP + 8f
                }

                val maxBottom = PAGE_H - MARGIN_BOTTOM

                for ((chIdx, chapter) in book.chapters.withIndex()) {
                    if (chIdx > 0 && cursorY > maxBottom - 160f) {
                        startNewPage()
                    } else if (chIdx > 0) {
                        cursorY += 20f
                    }

                    // Chapter opener
                    canvas.drawText(chapter.numberLabel, MARGIN_X, cursorY + 10f, chNumPaint)
                    cursorY += 18f

                    val titleLayout = StaticLayout.Builder.obtain(
                        chapter.title,
                        0,
                        chapter.title.length,
                        chTitlePaint,
                        textWidth,
                    )
                        .setAlignment(Layout.Alignment.ALIGN_NORMAL)
                        .setIncludePad(false)
                        .setLineSpacing(0f, 1.1f)
                        .build()

                    canvas.save()
                    canvas.translate(MARGIN_X, cursorY)
                    titleLayout.draw(canvas)
                    canvas.restore()
                    cursorY += titleLayout.height + 10f

                    canvas.drawRect(MARGIN_X, cursorY, MARGIN_X + 42f, cursorY + 2.2f, accentBarPaint)
                    cursorY += 18f

                    // Paragraphs wrapped via HarfBuzz-backed StaticLayout
                    for (para in chapter.paragraphs) {
                        val layout = StaticLayout.Builder.obtain(
                            para,
                            0,
                            para.length,
                            bodyPaint,
                            textWidth,
                        )
                            .setAlignment(Layout.Alignment.ALIGN_NORMAL)
                            .setIncludePad(false)
                            .setLineSpacing(0f, 1.48f)
                            .build()

                        if (cursorY + layout.height > maxBottom && cursorY > MARGIN_TOP + 30f) {
                            startNewPage()
                        }

                        canvas.save()
                        canvas.translate(MARGIN_X, cursorY)
                        layout.draw(canvas)
                        canvas.restore()
                        cursorY += layout.height + 13f
                    }
                }

                // Colophon footer on final page
                if (cursorY + 52f > maxBottom) startNewPage()
                cursorY += 22f
                canvas.drawLine(MARGIN_X, cursorY, PAGE_W - MARGIN_X, cursorY, rulePaint)
                cursorY += 16f
                val endPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = Color.parseColor("#6B7280")
                    textSize = 9.5f
                    typeface = serifItalic
                    textAlign = Paint.Align.CENTER
                }
                canvas.drawText(
                    "— End of curated offline reader edition · ${book.licenseNote} —",
                    PAGE_W * 0.5f,
                    cursorY,
                    endPaint,
                )
                pdf.finishPage(activePage)

                FileOutputStream(outFile).use { out ->
                    pdf.writeTo(out)
                    out.flush()
                }
            } finally {
                pdf.close()
            }

            outFile
        }
    }

    private fun drawCoverPage(
        canvas: android.graphics.Canvas,
        book: PublicDomainBook,
        accent: Int,
        serifBold: Typeface,
        serifItalic: Typeface,
        sansBase: Typeface,
        sansBold: Typeface,
    ) {
        canvas.drawColor(Color.WHITE)

        // Subtle crisp editorial spine band
        val spinePaint = Paint().apply { color = accent }
        canvas.drawRect(0f, 0f, 16f, PAGE_H.toFloat(), spinePaint)

        // Minimal hairline frame
        val framePaint = Paint().apply {
            style = Paint.Style.STROKE
            color = Color.parseColor("#E5E7EB")
            strokeWidth = 1f
        }
        canvas.drawRect(RectF(44f, 44f, PAGE_W - 36f, PAGE_H - 44f), framePaint)

        val badgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = accent
            textSize = 10f
            letterSpacing = 0.16f
            typeface = sansBold
        }
        canvas.drawText(book.category.label.uppercase(), 72f, 108f, badgePaint)
        canvas.drawRect(72f, 120f, 118f, 122.5f, spinePaint)

        // Title
        val titlePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#111827")
            textSize = 36f
            typeface = serifBold
        }
        val titleLayout = StaticLayout.Builder.obtain(
            book.title,
            0,
            book.title.length,
            titlePaint,
            PAGE_W - 140,
        )
            .setAlignment(Layout.Alignment.ALIGN_NORMAL)
            .setIncludePad(false)
            .setLineSpacing(0f, 1.08f)
            .build()

        canvas.save()
        canvas.translate(72f, 190f)
        titleLayout.draw(canvas)
        canvas.restore()

        // Subtitle
        val subTop = 190f + titleLayout.height + 20f
        val subPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#4B5563")
            textSize = 13.5f
            typeface = serifItalic
        }
        val subLayout = StaticLayout.Builder.obtain(
            book.subtitle,
            0,
            book.subtitle.length,
            subPaint,
            PAGE_W - 150,
        )
            .setAlignment(Layout.Alignment.ALIGN_NORMAL)
            .setIncludePad(false)
            .setLineSpacing(0f, 1.35f)
            .build()

        canvas.save()
        canvas.translate(72f, subTop)
        subLayout.draw(canvas)
        canvas.restore()

        // Author block
        val authorPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#111827")
            textSize = 16f
            typeface = sansBold
        }
        val yearPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#6B7280")
            textSize = 11f
            typeface = sansBase
        }
        canvas.drawText(book.author, 72f, PAGE_H - 146f, authorPaint)
        canvas.drawText("Originally published ${book.year} · ${book.readMinutes} min read", 72f, PAGE_H - 126f, yearPaint)

        // Bottom library note
        val footPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#9CA3AF")
            textSize = 9f
            typeface = sansBase
        }
        canvas.drawText("DOC VIEW OPEN LIBRARY · ${book.licenseNote.uppercase()}", 72f, PAGE_H - 72f, footPaint)
    }

    private fun drawRunningChrome(
        canvas: android.graphics.Canvas,
        book: PublicDomainBook,
        pageNumber: Int,
        headerPaint: Paint,
        rulePaint: Paint,
    ) {
        canvas.drawColor(Color.WHITE)
        canvas.drawText(book.title.uppercase(), MARGIN_X, 38f, headerPaint)
        val rightLabel = book.author
        val rw = headerPaint.measureText(rightLabel)
        canvas.drawText(rightLabel, PAGE_W - MARGIN_X - rw, 38f, headerPaint)
        canvas.drawLine(MARGIN_X, 46f, PAGE_W - MARGIN_X, 46f, rulePaint)

        // Page number footer
        val pText = "$pageNumber"
        val pw = headerPaint.measureText(pText)
        canvas.drawText(pText, (PAGE_W - pw) * 0.5f, PAGE_H - 28f, headerPaint)
    }
}
