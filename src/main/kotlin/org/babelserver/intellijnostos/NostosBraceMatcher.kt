package org.babelserver.intellijnostos

import com.intellij.lang.BracePair
import com.intellij.lang.PairedBraceMatcher
import com.intellij.psi.PsiFile
import com.intellij.psi.TokenType
import com.intellij.psi.tree.IElementType
import org.babelserver.intellijnostos.psi.NostosTypes

class NostosBraceMatcher : PairedBraceMatcher {
    override fun getPairs() = PAIRS

    /** A closing brace is only inserted where nothing follows that the braces may be meant to enclose. */
    override fun isPairedBracesAllowedBeforeType(lbraceType: IElementType, contextType: IElementType?) =
        contextType == null || contextType in ALLOWED_AFTER_PAIR

    override fun getCodeConstructStart(file: PsiFile, openingBraceOffset: Int) = openingBraceOffset

    companion object {
        /** Pairs that share a closing brace must agree on being structural, or structural braces are miscounted. */
        private val PAIRS = arrayOf(
            BracePair(NostosTypes.LPAREN, NostosTypes.RPAREN, false),
            BracePair(NostosTypes.LBRACKET, NostosTypes.RBRACKET, false),
            BracePair(NostosTypes.LBRACE, NostosTypes.RBRACE, true),
            BracePair(NostosTypes.PERCENT_LBRACE, NostosTypes.RBRACE, true),
            BracePair(NostosTypes.HASH_LBRACE, NostosTypes.RBRACE, true),
        )
        private val ALLOWED_AFTER_PAIR = setOf(
            TokenType.WHITE_SPACE, NostosTypes.COMMENT, NostosTypes.BLOCK_COMMENT,
            NostosTypes.RPAREN, NostosTypes.RBRACKET, NostosTypes.RBRACE, NostosTypes.INTERPOLATION_END,
            NostosTypes.COMMA, NostosTypes.SEMICOLON, NostosTypes.COLON,
        )
    }
}
