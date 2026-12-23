package org.babelserver.intellijnostos

import com.intellij.psi.PsiElement
import com.intellij.psi.util.PsiTreeUtil
import org.babelserver.intellijnostos.psi.*

/**
 * The names that an assignment in a block introduces. `x = 1` is parsed as an
 * assignment whether or not it is the first one, and so is `(a, b) = pair`.
 * Among the names in a module, only an `mvar` can be assigned to in a function.
 * Any other name on the left side is local, and hides the one in the module.
 */
internal object NostosLocalBindings {

    /** The names on the left side of [assignment] that are local. */
    fun namesIn(assignment: NostosAssignExpr): List<NostosRefExpr> =
        assignment.exprList.firstOrNull()?.let(::namesInPattern).orEmpty().filterNot(::isMvar)

    /** Whether [name] is on the left side of an assignment in a block, and is local. */
    fun isIntroducedAt(name: PsiElement): Boolean {
        val assignment = PsiTreeUtil.getParentOfType(name, NostosAssignExpr::class.java) ?: return false
        return assignment.parent is NostosBlockExpr && name in namesIn(assignment)
    }

    /** Whether names from [assignment] can be used at [place]. In its own value, only a lambda sees them. */
    fun isVisibleFrom(assignment: NostosAssignExpr, place: PsiElement): Boolean {
        if (!PsiTreeUtil.isAncestor(assignment, place, false)) return true
        val lambda = PsiTreeUtil.getParentOfType(place, NostosLambdaExpr::class.java)
        return lambda != null && PsiTreeUtil.isAncestor(assignment, lambda, true)
    }

    private fun namesInPattern(expr: NostosExpr): List<NostosRefExpr> = when (expr) {
        is NostosRefExpr -> listOf(expr).filterNot(::isTypeName)
        is NostosParenExpr -> expr.exprList.flatMap(::namesInPattern)
        is NostosListExpr -> expr.exprList.flatMap(::namesInPattern)
        is NostosCallExpr -> {
            val callee = expr.expr
            if (callee is NostosRefExpr && isTypeName(callee)) {
                expr.argList?.exprList.orEmpty().flatMap(::namesInPattern)
            } else {
                emptyList()
            }
        }
        else -> emptyList()
    }

    private fun isTypeName(name: NostosRefExpr) = name.node.findChildByType(NostosTypes.TYPE_NAME) != null

    private fun isMvar(name: NostosRefExpr) =
        NostosModules.resolveName(name, name.text).any { it is NostosMvarDecl }
}
