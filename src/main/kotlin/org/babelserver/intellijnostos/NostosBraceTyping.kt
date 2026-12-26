package org.babelserver.intellijnostos

import com.intellij.codeInsight.CodeInsightSettings
import com.intellij.codeInsight.editorActions.BackspaceHandlerDelegate
import com.intellij.codeInsight.editorActions.TabOutScopesTracker
import com.intellij.codeInsight.editorActions.TypedHandlerDelegate
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.project.Project
import com.intellij.psi.PsiFile
import com.intellij.psi.tree.IElementType
import org.babelserver.intellijnostos.psi.NostosTypes

private val OPENING_BRACES = setOf(NostosTypes.LBRACE, NostosTypes.PERCENT_LBRACE, NostosTypes.HASH_LBRACE)

/**
 * Inserts the closing brace of `{`, `%{` and `#{`.
 *
 * The platform compares an opening brace only with surrounding braces of the
 * same type. The three types share a closing brace, so it would take the end of
 * a surrounding block for the end of a map.
 */
class NostosBraceTypedHandler : TypedHandlerDelegate() {
    override fun beforeClosingParenInserted(c: Char, project: Project, editor: Editor, file: PsiFile): Result =
        if (c == '}' && file.language == NostosLanguage) Result.STOP else Result.CONTINUE

    override fun charTyped(c: Char, project: Project, editor: Editor, file: PsiFile): Result {
        if (c != '{' || file.language != NostosLanguage) return Result.CONTINUE
        if (!CodeInsightSettings.getInstance().AUTOINSERT_PAIR_BRACKET) return Result.CONTINUE

        val caret = editor.caretModel.offset
        val brace = tokenTypeAt(editor, caret - 1)
        if (brace !in OPENING_BRACES) return Result.CONTINUE
        val next = tokenTypeAt(editor, caret)
        if (NostosBraceMatcher().isPairedBracesAllowedBeforeType(brace!!, next) && isClosingBraceMissing(editor, caret)) {
            editor.document.insertString(caret, "}")
            TabOutScopesTracker.getInstance().registerEmptyScope(editor, caret)
        }
        return Result.CONTINUE
    }
}

/**
 * Deletes the closing brace of an empty `#{}` together with the opening one.
 *
 * The platform does this for the other braces. Here, what remains is a `#` that
 * turns the closing brace into a comment, so the platform does not see it.
 */
class NostosBraceBackspaceHandler : BackspaceHandlerDelegate() {
    private var deletesPair = false

    override fun beforeCharDeleted(c: Char, file: PsiFile, editor: Editor) {
        val caret = editor.caretModel.offset
        deletesPair = c == '{' && file.language == NostosLanguage &&
            CodeInsightSettings.getInstance().AUTOINSERT_PAIR_BRACKET &&
            tokenTypeAt(editor, caret - 1) == NostosTypes.HASH_LBRACE &&
            tokenTypeAt(editor, caret) == NostosTypes.RBRACE &&
            !isClosingBraceMissing(editor, caret)
    }

    override fun charDeleted(c: Char, file: PsiFile, editor: Editor): Boolean {
        if (!deletesPair) return false
        deletesPair = false
        val caret = editor.caretModel.offset
        editor.document.deleteString(caret, caret + 1)
        return true
    }
}

private fun tokenTypeAt(editor: Editor, offset: Int): IElementType? {
    if (offset !in 0 until editor.document.textLength) return null
    return editor.highlighter.createIterator(offset).tokenType
}

/** Whether a brace or an interpolation that is open at [offset] is never closed. */
private fun isClosingBraceMissing(editor: Editor, offset: Int): Boolean {
    var depth = 0
    val tokens = editor.highlighter.createIterator(0)
    while (!tokens.atEnd()) {
        when (tokens.tokenType) {
            in OPENING_BRACES, NostosTypes.INTERPOLATION_START -> depth++
            NostosTypes.RBRACE, NostosTypes.INTERPOLATION_END -> if (depth > 0) depth--
        }
        if (tokens.end >= offset && depth == 0) return false
        tokens.advance()
    }
    return depth > 0
}
