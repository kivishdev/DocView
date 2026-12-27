package com.example.engine.ooxml

import com.example.security.DocumentSecurity
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlSerializer
import java.io.StringReader

/**
 * Streaming subtree capture & replay utilities using [XmlPullParser] and [XmlSerializer].
 *
 * Ensures zero DOM allocation (`DocumentBuilderFactory` never used) while preserving any
 * unsupported OOXML tag (SmartArt, OMML math, tracked changes, `w:drawing`, `w:sdt`, `w:sectPr`)
 * verbatim byte-for-symbol including namespaces, prefixes, and attributes.
 */
object RawXmlCapture {

    /**
     * Reads the current [XmlPullParser.START_TAG] element and all of its descendants into an
     * XML fragment string. On return, [parser] is positioned at the matching [XmlPullParser.END_TAG].
     */
    fun captureCurrentSubtree(parser: XmlPullParser): String {
        require(parser.eventType == XmlPullParser.START_TAG) {
            "captureCurrentSubtree must be called at START_TAG"
        }

        val sb = StringBuilder(256)
        var depth = 0
        var openTagPending = false

        while (true) {
            when (parser.eventType) {
                XmlPullParser.START_TAG -> {
                    if (openTagPending) {
                        sb.append('>')
                        openTagPending = false
                    }
                    sb.append('<').append(parser.name)
                    for (i in 0 until parser.attributeCount) {
                        sb.append(' ')
                        val attrPrefix = parser.getAttributePrefix(i)
                        val attrName = parser.getAttributeName(i)
                        if (!attrPrefix.isNullOrEmpty() && !attrName.startsWith("$attrPrefix:")) {
                            sb.append(attrPrefix).append(':').append(attrName)
                        } else {
                            sb.append(attrName)
                        }
                        sb.append("=\"").append(escapeXmlAttr(parser.getAttributeValue(i))).append('"')
                    }
                    openTagPending = true
                    depth++
                }
                XmlPullParser.TEXT -> {
                    if (openTagPending) {
                        sb.append('>')
                        openTagPending = false
                    }
                    sb.append(escapeXmlText(parser.text.orEmpty()))
                }
                XmlPullParser.END_TAG -> {
                    depth--
                    if (openTagPending) {
                        sb.append("/>")
                        openTagPending = false
                    } else {
                        sb.append("</").append(parser.name).append('>')
                    }
                    if (depth == 0) {
                        return sb.toString()
                    }
                }
                XmlPullParser.END_DOCUMENT -> {
                    if (openTagPending) sb.append('>')
                    return sb.toString()
                }
            }
            parser.next()
        }
    }

    /**
     * Replays a captured XML fragment straight into an active [XmlSerializer] using a
     * non-namespace-aware streaming [XmlPullParser], preserving exact prefixes and attributes.
     */
    fun writeRawFragment(serializer: XmlSerializer, rawXml: String) {
        if (rawXml.isBlank()) return
        val parser = DocumentSecurity.newSafeXmlPullParser()
        parser.setInput(StringReader(rawXml))

        var event = parser.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            when (event) {
                XmlPullParser.START_TAG -> {
                    serializer.startTag(null, parser.name)
                    for (i in 0 until parser.attributeCount) {
                        serializer.attribute(null, parser.getAttributeName(i), parser.getAttributeValue(i))
                    }
                }
                XmlPullParser.TEXT -> {
                    val text = parser.text
                    if (!text.isNullOrEmpty()) {
                        serializer.text(text)
                    }
                }
                XmlPullParser.END_TAG -> {
                    serializer.endTag(null, parser.name)
                }
            }
            event = parser.next()
        }
    }

    fun escapeXmlText(input: String): String {
        val sb = StringBuilder(input.length)
        for (ch in input) {
            when (ch) {
                '&' -> sb.append("&amp;")
                '<' -> sb.append("&lt;")
                '>' -> sb.append("&gt;")
                else -> sb.append(ch)
            }
        }
        return sb.toString()
    }

    fun escapeXmlAttr(input: String): String {
        val sb = StringBuilder(input.length)
        for (ch in input) {
            when (ch) {
                '&' -> sb.append("&amp;")
                '<' -> sb.append("&lt;")
                '>' -> sb.append("&gt;")
                '"' -> sb.append("&quot;")
                '\'' -> sb.append("&apos;")
                else -> sb.append(ch)
            }
        }
        return sb.toString()
    }

    /**
     * Reads all attributes of the current START_TAG into a preserved insertion-ordered map.
     */
    fun readAttributes(parser: XmlPullParser): Map<String, String> {
        if (parser.attributeCount == 0) return emptyMap()
        val map = LinkedHashMap<String, String>(parser.attributeCount)
        for (i in 0 until parser.attributeCount) {
            val name = parser.getAttributeName(i)
            map[name] = parser.getAttributeValue(i)
        }
        return map
    }
}
