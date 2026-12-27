package com.example.engine.xlsx

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import android.util.LongSparseArray
import android.util.Xml
import com.example.security.DocumentSecurity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.xmlpull.v1.XmlPullParser
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

/**
 * Pure Kotlin streaming `.xlsx` reader & lossless writer powered by `ZipFile` + hardened
 * `XmlPullParser` + sparse `LongSparseArray`.
 *
 * Security & Memory guarantees:
 * - Zero DOM (`DocumentBuilderFactory` never used).
 * - Zero 2D object arrays — sparse `LongSparseArray` holds only populated cells.
 * - All XML streams use [DocumentSecurity.newSafeXmlPullParser] (XXE/DTD disabled) and
 *   [DocumentSecurity.boundedEntryStream] (Zip Slip & Zip Bomb protected).
 * - On save, unmodified ZIP entries copy byte-for-byte; modified sheets serialize via `XmlSerializer`
 *   using inline strings (`t="inlineStr"`) so `sharedStrings.xml` stays valid without global re-indexing.
 */
class XlsxStreamingEngine(private val context: Context) {

    suspend fun parseFromUri(uri: Uri): Result<XlsxWorkbook> = withContext(Dispatchers.IO) {
        runCatching {
            val displayName = DocumentSecurity.sanitizeDisplayName(resolveDisplayName(uri), "workbook.xlsx")
            val workingDir = File(context.cacheDir, WORKING_DIR_NAME).apply { mkdirs() }
            val workingFile = File(workingDir, "active_copy.xlsx")

            val input = context.contentResolver.openInputStream(uri)
                ?: error("Unable to open input stream for selected .xlsx URI.")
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
    ): XlsxWorkbook = withContext(Dispatchers.IO) {
        ZipFile(file).use { zip ->
            var count = 0
            val entries = zip.entries()
            while (entries.hasMoreElements()) {
                val entryName = entries.nextElement().name
                if (!DocumentSecurity.isSafeZipEntryName(entryName)) {
                    throw SecurityException("Blocked unsafe ZIP entry path in workbook.")
                }
                count++
                if (count > DocumentSecurity.MAX_ZIP_ENTRIES) {
                    throw SecurityException("Workbook archive exceeds safe entry count.")
                }
            }

            // 1. Read shared strings table (if present)
            val sharedStrings = ArrayList<String>()
            zip.getEntry("xl/sharedStrings.xml")?.let { sstEntry ->
                DocumentSecurity.boundedEntryStream(sstEntry, zip.getInputStream(sstEntry)).use { stream ->
                    parseSharedStrings(stream, sharedStrings)
                }
            }

            // 2. Discover sheets from workbook.xml + workbook.xml.rels
            val relTargets = HashMap<String, String>()
            zip.getEntry("xl/_rels/workbook.xml.rels")?.let { relsEntry ->
                DocumentSecurity.boundedEntryStream(relsEntry, zip.getInputStream(relsEntry)).use { stream ->
                    parseWorkbookRels(stream, relTargets)
                }
            }

            val sheetSpecs = ArrayList<Pair<String, String>>() // (name, zipPath)
            zip.getEntry("xl/workbook.xml")?.let { wbEntry ->
                DocumentSecurity.boundedEntryStream(wbEntry, zip.getInputStream(wbEntry)).use { stream ->
                    parseWorkbookSheets(stream, relTargets, sheetSpecs)
                }
            }

            if (sheetSpecs.isEmpty()) {
                // Fallback: look for xl/worksheets/sheet1.xml
                val fallback = zip.getEntry("xl/worksheets/sheet1.xml")
                    ?: error("Invalid .xlsx workbook: no worksheets found.")
                sheetSpecs.add("Sheet1" to fallback.name)
            }

            // 3. Stream each worksheet into a sparse LongSparseArray
            val parsedSheets = ArrayList<XlsxSheet>(sheetSpecs.size)
            for ((sheetName, sheetPath) in sheetSpecs) {
                val entry = zip.getEntry(sheetPath) ?: continue
                val cells = LongSparseArray<XlsxCellValue>()
                var maxRow = 24
                var maxCol = 9
                DocumentSecurity.boundedEntryStream(entry, zip.getInputStream(entry)).use { stream ->
                    val dims = parseWorksheet(stream, sharedStrings, cells)
                    if (dims.first > maxRow) maxRow = dims.first
                    if (dims.second > maxCol) maxCol = dims.second
                }
                parsedSheets.add(
                    XlsxSheet(
                        name = sheetName,
                        sheetPath = sheetPath,
                        cells = cells,
                        maxRow = maxRow,
                        maxCol = maxCol,
                    )
                )
            }

            if (parsedSheets.isEmpty()) {
                error("Invalid .xlsx workbook: could not read worksheet XML.")
            }

            XlsxWorkbook(
                displayName = displayName,
                workingFile = file,
                fileSizeBytes = file.length(),
                sheets = parsedSheets,
            )
        }
    }

    suspend fun saveToUri(
        workbook: XlsxWorkbook,
        modifiedSheetIndices: Set<Int>,
        targetUri: Uri,
    ): Result<Long> = withContext(Dispatchers.IO) {
        runCatching {
            val tmpFile = File(workbook.workingFile.parentFile, "${workbook.workingFile.name}.save.tmp")
            try {
                writeArchiveToTemp(workbook, modifiedSheetIndices, tmpFile)
                val out = context.contentResolver.openOutputStream(targetUri, "wt")
                    ?: error("Unable to open output stream for target URI.")
                out.use { targetOut ->
                    tmpFile.inputStream().use { inStream ->
                        DocumentSecurity.boundedCopy(inStream, targetOut, DocumentSecurity.MAX_ARCHIVE_COPY_BYTES)
                        targetOut.flush()
                    }
                }
                if (tmpFile.renameTo(workbook.workingFile)) {
                    workbook.workingFile.length()
                } else {
                    val bytes = tmpFile.length()
                    tmpFile.copyTo(workbook.workingFile, overwrite = true)
                    bytes
                }
            } finally {
                if (tmpFile.exists()) tmpFile.delete()
            }
        }
    }

    private fun writeArchiveToTemp(
        workbook: XlsxWorkbook,
        modifiedSheetIndices: Set<Int>,
        tmpFile: File,
    ) {
        val modifiedByPath = HashMap<String, XlsxSheet>()
        for (idx in modifiedSheetIndices) {
            workbook.sheets.getOrNull(idx)?.let { sheet ->
                modifiedByPath[sheet.sheetPath] = sheet
            }
        }

        ZipFile(workbook.workingFile).use { sourceZip ->
            ZipOutputStream(BufferedOutputStream(FileOutputStream(tmpFile))).use { zos ->
                val entries = sourceZip.entries()
                var totalCopied = 0L
                while (entries.hasMoreElements()) {
                    val entry = entries.nextElement()
                    if (!DocumentSecurity.isSafeZipEntryName(entry.name)) {
                        throw SecurityException("Blocked unsafe ZIP entry path while saving workbook.")
                    }
                    val modifiedSheet = modifiedByPath[entry.name]
                    zos.putNextEntry(ZipEntry(entry.name))
                    if (modifiedSheet != null) {
                        serializeWorksheet(modifiedSheet, zos)
                    } else {
                        val remaining = (DocumentSecurity.MAX_ARCHIVE_COPY_BYTES - totalCopied).coerceAtLeast(0L)
                        sourceZip.getInputStream(entry).use { inStream ->
                            totalCopied += DocumentSecurity.boundedCopy(inStream, zos, remaining)
                        }
                    }
                    zos.closeEntry()
                }
                zos.finish()
            }
        }
    }

    private fun serializeWorksheet(sheet: XlsxSheet, out: OutputStream) {
        val serializer = Xml.newSerializer()
        serializer.setOutput(out, Charsets.UTF_8.name())
        serializer.startDocument(Charsets.UTF_8.name(), true)
        serializer.startTag(null, "worksheet")
        serializer.attribute(null, "xmlns", "http://schemas.openxmlformats.org/spreadsheetml/2006/main")
        serializer.startTag(null, "sheetData")

        // Group sparse cells by row index in ascending order
        val rowsMap = sortedMapOf<Int, MutableList<Pair<Int, XlsxCellValue>>>()
        val cells = sheet.cells
        for (i in 0 until cells.size()) {
            val k = cells.keyAt(i)
            val v = cells.valueAt(i)
            rowsMap.getOrPut(XlsxCoords.rowOf(k)) { ArrayList() }.add(XlsxCoords.colOf(k) to v)
        }

        for ((rowIdx, colsList) in rowsMap) {
            colsList.sortBy { it.first }
            serializer.startTag(null, "row")
            serializer.attribute(null, "r", (rowIdx + 1).toString())
            for ((colIdx, cellVal) in colsList) {
                val ref = XlsxCoords.cellRef(rowIdx, colIdx)
                serializer.startTag(null, "c")
                serializer.attribute(null, "r", ref)
                if (!cellVal.formula.isNullOrBlank()) {
                    serializer.startTag(null, "f")
                    serializer.text(cellVal.formula)
                    serializer.endTag(null, "f")
                    if (cellVal.display.isNotEmpty()) {
                        serializer.startTag(null, "v")
                        serializer.text(cellVal.display)
                        serializer.endTag(null, "v")
                    }
                } else if (cellVal.isNumeric && cellVal.display.toDoubleOrNull() != null) {
                    serializer.startTag(null, "v")
                    serializer.text(cellVal.display)
                    serializer.endTag(null, "v")
                } else {
                    serializer.attribute(null, "t", "inlineStr")
                    serializer.startTag(null, "is")
                    serializer.startTag(null, "t")
                    if (cellVal.display.startsWith(" ") || cellVal.display.endsWith(" ")) {
                        serializer.attribute(null, "xml:space", "preserve")
                    }
                    serializer.text(cellVal.display)
                    serializer.endTag(null, "t")
                    serializer.endTag(null, "is")
                }
                serializer.endTag(null, "c")
            }
            serializer.endTag(null, "row")
        }

        serializer.endTag(null, "sheetData")
        serializer.endTag(null, "worksheet")
        serializer.endDocument()
        serializer.flush()
    }

    private fun parseSharedStrings(input: java.io.InputStream, out: MutableList<String>) {
        BufferedInputStream(input).use { stream ->
            val parser = DocumentSecurity.newSafeXmlPullParser()
            parser.setInput(stream, Charsets.UTF_8.name())
            var inSi = false
            var inT = false
            val buf = StringBuilder()

            var event = parser.eventType
            while (event != XmlPullParser.END_DOCUMENT) {
                when (event) {
                    XmlPullParser.START_TAG -> when (localName(parser.name)) {
                        "si" -> {
                            inSi = true
                            buf.setLength(0)
                        }
                        "t" -> if (inSi) inT = true
                    }
                    XmlPullParser.TEXT -> if (inSi && inT) {
                        buf.append(parser.text.orEmpty())
                    }
                    XmlPullParser.END_TAG -> when (localName(parser.name)) {
                        "t" -> inT = false
                        "si" -> {
                            inSi = false
                            out.add(buf.toString())
                        }
                    }
                }
                event = parser.next()
            }
        }
    }

    private fun parseWorkbookRels(input: java.io.InputStream, out: MutableMap<String, String>) {
        BufferedInputStream(input).use { stream ->
            val parser = DocumentSecurity.newSafeXmlPullParser()
            parser.setInput(stream, Charsets.UTF_8.name())
            var event = parser.eventType
            while (event != XmlPullParser.END_DOCUMENT) {
                if (event == XmlPullParser.START_TAG && localName(parser.name) == "Relationship") {
                    val id = parser.getAttributeValue(null, "Id")
                    val target = parser.getAttributeValue(null, "Target")
                    if (!id.isNullOrEmpty() && !target.isNullOrEmpty()) {
                        val normalized = target.trimStart('/').let {
                            if (it.startsWith("xl/")) it else "xl/$it"
                        }
                        if (DocumentSecurity.isSafeZipEntryName(normalized)) {
                            out[id] = normalized
                        }
                    }
                }
                event = parser.next()
            }
        }
    }

    private fun parseWorkbookSheets(
        input: java.io.InputStream,
        rels: Map<String, String>,
        out: MutableList<Pair<String, String>>,
    ) {
        BufferedInputStream(input).use { stream ->
            val parser = DocumentSecurity.newSafeXmlPullParser()
            parser.setInput(stream, Charsets.UTF_8.name())
            var event = parser.eventType
            while (event != XmlPullParser.END_DOCUMENT) {
                if (event == XmlPullParser.START_TAG && localName(parser.name) == "sheet") {
                    val name = parser.getAttributeValue(null, "name") ?: "Sheet${out.size + 1}"
                    val rId = parser.getAttributeValue(null, "r:id")
                        ?: parser.getAttributeValue(null, "id")
                    val path = rId?.let { rels[it] } ?: "xl/worksheets/sheet${out.size + 1}.xml"
                    if (DocumentSecurity.isSafeZipEntryName(path)) {
                        out.add(name to path)
                    }
                }
                event = parser.next()
            }
        }
    }

    private fun parseWorksheet(
        input: java.io.InputStream,
        sharedStrings: List<String>,
        outCells: LongSparseArray<XlsxCellValue>,
    ): Pair<Int, Int> {
        var maxRow = 0
        var maxCol = 0
        BufferedInputStream(input).use { stream ->
            val parser = DocumentSecurity.newSafeXmlPullParser()
            parser.setInput(stream, Charsets.UTF_8.name())

            var curRow = -1
            var curCol = -1
            var curType: String? = null
            var curValue = StringBuilder()
            var curFormula = StringBuilder()
            var inV = false
            var inT = false
            var inF = false

            var event = parser.eventType
            while (event != XmlPullParser.END_DOCUMENT) {
                when (event) {
                    XmlPullParser.START_TAG -> when (localName(parser.name)) {
                        "c" -> {
                            val ref = parser.getAttributeValue(null, "r").orEmpty()
                            val parsed = XlsxCoords.parseCellRef(ref)
                            curRow = parsed?.first ?: -1
                            curCol = parsed?.second ?: -1
                            curType = parser.getAttributeValue(null, "t")
                            curValue.setLength(0)
                            curFormula.setLength(0)
                        }
                        "v" -> inV = true
                        "t" -> inT = true
                        "f" -> inF = true
                    }
                    XmlPullParser.TEXT -> {
                        val txt = parser.text.orEmpty()
                        when {
                            inF -> curFormula.append(txt)
                            inV || inT -> curValue.append(txt)
                        }
                    }
                    XmlPullParser.END_TAG -> when (localName(parser.name)) {
                        "v" -> inV = false
                        "t" -> inT = false
                        "f" -> inF = false
                        "c" -> {
                            if (curRow >= 0 && curCol >= 0) {
                                val raw = curValue.toString()
                                val formula = curFormula.toString().takeIf { it.isNotEmpty() }
                                val display = when (curType) {
                                    "s" -> raw.toIntOrNull()?.let { sharedStrings.getOrNull(it) }.orEmpty()
                                    "b" -> if (raw == "1") "TRUE" else "FALSE"
                                    else -> raw
                                }
                                val isNum = (curType == null || curType == "n") && display.toDoubleOrNull() != null
                                if (display.isNotEmpty() || formula != null) {
                                    outCells.put(
                                        XlsxCoords.key(curRow, curCol),
                                        XlsxCellValue(
                                            display = if (display.isNotEmpty()) display else "=${formula.orEmpty()}",
                                            isNumeric = isNum,
                                            formula = formula,
                                        ),
                                    )
                                    if (curRow > maxRow) maxRow = curRow
                                    if (curCol > maxCol) maxCol = curCol
                                }
                            }
                            curRow = -1
                            curCol = -1
                        }
                    }
                }
                event = parser.next()
            }
        }
        return maxRow to maxCol
    }

    /**
     * Creates a realistic multi-sheet sample `.xlsx` workbook locally for instant testing
     * of virtualized grid scrolling, cell editing, Undo/Redo, and lossless saving.
     */
    suspend fun generateAndParseSampleXlsx(): Result<XlsxWorkbook> = withContext(Dispatchers.IO) {
        runCatching {
            val workingDir = File(context.cacheDir, WORKING_DIR_NAME).apply { mkdirs() }
            val sampleFile = File(workingDir, "docview_sample_budget.xlsx")

            ZipOutputStream(BufferedOutputStream(FileOutputStream(sampleFile))).use { zos ->
                writeTextEntry(
                    zos,
                    "[Content_Types].xml",
                    """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">
  <Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>
  <Default Extension="xml" ContentType="application/xml"/>
  <Override PartName="/xl/workbook.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml"/>
  <Override PartName="/xl/worksheets/sheet1.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml"/>
  <Override PartName="/xl/worksheets/sheet2.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml"/>
</Types>""".trimIndent(),
                )
                writeTextEntry(
                    zos,
                    "_rels/.rels",
                    """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
  <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="xl/workbook.xml"/>
</Relationships>""".trimIndent(),
                )
                writeTextEntry(
                    zos,
                    "xl/workbook.xml",
                    """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships">
  <sheets>
    <sheet name="Budget 2026" sheetId="1" r:id="rId1"/>
    <sheet name="Roadmap" sheetId="2" r:id="rId2"/>
  </sheets>
</workbook>""".trimIndent(),
                )
                writeTextEntry(
                    zos,
                    "xl/_rels/workbook.xml.rels",
                    """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
  <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet" Target="worksheets/sheet1.xml"/>
  <Relationship Id="rId2" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet" Target="worksheets/sheet2.xml"/>
</Relationships>""".trimIndent(),
                )
                writeTextEntry(
                    zos,
                    "xl/worksheets/sheet1.xml",
                    """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
  <sheetData>
    <row r="1">
      <c r="A1" t="inlineStr"><is><t>Category</t></is></c>
      <c r="B1" t="inlineStr"><is><t>Q1 Plan</t></is></c>
      <c r="C1" t="inlineStr"><is><t>Q2 Plan</t></is></c>
      <c r="D1" t="inlineStr"><is><t>Actual</t></is></c>
      <c r="E1" t="inlineStr"><is><t>Status</t></is></c>
    </row>
    <row r="2">
      <c r="A2" t="inlineStr"><is><t>Housing</t></is></c>
      <c r="B2"><v>1200</v></c><c r="C2"><v>1200</v></c><c r="D2"><v>1180</v></c>
      <c r="E2" t="inlineStr"><is><t>On Track</t></is></c>
    </row>
    <row r="3">
      <c r="A3" t="inlineStr"><is><t>Groceries</t></is></c>
      <c r="B3"><v>420</v></c><c r="C3"><v>450</v></c><c r="D3"><v>410</v></c>
      <c r="E3" t="inlineStr"><is><t>Saved $10</t></is></c>
    </row>
    <row r="4">
      <c r="A4" t="inlineStr"><is><t>Books &amp; Study</t></is></c>
      <c r="B4"><v>95</v></c><c r="C4"><v>120</v></c><c r="D4"><v>90</v></c>
      <c r="E4" t="inlineStr"><is><t>On Track</t></is></c>
    </row>
    <row r="5">
      <c r="A5" t="inlineStr"><is><t>Transport</t></is></c>
      <c r="B5"><v>180</v></c><c r="C5"><v>180</v></c><c r="D5"><v>165</v></c>
      <c r="E5" t="inlineStr"><is><t>Under</t></is></c>
    </row>
    <row r="6">
      <c r="A6" t="inlineStr"><is><t>Utilities</t></is></c>
      <c r="B6"><v>140</v></c><c r="C6"><v>135</v></c><c r="D6"><v>138</v></c>
      <c r="E6" t="inlineStr"><is><t>On Track</t></is></c>
    </row>
    <row r="8">
      <c r="A8" t="inlineStr"><is><t>Total</t></is></c>
      <c r="B8"><f>SUM(B2:B6)</f><v>2035</v></c>
      <c r="C8"><f>SUM(C2:C6)</f><v>2085</v></c>
      <c r="D8"><f>SUM(D2:D6)</f><v>1983</v></c>
      <c r="E8" t="inlineStr"><is><t>Tap Edit to modify</t></is></c>
    </row>
  </sheetData>
</worksheet>""".trimIndent(),
                )
                writeTextEntry(
                    zos,
                    "xl/worksheets/sheet2.xml",
                    """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
  <sheetData>
    <row r="1">
      <c r="A1" t="inlineStr"><is><t>Module</t></is></c>
      <c r="B1" t="inlineStr"><is><t>Engine</t></is></c>
      <c r="C1" t="inlineStr"><is><t>State</t></is></c>
    </row>
    <row r="2">
      <c r="A2" t="inlineStr"><is><t>PDF</t></is></c>
      <c r="B2" t="inlineStr"><is><t>PdfRenderer + ±1 buffer</t></is></c>
      <c r="C2" t="inlineStr"><is><t>Ready</t></is></c>
    </row>
    <row r="3">
      <c r="A3" t="inlineStr"><is><t>DOCX</t></is></c>
      <c r="B3" t="inlineStr"><is><t>XmlPullParser + StaticLayout</t></is></c>
      <c r="C3" t="inlineStr"><is><t>Ready</t></is></c>
    </row>
    <row r="4">
      <c r="A4" t="inlineStr"><is><t>XLSX</t></is></c>
      <c r="B4" t="inlineStr"><is><t>LongSparseArray + Canvas Grid</t></is></c>
      <c r="C4" t="inlineStr"><is><t>Ready</t></is></c>
    </row>
  </sheetData>
</worksheet>""".trimIndent(),
                )
            }
            parseLocalFile(sampleFile, "2026_Budget_Model.xlsx")
        }
    }

    private fun writeTextEntry(zos: ZipOutputStream, name: String, content: String) {
        zos.putNextEntry(ZipEntry(name))
        zos.write(content.toByteArray(Charsets.UTF_8))
        zos.closeEntry()
    }

    private fun localName(raw: String?): String {
        if (raw == null) return ""
        val idx = raw.indexOf(':')
        return if (idx >= 0) raw.substring(idx + 1) else raw
    }

    private fun resolveDisplayName(uri: Uri): String? = try {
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

    companion object {
        private const val WORKING_DIR_NAME = "xlsx_working"
    }
}
