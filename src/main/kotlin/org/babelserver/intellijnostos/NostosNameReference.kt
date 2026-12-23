package org.babelserver.intellijnostos

import com.intellij.lang.ASTNode
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiElementResolveResult
import com.intellij.psi.PsiFile
import com.intellij.psi.PsiPolyVariantReferenceBase
import com.intellij.psi.ResolveResult
import com.intellij.psi.impl.source.resolve.ResolveCache
import org.babelserver.intellijnostos.psi.NostosDotExpr
import org.babelserver.intellijnostos.psi.NostosExpr
import org.babelserver.intellijnostos.psi.NostosFnDecl
import org.babelserver.intellijnostos.psi.NostosRefExpr
import org.babelserver.intellijnostos.psi.NostosTypes
import org.babelserver.intellijnostos.psi.impl.NostosElementFactory

/**
 * Reference from the single name [leaf] in [element] to what it names. It has
 * several targets when the name is that of overloaded functions.
 */
abstract class NostosNameReference(element: PsiElement, private val leaf: ASTNode) :
    PsiPolyVariantReferenceBase<PsiElement>(element, leaf.textRange.shiftLeft(element.textRange.startOffset)) {

    protected val nameText: String = leaf.text

    protected abstract fun findTargets(): List<PsiElement>

    override fun multiResolve(incompleteCode: Boolean): Array<ResolveResult> =
        ResolveCache.getInstance(element.project).resolveWithCaching(this, RESOLVER, false, incompleteCode)

    /** References lead to the first clause of a function, but are usages of the whole function. */
    override fun isReferenceTo(target: PsiElement): Boolean =
        super.isReferenceTo(target) ||
            target is NostosFnDecl && multiResolve(false).any { result ->
                result.element?.let { NostosOverloads.isSameFunction(it, target) } == true
            }

    override fun getVariants(): Array<Any> = emptyArray()

    /** Whether the name is an alias, which stays the same when the declaration gets a new name. */
    protected open fun isAlias(): Boolean = false

    override fun handleElementRename(newElementName: String): PsiElement {
        if (isAlias()) return element
        // A reference to a module names the file without its extension.
        val newName = newElementName.removeSuffix(".nos")
        val tokenType = when {
            newName.firstOrNull()?.isUpperCase() == true -> NostosTypes.TYPE_NAME
            leaf.elementType == NostosTypes.FUNCTION_NAME -> NostosTypes.FUNCTION_NAME
            else -> NostosTypes.IDENTIFIER
        }
        leaf.treeParent.replaceChild(leaf, NostosElementFactory.createIdentifier(element.project, newName, tokenType))
        return element
    }

    /** Moving a file changes the whole path to it, which a single name cannot express. */
    override fun bindToElement(target: PsiElement): PsiElement = element

    private companion object {
        private val RESOLVER = ResolveCache.PolyVariantResolver<NostosNameReference> { ref, _ ->
            ref.findTargets().map { PsiElementResolveResult(it) }.toTypedArray()
        }
    }
}

/** Reference from a name in a `use` declaration, where [path] is the whole path up to and including the name. */
class NostosUseReference(element: PsiElement, leaf: ASTNode, private val path: List<String>) :
    NostosNameReference(element, leaf) {

    override fun findTargets(): List<PsiElement> = NostosModules.resolveUsePath(element, path)
}

/** Reference from a module name in front of a type, as `shapes` in `shapes.Circle`. */
class NostosQualifierReference(element: PsiElement, leaf: ASTNode, private val path: List<String>) :
    NostosNameReference(element, leaf) {

    override fun findTargets(): List<PsiElement> = listOfNotNull(NostosModules.resolveModule(element, path))

    override fun isAlias(): Boolean = path.size == 1 && NostosModules.isImportAlias(element, nameText)
}

/**
 * Reference from the last name in `module.name`. The expression looks the same
 * when a field or a method of a value is accessed, and then this has no target.
 */
class NostosMemberReference(private val expr: NostosDotExpr, leaf: ASTNode, private val qualifier: List<String>) :
    NostosNameReference(expr, leaf) {

    override fun findTargets(): List<PsiElement> {
        if (startsWithLocalName()) return emptyList()
        return NostosModules.resolveQualified(expr, qualifier, nameText)
    }

    /** Whether the name is looked up in a module, and not in a value. */
    fun isInModule(): Boolean = !startsWithLocalName() && NostosModules.resolveModule(expr, qualifier) != null

    private fun startsWithLocalName(): Boolean {
        var head: NostosExpr = expr
        while (head is NostosDotExpr) head = head.expr
        return (head.reference as? NostosReference)?.isLocal() == true
    }

    companion object {
        /** The names in [expr] if it is a plain `a.b.c`, or null if it is any other expression. */
        fun namesIn(expr: NostosExpr): List<String>? {
            val name = NostosModules.nameLeaves(expr.node).lastOrNull()?.text
            return when {
                name == null -> null
                expr is NostosRefExpr -> listOf(name)
                expr is NostosDotExpr -> namesIn(expr.expr)?.plus(name)
                else -> null
            }
        }
    }
}

/** What an unqualified name in an expression refers to when it is not a local name. */
internal fun resolveInExpression(element: PsiElement, name: String): List<PsiElement> {
    val parent = element.parent
    if (parent is NostosDotExpr && parent.expr == element) {
        NostosModules.resolveModule(element, listOf(name))?.let { return listOf(it) }
    }
    return NostosModules.resolveName(element, name)
}
