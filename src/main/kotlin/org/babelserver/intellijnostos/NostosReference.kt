package org.babelserver.intellijnostos

import com.intellij.codeInsight.lookup.LookupElementBuilder
import com.intellij.lang.ASTNode
import com.intellij.psi.*
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.util.PlatformIcons
import org.babelserver.intellijnostos.psi.*

/**
 * Reference from a ref_expr (identifier usage) to its declaration: a local
 * name, or else what [NostosModules] finds for it.
 */
class NostosReference(element: PsiElement, leaf: ASTNode) : NostosNameReference(element, leaf) {

    override fun findTargets(): List<PsiElement> =
        findLocal()?.let(::listOf) ?: resolveInExpression(element, nameText)

    /** Whether the name is a parameter or a variable in the code around it. */
    internal fun isLocal(): Boolean = findLocal() != null

    /** The local declaration of the name, which is the name itself in the `x = 1` that introduces it. */
    private fun findLocal(): PsiElement? =
        if (NostosLocalBindings.isIntroducedAt(element)) assignedDeclaration(element) else resolveLocal(element)

    /** What an assignment to [name] refers to: a variable from further out, or else the name itself. */
    internal fun assignedDeclaration(name: PsiElement): PsiElement =
        resolveLocal(name)?.takeIf { NostosLocalBindings.changes(name, it) } ?: name

    override fun isAlias(): Boolean = !isLocal() && NostosModules.isImportAlias(element, nameText)

    override fun getVariants(): Array<Any> {
        val result = mutableListOf<LookupElementBuilder>()
        val seen = mutableSetOf<String>()

        fun add(name: String, named: NostosNamedElement) {
            if (!seen.add(name)) return
            result.add(
                LookupElementBuilder.create(named, name)
                    .withIcon(iconFor(named))
                    .withTypeText(typeTextFor(named))
            )
        }

        fun addNamed(named: NostosNamedElement) {
            named.name?.let { add(it, named) }
        }

        fun addRaw(name: String, psiElement: PsiElement, typeText: String) {
            if (!seen.add(name)) return
            result.add(
                LookupElementBuilder.create(psiElement, name)
                    .withIcon(PlatformIcons.VARIABLE_ICON)
                    .withTypeText(typeText)
            )
        }

        // Local scope
        collectLocalVariants(element, ::addNamed, ::addRaw)

        // The module itself, the modules around it, and imports
        for ((name, named) in NostosModules.visibleDeclarations(element)) {
            if (named !is NostosTypeVariant) add(name, named)
        }

        return result.toTypedArray()
    }

    private fun collectLocalVariants(
        from: PsiElement,
        addNamed: (NostosNamedElement) -> Unit,
        addRaw: (String, PsiElement, String) -> Unit,
    ) {
        val refOffset = from.textOffset
        var scope: PsiElement? = from.parent
        while (scope != null && scope !is PsiFile) {
            when (scope) {
                is NostosFnDecl -> addParams(scope.paramList, addNamed)
                is NostosExternDecl -> addParams(scope.paramList, addNamed)
                is NostosTemplateDecl -> addParams(scope.paramList, addNamed)
                is NostosFnSignature -> addParams(scope.paramList, addNamed)
                is NostosLambdaExpr -> {
                    addParams(scope.paramList, addNamed)
                    scope.param?.let { (it as? NostosNamedElement)?.let(addNamed) }
                }
                is NostosBlockExpr, is NostosDoExpr -> {
                    for (child in scope.children) {
                        if (child.textOffset >= refOffset) break
                        if (child is NostosNamedElement && child !is NostosBindingDecl) addNamed(child)
                        if (NostosLocalBindings.isVisibleFrom(child, from)) {
                            for (name in NostosLocalBindings.namesIn(child)) {
                                addRaw(NostosLocalBindings.nameOf(name), name, "value")
                            }
                        }
                    }
                    for (function in functionsAfter(scope, from)) {
                        addRaw(NostosLocalBindings.nameOf(function), function, "function")
                    }
                }
                is NostosForExpr, is NostosTryExpr, is NostosBraceMatchArm -> {
                    val pattern = PsiTreeUtil.getChildOfType(scope, NostosPattern::class.java)
                    addPatternBindings(pattern, addNamed)
                }
            }
            scope = scope.parent
        }
    }

    private fun addParams(paramList: NostosParamList?, add: (NostosNamedElement) -> Unit) {
        if (paramList == null) return
        for (param in paramList.paramList) {
            (param as? NostosNamedElement)?.let(add)
        }
    }

    private fun addPatternBindings(pattern: PsiElement?, add: (NostosNamedElement) -> Unit) {
        if (pattern == null) return
        for (vp in PsiTreeUtil.findChildrenOfType(pattern, NostosVarPattern::class.java)) {
            (vp as? NostosNamedElement)?.let(add)
        }
    }

    private fun iconFor(element: NostosNamedElement): javax.swing.Icon? {
        return when (element.node.elementType) {
            NostosTypes.FN_DECL, NostosTypes.TEMPLATE_DECL -> PlatformIcons.FUNCTION_ICON
            NostosTypes.EXTERN_DECL -> PlatformIcons.FUNCTION_ICON
            NostosTypes.VAR_DECL, NostosTypes.MVAR_DECL, NostosTypes.BINDING_DECL, NostosTypes.PARAM -> PlatformIcons.VARIABLE_ICON
            NostosTypes.CONST_DECL -> PlatformIcons.FIELD_ICON
            NostosTypes.MODULE_DECL -> PlatformIcons.PACKAGE_ICON
            else -> null
        }
    }

    private fun typeTextFor(element: NostosNamedElement): String? {
        return when (element.node.elementType) {
            NostosTypes.FN_DECL -> "function"
            NostosTypes.EXTERN_DECL -> "extern"
            NostosTypes.TEMPLATE_DECL -> "template"
            NostosTypes.VAR_DECL -> "var"
            NostosTypes.MVAR_DECL -> "mvar"
            NostosTypes.CONST_DECL -> "const"
            NostosTypes.BINDING_DECL -> "value"
            NostosTypes.PARAM -> "parameter"
            NostosTypes.MODULE_DECL -> "module"
            else -> null
        }
    }

    /**
     * Walk up the PSI tree looking for local declarations: block scope,
     * function params, for-loop variables, match arm bindings, lambda params.
     */
    private fun resolveLocal(from: PsiElement): PsiElement? {
        var scope: PsiElement? = from.parent
        while (scope != null && scope !is PsiFile) {
            when (scope) {
                // Function params
                is NostosFnDecl -> {
                    findInParamList(scope.paramList)?.let { return it }
                }
                is NostosExternDecl -> {
                    findInParamList(scope.paramList)?.let { return it }
                }
                is NostosTemplateDecl -> {
                    findInParamList(scope.paramList)?.let { return it }
                }
                is NostosFnSignature -> {
                    findInParamList(scope.paramList)?.let { return it }
                }
                // Lambda params
                is NostosLambdaExpr -> {
                    findInParamList(scope.paramList)?.let { return it }
                    scope.param?.let { findInParam(it) }?.let { return it }
                }
                // Block expression — look for local functions and bindings before our position
                is NostosBlockExpr, is NostosDoExpr -> {
                    findDeclBefore(scope, from)?.let { return it }
                }
                // Bindings of a for loop, a catch or a match arm
                is NostosForExpr, is NostosTryExpr, is NostosBraceMatchArm -> {
                    val pattern = PsiTreeUtil.getChildOfType(scope, NostosPattern::class.java)
                    findInPattern(pattern)?.let { return it }
                }
            }
            scope = scope.parent
        }
        return null
    }

    private fun findInParamList(paramList: NostosParamList?): PsiElement? =
        paramList?.paramList?.firstNotNullOfOrNull { findInParam(it) }

    /** The parameter itself, or the matching variable if the parameter destructures its value. */
    private fun findInParam(param: NostosParam): PsiElement? =
        if ((param as? NostosNamedElement)?.name == nameText) param else run {
            findInPattern(PsiTreeUtil.getChildOfType(param, NostosPattern::class.java))
        }

    private fun findInPattern(pattern: PsiElement?): PsiElement? {
        if (pattern == null) return null
        val varPatterns = PsiTreeUtil.findChildrenOfType(pattern, NostosVarPattern::class.java)
        for (vp in varPatterns) {
            if (vp.text == nameText) return vp
        }
        return null
    }

    /**
     * Look for declarations in a block that appear before the reference.
     */
    private fun findDeclBefore(block: PsiElement, ref: PsiElement): PsiElement? {
        val statements = block.children.takeWhile { it.textOffset < ref.textOffset }
        // A `var` always declares a new variable, which hides the earlier ones.
        val latestVar = statements.indexOfLast { declaresVar(it) && !PsiTreeUtil.isAncestor(it, ref, false) }
        for (child in statements.drop(latestVar.coerceAtLeast(0))) {
            if (child is NostosNamedElement && child !is NostosBindingDecl && child.name == nameText) return child
            findDestructured(child)?.let { return it }
            if (NostosLocalBindings.isVisibleFrom(child, ref)) {
                NostosLocalBindings.namesIn(child, nameText).firstOrNull()?.let { return assignedDeclaration(it) }
            }
        }
        return functionsAfter(block, ref, nameText).firstOrNull()
    }

    /**
     * The functions, or only those called [name], that are bound after [ref] in
     * [block]. They can be called at [ref] if that is in another function there.
     */
    private fun functionsAfter(block: PsiElement, ref: PsiElement, name: String? = null): Sequence<PsiElement> {
        val statements = block.children
        if (statements.none { NostosLocalBindings.isInFunction(it, ref) }) return emptySequence()
        return statements.asSequence()
            .filter { it.textOffset > ref.textOffset }
            .flatMap { NostosLocalBindings.functionNamesIn(it, name) }
    }

    private fun declaresVar(statement: PsiElement): Boolean =
        statement is NostosVarDecl &&
            ((statement as? NostosNamedElement)?.name == nameText || findDestructured(statement) != null)

    /** A variable in the pattern of a declaration such as `var (a, b) = pair`. */
    private fun findDestructured(decl: PsiElement): PsiElement? =
        if (decl is NostosVarDecl) {
            findInPattern(PsiTreeUtil.getChildOfType(decl, NostosPattern::class.java))
        } else {
            null
        }
}
