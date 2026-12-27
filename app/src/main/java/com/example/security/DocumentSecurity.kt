package com.example.security

import android.content.Context
import android.net.Uri
import android.util.Xml
import org.xmlpull.v1.XmlPullParser
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.ZipEntry

/**
 * Centralized document-engine security helpers for Doc View.
 *
 * Defends every untrusted external input boundary (SAF/intent URIs, ZIP archives,
 * OOXML streams, display names, and embedded hyperlinks):
 * - Blocks DTD / external entity resolution (XXE / entity-expansion attacks) on XmlPullParser.
 * - Blocks Zip Slip path traversal entries and Zip Bomb decompression amplification.
 * - Rejects intent file:// URIs pointing inside the app's own private storage directories.
 * - Sanitizes untrusted display names against path separators, control chars, and BiDi spoofing.
 */
object DocumentSecurity {

    const val MAX_XML_ENTRY_BYTES: Long = 32L * 1024L * 1024L        // 32 MB per XML part
    const val MAX_ARCHIVE_COPY_BYTES: Long = 150L * 1024L * 1024L    // 150 MB total archive copy
    const val MAX_ZIP_ENTRIES: Int = 5_000
    const val MAX_DISPLAY_NAME_LEN: Int = 120

    private val BIDI_AND_CONTROL_REGEX = Regex("[\\u0000-\\u001F\\u007F\\u202A-\\u202E\\u2066-\\u2069]")
    private val SAFE_KEY_REGEX = Regex("[^a-zA-Z0-9._-]")

    /**
     * Creates a hardened streaming [XmlPullParser] with namespaces disabled (preserving
     * OOXML prefixes like `w:`, `x:`, `r:`) and DTD/external-entity processing turned off.
     */
    fun newSafeXmlPullParser(): XmlPullParser {
        val parser = Xml.newPullParser()
        runCatching { parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false) }
        runCatching { parser.setFeature(XmlPullParser.FEATURE_PROCESS_DOCDECL, false) }
        runCatching { parser.setFeature(XmlPullParser.FEATURE_VALIDATION, false) }
        runCatching { parser.setFeature("http://xml.org/sax/features/external-general-entities", false) }
        runCatching { parser.setFeature("http://xml.org/sax/features/external-parameter-entities", false) }
        runCatching { parser.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
        return parser
    }

    /**
     * Rejects Zip Slip traversal names (`../`, absolute paths, backslashes, null bytes).
     */
    fun isSafeZipEntryName(name: String?): Boolean {
        if (name.isNullOrEmpty()) return false
        if (name.length > 512) return false
        if (name.indexOf('\u0000') >= 0) return false
        if (name.startsWith("/") || name.startsWith("\\")) return false
        if (name.contains('\\')) return false
        // Reject Windows drive-letter style prefixes (e.g., "C:")
        if (name.length >= 2 && name[1] == ':') return false
        val segments = name.split('/')
        return segments.none { it == ".." }
    }

    /**
     * Copies [input] to [output] while strictly capping total bytes written to prevent
     * Zip Bomb / oversized stream exhaustion on 4GB–6GB Android devices.
     */
    fun boundedCopy(
        input: InputStream,
        output: OutputStream,
        maxBytes: Long = MAX_ARCHIVE_COPY_BYTES,
        bufferSize: Int = 16 * 1024,
    ): Long {
        val buffer = ByteArray(bufferSize)
        var total = 0L
        while (true) {
            val read = input.read(buffer)
            if (read <= 0) break
            total += read
            if (total > maxBytes) {
                throw SecurityException("File exceeds safe size limit (${maxBytes / (1024 * 1024)} MB).")
            }
            output.write(buffer, 0, read)
        }
        return total
    }

    /**
     * Wraps a ZIP entry's [InputStream] with a hard byte ceiling to block decompression bombs.
     */
    fun boundedEntryStream(
        entry: ZipEntry,
        rawStream: InputStream,
        maxBytes: Long = MAX_XML_ENTRY_BYTES,
    ): InputStream {
        if (!isSafeZipEntryName(entry.name)) {
            rawStream.close()
            throw SecurityException("Blocked unsafe archive path: ${entry.name}")
        }
        if (entry.size > maxBytes) {
            rawStream.close()
            throw SecurityException("Archive part exceeds safe limit: ${entry.name}")
        }
        return BoundedInputStream(rawStream, maxBytes)
    }

    /**
     * Verifies an incoming `ACTION_VIEW` / `ACTION_SEND` [Uri] only uses `content://` or
     * external `file://` schemes and cannot point into Doc View's own private app storage.
     */
    fun isSafeIncomingUri(context: Context, uri: Uri): Boolean {
        val scheme = uri.scheme?.lowercase() ?: return false
        return when (scheme) {
            "content" -> true
            "file" -> {
                val rawPath = uri.path ?: return false
                try {
                    val targetCanonical = File(rawPath).canonicalPath
                    val appDataCanonical = context.applicationInfo.dataDir?.let { File(it).canonicalPath }
                    val filesCanonical = context.filesDir.canonicalPath
                    val cacheCanonical = context.cacheDir.canonicalPath
                    val insidePrivate = (appDataCanonical != null && targetCanonical.startsWith(appDataCanonical + File.separator)) ||
                        targetCanonical == filesCanonical ||
                        targetCanonical.startsWith(filesCanonical + File.separator) ||
                        targetCanonical == cacheCanonical ||
                        targetCanonical.startsWith(cacheCanonical + File.separator)
                    !insidePrivate
                } catch (_: Exception) {
                    false
                }
            }
            else -> false
        }
    }

    /**
     * Strips path separators, control characters, and Unicode BiDi override markers
     * from untrusted file names before displaying, logging, or proposing export names.
     */
    fun sanitizeDisplayName(raw: String?, fallback: String): String {
        if (raw.isNullOrBlank()) return fallback
        val base = raw
            .replace('\\', '/')
            .substringAfterLast('/')
            .replace(BIDI_AND_CONTROL_REGEX, "")
            .trim()
        val safe = if (base.isEmpty() || base == "." || base == "..") fallback else base
        return if (safe.length > MAX_DISPLAY_NAME_LEN) safe.take(MAX_DISPLAY_NAME_LEN) else safe
    }

    /**
     * Produces a safe filename stem for private cache/sidecar files.
     */
    fun sanitizeStorageKey(raw: String, fallback: String = "doc"): String {
        val cleaned = raw.replace(SAFE_KEY_REGEX, "_").take(64)
        return cleaned.ifBlank { fallback }
    }

    /**
     * Allows only safe external hyperlink schemes embedded inside documents.
     */
    fun isSafeHyperlinkUrl(url: String?): Boolean {
        if (url.isNullOrBlank()) return false
        val scheme = runCatching { Uri.parse(url).scheme?.lowercase() }.getOrNull() ?: return false
        return scheme == "https" || scheme == "http" || scheme == "mailto"
    }

    private class BoundedInputStream(
        private val delegate: InputStream,
        private val maxBytes: Long,
    ) : InputStream() {
        private var readSoFar = 0L

        override fun read(): Int {
            val b = delegate.read()
            if (b >= 0) {
                readSoFar++
                if (readSoFar > maxBytes) {
                    throw SecurityException("XML stream exceeded safe decompression limit.")
                }
            }
            return b
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            val n = delegate.read(b, off, len)
            if (n > 0) {
                readSoFar += n
                if (readSoFar > maxBytes) {
                    throw SecurityException("XML stream exceeded safe decompression limit.")
                }
            }
            return n
        }

        override fun close() {
            delegate.close()
        }
    }
}
