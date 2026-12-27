package com.example.engine.pdf

import android.content.Context
import android.util.AtomicFile
import android.util.Xml
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import com.example.security.DocumentSecurity
import org.xmlpull.v1.XmlPullParser
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.Locale

/**
 * Sidecar annotation store using Android's streaming [XmlPullParser] and [XmlSerializer]
 * backed by [AtomicFile].
 *
 * Guarantees the original PDF file bytes are never rewritten or corrupted when saving
 * freehand ink strokes and highlights. Each document is keyed by its content SHA-256 hash.
 */
class PdfAnnotationStore(private val context: Context) {

    private val storeDir: File
        get() = File(context.filesDir, DIR_NAME).apply {
            if (!exists()) mkdirs()
        }

    suspend fun load(documentKey: String): Map<Int, List<AnnotationStroke>> = withContext(Dispatchers.IO) {
        val file = sidecarFile(documentKey)
        if (!file.exists()) return@withContext emptyMap()

        val result = linkedMapOf<Int, MutableList<AnnotationStroke>>()
        val atomic = AtomicFile(file)
        try {
            atomic.openRead().use { rawIn ->
                BufferedInputStream(rawIn).use { stream ->
                    val parser = DocumentSecurity.newSafeXmlPullParser()
                    parser.setInput(stream, Charsets.UTF_8.name())

                    var currentId = ""
                    var currentPage = 0
                    var currentTool = PdfTool.INK
                    var currentColor = 0xFF1A1D21.toInt()
                    var currentWidth = 0.004f
                    var currentAlpha = 1f
                    var currentCreated = 0L
                    var currentPoints: MutableList<NormalizedPoint>? = null

                    var event = parser.eventType
                    while (event != XmlPullParser.END_DOCUMENT) {
                        when (event) {
                            XmlPullParser.START_TAG -> when (parser.name) {
                                TAG_STROKE -> {
                                    currentId = parser.getAttributeValue(null, ATTR_ID).orEmpty()
                                    currentPage = parser.getAttributeValue(null, ATTR_PAGE)?.toIntOrNull() ?: 0
                                    currentTool = runCatching {
                                        PdfTool.valueOf(
                                            parser.getAttributeValue(null, ATTR_TOOL) ?: PdfTool.INK.name
                                        )
                                    }.getOrDefault(PdfTool.INK)
                                    currentColor = parser.getAttributeValue(null, ATTR_COLOR)?.toLongOrNull(16)?.toInt()
                                        ?: 0xFF1A1D21.toInt()
                                    currentWidth = parser.getAttributeValue(null, ATTR_WIDTH)?.toFloatOrNull() ?: 0.004f
                                    currentAlpha = parser.getAttributeValue(null, ATTR_ALPHA)?.toFloatOrNull() ?: 1f
                                    currentCreated = parser.getAttributeValue(null, ATTR_CREATED)?.toLongOrNull() ?: 0L
                                    currentPoints = ArrayList()
                                }
                                TAG_POINT -> {
                                    val x = parser.getAttributeValue(null, ATTR_X)?.toFloatOrNull()
                                    val y = parser.getAttributeValue(null, ATTR_Y)?.toFloatOrNull()
                                    val p = parser.getAttributeValue(null, ATTR_PRESSURE)?.toFloatOrNull() ?: 1f
                                    if (x != null && y != null) {
                                        currentPoints?.add(NormalizedPoint(x, y, p))
                                    }
                                }
                            }
                            XmlPullParser.END_TAG -> if (parser.name == TAG_STROKE) {
                                val pts = currentPoints
                                if (currentId.isNotEmpty() && !pts.isNullOrEmpty()) {
                                    val stroke = AnnotationStroke(
                                        id = currentId,
                                        pageIndex = currentPage,
                                        tool = currentTool,
                                        colorArgb = currentColor,
                                        widthRatio = currentWidth,
                                        alpha = currentAlpha,
                                        points = pts,
                                        createdAtMs = currentCreated,
                                    )
                                    result.getOrPut(currentPage) { ArrayList() }.add(stroke)
                                }
                                currentPoints = null
                            }
                        }
                        event = parser.next()
                    }
                }
            }
        } catch (_: Exception) {
            // Corrupt sidecar must never prevent opening the underlying PDF.
            return@withContext emptyMap()
        }
        result
    }

    suspend fun save(
        documentKey: String,
        strokesByPage: Map<Int, List<AnnotationStroke>>,
    ): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            val file = sidecarFile(documentKey)
            val allStrokes = strokesByPage.entries
                .sortedBy { it.key }
                .flatMap { it.value }

            if (allStrokes.isEmpty()) {
                if (file.exists()) file.delete()
                return@runCatching file
            }

            val atomic = AtomicFile(file)
            var out: FileOutputStream? = null
            try {
                out = atomic.startWrite()
                BufferedOutputStream(out).use { buffered ->
                    val serializer = Xml.newSerializer()
                    serializer.setOutput(buffered, Charsets.UTF_8.name())
                    serializer.startDocument(Charsets.UTF_8.name(), true)
                    serializer.startTag(null, TAG_ROOT)
                    serializer.attribute(null, ATTR_VERSION, FORMAT_VERSION)
                    serializer.attribute(null, ATTR_DOC_KEY, documentKey)

                    for (stroke in allStrokes) {
                        serializer.startTag(null, TAG_STROKE)
                        serializer.attribute(null, ATTR_ID, stroke.id)
                        serializer.attribute(null, ATTR_PAGE, stroke.pageIndex.toString())
                        serializer.attribute(null, ATTR_TOOL, stroke.tool.name)
                        serializer.attribute(
                            null,
                            ATTR_COLOR,
                            String.format(Locale.US, "%08X", stroke.colorArgb),
                        )
                        serializer.attribute(
                            null,
                            ATTR_WIDTH,
                            String.format(Locale.US, "%.6f", stroke.widthRatio),
                        )
                        serializer.attribute(
                            null,
                            ATTR_ALPHA,
                            String.format(Locale.US, "%.4f", stroke.alpha),
                        )
                        serializer.attribute(null, ATTR_CREATED, stroke.createdAtMs.toString())

                        for (pt in stroke.points) {
                            serializer.startTag(null, TAG_POINT)
                            serializer.attribute(null, ATTR_X, String.format(Locale.US, "%.5f", pt.x))
                            serializer.attribute(null, ATTR_Y, String.format(Locale.US, "%.5f", pt.y))
                            if (pt.pressure != 1f) {
                                serializer.attribute(
                                    null,
                                    ATTR_PRESSURE,
                                    String.format(Locale.US, "%.3f", pt.pressure),
                                )
                            }
                            serializer.endTag(null, TAG_POINT)
                        }
                        serializer.endTag(null, TAG_STROKE)
                    }

                    serializer.endTag(null, TAG_ROOT)
                    serializer.endDocument()
                    serializer.flush()
                    buffered.flush()
                }
                atomic.finishWrite(out)
                file
            } catch (e: IOException) {
                if (out != null) atomic.failWrite(out)
                throw e
            }
        }
    }

    private fun sidecarFile(documentKey: String): File {
        val safeKey = DocumentSecurity.sanitizeStorageKey(documentKey, "pdf")
        return File(storeDir, "$safeKey.xml")
    }

    companion object {
        private const val DIR_NAME = "pdf_annotations"
        private const val FORMAT_VERSION = "1"
        private const val TAG_ROOT = "inkfolioAnnotations"
        private const val TAG_STROKE = "stroke"
        private const val TAG_POINT = "p"
        private const val ATTR_VERSION = "version"
        private const val ATTR_DOC_KEY = "docKey"
        private const val ATTR_ID = "id"
        private const val ATTR_PAGE = "page"
        private const val ATTR_TOOL = "tool"
        private const val ATTR_COLOR = "color"
        private const val ATTR_WIDTH = "width"
        private const val ATTR_ALPHA = "alpha"
        private const val ATTR_CREATED = "created"
        private const val ATTR_X = "x"
        private const val ATTR_Y = "y"
        private const val ATTR_PRESSURE = "pr"
    }
}
