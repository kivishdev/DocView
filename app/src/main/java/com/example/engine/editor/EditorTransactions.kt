package com.example.engine.editor

import com.example.engine.ooxml.DocDocument
import com.example.engine.ooxml.DocNode
import com.example.engine.ooxml.InlineNode
import com.example.engine.ooxml.ParagraphStyle
import com.example.engine.ooxml.RunStyle
import com.example.engine.ooxml.TextAlignment

/**
 * Caret position anchored to a specific [DocNode.Paragraph] ID and UTF-16 character offset.
 */
data class EditorCaret(
    val paragraphId: String,
    val offset: Int,
)

/**
 * Supported inline style toggles applied via the contextual bottom formatting toolbar.
 */
enum class FormatToggle {
    BOLD,
    ITALIC,
    UNDERLINE,
}

/**
 * Reversible AST transactions emitted by Gboard / `BaseInputConnection` and the formatting bar.
 */
sealed interface EditorCommand {
    val paragraphId: String

    data class InsertText(
        override val paragraphId: String,
        val offset: Int,
        val inserted: String,
        val beforeCaretOffset: Int,
        val afterCaretOffset: Int,
    ) : EditorCommand

    data class DeleteRange(
        override val paragraphId: String,
        val startOffset: Int,
        val deletedText: String,
        val beforeCaretOffset: Int,
        val afterCaretOffset: Int,
    ) : EditorCommand

    data class ReplaceParagraphStyle(
        override val paragraphId: String,
        val previousStyle: ParagraphStyle,
        val nextStyle: ParagraphStyle,
        val previousInlines: List<InlineNode>,
        val nextInlines: List<InlineNode>,
        val previousRawPPr: String?,
    ) : EditorCommand
}

/**
 * Immutable editor state encapsulating the canonical [DocDocument], active [EditorCaret],
 * and full Undo / Redo command stacks.
 */
data class EditorSessionState(
    val document: DocDocument,
    val caret: EditorCaret,
    val undoStack: List<EditorCommand> = emptyList(),
    val redoStack: List<EditorCommand> = emptyList(),
    val isDirty: Boolean = false,
) {
    val canUndo: Boolean get() = undoStack.isNotEmpty()
    val canRedo: Boolean get() = redoStack.isNotEmpty()

    fun activeParagraph(): DocNode.Paragraph? =
        document.body.firstOrNull { it.id == caret.paragraphId } as? DocNode.Paragraph

    fun insertText(text: String): Pair<EditorSessionState, String>? {
        if (text.isEmpty()) return null
        val para = activeParagraph() ?: return null
        val current = para.plainText
        val safeOff = caret.offset.coerceIn(0, current.length)
        val updatedText = current.substring(0, safeOff) + text + current.substring(safeOff)
        val nextCaret = safeOff + text.length
        val cmd = EditorCommand.InsertText(
            paragraphId = para.id,
            offset = safeOff,
            inserted = text,
            beforeCaretOffset = safeOff,
            afterCaretOffset = nextCaret,
        )
        val nextDoc = replaceParagraphTextPreservingStyle(document, para, updatedText)
        return copy(
            document = nextDoc,
            caret = EditorCaret(para.id, nextCaret),
            undoStack = (undoStack + cmd).takeLast(MAX_UNDO_DEPTH),
            redoStack = emptyList(),
            isDirty = true,
        ) to para.id
    }

    fun deleteRange(startOffset: Int, endOffset: Int): Pair<EditorSessionState, String>? {
        val para = activeParagraph() ?: return null
        val current = para.plainText
        val safeStart = startOffset.coerceIn(0, current.length)
        val safeEnd = endOffset.coerceIn(safeStart, current.length)
        if (safeStart == safeEnd) return null
        val deleted = current.substring(safeStart, safeEnd)
        val updatedText = current.substring(0, safeStart) + current.substring(safeEnd)
        val cmd = EditorCommand.DeleteRange(
            paragraphId = para.id,
            startOffset = safeStart,
            deletedText = deleted,
            beforeCaretOffset = caret.offset.coerceIn(0, current.length),
            afterCaretOffset = safeStart,
        )
        val nextDoc = replaceParagraphTextPreservingStyle(document, para, updatedText)
        return copy(
            document = nextDoc,
            caret = EditorCaret(para.id, safeStart),
            undoStack = (undoStack + cmd).takeLast(MAX_UNDO_DEPTH),
            redoStack = emptyList(),
            isDirty = true,
        ) to para.id
    }

    fun toggleRunFormat(toggle: FormatToggle): Pair<EditorSessionState, String>? {
        val para = activeParagraph() ?: return null
        val prevInlines = para.inlines
        val baseRunStyle = prevInlines.filterIsInstance<InlineNode.TextRun>().firstOrNull()?.style
            ?: para.style.defaultRunStyle

        val nextRunStyle = when (toggle) {
            FormatToggle.BOLD -> baseRunStyle.copy(bold = !(baseRunStyle.bold ?: false))
            FormatToggle.ITALIC -> baseRunStyle.copy(italic = !(baseRunStyle.italic ?: false))
            FormatToggle.UNDERLINE -> baseRunStyle.copy(underline = !(baseRunStyle.underline ?: false))
        }

        val updatedInlines = if (prevInlines.isEmpty()) {
            listOf(InlineNode.TextRun("${para.id}_r0", "", nextRunStyle, rawPropertiesXml = null))
        } else {
            prevInlines.map { inline ->
                if (inline is InlineNode.TextRun) {
                    // Clear rawPropertiesXml so DocxLosslessWriter emits the updated style cleanly.
                    inline.copy(style = nextRunStyle, rawPropertiesXml = null)
                } else inline
            }
        }

        val cmd = EditorCommand.ReplaceParagraphStyle(
            paragraphId = para.id,
            previousStyle = para.style,
            nextStyle = para.style.copy(defaultRunStyle = nextRunStyle),
            previousInlines = prevInlines,
            nextInlines = updatedInlines,
            previousRawPPr = para.rawPPrXml,
        )
        val nextDoc = document.copy(
            body = document.body.map { node ->
                if (node is DocNode.Paragraph && node.id == para.id) {
                    node.copy(style = cmd.nextStyle, inlines = updatedInlines, isDirty = true)
                } else node
            }
        )
        return copy(
            document = nextDoc,
            undoStack = (undoStack + cmd).takeLast(MAX_UNDO_DEPTH),
            redoStack = emptyList(),
            isDirty = true,
        ) to para.id
    }

    fun setAlignment(alignment: TextAlignment): Pair<EditorSessionState, String>? {
        val para = activeParagraph() ?: return null
        if (para.style.alignment == alignment) return null
        val nextStyle = para.style.copy(alignment = alignment)
        val cmd = EditorCommand.ReplaceParagraphStyle(
            paragraphId = para.id,
            previousStyle = para.style,
            nextStyle = nextStyle,
            previousInlines = para.inlines,
            nextInlines = para.inlines,
            previousRawPPr = para.rawPPrXml,
        )
        val nextDoc = document.copy(
            body = document.body.map { node ->
                if (node is DocNode.Paragraph && node.id == para.id) {
                    node.copy(style = nextStyle, rawPPrXml = null, isDirty = true)
                } else node
            }
        )
        return copy(
            document = nextDoc,
            undoStack = (undoStack + cmd).takeLast(MAX_UNDO_DEPTH),
            redoStack = emptyList(),
            isDirty = true,
        ) to para.id
    }

    fun undo(): Pair<EditorSessionState, String>? {
        val cmd = undoStack.lastOrNull() ?: return null
        val para = document.body.firstOrNull { it.id == cmd.paragraphId } as? DocNode.Paragraph
            ?: return null
        val nextDoc: DocDocument
        val nextCaretOffset: Int

        when (cmd) {
            is EditorCommand.InsertText -> {
                val cur = para.plainText
                val start = cmd.offset.coerceIn(0, cur.length)
                val end = (cmd.offset + cmd.inserted.length).coerceIn(start, cur.length)
                nextDoc = replaceParagraphTextPreservingStyle(
                    document,
                    para,
                    cur.substring(0, start) + cur.substring(end),
                )
                nextCaretOffset = cmd.beforeCaretOffset
            }
            is EditorCommand.DeleteRange -> {
                val cur = para.plainText
                val pos = cmd.startOffset.coerceIn(0, cur.length)
                nextDoc = replaceParagraphTextPreservingStyle(
                    document,
                    para,
                    cur.substring(0, pos) + cmd.deletedText + cur.substring(pos),
                )
                nextCaretOffset = cmd.beforeCaretOffset
            }
            is EditorCommand.ReplaceParagraphStyle -> {
                nextDoc = document.copy(
                    body = document.body.map { node ->
                        if (node is DocNode.Paragraph && node.id == para.id) {
                            node.copy(
                                style = cmd.previousStyle,
                                inlines = cmd.previousInlines,
                                rawPPrXml = cmd.previousRawPPr,
                                isDirty = true,
                            )
                        } else node
                    }
                )
                nextCaretOffset = caret.offset
            }
        }

        return copy(
            document = nextDoc,
            caret = EditorCaret(cmd.paragraphId, nextCaretOffset),
            undoStack = undoStack.dropLast(1),
            redoStack = redoStack + cmd,
            isDirty = true,
        ) to cmd.paragraphId
    }

    fun redo(): Pair<EditorSessionState, String>? {
        val cmd = redoStack.lastOrNull() ?: return null
        val para = document.body.firstOrNull { it.id == cmd.paragraphId } as? DocNode.Paragraph
            ?: return null
        val nextDoc: DocDocument
        val nextCaretOffset: Int

        when (cmd) {
            is EditorCommand.InsertText -> {
                val cur = para.plainText
                val pos = cmd.offset.coerceIn(0, cur.length)
                nextDoc = replaceParagraphTextPreservingStyle(
                    document,
                    para,
                    cur.substring(0, pos) + cmd.inserted + cur.substring(pos),
                )
                nextCaretOffset = cmd.afterCaretOffset
            }
            is EditorCommand.DeleteRange -> {
                val cur = para.plainText
                val start = cmd.startOffset.coerceIn(0, cur.length)
                val end = (cmd.startOffset + cmd.deletedText.length).coerceIn(start, cur.length)
                nextDoc = replaceParagraphTextPreservingStyle(
                    document,
                    para,
                    cur.substring(0, start) + cur.substring(end),
                )
                nextCaretOffset = cmd.afterCaretOffset
            }
            is EditorCommand.ReplaceParagraphStyle -> {
                nextDoc = document.copy(
                    body = document.body.map { node ->
                        if (node is DocNode.Paragraph && node.id == para.id) {
                            node.copy(
                                style = cmd.nextStyle,
                                inlines = cmd.nextInlines,
                                rawPPrXml = null,
                                isDirty = true,
                            )
                        } else node
                    }
                )
                nextCaretOffset = caret.offset
            }
        }

        return copy(
            document = nextDoc,
            caret = EditorCaret(cmd.paragraphId, nextCaretOffset),
            undoStack = undoStack + cmd,
            redoStack = redoStack.dropLast(1),
            isDirty = true,
        ) to cmd.paragraphId
    }

    fun activeRunStyle(): RunStyle? =
        activeParagraph()?.inlines?.filterIsInstance<InlineNode.TextRun>()?.firstOrNull()?.style
            ?: activeParagraph()?.style?.defaultRunStyle

    private fun replaceParagraphTextPreservingStyle(
        doc: DocDocument,
        para: DocNode.Paragraph,
        newText: String,
    ): DocDocument {
        val baseRun = para.inlines.filterIsInstance<InlineNode.TextRun>().firstOrNull()
        val style = baseRun?.style ?: para.style.defaultRunStyle
        val rawRPr = baseRun?.rawPropertiesXml
        val preserve = newText.startsWith(" ") || newText.endsWith(" ") || newText.contains("  ")
        val nextInlines = listOf(
            InlineNode.TextRun(
                id = "${para.id}_r0",
                text = newText,
                style = style,
                preserveSpace = preserve,
                rawPropertiesXml = rawRPr,
            )
        )
        return doc.copy(
            body = doc.body.map { node ->
                if (node is DocNode.Paragraph && node.id == para.id) {
                    node.copy(inlines = nextInlines, isDirty = true)
                } else node
            }
        )
    }

    companion object {
        private const val MAX_UNDO_DEPTH = 100

        fun initialFor(document: DocDocument): EditorSessionState {
            val firstPara = document.body.firstOrNull { it is DocNode.Paragraph } as? DocNode.Paragraph
            val caret = if (firstPara != null) {
                EditorCaret(firstPara.id, firstPara.plainText.length)
            } else {
                EditorCaret("", 0)
            }
            return EditorSessionState(document = document, caret = caret)
        }
    }
}
