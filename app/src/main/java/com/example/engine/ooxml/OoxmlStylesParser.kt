package com.example.engine.ooxml

import android.util.Xml
import com.example.security.DocumentSecurity
import org.xmlpull.v1.XmlPullParser
import java.io.BufferedInputStream
import java.io.InputStream

/**
 * Streaming [XmlPullParser] readers for `word/_rels/document.xml.rels` and `word/styles.xml`.
 * Never uses DOM APIs.
 */
object OoxmlStylesParser {

    fun parseRelationships(input: InputStream): Map<String, OoxmlRelationship> {
        val map = LinkedHashMap<String, OoxmlRelationship>()
        BufferedInputStream(input).use { stream ->
            val parser = DocumentSecurity.newSafeXmlPullParser()
            parser.setInput(stream, Charsets.UTF_8.name())

            var event = parser.eventType
            while (event != XmlPullParser.END_DOCUMENT) {
                if (event == XmlPullParser.START_TAG && localName(parser.name) == "Relationship") {
                    val id = parser.getAttributeValue(null, "Id")
                    val type = parser.getAttributeValue(null, "Type").orEmpty()
                    val target = parser.getAttributeValue(null, "Target").orEmpty()
                    val mode = parser.getAttributeValue(null, "TargetMode")
                    if (!id.isNullOrEmpty()) {
                        map[id] = OoxmlRelationship(
                            id = id,
                            type = type,
                            target = target,
                            targetMode = mode,
                        )
                    }
                }
                event = parser.next()
            }
        }
        return map
    }

    fun parseStyles(input: InputStream): StyleRegistry {
        var defaultPPr = ParagraphStyle()
        var defaultRPr = RunStyle()
        val definitions = LinkedHashMap<String, StyleDefinition>()

        BufferedInputStream(input).use { stream ->
            val parser = DocumentSecurity.newSafeXmlPullParser()
            parser.setInput(stream, Charsets.UTF_8.name())

            var event = parser.eventType
            while (event != XmlPullParser.END_DOCUMENT) {
                if (event == XmlPullParser.START_TAG) {
                    when (localName(parser.name)) {
                        "docDefaults" -> {
                            val (pStyle, rStyle) = parseDocDefaults(parser)
                            defaultPPr = pStyle
                            defaultRPr = rStyle
                        }
                        "style" -> {
                            val def = parseStyleElement(parser)
                            if (def != null) {
                                definitions[def.styleId] = def
                            }
                        }
                    }
                }
                event = parser.next()
            }
        }

        return StyleRegistry(
            docDefaultParagraphStyle = defaultPPr,
            docDefaultRunStyle = defaultRPr,
            definitions = definitions,
        )
    }

    private fun parseDocDefaults(parser: XmlPullParser): Pair<ParagraphStyle, RunStyle> {
        var pStyle = ParagraphStyle()
        var rStyle = RunStyle()
        val startDepth = parser.depth
        var event = parser.next()
        while (event != XmlPullParser.END_DOCUMENT && !(event == XmlPullParser.END_TAG && parser.depth == startDepth)) {
            if (event == XmlPullParser.START_TAG) {
                when (localName(parser.name)) {
                    "pPr" -> pStyle = parseParagraphProperties(parser).first
                    "rPr" -> rStyle = parseRunProperties(parser).first
                }
            }
            event = parser.next()
        }
        return pStyle to rStyle
    }

    private fun parseStyleElement(parser: XmlPullParser): StyleDefinition? {
        val styleId = parser.getAttributeValue(null, "w:styleId")
            ?: parser.getAttributeValue(null, "styleId")
            ?: return null
        val type = parser.getAttributeValue(null, "w:type")
            ?: parser.getAttributeValue(null, "type")
            ?: "paragraph"
        val isDefaultAttr = parser.getAttributeValue(null, "w:default")
            ?: parser.getAttributeValue(null, "default")
        val isDefault = isDefaultAttr == "1" || isDefaultAttr.equals("true", ignoreCase = true)

        var name: String? = null
        var basedOn: String? = null
        var pStyle = ParagraphStyle()
        var rStyle = RunStyle()

        val startDepth = parser.depth
        var event = parser.next()
        while (event != XmlPullParser.END_DOCUMENT && !(event == XmlPullParser.END_TAG && parser.depth == startDepth)) {
            if (event == XmlPullParser.START_TAG) {
                when (localName(parser.name)) {
                    "name" -> name = attrVal(parser)
                    "basedOn" -> basedOn = attrVal(parser)
                    "pPr" -> pStyle = parseParagraphProperties(parser).first
                    "rPr" -> rStyle = parseRunProperties(parser).first
                }
            }
            event = parser.next()
        }

        return StyleDefinition(
            styleId = styleId,
            type = type,
            name = name,
            basedOn = basedOn,
            isDefault = isDefault,
            paragraphStyle = pStyle,
            runStyle = rStyle,
        )
    }

    /**
     * Parses a `<w:pPr>` element into `(ParagraphStyle, rawXml)`.
     */
    fun parseParagraphProperties(parser: XmlPullParser): Pair<ParagraphStyle, String> {
        val raw = RawXmlCapture.captureCurrentSubtree(parser)
        val inner = DocumentSecurity.newSafeXmlPullParser().apply {
            setInput(raw.reader())
        }

        var styleId: String? = null
        var alignment: TextAlignment? = null
        var spaceBeforePt: Float? = null
        var spaceAfterPt: Float? = null
        var lineSpacing: Float? = null
        var indentLeftPt: Float? = null
        var indentRightPt: Float? = null
        var firstLineIndentPt: Float? = null
        var listNumId: String? = null
        var listLevel: Int? = null
        var keepNext: Boolean? = null
        var defaultRun = RunStyle()

        var event = inner.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            if (event == XmlPullParser.START_TAG) {
                when (localName(inner.name)) {
                    "pStyle" -> styleId = attrVal(inner)
                    "jc" -> alignment = when (attrVal(inner)?.lowercase()) {
                        "center" -> TextAlignment.CENTER
                        "right", "end" -> TextAlignment.END
                        "both", "distribute" -> TextAlignment.JUSTIFY
                        else -> TextAlignment.START
                    }
                    "spacing" -> {
                        spaceBeforePt = twipsToPt(attr(inner, "w:before", "before"))
                        spaceAfterPt = twipsToPt(attr(inner, "w:after", "after"))
                        val lineAttr = attr(inner, "w:line", "line")?.toFloatOrNull()
                        val lineRule = attr(inner, "w:lineRule", "lineRule")
                        if (lineAttr != null && (lineRule == null || lineRule == "auto")) {
                            lineSpacing = lineAttr / 240f
                        }
                    }
                    "ind" -> {
                        indentLeftPt = twipsToPt(attr(inner, "w:left", "left") ?: attr(inner, "w:start", "start"))
                        indentRightPt = twipsToPt(attr(inner, "w:right", "right") ?: attr(inner, "w:end", "end"))
                        firstLineIndentPt = twipsToPt(attr(inner, "w:firstLine", "firstLine"))
                            ?: twipsToPt(attr(inner, "w:hanging", "hanging"))?.let { -it }
                    }
                    "numId" -> listNumId = attrVal(inner)
                    "ilvl" -> listLevel = attrVal(inner)?.toIntOrNull()
                    "keepNext" -> keepNext = attrBool(inner)
                    "rPr" -> defaultRun = parseRunProperties(inner).first
                }
            }
            event = inner.next()
        }

        val style = ParagraphStyle(
            styleId = styleId,
            alignment = alignment,
            spaceBeforePt = spaceBeforePt,
            spaceAfterPt = spaceAfterPt,
            lineSpacingMultiple = lineSpacing,
            indentLeftPt = indentLeftPt,
            indentRightPt = indentRightPt,
            firstLineIndentPt = firstLineIndentPt,
            listNumId = listNumId,
            listLevel = listLevel,
            keepNext = keepNext,
            defaultRunStyle = defaultRun,
        )
        return style to raw
    }

    /**
     * Parses a `<w:rPr>` element into `(RunStyle, runStyleId, rawXml)`.
     */
    fun parseRunProperties(parser: XmlPullParser): Triple<RunStyle, String?, String> {
        val raw = RawXmlCapture.captureCurrentSubtree(parser)
        val inner = DocumentSecurity.newSafeXmlPullParser().apply {
            setInput(raw.reader())
        }

        var rStyleId: String? = null
        var fontFamily: String? = null
        var fontSizePt: Float? = null
        var bold: Boolean? = null
        var italic: Boolean? = null
        var underline: Boolean? = null
        var strike: Boolean? = null
        var colorHex: String? = null
        var highlight: String? = null
        var superscript: Boolean? = null
        var subscript: Boolean? = null

        var event = inner.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            if (event == XmlPullParser.START_TAG) {
                when (localName(inner.name)) {
                    "rStyle" -> rStyleId = attrVal(inner)
                    "rFonts" -> {
                        fontFamily = attr(inner, "w:ascii", "ascii")
                            ?: attr(inner, "w:hAnsi", "hAnsi")
                            ?: attr(inner, "w:cs", "cs")
                    }
                    "sz", "szCs" -> {
                        if (fontSizePt == null) {
                            fontSizePt = halfPointsToPt(attrVal(inner))
                        }
                    }
                    "b" -> bold = attrBool(inner)
                    "i" -> italic = attrBool(inner)
                    "u" -> {
                        val uVal = attrVal(inner)
                        underline = uVal != "none" && uVal != "false" && uVal != "0"
                    }
                    "strike" -> strike = attrBool(inner)
                    "color" -> {
                        val c = attrVal(inner)
                        if (c != null && !c.equals("auto", ignoreCase = true)) {
                            colorHex = c.uppercase()
                        }
                    }
                    "highlight" -> highlight = attrVal(inner)
                    "vertAlign" -> when (attrVal(inner)) {
                        "superscript" -> superscript = true
                        "subscript" -> subscript = true
                    }
                }
            }
            event = inner.next()
        }

        val runStyle = RunStyle(
            fontFamily = fontFamily,
            fontSizePt = fontSizePt,
            bold = bold,
            italic = italic,
            underline = underline,
            strikethrough = strike,
            colorHex = colorHex,
            highlight = highlight,
            superscript = superscript,
            subscript = subscript,
        )
        return Triple(runStyle, rStyleId, raw)
    }

    internal fun localName(qualified: String?): String {
        if (qualified == null) return ""
        val idx = qualified.indexOf(':')
        return if (idx >= 0) qualified.substring(idx + 1) else qualified
    }

    internal fun attrVal(parser: XmlPullParser): String? = attr(parser, "w:val", "val")

    internal fun attr(parser: XmlPullParser, prefixed: String, bare: String): String? =
        parser.getAttributeValue(null, prefixed) ?: parser.getAttributeValue(null, bare)

    private fun attrBool(parser: XmlPullParser): Boolean {
        val v = attrVal(parser) ?: return true
        return !(v == "0" || v.equals("false", ignoreCase = true) || v == "none")
    }
}
