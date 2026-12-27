package com.example.engine.layout

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.os.Build
import android.text.BoringLayout
import android.text.Layout
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.StaticLayout
import android.text.TextPaint
import android.text.style.AbsoluteSizeSpan
import android.text.style.BackgroundColorSpan
import android.text.style.ForegroundColorSpan
import android.text.style.MetricAffectingSpan
import android.text.style.StrikethroughSpan
import android.text.style.SubscriptSpan
import android.text.style.SuperscriptSpan
import android.text.style.UnderlineSpan
import com.example.security.DocumentSecurity
import com.example.engine.ooxml.DocDocument
import com.example.engine.ooxml.DocNode
import com.example.engine.ooxml.InlineNode
import com.example.engine.ooxml.OoxmlStylesParser
import com.example.engine.ooxml.RunStyle
import com.example.engine.ooxml.TextAlignment
import com.example.engine.ooxml.twipsToPt
import org.xmlpull.v1.XmlPullParser
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Converts OOXML [DocNode.Paragraph] inline runs into an Android [SpannableStringBuilder]
 * using metric-compatible typefaces from [FontSubstitutionTable].
 */
class TextSpanBuilder(
    private val fonts: FontSubstitutionTable,
) {
    data class BuiltParagraph(
        val text: CharSequence,
        val paint: TextPaint,
        val alignment: Layout.Alignment,
    )

    fun buildParagraphSpans(paragraph: DocNode.Paragraph): BuiltParagraph {
        val sb = SpannableStringBuilder()
        val baseRun = paragraph.style.defaultRunStyle
        val baseSizePt = (baseRun.fontSizePt ?: 11f).coerceIn(6f, 96f)
        val baseFont = fonts.resolve(
            requestedFamily = baseRun.fontFamily,
            bold = baseRun.bold == true,
            italic = baseRun.italic == true,
        )

        val paint = TextPaint().apply {
            isAntiAlias = true
            isSubpixelText = true
            textSize = baseSizePt
            typeface = baseFont.typeface
            color = TableLayoutEngine.parseColorHex(baseRun.colorHex) ?: Color.parseColor("#1A1D21")
        }

        // Prefix bullet marker if paragraph belongs to a list
        if (paragraph.style.listNumId != null) {
            sb.append("•  ")
        }

        for (inline in paragraph.inlines) {
            appendInline(sb, inline, baseRun, baseSizePt)
        }

        // Empty paragraphs still occupy one line height for faithful spacing
        if (sb.isEmpty()) {
            sb.append(" ")
        }

        val alignment = when (paragraph.style.alignment) {
            TextAlignment.CENTER -> Layout.Alignment.ALIGN_CENTER
            TextAlignment.END -> Layout.Alignment.ALIGN_OPPOSITE
            else -> Layout.Alignment.ALIGN_NORMAL
        }

        return BuiltParagraph(sb, paint, alignment)
    }

    private fun appendInline(
        sb: SpannableStringBuilder,
        inline: InlineNode,
        baseRun: RunStyle,
        baseSizePt: Float,
    ) {
        when (inline) {
            is InlineNode.TextRun -> {
                val start = sb.length
                sb.append(inline.text)
                val end = sb.length
                if (end > start) {
                    applyRunStyleSpans(sb, start, end, inline.style, baseRun, baseSizePt)
                }
            }
            is InlineNode.Tab -> {
                sb.append("    ")
            }
            is InlineNode.LineBreak -> {
                if (!inline.isPageBreak) {
                    sb.append("\n")
                }
            }
            is InlineNode.HyperlinkRun -> {
                val start = sb.length
                for (child in inline.children) {
                    appendInline(sb, child, baseRun, baseSizePt)
                }
                val end = sb.length
                if (end > start) {
                    sb.setSpan(
                        ForegroundColorSpan(Color.parseColor("#1B4F9C")),
                        start,
                        end,
                        Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
                    )
                    sb.setSpan(UnderlineSpan(), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                }
            }
            is InlineNode.ImageRun -> {
                val label = inline.description?.let { "[Image: $it]" } ?: "[Image]"
                val start = sb.length
                sb.append(label)
                sb.setSpan(
                    ForegroundColorSpan(Color.parseColor("#2A6F7B")),
                    start,
                    sb.length,
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
                )
            }
            is InlineNode.RawInlineXml -> Unit
        }
    }

    private fun applyRunStyleSpans(
        sb: SpannableStringBuilder,
        start: Int,
        end: Int,
        style: RunStyle,
        baseRun: RunStyle,
        baseSizePt: Float,
    ) {
        val resolved = fonts.resolve(
            requestedFamily = style.fontFamily ?: baseRun.fontFamily,
            bold = (style.bold ?: baseRun.bold) == true,
            italic = (style.italic ?: baseRun.italic) == true,
        )
        sb.setSpan(
            CachedTypefaceSpan(resolved.typeface),
            start,
            end,
            Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
        )

        val sizePt = style.fontSizePt ?: baseSizePt
        if (kotlin.math.abs(sizePt - baseSizePt) > 0.1f) {
            sb.setSpan(
                AbsoluteSizeSpan(sizePt.roundToInt(), false),
                start,
                end,
                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
            )
        }

        TableLayoutEngine.parseColorHex(style.colorHex)?.let { argb ->
            sb.setSpan(ForegroundColorSpan(argb), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }

        resolveHighlightColor(style.highlight)?.let { bg ->
            sb.setSpan(BackgroundColorSpan(bg), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }

        if (style.underline == true) {
            sb.setSpan(UnderlineSpan(), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        if (style.strikethrough == true) {
            sb.setSpan(StrikethroughSpan(), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        if (style.superscript == true) {
            sb.setSpan(SuperscriptSpan(), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        if (style.subscript == true) {
            sb.setSpan(SubscriptSpan(), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
    }

    private fun resolveHighlightColor(name: String?): Int? = when (name?.lowercase()) {
        "yellow" -> Color.argb(110, 255, 216, 77)
        "green", "bright green" -> Color.argb(100, 105, 223, 178)
        "cyan" -> Color.argb(100, 123, 200, 255)
        "magenta", "pink" -> Color.argb(100, 255, 138, 166)
        "lightGray", "lightgray" -> Color.argb(100, 210, 210, 210)
        else -> null
    }

    private class CachedTypefaceSpan(private val typeface: Typeface) : MetricAffectingSpan() {
        override fun updateDrawState(tp: TextPaint) {
            tp.typeface = typeface
        }

        override fun updateMeasureState(tp: TextPaint) {
            tp.typeface = typeface
        }
    }
}

/**
 * Pure Native Stage-3 Layout Engine:
 * - Works strictly in physical points (`1 pt = 1/72 inch`).
 * - Uses `BoringLayout` fast-path for simple single-line paragraphs and `StaticLayout.Builder`
 *   with HarfBuzz shaping for complex scripts (Devanagari/Hindi ligatures, RTL, spans).
 * - Implements dirty-node incremental relayout: editing node `N` re-measures ONLY `N` and shifts
 *   downstream `yOffsetPt` positions in O(k) without re-measuring unchanged blocks from page 1.
 */
class DocumentLayoutEngine(context: Context) {

    val fontTable = FontSubstitutionTable(context)
    private val spanBuilder = TextSpanBuilder(fontTable)
    private val tableEngine = TableLayoutEngine(spanBuilder)

    private data class CachedMeasurement(
        val widthPt: Float,
        val signature: Int,
        val block: LayoutBlock,
    )

    private val blockCache = HashMap<String, CachedMeasurement>()
    private var lastDocumentName: String? = null
    private var lastMode: LayoutMode? = null

    fun clearCache() {
        blockCache.clear()
        fontTable.clearSubstitutionReport()
        lastDocumentName = null
        lastMode = null
    }

    /**
     * Lays out [document] into paginated [LayoutPage]s.
     *
     * Pass [dirtyNodeIds] when only a subset of AST nodes changed to trigger incremental relayout
     * that re-measures only dirty nodes and shifts downstream `y` offsets.
     */
    fun layout(
        document: DocDocument,
        mode: LayoutMode = LayoutMode.PAGINATED,
        reflowContentWidthPt: Float = 320f,
        dirtyNodeIds: Set<String> = emptySet(),
    ): LayoutSnapshot {
        val startNs = System.nanoTime()

        val documentChanged = lastDocumentName != document.displayName || lastMode != mode
        if (documentChanged) {
            blockCache.clear()
            fontTable.clearSubstitutionReport()
            lastDocumentName = document.displayName
            lastMode = mode
        }

        val pageMetrics = resolvePageMetrics(document, mode, reflowContentWidthPt)
        val contentWidthPt = pageMetrics.contentWidthPt

        var measuredCount = 0
        var reusedCount = 0
        val measuredBlocks = ArrayList<LayoutBlock>(document.body.size)

        for (node in document.body) {
            val sig = computeSignature(node)
            val cached = blockCache[node.id]
            val canReuse = cached != null &&
                node.id !in dirtyNodeIds &&
                cached.signature == sig &&
                kotlin.math.abs(cached.widthPt - contentWidthPt) < 0.5f

            val block = if (canReuse) {
                reusedCount++
                cached.block
            } else {
                measuredCount++
                val fresh = measureNode(node, contentWidthPt)
                blockCache[node.id] = CachedMeasurement(contentWidthPt, sig, fresh)
                fresh
            }
            measuredBlocks.add(block)
        }

        // Remove stale entries for deleted nodes
        val liveIds = document.body.mapTo(HashSet(document.body.size)) { it.id }
        blockCache.keys.retainAll(liveIds)

        // Paginate (or single continuous reflow stream) and shift downstream y offsets
        val pages = if (mode == LayoutMode.REFLOW) {
            packReflow(measuredBlocks, pageMetrics)
        } else {
            packPaginated(measuredBlocks, pageMetrics)
        }

        val shiftedCount = if (dirtyNodeIds.isNotEmpty() && !documentChanged) {
            val firstDirtyIdx = document.body.indexOfFirst { it.id in dirtyNodeIds }
            if (firstDirtyIdx >= 0) (document.body.size - firstDirtyIdx - 1).coerceAtLeast(0) else 0
        } else {
            0
        }

        val elapsedMs = (System.nanoTime() - startNs) / 1_000_000f
        return LayoutSnapshot(
            documentName = document.displayName,
            mode = mode,
            pageMetrics = pageMetrics,
            pages = pages,
            stats = IncrementalRelayoutStats(
                totalNodes = document.body.size,
                measuredNodes = measuredCount,
                reusedCachedNodes = reusedCount,
                shiftedDownstreamNodes = shiftedCount,
                durationMs = elapsedMs,
                isIncremental = !documentChanged && reusedCount > 0 && measuredCount < document.body.size,
            ),
            fontSubstitutions = fontTable.activeSubstitutions(),
        )
    }

    private fun measureNode(node: DocNode, contentWidthPt: Float): LayoutBlock = when (node) {
        is DocNode.Paragraph -> measureParagraph(node, contentWidthPt)
        is DocNode.Table -> tableEngine.measureTable(node, contentWidthPt, 0f)
        is DocNode.RawXmlNode -> LayoutBlock.RawPlaceholderBlock(
            nodeId = node.id,
            qualifiedName = node.qualifiedName,
            rawCharCount = node.rawXml.length,
            pageIndex = 0,
            xOffsetPt = 0f,
            yOffsetPt = 0f,
            widthPt = contentWidthPt,
            heightPt = if (node.qualifiedName.endsWith("sectPr")) 0f else 28f,
        )
    }

    private fun measureParagraph(
        paragraph: DocNode.Paragraph,
        contentWidthPt: Float,
    ): LayoutBlock.ParagraphBlock {
        val indentL = (paragraph.style.indentLeftPt ?: 0f).coerceAtLeast(0f)
        val indentR = (paragraph.style.indentRightPt ?: 0f).coerceAtLeast(0f)
        val availWidthPt = (contentWidthPt - indentL - indentR).coerceAtLeast(60f)
        val widthPx = availWidthPt.roundToInt().coerceAtLeast(48)

        val (spanned, paint, alignment) = spanBuilder.buildParagraphSpans(paragraph)
        val lineMult = (paragraph.style.lineSpacingMultiple ?: 1.15f).coerceIn(1.0f, 3.0f)

        // BoringLayout fast-path for simple unspanned single-line text
        val boringMetrics = BoringLayout.isBoring(spanned, paint)
        val isBoringFast = boringMetrics != null &&
            boringMetrics.width <= widthPx &&
            !spanned.contains('\n')

        val layout: Layout = if (isBoringFast && boringMetrics != null) {
            BoringLayout.make(
                spanned,
                paint,
                widthPx,
                alignment,
                lineMult,
                0f,
                boringMetrics,
                false,
            )
        } else {
            val builder = StaticLayout.Builder.obtain(
                spanned,
                0,
                spanned.length,
                paint,
                widthPx,
            )
                .setAlignment(alignment)
                .setIncludePad(false)
                .setLineSpacing(0f, lineMult)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                builder.setBreakStrategy(Layout.BREAK_STRATEGY_HIGH_QUALITY)
                builder.setHyphenationFrequency(Layout.HYPHENATION_FREQUENCY_NONE)
            }
            builder.build()
        }

        val spaceBefore = (paragraph.style.spaceBeforePt ?: 0f).coerceAtLeast(0f)
        val spaceAfter = (paragraph.style.spaceAfterPt ?: 6f).coerceAtLeast(0f)
        val heightPt = layout.height.toFloat().coerceAtLeast(paint.textSize * 1.15f)
        val hasPageBreakBefore = paragraph.inlines.any {
            it is InlineNode.LineBreak && it.isPageBreak
        }

        return LayoutBlock.ParagraphBlock(
            nodeId = paragraph.id,
            pageIndex = 0,
            xOffsetPt = indentL,
            yOffsetPt = 0f,
            widthPt = availWidthPt,
            heightPt = heightPt,
            spaceBeforePt = spaceBefore,
            spaceAfterPt = spaceAfter,
            layout = layout,
            lineCount = layout.lineCount,
            isBoringFastPath = isBoringFast,
            keepNext = paragraph.style.keepNext == true,
            hasPageBreakBefore = hasPageBreakBefore,
        )
    }

    private fun packPaginated(
        blocks: List<LayoutBlock>,
        metrics: PageMetricsPt,
    ): List<LayoutPage> {
        val pages = ArrayList<LayoutPage>()
        var currentBlocks = ArrayList<LayoutBlock>()
        var cursorY = metrics.marginTopPt
        val maxContentBottom = metrics.marginTopPt + metrics.contentHeightPt
        var pageIndex = 0

        for (i in blocks.indices) {
            val block = blocks[i]
            if (block is LayoutBlock.RawPlaceholderBlock && block.heightPt <= 0f) {
                continue // w:sectPr metadata occupies zero visual height
            }

            val spaceBefore = (block as? LayoutBlock.ParagraphBlock)?.spaceBeforePt ?: 6f
            val spaceAfter = (block as? LayoutBlock.ParagraphBlock)?.spaceAfterPt ?: 8f
            val forceBreak = (block as? LayoutBlock.ParagraphBlock)?.hasPageBreakBefore == true

            // Keep-with-next lookahead: avoid stranding headings alone at page bottom
            val keepNextHeight = if ((block as? LayoutBlock.ParagraphBlock)?.keepNext == true) {
                blocks.getOrNull(i + 1)?.heightPt?.coerceAtMost(metrics.contentHeightPt * 0.4f) ?: 0f
            } else {
                0f
            }

            val effectiveTop = if (currentBlocks.isEmpty()) cursorY else cursorY + spaceBefore
            val neededBottom = effectiveTop + block.heightPt + keepNextHeight

            if (currentBlocks.isNotEmpty() && (forceBreak || neededBottom > maxContentBottom)) {
                pages.add(
                    LayoutPage(
                        pageIndex = pageIndex,
                        widthPt = metrics.widthPt,
                        heightPt = metrics.heightPt,
                        usedHeightPt = cursorY - metrics.marginTopPt,
                        blocks = currentBlocks,
                    )
                )
                pageIndex++
                currentBlocks = ArrayList()
                cursorY = metrics.marginTopPt
            }

            val blockY = if (currentBlocks.isEmpty()) cursorY else cursorY + spaceBefore
            currentBlocks.add(block.withPosition(pageIndex, blockY))
            cursorY = blockY + block.heightPt + spaceAfter
        }

        if (currentBlocks.isNotEmpty() || pages.isEmpty()) {
            pages.add(
                LayoutPage(
                    pageIndex = pageIndex,
                    widthPt = metrics.widthPt,
                    heightPt = metrics.heightPt,
                    usedHeightPt = (cursorY - metrics.marginTopPt).coerceAtLeast(0f),
                    blocks = currentBlocks,
                )
            )
        }
        return pages
    }

    private fun packReflow(
        blocks: List<LayoutBlock>,
        metrics: PageMetricsPt,
    ): List<LayoutPage> {
        val positioned = ArrayList<LayoutBlock>(blocks.size)
        var cursorY = metrics.marginTopPt
        for (block in blocks) {
            if (block is LayoutBlock.RawPlaceholderBlock && block.heightPt <= 0f) continue
            val spaceBefore = (block as? LayoutBlock.ParagraphBlock)?.spaceBeforePt ?: 6f
            val spaceAfter = (block as? LayoutBlock.ParagraphBlock)?.spaceAfterPt ?: 10f
            val blockY = if (positioned.isEmpty()) cursorY else cursorY + spaceBefore
            positioned.add(block.withPosition(0, blockY))
            cursorY = blockY + block.heightPt + spaceAfter
        }
        val totalHeight = max(metrics.marginTopPt + metrics.marginBottomPt + 160f, cursorY + metrics.marginBottomPt)
        return listOf(
            LayoutPage(
                pageIndex = 0,
                widthPt = metrics.widthPt,
                heightPt = totalHeight,
                usedHeightPt = (cursorY - metrics.marginTopPt).coerceAtLeast(0f),
                blocks = positioned,
            )
        )
    }

    private fun resolvePageMetrics(
        document: DocDocument,
        mode: LayoutMode,
        reflowContentWidthPt: Float,
    ): PageMetricsPt {
        if (mode == LayoutMode.REFLOW) {
            val sidePad = 20f
            return PageMetricsPt(
                widthPt = reflowContentWidthPt.coerceAtLeast(240f) + sidePad * 2f,
                heightPt = 842f,
                marginTopPt = 24f,
                marginRightPt = sidePad,
                marginBottomPt = 28f,
                marginLeftPt = sidePad,
            )
        }

        val sectPr = document.body.filterIsInstance<DocNode.RawXmlNode>()
            .lastOrNull { OoxmlStylesParser.localName(it.qualifiedName) == "sectPr" }
            ?: return PageMetricsPt()

        var wPt = PageMetricsPt.A4_WIDTH_PT
        var hPt = PageMetricsPt.A4_HEIGHT_PT
        var top = 56f
        var right = 56f
        var bottom = 56f
        var left = 56f

        try {
            val parser = DocumentSecurity.newSafeXmlPullParser().apply {
                setInput(sectPr.rawXml.reader())
            }
            var event = parser.eventType
            while (event != XmlPullParser.END_DOCUMENT) {
                if (event == XmlPullParser.START_TAG) {
                    when (OoxmlStylesParser.localName(parser.name)) {
                        "pgSz" -> {
                            twipsToPt(OoxmlStylesParser.attr(parser, "w:w", "w"))?.let { wPt = it }
                            twipsToPt(OoxmlStylesParser.attr(parser, "w:h", "h"))?.let { hPt = it }
                        }
                        "pgMar" -> {
                            twipsToPt(OoxmlStylesParser.attr(parser, "w:top", "top"))?.let { top = it }
                            twipsToPt(OoxmlStylesParser.attr(parser, "w:right", "right"))?.let { right = it }
                            twipsToPt(OoxmlStylesParser.attr(parser, "w:bottom", "bottom"))?.let { bottom = it }
                            twipsToPt(OoxmlStylesParser.attr(parser, "w:left", "left"))?.let { left = it }
                        }
                    }
                }
                event = parser.next()
            }
        } catch (_: Exception) {
            return PageMetricsPt()
        }

        return PageMetricsPt(wPt, hPt, top, right, bottom, left)
    }

    private fun computeSignature(node: DocNode): Int = when (node) {
        is DocNode.Paragraph -> {
            var h = node.style.hashCode()
            h = 31 * h + node.plainText.hashCode()
            h = 31 * h + node.inlines.size
            h
        }
        is DocNode.Table -> node.hashCode()
        is DocNode.RawXmlNode -> node.rawXml.hashCode()
    }
}
