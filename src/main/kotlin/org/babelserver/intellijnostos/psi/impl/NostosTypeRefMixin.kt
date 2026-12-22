package org.babelserver.intellijnostos.psi.impl

import com.intellij.extapi.psi.ASTWrapperPsiElement
import com.intellij.lang.ASTNode
import com.intellij.psi.PsiReference
import com.intellij.psi.tree.TokenSet
import org.babelserver.intellijnostos.NostosTypeReference
import org.babelserver.intellijnostos.psi.NostosTypes

abstract class NostosTypeRefMixin(node: ASTNode) : ASTWrapperPsiElement(node) {

    override fun getReference(): PsiReference? {
        val typeNameNode = lastTypeName(node) ?: return null
        return NostosTypeReference(this, typeNameNode.text)
    }
}

/** The name a type reference refers to, which is the last part of a qualified name. */
internal fun lastTypeName(node: ASTNode): ASTNode? =
    node.getChildren(TokenSet.create(NostosTypes.TYPE_NAME)).lastOrNull()
