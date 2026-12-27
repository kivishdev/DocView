package com.example.engine.ooxml

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Xml
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import com.example.security.DocumentSecurity
import org.xmlpull.v1.XmlPullParser
import java.io.BufferedInputStream
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.atomic.AtomicInteger
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

/**
 * Pure Kotlin streaming `.docx` parser backed by random-access [ZipFile] + [XmlPullParser].
 *
 * Guarantees:
 * - Zero DOM parsing (`DocumentBuilderFactory` strictly unused).
 * - Never extracts the archive to disk; reads only required parts directly from the ZIP stream.
 * - Preserves unsupported XML elements (`w:sdt`, `m:oMath`, `w:ins`, `w:del`, `w:sectPr`, SmartArt,
 *   custom extensions) losslessly inside [DocNode.RawXmlNode] / [InlineNode.RawInlineXml].
 */
class DocxStreamingParser(private val context: Context) {

    private val nodeSeq = AtomicInteger(0)

    suspend fun parseFromUri(uri: Uri): Result<DocDocument> = withContext(Dispatchers.IO) {
        runCatching {
            val displayName = DocumentSecurity.sanitizeDisplayName(resolveDisplayName(uri), "document.docx")
            val workingDir = File(context.cacheDir, WORKING_DIR_NAME).apply { mkdirs() }
            val workingFile = File(workingDir, "active_copy.docx")

            val input = context.contentResolver.openInputStream(uri)
                ?: error("Unable to open input stream for selected .docx URI.")
            input.use { inStream ->
                FileOutputStream(workingFile).use { outStream ->
                    DocumentSecurity.boundedCopy(inStream, outStream, DocumentSecurity.MAX_ARCHIVE_COPY_BYTES)
                    outStream.flush()
                }
            }
            parseLocalFile(workingFile, displayName)
        }
    }

    suspend fun parseLocalFile(
        file: File,
        displayName: String = file.name,
    ): DocDocument = withContext(Dispatchers.IO) {
        nodeSeq.set(0)
        ZipFile(file).use { zip ->
            val entryNames = ArrayList<String>()
            val entries = zip.entries()
            while (entries.hasMoreElements()) {
                val name = entries.nextElement().name
                if (!DocumentSecurity.isSafeZipEntryName(name)) {
                    throw SecurityException("Blocked unsafe ZIP entry path in document.")
                }
                entryNames.add(name)
                if (entryNames.size > DocumentSecurity.MAX_ZIP_ENTRIES) {
                    throw SecurityException("Archive contains too many entries.")
                }
            }

            val relsEntry = zip.getEntry(ENTRY_RELS)
            val relationships = if (relsEntry != null) {
                DocumentSecurity.boundedEntryStream(relsEntry, zip.getInputStream(relsEntry)).use {
                    OoxmlStylesParser.parseRelationships(it)
                }
            } else {
                emptyMap()
            }

            val stylesEntry = zip.getEntry(ENTRY_STYLES)
            val styleRegistry = if (stylesEntry != null) {
                DocumentSecurity.boundedEntryStream(stylesEntry, zip.getInputStream(stylesEntry)).use {
                    OoxmlStylesParser.parseStyles(it)
                }
            } else {
                StyleRegistry()
            }

            val docEntry = zip.getEntry(ENTRY_DOCUMENT)
                ?: error("Invalid .docx archive: missing $ENTRY_DOCUMENT")

            val (envelope, bodyNodes) = DocumentSecurity.boundedEntryStream(
                docEntry,
                zip.getInputStream(docEntry),
            ).use { stream ->
                streamDocumentXml(stream, styleRegistry, relationships)
            }

            DocDocument(
                displayName = displayName,
                workingFile = file,
                fileSizeBytes = file.length(),
                envelope = envelope,
                styles = styleRegistry,
                relationships = relationships,
                body = bodyNodes,
                zipEntryNames = entryNames,
            )
        }
    }

    private fun streamDocumentXml(
        input: java.io.InputStream,
        styles: StyleRegistry,
        relationships: Map<String, OoxmlRelationship>,
    ): Pair<DocumentEnvelope, List<DocNode>> {
        val bodyNodes = ArrayList<DocNode>()
        var rootTagName = "w:document"
        var rootAttrs: Map<String, String> = DocumentEnvelope.defaultNamespaces()
        var bodyAttrs: Map<String, String> = emptyMap()

        BufferedInputStream(input).use { buffered ->
            val parser = DocumentSecurity.newSafeXmlPullParser()
            parser.setInput(buffered, Charsets.UTF_8.name())

            var insideBody = false
            var bodyDepth = -1

            var event = parser.eventType
            while (event != XmlPullParser.END_DOCUMENT) {
                when (event) {
                    XmlPullParser.START_TAG -> {
                        val local = OoxmlStylesParser.localName(parser.name)
                        if (!insideBody) {
                            when (local) {
                                "document" -> {
                                    rootTagName = parser.name
                                    rootAttrs = RawXmlCapture.readAttributes(parser)
                                }
                                "body" -> {
                                    insideBody = true
                                    bodyDepth = parser.depth
                                    bodyAttrs = RawXmlCapture.readAttributes(parser)
                                }
                            }
                        } else if (parser.depth == bodyDepth + 1) {
                            when (local) {
                                "p" -> bodyNodes.add(parseParagraph(parser, styles, relationships))
                                "tbl" -> bodyNodes.add(parseTable(parser, styles, relationships))
                                else -> {
                                    // Lossless capture: w:sectPr, w:sdt, w:bookmarkStart, SmartArt, OMML, custom XML
                                    val qName = parser.name
                                    val raw = RawXmlCapture.captureCurrentSubtree(parser)
                                    bodyNodes.add(
                                        DocNode.RawXmlNode(
                                            id = nextId("raw"),
                                            qualifiedName = qName,
                                            rawXml = raw,
                                        )
                                    )
                                }
                            }
                        }
                    }
                    XmlPullParser.END_TAG -> {
                        if (insideBody && parser.depth == bodyDepth) {
                            insideBody = false
                        }
                    }
                }
                event = parser.next()
            }
        }

        return DocumentEnvelope(rootTagName, rootAttrs, bodyAttrs) to bodyNodes
    }

    private fun parseParagraph(
        parser: XmlPullParser,
        styles: StyleRegistry,
        relationships: Map<String, OoxmlRelationship>,
    ): DocNode.Paragraph {
        val pId = nextId("p")
        val attrs = RawXmlCapture.readAttributes(parser)
        val pDepth = parser.depth

        var directStyle = ParagraphStyle()
        var rawPPrXml: String? = null
        var resolvedStyle = styles.resolveParagraphStyle(null, directStyle)
        val inlines = ArrayList<InlineNode>()

        var event = parser.next()
        while (event != XmlPullParser.END_DOCUMENT && !(event == XmlPullParser.END_TAG && parser.depth == pDepth)) {
            if (event == XmlPullParser.START_TAG) {
                when (OoxmlStylesParser.localName(parser.name)) {
                    "pPr" -> {
                        val (parsed, raw) = OoxmlStylesParser.parseParagraphProperties(parser)
                        directStyle = parsed
                        rawPPrXml = raw
                        resolvedStyle = styles.resolveParagraphStyle(parsed.styleId, parsed)
                    }
                    "r" -> {
                        inlines.addAll(parseRunInlines(parser, resolvedStyle, styles, relationships))
                    }
                    "hyperlink" -> {
                        inlines.add(parseHyperlink(parser, resolvedStyle, styles, relationships))
                    }
                    else -> {
                        val qName = parser.name
                        val raw = RawXmlCapture.captureCurrentSubtree(parser)
                        inlines.add(
                            InlineNode.RawInlineXml(
                                id = nextId("ri"),
                                qualifiedName = qName,
                                rawXml = raw,
                            )
                        )
                    }
                }
            }
            event = parser.next()
        }

        return DocNode.Paragraph(
            id = pId,
            style = resolvedStyle,
            inlines = inlines,
            attributes = attrs,
            rawPPrXml = rawPPrXml,
        )
    }

    private fun parseHyperlink(
        parser: XmlPullParser,
        paragraphStyle: ParagraphStyle,
        styles: StyleRegistry,
        relationships: Map<String, OoxmlRelationship>,
    ): InlineNode.HyperlinkRun {
        val hDepth = parser.depth
        val attrs = RawXmlCapture.readAttributes(parser)
        val relId = attrs["r:id"] ?: attrs["id"]
        val anchor = attrs["w:anchor"] ?: attrs["anchor"]
        val url = relId?.let { relationships[it]?.target }
        val children = ArrayList<InlineNode>()

        var event = parser.next()
        while (event != XmlPullParser.END_DOCUMENT && !(event == XmlPullParser.END_TAG && parser.depth == hDepth)) {
            if (event == XmlPullParser.START_TAG) {
                when (OoxmlStylesParser.localName(parser.name)) {
                    "r" -> children.addAll(parseRunInlines(parser, paragraphStyle, styles, relationships))
                    else -> {
                        val qName = parser.name
                        val raw = RawXmlCapture.captureCurrentSubtree(parser)
                        children.add(InlineNode.RawInlineXml(nextId("ri"), qName, raw))
                    }
                }
            }
            event = parser.next()
        }

        return InlineNode.HyperlinkRun(
            id = nextId("hl"),
            relationshipId = relId,
            anchor = anchor,
            targetUrl = url,
            children = children,
            attributes = attrs,
        )
    }

    private fun parseRunInlines(
        parser: XmlPullParser,
        paragraphStyle: ParagraphStyle,
        styles: StyleRegistry,
        relationships: Map<String, OoxmlRelationship>,
    ): List<InlineNode> {
        val rDepth = parser.depth
        val out = ArrayList<InlineNode>()
        var runStyle = styles.resolveRunStyle(paragraphStyle, null, RunStyle())
        var rawRPrXml: String? = null

        var event = parser.next()
        while (event != XmlPullParser.END_DOCUMENT && !(event == XmlPullParser.END_TAG && parser.depth == rDepth)) {
            if (event == XmlPullParser.START_TAG) {
                when (OoxmlStylesParser.localName(parser.name)) {
                    "rPr" -> {
                        val (parsedRun, runStyleId, raw) = OoxmlStylesParser.parseRunProperties(parser)
                        rawRPrXml = raw
                        runStyle = styles.resolveRunStyle(paragraphStyle, runStyleId, parsedRun)
                    }
                    "t" -> {
                        val xmlSpace = parser.getAttributeValue(null, "xml:space")
                        val text = readElementText(parser)
                        out.add(
                            InlineNode.TextRun(
                                id = nextId("t"),
                                text = text,
                                style = runStyle,
                                preserveSpace = xmlSpace == "preserve" ||
                                    text.startsWith(" ") || text.endsWith(" "),
                                rawPropertiesXml = rawRPrXml,
                            )
                        )
                    }
                    "tab" -> {
                        out.add(InlineNode.Tab(id = nextId("tab"), style = runStyle))
                        skipToEndOfElement(parser)
                    }
                    "br" -> {
                        val brType = OoxmlStylesParser.attr(parser, "w:type", "type")
                        out.add(
                            InlineNode.LineBreak(
                                id = nextId("br"),
                                isPageBreak = brType == "page",
                                style = runStyle,
                            )
                        )
                        skipToEndOfElement(parser)
                    }
                    "drawing", "pict" -> {
                        val qName = parser.name
                        val raw = RawXmlCapture.captureCurrentSubtree(parser)
                        val imageNode = extractImageRun(raw, relationships)
                        if (imageNode != null) {
                            out.add(imageNode)
                        } else {
                            out.add(InlineNode.RawInlineXml(nextId("drw"), qName, raw))
                        }
                    }
                    else -> {
                        val qName = parser.name
                        val raw = RawXmlCapture.captureCurrentSubtree(parser)
                        out.add(InlineNode.RawInlineXml(nextId("ri"), qName, raw))
                    }
                }
            }
            event = parser.next()
        }
        return out
    }

    private fun extractImageRun(
        rawDrawingXml: String,
        relationships: Map<String, OoxmlRelationship>,
    ): InlineNode.ImageRun? {
        val inner = DocumentSecurity.newSafeXmlPullParser().apply {
            setInput(rawDrawingXml.reader())
        }
        var relId: String? = null
        var widthPt = 120f
        var heightPt = 80f
        var descr: String? = null

        var event = inner.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            if (event == XmlPullParser.START_TAG) {
                when (OoxmlStylesParser.localName(inner.name)) {
                    "extent" -> {
                        emuToPt(inner.getAttributeValue(null, "cx"))?.let { widthPt = it }
                        emuToPt(inner.getAttributeValue(null, "cy"))?.let { heightPt = it }
                    }
                    "docPr" -> descr = inner.getAttributeValue(null, "descr")
                        ?: inner.getAttributeValue(null, "name")
                    "blip" -> relId = inner.getAttributeValue(null, "r:embed")
                        ?: inner.getAttributeValue(null, "embed")
                }
            }
            event = inner.next()
        }

        val id = relId ?: return null
        val target = relationships[id]?.target?.let {
            if (it.startsWith("word/")) it else "word/$it"
        }
        return InlineNode.ImageRun(
            id = nextId("img"),
            relationshipId = id,
            targetPath = target,
            widthPt = widthPt,
            heightPt = heightPt,
            description = descr,
            rawXml = rawDrawingXml,
        )
    }

    private fun parseTable(
        parser: XmlPullParser,
        styles: StyleRegistry,
        relationships: Map<String, OoxmlRelationship>,
    ): DocNode.Table {
        val tblDepth = parser.depth
        var rawTblPr: String? = null
        val gridWidths = ArrayList<Float>()
        val rows = ArrayList<TableRow>()

        var event = parser.next()
        while (event != XmlPullParser.END_DOCUMENT && !(event == XmlPullParser.END_TAG && parser.depth == tblDepth)) {
            if (event == XmlPullParser.START_TAG) {
                when (OoxmlStylesParser.localName(parser.name)) {
                    "tblPr" -> rawTblPr = RawXmlCapture.captureCurrentSubtree(parser)
                    "gridCol" -> {
                        twipsToPt(OoxmlStylesParser.attr(parser, "w:w", "w"))?.let { gridWidths.add(it) }
                        skipToEndOfElement(parser)
                    }
                    "tr" -> rows.add(parseTableRow(parser, styles, relationships))
                }
            }
            event = parser.next()
        }

        val totalWidth = if (gridWidths.isNotEmpty()) gridWidths.sum() else null
        return DocNode.Table(
            id = nextId("tbl"),
            properties = TableProperties(
                gridColumnWidthsPt = gridWidths,
                widthPt = totalWidth,
                rawTblPrXml = rawTblPr,
            ),
            rows = rows,
        )
    }

    private fun parseTableRow(
        parser: XmlPullParser,
        styles: StyleRegistry,
        relationships: Map<String, OoxmlRelationship>,
    ): TableRow {
        val trDepth = parser.depth
        var rawTrPr: String? = null
        val cells = ArrayList<TableCell>()

        var event = parser.next()
        while (event != XmlPullParser.END_DOCUMENT && !(event == XmlPullParser.END_TAG && parser.depth == trDepth)) {
            if (event == XmlPullParser.START_TAG) {
                when (OoxmlStylesParser.localName(parser.name)) {
                    "trPr" -> rawTrPr = RawXmlCapture.captureCurrentSubtree(parser)
                    "tc" -> cells.add(parseTableCell(parser, styles, relationships))
                }
            }
            event = parser.next()
        }
        return TableRow(id = nextId("tr"), cells = cells, rawTrPrXml = rawTrPr)
    }

    private fun parseTableCell(
        parser: XmlPullParser,
        styles: StyleRegistry,
        relationships: Map<String, OoxmlRelationship>,
    ): TableCell {
        val tcDepth = parser.depth
        var rawTcPr: String? = null
        var gridSpan = 1
        var widthPt: Float? = null
        var vMerge: String? = null
        var shadingHex: String? = null
        val content = ArrayList<DocNode>()

        var event = parser.next()
        while (event != XmlPullParser.END_DOCUMENT && !(event == XmlPullParser.END_TAG && parser.depth == tcDepth)) {
            if (event == XmlPullParser.START_TAG) {
                when (OoxmlStylesParser.localName(parser.name)) {
                    "tcPr" -> {
                        val raw = RawXmlCapture.captureCurrentSubtree(parser)
                        rawTcPr = raw
                        val inner = DocumentSecurity.newSafeXmlPullParser().apply {
                            setInput(raw.reader())
                        }
                        var ie = inner.eventType
                        while (ie != XmlPullParser.END_DOCUMENT) {
                            if (ie == XmlPullParser.START_TAG) {
                                when (OoxmlStylesParser.localName(inner.name)) {
                                    "gridSpan" -> gridSpan = OoxmlStylesParser.attrVal(inner)?.toIntOrNull() ?: 1
                                    "tcW" -> widthPt = twipsToPt(OoxmlStylesParser.attr(inner, "w:w", "w"))
                                    "vMerge" -> vMerge = OoxmlStylesParser.attrVal(inner) ?: "continue"
                                    "shd" -> shadingHex = OoxmlStylesParser.attr(inner, "w:fill", "fill")
                                }
                            }
                            ie = inner.next()
                        }
                    }
                    "p" -> content.add(parseParagraph(parser, styles, relationships))
                    "tbl" -> content.add(parseTable(parser, styles, relationships))
                    else -> {
                        val qName = parser.name
                        val raw = RawXmlCapture.captureCurrentSubtree(parser)
                        content.add(DocNode.RawXmlNode(nextId("raw"), qName, raw))
                    }
                }
            }
            event = parser.next()
        }

        return TableCell(
            id = nextId("tc"),
            gridSpan = gridSpan,
            widthPt = widthPt,
            verticalMerge = vMerge,
            shadingColorHex = shadingHex,
            content = content,
            rawTcPrXml = rawTcPr,
        )
    }

    private fun readElementText(parser: XmlPullParser): String {
        val sb = StringBuilder()
        val depth = parser.depth
        var event = parser.next()
        while (event != XmlPullParser.END_DOCUMENT && !(event == XmlPullParser.END_TAG && parser.depth == depth)) {
            if (event == XmlPullParser.TEXT) {
                sb.append(parser.text.orEmpty())
            }
            event = parser.next()
        }
        return sb.toString()
    }

    /**
     * Advances from a START_TAG to its matching END_TAG, safe for self-closing tags
     * (`isEmptyElementTag == true` emits START_TAG immediately followed by END_TAG in XmlPullParser).
     */
    private fun skipToEndOfElement(parser: XmlPullParser) {
        val depth = parser.depth
        var event = parser.next()
        while (event != XmlPullParser.END_DOCUMENT && !(event == XmlPullParser.END_TAG && parser.depth == depth)) {
            event = parser.next()
        }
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
                } else null
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun nextId(prefix: String): String = "${prefix}_${nodeSeq.incrementAndGet()}"

    /**
     * Generates a valid, Word-compatible `.docx` file containing styled headings, body text,
     * a 2-column table, and an unsupported `w:sdt` content control to demonstrate streaming
     * AST parsing and lossless `RawXmlNode` round-trip serialization.
     */
    suspend fun generateAndParseSampleDocx(): Result<DocDocument> = withContext(Dispatchers.IO) {
        runCatching {
            val workingDir = File(context.cacheDir, WORKING_DIR_NAME).apply { mkdirs() }
            val sampleFile = File(workingDir, "inkfolio_sample.docx")

            ZipOutputStream(FileOutputStream(sampleFile)).use { zos ->
                writeZipTextEntry(
                    zos,
                    "[Content_Types].xml",
                    """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">
  <Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>
  <Default Extension="xml" ContentType="application/xml"/>
  <Override PartName="/word/document.xml" ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml"/>
  <Override PartName="/word/styles.xml" ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.styles+xml"/>
</Types>""".trimIndent(),
                )
                writeZipTextEntry(
                    zos,
                    "_rels/.rels",
                    """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
  <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="word/document.xml"/>
</Relationships>""".trimIndent(),
                )
                writeZipTextEntry(
                    zos,
                    ENTRY_RELS,
                    """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
  <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/styles" Target="styles.xml"/>
  <Relationship Id="rId2" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/hyperlink" Target="https://ecma-international.org" TargetMode="External"/>
</Relationships>""".trimIndent(),
                )
                writeZipTextEntry(
                    zos,
                    ENTRY_STYLES,
                    """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<w:styles xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main">
  <w:docDefaults>
    <w:rPrDefault><w:rPr><w:rFonts w:ascii="Calibri" w:hAnsi="Calibri"/><w:sz w:val="22"/><w:color w:val="1A1D21"/></w:rPr></w:rPrDefault>
    <w:pPrDefault><w:pPr><w:spacing w:after="160" w:line="276" w:lineRule="auto"/></w:pPr></w:pPrDefault>
  </w:docDefaults>
  <w:style w:type="paragraph" w:default="1" w:styleId="Normal">
    <w:name w:val="Normal"/>
  </w:style>
  <w:style w:type="paragraph" w:styleId="Heading1">
    <w:name w:val="Heading 1"/>
    <w:basedOn w:val="Normal"/>
    <w:pPr><w:spacing w:before="240" w:after="120"/><w:keepNext/></w:pPr>
    <w:rPr><w:b/><w:sz w:val="36"/><w:color w:val="1B3B5F"/></w:rPr>
  </w:style>
</w:styles>""".trimIndent(),
                )
                writeZipTextEntry(
                    zos,
                    ENTRY_DOCUMENT,
                    """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships">
  <w:body>
    <w:p>
      <w:pPr><w:pStyle w:val="Heading1"/></w:pPr>
      <w:r><w:t>InkFolio OOXML Core Specification</w:t></w:r>
    </w:p>
    <w:p>
      <w:r><w:t xml:space="preserve">This document was parsed straight from a ZIP stream via </w:t></w:r>
      <w:r><w:rPr><w:b/><w:color w:val="2A6F7B"/></w:rPr><w:t>ZipFile + XmlPullParser</w:t></w:r>
      <w:r><w:t xml:space="preserve"> with zero DOM allocation. Windows font metrics are mapped automatically: </w:t></w:r>
      <w:r><w:rPr><w:rFonts w:ascii="Times New Roman" w:hAnsi="Times New Roman"/><w:i/></w:rPr><w:t>Times New Roman → Tinos</w:t></w:r>
      <w:r><w:t xml:space="preserve">, </w:t></w:r>
      <w:r><w:rPr><w:rFonts w:ascii="Arial" w:hAnsi="Arial"/><w:b/></w:rPr><w:t>Arial → Arimo</w:t></w:r>
      <w:r><w:t xml:space="preserve">, and Calibri → Carlito.</w:t></w:r>
    </w:p>
    <w:p>
      <w:r><w:rPr><w:sz w:val="24"/><w:color w:val="1B3B5F"/></w:rPr><w:t>Devanagari HarfBuzz check: हिन्दी संयुक्ताक्षर (क्ष, त्र, ज्ञ, श्री) रेंडर होते हैं।</w:t></w:r>
    </w:p>
    <w:tbl>
      <w:tblPr><w:tblW w:w="8640" w:type="dxa"/></w:tblPr>
      <w:tblGrid><w:gridCol w:w="2880"/><w:gridCol w:w="5760"/></w:tblGrid>
      <w:tr>
        <w:tc><w:tcPr><w:tcW w:w="2880" w:type="dxa"/><w:shd w:val="clear" w:fill="EAE7DF"/></w:tcPr><w:p><w:r><w:rPr><w:b/></w:rPr><w:t>Stage</w:t></w:r></w:p></w:tc>
        <w:tc><w:tcPr><w:tcW w:w="5760" w:type="dxa"/><w:shd w:val="clear" w:fill="EAE7DF"/></w:tcPr><w:p><w:r><w:rPr><w:b/></w:rPr><w:t>Memory Guarantee</w:t></w:r></w:p></w:tc>
      </w:tr>
      <w:tr>
        <w:tc><w:tcPr><w:tcW w:w="2880" w:type="dxa"/></w:tcPr><w:p><w:r><w:t>1 · Streaming Parser</w:t></w:r></w:p></w:tc>
        <w:tc><w:tcPr><w:tcW w:w="5760" w:type="dxa"/></w:tcPr><w:p><w:r><w:t>No DocumentBuilderFactory; O(1) XML depth stack</w:t></w:r></w:p></w:tc>
      </w:tr>
      <w:tr>
        <w:tc><w:tcPr><w:tcW w:w="2880" w:type="dxa"/></w:tcPr><w:p><w:r><w:t>2 · Lossless Writer</w:t></w:r></w:p></w:tc>
        <w:tc><w:tcPr><w:tcW w:w="5760" w:type="dxa"/></w:tcPr><w:p><w:r><w:t>RawXmlNode replay + byte-for-byte ZIP part copy</w:t></w:r></w:p></w:tc>
      </w:tr>
      <w:tr>
        <w:tc><w:tcPr><w:tcW w:w="2880" w:type="dxa"/></w:tcPr><w:p><w:r><w:t>3 · Layout Engine</w:t></w:r></w:p></w:tc>
        <w:tc><w:tcPr><w:tcW w:w="5760" w:type="dxa"/></w:tcPr><w:p><w:r><w:t>Carlito / Arimo / Tinos + 2-pass tables + dirty-node cache</w:t></w:r></w:p></w:tc>
      </w:tr>
    </w:tbl>
    <w:sdt>
      <w:sdtPr><w:alias w:val="Preserved Content Control"/></w:sdtPr>
      <w:sdtContent><w:p><w:r><w:t>Unsupported XML preserved verbatim in RawXmlNode.</w:t></w:r></w:p></w:sdtContent>
    </w:sdt>
    <w:p>
      <w:r><w:t xml:space="preserve">Reference: </w:t></w:r>
      <w:hyperlink r:id="rId2"><w:r><w:rPr><w:u w:val="single"/><w:color w:val="1B4F9C"/></w:rPr><w:t>ECMA-376 OpenXML Standard</w:t></w:r></w:hyperlink>
    </w:p>
    <w:sectPr>
      <w:pgSz w:w="11906" w:h="16838"/>
      <w:pgMar w:top="1440" w:right="1440" w:bottom="1440" w:left="1440"/>
    </w:sectPr>
  </w:body>
</w:document>""".trimIndent(),
                )
            }

            parseLocalFile(sampleFile, "InkFolio_Sample_Spec.docx")
        }
    }

    private fun writeZipTextEntry(zos: ZipOutputStream, name: String, content: String) {
        val entry = ZipEntry(name)
        zos.putNextEntry(entry)
        zos.write(content.toByteArray(Charsets.UTF_8))
        zos.closeEntry()
    }

    companion object {
        const val ENTRY_DOCUMENT = "word/document.xml"
        const val ENTRY_STYLES = "word/styles.xml"
        const val ENTRY_RELS = "word/_rels/document.xml.rels"
        private const val WORKING_DIR_NAME = "ooxml_working"
    }
}
