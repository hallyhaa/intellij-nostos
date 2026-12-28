package org.babelserver.intellijnostos

import com.intellij.codeInsight.CodeInsightSettings
import com.intellij.codeInsight.editorActions.BackspaceHandlerDelegate
import com.intellij.codeInsight.editorActions.TabOutScopesTracker
import com.intellij.codeInsight.editorActions.TypedHandlerDelegate
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.editor.ScrollType
import com.intellij.openapi.fileTypes.FileType
import com.intellij.openapi.project.Project
import com.intellij.psi.PsiFile
import com.intellij.psi.TokenType
import com.intellij.psi.tree.IElementType
import org.babelserver.intellijnostos.psi.NostosTypes

/**
 * Inserts the closing quote of a string, and moves past it when it is typed.
 *
 * A string can have several lines, so an unclosed one ends at the next quote in
 * the file. A `QuoteHandler` for the platform would take that quote for the
 * closing one. Here it is decided before the quote is typed, while the strings
 * further down are still intact.
 */
class NostosQuoteTypedHandler : TypedHandlerDelegate() {
    override fun beforeCharTyped(
        c: Char, project: Project, editor: Editor, file: PsiFile, fileType: FileType,
    ): Result {
        if (!isQuote(c) || file.language != NostosLanguage) return Result.CONTINUE
        if (!CodeInsightSettings.getInstance().AUTOINSERT_PAIR_QUOTE) return Result.CONTINUE

        val caret = editor.caretModel.offset
        val text = editor.document.charsSequence
        val place = NostosQuotePlace.at(text, caret)
        when {
            place.isBeforeClosingQuote(c) -> editor.caretModel.moveToOffset(caret + 1)
            place.canStartString(c) -> {
                editor.document.insertString(caret, "$c$c")
                editor.caretModel.moveToOffset(caret + 1)
                TabOutScopesTracker.getInstance().registerEmptyScope(editor, caret + 1)
            }
            else -> return Result.CONTINUE
        }
        editor.scrollingModel.scrollToCaret(ScrollType.RELATIVE)
        return Result.STOP
    }
}

/** Deletes the closing quote of an empty string together with the opening one. */
class NostosQuoteBackspaceHandler : BackspaceHandlerDelegate() {
    private var deletesPair = false

    override fun beforeCharDeleted(c: Char, file: PsiFile, editor: Editor) {
        deletesPair = isQuote(c) && file.language == NostosLanguage &&
            CodeInsightSettings.getInstance().AUTOINSERT_PAIR_QUOTE &&
            NostosQuotePlace.at(editor.document.charsSequence, editor.caretModel.offset).isInEmptyString(c)
    }

    override fun charDeleted(c: Char, file: PsiFile, editor: Editor): Boolean {
        if (!deletesPair) return false
        deletesPair = false
        val caret = editor.caretModel.offset
        editor.document.deleteString(caret, caret + 1)
        return true
    }
}

private fun isQuote(c: Char) = c == '"' || c == '\''

/** What surrounds a place in the text, found without the help of the syntax tree. */
internal class NostosQuotePlace private constructor(
    /** The quote that opened the string here, or null outside strings. */
    private val openQuote: Char?,
    private val isInComment: Boolean,
    /** Whether the place is inside a token, such as between a backslash and what it escapes. */
    private val isInToken: Boolean,
    private val previousType: IElementType?,
    private val previousChar: Char?,
    private val nextType: IElementType?,
    private val nextChar: Char?,
    private val isAfterOpeningQuote: Boolean,
) {
    /** Whether the place is in a comment or in the text of a string, but not in the code of an interpolation. */
    val isInText: Boolean get() = isInComment || openQuote != null

    fun isBeforeClosingQuote(quote: Char): Boolean = openQuote == quote && nextChar == quote && !isInToken

    fun isInEmptyString(quote: Char): Boolean = isAfterOpeningQuote && isBeforeClosingQuote(quote)

    /** Whether [quote] starts a string here, and nothing follows that it may be meant to enclose. */
    fun canStartString(quote: Char): Boolean {
        if (openQuote != null || isInComment || isInToken || previousType == NostosTypes.STRING) return false
        if (quote == '\'' && previousChar.let { it != null && (it.isLetterOrDigit() || it == '_') }) return false
        return NostosBraceMatcher().isPairedBracesAllowedBeforeType(NostosTypes.LPAREN, nextType)
    }

    companion object {
        fun at(text: CharSequence, offset: Int): NostosQuotePlace {
            // Unlike NostosLexerAdapter, this one gives the quotes of a string as tokens of their own.
            val lexer = NostosStateEncodingLexer(NostosFlexLexer(null))
            lexer.start(text, 0, text.length, 0)
            var openQuote: Char? = null
            var isAfterOpeningQuote = false
            var previousType: IElementType? = null
            var previousStart = 0
            while (lexer.tokenType != null && lexer.tokenEnd <= offset) {
                previousType = lexer.tokenType
                previousStart = lexer.tokenStart
                isAfterOpeningQuote = false
                when (previousType) {
                    NostosTypes.INTERPOLATION_START -> openQuote = null
                    NostosTypes.INTERPOLATION_END -> openQuote = '"'
                    NostosTypes.STRING -> {
                        val quote = lexer.tokenText.singleOrNull()?.takeIf(::isQuote)
                        if (openQuote == null) {
                            openQuote = quote
                            isAfterOpeningQuote = true
                        } else if (quote == openQuote) {
                            openQuote = null
                        }
                    }
                }
                lexer.advance()
            }
            val isInWhitespace = lexer.tokenType == TokenType.WHITE_SPACE && lexer.tokenStart < offset
            if (isInWhitespace) previousType = TokenType.WHITE_SPACE
            val isInToken = lexer.tokenType != null && lexer.tokenStart < offset && !isInWhitespace
            val isInComment = when {
                isInToken -> lexer.tokenType == NostosTypes.COMMENT || lexer.tokenType == NostosTypes.BLOCK_COMMENT
                previousType == NostosTypes.BLOCK_COMMENT ->
                    !text.subSequence(previousStart, offset).endsWith("*#")
                else -> previousType == NostosTypes.COMMENT
            }
            return NostosQuotePlace(
                openQuote, isInComment, isInToken,
                previousType, text.getOrNull(offset - 1),
                lexer.tokenType, text.getOrNull(offset),
                isAfterOpeningQuote,
            )
        }
    }
}
