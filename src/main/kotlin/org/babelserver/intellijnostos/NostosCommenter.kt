package org.babelserver.intellijnostos

import com.intellij.lang.CodeDocumentationAwareCommenter
import com.intellij.psi.PsiComment
import com.intellij.psi.tree.IElementType
import org.babelserver.intellijnostos.psi.NostosTypes

/**
 * Naming the comment token types lets the platform continue a line comment
 * when Enter is pressed inside it.
 */
class NostosCommenter : CodeDocumentationAwareCommenter {
    override fun getLineCommentPrefix() = "#"
    override fun getBlockCommentPrefix() = "#*"
    override fun getBlockCommentSuffix() = "*#"
    override fun getCommentedBlockCommentPrefix() = "# *"
    override fun getCommentedBlockCommentSuffix() = "* #"

    override fun getLineCommentTokenType(): IElementType = NostosTypes.COMMENT
    override fun getBlockCommentTokenType(): IElementType = NostosTypes.BLOCK_COMMENT

    override fun getDocumentationCommentTokenType(): IElementType? = null
    override fun getDocumentationCommentPrefix(): String? = null
    override fun getDocumentationCommentLinePrefix(): String? = null
    override fun getDocumentationCommentSuffix(): String? = null
    override fun isDocumentationComment(element: PsiComment?) = false
}
