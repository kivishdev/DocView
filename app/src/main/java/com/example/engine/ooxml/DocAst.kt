package com.example.engine.ooxml

import java.io.File

/**
 * Horizontal paragraph alignment mapped from `w:jc/@w:val`.
 */
enum class TextAlignment {
    START,
    CENTER,
    END,
    JUSTIFY,
}

/**
 * Resolved character-level formatting properties (cascaded from defaults -> style -> run).
 * Font sizes are stored in physical typographical points (`1 pt = 1/72 inch`).
 */
data class RunStyle(
    val fontFamily: String? = null,
    val fontSizePt: Float? = null,
    val bold: Boolean? = null,
    val italic: Boolean? = null,
    val underline: Boolean? = null,
    val strikethrough: Boolean? = null,
    val colorHex: String? = null,
    val highlight: String? = null,
    val superscript: Boolean? = null,
    val subscript: Boolean? = null,
    /** Raw `w:rPr` child tags not explicitly modeled, preserved for lossless re-serialization. */
    val preservedRPrXml: List<String> = emptyList(),
) {
    fun mergeOver(base: RunStyle): RunStyle = RunStyle(
        fontFamily = fontFamily ?: base.fontFamily,
        fontSizePt = fontSizePt ?: base.fontSizePt,
        bold = bold ?: base.bold,
        italic = italic ?: base.italic,
        underline = underline ?: base.underline,
        strikethrough = strikethrough ?: base.strikethrough,
        colorHex = colorHex ?: base.colorHex,
        highlight = highlight ?: base.highlight,
        superscript = superscript ?: base.superscript,
        subscript = subscript ?: base.subscript,
        preservedRPrXml = if (preservedRPrXml.isEmpty()) base.preservedRPrXml else preservedRPrXml,
    )
}

/**
 * Resolved paragraph-level formatting properties in physical points (`1 pt = 1/72 inch`).
 */
data class ParagraphStyle(
    val styleId: String? = null,
    val styleName: String? = null,
    val alignment: TextAlignment? = null,
    val spaceBeforePt: Float? = null,
    val spaceAfterPt: Float? = null,
    val lineSpacingMultiple: Float? = null,
    val indentLeftPt: Float? = null,
    val indentRightPt: Float? = null,
    val firstLineIndentPt: Float? = null,
    val listNumId: String? = null,
    val listLevel: Int? = null,
    val keepNext: Boolean? = null,
    val defaultRunStyle: RunStyle = RunStyle(),
    /** Raw `w:pPr` child tags not explicitly modeled, preserved verbatim for lossless save. */
    val preservedPPrXml: List<String> = emptyList(),
) {
    fun mergeOver(base: ParagraphStyle): ParagraphStyle = ParagraphStyle(
        styleId = styleId ?: base.styleId,
        styleName = styleName ?: base.styleName,
        alignment = alignment ?: base.alignment,
        spaceBeforePt = spaceBeforePt ?: base.spaceBeforePt,
        spaceAfterPt = spaceAfterPt ?: base.spaceAfterPt,
        lineSpacingMultiple = lineSpacingMultiple ?: base.lineSpacingMultiple,
        indentLeftPt = indentLeftPt ?: base.indentLeftPt,
        indentRightPt = indentRightPt ?: base.indentRightPt,
        firstLineIndentPt = firstLineIndentPt ?: base.firstLineIndentPt,
        listNumId = listNumId ?: base.listNumId,
        listLevel = listLevel ?: base.listLevel,
        keepNext = keepNext ?: base.keepNext,
        defaultRunStyle = defaultRunStyle.mergeOver(base.defaultRunStyle),
        preservedPPrXml = if (preservedPPrXml.isEmpty()) base.preservedPPrXml else preservedPPrXml,
    )
}

/**
 * Border definition parsed from `w:tcBorders` / `w:tblBorders`.
 */
data class BorderSpec(
    val style: String = "single",
    val widthPt: Float = 0.5f,
    val colorHex: String? = null,
)

/**
 * Inline nodes inside a [DocNode.Paragraph].
 */
sealed interface InlineNode {
    val id: String

    data class TextRun(
        override val id: String,
        val text: String,
        val style: RunStyle = RunStyle(),
        val preserveSpace: Boolean = false,
        val rawPropertiesXml: String? = null,
    ) : InlineNode

    data class LineBreak(
        override val id: String,
        val isPageBreak: Boolean = false,
        val style: RunStyle = RunStyle(),
    ) : InlineNode

    data class Tab(
        override val id: String,
        val style: RunStyle = RunStyle(),
    ) : InlineNode

    data class HyperlinkRun(
        override val id: String,
        val relationshipId: String?,
        val anchor: String?,
        val targetUrl: String?,
        val children: List<InlineNode>,
        val attributes: Map<String, String> = emptyMap(),
    ) : InlineNode

    data class ImageRun(
        override val id: String,
        val relationshipId: String,
        val targetPath: String?,
        val widthPt: Float,
        val heightPt: Float,
        val description: String? = null,
        /** Exact original `w:drawing` / `w:pict` XML preserved for lossless write-back. */
        val rawXml: String,
    ) : InlineNode

    /** Any unsupported inline XML element (`m:oMath`, `w:ins`, `w:del`, bookmarks, fields, etc.). */
    data class RawInlineXml(
        override val id: String,
        val qualifiedName: String,
        val rawXml: String,
    ) : InlineNode
}

/**
 * Table geometry and styling container.
 */
data class TableCell(
    val id: String,
    val gridSpan: Int = 1,
    val widthPt: Float? = null,
    val verticalMerge: String? = null,
    val shadingColorHex: String? = null,
    val content: List<DocNode>,
    val rawTcPrXml: String? = null,
)

data class TableRow(
    val id: String,
    val cells: List<TableCell>,
    val rawTrPrXml: String? = null,
)

data class TableProperties(
    val gridColumnWidthsPt: List<Float> = emptyList(),
    val widthPt: Float? = null,
    val rawTblPrXml: String? = null,
)

/**
 * Canonical block-level AST nodes (Single Source of Truth for layout, editing, and serialization).
 */
sealed interface DocNode {
    val id: String

    data class Paragraph(
        override val id: String,
        val style: ParagraphStyle = ParagraphStyle(),
        val inlines: List<InlineNode> = emptyList(),
        val attributes: Map<String, String> = emptyMap(),
        val rawPPrXml: String? = null,
        val isDirty: Boolean = false,
    ) : DocNode {
        val plainText: String
            get() = buildString {
                for (node in inlines) {
                    when (node) {
                        is InlineNode.TextRun -> append(node.text)
                        is InlineNode.LineBreak -> append(if (node.isPageBreak) "\n[Page Break]\n" else "\n")
                        is InlineNode.Tab -> append('\t')
                        is InlineNode.HyperlinkRun -> node.children.forEach { child ->
                            if (child is InlineNode.TextRun) append(child.text)
                        }
                        is InlineNode.ImageRun -> append("[Image]")
                        is InlineNode.RawInlineXml -> Unit
                    }
                }
            }
    }

    data class Table(
        override val id: String,
        val properties: TableProperties = TableProperties(),
        val rows: List<TableRow> = emptyList(),
    ) : DocNode

    /**
     * Lossless opaque node capturing any unsupported XML block (SmartArt, OMML equations,
     * content controls `w:sdt`, tracked changes, custom extensions, `w:sectPr`, etc.).
     */
    data class RawXmlNode(
        override val id: String,
        val qualifiedName: String,
        val rawXml: String,
    ) : DocNode
}

/**
 * Entry parsed from `word/_rels/document.xml.rels`.
 */
data class OoxmlRelationship(
    val id: String,
    val type: String,
    val target: String,
    val targetMode: String? = null,
) {
    val isExternal: Boolean get() = targetMode.equals("External", ignoreCase = true)
    val isImage: Boolean get() = type.endsWith("/image")
    val isHyperlink: Boolean get() = type.endsWith("/hyperlink")
}

/**
 * Style entry parsed from `word/styles.xml`.
 */
data class StyleDefinition(
    val styleId: String,
    val type: String,
    val name: String? = null,
    val basedOn: String? = null,
    val isDefault: Boolean = false,
    val paragraphStyle: ParagraphStyle = ParagraphStyle(),
    val runStyle: RunStyle = RunStyle(),
)

/**
 * Registry supporting cascading `docDefaults -> basedOn chain -> direct formatting` resolution.
 */
class StyleRegistry(
    val docDefaultParagraphStyle: ParagraphStyle = ParagraphStyle(),
    val docDefaultRunStyle: RunStyle = RunStyle(),
    private val definitions: Map<String, StyleDefinition> = emptyMap(),
) {
    val defaultParagraphStyleId: String? = definitions.values
        .firstOrNull { it.type == "paragraph" && it.isDefault }?.styleId

    fun definitionCount(): Int = definitions.size

    fun resolveParagraphStyle(styleId: String?, directStyle: ParagraphStyle): ParagraphStyle {
        val targetId = styleId ?: defaultParagraphStyleId
        val inherited = if (targetId != null) resolveStyleChain(targetId, mutableSetOf()) else null
        val base = inherited?.mergeOver(docDefaultParagraphStyle) ?: docDefaultParagraphStyle
        return directStyle.mergeOver(base)
    }

    fun resolveRunStyle(
        paragraphStyle: ParagraphStyle,
        runStyleId: String?,
        directRunStyle: RunStyle,
    ): RunStyle {
        val fromParagraph = paragraphStyle.defaultRunStyle.mergeOver(docDefaultRunStyle)
        val fromRunStyle = if (runStyleId != null) {
            resolveRunStyleChain(runStyleId, mutableSetOf())?.mergeOver(fromParagraph) ?: fromParagraph
        } else {
            fromParagraph
        }
        return directRunStyle.mergeOver(fromRunStyle)
    }

    private fun resolveStyleChain(id: String, visited: MutableSet<String>): ParagraphStyle? {
        if (!visited.add(id)) return null // Guard against cyclic w:basedOn references
        val def = definitions[id] ?: return null
        val parent = def.basedOn?.let { resolveStyleChain(it, visited) }
        val local = def.paragraphStyle.copy(
            styleId = def.styleId,
            styleName = def.name,
            defaultRunStyle = def.runStyle,
        )
        return if (parent != null) local.mergeOver(parent) else local
    }

    private fun resolveRunStyleChain(id: String, visited: MutableSet<String>): RunStyle? {
        if (!visited.add(id)) return null
        val def = definitions[id] ?: return null
        val parent = def.basedOn?.let { resolveRunStyleChain(it, visited) }
        return if (parent != null) def.runStyle.mergeOver(parent) else def.runStyle
    }
}

/**
 * Root namespace declarations & attributes on `<w:document ...>` preserved for exact round-trips.
 */
data class DocumentEnvelope(
    val rootTagName: String = "w:document",
    val rootAttributes: Map<String, String> = defaultNamespaces(),
    val bodyAttributes: Map<String, String> = emptyMap(),
) {
    companion object {
        fun defaultNamespaces(): Map<String, String> = linkedMapOf(
            "xmlns:w" to "http://schemas.openxmlformats.org/wordprocessingml/2006/main",
            "xmlns:r" to "http://schemas.openxmlformats.org/officeDocument/2006/relationships",
            "xmlns:wp" to "http://schemas.openxmlformats.org/drawingml/2006/wordprocessingDrawing",
            "xmlns:a" to "http://schemas.openxmlformats.org/drawingml/2006/main",
            "xmlns:pic" to "http://schemas.openxmlformats.org/drawingml/2006/picture",
        )
    }
}

/**
 * Parsed immutable canonical AST representation of a `.docx` document.
 */
data class DocDocument(
    val displayName: String,
    val workingFile: File,
    val fileSizeBytes: Long,
    val envelope: DocumentEnvelope,
    val styles: StyleRegistry,
    val relationships: Map<String, OoxmlRelationship>,
    val body: List<DocNode>,
    val zipEntryNames: List<String>,
) {
    val paragraphCount: Int
        get() = body.count { it is DocNode.Paragraph }

    val tableCount: Int
        get() = body.count { it is DocNode.Table }

    val rawNodeCount: Int
        get() = body.count { it is DocNode.RawXmlNode }

    val mediaEntryCount: Int
        get() = zipEntryNames.count { it.startsWith("word/media/") }

    /**
     * Immutably updates the text of a single [DocNode.Paragraph] by ID, marking it dirty.
     */
    fun updateParagraphText(paragraphId: String, newText: String): DocDocument {
        val nextBody = body.map { node ->
            if (node is DocNode.Paragraph && node.id == paragraphId) {
                val baseRunStyle = node.inlines.filterIsInstance<InlineNode.TextRun>()
                    .firstOrNull()?.style ?: node.style.defaultRunStyle
                val baseRawRPr = node.inlines.filterIsInstance<InlineNode.TextRun>()
                    .firstOrNull()?.rawPropertiesXml
                val needsPreserve = newText.startsWith(" ") || newText.endsWith(" ") || newText.contains("  ")
                node.copy(
                    inlines = listOf(
                        InlineNode.TextRun(
                            id = "${node.id}_r0",
                            text = newText,
                            style = baseRunStyle,
                            preserveSpace = needsPreserve,
                            rawPropertiesXml = baseRawRPr,
                        )
                    ),
                    isDirty = true,
                )
            } else {
                node
            }
        }
        return copy(body = nextBody)
    }
}

/** Helper conversion from OOXML twips (1/20 pt) to physical points. */
internal fun twipsToPt(value: String?): Float? = value?.toFloatOrNull()?.div(20f)

/** Helper conversion from OOXML half-points (`w:sz/@w:val`) to physical points. */
internal fun halfPointsToPt(value: String?): Float? = value?.toFloatOrNull()?.div(2f)

/** Helper conversion from EMU (English Metric Units) to physical points (1 pt = 12700 EMU). */
internal fun emuToPt(value: String?): Float? = value?.toDoubleOrNull()?.div(12700.0)?.toFloat()
