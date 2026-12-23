package org.babelserver.intellijnostos.psi.impl

import com.intellij.extapi.psi.ASTWrapperPsiElement
import com.intellij.lang.ASTNode
import com.intellij.psi.PsiReference
import org.babelserver.intellijnostos.NostosModules
import org.babelserver.intellijnostos.NostosUseReference
import org.babelserver.intellijnostos.psi.NostosUseDecl

/** The path in a `use` declaration. Every name in it is a reference. */
abstract class NostosUsePathMixin(node: ASTNode) : ASTWrapperPsiElement(node) {

    override fun getReferences(): Array<PsiReference> {
        val leaves = NostosModules.nameLeaves(node)
        val names = leaves.map { it.text }
        return leaves.mapIndexed { i, leaf -> NostosUseReference(this, leaf, names.take(i + 1)) }.toTypedArray()
    }
}

/** The names in the braces of a `use` declaration. An alias is not a reference. */
abstract class NostosUseImportListMixin(node: ASTNode) : ASTWrapperPsiElement(node) {

    override fun getReferences(): Array<PsiReference> {
        val path = (parent as? NostosUseDecl)?.usePath?.node?.let(NostosModules::nameLeaves)?.map { it.text }
            ?: return PsiReference.EMPTY_ARRAY
        return NostosModules.importedNames(node)
            .map { (name, _) -> NostosUseReference(this, name, path + name.text) }
            .toTypedArray()
    }
}
