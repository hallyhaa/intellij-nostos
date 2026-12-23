package org.babelserver.intellijnostos.psi.impl

import com.intellij.extapi.psi.ASTWrapperPsiElement
import com.intellij.lang.ASTNode
import com.intellij.psi.PsiReference
import org.babelserver.intellijnostos.NostosModules
import org.babelserver.intellijnostos.NostosQualifierReference
import org.babelserver.intellijnostos.NostosTypeReference
import org.babelserver.intellijnostos.psi.NostosTypes

/** A type name, possibly with the module it is in, as in `shapes.Circle`. */
abstract class NostosTypeRefMixin(node: ASTNode) : ASTWrapperPsiElement(node) {

    override fun getReference(): PsiReference? = references.lastOrNull()

    override fun getReferences(): Array<PsiReference> {
        val leaves = NostosModules.nameLeaves(node)
        val last = leaves.lastOrNull()?.takeIf { it.elementType == NostosTypes.TYPE_NAME }
            ?: return PsiReference.EMPTY_ARRAY
        val names = leaves.map { it.text }
        val qualifiers = leaves.dropLast(1).mapIndexed { i, leaf ->
            NostosQualifierReference(this, leaf, names.take(i + 1))
        }
        return (qualifiers + NostosTypeReference(this, last, names.dropLast(1))).toTypedArray()
    }
}
