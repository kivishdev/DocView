package com.example.engine.ooxml

import android.content.Context
import android.net.Uri
import android.util.Xml
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import com.example.security.DocumentSecurity
import org.xmlpull.v1.XmlSerializer
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import kotlin.math.roundToInt

/**
 * Lossless streaming `.docx` writer powered by [XmlSerializer] + [ZipOutputStream].
 *
 * Strategy:
 * 1. Writes a brand-new `.tmp` archive beside the working copy.
 * 2. Copies every unmodified ZIP part (media, fonts, theme, styles.xml,
 *    [Content_Types].xml, _rels entries, etc.) **byte-for-byte**.
 * 3. Re-serializes ONLY `word/document.xml` via [XmlSerializer], replaying every
 *    [DocNode.RawXmlNode], [InlineNode.RawInlineXml], and preserved `pPr`/`rPr`/`tcPr`/`tblPr`
 *    XML fragment verbatim.
 * 4. Atomically swaps the `.tmp` archive into the target file or streams it to a SAF [Uri].
 */
class DocxLosslessWriter(private val context: Context) {

    suspend fun saveToUri(document: DocDocument, targetUri: Uri): Result<Long> = withContext(Dispatchers.IO) {
        runCatching {
            val tmpFile = File(document.workingFile.parentFile, "${document.workingFile.name}.save.tmp")
            try {
                writeArchiveToTemp(document, tmpFile)
                val out = context.contentResolver.openOutputStream(targetUri, "wt")
                    ?: error("Unable to open output stream for target URI.")
                out.use { targetOut ->
                    tmpFile.inputStream().use { inStream ->
                        inStream.copyTo(targetOut, bufferSize = 16 * 1024)
                        targetOut.flush()
                    }
                }
                // Keep local working copy in sync after successful atomic write to SAF.
                if (tmpFile.renameTo(document.workingFile)) {
                    document.workingFile.length()
                } else {
                    val bytes = tmpFile.length()
                    tmpFile.copyTo(document.workingFile, overwrite = true)
                    bytes
                }
            } finally {
                if (tmpFile.exists()) tmpFile.delete()
            }
        }
    }

    suspend fun saveInPlace(document: DocDocument): Result<Long> = withContext(Dispatchers.IO) {
        runCatching {
            val tmpFile = File(document.workingFile.parentFile, "${document.workingFile.name}.tmp")
            try {
                writeArchiveToTemp(document, tmpFile)
                if (!tmpFile.renameTo(document.workingFile)) {
                    tmpFile.copyTo(document.workingFile, overwrite = true)
                }
                document.workingFile.length()
            } finally {
                if (tmpFile.exists()) tmpFile.delete()
            }
        }
    }

    private fun writeArchiveToTemp(document: DocDocument, tmpFile: File) {
        val buffer = ByteArray(16 * 1024)
        ZipFile(document.workingFile).use { sourceZip ->
            ZipOutputStream(BufferedOutputStream(FileOutputStream(tmpFile))).use { zos ->
                val entries = sourceZip.entries()
                var wroteDocumentEntry = false

                var totalCopiedBytes = 0L
                while (entries.hasMoreElements()) {
                    val sourceEntry = entries.nextElement()
                    if (!DocumentSecurity.isSafeZipEntryName(sourceEntry.name)) {
                        throw SecurityException("Blocked unsafe ZIP entry path while saving.")
                    }
                    if (sourceEntry.name == DocxStreamingParser.ENTRY_DOCUMENT) {
                        val outEntry = ZipEntry(DocxStreamingParser.ENTRY_DOCUMENT)
                        zos.putNextEntry(outEntry)
                        serializeDocumentXml(document, zos)
                        zos.closeEntry()
                        wroteDocumentEntry = true
                    } else {
                        // Byte-for-byte bounded copy of unmodified binary/XML ZIP entries
                        val outEntry = ZipEntry(sourceEntry.name)
                        zos.putNextEntry(outEntry)
                        val remaining = (DocumentSecurity.MAX_ARCHIVE_COPY_BYTES - totalCopiedBytes).coerceAtLeast(0L)
                        sourceZip.getInputStream(sourceEntry).use { inStream ->
                            totalCopiedBytes += DocumentSecurity.boundedCopy(inStream, zos, remaining, buffer.size)
                        }
                        zos.closeEntry()
                    }
                }

                if (!wroteDocumentEntry) {
                    zos.putNextEntry(ZipEntry(DocxStreamingParser.ENTRY_DOCUMENT))
                    serializeDocumentXml(document, zos)
                    zos.closeEntry()
                }
                zos.finish()
            }
        }
    }

    private fun serializeDocumentXml(document: DocDocument, out: java.io.OutputStream) {
        val serializer = Xml.newSerializer()
        serializer.setOutput(out, Charsets.UTF_8.name())
        serializer.startDocument(Charsets.UTF_8.name(), true)

        val env = document.envelope
        serializer.startTag(null, env.rootTagName)
        for ((name, value) in env.rootAttributes) {
            serializer.attribute(null, name, value)
        }

        serializer.startTag(null, "w:body")
        for ((name, value) in env.bodyAttributes) {
            serializer.attribute(null, name, value)
        }

        for (node in document.body) {
            serializeBlockNode(serializer, node)
        }

        serializer.endTag(null, "w:body")
        serializer.endTag(null, env.rootTagName)
        serializer.endDocument()
        serializer.flush()
    }

    private fun serializeBlockNode(serializer: XmlSerializer, node: DocNode) {
        when (node) {
            is DocNode.Paragraph -> serializeParagraph(serializer, node)
            is DocNode.Table -> serializeTable(serializer, node)
            is DocNode.RawXmlNode -> RawXmlCapture.writeRawFragment(serializer, node.rawXml)
        }
    }

    private fun serializeParagraph(serializer: XmlSerializer, paragraph: DocNode.Paragraph) {
        serializer.startTag(null, "w:p")
        for ((name, value) in paragraph.attributes) {
            serializer.attribute(null, name, value)
        }

        if (!paragraph.rawPPrXml.isNullOrBlank()) {
            RawXmlCapture.writeRawFragment(serializer, paragraph.rawPPrXml)
        } else if (paragraph.style.styleId != null || paragraph.style.alignment != null) {
            serializer.startTag(null, "w:pPr")
            paragraph.style.styleId?.let { id ->
                serializer.startTag(null, "w:pStyle")
                serializer.attribute(null, "w:val", id)
                serializer.endTag(null, "w:pStyle")
            }
            paragraph.style.alignment?.let { align ->
                val jcVal = when (align) {
                    TextAlignment.CENTER -> "center"
                    TextAlignment.END -> "right"
                    TextAlignment.JUSTIFY -> "both"
                    TextAlignment.START -> "left"
                }
                serializer.startTag(null, "w:jc")
                serializer.attribute(null, "w:val", jcVal)
                serializer.endTag(null, "w:jc")
            }
            serializer.endTag(null, "w:pPr")
        }

        for (inline in paragraph.inlines) {
            serializeInline(serializer, inline)
        }

        serializer.endTag(null, "w:p")
    }

    private fun serializeInline(serializer: XmlSerializer, inline: InlineNode) {
        when (inline) {
            is InlineNode.TextRun -> {
                serializer.startTag(null, "w:r")
                writeRunProperties(serializer, inline.rawPropertiesXml, inline.style)
                serializer.startTag(null, "w:t")
                if (inline.preserveSpace || inline.text.startsWith(" ") || inline.text.endsWith(" ")) {
                    serializer.attribute(null, "xml:space", "preserve")
                }
                serializer.text(inline.text)
                serializer.endTag(null, "w:t")
                serializer.endTag(null, "w:r")
            }
            is InlineNode.Tab -> {
                serializer.startTag(null, "w:r")
                writeRunProperties(serializer, null, inline.style)
                serializer.startTag(null, "w:tab")
                serializer.endTag(null, "w:tab")
                serializer.endTag(null, "w:r")
            }
            is InlineNode.LineBreak -> {
                serializer.startTag(null, "w:r")
                writeRunProperties(serializer, null, inline.style)
                serializer.startTag(null, "w:br")
                if (inline.isPageBreak) {
                    serializer.attribute(null, "w:type", "page")
                }
                serializer.endTag(null, "w:br")
                serializer.endTag(null, "w:r")
            }
            is InlineNode.HyperlinkRun -> {
                serializer.startTag(null, "w:hyperlink")
                for ((name, value) in inline.attributes) {
                    serializer.attribute(null, name, value)
                }
                for (child in inline.children) {
                    serializeInline(serializer, child)
                }
                serializer.endTag(null, "w:hyperlink")
            }
            is InlineNode.ImageRun -> {
                serializer.startTag(null, "w:r")
                RawXmlCapture.writeRawFragment(serializer, inline.rawXml)
                serializer.endTag(null, "w:r")
            }
            is InlineNode.RawInlineXml -> {
                RawXmlCapture.writeRawFragment(serializer, inline.rawXml)
            }
        }
    }

    private fun writeRunProperties(
        serializer: XmlSerializer,
        rawRPrXml: String?,
        style: RunStyle,
    ) {
        if (!rawRPrXml.isNullOrBlank()) {
            RawXmlCapture.writeRawFragment(serializer, rawRPrXml)
            return
        }
        val hasAny = style.fontFamily != null || style.fontSizePt != null ||
            style.bold == true || style.italic == true ||
            style.underline == true || style.strikethrough == true ||
            style.colorHex != null
        if (!hasAny) return

        serializer.startTag(null, "w:rPr")
        style.fontFamily?.let { family ->
            serializer.startTag(null, "w:rFonts")
            serializer.attribute(null, "w:ascii", family)
            serializer.attribute(null, "w:hAnsi", family)
            serializer.endTag(null, "w:rFonts")
        }
        if (style.bold == true) {
            serializer.startTag(null, "w:b")
            serializer.endTag(null, "w:b")
        }
        if (style.italic == true) {
            serializer.startTag(null, "w:i")
            serializer.endTag(null, "w:i")
        }
        if (style.underline == true) {
            serializer.startTag(null, "w:u")
            serializer.attribute(null, "w:val", "single")
            serializer.endTag(null, "w:u")
        }
        if (style.strikethrough == true) {
            serializer.startTag(null, "w:strike")
            serializer.endTag(null, "w:strike")
        }
        style.colorHex?.let { hex ->
            serializer.startTag(null, "w:color")
            serializer.attribute(null, "w:val", hex)
            serializer.endTag(null, "w:color")
        }
        style.fontSizePt?.let { pt ->
            val halfPts = (pt * 2f).roundToInt()
            serializer.startTag(null, "w:sz")
            serializer.attribute(null, "w:val", halfPts.toString())
            serializer.endTag(null, "w:sz")
        }
        serializer.endTag(null, "w:rPr")
    }

    private fun serializeTable(serializer: XmlSerializer, table: DocNode.Table) {
        serializer.startTag(null, "w:tbl")
        table.properties.rawTblPrXml?.let { RawXmlCapture.writeRawFragment(serializer, it) }

        if (table.properties.gridColumnWidthsPt.isNotEmpty()) {
            serializer.startTag(null, "w:tblGrid")
            for (widthPt in table.properties.gridColumnWidthsPt) {
                val twips = (widthPt * 20f).roundToInt()
                serializer.startTag(null, "w:gridCol")
                serializer.attribute(null, "w:w", twips.toString())
                serializer.endTag(null, "w:gridCol")
            }
            serializer.endTag(null, "w:tblGrid")
        }

        for (row in table.rows) {
            serializer.startTag(null, "w:tr")
            row.rawTrPrXml?.let { RawXmlCapture.writeRawFragment(serializer, it) }
            for (cell in row.cells) {
                serializer.startTag(null, "w:tc")
                cell.rawTcPrXml?.let { RawXmlCapture.writeRawFragment(serializer, it) }
                for (block in cell.content) {
                    serializeBlockNode(serializer, block)
                }
                serializer.endTag(null, "w:tc")
            }
            serializer.endTag(null, "w:tr")
        }
        serializer.endTag(null, "w:tbl")
    }
}
