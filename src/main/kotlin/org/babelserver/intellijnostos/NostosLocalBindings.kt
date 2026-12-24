package org.babelserver.intellijnostos

import com.intellij.psi.PsiElement
import com.intellij.psi.util.PsiTreeUtil
import org.babelserver.intellijnostos.psi.*

/**
 * The names that a binding introduces in a block. A binding is an assignment
 * such as `x = 1` or `(a, b) = pair`, whether or not it is the first one. It is
 * parsed as a [NostosAssignExpr], or as a [NostosBindingDecl] if it is in a `do`
 * block or has a type. Among the names in a module, only an `mvar` can be
 * assigned to in a function, and not by destructuring. Any other name on the
 * left side is local, and hides the one in the module.
 */
internal object NostosLocalBindings {

    /** The local names on the left side of [binding], or only those called [name]. */
    fun namesIn(binding: PsiElement, name: String? = null): List<PsiElement> {
        val names = when (binding) {
            is NostosAssignExpr -> binding.exprList.firstOrNull()?.let(::namesInPattern).orEmpty()
            is NostosBindingDecl -> {
                val pattern = PsiTreeUtil.getChildOfType(binding, NostosPattern::class.java)
                if (pattern?.children?.singleOrNull() is NostosVarPattern) listOf(binding)
                else PsiTreeUtil.findChildrenOfType(pattern, NostosVarPattern::class.java)
            }
            else -> emptyList()
        }
        return names.filter { (name == null || nameOf(it) == name) && !(isWholeLeftSide(it) && isMvar(it)) }
    }

    /** The name of an element from [namesIn]. */
    fun nameOf(element: PsiElement): String = (element as? NostosNamedElement)?.name ?: element.text

    /** Whether an element from [namesIn] is assigned to by itself, and not by destructuring. */
    private fun isWholeLeftSide(name: PsiElement) = name is NostosBindingDecl || name.parent is NostosAssignExpr

    /** Whether [name] is on the left side of an assignment in a block, and is local. */
    fun isIntroducedAt(name: PsiElement): Boolean {
        val assignment = PsiTreeUtil.getParentOfType(name, NostosAssignExpr::class.java) ?: return false
        return assignment.parent is NostosBlockExpr && name in namesIn(assignment, name.text)
    }

    /** Whether names from [binding] can be used at [place]. In its own value, they can if that is a function. */
    fun isVisibleFrom(binding: PsiElement, place: PsiElement): Boolean =
        !PsiTreeUtil.isAncestor(binding, place, false) || isInFunction(binding, place)

    /** Whether [place] is in the function that [statement] gives a name. */
    fun isInFunction(statement: PsiElement, place: PsiElement): Boolean =
        functionIn(statement)?.let { PsiTreeUtil.isAncestor(it, place, true) } == true

    /** The names of the function that [statement] in a block declares or binds, if it does. */
    fun functionNamesIn(statement: PsiElement, name: String? = null): List<PsiElement> = when {
        functionIn(statement) == null -> emptyList()
        statement is NostosFnDecl -> listOf(statement).filter { name == null || nameOf(it) == name }
        else -> namesIn(statement, name)
    }

    private fun functionIn(statement: PsiElement): PsiElement? {
        if (statement is NostosFnDecl) return statement
        if (statement !is NostosAssignExpr && statement !is NostosBindingDecl) return null
        var value = PsiTreeUtil.getChildrenOfTypeAsList(statement, NostosExpr::class.java).lastOrNull()
        while (value is NostosParenExpr) value = value.exprList.singleOrNull()
        return value as? NostosLambdaExpr
    }

    /**
     * Whether an assignment to [name], from [namesIn], changes [declaration]. In
     * a lambda or a local function it can only change a `var` further out, and
     * not by destructuring. Otherwise the name is a new one.
     */
    fun changes(name: PsiElement, declaration: PsiElement): Boolean {
        val function = PsiTreeUtil.getParentOfType(name, NostosLambdaExpr::class.java, NostosFnDecl::class.java)
        if (function == null || PsiTreeUtil.isAncestor(function, declaration, true)) return true
        val variable = PsiTreeUtil.getParentOfType(declaration, NostosVarDecl::class.java, false)
        return variable != null && !PsiTreeUtil.isAncestor(variable, name, true) && isWholeLeftSide(name)
    }

    private fun namesInPattern(expr: NostosExpr): List<NostosRefExpr> = when (expr) {
        is NostosRefExpr -> listOf(expr).filterNot(::isTypeName)
        is NostosParenExpr -> expr.exprList.flatMap(::namesInPattern)
        is NostosListExpr -> expr.exprList.flatMap(::namesInPattern)
        is NostosCallExpr -> {
            val callee = expr.expr
            if (callee is NostosRefExpr && isTypeName(callee)) {
                val fields = expr.argList?.namedArgList.orEmpty().mapNotNull {
                    PsiTreeUtil.getChildrenOfTypeAsList(it, NostosExpr::class.java).lastOrNull()
                }
                (expr.argList?.exprList.orEmpty() + fields).flatMap(::namesInPattern)
            } else {
                emptyList()
            }
        }
        else -> emptyList()
    }

    private fun isTypeName(name: NostosRefExpr) = name.node.findChildByType(NostosTypes.TYPE_NAME) != null

    private fun isMvar(name: PsiElement) =
        NostosModules.resolveName(name, nameOf(name)).any { it is NostosMvarDecl }
}
