package com.example.data

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import android.util.AtomicFile
import android.util.Xml
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.xmlpull.v1.XmlPullParser
import com.example.security.DocumentSecurity
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream

enum class DocumentKind {
    PDF,
    DOCX,
    XLSX,
    UNKNOWN,
}

data class RecentDocument(
    val uriString: String,
    val displayName: String,
    val kind: DocumentKind,
    val fileSizeBytes: Long,
    val lastOpenedMs: Long,
)

/**
 * Lightweight zero-dependency recent documents store backed by [AtomicFile] + streaming XML.
 * Never touches the cloud and stores only user-approved SAF URI metadata.
 */
class RecentDocumentsStore(private val context: Context) {

    private val file: File
        get() = File(context.filesDir, FILE_NAME)

    suspend fun load(): List<RecentDocument> = withContext(Dispatchers.IO) {
        if (!file.exists()) return@withContext emptyList()
        val list = ArrayList<RecentDocument>()
        try {
            AtomicFile(file).openRead().use { raw ->
                BufferedInputStream(raw).use { stream ->
                    val parser = DocumentSecurity.newSafeXmlPullParser()
                    parser.setInput(stream, Charsets.UTF_8.name())
                    var event = parser.eventType
                    while (event != XmlPullParser.END_DOCUMENT) {
                        if (event == XmlPullParser.START_TAG && parser.name == TAG_DOC) {
                            val uriStr = parser.getAttributeValue(null, ATTR_URI).orEmpty()
                            val name = parser.getAttributeValue(null, ATTR_NAME).orEmpty()
                            val kind = runCatching {
                                DocumentKind.valueOf(parser.getAttributeValue(null, ATTR_KIND).orEmpty())
                            }.getOrDefault(DocumentKind.UNKNOWN)
                            val size = parser.getAttributeValue(null, ATTR_SIZE)?.toLongOrNull() ?: 0L
                            val opened = parser.getAttributeValue(null, ATTR_OPENED)?.toLongOrNull() ?: 0L
                            if (uriStr.isNotEmpty() && name.isNotEmpty()) {
                                list.add(RecentDocument(uriStr, name, kind, size, opened))
                            }
                        }
                        event = parser.next()
                    }
                }
            }
        } catch (_: Exception) {
            return@withContext emptyList()
        }
        list.sortedByDescending { it.lastOpenedMs }
    }

    suspend fun record(
        uri: Uri,
        displayName: String,
        kind: DocumentKind,
        fileSizeBytes: Long,
    ): List<RecentDocument> = withContext(Dispatchers.IO) {
        val current = load().toMutableList()
        val uriStr = uri.toString()
        val safeName = DocumentSecurity.sanitizeDisplayName(displayName, kind.name.lowercase())
        current.removeAll { it.uriString == uriStr }
        current.add(
            0,
            RecentDocument(
                uriString = uriStr,
                displayName = safeName,
                kind = kind,
                fileSizeBytes = fileSizeBytes.coerceAtLeast(0L),
                lastOpenedMs = System.currentTimeMillis(),
            ),
        )
        val trimmed = current.take(MAX_RECENTS)
        saveInternal(trimmed)
        trimmed
    }

    suspend fun remove(uriString: String): List<RecentDocument> = withContext(Dispatchers.IO) {
        val next = load().filterNot { it.uriString == uriString }
        saveInternal(next)
        next
    }

    private fun saveInternal(items: List<RecentDocument>) {
        val atomic = AtomicFile(file)
        var out: FileOutputStream? = null
        try {
            out = atomic.startWrite()
            BufferedOutputStream(out).use { buffered ->
                val serializer = Xml.newSerializer()
                serializer.setOutput(buffered, Charsets.UTF_8.name())
                serializer.startDocument(Charsets.UTF_8.name(), true)
                serializer.startTag(null, TAG_ROOT)
                for (item in items) {
                    serializer.startTag(null, TAG_DOC)
                    serializer.attribute(null, ATTR_URI, item.uriString)
                    serializer.attribute(null, ATTR_NAME, item.displayName)
                    serializer.attribute(null, ATTR_KIND, item.kind.name)
                    serializer.attribute(null, ATTR_SIZE, item.fileSizeBytes.toString())
                    serializer.attribute(null, ATTR_OPENED, item.lastOpenedMs.toString())
                    serializer.endTag(null, TAG_DOC)
                }
                serializer.endTag(null, TAG_ROOT)
                serializer.endDocument()
                serializer.flush()
                buffered.flush()
            }
            atomic.finishWrite(out)
        } catch (_: Exception) {
            if (out != null) atomic.failWrite(out)
        }
    }

    companion object {
        private const val FILE_NAME = "recent_documents.xml"
        private const val MAX_RECENTS = 20
        private const val TAG_ROOT = "recents"
        private const val TAG_DOC = "doc"
        private const val ATTR_URI = "uri"
        private const val ATTR_NAME = "name"
        private const val ATTR_KIND = "kind"
        private const val ATTR_SIZE = "size"
        private const val ATTR_OPENED = "opened"

        const val MIME_PDF = "application/pdf"
        const val MIME_DOCX = "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
        const val MIME_XLSX = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"

        /**
         * Detects whether an incoming SAF / browser / Share intent URI is PDF, DOCX, or XLSX using:
         * 1. Scheme & private-storage boundary validation via [DocumentSecurity]
         * 2. MIME type from ContentResolver / Intent
         * 3. Sanitized display name extension
         * 4. Magic byte header sniffing (`%PDF-` vs ZIP `PK\x03\x04`)
         */
        suspend fun detectKind(
            context: Context,
            uri: Uri,
            intentMime: String? = null,
        ): Pair<DocumentKind, String> = withContext(Dispatchers.IO) {
            if (!DocumentSecurity.isSafeIncomingUri(context, uri)) {
                return@withContext DocumentKind.UNKNOWN to "blocked"
            }

            val resolver = context.contentResolver
            val resolvedMime = resolver.getType(uri) ?: intentMime
            val rawName = resolveDisplayName(context, uri) ?: uri.lastPathSegment
            val displayName = DocumentSecurity.sanitizeDisplayName(rawName, "document")

            val byMime = when {
                resolvedMime.equals(MIME_PDF, ignoreCase = true) -> DocumentKind.PDF
                resolvedMime.equals(MIME_DOCX, ignoreCase = true) -> DocumentKind.DOCX
                resolvedMime.equals(MIME_XLSX, ignoreCase = true) -> DocumentKind.XLSX
                else -> null
            }
            if (byMime != null) return@withContext byMime to displayName

            val lower = displayName.lowercase()
            if (lower.endsWith(".pdf")) return@withContext DocumentKind.PDF to displayName
            if (lower.endsWith(".docx")) return@withContext DocumentKind.DOCX to displayName
            if (lower.endsWith(".xlsx")) return@withContext DocumentKind.XLSX to displayName

            // Fallback: sniff magic bytes (works even for nameless browser content:// downloads)
            val sniffed = try {
                resolver.openInputStream(uri)?.use { stream ->
                    val header = ByteArray(5)
                    val read = stream.read(header)
                    when {
                        read >= 4 && header[0] == '%'.code.toByte() && header[1] == 'P'.code.toByte() &&
                            header[2] == 'D'.code.toByte() && header[3] == 'F'.code.toByte() -> DocumentKind.PDF
                        read >= 4 && header[0] == 0x50.toByte() && header[1] == 0x4B.toByte() &&
                            header[2] == 0x03.toByte() && header[3] == 0x04.toByte() -> DocumentKind.DOCX
                        else -> DocumentKind.UNKNOWN
                    }
                } ?: DocumentKind.UNKNOWN
            } catch (_: Exception) {
                DocumentKind.UNKNOWN
            }
            sniffed to displayName
        }

        fun extractIncomingUri(intent: Intent?): Uri? {
            if (intent == null) return null
            return when (intent.action) {
                Intent.ACTION_VIEW -> intent.data
                Intent.ACTION_SEND -> {
                    @Suppress("DEPRECATION")
                    intent.getParcelableExtra<Uri>(Intent.EXTRA_STREAM) ?: intent.clipData?.let { clip ->
                        if (clip.itemCount > 0) clip.getItemAt(0).uri else null
                    }
                }
                else -> null
            }
        }

        private fun resolveDisplayName(context: Context, uri: Uri): String? = try {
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
                } else null
            }
        } catch (_: Exception) {
            null
        }
    }
}
