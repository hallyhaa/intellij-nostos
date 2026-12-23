package org.babelserver.intellijnostos.psi.impl

import com.intellij.lang.ASTNode
import com.intellij.psi.PsiReference
import org.babelserver.intellijnostos.NostosMemberReference
import org.babelserver.intellijnostos.NostosModules
import org.babelserver.intellijnostos.psi.NostosDotExpr

abstract class NostosDotExprMixin(node: ASTNode) : NostosExprImpl(node), NostosDotExpr {

    override fun getReference(): PsiReference? {
        val leaf = NostosModules.nameLeaves(node).lastOrNull() ?: return null
        val qualifier = NostosMemberReference.namesIn(expr) ?: return null
        return NostosMemberReference(this, leaf, qualifier)
    }
}
