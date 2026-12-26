package org.babelserver.intellijnostos

import com.intellij.codeInspection.LocalInspectionTool
import com.intellij.codeInspection.ProblemHighlightType
import com.intellij.codeInspection.ProblemsHolder
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiElementVisitor
import com.intellij.psi.PsiFile
import com.intellij.psi.util.PsiTreeUtil
import org.babelserver.intellijnostos.psi.*

/** Reports variables in blocks that are never read. */
class NostosUnusedVariableInspection : LocalInspectionTool() {

    override fun buildVisitor(holder: ProblemsHolder, isOnTheFly: Boolean): PsiElementVisitor =
        object : PsiElementVisitor() {
            override fun visitElement(element: PsiElement) {
                if (!isDefinition(element)) return
                for (name in unusedVariables(element)) {
                    holder.registerProblem(
                        name,
                        "Variable '${name.text}' is never used",
                        ProblemHighlightType.LIKE_UNUSED_SYMBOL,
                    )
                }
            }
        }

    /** Whether [element] is directly in a file or a module. Code generated from a template can use any name in it. */
    private fun isDefinition(element: PsiElement) =
        (element.parent is PsiFile || element.parent is NostosModuleDecl) &&
            element !is NostosModuleDecl && element !is NostosTemplateDecl

    private fun unusedVariables(definition: PsiElement): List<PsiElement> {
        val variables = PsiTreeUtil.findChildrenOfAnyType(definition, NostosBlockExpr::class.java, NostosDoExpr::class.java)
            .flatMap { block -> block.children.flatMap(::variablesIn) }
            .filter { !it.text.startsWith("_") && PsiTreeUtil.getParentOfType(it, NostosQuoteExpr::class.java) == null }
        // A syntax error can hide where a variable is used.
        if (variables.isEmpty() || PsiTreeUtil.hasErrorElements(definition)) return emptyList()

        val names = variables.mapTo(mutableSetOf()) { it.text }
        val usedNames = namesUsedWithoutReference(definition)
        val used = mutableSetOf<PsiElement>()
        val assigned = PsiTreeUtil.findChildrenOfType(definition, NostosAssignExpr::class.java)
            .flatMapTo(mutableSetOf()) { NostosLocalBindings.namesIn(it) }
        for (usage in PsiTreeUtil.findChildrenOfType(definition, NostosRefExpr::class.java)) {
            if (usage.text !in names || usage in assigned) continue
            val reference = usage.reference as? NostosReference ?: continue
            val targets = reference.multiResolve(false).mapNotNull { it.element }
            if (targets.isEmpty()) usedNames += usage.text
            targets.mapTo(used) { nameIn(it, usage.text) }
        }
        return variables.filter { it !in used && it.text !in usedNames }
    }

    /** The names of the variables that [statement] in a block introduces. */
    private fun variablesIn(statement: PsiElement): List<PsiElement> = when (statement) {
        is NostosVarDecl -> variablesInPattern(statement).distinctBy { it.text }
        is NostosAssignExpr, is NostosBindingDecl ->
            NostosLocalBindings.namesIn(statement)
                .filter(::isDeclaration)
                .map { nameIn(it, NostosLocalBindings.nameOf(it)) }
                .distinctBy { it.text }
        else -> emptyList()
    }

    /** Whether [name], from [NostosLocalBindings.namesIn], is a new variable and not one that gets a new value. */
    private fun isDeclaration(name: PsiElement): Boolean {
        val identifier = (name as? NostosNamedElement)?.nameIdentifier ?: PsiTreeUtil.getDeepestLast(name)
        return NostosReference(name, identifier.node).assignedDeclaration(name) == name
    }

    /** The place of [name] in [target], which can be the whole declaration of it. */
    private fun nameIn(target: PsiElement, name: String): PsiElement =
        if (target is NostosVarDecl || target is NostosBindingDecl) {
            variablesInPattern(target).firstOrNull { it.text == name } ?: target
        } else {
            target
        }

    private fun variablesInPattern(declaration: PsiElement): Collection<NostosVarPattern> =
        PsiTreeUtil.findChildrenOfType(
            PsiTreeUtil.getChildOfType(declaration, NostosPattern::class.java),
            NostosVarPattern::class.java,
        )

    /**
     * Names that may be those of variables although they are not references: `f`
     * in `x.f()`, which can call a function in a variable, and `x` in the pattern `^x`.
     */
    private fun namesUsedWithoutReference(definition: PsiElement): MutableSet<String> {
        val names = mutableSetOf<String>()
        for (call in PsiTreeUtil.findChildrenOfType(definition, NostosCallExpr::class.java)) {
            val callee = call.expr as? NostosDotExpr ?: continue
            NostosModules.nameLeaves(callee.node).lastOrNull()?.let { names += it.text }
        }
        PsiTreeUtil.findChildrenOfType(definition, NostosPinPattern::class.java)
            .mapTo(names) { PsiTreeUtil.getDeepestLast(it).text }
        return names
    }
}
