package org.babelserver.intellijnostos

import com.intellij.lang.ASTNode
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiWhiteSpace
import org.babelserver.intellijnostos.psi.NostosFnDecl
import org.babelserver.intellijnostos.psi.NostosNamedElement
import org.babelserver.intellijnostos.psi.NostosParam
import org.babelserver.intellijnostos.psi.NostosTypes

/**
 * Tells the clauses of one function from overloads, by the rules of the Nostos
 * compiler. Declarations with the same name are clauses of one function if they
 * have the same number of parameters and the same declared types. A literal
 * also goes with a declared type, as in `f(0) = 1` and `f(n: Int) = n`.
 */
internal object NostosOverloads {

    private class Group(val types: MutableList<String?>, val clauses: MutableList<NostosFnDecl>)

    /** Splits [declarations] with the same name into functions, each a list of its clauses. */
    fun group(declarations: List<NostosFnDecl>): List<List<NostosFnDecl>> {
        val groups = mutableListOf<Group>()
        for (declaration in declarations) {
            val params = paramsOf(declaration)
            val types = params.map(::declaredType)
            val group = groups.firstOrNull { accepts(it, params, types) }
            if (group == null) {
                groups += Group(types.toMutableList(), mutableListOf(declaration))
            } else {
                types.forEachIndexed { i, type -> if (group.types[i] == null) group.types[i] = type }
                group.clauses += declaration
            }
        }
        return groups.map { it.clauses }
    }

    /** Whether [a] and [b] are the same declaration, or clauses of the same function. */
    fun isSameFunction(a: PsiElement, b: PsiElement): Boolean {
        if (a == b) return true
        if (a !is NostosFnDecl || b !is NostosFnDecl || a.parent != b.parent) return false
        val name = (a as NostosNamedElement).name
        if (name == null || name != (b as NostosNamedElement).name) return false
        val declarations = a.parent.children.filterIsInstance<NostosFnDecl>()
            .filter { (it as NostosNamedElement).name == name }
        return group(declarations).any { a in it && b in it }
    }

    private fun accepts(group: Group, params: List<NostosParam>, types: List<String?>): Boolean {
        if (group.types.size != types.size) return false
        val firstParams = paramsOf(group.clauses.first())
        return types.indices.all { i ->
            val type = types[i]
            val groupType = group.types[i]
            when {
                type == groupType -> true
                groupType == null -> literalType(firstParams[i]) == type
                type == null -> literalType(params[i]) == groupType
                else -> false
            }
        }
    }

    private fun paramsOf(declaration: NostosFnDecl): List<NostosParam> = declaration.paramList?.paramList.orEmpty()

    private fun declaredType(param: NostosParam): String? {
        var node: ASTNode? = param.node.findChildByType(NostosTypes.COLON)?.treeNext
        while (node != null && node.psi is PsiWhiteSpace) node = node.treeNext
        return node?.text?.filterNot(Char::isWhitespace)
    }

    /** The type of the literal that [param] consists of, or null if it is another pattern. */
    private fun literalType(param: NostosParam): String? {
        val pattern = param.node.findChildByType(NostosTypes.PATTERN)
        val literal = pattern?.getChildren(null)?.singleOrNull()
            ?.takeIf { it.elementType == NostosTypes.LITERAL_PATTERN } ?: return null
        val text = literal.text
        return when {
            text.startsWith('"') || text.startsWith('\'') -> "String"
            text == "true" || text == "false" -> "Bool"
            literal.findChildByType(NostosTypes.NUMBER) == null -> null
            '.' in text -> "Float"
            else -> "Int"
        }
    }
}
