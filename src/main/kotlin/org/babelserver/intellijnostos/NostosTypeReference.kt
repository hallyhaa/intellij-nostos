package org.babelserver.intellijnostos

import com.intellij.codeInsight.lookup.LookupElementBuilder
import com.intellij.lang.ASTNode
import com.intellij.psi.*
import com.intellij.util.PlatformIcons
import org.babelserver.intellijnostos.psi.*
import javax.swing.Icon

/**
 * Reference from a TYPE_NAME token to a type, trait, reactive type, type variant
 * or module. In an expression the name can also be a constant. In a type,
 * [qualifier] is the module path in front of the name, if any.
 */
class NostosTypeReference(element: PsiElement, leaf: ASTNode, private val qualifier: List<String> = emptyList()) :
    NostosNameReference(element, leaf) {

    override fun findTargets(): List<PsiElement> = when {
        element is NostosRefExpr -> resolveInExpression(element, nameText)
        qualifier.isEmpty() -> NostosModules.resolveName(element, nameText, typesOnly = true)
        else -> listOfNotNull(NostosModules.resolveQualified(element, qualifier, nameText, typesOnly = true))
    }

    override fun isAlias(): Boolean = qualifier.isEmpty() && NostosModules.isImportAlias(element, nameText)

    override fun getVariants(): Array<Any> {
        val declarations = if (qualifier.isEmpty()) {
            NostosModules.visibleDeclarations(element, typesOnly = true)
        } else {
            NostosModules.declarationsInModule(element, qualifier, typesOnly = true)
        }
        return declarations.distinctBy { (name, _) -> name }
            .map { (name, declaration) ->
                LookupElementBuilder.create(declaration, name)
                    .withIcon(iconFor(declaration))
                    .withTypeText(typeTextFor(declaration))
            }
            .toTypedArray()
    }

    private fun iconFor(declaration: NostosNamedElement): Icon? = when (declaration) {
        is NostosTypeVariant -> PlatformIcons.ENUM_ICON
        is NostosTraitDecl -> PlatformIcons.INTERFACE_ICON
        is NostosModuleDecl -> PlatformIcons.PACKAGE_ICON
        else -> PlatformIcons.CLASS_ICON
    }

    private fun typeTextFor(declaration: NostosNamedElement): String = when (declaration) {
        is NostosTypeVariant -> "variant"
        is NostosTraitDecl -> "trait"
        is NostosReactiveDecl -> "reactive"
        is NostosModuleDecl -> "module"
        is NostosExternDecl -> "extern"
        else -> "type"
    }
}
